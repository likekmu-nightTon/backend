package com.example.demo.common.json;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

import com.example.demo.common.error.ApiException;
import com.example.demo.common.error.ErrorCode;
import com.example.demo.common.money.MoneyLimits;
import com.example.demo.common.text.NameValidator;

import tools.jackson.databind.JsonNode;

/**
 * 요청 JSON에서 값을 하나씩 꺼내며 명세서 3절·8절 규칙으로 검사하는 도구 (A파트 공통).
 * - 값이 없거나 null → 422 INVALID_FIELD
 * - 금액이 정수가 아니거나(1.5, "100") 허용 범위를 벗어남 → 422 INVALID_AMOUNT
 * - 날짜가 YYYY-MM-DD 실제 날짜가 아님 → 422 INVALID_DATE
 * - 알 수 없는 코드, 빈 이름, 너무 긴 글 → 422 INVALID_FIELD
 * path는 오류 응답의 field에 그대로 들어간다 (예: "goal.targetAmount", "budget.CAFE").
 */
public final class JsonFields {

    private JsonFields() {
    }

    /** 필수 값. 없거나 null이면 INVALID_FIELD. */
    public static JsonNode required(JsonNode parent, String name, String path) {
        JsonNode value = parent.path(name);
        if (value.isMissingNode() || value.isNull()) {
            throw new ApiException(ErrorCode.INVALID_FIELD, "필수 값을 입력해 주세요.", path);
        }
        return value;
    }

    /** 필수 객체. */
    public static JsonNode object(JsonNode parent, String name, String path) {
        JsonNode value = required(parent, name, path);
        if (!value.isObject()) {
            throw new ApiException(ErrorCode.INVALID_FIELD, "형식을 확인해 주세요.", path);
        }
        return value;
    }

    /** 필수 금액. 원 단위 정수이고 min 이상, 공통 상한 이하여야 한다. */
    public static long amount(JsonNode parent, String name, String path, long min) {
        return amount(parent, name, path, min, "금액은 " + min + "원 이상 입력해 주세요.");
    }

    /** 필수 금액. min보다 작으면 tooSmallMessage로 응답한다. */
    public static long amount(JsonNode parent, String name, String path, long min, String tooSmallMessage) {
        JsonNode value = required(parent, name, path);
        if (!value.isIntegralNumber() || !value.canConvertToLong()) {
            throw new ApiException(ErrorCode.INVALID_AMOUNT, "금액은 원 단위 정수로 입력해 주세요.", path);
        }
        long amount = value.longValue();
        if (amount < min) {
            throw new ApiException(ErrorCode.INVALID_AMOUNT, tooSmallMessage, path);
        }
        return MoneyLimits.check(amount, path);
    }

    /** 경로의 ID (expenseId 등). 양의 정수가 아니면 422 INVALID_FIELD. */
    public static long pathId(String value, String name) {
        if (value != null && value.matches("[1-9][0-9]{0,18}")) {
            try {
                return Long.parseLong(value);
            } catch (NumberFormatException e) {
                // 범위를 넘는 값도 아래와 같은 오류로 응답한다.
            }
        }
        throw new ApiException(ErrorCode.INVALID_FIELD, "ID를 확인해 주세요.", name);
    }

    /** 필수 글자. blankAllowed가 false면 공백이나 비표시 문자만 있는 값도 거절한다. */
    public static String text(JsonNode parent, String name, String path, int maxLength, boolean blankAllowed) {
        return checkText(required(parent, name, path), path, maxLength, blankAllowed);
    }

    /** 선택 글자 (메모). 없거나 null이면 빈 문자열. */
    public static String optionalText(JsonNode parent, String name, String path, int maxLength) {
        JsonNode value = parent.path(name);
        if (value.isMissingNode() || value.isNull()) {
            return "";
        }
        return checkText(value, path, maxLength, true);
    }

    private static String checkText(JsonNode value, String path, int maxLength, boolean blankAllowed) {
        if (!value.isString()) {
            throw new ApiException(ErrorCode.INVALID_FIELD, "글자로 입력해 주세요.", path);
        }
        String text = value.asString();
        if (!blankAllowed && NameValidator.isBlank(text)) {
            throw new ApiException(ErrorCode.INVALID_FIELD, "공백만 입력할 수 없습니다.", path);
        }
        if (text.codePointCount(0, text.length()) > maxLength) {
            throw new ApiException(ErrorCode.INVALID_FIELD, maxLength + "자 이하로 입력해 주세요.", path);
        }
        return text;
    }

    /** 필수 날짜 YYYY-MM-DD. 2026-02-30 같은 없는 날짜는 INVALID_DATE. */
    public static LocalDate date(JsonNode parent, String name, String path) {
        JsonNode value = required(parent, name, path);
        if (value.isString()) {
            try {
                return LocalDate.parse(value.asString(), DateTimeFormatter.ISO_LOCAL_DATE);
            } catch (DateTimeParseException e) {
                // 아래에서 같은 오류로 응답한다.
            }
        }
        throw new ApiException(ErrorCode.INVALID_DATE, "날짜는 YYYY-MM-DD 형식의 실제 날짜로 입력해 주세요.", path);
    }

    /** 필수 코드 (항목, 우선순위 등). 대문자 이름과 정확히 같아야 한다. */
    public static <E extends Enum<E>> E code(JsonNode parent, String name, String path, Class<E> type) {
        JsonNode value = required(parent, name, path);
        if (value.isString()) {
            try {
                return Enum.valueOf(type, value.asString());
            } catch (IllegalArgumentException e) {
                // 아래에서 같은 오류로 응답한다.
            }
        }
        throw new ApiException(ErrorCode.INVALID_FIELD, "알 수 없는 코드입니다.", path);
    }
}
