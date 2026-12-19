package com.example.demo.plan;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot.Goal;
import com.example.demo.budget.MonthSnapshot.Plan;
import com.example.demo.budget.MonthSnapshot.Priority;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 응답 JSON의 plan 객체 (A01의 plan, A02 응답). 명세서 4절 예시와 같은 순서로 내보낸다.
 * 항목 순서는 FOOD, TRANSIT, SUBSCRIPTION, SHOPPING, CAFE, DAILY, HOBBY.
 */
@JsonPropertyOrder({"income", "last", "priority", "budget", "goal"})
@JsonInclude(JsonInclude.Include.ALWAYS)
public record PlanView(
        IncomeView income,
        Map<Category, Long> last,
        Map<Category, Priority> priority,
        Map<Category, Long> budget,
        @Schema(description = "저축 목표가 없으면 null")
        @Nullable GoalView goal) {

    @JsonPropertyOrder({"allowance", "partTime", "other"})
    public record IncomeView(long allowance, long partTime, long other) {}

    @JsonPropertyOrder({"name", "targetDate", "targetAmount", "savedAmount", "monthlySaving"})
    public record GoalView(String name, @Nullable LocalDate targetDate, long targetAmount, long savedAmount,
            long monthlySaving) {}

    public static PlanView of(Plan plan) {
        if (plan == null) {
            return null;
        }
        Goal goal = plan.goal();
        return new PlanView(
                new IncomeView(plan.income().allowance(), plan.income().partTime(), plan.income().other()),
                new EnumMap<>(plan.last()),
                new EnumMap<>(plan.priority()),
                new EnumMap<>(plan.budget()),
                goal == null ? null : new GoalView(goal.name(), goal.targetDate(), goal.targetAmount(),
                        goal.savedAmount(), goal.monthlySaving()));
    }
}
