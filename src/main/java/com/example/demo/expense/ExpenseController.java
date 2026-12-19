package com.example.demo.expense;

import static com.example.demo.common.json.JsonFields.pathId;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.example.demo.budget.MonthlyCalculation.Warning;
import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.month.MonthChange;
import com.example.demo.month.MonthChange.AddExpense;
import com.example.demo.month.MonthChange.DeleteExpense;
import com.example.demo.month.MonthChange.UpdateExpense;
import com.example.demo.month.MonthStore;
import com.example.demo.month.SaveResult;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import tools.jackson.databind.JsonNode;

/**
 * A05 POST /expenses, A06 PUT /expenses/{expenseId}, A07 DELETE /expenses/{expenseId} (명세서 5절).
 * 예산을 넘어도 지출은 저장하고, 저장 후 초과 중인 모든 항목을 warnings로 돌려준다.
 */
@RestController
public class ExpenseController {

    private final MonthStore store;
    private final MonthlyCalculator calculator;

    public ExpenseController(MonthStore store, MonthlyCalculator calculator) {
        this.store = store;
        this.calculator = calculator;
    }

    @PostMapping("/api/v1/months/{month}/expenses")
    @ResponseStatus(HttpStatus.CREATED)
    public ExpenseResponse create(@PathVariable String month,
                                  @RequestHeader("X-Plan-Version") long version,
                                  @RequestBody JsonNode body) {
        ExpenseRequest req = ExpenseRequest.parse(month, body);
        return save(month, version, new AddExpense(req.date(), req.category(), req.amount(), req.memo()));
    }

    @PutMapping("/api/v1/months/{month}/expenses/{expenseId}")
    public ExpenseResponse update(@PathVariable String month,
                                  @PathVariable String expenseId,
                                  @RequestHeader("X-Plan-Version") long version,
                                  @RequestBody JsonNode body) {
        long id = pathId(expenseId, "expenseId");
        ExpenseRequest req = ExpenseRequest.parse(month, body);
        return save(month, version, new UpdateExpense(id, req.date(), req.category(), req.amount(), req.memo()));
    }

    @DeleteMapping("/api/v1/months/{month}/expenses/{expenseId}")
    public ExpenseResponse delete(@PathVariable String month,
                                  @PathVariable String expenseId,
                                  @RequestHeader("X-Plan-Version") long version) {
        return save(month, version, new DeleteExpense(pathId(expenseId, "expenseId")));
    }

    private ExpenseResponse save(String month, long version, MonthChange change) {
        SaveResult result = store.saveMonth(month, version, List.of(change));
        List<Warning> warnings = calculator.calculate(store.loadMonth(month)).warnings();
        return new ExpenseResponse(result.version(), result.targetId(), warnings);
    }

    /** {"version": n, "expenseId": id, "warnings": [...]}. */
    @JsonPropertyOrder({"version", "expenseId", "warnings"})
    public record ExpenseResponse(long version, long expenseId, List<Warning> warnings) {}
}
