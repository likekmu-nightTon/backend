package com.example.demo.common.error;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/**
 * 모든 오류의 응답 본문: {"code": "...", "message": "...", "field": "..." 또는 null}.
 * field는 관련 입력 필드가 없으면 null로 내보낸다 (명세서 8절).
 */
@JsonPropertyOrder({"code", "message", "field"})
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ErrorResponse(String code, String message, String field) {

    public static ErrorResponse of(ErrorCode code, String message, String field) {
        return new ErrorResponse(code.name(), message, field);
    }
}
