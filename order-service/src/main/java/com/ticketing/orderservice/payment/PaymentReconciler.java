package com.ticketing.orderservice.payment;

import com.ticketing.orderservice.order.OrderRepository;
import com.ticketing.orderservice.order.OrderService;
import com.ticketing.orderservice.order.OrderStatus;
import com.ticketing.orderservice.order.Orders;
import java.time.LocalDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 최근 미결제 주문을 도는 크론 스윕이다(다른 스위퍼와 같은 구조). 한 주문이 실패해도 나머지는 멈추지 않는다.
 * 조회 범위보다 오래된 주문은 영영 건드리지 않는다. 그때쯤이면 홀드는 오래전에 끝났고, 그렇지 않으면
 * 오래전에 버려진 모든 주문에 대해 PortOne에 계속 물어보게 된다.
 */
@Component
public class PaymentReconciler {

    private static final Logger log = LoggerFactory.getLogger(PaymentReconciler.class);

    private final OrderRepository orderRepository;
    private final PaymentReconciliationService reconciliationService;
    private final PaymentRepository paymentRepository;
    private final OrderService orderService;
    private final long lookbackMinutes;
    private final long refundResumeAfterSeconds;
    private final long refundResumeLookbackHours;

    public PaymentReconciler(
            OrderRepository orderRepository,
            PaymentReconciliationService reconciliationService,
            PaymentRepository paymentRepository,
            OrderService orderService,
            @Value("${payment.reconcile-lookback-minutes}") long lookbackMinutes,
            @Value("${payment.refund-resume-after-seconds}") long refundResumeAfterSeconds,
            @Value("${payment.refund-resume-lookback-hours}") long refundResumeLookbackHours) {
        this.orderRepository = orderRepository;
        this.reconciliationService = reconciliationService;
        this.paymentRepository = paymentRepository;
        this.orderService = orderService;
        this.lookbackMinutes = lookbackMinutes;
        this.refundResumeAfterSeconds = refundResumeAfterSeconds;
        this.refundResumeLookbackHours = refundResumeLookbackHours;
    }

    /**
     * 환불하기로 하고 끝내지 못한 건(환불 도중 서버가 죽었다)을 이어서 끝낸다. 기록이 남은 건만 보므로
     * 결제사에 묻는 횟수는 끝나지 않은 환불 수와 같다. 계속 실패하는 건은 조회 기간(기본 24시간)이 지나면 놓아 두니
     * 그 전에 로그의 실패를 보고 손으로 처리해야 한다.
     */
    @Scheduled(cron = "${payment.reconcile-sweep-cron}")
    public void resumeUnfinishedRefunds() {
        LocalDateTime now = LocalDateTime.now();
        for (Long orderId : paymentRepository.findPendingRefundOrderIds(
                now.minusHours(refundResumeLookbackHours), now.minusSeconds(refundResumeAfterSeconds))) {
            try {
                orderService.resumeRefund(orderId);
            } catch (RuntimeException e) {
                log.error("Could not finish the refund of order {} yet, will try again: {}", orderId, e.getMessage());
            }
        }
    }

    @Scheduled(cron = "${payment.reconcile-sweep-cron}")
    public void reconcileRecentUnpaidOrders() {
        LocalDateTime since = LocalDateTime.now().minusMinutes(lookbackMinutes);
        for (Orders order : orderRepository.findByStatusAndCreatedAtAfter(OrderStatus.PENDING, since)) {
            try {
                reconciliationService.reconcile(order.getId());
            } catch (RuntimeException e) {
                log.warn("Payment reconcile failed for order {}: {}", order.getId(), e.getMessage());
            }
        }
    }
}
