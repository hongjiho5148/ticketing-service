package com.ticketing.reservationservice.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.ticketing.reservationservice.eventclient.EventServiceClient;
import com.ticketing.reservationservice.queueclient.QueueServiceClient;
import com.ticketing.reservationservice.reservation.Reservation;
import com.ticketing.reservationservice.reservation.ReservationRepository;
import com.ticketing.reservationservice.reservation.ReservationStatus;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

/**
 * 환불로 확정된 예약을 취소하면 팔린 좌석을 돌려놓아야 한다. 홀드만 풀어서는(release) 팔린 좌석이 풀리지 않아
 * 환불된 좌석이 영영 SOLD로 남는다. compose MySQL(롤백)에서 실행하고 event-service는 mock이다.
 * compose 네트워크 안에서 DB_HOST=mysql로 실행한다.
 */
@SpringBootTest(properties = {"reservation.hold-expire-sweep-cron=-"})
@Transactional
class RefundCancelTest {

    private static final AtomicLong SEQ = new AtomicLong(System.currentTimeMillis());

    @Autowired private ReservationInternalService internalService;
    @Autowired private ReservationRepository reservationRepository;

    @MockitoBean private EventServiceClient eventServiceClient;
    @MockitoBean private QueueServiceClient queueServiceClient;

    private Reservation reservation(ReservationStatus status, LocalDateTime holdExpireAt) {
        long n = SEQ.incrementAndGet();
        Reservation r = new Reservation(9_100_000_000L + n % 1_000_000, n, 8_100_000_000L + n % 1_000_000, holdExpireAt);
        if (status == ReservationStatus.CONFIRMED) r.confirm();
        if (status == ReservationStatus.CANCELLED) r.cancel();
        return reservationRepository.save(r);
    }

    @Test
    void cancellingAConfirmedReservationGivesTheSoldSeatBack() {
        LocalDateTime hold = LocalDateTime.now().plusMinutes(3);
        Reservation r = reservation(ReservationStatus.CONFIRMED, hold);

        internalService.cancel(r.getId());

        verify(eventServiceClient).returnSold(r.getSeatId(), hold);
        verify(eventServiceClient, never()).release(anyLong(), any());
        assertThat(reservationRepository.findById(r.getId()).orElseThrow().getStatus()).isEqualTo(ReservationStatus.CANCELLED);
    }

    @Test
    void cancellingAHoldingReservationStillJustReleasesTheHold() {
        LocalDateTime hold = LocalDateTime.now().plusMinutes(3);
        Reservation r = reservation(ReservationStatus.HOLDING, hold);

        internalService.cancel(r.getId());

        verify(eventServiceClient).release(r.getSeatId(), hold);
        verify(eventServiceClient, never()).returnSold(anyLong(), any());
    }

    @Test
    void cancellingAnAlreadyCancelledReservationDoesNotReturnTheSeatAgain() {
        LocalDateTime hold = LocalDateTime.now().plusMinutes(3);
        Reservation r = reservation(ReservationStatus.CANCELLED, hold);

        internalService.cancel(r.getId());

        verify(eventServiceClient, never()).returnSold(anyLong(), any());
    }
}
