package com.example.demo.finance;

import com.example.demo.budget.Category;
import com.example.demo.finance.Finance.*;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** JSON 금액과 날짜는 FinanceInput에서 타입 변환 전에 검증한다. */
public final class FinanceSchemas {
    private FinanceSchemas() {}

    public record IncomeInput(LocalDate date, String name, IncomeCategory category, long amount, @Nullable Long goalId) {}
    public record FixedInput(String name, FixedCategory category, long amount, Cycle cycle,
            @Schema(description = "매주 월요일 0~일요일 6, 매달 1~31, 매년 생략하면 1일") Integer payDay,
            @Schema(description = "매년 결제 월 1~12") @Nullable Integer payMonth,
            @Schema(description = "교통비·구독비를 기존 카테고리 예산에 포함한 경우 true") Boolean includedInBudget) {}
    public record Cut(Category category, long amount, @Nullable String tipId) {}
    public record GoalCreate(String name, GoalCategory category, long targetAmount, @Nullable LocalDate targetDate,
                             Long savedAmount, Long monthlySaving, Long fromSpare, List<Cut> cuts) {}
    public record GoalEdit(String name, GoalCategory category, long targetAmount, @Nullable LocalDate targetDate,
                           Long savedAmount, Long monthlySaving) {}
    public record Deposit(Long fromSpare, Long fromPlanned, List<Cut> cuts) {}
    public record ApplyTips(List<Cut> cuts) {}
    public record AutoSetting(boolean enabled, @Nullable Long goalId) {}
}
