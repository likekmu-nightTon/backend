package com.example.demo.budget.event;

import com.example.demo.budget.web.AdjustmentException;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;

import static com.example.demo.budget.web.AdjustmentException.Code.INVALID_FIELD;

public record EventSaveRequest(String title, LocalDate date, long expectedAmount, String optionCode) {

	static EventSaveRequest from(String month, JsonNode body) {
		var details = EventDetails.from(month, body);
		var code = body.path("optionCode");
		if (!code.isString() || code.asString().isBlank()) {
			throw new AdjustmentException(INVALID_FIELD, "일정에 적용할 선택지를 입력해 주세요.", "optionCode");
		}
		if (body.size() != 4) {
			throw new AdjustmentException(INVALID_FIELD, "일정명, 날짜, 예상 금액, 선택지 코드만 보내 주세요.", null);
		}
		return new EventSaveRequest(details.title(), details.date(), details.expectedAmount(), code.asString());
	}

	EventPreviewRequest toPreview(Long eventId) {
		var action = eventId == null ? EventPreviewRequest.Action.CREATE : EventPreviewRequest.Action.UPDATE;
		return new EventPreviewRequest(action, eventId, title, date, expectedAmount);
	}
}
