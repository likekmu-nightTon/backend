package com.example.demo.budget;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** 홈과 일반 지출 저장 응답에서 공통으로 사용하는 계산 결과. */
public record MonthlyCalculation(Summary summary, List<CategoryBalance> categories, List<Warning> warnings) {
	public MonthlyCalculation {
		categories = List.copyOf(categories);
		warnings = List.copyOf(warnings);
	}

	public record Summary(
			long incomeTotal,
			long budgetTotal,
			long livingCost,
			long eventCost,
			long actualSpent,
			long available,
			@Schema(types = {"integer", "null"}, format = "int64", description = "목표일까지 남은 일수. 저축 목표가 없으면 null")
			Long daysLeft,
			@Schema(types = {"number", "null"}, description = "현재 달성률(%). 저축 목표가 없으면 null")
			BigDecimal currentRate,
			@Schema(types = {"number", "null"}, description = "이번 달 저축 후 예상 달성률(%). 저축 목표가 없으면 null")
			BigDecimal projectedRate
	) {}

	public record CategoryBalance(Category category, long spent, long remaining,
			@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_DEFAULT)
			long reserved) {
		public CategoryBalance(Category category, long spent, long remaining) {
			this(category, spent, remaining, 0);
		}
		public long budget() {
			return spent + remaining + reserved;
		}
	}

	public record Warning(Category category, long budget, long spent, long excess,
			long available, List<Option> options) {
		public Warning {
			options = List.copyOf(options);
		}
	}

	public record Option(String code, String label, Map<Category, Long> budgetDelta,
			long savingDelta, long expectedDelta, long availableAfter,
			@Schema(types = {"number", "null"}, description = "선택지 적용 후 예상 달성률(%). 저축 목표가 없으면 null")
			BigDecimal projectedRateAfter) {
		public Option {
			budgetDelta = Map.copyOf(budgetDelta);
		}

		@com.fasterxml.jackson.annotation.JsonProperty
		@Schema(description = "여러 항목의 예산 감액 합계. 이동받는 항목의 증액은 제외합니다.")
		public long totalCutAmount() {
			return -budgetDelta.values().stream().filter(v -> v < 0).mapToLong(Long::longValue).sum();
		}
	}
}
