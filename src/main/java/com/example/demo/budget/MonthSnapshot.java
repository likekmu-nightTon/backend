package com.example.demo.budget;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * loadMonth가 같은 월에서 읽은 데이터. 최초 계획을 저장하기 전에는 plan이 null이다.
 * 감액과 복구는 이미 plan에 반영되어 있으므로 eventCuts는 계산 시 다시 차감하지 않는다.
 */
public record MonthSnapshot(
		long version,
		Plan plan,
		List<Expense> expenses,
		List<Event> events,
		List<EventCut> eventCuts
) {
	public MonthSnapshot {
		expenses = List.copyOf(expenses);
		events = List.copyOf(events);
		eventCuts = List.copyOf(eventCuts);
	}

	public record Plan(
			Income income,
			Map<Category, Long> last,
			Map<Category, Priority> priority,
			Map<Category, Long> budget,
			Goal goal,
			Extras extras
	) {
		public Plan(Income income, Map<Category, Long> last, Map<Category, Priority> priority,
				Map<Category, Long> budget, Goal goal) {
			this(income, last, priority, budget, goal, Extras.EMPTY);
		}

		public Plan {
			if (extras == null) extras = Extras.EMPTY;
			last = Map.copyOf(last);
			priority = Map.copyOf(priority);
			budget = Map.copyOf(budget);
			if (!budget.keySet().equals(Category.planKeys(budget.containsKey(Category.CAFE), budget.containsKey(Category.SOCIAL)))
					|| !budget.keySet().equals(priority.keySet()) || !budget.keySet().equals(last.keySet())) {
				throw new IllegalArgumentException("월 예산에는 모든 소비 항목이 필요합니다.");
			}
		}
	}

	public enum Priority {
		ESSENTIAL, KEEP, REDUCE, INCREASE
	}

	public record Extras(long additionalIncome, long fixedCost, long otherMonthlySaving, long deposited,
			Map<Category, Long> includedFixed) {
		public static final Extras EMPTY = new Extras(0, 0, 0, 0, Map.of());

		public Extras {
			includedFixed = Map.copyOf(includedFixed);
		}

		public long variableBudget(Category category, long budget) {
			return Math.max(0, budget - includedFixed.getOrDefault(category, 0L));
		}
	}

	public record Income(long allowance, long partTime, long other) {}

	public record Goal(String name, LocalDate targetDate, long targetAmount,
			long savedAmount, long monthlySaving) {}

	public record Expense(long expenseId, LocalDate date, Category category, long amount, String memo) {}

	/** actualAmount가 null이면 예정, 0원을 포함한 금액이 있으면 정산 완료다. */
	public record Event(long eventId, String title, LocalDate date, Long expectedAmount, Long actualAmount,
			String category, String startTime, String googleEventId) {
		public Event(long eventId, String title, LocalDate date, long expectedAmount, Long actualAmount) {
			this(eventId, title, date, expectedAmount, actualAmount, null, null, null);
		}

		public long cost() {
			return actualAmount != null ? actualAmount : expectedAmount == null ? 0L : expectedAmount;
		}
	}

	public record EventCut(long eventId, Category category, long cutAmount, long restoredAmount) {}
}
