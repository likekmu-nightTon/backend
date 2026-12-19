package com.example.demo.finance;

import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.finance.Finance.Dashboard;
import com.example.demo.month.MonthStore;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Tag(name = "월간 통합 조회")
@RestController
@RequestMapping("/api/v1/months/{month}")
public class RecordController {
    private final FinanceRepository finance;
    private final MonthStore store;
    private final MonthlyCalculator calculator;
    private final SavingsService savings;
    private final GoalRepository goals;
    private final AutoSavingService auto;

    public RecordController(FinanceRepository finance, MonthStore store, MonthlyCalculator calculator,
                            SavingsService savings, GoalRepository goals, AutoSavingService auto) {
        this.finance = finance;
        this.store = store;
        this.calculator = calculator;
        this.savings = savings;
        this.goals = goals;
        this.auto = auto;
    }

    @GetMapping("/finance")
    @Operation(summary = "월별 추가 수입·고정비·저축 목표·추천 요약")
    @Transactional(readOnly = true)
    public Dashboard dashboard(@PathVariable String month) {
        var snapshot = store.loadMonth(month);
        var accounts = goals.accounts(month);
        return new Dashboard(snapshot.version(), snapshot.plan() == null ? null : snapshot.plan().extras(),
                accounts.stream().map(a -> a.view(a == accounts.getFirst())).toList(), finance.incomes(month),
                finance.fixedExpenses(month, snapshot.plan() != null), auto.setting(month), savings.tips(month, snapshot));
    }

    public enum Filter { ALL, INCOME, EXPENSE }
    public record Entry(String kind, long id, LocalDate date, String name, String category, long amount,
                        Long goalId, String startTime) {}
    public record Records(long version, long incomeTotal, long baseIncome, long expenseTotal, List<Entry> items) {}

    @GetMapping("/records")
    @Operation(summary = "월별 수입·일반 지출·정산 내역", description = "필터와 무관하게 월 합계를 제공합니다. 날짜 없는 기본 수입은 baseIncome으로 반환합니다.")
    @Transactional(readOnly = true)
    public Records records(@PathVariable String month, @RequestParam(defaultValue = "ALL") Filter filter) {
        var snapshot = store.loadMonth(month);
        if (snapshot.plan() == null) return new Records(0, 0, 0, 0, List.of());
        var summary = calculator.calculate(snapshot).summary();
        var items = new ArrayList<Entry>();
        if (filter != Filter.EXPENSE) {
            for (var i : finance.incomes(month)) {
                items.add(new Entry("INCOME", i.incomeId(), i.date(), i.name(), i.category().name(),
                        i.amount(), i.goalId(), null));
            }
        }
        if (filter != Filter.INCOME) {
            for (var e : snapshot.expenses()) {
                items.add(new Entry("EXPENSE", e.expenseId(), e.date(), e.memo(), e.category().name(), e.amount(), null, null));
            }
            for (var e : snapshot.events()) {
                if (e.actualAmount() != null) items.add(new Entry("EVENT", e.eventId(), e.date(), e.title(), e.category(),
                        e.actualAmount(), null, e.startTime()));
            }
        }
        items.sort(Comparator.comparing(Entry::date).reversed().thenComparing(Entry::kind)
                .thenComparing(Comparator.comparingLong(Entry::id).reversed()));
        return new Records(snapshot.version(), summary.incomeTotal(),
                summary.incomeTotal() - snapshot.plan().extras().additionalIncome(), summary.actualSpent(), items);
    }
}
