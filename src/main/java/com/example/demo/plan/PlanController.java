package com.example.demo.plan;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.example.demo.budget.openapi.BudgetExamples;
import com.example.demo.month.MonthChange.SavePlan;
import com.example.demo.month.MonthStore;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.JsonNode;

/**
 * A02 GET /sample: 입력 화면에 채울 예시 계획 (DB 변경 없음).
 * A03 PUT /plan: 수입·지난달 지출·우선순위·예산·목표를 한 번에 저장.
 * month 형식 검사는 MonthPathInterceptor가, 오류 응답은 GlobalExceptionHandler가 맡는다.
 */
@RestController
public class PlanController {

    private final MonthStore store;

    public PlanController(MonthStore store) {
        this.store = store;
    }

    @GetMapping("/api/v1/months/{month}/sample")
    public PlanView sample(@PathVariable String month) {
        return PlanView.of(SamplePlan.PLAN);
    }

    @Operation(operationId = "savePlan", tags = "월 예산", summary = "A03 · 월 계획 저장",
            description = "last, priority, budget은 공통 6개와 CAFE, SOCIAL 중 하나 이상을 같은 구성으로 입력합니다. 수입, 지난달 지출, 예산은 각각 합계 1조 원까지 허용합니다. "
                    + "최초 저장 시 버전은 0이며 이전 계획의 목표를 이월합니다. goal이 null이면 이월한 목표를 유지합니다.")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
            schema = @Schema(ref = "#/components/schemas/PlanSaveRequest"),
            examples = {
                    @ExampleObject(name = "목표 있음", value = BudgetExamples.PLAN_WITH_GOAL),
                    @ExampleObject(name = "목표 없음", value = BudgetExamples.PLAN_WITHOUT_GOAL)
            }))
    @PutMapping("/api/v1/months/{month}/plan")
    public VersionResponse save(
            @Parameter(example = "2026-12") @PathVariable String month,
            @Parameter(example = "0", description = "첫 저장은 0, 이후에는 최신 버전") @RequestHeader("X-Plan-Version") long version,
            @RequestBody JsonNode body) {
        // 별도 목표 API에서 만든 기한 없는 대표 목표도 홈 응답 그대로 다시 저장할 수 있다.
        boolean allowUndated = false;
        if (version > 0 && body.path("goal").path("targetDate").isNull()) {
            var plan = store.loadMonth(month).plan();
            allowUndated = plan != null && plan.goal() != null && plan.goal().targetDate() == null;
        }
        var result = store.saveMonth(month, version, List.of(new SavePlan(PlanRequest.parse(body, allowUndated))));
        return new VersionResponse(result.version());
    }

    /** A03 응답 {"version": n}. */
    public record VersionResponse(long version) {}
}
