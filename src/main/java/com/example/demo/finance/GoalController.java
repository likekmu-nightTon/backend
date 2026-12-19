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

@Tag(name = "저축 목표와 절약")
@RestController
@RequestMapping("/api/v1/months/{month}")
public class GoalController {
    private final MonthStore store;
    private final GoalRepository goals;
    private final SavingsService savings;

    public GoalController(MonthStore store, GoalRepository goals, SavingsService savings) {
        this.store = store;
        this.goals = goals;
        this.savings = savings;
    }

    @Operation(summary = "월별 목표와 현재·예상 달성률")
    @Transactional(readOnly = true)
    @GetMapping("/goals")
    public Items<GoalView> list(@PathVariable String month) {
        var snapshot = store.loadMonth(month);
        var accounts = goals.accounts(month);
        return new Items<>(snapshot.version(), accounts.stream().map(a -> a.view(a == accounts.getFirst())).toList());
    }

    @Operation(summary = "목표 상세와 남은 금액")
    @Transactional(readOnly = true)
    @GetMapping("/goals/{goalId}")
    public Detail<GoalView> detail(@PathVariable String month,
            @PathVariable String goalId) {
        long id = pathId(goalId, "goalId");
        var snapshot = store.loadMonth(month);
        var account = goals.require(month, id);
        return new Detail<>(snapshot.version(), account.view(goals.accounts(month).getFirst().goalId() == id));
    }

    @Operation(summary = "목표별 적립 이력")
    @Transactional(readOnly = true)
    @GetMapping("/goals/{goalId}/history")
    public Items<History> history(@PathVariable String month,
            @PathVariable String goalId) {
        long id = pathId(goalId, "goalId");
        return new Items<>(store.loadMonth(month).version(), goals.history(month, id));
    }

    @Operation(summary = "목표 생성 및 여유 금액·절감액 배정")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = FinanceSchemas.GoalCreate.class)))
    @PostMapping("/goals")
    public SaveResult create(@PathVariable String month,
            @RequestHeader("X-Plan-Version") long version,
            @RequestBody JsonNode body) {
        return savings.create(month, version, body);
    }

    @Operation(summary = "목표 변경")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = FinanceSchemas.GoalEdit.class)))
    @PutMapping("/goals/{goalId}")
    public SaveResult update(@PathVariable String month,
            @PathVariable String goalId,
            @RequestHeader("X-Plan-Version") long version,
            @RequestBody JsonNode body) {
        long id = pathId(goalId, "goalId");
        return savings.update(month, version, id, body);
    }

    @Operation(summary = "대표 목표 지정")
    @PutMapping("/goals/{goalId}/primary")
    public SaveResult primary(@PathVariable String month,
            @PathVariable String goalId,
            @RequestHeader("X-Plan-Version") long version) {
        long id = pathId(goalId, "goalId");
        return store.saveMonth(month, version, List.of(), () -> {
            goals.selectPrimary(month, id);
            return id;
        });
    }

    @Operation(summary = "연결된 적립 이력이 없는 목표 삭제")
    @DeleteMapping("/goals/{goalId}")
    public SaveResult delete(@PathVariable String month,
            @PathVariable String goalId,
            @RequestHeader("X-Plan-Version") long version) {
        long id = pathId(goalId, "goalId");
        return store.saveMonth(month, version, List.of(), () -> {
            goals.delete(month, id);
            return id;
        });
    }

    @Operation(summary = "여유 금액·예산 절감액 적립")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = FinanceSchemas.Deposit.class)))
    @PostMapping("/goals/{goalId}/deposits")
    public SaveResult deposit(@PathVariable String month,
            @PathVariable String goalId,
            @RequestHeader("X-Plan-Version") long version,
            @RequestBody JsonNode body) {
        long id = pathId(goalId, "goalId");
        return savings.deposit(month, version, id, body, false);
    }

    @Operation(summary = "선택한 절약 방안 적용")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = FinanceSchemas.ApplyTips.class)))
    @PostMapping("/goals/{goalId}/tips")
    public SaveResult applyTips(@PathVariable String month,
            @PathVariable String goalId,
            @RequestHeader("X-Plan-Version") long version,
            @RequestBody JsonNode body) {
        long id = pathId(goalId, "goalId");
        return savings.deposit(month, version, id, body, true);
    }

    @Operation(summary = "소비 우선순위별 추천 절약 방안")
    @Transactional(readOnly = true)
    @GetMapping("/savings/tips")
    public Items<Tip> tips(@PathVariable String month) {
        var snapshot = store.loadMonth(month);
        return new Items<>(snapshot.version(), savings.tips(month, snapshot));
    }

    @Operation(summary = "지난달 지출과 이번 달 예상 지출 비교")
    @Transactional(readOnly = true)
    @GetMapping("/savings/comparison")
    public Items<SavingsService.Comparison> comparison(@PathVariable String month) {
        var snapshot = store.loadMonth(month);
        return new Items<>(snapshot.version(), savings.comparison(month, snapshot));
    }
}
