package com.example.demo.expense;

import static com.example.demo.common.json.JsonFields.pathId;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.example.demo.month.MonthChange.AddExpense;
import com.example.demo.month.MonthChange.DeleteExpense;
import com.example.demo.month.MonthChange.UpdateExpense;

import tools.jackson.databind.JsonNode;

/**
 * A05 POST /expenses, A06 PUT /expenses/{expenseId}, A07 DELETE /expenses/{expenseId} (명세서 5절).
 * 예산을 넘어도 지출은 저장하고, 저장 후 초과 중인 모든 항목을 warnings로 돌려준다.
 */
@RestController
public class ExpenseController {

    private final ExpenseService service;

    public ExpenseController(ExpenseService service) {
        this.service = service;
    }

    @PostMapping("/api/v1/months/{month}/expenses")
    @ResponseStatus(HttpStatus.CREATED)
    public ExpenseResponse create(@PathVariable String month,
                                  @RequestHeader("X-Plan-Version") long version,
                                  @RequestBody JsonNode body) {
        ExpenseRequest req = ExpenseRequest.parse(month, body);
        return service.save(month, version, new AddExpense(req.date(), req.category(), req.amount(), req.memo()));
    }

    @PutMapping("/api/v1/months/{month}/expenses/{expenseId}")
    public ExpenseResponse update(@PathVariable String month,
                                  @PathVariable String expenseId,
                                  @RequestHeader("X-Plan-Version") long version,
                                  @RequestBody JsonNode body) {
        long id = pathId(expenseId, "expenseId");
        ExpenseRequest req = ExpenseRequest.parse(month, body);
        return service.save(month, version, new UpdateExpense(id, req.date(), req.category(), req.amount(), req.memo()));
    }

    @DeleteMapping("/api/v1/months/{month}/expenses/{expenseId}")
    public ExpenseResponse delete(@PathVariable String month,
                                  @PathVariable String expenseId,
                                  @RequestHeader("X-Plan-Version") long version) {
        return service.save(month, version, new DeleteExpense(pathId(expenseId, "expenseId")));
    }
}
