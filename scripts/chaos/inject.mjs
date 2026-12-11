// 컨테이너에 장애를 넣고, 정해진 시간 뒤에 원래대로 되돌린다. 장애가 시작되고 끝난 실제 시각을 기록한다.
//
//   node scripts/chaos/inject.mjs --target redis --mode stop --at 60 --for 30 --out chaos.json
//   node scripts/chaos/inject.mjs --target mysql --mode pause --at 5 --for 20 --dry-run
//
// mode:
//   stop  = docker stop 후 start. 정상 종료라서 Redis는 종료 전에 데이터를 디스크에 저장한다.
//   kill  = docker kill 후 start. 강제 종료라서 저장하지 못한 데이터를 잃는다. 이 PC의 Docker Desktop에서는 docker kill로
//           죽인 컨테이너를 재시작 정책(unless-stopped)이 있어도 되살리지 않는 것을 확인했다. 다만 Docker 버전과 환경에 따라
//           다를 수 있어서, 죽이는 동안만 재시작 정책을 끄고 끝나면 원래대로 돌려 "정해진 시간 동안 확실히 죽어 있게" 한다.
//           (프로세스가 스스로 죽고 Docker가 되살리는 "충돌 후 자동 복구"는 이 모드가 아니라 다른 시험이다.)
//   pause = docker pause 후 unpause. 프로세스는 살아 있는데 응답이 없는 상태(DB가 멈춘 것 같은 상황).
//   crash = 호스트(Docker VM)에서 컨테이너의 프로세스에 SIGKILL을 직접 보낸다. docker kill API를 거치지 않아서 Docker는 "사람이
//           멈춘 것"이 아니라 "프로세스가 스스로 죽은 것"으로 보고 재시작 정책(unless-stopped)을 적용한다. 도구는 되살리지 않고
//           Docker가 되살리기를 기다리며, 걸린 시간을 잰다. Docker가 일정 시간 안에 되살리지 못하면 시험을 끝내려고 도구가 시작한다
//           (이때는 autoRestarted=false로 기록되어 보고서에서 불합격이다). --fault-for는 쓰지 않는다.
//
// 중간에 Ctrl+C로 끊거나 오류가 나도 finally와 신호 처리에서 반드시 되돌린다. 장애가 남아 있는 채로 끝나지 않게 하는 것이 이 스크립트의 가장 중요한 일이다.
import { writeFileSync } from "node:fs";
import { parseArgs } from "node:util";
import { pathToFileURL } from "node:url";
import { TARGETS, containerOf, docker, iso, promQuery, sleep } from "./lib.mjs";

export const MODES = ["stop", "kill", "pause", "crash"];

/** crash 모드에서 Docker가 되살리기를 기다리는 최대 시간(ms). 넘으면 되살리지 못한 것으로 본다. */
export const CRASH_RESTART_TIMEOUT_MS = 90_000;

/** 대상이 다시 일을 받을 수 있는 상태가 될 때까지 기다린다. 걸린 시간이 곧 복구 시간의 일부다. */
export async function waitReady(target, container, timeoutMs = 180_000) {
  const deadline = Date.now() + timeoutMs;
  const spec = TARGETS[target];
  while (Date.now() < deadline) {
    try {
      if (target === "redis") {
        const { out } = await docker(["exec", container, "redis-cli", "ping"], { allowFail: true });
        if (out.trim() === "PONG") return Date.now();
      } else if (target === "mysql") {
        const { code } = await docker(["exec", container, "mysqladmin", "ping", "-uroot", "-proot", "--silent"], { allowFail: true });
        if (code === 0) return Date.now();
      } else if (spec.promService || spec.promJob) {
        // 스프링 서비스는 컨테이너가 떠도 한참 뒤에야 요청을 받는다. Prometheus가 수집에 성공하면 준비된 것으로 본다.
        const selector = spec.promJob ? `job="${spec.promJob}"` : `service="${spec.promService}"`;
        const result = await promQuery(`up{${selector}}`);
        if (result.length > 0 && result.every((r) => r.value[1] === "1")) return Date.now();
      } else {
        const { out } = await docker(["inspect", "-f", "{{.State.Status}}", container]);
        if (out.trim() === "running") return Date.now();
      }
    } catch {
      // 아직 준비 전이다. 계속 기다린다.
    }
    await sleep(2000);
  }
  throw new Error(`${target}가 ${timeoutMs / 1000}초 안에 준비되지 않았습니다`);
}

