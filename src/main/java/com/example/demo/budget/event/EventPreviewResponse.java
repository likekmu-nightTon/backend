package com.example.demo.budget.event;

import com.example.demo.budget.MonthlyCalculation.Option;

import java.util.List;

public record EventPreviewResponse(long version, Status status, long availableBefore,
		long availableBeforeAdjustment, long shortfall, List<Option> options) {

	public enum Status { WITHIN_BUDGET, OVER_BUDGET }

	public EventPreviewResponse {
		options = List.copyOf(options);
	}
}
