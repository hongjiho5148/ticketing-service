package com.ticketing.orderservice.payment;

import java.util.List;
import java.util.Optional;
import java.time.LocalDateTime;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentRepository extends JpaRepository<Payment, Long> {

    Optional<Payment> findByOrderId(Long orderId);

    List<Payment> findByOrderIdIn(List<Long> orderIds);

    /** 환불하기로 했지만 끝나지 않은 결제의 주문. 방금 시작한 것은 요청 스레드가 아직 처리 중일 수 있어 before로 거른다. */
    @Query("select p.order.id from Payment p where p.refundRequestedAt is not null and p.refundedAt is null "
            + "and p.refundRequestedAt > :since and p.refundRequestedAt < :before")
    List<Long> findPendingRefundOrderIds(@Param("since") LocalDateTime since, @Param("before") LocalDateTime before);
}
