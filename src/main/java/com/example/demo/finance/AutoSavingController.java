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

@Tag(name = "월말 자동 저축")
@RestController
@RequestMapping("/api/v1/months/{month}")
public class AutoSavingController {
    private final MonthStore store;
    private final AutoSavingService auto;

    public AutoSavingController(MonthStore store, AutoSavingService auto) {
        this.store = store;
        this.auto = auto;
    }

    @Operation(summary = "자동 저축 설정과 처리 결과")
    @Transactional(readOnly = true)
    @GetMapping("/auto-saving")
    public Detail<AutoSaving> settings(@PathVariable String month) {
        return new Detail<>(store.loadMonth(month).version(), auto.setting(month));
    }

    @Operation(summary = "월말 자동 저축 설정")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = FinanceSchemas.AutoSetting.class)))
    @PutMapping("/auto-saving")
    public SaveResult configure(@PathVariable String month,
            @RequestHeader("X-Plan-Version") long version,
            @RequestBody JsonNode body) {
        return auto.configure(month, version, body);
    }

    @Operation(summary = "종료한 달의 잔액 적립")
    @PostMapping("/auto-saving/execute")
    public SaveResult execute(@PathVariable String month,
            @RequestHeader("X-Plan-Version") long version) {
        return auto.execute(month, version);
    }
}
