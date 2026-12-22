package com.ticketing.orderservice.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ticketing.orderservice.common.ApiException;
import com.ticketing.orderservice.common.ErrorCode;
import com.ticketing.orderservice.payment.Payment;
import com.ticketing.orderservice.payment.PaymentReconciler;
import com.ticketing.orderservice.payment.PaymentRepository;
import com.ticketing.orderservice.payment.PaymentStatus;
import com.ticketing.orderservice.payment.portone.PortOneClient;
import com.ticketing.orderservice.payment.portone.PortOnePaymentResponse;
import com.ticketing.orderservice.reservationclient.ReservationServiceClient;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientException;

/**
 * 환불 도중 서버가 죽은 경우다. 결제 도중 충돌 시험에서, 결제사 환불과 예약 취소가 나간 뒤 주문 상태를 커밋하기 전에
 * 죽으면 주문이 PAID로 남는 것을 확인했다. 지금은 "환불하겠다"는 기록을 먼저 커밋하고, 죽은 자리에서 스윕이
 * 이어서 끝낸다. PortOne과 reservation-service는 mock이고 나머지는 실제다(compose MySQL, 롤백).
 * 죽는 순간은 외부 호출이 예외를 던지는 것으로 흉내 낸다.
 */
@SpringBootTest(properties = {
    "ticket.issuance-sweep-cron=-", "reminder.sweep-cron=-", "payment.reconcile-sweep-cron=-",
    "payment.refund-resume-after-seconds=0"
})
@Transactional
class RefundCrashRecoveryTest {

    private static final AtomicLong SEQ = new AtomicLong(System.currentTimeMillis());
    private static final int PRICE = 10_000;

    @Autowired private OrderService orderService;
    @Autowired private OrderRepository orderRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private PaymentReconciler reconciler;

    @MockitoBean private PortOneClient portOneClient;
    @MockitoBean private ReservationServiceClient reservationServiceClient;

    private Long userId;
    private String paymentId;

    @BeforeEach
    void setUp() {
        userId = 9_000_000_000L + SEQ.incrementAndGet() % 1_000_000;
        paymentId = "pay-refund-" + SEQ.incrementAndGet();
    }

    private Orders paidOrder(int daysBeforeEvent) {
        long id = SEQ.incrementAndGet();
        Orders order = orderRepository.save(
                new Orders(userId, id, id, LocalDateTime.now().plusDays(daysBeforeEvent).plusHours(1), 1L, PRICE));
        order.markPaid();
        paymentRepository.save(new Payment(order, "CARD", paymentId, PaymentStatus.SUCCESS, PRICE, LocalDateTime.now()));
        return order;
    }

    private Payment paymentOf(Orders order) {
        return paymentRepository.findByOrderId(order.getId()).orElseThrow();
    }

    private void portOneSays(String status) {
        when(portOneClient.getPayment(paymentId)).thenReturn(new PortOnePaymentResponse(
                status, new PortOnePaymentResponse.Amount(PRICE), new PortOnePaymentResponse.Method("PaymentMethodCard", null)));
    }

    @Test
    void anUninterruptedRefundFinishesInOnePass() {
        Orders order = paidOrder(10);

        orderService.cancelOrder(userId, order.getId(), null);

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(paymentOf(order).getRefundedAmount()).isEqualTo(PRICE);
        assertThat(paymentOf(order).hasPendingRefund()).isFalse();
        verify(portOneClient).cancelPayment(eq(paymentId), anyString(), eq(null));
        verify(reservationServiceClient).cancel(order.getReservationId());
        verify(portOneClient, never()).getPayment(anyString()); // 처음 하는 환불은 결제사에 묻지 않는다
    }

    @Test
    void diedAfterThePortOneRefundAndTheSweepFinishesWithoutRefundingAgain() {
        Orders order = paidOrder(10);
        // 결제사 환불은 나갔고, 예약 취소 도중 서버가 죽었다
        doThrow(new ApiException(ErrorCode.REFUND_FAILED)).when(reservationServiceClient).cancel(order.getReservationId());
        assertThatThrownBy(() -> orderService.cancelOrder(userId, order.getId(), null)).isInstanceOf(ApiException.class);

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID); // 주문은 아직 PAID지만
        assertThat(paymentOf(order).hasPendingRefund()).isTrue(); // 환불하기로 한 기록이 남았다

