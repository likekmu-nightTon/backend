package com.example.demo.budget.settlement;

import com.example.demo.budget.MonthlyCalculation.Option;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

public record SettlementPreviewResponse(long version, long eventId, Status status,
		@Schema(types = {"integer", "null"}, description = "예상 미입력은 null") Long expectedAmount,
		long actualAmount,
		@Schema(types = {"integer", "null"}, description = "예상액이 없으면 비교하지 않음") Long difference,
		@Schema(types = {"integer", "null"}, description = "정산 전 여유 금액. 기존 데이터로 계산한 잔액이 long 범위를 벗어나면 null")
		Long availableBefore, long availableBeforeAdjustment,
		long shortfall, List<Option> options) {

	public enum Status { UNDER, EXACT, OVER, UNESTIMATED }

	public SettlementPreviewResponse {
		options = List.copyOf(options);
	}
}
