package com.example.demo.budget.adjustment;

import com.example.demo.budget.Category;
import com.example.demo.budget.web.AdjustmentException;
import tools.jackson.databind.JsonNode;
import com.example.demo.common.json.JsonFields;
import java.util.LinkedHashMap;
import java.util.Map;

import static com.example.demo.budget.web.AdjustmentException.Code.INVALID_FIELD;

public record AdjustmentRequest(Category category, String optionCode, Map<String, Long> allocations) {
	public AdjustmentRequest(Category category, String optionCode) {
		this(category, optionCode, Map.of());
	}

	static AdjustmentRequest from(JsonNode body) {
		Category category;
		try {
			category = Category.valueOf(body.path("category").asString(""));
		} catch (IllegalArgumentException e) {
			throw new AdjustmentException(INVALID_FIELD, "소비 항목을 확인해 주세요.", "category");
		}
		if (body.has("allocations")) {
			var items = body.path("allocations");
			if (body.size() != 2 || !items.isArray() || items.isEmpty()) {
				throw new AdjustmentException(INVALID_FIELD, "단일 선택 또는 분할 배분 중 하나를 입력해 주세요.", "allocations");
			}
			var allocations = new LinkedHashMap<String, Long>();
			for (var item : items) {
				var key = JsonFields.text(item, "optionCode", "allocations.optionCode", 40, false);
				long amount = JsonFields.amount(item, "amount", "allocations.amount", 1);
				if (item.size() != 2 || allocations.putIfAbsent(key, amount) != null) {
					throw new AdjustmentException(INVALID_FIELD, "같은 항목을 중복 적용할 수 없습니다.", "allocations");
				}
			}
			return new AdjustmentRequest(category, null, Map.copyOf(allocations));
		}
		var code = body.path("optionCode");
		if (!code.isString() || code.asString().isBlank()) {
			throw new AdjustmentException(INVALID_FIELD, "조정안을 선택해 주세요.", "optionCode");
		}
		// 변경 금액은 저장 직전의 지출 누계로만 결정한다.
		if (body.size() != 2) {
			throw new AdjustmentException(INVALID_FIELD, "category와 optionCode만 보내 주세요.", null);
		}
		return new AdjustmentRequest(category, code.asString());
	}
}
