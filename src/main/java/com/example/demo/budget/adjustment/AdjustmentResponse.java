package com.example.demo.budget.adjustment;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record AdjustmentResponse(long version, Long recoveredAmount, Long leftoverAmount,
		AdjustmentRequest.Leftover leftover) {
	public AdjustmentResponse(long version) {
		this(version, null, null, null);
	}
}
