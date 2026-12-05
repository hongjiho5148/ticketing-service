package com.ticketing.eventservice.common;

import org.redisson.client.RedisException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ErrorResponse> handleApiException(ApiException e) {
        return ResponseEntity.status(e.getErrorCode().getStatus()).body(ErrorResponse.of(e.getErrorCode()));
    }

    /**
     * 좌석 락을 잡으려는데 Redis가 죽었거나 응답하지 않을 때. 처리하지 않으면 스택 트레이스와 함께 영문 모를 500이 나갔다.
     * 서버가 "지금은 안 되니 잠시 후 다시"라고 분명히 말하는 503으로 바꾼다. 락을 못 잡았으니 좌석은 건드리지 않았고, 이 요청은
     * 안전하게 다시 시도할 수 있다. 요청마다 긴 스택 트레이스를 쓰면 장애 중에 로그가 폭주하므로 한 줄만 남긴다.
     */
    @ExceptionHandler(RedisException.class)
    public ResponseEntity<ErrorResponse> handleRedisUnavailable(RedisException e) {
        log.warn("Redis unavailable, answering 503: {}: {}", e.getClass().getSimpleName(), firstLine(e.getMessage()));
        return ResponseEntity.status(ErrorCode.SEAT_LOCK_UNAVAILABLE.getStatus())
                .header(HttpHeaders.RETRY_AFTER, "3")
                .body(ErrorResponse.of(ErrorCode.SEAT_LOCK_UNAVAILABLE));
    }

    private static String firstLine(String message) {
        if (message == null) {
            return "";
        }
        String line = message.lines().findFirst().orElse("");
        return line.length() > 160 ? line.substring(0, 160) + "..." : line;
    }

    /** 분리 전에 backend가 처리하던 것과 같은 좌석 경합이다. SeatLockService 참고. */
    @ExceptionHandler({
        ObjectOptimisticLockingFailureException.class,
        DataIntegrityViolationException.class,
        PessimisticLockingFailureException.class
    })
    public ResponseEntity<ErrorResponse> handleSeatContention(Exception e) {
        return ResponseEntity.status(ErrorCode.SEAT_ALREADY_RESERVED.getStatus())
                .body(ErrorResponse.of(ErrorCode.SEAT_ALREADY_RESERVED));
    }

    /**
     * DB가 죽었거나 얼어서 연결을 얻지 못하거나 응답이 오지 않을 때(연결 대기 제한이나 소켓 타임아웃이 끝났을 때). 처리하지
     * 않으면 스택 트레이스와 함께 영문 모를 500이 나가고, 그전에는 요청이 몇십 초씩 매달렸다. 서버가 "지금은 안 되니 잠시 후
     * 다시"라고 분명히 말하는 503으로 바꾼다. 요청마다 긴 스택 트레이스를 쓰면 장애 중에 로그가 폭주하므로 한 줄만 남긴다.
     * 제약 위반이나 낙관적 락 충돌처럼 DB가 대답은 한 오류는 여기에 포함하지 않는다.
     *
     * <p>RecoverableDataAccessException은 커밋하는 순간 연결이 끊기거나 소켓 타임아웃이 난 경우다("Unable to commit against JDBC
     * Connection"). 이때 쓰기가 DB에 반영됐는지는 알 수 없다. 그래도 사용자에게는 "잠시 후 다시 시도"가 맞는 안내이고, 다시 시도해서
     * 중복이 생기는 것은 기존 유니크 제약(예약 좌석, 주문 예약 번호)과 결제의 멱등 처리가 막는다.
     */
    @ExceptionHandler({
        CannotCreateTransactionException.class,
        DataAccessResourceFailureException.class,
        QueryTimeoutException.class,
        RecoverableDataAccessException.class
    })
    public ResponseEntity<ErrorResponse> handleDatabaseUnavailable(Exception e) {
        log.warn("Database unavailable, answering 503: {}: {}", e.getClass().getSimpleName(), firstLine(e.getMessage()));
        return ResponseEntity.status(ErrorCode.DB_UNAVAILABLE.getStatus())
                .header(HttpHeaders.RETRY_AFTER, "3")
                .body(ErrorResponse.of(ErrorCode.DB_UNAVAILABLE));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(fieldError -> fieldError.getField() + ": " + fieldError.getDefaultMessage())
                .orElse(ErrorCode.INVALID_INPUT.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ErrorResponse.of(ErrorCode.INVALID_INPUT, message));
    }
}
