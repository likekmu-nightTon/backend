package com.example.demo.finance;

import com.example.demo.finance.Finance.*;
import com.example.demo.month.MonthStore;
import com.example.demo.month.SaveResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import java.util.List;
import static com.example.demo.common.json.JsonFields.pathId;

@Tag(name = "추가 수입과 고정비")
@RestController
@RequestMapping("/api/v1/months/{month}")
public class CashFlowController {
    private final MonthStore store;
    private final FinanceRepository finance;
    private final GoalRepository goals;

    public CashFlowController(MonthStore store, FinanceRepository finance, GoalRepository goals) {
        this.store = store;
        this.finance = finance;
        this.goals = goals;
    }

    @Operation(summary = "월별 추가 수입")
    @Transactional(readOnly = true)
    @GetMapping("/incomes")
    public Items<Income> incomes(@PathVariable String month) {
        return new Items<>(store.loadMonth(month).version(), finance.incomes(month));
    }

    @Operation(summary = "추가 수입 등록")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = FinanceSchemas.IncomeInput.class)))
    @PostMapping("/incomes")
    public SaveResult addIncome(@PathVariable String month,
            @RequestHeader("X-Plan-Version") long version,
            @RequestBody JsonNode body) {
        var income = FinanceInput.income(month, 0, body);
        return store.saveMonth(month, version, List.of(), () -> {
            if (income.goalId() != null) goals.require(month, income.goalId());
            return finance.saveIncome(month, income);
        });
    }

    @Operation(summary = "수입 및 목표 연결 변경")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = FinanceSchemas.IncomeInput.class)))
    @PutMapping("/incomes/{incomeId}")
    public SaveResult editIncome(@PathVariable String month,
            @PathVariable String incomeId,
            @RequestHeader("X-Plan-Version") long version,
            @RequestBody JsonNode body) {
        long id = pathId(incomeId, "incomeId");
        var income = FinanceInput.income(month, id, body);
        return store.saveMonth(month, version, List.of(), () -> {
            if (income.goalId() != null) goals.require(month, income.goalId());
            return finance.saveIncome(month, income);
        });
    }

    @Operation(summary = "추가 수입과 연결 적립 삭제")
    @DeleteMapping("/incomes/{incomeId}")
    public SaveResult deleteIncome(@PathVariable String month,
            @PathVariable String incomeId,
            @RequestHeader("X-Plan-Version") long version) {
        long id = pathId(incomeId, "incomeId");
        return store.saveMonth(month, version, List.of(), () -> finance.deleteIncome(month, id));
    }

    @Operation(summary = "반복 고정비와 월 환산액",
            description = "계획이 없는 달(version 0)은 첫 계획 저장 때 가장 가까운 이전 계획에서 이월될 고정비를 "
                    + "fixedId 0으로 미리 보여 주며 저장하지 않습니다.")
    @Transactional(readOnly = true)
    @GetMapping("/fixed-expenses")
    public Items<Fixed> fixedExpenses(@PathVariable String month) {
        long version = store.loadMonth(month).version();
        return new Items<>(version, finance.fixedExpenses(month, version > 0));
    }

    @Operation(summary = "고정비 등록")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = FinanceSchemas.FixedInput.class)))
    @PostMapping("/fixed-expenses")
    public SaveResult addFixed(@PathVariable String month,
            @RequestHeader("X-Plan-Version") long version,
            @RequestBody JsonNode body) {
        var fixed = FinanceInput.fixed(0, body);
        return store.saveMonth(month, version, List.of(), () -> finance.saveFixed(month, fixed));
    }

    @Operation(summary = "고정비 변경")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = FinanceSchemas.FixedInput.class)))
    @PutMapping("/fixed-expenses/{fixedId}")
    public SaveResult editFixed(@PathVariable String month,
            @PathVariable String fixedId,
            @RequestHeader("X-Plan-Version") long version,
            @RequestBody JsonNode body) {
        long id = pathId(fixedId, "fixedId");
        var fixed = FinanceInput.fixed(id, body);
        return store.saveMonth(month, version, List.of(), () -> finance.saveFixed(month, fixed));
    }

    @Operation(summary = "고정비 삭제")
    @DeleteMapping("/fixed-expenses/{fixedId}")
    public SaveResult deleteFixed(@PathVariable String month,
            @PathVariable String fixedId,
            @RequestHeader("X-Plan-Version") long version) {
        long id = pathId(fixedId, "fixedId");
        return store.saveMonth(month, version, List.of(), () -> finance.deleteFixed(month, id));
    }
}
