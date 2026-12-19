package com.example.demo.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.example.demo.DbTest;
import com.example.demo.Fixtures;
import com.example.demo.month.MonthStore;

/** A02·A03을 실제 MySQL(moneyplan_test)로 확인한다. #12 이슈의 완료 기준. */
class PlanApiTest extends DbTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    MonthStore store;

    private ResultActions putPlan(long version, String body) throws Exception {
        return mvc.perform(put("/api/v1/months/2026-12/plan")
                .header("X-Plan-Version", String.valueOf(version))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    @Test
    void A02_응답을_그대로_A03으로_보내면_첫_저장은_version_1() throws Exception {
        String sample = mvc.perform(get("/api/v1/months/2026-12/sample"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        putPlan(0, sample)
                .andExpect(status().isOk())
                .andExpect(content().json("{\"version\":1}", JsonCompareMode.STRICT));

        assertThat(store.loadMonth("2026-12").plan()).isEqualTo(SamplePlan.PLAN);
    }

    @Test
    void A02는_DB를_바꾸지_않는다() throws Exception {
        mvc.perform(get("/api/v1/months/2026-12/sample")).andExpect(status().isOk());
        assertThat(store.loadMonth("2026-12").version()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"+10000-01-01", "-0001-01-01", "0000-01-01", "0999-12-31", "2027-02-29", "2027-02-30"})
    void 잘못된_목표일로는_계획을_생성하거나_덮어쓸_수_없다(String date) throws Exception {
        String invalid = Fixtures.SAMPLE_PLAN.replace("2027-02-02", date);
        assertInvalidDateLeavesMonthUnchanged(invalid);

        putPlan(0, Fixtures.SAMPLE_PLAN).andExpect(status().isOk());
        assertInvalidDateLeavesMonthUnchanged(invalid);
    }

    private void assertInvalidDateLeavesMonthUnchanged(String body) throws Exception {
        var before = store.loadMonth("2026-12");
        putPlan(before.version(), body)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVALID_DATE"))
                .andExpect(jsonPath("$.field").value("goal.targetDate"));
        assertThat(store.loadMonth("2026-12")).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1000-01-01", "9999-12-31", "2028-02-29", "2027-01-01"})
    void 다른_달의_목표일도_지원_범위_안이면_그대로_저장한다(String date) throws Exception {
        putPlan(0, Fixtures.SAMPLE_PLAN.replace("2027-02-02", date))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
        assertThat(store.loadMonth("2026-12").plan().goal().targetDate()).isEqualTo(date);
    }

    @ParameterizedTest
    @FieldSource("com.example.demo.Fixtures#BLANK_NAMES_JSON")
    void 목표명이_공백이나_비표시_문자뿐이면_기존_계획과_버전을_유지한다(String name) throws Exception {
        putPlan(0, Fixtures.SAMPLE_PLAN).andExpect(status().isOk());
        var before = store.loadMonth("2026-12");
        putPlan(before.version(), Fixtures.SAMPLE_PLAN.replace("일본 여행", name))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVALID_FIELD"))
                .andExpect(jsonPath("$.field").value("goal.name"));
        assertThat(store.loadMonth("2026-12")).isEqualTo(before);
    }

    @Test
    void 목표명의_공백과_조합_이모지를_보존하고_100자까지만_허용한다() throws Exception {
        String name = Fixtures.NAME_100_CODE_POINTS;
        putPlan(0, Fixtures.SAMPLE_PLAN.replace("일본 여행", name)).andExpect(status().isOk());
        var before = store.loadMonth("2026-12");
        assertThat(before.plan().goal().name()).isEqualTo(name);
        putPlan(before.version(), Fixtures.SAMPLE_PLAN.replace("일본 여행", name + "가"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVALID_FIELD"))
                .andExpect(jsonPath("$.field").value("goal.name"));
        assertThat(store.loadMonth("2026-12")).isEqualTo(before);
    }

    @Test
    void 같은_버전_0으로_다시_첫_저장하면_409_STALE_VERSION() throws Exception {
        putPlan(0, PlanValidationTest.SAMPLE).andExpect(status().isOk());
        putPlan(0, PlanValidationTest.SAMPLE)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_VERSION"));
        assertThat(store.loadMonth("2026-12").version()).isEqualTo(1);
    }

    @Test
    void 수정_저장은_버전이_1_오르고_goal_null이면_목표가_지워진다() throws Exception {
        putPlan(0, PlanValidationTest.SAMPLE).andExpect(status().isOk());
        String noGoal = PlanValidationTest.SAMPLE.replaceAll("\"goal\": \\{[^}]*}", "\"goal\": null");

        putPlan(1, noGoal)
                .andExpect(status().isOk())
                .andExpect(content().json("{\"version\":2}", JsonCompareMode.STRICT));
        assertThat(store.loadMonth("2026-12").plan().goal()).isNull();
    }

    @Test
    void 수입_합계가_상한과_같으면_허용하고_1원_더_큰_수정은_거절한다() throws Exception {
        String valid = PlanValidationTest.SAMPLE.replace("\"allowance\": 400000", "\"allowance\": 999999600000");
        putPlan(0, valid).andExpect(status().isOk());
        var before = store.loadMonth("2026-12");
        putPlan(1, valid.replace("999999600000", "999999600001"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVALID_AMOUNT"))
                .andExpect(jsonPath("$.field").value("income"));
        assertThat(store.loadMonth("2026-12")).isEqualTo(before);
    }

    @Test
    void 항목이_빠진_계획은_저장되지_않는다() throws Exception {
        putPlan(0, PlanValidationTest.SAMPLE.replace("\"CAFE\": 60000, ", ""))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVALID_FIELD"));
        assertThat(store.loadMonth("2026-12").version()).isZero();
    }
}
