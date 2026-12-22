// 장애 시험용 가짜 결제사(PortOne) 서버. 외부 패키지 없이 Node만으로 돈다.
//
// order-service는 결제를 확정하기 전에 PortOne에 "이 결제가 PAID인가, 금액이 맞는가"를 묻고(GET /payments/{id}),
// 환불할 때 취소를 요청한다(POST /payments/{id}/cancel). 장애 시험 부하가 진짜 결제사를 건드리면 안 되므로
// 같은 모양으로 답하는 이 서버를 order-service 옆에 띄우고 PORTONE_API_BASE_URL로 가리킨다.
//
// 시험 도구가 쓰는 주소 (실제 PortOne에는 없다):
//   POST /__register   {paymentId, amount}  고객이 결제창에서 돈을 냈다고 기록한다(상태 PAID)
//   GET  /__state                            기록된 결제 전체(상태, 금액, 조회·취소 횟수)
//   POST /__reset                            기록을 비운다
//
// 환경 변수: PORT(기본 9099), LATENCY_MS(결제 조회 응답을 늦추는 시간, 기본 0).
// 지연은 "결제 확인을 기다리는 동안" 서버가 죽을 틈을 넓히려고 시험이 일부러 넣는다. 실제 결제사의 응답 시간이 아니다.
import { createServer } from "node:http";

const PORT = Number(process.env.PORT ?? 9099);
const LATENCY_MS = Number(process.env.LATENCY_MS ?? 0);

/** paymentId -> {amount, status, registeredAt, cancelledAt, lookups, cancels} */
const payments = new Map();

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

function send(res, status, body) {
  const text = body === undefined ? "" : JSON.stringify(body);
  res.writeHead(status, { "Content-Type": "application/json", "Content-Length": Buffer.byteLength(text) });
  res.end(text);
}

async function readJson(req) {
  const chunks = [];
  for await (const chunk of req) chunks.push(chunk);
  const text = Buffer.concat(chunks).toString("utf8");
  return text ? JSON.parse(text) : {};
}

const server = createServer(async (req, res) => {
  try {
    const url = new URL(req.url, "http://fake");
    const path = url.pathname;

    if (req.method === "POST" && path === "/__register") {
      const { paymentId, amount } = await readJson(req);
      if (!paymentId || !Number.isFinite(amount)) return send(res, 400, { error: "paymentId, amount 필요" });
      payments.set(paymentId, { amount, status: "PAID", registeredAt: Date.now(), cancelledAt: null, lookups: 0, cancels: 0 });
      return send(res, 200, { ok: true });
    }
    if (req.method === "GET" && path === "/__state") {
      return send(res, 200, Object.fromEntries(payments));
    }
    if (req.method === "POST" && path === "/__reset") {
      payments.clear();
      return send(res, 200, { ok: true });
    }

    const lookup = path.match(/^\/payments\/([^/]+)$/);
    if (req.method === "GET" && lookup) {
      if (LATENCY_MS > 0) await sleep(LATENCY_MS);
      const payment = payments.get(decodeURIComponent(lookup[1]));
      if (!payment) return send(res, 404, { type: "PAYMENT_NOT_FOUND", message: "결제 건이 존재하지 않습니다." });
      payment.lookups += 1;
      return send(res, 200, {
        status: payment.status,
        amount: { total: payment.amount },
        method: { type: "PaymentMethodCard" },
      });
    }

    const cancel = path.match(/^\/payments\/([^/]+)\/cancel$/);
    if (req.method === "POST" && cancel) {
      await readJson(req).catch(() => ({}));
      const payment = payments.get(decodeURIComponent(cancel[1]));
      if (!payment) return send(res, 404, { type: "PAYMENT_NOT_FOUND" });
      payment.cancels += 1;
      if (payment.status === "CANCELLED") return send(res, 409, { type: "PAYMENT_ALREADY_CANCELLED" });
      payment.status = "CANCELLED";
      payment.cancelledAt = Date.now();
      return send(res, 200, { cancellation: { status: "SUCCEEDED" } });
    }

    return send(res, 404, { error: "unknown" });
  } catch (e) {
    return send(res, 500, { error: String(e.message ?? e) });
  }
});

server.listen(PORT, "0.0.0.0", () => console.log(`가짜 PortOne이 ${PORT}번 포트에서 듣습니다(조회 지연 ${LATENCY_MS}ms)`));
