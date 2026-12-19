package com.example.demo.home;

import java.util.List;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthlyCalculation;
import com.example.demo.budget.MonthlyCalculation.CategoryBalance;
import com.example.demo.budget.MonthlyCalculation.Summary;
import com.example.demo.budget.MonthlyCalculation.Warning;
import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.month.MonthStore;
import com.example.demo.plan.PlanView;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A01 GET /home: 월 계획, 실제 지출, 여유 금액, 목표 달성률, 초과 경고를 한 번에 돌려준다.
 * 데이터는 loadMonth(A)로 읽고, 숫자는 파트너의 calculate(B)로 계산한다.
 * 계획이 없는 달은 {"version":0,"plan":null,"summary":null,"categories":[],"warnings":[]}.
 */
@RestController
public class HomeController {

    private final MonthStore store;
    private final MonthlyCalculator calculator;

    public HomeController(MonthStore store, MonthlyCalculator calculator) {
        this.store = store;
        this.calculator = calculator;
    }

    @GetMapping("/api/v1/months/{month}/home")
    public HomeResponse home(@PathVariable String month) {
        MonthSnapshot snapshot = store.loadMonth(month);
        MonthlyCalculation result = calculator.calculate(snapshot);
        return new HomeResponse(snapshot.version(), PlanView.of(snapshot.plan()), result.summary(),
                result.categories(), result.warnings());
    }

    @JsonPropertyOrder({"version", "plan", "summary", "categories", "warnings"})
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record HomeResponse(long version,
            @Schema(description = "월 계획을 저장하기 전에는 null")
            @Nullable PlanView plan,
            @Schema(description = "월 계획을 저장하기 전에는 null")
            @Nullable Summary summary,
            List<CategoryBalance> categories, List<Warning> warnings) {}
}