        org.mockito.Mockito.reset(reservationServiceClient);
        portOneSays("CANCELLED");
        reconciler.resumeUnfinishedRefunds();

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(paymentOf(order).getRefundedAmount()).isEqualTo(PRICE);
        verify(portOneClient, times(1)).cancelPayment(eq(paymentId), anyString(), eq(null)); // 두 번 환불하지 않았다
        verify(reservationServiceClient).cancel(order.getReservationId());
    }

    @Test
    void diedBeforeThePortOneRefundWentThroughAndTheSweepRefunds() {
        Orders order = paidOrder(10);
        doThrow(new RestClientException("connection reset")).when(portOneClient).cancelPayment(anyString(), anyString(), eq(null));
        assertThatThrownBy(() -> orderService.cancelOrder(userId, order.getId(), null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.REFUND_FAILED));
        assertThat(paymentOf(order).hasPendingRefund()).isTrue();

        org.mockito.Mockito.reset(portOneClient);
        portOneSays("PAID"); // 결제사는 아직 취소하지 않았다
        reconciler.resumeUnfinishedRefunds();

        verify(portOneClient).cancelPayment(eq(paymentId), anyString(), eq(null));
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(paymentOf(order).hasPendingRefund()).isFalse();
    }

    @Test
    void aPartialRefundIsNotSentASecondTime() {
        Orders order = paidOrder(2); // 마지막 구간 직전: 30%
        doThrow(new ApiException(ErrorCode.REFUND_FAILED)).when(reservationServiceClient).cancel(order.getReservationId());
        assertThatThrownBy(() -> orderService.cancelOrder(userId, order.getId(), null)).isInstanceOf(ApiException.class);
        int refund = paymentOf(order).getRefundRequestedAmount();
        assertThat(refund).isEqualTo(PRICE * 30 / 100);

        org.mockito.Mockito.reset(reservationServiceClient);
        portOneSays("PARTIAL_CANCELLED");
        reconciler.resumeUnfinishedRefunds();

        verify(portOneClient, times(1)).cancelPayment(eq(paymentId), anyString(), eq((long) refund)); // 한 번만
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PARTIALLY_REFUNDED);
        assertThat(paymentOf(order).getRefundedAmount()).isEqualTo(refund);
    }

    @Test
    void ifThePortOneStatusCannotBeReadTheSweepSendsNothingAndKeepsTheRecord() {
        Orders order = paidOrder(10);
        doThrow(new ApiException(ErrorCode.REFUND_FAILED)).when(reservationServiceClient).cancel(order.getReservationId());
        assertThatThrownBy(() -> orderService.cancelOrder(userId, order.getId(), null)).isInstanceOf(ApiException.class);

        org.mockito.Mockito.reset(portOneClient, reservationServiceClient);
        when(portOneClient.getPayment(paymentId)).thenThrow(new RestClientException("timeout"));
        reconciler.resumeUnfinishedRefunds(); // 예외를 밖으로 내보내지 않는다

        verify(portOneClient, never()).cancelPayment(anyString(), anyString(), org.mockito.ArgumentMatchers.any());
        verify(reservationServiceClient, never()).cancel(anyLong());
        assertThat(paymentOf(order).hasPendingRefund()).isTrue(); // 다음 주기에 다시 한다
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void theCustomerRetryKeepsTheOriginalRefundAmount() {
        Orders order = paidOrder(10);
        doThrow(new ApiException(ErrorCode.REFUND_FAILED)).when(reservationServiceClient).cancel(order.getReservationId());
        assertThatThrownBy(() -> orderService.cancelOrder(userId, order.getId(), PRICE)).isInstanceOf(ApiException.class);

        // 다른 금액을 동의했다고 하면 거절한다
        assertThatThrownBy(() -> orderService.cancelOrder(userId, order.getId(), PRICE / 2))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.REFUND_QUOTE_CHANGED));

        org.mockito.Mockito.reset(reservationServiceClient);
        portOneSays("CANCELLED");
        orderService.cancelOrder(userId, order.getId(), PRICE); // 같은 금액으로 다시 누르면 이어서 끝난다

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        verify(portOneClient, times(1)).cancelPayment(eq(paymentId), anyString(), eq(null));
    }

    @Test
    void aFinishedRefundIsNotTouchedAgain() {
        Orders order = paidOrder(10);
        orderService.cancelOrder(userId, order.getId(), null);
        org.mockito.Mockito.clearInvocations(portOneClient, reservationServiceClient);

        reconciler.resumeUnfinishedRefunds();

        verify(portOneClient, never()).getPayment(anyString());
        verify(portOneClient, never()).cancelPayment(anyString(), anyString(), org.mockito.ArgumentMatchers.any());
    }
}