/** 컨테이너의 실행 상태. crash 모드가 재시작 여부를 알아내는 데 쓴다. */
async function inspectRun(container) {
  const { out } = await docker(["inspect", "-f", "{{.State.Status}}|{{.RestartCount}}|{{.State.StartedAt}}|{{.State.Pid}}", container]);
  const [status, restartCount, startedAt, pid] = out.trim().split("|");
  return { status, restartCount: Number(restartCount), startedAt, pid };
}

/** Docker가 컨테이너를 다시 띄울 때까지 기다린다. 다시 떴으면 그 시각(ms)을, 시간이 지나도 안 뜨면 null을 돌려준다. */
async function waitAutoRestart(container, before, timeoutMs) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    const now = await inspectRun(container);
    if (now.status === "running" && (now.restartCount > before.restartCount || now.startedAt !== before.startedAt)) {
      return { restartedMs: Date.now(), restartCount: now.restartCount };
    }
    await sleep(500);
  }
  return null;
}

/**
 * Prometheus가 이 대상의 up이 0인 것을 한 번 볼 때까지 기다린다. 충돌 직후에는 Prometheus에 충돌 전의 up=1이 최대 한 수집 주기(10초)
 * 남아 있어서, 바로 준비 여부를 물으면 되살아나기도 전에 "준비됨"으로 잘못 답한다. 그것을 막으려는 것이다.
 * 끝내 0을 보지 못하면(아주 빨리 되살아난 경우) 시간이 다 되어 그냥 돌아온다.
 */
async function waitDownObserved(target, timeoutMs = 30_000) {
  const spec = TARGETS[target];
  if (!spec.promService && !spec.promJob) return;
  const selector = spec.promJob ? `job="${spec.promJob}"` : `service="${spec.promService}"`;
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      const result = await promQuery(`up{${selector}}`);
      if (result.length === 0 || result.some((r) => r.value[1] === "0")) return;
    } catch {
      // 조회 실패는 건너뛴다.
    }
    await sleep(1000);
  }
}

/**
 * 장애를 넣었다가 되돌린다. 기록(각 시각은 호스트 시계 기준 epoch ms)을 돌려준다.
 * atSec 초를 기다렸다가 장애를 넣고, forSec 초 뒤에 되돌린 다음 준비될 때까지 기다린다.
 */
