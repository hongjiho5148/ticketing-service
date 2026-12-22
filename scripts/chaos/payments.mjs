// 결제 도중 장애 시험(--payment)에 쓰는 부품: 가짜 결제사 컨테이너 관리와 "돈은 받았는데 주문이 안 된 건" 검사.
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { COMPOSE_NETWORK, docker, mysqlRows, sleep } from "./lib.mjs";

const HERE = dirname(fileURLToPath(import.meta.url));
export const FAKE_PORTONE_NAME = "chaos-fake-portone";
export const FAKE_PORTONE_PORT = 9099;
/** order-service가 가짜 결제사를 보게 하려면 이 값으로 order-service를 띄워야 한다. */
export const FAKE_PORTONE_URL = `http://${FAKE_PORTONE_NAME}:${FAKE_PORTONE_PORT}`;

const hostUrl = `http://127.0.0.1:${FAKE_PORTONE_PORT}`;

/** 가짜 결제사를 compose 네트워크에 띄운다. 이미 있으면 지우고 새로 띄워서 이전 기록이 섞이지 않게 한다. */
export async function startFakePortone({ latencyMs }) {
  await docker(["rm", "-f", FAKE_PORTONE_NAME], { allowFail: true });
  await docker([
    "run", "-d", "--name", FAKE_PORTONE_NAME, "--network", COMPOSE_NETWORK,
    "-p", `127.0.0.1:${FAKE_PORTONE_PORT}:${FAKE_PORTONE_PORT}`,
    "-e", `PORT=${FAKE_PORTONE_PORT}`, "-e", `LATENCY_MS=${latencyMs}`,
    "-v", `${resolve(HERE)}:/app:ro`, "node:20-alpine", "node", "/app/fake-portone.mjs",
  ]);
  for (let i = 0; i < 30; i++) {
    try {
      const res = await fetch(`${hostUrl}/__state`);
      if (res.ok) return;
    } catch {
      // 아직 뜨는 중
    }
    await sleep(1000);
  }
  throw new Error("가짜 결제사가 30초 안에 뜨지 않았습니다");
}

export async function stopFakePortone() {
  await docker(["rm", "-f", FAKE_PORTONE_NAME], { allowFail: true });
}

export async function fetchFakeState() {
  const res = await fetch(`${hostUrl}/__state`);
  if (!res.ok) throw new Error(`가짜 결제사 상태 조회 실패: ${res.status}`);
  return res.json();
}

/**
 * 결제사 쪽 기록과 우리 주문 상태를 맞춰 본다(순수 함수).
 * @param fake        {paymentId: {status, amount}}  가짜 결제사가 기록한 결제
 * @param orderStatus {paymentId: "PAID"|"PENDING"|...|undefined}  그 결제 id가 속한 주문의 상태. 주문을 못 찾으면 undefined
 * 분류:
 *   completed  결제사에서 PAID이고 주문도 PAID(또는 부분 환불) - 정상
 *   refunded   결제사에서 CANCELLED(환불됨) - 정상(주문 상태는 묻지 않는다)
 *   unresolved 결제사에서 PAID인데 주문이 PAID가 아님 - 고객은 돈을 냈는데 주문이 없다
 */
export function classifyPayments(fake, orderStatus) {
  const result = { total: 0, completed: 0, refunded: 0, unresolved: [], byOrderStatus: {} };
  for (const [paymentId, payment] of Object.entries(fake)) {
    result.total += 1;
    const status = orderStatus[paymentId];
    if (payment.status === "CANCELLED") {
      // 결제사에서 환불됐으면 주문도 취소·환불·실패로 정리돼 있어야 한다. 주문이 PAID로 남아 있으면 돈은 돌려줬는데 표는
      // 유효한 상태라 같은 좌석을 다시 팔 수 있다(환불 도중 충돌에서 실제로 생겼다). 정리 안 된 것으로 센다.
      if (status === "CANCELLED" || status === "PARTIALLY_REFUNDED" || status === "FAILED") {
        result.refunded += 1;
      } else {
        result.unresolved.push(paymentId);
        const key = `환불됐는데 주문 ${status ?? "없음"}`;
        result.byOrderStatus[key] = (result.byOrderStatus[key] ?? 0) + 1;
      }
      continue;
    }
    if (status === "PAID" || status === "PARTIALLY_REFUNDED") {
      result.completed += 1;
    } else {
      result.unresolved.push(paymentId);
      const key = status ?? "주문 없음";
      result.byOrderStatus[key] = (result.byOrderStatus[key] ?? 0) + 1;
    }
  }
  return result;
}

/** 결제 id들이 속한 주문의 상태를 DB에서 읽는다. */
async function orderStatusByPaymentId(paymentIds) {
  const map = {};
  for (let i = 0; i < paymentIds.length; i += 500) {
    const chunk = paymentIds.slice(i, i + 500).map((id) => `'${String(id).replace(/[^a-zA-Z0-9-]/g, "")}'`).join(",");
    if (!chunk) continue;
    const rows = await mysqlRows(`SELECT pa.payment_id, o.status FROM ticketing_order.payment_attempt pa
      JOIN ticketing_order.orders o ON o.id = pa.order_id WHERE pa.payment_id IN (${chunk})`);
    for (const [paymentId, status] of rows) map[paymentId] = status;
  }
  return map;
}

export async function snapshotPayments() {
  const fake = await fetchFakeState();
  return classifyPayments(fake, await orderStatusByPaymentId(Object.keys(fake)));
}

/**
 * 안 풀린 결제가 0건이 될 때까지 기다리며 시간대별로 기록한다. 서비스의 결제 대사(1분마다)와 고객의 재시도가
 * 정리하는 데 시간이 걸리므로 settleSec까지 기다린다. 0건이 되면 바로 끝낸다.
 * @returns {total, completed, refunded, unresolved: [paymentId], byOrderStatus, timeline: [{atMs, unresolved}], zeroAtMs|null}
 */
export async function settlePayments({ settleSec, log = () => {}, intervalSec = 10 }) {
  const timeline = [];
  const deadline = Date.now() + settleSec * 1000;
  let snap;
  for (;;) {
    snap = await snapshotPayments();
    timeline.push({ atMs: Date.now(), unresolved: snap.unresolved.length });
    log(`결제 ${snap.total}건: 완료 ${snap.completed}, 환불 ${snap.refunded}, 안 풀림 ${snap.unresolved.length}`);
    if (snap.unresolved.length === 0 || Date.now() >= deadline) break;
    await sleep(intervalSec * 1000);
  }
  const zero = timeline.find((p) => p.unresolved === 0);
  return { ...snap, timeline, zeroAtMs: zero ? zero.atMs : null };
}
