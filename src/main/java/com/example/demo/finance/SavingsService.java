package com.example.demo.finance;

import com.example.demo.budget.AdjustmentOptionGenerator;
import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.common.error.ApiException;
import com.example.demo.common.money.MoneyLimits;
import com.example.demo.common.month.Months;
import com.example.demo.finance.Finance.*;
import com.example.demo.finance.FinanceInput.Funding;
import com.example.demo.month.MonthChange;
import com.example.demo.month.MonthStore;
import com.example.demo.month.SaveResult;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

import static com.example.demo.budget.AdjustmentOptionGenerator.canCut;
import static com.example.demo.common.error.ErrorCode.*;
import static com.example.demo.common.json.JsonFields.code;

@Service
public class SavingsService {
    private final GoalRepository goals;
    private final MonthStore store;
    private final MonthlyCalculator calculator;
    private final JdbcTemplate jdbc;

    public SavingsService(GoalRepository goals, MonthStore store, MonthlyCalculator calculator, JdbcTemplate jdbc) {
        this.goals = goals;
        this.store = store;
        this.calculator = calculator;
        this.jdbc = jdbc;
    }

    List<Tip> tips(String month, MonthSnapshot snapshot) {
        if (snapshot.plan() == null) return List.of();
        var used = jdbc.queryForList("SELECT tip_id FROM goal_deposits WHERE `month` = ? AND tip_id IS NOT NULL",
                String.class, month);
        var result = new ArrayList<Tip>();
        for (var item : calculator.calculate(snapshot).categories()) {
            var category = item.category();
            String id = "CUT_" + category;
            if (used.contains(id) || !canCut(snapshot.plan(), item, 1)) continue;
            long step = switch (category) {
                case FOOD, SHOPPING -> 20_000;
                default -> 10_000;
            };
            long last = snapshot.plan().last().get(category);
            long amount = Math.min(item.remaining(), last == 0 ? step : Math.min(step, Math.max(1, last / 5)));
            String title = AdjustmentOptionGenerator.cutLabel(category, amount, "카페 방문");
            result.add(new Tip(id, category, title, amount, item.remaining()));
        }
        return result;
    }

    public record Comparison(Category category, long lastMonth, long budget, long spent, long remaining,
                             long projected, long difference, @Nullable BigDecimal usageRate) {}

    List<Comparison> comparison(String month, MonthSnapshot snapshot) {
        if (snapshot.plan() == null) return List.of();
        YearMonth period = Months.parse(month);
        var now = Months.today();
        return calculator.calculate(snapshot).categories().stream().map(c -> {
            long budget = c.budget();
            long last = snapshot.plan().last().get(c.category());
            long projected = c.spent();
            if (period.equals(YearMonth.from(now))) projected = c.spent() * period.lengthOfMonth() / now.getDayOfMonth();
            else if (period.isAfter(YearMonth.from(now))) projected = Math.max(budget, c.spent());
            var rate = budget == 0 ? null : BigDecimal.valueOf(c.spent()).movePointRight(2)
                    .divide(BigDecimal.valueOf(budget), 1, RoundingMode.HALF_UP);
            return new Comparison(c.category(), last, budget, c.spent(), c.remaining(), projected, projected - last, rate);
        }).toList();
    }

    SaveResult create(String month, long version, JsonNode body) {
        var goal = FinanceInput.goal(body, null);
        var category = code(body, "category", "category", GoalCategory.class);
        long id = goals.nextId(month, version + 1);
        return fund(month, version, id, FinanceInput.funding(body), false,
                () -> goals.create(month, id, category, goal, goals.accounts(month).isEmpty()));
    }

    SaveResult update(String month, long version, long id, JsonNode body) {
        if (body.has("cuts") || body.has("fromSpare") || body.has("fromPlanned")) throw new ApiException(INVALID_FIELD, "적립 API를 사용해 주세요.", "cuts");
        return store.saveMonth(month, version, List.of(), () -> {
            var existing = goals.require(month, id);
            goals.edit(month, existing, code(body, "category", "category", GoalCategory.class),
                    FinanceInput.goal(body, existing.goal()));
            return id;
        });
    }

