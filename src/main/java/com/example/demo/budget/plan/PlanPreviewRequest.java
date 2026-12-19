package com.example.demo.budget.plan;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot.Priority;
import tools.jackson.databind.JsonNode;

import java.util.EnumMap;
import java.util.Map;

public record PlanPreviewRequest(Map<Category, Long> last, Map<Category, Priority> priority) {

	public PlanPreviewRequest {
		last = Map.copyOf(last);
		priority = Map.copyOf(priority);
	}

	// 숫자 문자열이나 소수가 long으로 자동 변환되기 전에 JSON의 값 타입을 검사한다.
	static PlanPreviewRequest from(JsonNode body) {
		var amounts = requireObject(body, "last");
		var priorities = requireObject(body, "priority");
		var last = new EnumMap<Category, Long>(Category.class);
		var priority = new EnumMap<Category, Priority>(Category.class);
		for (Category category : Category.planKeys(amounts.has("CAFE"), amounts.has("SOCIAL"))) {
			String key = category.name();
			var amount = amounts.path(key);
			if (amount.isMissingNode() || amount.isNull()) {
				throw new PlanPreviewException("INVALID_FIELD", "지난달 지출을 입력해 주세요.", "last." + key);
			}
			if (!amount.isIntegralNumber() || !amount.canConvertToLong() || amount.longValue() < 0) {
				throw new PlanPreviewException("INVALID_AMOUNT", "금액은 0원 이상의 정수로 입력해 주세요.", "last." + key);
			}
			last.put(category, amount.longValue());
			priority.put(category, readPriority(priorities.path(key), key));
		}
		if (amounts.size() != last.size() || priorities.size() != priority.size()) {
			String field = amounts.size() != last.size() ? "last" : "priority";
			throw new PlanPreviewException("INVALID_FIELD", "동일한 소비 항목만 입력해 주세요.", field);
		}
		return new PlanPreviewRequest(last, priority);
	}

	private static JsonNode requireObject(JsonNode body, String field) {
		var value = body.path(field);
		if (!value.isObject()) {
			throw new PlanPreviewException("INVALID_FIELD", "항목별 값을 입력해 주세요.", field);
		}
		return value;
	}

	private static Priority readPriority(JsonNode value, String key) {
		try {
			return Priority.valueOf(value.isString() ? value.asString() : "");
		} catch (IllegalArgumentException exception) {
			throw new PlanPreviewException("INVALID_FIELD", "소비 우선순위를 확인해 주세요.", "priority." + key);
		}
	}
}
