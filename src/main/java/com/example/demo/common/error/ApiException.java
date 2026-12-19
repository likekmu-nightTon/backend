package com.example.demo.common.error;

/**
 * 서비스 코드에서 명세서 8절의 오류를 낼 때 던지는 예외.
 * 예: throw new ApiException(ErrorCode.INVALID_AMOUNT, "일반 지출은 1원 이상 입력해 주세요.", "amount");
 * 전역 예외 처리기(GlobalExceptionHandler)가 받아서 {code, message, field}로 바꿔 응답한다.
 */
public class ApiException extends RuntimeException {

    private final ErrorCode errorCode;
    private final String field;

    public ApiException(ErrorCode errorCode, String message, String field) {
        super(message != null ? message : errorCode.defaultMessage());
        this.errorCode = errorCode;
        this.field = field;
    }

    public ApiException(ErrorCode errorCode, String field) {
        this(errorCode, null, field);
    }

    public ApiException(ErrorCode errorCode) {
        this(errorCode, null, null);
    }

    public ErrorCode errorCode() {
        return errorCode;
    }

    public String field() {
        return field;
    }
}