export async function runFault({ target, mode, atSec = 0, forSec = 30, dryRun = false, log = console.log }) {
  if (!TARGETS[target]) throw new Error(`알 수 없는 대상: ${target} (가능: ${Object.keys(TARGETS).join(", ")})`);
  if (!MODES.includes(mode)) throw new Error(`알 수 없는 방식: ${mode} (가능: ${MODES.join(", ")})`);

  const record = { target, mode, atSec, forSec, dryRun };
  if (dryRun) {
    log(`[계획] ${atSec}초 뒤 ${target}를 ${mode}, ${forSec}초 동안 유지한 뒤 복구합니다. (실제로는 아무것도 하지 않음)`);
    return record;
  }

  const container = await containerOf(target);
  record.container = container;
  const originalPolicy =
    (await docker(["inspect", "-f", "{{.HostConfig.RestartPolicy.Name}}", container])).out.trim() || "no";
  record.originalRestartPolicy = originalPolicy;

  // touched: 컨테이너 상태를 한 번이라도 건드렸는가. 건드렸다면 어떤 이유로 끝나든 복구해야 한다.
  let touched = false;
  let restorePromise;
  // 복구는 한 번만 실행하고, 두 번째 호출(신호와 finally가 겹칠 때)은 같은 작업이 끝나기를 기다린다.
  const restore = () => {
    if (!touched) return Promise.resolve();
    restorePromise ??= (async () => {
      if (mode === "crash") {
        // 도구가 되살리지 않는 것이 이 모드의 목적이다. 단, 컨테이너가 꺼져 있으면 시험을 끝내려고 시작한다(되살리지 못한 것으로 기록됨).
        const now = await inspectRun(container);
        if (now.status !== "running") {
          record.autoRestarted = false;
          log(`[복구] ${container}가 되살아나지 않아 도구가 시작합니다`);
          await docker(["start", container], { allowFail: true });
        }
        record.restoredMs = Date.now();
        return;
      }
      record.restoreStartMs = Date.now();
      log(`[복구] ${container} (${mode} 해제)`);
      if (mode === "pause") {
        await docker(["unpause", container], { allowFail: true });
      } else {
        await docker(["start", container], { allowFail: true });
        if (mode === "kill") {
          await docker(["update", `--restart=${originalPolicy}`, container], { allowFail: true });
        }
      }
      record.restoredMs = Date.now();
    })();
    return restorePromise;
  };

  const onSignal = async (signal) => {
    log(`[중단] ${signal} 받음. 장애를 되돌립니다.`);
    await restore();
    process.exit(130);
  };
  process.once("SIGINT", onSignal);
  process.once("SIGTERM", onSignal);

  try {
    record.scheduledStartMs = Date.now() + atSec * 1000;
    await sleep(atSec * 1000);

    log(`[장애] ${target}(${container}) ${mode} 시작`);
    record.faultStartMs = Date.now();
    touched = true;
    if (mode === "pause") {
      await docker(["pause", container]);
    } else if (mode === "kill") {
      await docker(["update", "--restart=no", container]);
      await docker(["kill", container]);
    } else if (mode === "crash") {
      if (originalPolicy === "no") throw new Error(`${container}의 재시작 정책이 no라서 자동 복구를 시험할 수 없습니다`);
      const before = await inspectRun(container);
      if (before.status !== "running" || !before.pid || before.pid === "0") throw new Error(`${container}가 실행 중이 아닙니다`);
      record.restartCountBefore = before.restartCount;
      // 호스트 PID 공간에서 프로세스를 직접 죽인다. docker kill과 달리 재시작 정책이 적용된다.
      await docker(["run", "--rm", "--pid=host", "alpine", "kill", "-9", before.pid]);
      record.faultAppliedMs = Date.now();
      const restarted = await waitAutoRestart(container, before, CRASH_RESTART_TIMEOUT_MS);
      record.autoRestarted = restarted !== null;
      if (restarted) {
        record.restartedMs = restarted.restartedMs;
        record.restartCount = restarted.restartCount;
        log(`[자동 복구] Docker가 ${((restarted.restartedMs - record.faultAppliedMs) / 1000).toFixed(1)}초 만에 컨테이너를 다시 띄웠습니다`);
      }
      await waitDownObserved(target);
    } else {
      await docker(["stop", container]);
    }
    record.faultAppliedMs ??= Date.now();

    // 적용이 끝난 시각부터 forSec 동안 장애를 유지한다. crash는 Docker가 되살릴 때까지가 장애라서 기다리지 않는다.
    if (mode !== "crash") await sleep(forSec * 1000);
  } finally {
    await restore();
    process.removeListener("SIGINT", onSignal);
    process.removeListener("SIGTERM", onSignal);
  }

  record.readyMs = await waitReady(target, container);
  if (mode === "crash") {
    // 사람이 손대지 않아도 되살아나는 장애라서 "해제"가 따로 없다. 요청을 받을 수 있게 된 때를 해제로 본다.
    record.restoreStartMs = record.readyMs;
    record.forSec = Math.round((record.readyMs - record.faultAppliedMs) / 1000);
  }
  log(`[준비됨] ${target} 요청을 받을 수 있는 상태 (복구 시작 후 ${((record.readyMs - record.restoreStartMs) / 1000).toFixed(1)}초)`);
  return record;
}

async function main() {
  const { values } = parseArgs({
    options: {
      target: { type: "string" },
      mode: { type: "string", default: "stop" },
      at: { type: "string", default: "0" },
      for: { type: "string", default: "30" },
      out: { type: "string" },
      "dry-run": { type: "boolean", default: false },
    },
  });
  if (!values.target) {
    console.error("사용법: node scripts/chaos/inject.mjs --target <redis|mysql|kafka|...> --mode <stop|kill|pause> --at <초> --for <초> [--out 파일] [--dry-run]");
    process.exit(2);
  }
  const record = await runFault({
    target: values.target,
    mode: values.mode,
    atSec: Number(values.at),
    forSec: Number(values.for),
    dryRun: values["dry-run"],
  });
  const fmt = Object.fromEntries(Object.entries(record).map(([k, v]) => [k, k.endsWith("Ms") ? `${v} (${iso(v)})` : v]));
  console.log(JSON.stringify(fmt, null, 2));
  if (values.out) writeFileSync(values.out, JSON.stringify(record, null, 2));
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  main().catch((e) => {
    console.error(e.message);
    process.exit(1);
  });
}
