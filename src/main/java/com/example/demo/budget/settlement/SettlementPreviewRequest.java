package com.example.demo.budget.settlement;

import com.example.demo.budget.web.AdjustmentException;
import com.example.demo.common.money.MoneyLimits;
import tools.jackson.databind.JsonNode;

import static com.example.demo.budget.web.AdjustmentException.Code.INVALID_AMOUNT;
import static com.example.demo.budget.web.AdjustmentException.Code.INVALID_FIELD;

public record SettlementPreviewRequest(long actualAmount) {

	static SettlementPreviewRequest from(JsonNode body) {
		long amount = readActualAmount(body);
		if (body.size() != 1) {
			throw new AdjustmentException(INVALID_FIELD, "정산 미리보기에는 실제 지출 금액만 보내 주세요.", null);
		}
		return new SettlementPreviewRequest(amount);
	}

	static long readActualAmount(JsonNode body) {
		var amount = body.path("actualAmount");
		if (amount.isMissingNode() || amount.isNull()) {
			throw new AdjustmentException(INVALID_FIELD, "실제 지출 금액을 입력해 주세요.", "actualAmount");
		}
		if (!amount.isIntegralNumber() || !amount.canConvertToLong() || amount.longValue() < 0) {
			throw new AdjustmentException(INVALID_AMOUNT, "실제 지출은 0원 이상의 정수로 입력해 주세요.", "actualAmount");
		}
		return MoneyLimits.check(amount.longValue(), "actualAmount");
	}
}
