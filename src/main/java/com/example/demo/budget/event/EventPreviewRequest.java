package com.example.demo.budget.event;

import com.example.demo.budget.web.AdjustmentException;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;

import static com.example.demo.budget.web.AdjustmentException.Code.INVALID_FIELD;

public record EventPreviewRequest(Action action, Long eventId, String title, LocalDate date, Long expectedAmount,
		EventMetadata metadata) {
	public EventPreviewRequest(Action action, Long eventId, String title, LocalDate date, Long expectedAmount) {
		this(action, eventId, title, date, expectedAmount, null);
	}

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

		var details = EventDetails.from(month, body);
		var metadata = EventMetadata.from(body);
		requireSize(body, (action == Action.CREATE ? 3 : 4) + metadata.size() + (metadata.omittedEstimate() ? 0 : 1));
		return new EventPreviewRequest(action, id, details.title(), details.date(), details.expectedAmount(), metadata);
	}

	private static long readId(JsonNode id) {
		if (!id.isIntegralNumber() || !id.canConvertToLong() || id.longValue() <= 0) {
			throw new AdjustmentException(INVALID_FIELD, "일정 ID를 확인해 주세요.", "eventId");
		}
		return id.longValue();
	}

	private static void requireSize(JsonNode body, int size) {
		if (body.size() != size) {
			throw new AdjustmentException(INVALID_FIELD, "작업에 필요한 일정 정보만 보내 주세요.", null);
		}
	}
}
