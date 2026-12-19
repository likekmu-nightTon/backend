package com.example.demo.budget;

import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

import static com.example.demo.budget.AdjustmentException.Code.*;

public record EventPreviewRequest(Action action, Long eventId, String title, LocalDate date, Long expectedAmount) {

	public enum Action { CREATE, UPDATE, DELETE }

	static EventPreviewRequest from(String month, JsonNode body) {
		Action action;
		try {
			action = Action.valueOf(body.path("action").asString(""));
		} catch (IllegalArgumentException e) {
			throw new AdjustmentException(INVALID_FIELD, "일정 작업을 확인해 주세요.", "action");
		}
		Long id = action == Action.CREATE ? null : readId(body.path("eventId"));
		if (action == Action.DELETE) {
			requireSize(body, 2);
			return new EventPreviewRequest(action, id, null, null, null);
		}

		var title = body.path("title");
		if (!title.isString() || title.asString().isBlank()
				|| title.asString().codePointCount(0, title.asString().length()) > 100) {
			throw new AdjustmentException(INVALID_FIELD, "일정명은 1~100자로 입력해 주세요.", "title");
		}
		LocalDate date = readDate(month, body.path("date"));
		var amount = body.path("expectedAmount");
		if (amount.isMissingNode() || amount.isNull()) {
			throw new AdjustmentException(INVALID_FIELD, "예상 금액을 입력해 주세요.", "expectedAmount");
		}
		if (!amount.isIntegralNumber() || !amount.canConvertToLong() || amount.longValue() < 0) {
			throw new AdjustmentException(INVALID_AMOUNT, "예상 금액은 0원 이상의 정수로 입력해 주세요.", "expectedAmount");
		}
		requireSize(body, action == Action.CREATE ? 4 : 5);
		return new EventPreviewRequest(action, id, title.asString(), date, amount.longValue());
	}

	private static long readId(JsonNode id) {
		if (!id.isIntegralNumber() || !id.canConvertToLong() || id.longValue() <= 0) {
			throw new AdjustmentException(INVALID_FIELD, "일정 ID를 확인해 주세요.", "eventId");
		}
		return id.longValue();
	}

	private static LocalDate readDate(String month, JsonNode value) {
		if (value.isMissingNode() || value.isNull()) {
			throw new AdjustmentException(INVALID_FIELD, "일정 날짜를 입력해 주세요.", "date");
		}
		if (value.isString() && value.asString().startsWith(month + "-")) {
			try {
				return LocalDate.parse(value.asString());
			} catch (DateTimeParseException e) {
				// 잘못된 일자도 해당 월을 벗어난 경우와 같은 오류로 처리한다.
			}
		}
		throw new AdjustmentException(INVALID_DATE, "해당 월의 유효한 날짜를 입력해 주세요.", "date");
	}

	private static void requireSize(JsonNode body, int size) {
		if (body.size() != size) {
			throw new AdjustmentException(INVALID_FIELD, "작업에 필요한 일정 정보만 보내 주세요.", null);
		}
	}
}
