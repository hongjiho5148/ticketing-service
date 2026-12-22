package com.ticketing.orderservice.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

import com.ticketing.orderservice.eventclient.EventServiceClient;
import com.ticketing.orderservice.eventclient.dto.SeatDetailResponse;
import com.ticketing.orderservice.order.dto.OrderHistoryResponse;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

/**
 * 주문 내역은 최근 주문부터 나와야 한다. 정렬이 없으면 오래된 것부터 나가서, 주문이 한 페이지(20건)를 넘으면
 * 가장 최근 주문이 "더보기" 뒤로 숨었다. 다른 서비스는 mock이고 주문 행은 실제다(compose MySQL, 롤백).
 */
@SpringBootTest(properties = {"ticket.issuance-sweep-cron=-", "reminder.sweep-cron=-", "payment.reconcile-sweep-cron=-"})
@Transactional
class OrderHistoryOrderTest {

    private static final AtomicLong SEQ = new AtomicLong(System.currentTimeMillis());

    @Autowired private OrderService orderService;
    @Autowired private OrderRepository orderRepository;

    @MockitoBean private EventServiceClient eventServiceClient;

    private Long userId;

    @BeforeEach
    void setUp() {
        userId = 9_000_000_000L + SEQ.incrementAndGet() % 1_000_000;
        when(eventServiceClient.getSeats(anyList())).thenAnswer(inv ->
                ((List<Long>) inv.getArgument(0)).stream()
                        .map(id -> new SeatDetailResponse(id, 777L, "주문 정렬 테스트", "홀",
                                LocalDateTime.now().plusDays(20), "R", "A구역", 1, 1, "1열 1번", 10000, "SOLD"))
                        .toList());
    }

    private Orders order() {
        long id = SEQ.incrementAndGet();
        return orderRepository.save(new Orders(userId, id, id + 1_000, LocalDateTime.now().plusDays(20), 777L, 10000));
    }

    @Test
    void theNewestOrderComesFirstAndPagesContinueDownward() {
        Orders oldest = order();
        Orders middle = order();
        Orders newest = order();

        List<OrderHistoryResponse> first = orderService.getOrders(userId, PageRequest.of(0, 2)).content();
        List<OrderHistoryResponse> second = orderService.getOrders(userId, PageRequest.of(1, 2)).content();

        assertThat(first).extracting(OrderHistoryResponse::orderId).containsExactly(newest.getId(), middle.getId());
        assertThat(second).extracting(OrderHistoryResponse::orderId).containsExactly(oldest.getId());
    }
}
