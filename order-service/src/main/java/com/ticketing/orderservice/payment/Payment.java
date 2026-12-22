package com.ticketing.orderservice.payment;

import com.ticketing.orderservice.order.Orders;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "payment")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_id", nullable = false, unique = true)
    private Orders order;

    @Column(nullable = false, length = 20)
    private String method;

    /** 서버 쪽 검증을 위해 결제를 조회할 때 쓰는 PortOne 결제 식별자. */
    @Column(length = 100)
    private String portonePaymentId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PaymentStatus status;

    @Column(nullable = false)
    private Integer amount;

    private LocalDateTime paidAt;

    // 고객에게 돌려준 원화 금액이다. 늦은 취소로 일부만 환불되면 amount보다 작다. 컬럼 기본값 덕분에
    // 이미 있는 결제 테이블에도 ddl-auto의 ALTER TABLE이 유효하다.
    @Column(nullable = false, columnDefinition = "integer default 0")
    private Integer refundedAmount = 0;

    private LocalDateTime refundedAt;

    // 환불하겠다는 기록이다. 결제사와 예약 서비스를 부르기 전에 먼저 커밋해서, 호출 도중 서버가 죽어도 어디까지
    // 하려던 것인지 남는다(OrderService.cancelOrder 참고). refundedAt이 채워지면 끝난 것이다.
    private LocalDateTime refundRequestedAt;

    private Integer refundRequestedAmount;

    private Integer refundRequestedPercent;

    public Payment(
            Orders order, String method, String portonePaymentId, PaymentStatus status, Integer amount, LocalDateTime paidAt) {
        this.order = order;
        this.method = method;
        this.portonePaymentId = portonePaymentId;
        this.status = status;
        this.amount = amount;
        this.paidAt = paidAt;
    }

    /** 환불을 하기로 했다는 기록. 금액과 비율을 여기 고정해서, 이어서 할 때도 고객이 동의한 금액 그대로 환불한다. */
    public void requestRefund(int amount, int percent) {
        this.refundRequestedAt = LocalDateTime.now();
        this.refundRequestedAmount = amount;
        this.refundRequestedPercent = percent;
    }

    /** 환불을 하기로 했지만 아직 끝내지 못했다. */
    public boolean hasPendingRefund() {
        return refundRequestedAt != null && refundedAt == null;
    }

    public void markRefunded(int refundedAmount) {
        this.refundedAmount = refundedAmount;
        this.refundedAt = LocalDateTime.now();
    }
}
