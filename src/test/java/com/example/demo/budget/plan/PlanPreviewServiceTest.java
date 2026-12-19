package com.example.demo.budget.plan;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot.Priority;
import com.example.demo.common.money.MoneyLimits;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.EnumMap;
import java.util.Map;

import static com.example.demo.budget.Category.*;
import static com.example.demo.budget.MonthSnapshot.Priority.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlanPreviewServiceTest {

	private final PlanPreviewService service = new PlanPreviewService();

	private static PlanPreviewRequest uniform(long amount, Priority choice) {
		var last = new EnumMap<Category, Long>(Category.class);
		var priority = new EnumMap<Category, Priority>(Category.class);
		for (Category category : Category.planKeys(true, false)) {
			last.put(category, amount);
			priority.put(category, choice);
		}
		return new PlanPreviewRequest(last, priority);
	}

	@ParameterizedTest
	@EnumSource(value = Priority.class, names = {"ESSENTIAL", "KEEP"})
	void maintainsAllAmounts(Priority choice) {
		var input = uniform(50_000, choice);
		var result = service.preview(input);
		assertThat(result.budget()).isEqualTo(input.last());
		assertThat(result.budgetTotal()).isEqualTo(350_000L);
		assertThat(result.lastTotal()).isEqualTo(350_000L);
	}

	@Test
	void increasesEachCategoryByItsOwnStepStartingAtZero() {
		var result = service.preview(uniform(0, INCREASE));
		assertThat(result.budget()).isEqualTo(Map.of(
				FOOD, 20_000L, SHOPPING, 20_000L, CAFE, 20_000L,
				TRANSIT, 10_000L, SUBSCRIPTION, 10_000L, DAILY, 10_000L, HOBBY, 10_000L));
		assertThat(result.lastTotal()).isZero();
		assertThat(result.budgetTotal()).isEqualTo(100_000L);
	}

	@Test
	void reducesByOneStepWithoutChangingLastMonth() {
		var input = uniform(30_000, REDUCE);
		var first = service.preview(input);
		assertThat(first.budget()).isEqualTo(Map.of(
				FOOD, 10_000L, SHOPPING, 10_000L, CAFE, 10_000L,
				TRANSIT, 20_000L, SUBSCRIPTION, 20_000L, DAILY, 20_000L, HOBBY, 20_000L));
		assertThat(first.budgetTotal()).isEqualTo(110_000L);
		assertThat(service.preview(input)).isEqualTo(first);
		assertThat(input.last().values()).containsOnly(30_000L);
	}

	@Test
	void neverReducesBelowZero() {
		var result = service.preview(uniform(5_000, REDUCE));
		assertThat(result.budget()).containsEntry(CAFE, 0L);
		assertThat(result.budgetTotal()).isZero();
	}

	@Test
	void rejectsAPlanWhoseIncreaseWouldExceedTheMonthlyLimit() {
		assertThatThrownBy(() -> service.preview(uniform(MoneyLimits.MAX_WON / 7, INCREASE)))
				.isInstanceOf(PlanPreviewException.class);
	}

	@Test
	void rejectsTotalsThatWouldOverflow() {
		assertThatThrownBy(() -> service.preview(uniform(Long.MAX_VALUE, KEEP)))
				.isInstanceOf(PlanPreviewException.class)
				.hasMessageContaining("금액 범위");
	}
}
