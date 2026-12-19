package com.example.demo.common.error;

import org.springframework.http.HttpStatus;

/**
 * API 명세서 8절의 오류 코드 10개와 HTTP 상태.
 * 코드 이름은 명세서와 똑같이 유지한다 (앱이 이 문자열로 분기한다).
 */
public enum ErrorCode {
    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "요청 형식을 확인해 주세요."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 항목을 찾을 수 없습니다. 목록을 새로고침해 주세요."),
    PLAN_REQUIRED(HttpStatus.CONFLICT, "월간 계획을 먼저 저장해 주세요."),
    STALE_VERSION(HttpStatus.CONFLICT, "다른 요청이 이번 달 데이터를 바꿨습니다. 최신 상태를 다시 불러와 주세요."),
    INVALID_OPTION(HttpStatus.CONFLICT, "선택한 조정안을 지금 적용할 수 없습니다. 미리보기를 다시 요청해 주세요."),
    SETTLED_EVENT(HttpStatus.CONFLICT, "정산한 일정의 예상 비용은 바꿀 수 없습니다. 실제 지출 수정을 이용해 주세요."),
    INVALID_AMOUNT(HttpStatus.UNPROCESSABLE_CONTENT, "금액을 확인해 주세요."),
    INVALID_DATE(HttpStatus.UNPROCESSABLE_CONTENT, "날짜를 확인해 주세요."),
    INVALID_FIELD(HttpStatus.UNPROCESSABLE_CONTENT, "입력값을 확인해 주세요."),
    SAVE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "저장에 실패했습니다. 잠시 후 다시 시도해 주세요.");

    private final HttpStatus status;
    private final String defaultMessage;

    ErrorCode(HttpStatus status, String defaultMessage) {
        this.status = status;
        this.defaultMessage = defaultMessage;
    }

    public HttpStatus status() {
        return status;
    }

    public String defaultMessage() {
        return defaultMessage;
    }
}
