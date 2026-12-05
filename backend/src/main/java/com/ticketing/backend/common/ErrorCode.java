package com.ticketing.backend.common;

import org.springframework.http.HttpStatus;

public enum ErrorCode {
    INVALID_INPUT(HttpStatus.BAD_REQUEST, "잘못된 요청입니다."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "인증이 필요합니다."),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호가 올바르지 않습니다."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "권한이 없습니다."),
    EMAIL_ALREADY_EXISTS(HttpStatus.CONFLICT, "이미 사용 중인 이메일입니다."),
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "회원을 찾을 수 없습니다."),
    EVENT_NOT_FOUND(HttpStatus.NOT_FOUND, "이벤트를 찾을 수 없습니다."),
    EMAIL_NOT_VERIFIED(HttpStatus.FORBIDDEN, "이메일 인증이 필요합니다. 메일함을 확인해주세요."),
    INVALID_VERIFICATION_TOKEN(HttpStatus.BAD_REQUEST, "유효하지 않은 인증 링크입니다."),
    VERIFICATION_TOKEN_EXPIRED(HttpStatus.BAD_REQUEST, "인증 링크가 만료되었습니다. 다시 가입해주세요."),
    CAPTCHA_REQUIRED(HttpStatus.BAD_REQUEST, "로봇이 아님을 확인해주세요."),
    CAPTCHA_FAILED(HttpStatus.BAD_REQUEST, "로봇 확인에 실패했어요. 다시 시도해주세요."),
    CAPTCHA_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "로봇 확인 서비스에 연결할 수 없어요. 잠시 후 다시 시도해주세요."),
    SALES_CLOSED(HttpStatus.GONE, "예매가 마감된 공연입니다. 공연 시작 2시간 전까지 예매할 수 있어요."),
    QUEUE_TOKEN_NOT_FOUND(HttpStatus.NOT_FOUND, "대기열 정보를 찾을 수 없습니다. 다시 입장해주세요."),
    QUEUE_STREAM_FULL(HttpStatus.SERVICE_UNAVAILABLE, "실시간 연결이 가득 찼습니다. 잠시 후 다시 시도해주세요."),
    QUEUE_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "같은 줄에 대한 요청이 겹쳐 처리하지 못했습니다. 잠시 후 다시 시도해주세요."),
    EVENT_SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "좌석/이벤트 정보를 가져올 수 없습니다. 잠시 후 다시 시도해주세요."),
    QUEUE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "대기열에 일시적으로 연결할 수 없어요. 잠시 후 다시 시도해주세요."),
    DB_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "일시적으로 데이터를 처리할 수 없어요. 잠시 후 다시 시도해주세요.");

    private final HttpStatus status;
    private final String message;

    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getMessage() {
        return message;
    }
}
