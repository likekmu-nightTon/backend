package com.example.demo.budget.event;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthlyCalculation.Option;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

public record EventPreviewResponse(long version, Status status, long availableBefore,
		long availableBeforeAdjustment, long shortfall, List<Option> options,
		@JsonInclude(JsonInclude.Include.NON_NULL) CategoryImpact categoryImpact) {

	public enum Status { WITHIN_BUDGET, OVER_BUDGET, UNESTIMATED }

	public record CategoryImpact(Category category, long remainingBefore, long remainingAfter,
			long categoryShortfall, long monthlyShortfall) {}

	public EventPreviewResponse(long version, Status status, long before, long after, long shortfall, List<Option> options) {
		this(version, status, before, after, shortfall, options, null);
	}

	public EventPreviewResponse {
		options = List.copyOf(options);
	}
}