    SaveResult deposit(String month, long version, long id, JsonNode body, boolean onlyTips) {
        return fund(month, version, id, FinanceInput.funding(body), onlyTips, null);
    }

    private SaveResult fund(String month, long version, long id, Funding input, boolean onlyTips, Runnable create) {
        var snapshot = store.loadMonth(month);
        if (snapshot.plan() == null) throw new ApiException(PLAN_REQUIRED);
        if (snapshot.version() != version) throw new ApiException(STALE_VERSION);
        var target = create == null ? goals.require(month, id) : null;
        if (input.fromPlanned() > 0 && (onlyTips || target == null || input.fromPlanned() > target.goal().monthlySaving())) {
            throw new ApiException(INVALID_OPTION, "해당 목표의 남은 월 저축 계획액을 확인해 주세요.", "fromPlanned");
        }
        if (input.cuts().isEmpty() && input.fromSpare() == 0 && input.fromPlanned() == 0 && create == null) {
            throw new ApiException(INVALID_AMOUNT, "적립할 금액 또는 절감 항목을 선택해 주세요.", "fromSpare");
        }
        var result = calculator.calculate(snapshot);
        if (input.fromSpare() > Math.max(0, result.summary().available()) || (onlyTips && input.fromSpare() > 0)) {
            throw new ApiException(INVALID_OPTION, "사용할 수 있는 여유 금액을 확인해 주세요.", "fromSpare");
        }
        var options = tips(month, snapshot);
        var changes = new ArrayList<MonthChange>();
        long total = MoneyLimits.add(input.fromSpare(), input.fromPlanned(), "fromPlanned");
        for (var cut : input.cuts()) {
            var balance = result.categories().stream().filter(c -> c.category() == cut.category()).findFirst()
                    .orElseThrow(() -> new ApiException(INVALID_OPTION, "계획에 있는 항목을 선택해 주세요.", "cuts.category"));
            if (!canCut(snapshot.plan(), balance, cut.amount())) throw new ApiException(INVALID_OPTION, null, "cuts");
            if ((onlyTips || cut.tipId() != null) && options.stream().noneMatch(t -> t.category() == cut.category()
                    && t.tipId().equals(cut.tipId()) && t.amount() == cut.amount())) {
                throw new ApiException(INVALID_OPTION, "추천 항목과 금액을 다시 확인해 주세요.", "cuts.tipId");
            }
            total = MoneyLimits.add(total, cut.amount(), "cuts.amount");
            changes.add(new MonthChange.ChangeBudget(cut.category(), -cut.amount()));
        }
        var period = Months.parse(month);
        LocalDate today = Months.today();
        LocalDate date = today.isBefore(period.atDay(1)) ? period.atDay(1) :
                today.isAfter(period.atEndOfMonth()) ? period.atEndOfMonth() : today;
        return store.saveMonth(month, version, changes, () -> {
            if (create != null) create.run();
            if (input.fromPlanned() > 0) {
                goals.transferPlanned(month, id, input.fromPlanned(), date);
            }
            if (input.fromSpare() > 0) goals.deposit(month, id, "SPARE", null, input.fromSpare(), date, null);
            for (var cut : input.cuts()) {
                goals.deposit(month, id, cut.tipId() == null ? "CUT" : "TIP",
                        cut.category().name(), cut.amount(), date, cut.tipId());
            }
            if (input.fromSpare() > 0 && calculator.calculate(store.loadMonth(month)).summary().available() < 0) {
                throw new ApiException(INVALID_OPTION, "월 저축 계획을 반영한 여유 금액이 부족합니다.", "fromSpare");
            }
            return id;
        });
    }
}
