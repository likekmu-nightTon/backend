package com.example.demo.common.error;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * 명세서 8절 오류 표와 #10 완료 기준을 DB 없이 확인한다.
 * 테스트 전용 컨트롤러(ProbeController)로 일부러 오류를 일으켜 응답 모양을 본다.
 */
// controllers를 지정해 테스트용 컨트롤러만 띄운다 (다른 컨트롤러의 서비스가 없어도 실행되도록).
// 전역 예외 처리기와 month 검사기는 @WebMvcTest가 자동으로 함께 띄운다.
@WebMvcTest(controllers = GlobalExceptionHandlerTest.ProbeController.class)
@Import(GlobalExceptionHandlerTest.ProbeController.class)
class GlobalExceptionHandlerTest {

    @Autowired
    MockMvc mvc;

    /** 테스트 전용 코드 목록. 실제 항목 코드 enum은 파트너의 budget.Category를 쓴다. */
    enum Category { CAFE }

    record ExpenseBody(String date, Long amount, Category category) {
    }

    record TypedBody(LocalDate date, Long amount, Category category) {
    }

    @RestController
    static class ProbeController {

        @GetMapping("/api/v1/months/{month}/probe")
        String ok(@PathVariable String month) {
            return "ok";
        }

        @PostMapping("/api/v1/months/{month}/probe")
        String save(@PathVariable String month,
                    @RequestHeader("X-Plan-Version") long version,
                    @RequestBody TypedBody body) {
            return "saved";
        }

        @GetMapping("/api/v1/months/{month}/probe/plan-required")
        String planRequired(@PathVariable String month) {
            throw new ApiException(ErrorCode.PLAN_REQUIRED);
        }

        @PostMapping("/api/v1/months/{month}/probe/amount")
        String amount(@PathVariable String month, @RequestBody ExpenseBody body) {
            if (body.amount() == null || body.amount() < 1) {
                throw new ApiException(ErrorCode.INVALID_AMOUNT, "일반 지출은 1원 이상 입력해 주세요.", "amount");
            }
            return "ok";
        }

        @GetMapping("/api/v1/months/{month}/probe/boom")
        String boom(@PathVariable String month) {
            throw new IllegalStateException("unexpected");
        }
    }

    private static final String VALID_BODY = "{\"date\":\"2026-12-19\",\"amount\":20000,\"category\":\"CAFE\"}";

    @Test
    void 정상_요청은_통과한다() throws Exception {
        mvc.perform(get("/api/v1/months/2026-12/probe"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/months/2026-12/probe")
                        .header("X-Plan-Version", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isOk());
    }

    @Test
    void 잘못된_JSON은_400_INVALID_REQUEST_field_null() throws Exception {
        mvc.perform(post("/api/v1/months/2026-12/probe")
                        .header("X-Plan-Version", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"2026-12-19\",\"amount\":"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(content().string(containsString("\"field\":null")));
    }

    @Test
    void X_Plan_Version_헤더_누락은_400_INVALID_REQUEST() throws Exception {
        mvc.perform(post("/api/v1/months/2026-12/probe")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.field").value("X-Plan-Version"));
    }

    @Test
    void X_Plan_Version이_숫자가_아니면_400_INVALID_REQUEST() throws Exception {
        mvc.perform(post("/api/v1/months/2026-12/probe")
                        .header("X-Plan-Version", "abc")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void 경로의_month_형식이_틀리면_422_INVALID_DATE() throws Exception {
        for (String month : new String[] {"2026-13", "2026-00", "2026-1", "26-12", "0999-12", "abcd-ef"}) {
            mvc.perform(get("/api/v1/months/" + month + "/probe"))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("INVALID_DATE"))
                    .andExpect(jsonPath("$.field").value("month"));
        }
    }

    @Test
    void 금액이_소수면_422_INVALID_AMOUNT() throws Exception {
        mvc.perform(post("/api/v1/months/2026-12/probe")
                        .header("X-Plan-Version", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"2026-12-19\",\"amount\":1.5,\"category\":\"CAFE\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVALID_AMOUNT"))
                .andExpect(jsonPath("$.field").value("amount"));
    }

    @Test
    void 없는_날짜면_422_INVALID_DATE() throws Exception {
        mvc.perform(post("/api/v1/months/2026-12/probe")
                        .header("X-Plan-Version", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"2026-02-30\",\"amount\":1000,\"category\":\"CAFE\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVALID_DATE"))
                .andExpect(jsonPath("$.field").value("date"));
    }

    @Test
    void 모르는_항목_코드면_422_INVALID_FIELD() throws Exception {
        mvc.perform(post("/api/v1/months/2026-12/probe")
                        .header("X-Plan-Version", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"2026-12-19\",\"amount\":1000,\"category\":\"PIZZA\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVALID_FIELD"))
                .andExpect(jsonPath("$.field").value("category"));
    }

    @Test
    void 서비스가_던진_ApiException은_명세서_예시와_같은_모양() throws Exception {
        // 명세서 8절 예시: {"code":"INVALID_AMOUNT","message":"일반 지출은 1원 이상 입력해 주세요.","field":"amount"}
        mvc.perform(post("/api/v1/months/2026-12/probe/amount")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"2026-12-19\",\"amount\":0,\"category\":\"CAFE\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().json(
                        "{\"code\":\"INVALID_AMOUNT\",\"message\":\"일반 지출은 1원 이상 입력해 주세요.\",\"field\":\"amount\"}"));

        mvc.perform(get("/api/v1/months/2026-12/probe/plan-required"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLAN_REQUIRED"))
                .andExpect(content().string(containsString("\"field\":null")));
    }

    @Test
    void 예상_못_한_오류는_500_SAVE_FAILED() throws Exception {
        mvc.perform(get("/api/v1/months/2026-12/probe/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("SAVE_FAILED"));
    }

    @Test
    void 없는_경로는_404_NOT_FOUND() throws Exception {
        mvc.perform(get("/api/v1/months/2026-12/no-such-path"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }
}
