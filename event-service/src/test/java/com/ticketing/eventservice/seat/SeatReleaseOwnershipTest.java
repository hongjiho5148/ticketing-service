package com.ticketing.eventservice.seat;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.eventservice.authclient.AuthServiceClient;
import com.ticketing.eventservice.event.Event;
import com.ticketing.eventservice.event.EventCategory;
import com.ticketing.eventservice.event.EventRepository;
import com.ticketing.eventservice.event.EventStatus;
import com.ticketing.eventservice.internal.SeatInternalService;
import com.ticketing.eventservice.notification.MailService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

/**
 * 이미 없어진 홀드에 대한 늦은 해제 요청이 그 사이 좌석을 잡은 사람의 홀드를 풀어서는 안 된다.
 * compose MySQL/Redis(롤백)에서 실행하고 스위퍼는 꺼 둔다. compose 네트워크 안에서
 * DB_HOST=mysql REDIS_HOST=redis로 실행한다.
 */
@SpringBootTest(properties = {"seat.hold-expiry-sweep-cron=-", "alert.open-sweep-cron=-"})
@Transactional
class SeatReleaseOwnershipTest {

    @Autowired private SeatInternalService seatService;
    @Autowired private EventRepository eventRepository;
    @Autowired private SeatRepository seatRepository;
    @PersistenceContext private EntityManager em;

    @MockitoBean private AuthServiceClient authServiceClient;
    @MockitoBean private MailService mailService;

    private Seat seat;

    @BeforeEach
    void setUp() {
        Event event = eventRepository.save(new Event("해제 소유권 테스트", "홀", null, EventCategory.CONCERT,
                LocalDateTime.now().plusDays(30), LocalDateTime.now().minusDays(1), EventStatus.OPEN));
        seat = seatRepository.save(new Seat(event, "R", "A구역", 1, 1, 10000));
    }

    private Seat reload() {
        em.flush();
        em.clear();
        return seatRepository.findById(seat.getId()).orElseThrow();
    }

    @Test
    void staleReleaseDoesNotFreeTheNextHolder() {
        LocalDateTime first = LocalDateTime.now().plusMinutes(5);
        seatService.hold(seat.getId(), first);
        seatService.release(seat.getId(), first);
        assertThat(reload().getStatus()).isEqualTo(SeatStatus.AVAILABLE);

        LocalDateTime second = LocalDateTime.now().plusMinutes(5).plusSeconds(2);
        seatService.hold(seat.getId(), second);

        // 첫 홀더의 늦은 해제(예: 느린 만료 스윕)가 지금 도착한다
        seatService.release(seat.getId(), first);

        Seat current = reload();
        assertThat(current.getStatus()).isEqualTo(SeatStatus.HOLD);
        assertThat(current.isHeldWith(second)).isTrue();

        seatService.release(seat.getId(), second);
        assertThat(reload().getStatus()).isEqualTo(SeatStatus.AVAILABLE);
    }

    @Test
    void releaseWithoutAHoldIsAnUnconditionalRelease() {
        seatService.hold(seat.getId(), LocalDateTime.now().plusMinutes(5));

        seatService.release(seat.getId(), null);

        assertThat(reload().getStatus()).isEqualTo(SeatStatus.AVAILABLE);
    }

    @Test
    void releaseOfAHoldNeverFreesASoldSeat() {
        LocalDateTime hold = LocalDateTime.now().plusMinutes(5);
        seatService.hold(seat.getId(), hold);
        seatService.sell(seat.getId());

        seatService.release(seat.getId(), hold);

        assertThat(reload().getStatus()).isEqualTo(SeatStatus.SOLD);
    }

    @Test
    void returnSoldFreesASeatSoldFromThatHold() {
        LocalDateTime hold = LocalDateTime.now().plusMinutes(5);
        seatService.hold(seat.getId(), hold);
        seatService.sell(seat.getId());

        seatService.returnSold(seat.getId(), hold);

        Seat freed = reload();
        assertThat(freed.getStatus()).isEqualTo(SeatStatus.AVAILABLE);
        assertThat(freed.getHoldExpireAt()).isNull();
    }

    @Test
    void returnSoldLeavesASeatSoldFromAnotherHold() {
        LocalDateTime hold = LocalDateTime.now().plusMinutes(5);
        seatService.hold(seat.getId(), hold);
        seatService.sell(seat.getId());

        // 환불된 예약이 아니라 다른 홀드로 팔린 좌석이다. 늦게 온 요청이 남의 좌석을 풀면 안 된다
        seatService.returnSold(seat.getId(), hold.plusMinutes(10));

        assertThat(reload().getStatus()).isEqualTo(SeatStatus.SOLD);
    }

    @Test
    void returnSoldDoesNotTouchASeatThatIsOnlyHeld() {
        LocalDateTime hold = LocalDateTime.now().plusMinutes(5);
        seatService.hold(seat.getId(), hold);

        seatService.returnSold(seat.getId(), hold);

        assertThat(reload().getStatus()).isEqualTo(SeatStatus.HOLD);
    }

    @Test
    void returnSoldWithoutAHoldDoesNothing() {
        seatService.hold(seat.getId(), LocalDateTime.now().plusMinutes(5));
        seatService.sell(seat.getId());

        seatService.returnSold(seat.getId(), null);

        assertThat(reload().getStatus()).isEqualTo(SeatStatus.SOLD);
    }

    @Test
    void aLateReturnDoesNotFreeTheSeatForTheNextBuyer() {
        LocalDateTime first = LocalDateTime.now().plusMinutes(5);
        seatService.hold(seat.getId(), first);
        seatService.sell(seat.getId());
        seatService.returnSold(seat.getId(), first);
        LocalDateTime second = LocalDateTime.now().plusMinutes(8);
        seatService.hold(seat.getId(), second);

        // 같은 환불 요청이 다시 오거나 재시도돼도, 그 사이 새로 잡힌 좌석은 그대로다
        seatService.returnSold(seat.getId(), first);

        Seat current = reload();
        assertThat(current.getStatus()).isEqualTo(SeatStatus.HOLD);
        assertThat(current.isHeldWith(second)).isTrue();
    }

    @Test
    void releaseOnAnAlreadyFreeSeatIsHarmless() {
        seatService.release(seat.getId(), LocalDateTime.now().plusMinutes(5));

        assertThat(reload().getStatus()).isEqualTo(SeatStatus.AVAILABLE);
    }

    @Test
    void timeStoredWithDifferentRoundingStillMatches() {
        LocalDateTime hold = LocalDateTime.of(2030, 1, 1, 12, 0, 0, 123_456_789);
        seatService.hold(seat.getId(), hold);

        // 다른 서비스의 DB는 스스로 마이크로초로 반올림하거나 자른다
        seatService.release(seat.getId(), hold.truncatedTo(ChronoUnit.MICROS));

        assertThat(reload().getStatus()).isEqualTo(SeatStatus.AVAILABLE);
    }
}
