package com.example.demo.budget.event;

import com.example.demo.budget.web.AdjustmentException;
import tools.jackson.databind.JsonNode;

import static com.example.demo.budget.web.AdjustmentException.Code.INVALID_FIELD;

/** 예전 클라이언트가 필드를 생략하면 기존 상세 정보를 유지한다. */
public record EventMetadata(Kind category, String startTime, String googleEventId, boolean clearTime, boolean omittedEstimate) {
    public enum Kind { SOCIAL, FOOD, HOBBY, SHOPPING, OTHER }

    static EventMetadata from(JsonNode body) {
        Kind category = null;
        if (body.has("category")) {
            try {
                category = Kind.valueOf(body.path("category").asString(""));
            } catch (IllegalArgumentException e) {
                throw new AdjustmentException(INVALID_FIELD, "일정 분류를 확인해 주세요.", "category");
            }
        }
        boolean clear = body.has("startTime") && body.path("startTime").isNull();
        String time = clear ? null : value(body, "startTime", "([01][0-9]|2[0-3]):[0-5][0-9]");
        String google = value(body, "googleEventId", "[a-zA-Z0-9_-]{1,1024}");
        return new EventMetadata(category, time, google, clear, !body.has("expectedAmount"));
    }

    private static String value(JsonNode body, String field, String pattern) {
        if (!body.has(field)) return null;
        var node = body.path(field);
        if (!node.isString() || !node.asString().matches(pattern)) {
            throw new AdjustmentException(INVALID_FIELD, "일정 정보의 형식을 확인해 주세요.", field);
        }
        return node.asString();
    }

    int size() {
        return (category == null ? 0 : 1) + (startTime == null && !clearTime ? 0 : 1) + (googleEventId == null ? 0 : 1);
    }
}
