package com.ticketing.gateway.common;

import java.time.LocalDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.ResourceAccessException;

/**
 * 게이트웨이가 프록시하는 서비스에 연결하지 못하거나 응답을 받지 못했을 때의 응답이다.
 *
 * <p>서비스 강제 종료 시험에서 예약 서비스가 죽자 게이트웨이가 {@code ResourceAccessException: I/O error on POST request}를
 * 처리하지 못해 안내 없는 500을 내보냈다(요청마다 스택 트레이스도 남았다). 같은 시험에서 서비스 간 호출은 한글 안내가 담긴 503이었으므로
 * 경로에 따라 응답이 달랐다. 여기서 "지금은 안 되니 잠시 후 다시"라는 503으로 맞춘다.
 *
 * <p>연결 거부와 연결 시간 초과, 응답 읽기 시간 초과를 모두 같은 503으로 답한다. 응답 읽기 시간 초과는 서비스가 요청을 처리했는지
 * 알 수 없는 경우인데, 다시 시도해서 생기는 중복은 각 서비스의 유니크 제약과 멱등 처리가 막는 구조다. 서비스가 보낸 4xx/5xx 응답은
 * 오류가 아니라 응답이라서 이 처리기를 거치지 않고 그대로 전달된다.
 */
@RestControllerAdvice
public class UpstreamExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(UpstreamExceptionHandler.class);

    @ExceptionHandler(ResourceAccessException.class)
    public ResponseEntity<ErrorBody> handleUpstreamUnavailable(ResourceAccessException e) {
        // 서비스가 죽어 있는 동안 요청마다 긴 스택 트레이스를 쓰면 로그가 폭주하므로 한 줄만 남긴다.
        log.warn("Upstream unavailable, answering 503: {}", firstLine(e.getMessage()));
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, "3")
                .body(new ErrorBody(
                        "UPSTREAM_UNAVAILABLE",
                        "일시적으로 서비스에 연결할 수 없어요. 잠시 후 다시 시도해주세요.",
                        LocalDateTime.now()));
    }

    /** 모든 서비스의 ErrorResponse와 같은 형태라서, 프론트엔드가 다른 오류처럼 메시지를 보여 준다. */
    public record ErrorBody(String code, String message, LocalDateTime timestamp) {
    }

    private static String firstLine(String message) {
        if (message == null) {
            return "";
        }
        String line = message.lines().findFirst().orElse("");
        return line.length() > 160 ? line.substring(0, 160) + "..." : line;
    }
}
