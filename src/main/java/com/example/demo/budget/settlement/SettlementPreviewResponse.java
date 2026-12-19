package com.example.demo.budget.settlement;

import com.example.demo.budget.MonthlyCalculation.Option;

import java.util.List;

public record SettlementPreviewResponse(long version, long eventId, Status status, long expectedAmount,
		long actualAmount, long difference, long availableBefore, long availableBeforeAdjustment,
		long shortfall, List<Option> options) {

	public enum Status { UNDER, EXACT, OVER }

	public SettlementPreviewResponse {
		options = List.copyOf(options);
	}
}
