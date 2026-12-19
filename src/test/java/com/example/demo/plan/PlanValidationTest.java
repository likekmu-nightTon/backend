package com.example.demo.plan;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.example.demo.month.MonthStore;

/**
 * A02 응답 모양과 A03 입력 검사를 DB 없이 확인한다 (저장 함수는 가짜로 바꿔 둔다).
 * 검사에 걸린 요청은 저장 함수를 아예 부르지 않아야 한다.
 */
@WebMvcTest(controllers = PlanController.class)
class PlanValidationTest {

    /** 명세서 4절 A02 예시 그대로. */
    static final String SAMPLE = com.example.demo.Fixtures.SAMPLE_PLAN;

    @Autowired
    MockMvc mvc;

    @MockitoBean
    MonthStore store;

    @Test
    void A02는_명세서_예시와_똑같은_JSON() throws Exception {
        mvc.perform(get("/api/v1/months/2026-12/sample"))
                .andExpect(status().isOk())
                .andExpect(content().json(SAMPLE, JsonCompareMode.STRICT));
    }

    @Test
    void A02도_month_형식을_검사한다() throws Exception {
        mvc.perform(get("/api/v1/months/2026-13/sample"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVALID_DATE"));
    }

    private ResultActions putPlan(String body) throws Exception {
        return mvc.perform(put("/api/v1/months/2026-12/plan")
                .header("X-Plan-Version", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private void expectError(String body, int status, String code, String field) throws Exception {
        putPlan(body)
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.field").value(field));
        verify(store, never()).saveMonth(anyString(), anyLong(), any());
    }

    @Test
    void 항목_하나가_빠지면_422_INVALID_FIELD() throws Exception {
        expectError(SAMPLE.replace("\"CAFE\": 60000, ", ""), 422, "INVALID_FIELD", "budget.CAFE");
    }

    @Test
    void 모르는_항목이_더_있으면_422_INVALID_FIELD() throws Exception {
        expectError(SAMPLE.replace("\"HOBBY\": 50000}", "\"HOBBY\": 50000, \"PIZZA\": 1}"),
                422, "INVALID_FIELD", "last");
    }

    @Test
    void 모르는_우선순위면_422_INVALID_FIELD() throws Exception {
        expectError(SAMPLE.replace("\"FOOD\": \"REDUCE\"", "\"FOOD\": \"reduce\""),
                422, "INVALID_FIELD", "priority.FOOD");
    }

    @Test
    void 금액이_소수_문자_음수면_422_INVALID_AMOUNT() throws Exception {
        expectError(SAMPLE.replace("\"FOOD\": 230000", "\"FOOD\": 230000.5"), 422, "INVALID_AMOUNT", "budget.FOOD");
        expectError(SAMPLE.replace("\"FOOD\": 230000", "\"FOOD\": \"230000\""), 422, "INVALID_AMOUNT", "budget.FOOD");
        expectError(SAMPLE.replace("\"allowance\": 400000", "\"allowance\": -1"),
                422, "INVALID_AMOUNT", "income.allowance");
    }

    @Test
    void 개별_금액과_월별_합계_상한을_저장_전에_검사한다() throws Exception {
        expectError(SAMPLE.replace("\"targetAmount\": 500000", "\"targetAmount\": 1000000000001"),
                422, "INVALID_AMOUNT", "goal.targetAmount");
        expectError(SAMPLE.replace("\"allowance\": 400000", "\"allowance\": 9223372036854775807"),
                422, "INVALID_AMOUNT", "income.allowance");
        expectError(SAMPLE.replace("\"allowance\": 400000", "\"allowance\": 1000000000000"),
                422, "INVALID_AMOUNT", "income");
        expectError(SAMPLE.replace("\"CAFE\": 80000", "\"CAFE\": 1000000000000"),
                422, "INVALID_AMOUNT", "last");
        expectError(SAMPLE.replace("\"CAFE\": 60000", "\"CAFE\": 1000000000000"),
                422, "INVALID_AMOUNT", "budget");
    }

    @Test
    void 목표_금액_0원이면_422_INVALID_AMOUNT() throws Exception {
        expectError(SAMPLE.replace("\"targetAmount\": 500000", "\"targetAmount\": 0"),
                422, "INVALID_AMOUNT", "goal.targetAmount");
    }

    @Test
    void 목표_이름이_공백뿐이거나_100자를_넘으면_422_INVALID_FIELD() throws Exception {
        expectError(SAMPLE.replace("\"일본 여행\"", "\"   \""), 422, "INVALID_FIELD", "goal.name");
        expectError(SAMPLE.replace("\"일본 여행\"", "\"" + "가".repeat(101) + "\""), 422, "INVALID_FIELD", "goal.name");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "-0001-01-01", "0000-01-01", "0999-12-31", "+10000-01-01", "10000-01-01",
            "+02027-02-02", "2027-2-1", "2027-02-02T00:00:00", "2027-02-29", "2027-02-30", "2027-13-01"
    })
    void 목표일의_형식이나_범위가_잘못되면_저장_전에_422_INVALID_DATE(String date) throws Exception {
        expectError(SAMPLE.replace("2027-02-02", date), 422, "INVALID_DATE", "goal.targetDate");
    }

    @Test
    void 목표가_있는데_목표일이_없으면_422_INVALID_FIELD() throws Exception {
        expectError(SAMPLE.replace("\"targetDate\": \"2027-02-02\", ", ""), 422, "INVALID_FIELD", "goal.targetDate");
        expectError(SAMPLE.replace("\"2027-02-02\"", "null"), 422, "INVALID_FIELD", "goal.targetDate");
    }

    @Test
    void 수입이나_goal이_없으면_422_INVALID_FIELD() throws Exception {
        expectError(SAMPLE.replace("\"other\": 100000", "\"other\": null"), 422, "INVALID_FIELD", "income.other");
        String withoutGoal = SAMPLE.substring(0, SAMPLE.indexOf(",\n  \"goal\"")) + "\n}";
        expectError(withoutGoal, 422, "INVALID_FIELD", "goal");
    }

    @Test
    void 버전_헤더가_없거나_JSON이_깨지면_400_INVALID_REQUEST() throws Exception {
        mvc.perform(put("/api/v1/months/2026-12/plan").contentType(MediaType.APPLICATION_JSON).content(SAMPLE))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.field").value("X-Plan-Version"));
        putPlan("{\"income\":").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verify(store, never()).saveMonth(anyString(), anyLong(), any());
    }
}
