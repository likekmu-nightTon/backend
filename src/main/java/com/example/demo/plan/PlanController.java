package com.example.demo.plan;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.example.demo.month.MonthChange.SavePlan;
import com.example.demo.month.MonthStore;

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

    @PutMapping("/api/v1/months/{month}/plan")
    public VersionResponse save(@PathVariable String month,
                                @RequestHeader("X-Plan-Version") long version,
                                @RequestBody JsonNode body) {
        var result = store.saveMonth(month, version, List.of(new SavePlan(PlanRequest.parse(body))));
        return new VersionResponse(result.version());
    }

    /** A03 응답 {"version": n}. */
    public record VersionResponse(long version) {}
}
