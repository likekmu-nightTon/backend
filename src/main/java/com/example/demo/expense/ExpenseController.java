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

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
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

    @Operation(operationId = "createExpense", tags = "일반 지출", summary = "A05 · 일반 지출 등록",
            description = "지출일은 해당 월에 속해야 합니다. 등록 후 expenseId와 version을 사용해 지출을 수정할 수 있습니다.")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
            schema = @Schema(ref = "#/components/schemas/ExpenseSaveRequest"),
            examples = @ExampleObject(value = """
                    {"date":"2026-12-19","category":"CAFE","amount":5000,"memo":"친구와 카페"}
                    """)))
    @PostMapping("/api/v1/months/{month}/expenses")
    @ResponseStatus(HttpStatus.CREATED)
    public ExpenseResponse create(
            @Parameter(example = "2026-12") @PathVariable String month,
            @Parameter(example = "1", description = "최신 월 계획 버전") @RequestHeader("X-Plan-Version") long version,
            @RequestBody JsonNode body) {
        ExpenseRequest req = ExpenseRequest.parse(month, body);
        return service.save(month, version, new AddExpense(req.date(), req.category(), req.amount(), req.memo()));
    }

    @Operation(operationId = "updateExpense", tags = "일반 지출", summary = "A06 · 일반 지출 수정",
            description = "해당 월의 일반 지출을 교체합니다. memo를 생략하면 기존 메모는 빈 문자열로 바뀝니다.")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
            schema = @Schema(ref = "#/components/schemas/ExpenseSaveRequest"),
            examples = @ExampleObject(value = """
                    {"date":"2026-12-19","category":"CAFE","amount":7000,"memo":"친구와 카페, 디저트 추가"}
                    """)))
    @PutMapping("/api/v1/months/{month}/expenses/{expenseId}")
    public ExpenseResponse update(
            @Parameter(example = "2026-12") @PathVariable String month,
            @Parameter(example = "1", description = "등록한 일반 지출 ID") @PathVariable String expenseId,
            @Parameter(example = "2", description = "최신 월 계획 버전") @RequestHeader("X-Plan-Version") long version,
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
