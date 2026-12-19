package com.example.demo.common.error;

import java.time.temporal.Temporal;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.exc.MismatchedInputException;

/**
 * 모든 컨트롤러(A파트, B파트 모두)에서 난 오류를 명세서 8절 형식 {code, message, field}로 바꾼다.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** 서비스 코드가 직접 던진 오류. 코드에 맞는 HTTP 상태로 응답한다. */
    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ErrorResponse> handleApi(ApiException e) {
        return respond(e.errorCode(), e.getMessage(), e.field());
    }

    /**
     * 요청 본문을 JSON으로 읽지 못함.
     * - 깨진 JSON, 빈 본문 → 400 INVALID_REQUEST
     * - 금액 칸에 소수나 문자 → 422 INVALID_AMOUNT
     * - 날짜 칸에 없는 날짜(2026-02-30) → 422 INVALID_DATE
     * - 항목·우선순위 칸에 모르는 코드 → 422 INVALID_FIELD
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleUnreadable(HttpMessageNotReadableException e) {
        if (e.getCause() instanceof MismatchedInputException mismatch && mismatch.getTargetType() != null) {
            Class<?> type = mismatch.getTargetType();
            String field = fieldName(mismatch);
            if (isWholeNumber(type)) {
                return respond(ErrorCode.INVALID_AMOUNT, "금액은 원 단위 정수로 입력해 주세요.", field);
            }
            if (Temporal.class.isAssignableFrom(type)) {
                return respond(ErrorCode.INVALID_DATE, "날짜는 YYYY-MM-DD 형식의 실제 날짜로 입력해 주세요.", field);
            }
            if (type.isEnum()) {
                return respond(ErrorCode.INVALID_FIELD, "알 수 없는 코드입니다.", field);
            }
        }
        return respond(ErrorCode.INVALID_REQUEST, "요청 본문이 올바른 JSON이 아닙니다.", null);
    }

    /** X-Plan-Version 같은 필수 헤더 누락 → 400 INVALID_REQUEST. */
    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ErrorResponse> handleMissingHeader(MissingRequestHeaderException e) {
        return respond(ErrorCode.INVALID_REQUEST, e.getHeaderName() + " 헤더가 필요합니다.", e.getHeaderName());
    }

    /** 헤더나 경로 값의 타입이 틀림 (예: X-Plan-Version: abc, /expenses/abc) → 400 INVALID_REQUEST. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        return respond(ErrorCode.INVALID_REQUEST, e.getName() + " 값의 형식이 올바르지 않습니다.", e.getName());
    }

    /** JSON이 아닌 Content-Type, 지원하지 않는 HTTP 메서드 → 400 INVALID_REQUEST. */
    @ExceptionHandler({HttpMediaTypeNotSupportedException.class, HttpRequestMethodNotSupportedException.class})
    public ResponseEntity<ErrorResponse> handleBadRequestShape(Exception e) {
        return respond(ErrorCode.INVALID_REQUEST, null, null);
    }

    /** 없는 경로 → 404 NOT_FOUND. */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> handleNoResource(NoResourceFoundException e) {
        return respond(ErrorCode.NOT_FOUND, "없는 경로입니다.", null);
    }

    /** 그 밖의 예상 못 한 오류 → 500 SAVE_FAILED (팀 합의: 8절의 유일한 500 코드를 사용). */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception e) {
        log.error("Unexpected error", e);
        return respond(ErrorCode.SAVE_FAILED, null, null);
    }

    private static ResponseEntity<ErrorResponse> respond(ErrorCode code, String message, String field) {
        String text = message != null ? message : code.defaultMessage();
        return ResponseEntity.status(code.status()).body(ErrorResponse.of(code, text, field));
    }

    private static boolean isWholeNumber(Class<?> type) {
        return type == long.class || type == Long.class || type == int.class || type == Integer.class;
    }

    /** 문제가 난 JSON 필드 이름. 예: goal.targetAmount 에서 틀렸으면 "targetAmount". */
    private static String fieldName(JacksonException e) {
        List<JacksonException.Reference> path = e.getPath();
        for (int i = path.size() - 1; i >= 0; i--) {
            String name = path.get(i).getPropertyName();
            if (name != null) {
                return name;
            }
        }
        return null;
    }
}
