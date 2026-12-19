package com.example.demo.budget.adjustment;

import com.example.demo.budget.Category;
import com.example.demo.budget.web.AdjustmentException;
import tools.jackson.databind.JsonNode;

import static com.example.demo.budget.web.AdjustmentException.Code.INVALID_FIELD;

public record AdjustmentRequest(Category category, String optionCode) {

	static AdjustmentRequest from(JsonNode body) {
		Category category;
		try {
			category = Category.valueOf(body.path("category").asString(""));
		} catch (IllegalArgumentException e) {
			throw new AdjustmentException(INVALID_FIELD, "소비 항목을 확인해 주세요.", "category");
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
