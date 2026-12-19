package com.example.demo.budget.settlement;

import com.example.demo.budget.web.AdjustmentException;
import tools.jackson.databind.JsonNode;

import static com.example.demo.budget.web.AdjustmentException.Code.INVALID_FIELD;

public record SettlementRequest(long actualAmount, String optionCode) {

	static SettlementRequest from(JsonNode body) {
		long amount = SettlementPreviewRequest.readActualAmount(body);
		var code = body.path("optionCode");
		if (!code.isString() || code.asString().isBlank()) {
			throw new AdjustmentException(INVALID_FIELD, "정산에 적용할 선택지를 입력해 주세요.", "optionCode");
		}
		if (body.size() != 2) {
			throw new AdjustmentException(INVALID_FIELD, "실제 지출 금액과 선택지 코드만 보내 주세요.", null);
		}
		return new SettlementRequest(amount, code.asString());
	}
}
