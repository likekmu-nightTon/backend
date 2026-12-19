package com.example.demo.budget.plan;

import com.example.demo.budget.Category;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

public record PlanPreviewResponse(Map<Category, Long> budget, long lastTotal, long budgetTotal) {
	public PlanPreviewResponse {
		budget = Collections.unmodifiableMap(new EnumMap<>(budget));
	}
}
