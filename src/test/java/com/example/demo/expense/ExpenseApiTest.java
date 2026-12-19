package com.example.demo.expense;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.example.demo.DbTest;
import com.example.demo.Fixtures;
import com.example.demo.common.money.MoneyLimits;
import com.example.demo.month.MonthStore;

import tools.jackson.databind.json.JsonMapper;

/** A05~A07 일반 지출을 실제 MySQL(moneyplan_test)로 확인한다. 명세서 5절 예시와 9절 T03·T04. */
class ExpenseApiTest extends DbTest {

    private static final String BASE = "/api/v1/months/2026-12";

    @Autowired
    MockMvc mvc;

    @Autowired
    MonthStore store;

    private void saveStartPlan() throws Exception {
        mvc.perform(put(BASE + "/plan").header("X-Plan-Version", "0")
                        .contentType(MediaType.APPLICATION_JSON).content(Fixtures.SAMPLE_PLAN))
                .andExpect(status().isOk());
    }

    private static String body(String category, long amount, String memo) {
        String memoPart = memo == null ? "" : ",\"memo\":\"" + memo + "\"";
        return "{\"date\":\"2026-12-19\",\"category\":\"" + category + "\",\"amount\":" + amount + memoPart + "}";
    }

    private ResultActions post(long version, String json) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post(BASE + "/expenses").header("X-Plan-Version", String.valueOf(version))
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private long expenseIdOf(ResultActions result) throws Exception {
        String json = result.andReturn().getResponse().getContentAsString();
        return JsonMapper.builder().build().readTree(json).get("expenseId").asLong();
    }

    private long cafeSpent() {
        return store.loadMonth("2026-12").expenses().stream()
                .filter(e -> e.category().name().equals("CAFE")).mapToLong(e -> e.amount()).sum();
    }

    @Test
    void T03_카페_50000_후_10000_추가하면_경고_없고_여유_100000() throws Exception {
        saveStartPlan();
        post(1, body("CAFE", 50000, null)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.warnings").isEmpty());
        post(2, body("CAFE", 10000, null)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.warnings").isEmpty());

        mvc.perform(get(BASE + "/home"))
                .andExpect(jsonPath("$.categories[4].category").value("CAFE"))
                .andExpect(jsonPath("$.categories[4].spent").value(60000))
                .andExpect(jsonPath("$.summary.available").value(100000));
    }

    @Test
    void T04_A05_예시_카페_20000_추가하면_201과_초과_경고() throws Exception {
        saveStartPlan();
        post(1, body("CAFE", 50000, null)).andExpect(status().isCreated());

        post(2, body("CAFE", 20000, "친구와 카페"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.expenseId").isNumber())
                .andExpect(jsonPath("$.warnings.length()").value(1))
                .andExpect(jsonPath("$.warnings[0].category").value("CAFE"))
                .andExpect(jsonPath("$.warnings[0].budget").value(60000))
                .andExpect(jsonPath("$.warnings[0].spent").value(70000))
                .andExpect(jsonPath("$.warnings[0].excess").value(10000))
                .andExpect(jsonPath("$.warnings[0].available").value(90000))
                .andExpect(jsonPath("$.warnings[0].options[*].code",
                        Matchers.hasItems("CUT_FOOD", "USE_AVAILABLE")));

        // 초과해도 지출은 저장된다 (T04: 일반 지출 70,000 유지)
        assertThat(cafeSpent()).isEqualTo(70000);
    }

    @Test
    void A06_수정하면_누계_60000_A07_삭제하면_50000() throws Exception {
        saveStartPlan();
        post(1, body("CAFE", 50000, null)).andExpect(status().isCreated());
        long id = expenseIdOf(post(2, body("CAFE", 20000, "친구와 카페")));

        mvc.perform(put(BASE + "/expenses/" + id).header("X-Plan-Version", "3")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"2026-12-19\",\"category\":\"CAFE\",\"amount\":10000}"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"version\":4,\"expenseId\":" + id + ",\"warnings\":[]}",
                        JsonCompareMode.STRICT));
        assertThat(cafeSpent()).isEqualTo(60000);

        mvc.perform(delete(BASE + "/expenses/" + id).header("X-Plan-Version", "4"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"version\":5,\"expenseId\":" + id + ",\"warnings\":[]}",
                        JsonCompareMode.STRICT));
        assertThat(cafeSpent()).isEqualTo(50000);
    }

    @Test
    void A06_항목을_옮기면_두_항목_누계가_모두_바뀐다() throws Exception {
        saveStartPlan();
        long id = expenseIdOf(post(1, body("CAFE", 20000, null)));

        mvc.perform(put(BASE + "/expenses/" + id).header("X-Plan-Version", "2")
                        .contentType(MediaType.APPLICATION_JSON).content(body("FOOD", 20000, null)))
                .andExpect(status().isOk());

        mvc.perform(get(BASE + "/home"))
                .andExpect(jsonPath("$.categories[0].spent").value(20000))
                .andExpect(jsonPath("$.categories[4].spent").value(0));
    }

    @Test
    void 메모를_생략하면_빈_문자열로_저장() throws Exception {
        saveStartPlan();
        post(1, body("CAFE", 1000, null)).andExpect(status().isCreated());
        assertThat(store.loadMonth("2026-12").expenses().get(0).memo()).isEmpty();
    }

    @Test
    void 선택_메모에는_필수_이름_규칙을_적용하지_않는다() throws Exception {
        saveStartPlan();
        String memo = " \u00A0\u200B\uFEFF\u3164";
        post(1, body("CAFE", 1000, memo)).andExpect(status().isCreated());
        assertThat(store.loadMonth("2026-12").expenses().getFirst().memo()).isEqualTo(memo);
    }

    @Test
    void A05_정산액과_일반_지출의_합계가_상한을_넘으면_저장과_버전_증가가_취소된다() throws Exception {
        saveStartPlan();
        var created = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post(BASE + "/events").header("X-Plan-Version", 1).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"약속","date":"2026-12-24","expectedAmount":120000,"optionCode":"CUT_CAFE"}
                                """))
                .andExpect(status().isCreated()).andReturn();
        long eventId = JsonMapper.builder().build().readTree(created.getResponse().getContentAsByteArray())
                .get("eventId").asLong();
        mvc.perform(put(BASE + "/events/{id}/settlement", eventId).header("X-Plan-Version", 2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"actualAmount\":" + MoneyLimits.MAX_WON + ",\"optionCode\":\"NONE\"}"))
                .andExpect(status().isOk());
        var before = store.loadMonth("2026-12");

        var rejected = post(3, body("CAFE", 1000, null)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVALID_AMOUNT"));
        assertThat(store.loadMonth("2026-12")).isEqualTo(before);
        rejected.andExpect(jsonPath("$.field").value("amount"));
        mvc.perform(get(BASE + "/home")).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.summary.actualSpent").value(MoneyLimits.MAX_WON));
    }

    @Test
    void A05_단일_상한_초과와_A06_합계_초과는_거절하고_같은_버전으로_삭제할_수_있다() throws Exception {
        saveStartPlan();
        for (long amount : new long[] {MoneyLimits.MAX_WON + 1, Long.MAX_VALUE}) {
            post(1, body("CAFE", amount, null)).andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("INVALID_AMOUNT"))
                    .andExpect(jsonPath("$.field").value("amount"));
        }
        post(1, body("FOOD", MoneyLimits.MAX_WON - 1, null)).andExpect(status().isCreated());
        long id = expenseIdOf(post(2, body("CAFE", 1, null)).andExpect(status().isCreated()));
        var before = store.loadMonth("2026-12");
        mvc.perform(put(BASE + "/expenses/{id}", id).header("X-Plan-Version", 3)
                        .contentType(MediaType.APPLICATION_JSON).content(body("CAFE", 2, null)))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("INVALID_AMOUNT"));
        assertThat(store.loadMonth("2026-12")).isEqualTo(before);
        mvc.perform(delete(BASE + "/expenses/{id}", id).header("X-Plan-Version", 3))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(4));
        assertThat(cafeSpent()).isZero();
    }

    @Test
    void A07_삭제_후에도_합계가_잘못되면_롤백하고_문제_지출을_삭제하면_복구된다() throws Exception {
        saveStartPlan();
        long validId = expenseIdOf(post(1, body("CAFE", 1000, null)).andExpect(status().isCreated()));
        long invalidId = expenseIdOf(post(2, body("FOOD", 3000, null)).andExpect(status().isCreated()));
        // 상한 도입 전에 저장된 과도한 금액을 재현한다.
        jdbc.update("UPDATE expenses SET amount = ? WHERE expense_id = ?", Long.MAX_VALUE, invalidId);
        var before = store.loadMonth("2026-12");
        mvc.perform(delete(BASE + "/expenses/{id}", validId).header("X-Plan-Version", 3))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("INVALID_AMOUNT"));
        assertThat(store.loadMonth("2026-12")).isEqualTo(before);

        mvc.perform(delete(BASE + "/expenses/{id}", invalidId).header("X-Plan-Version", 3))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(4));
        mvc.perform(get(BASE + "/home")).andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.actualSpent").value(1000));
    }

    @Test
    void 일반_지출_0원은_422_INVALID_AMOUNT_명세서_8절_예시() throws Exception {
        saveStartPlan();
        post(1, body("CAFE", 0, null))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().json("{\"code\":\"INVALID_AMOUNT\","
                        + "\"message\":\"일반 지출은 1원 이상 입력해 주세요.\",\"field\":\"amount\"}",
                        JsonCompareMode.STRICT));
        assertThat(store.loadMonth("2026-12").version()).isEqualTo(1);
    }

    @Test
    void 지출일의_형식이_잘못되거나_해당_월의_실제_날짜가_아니면_422_INVALID_DATE() throws Exception {
        saveStartPlan();
        var before = store.loadMonth("2026-12");
        for (String date : new String[] {"2027-01-01", "2026-12-32", "2026-11-30", "2026-12-1", "+02026-12-19"}) {
            post(1, "{\"date\":\"" + date + "\",\"category\":\"CAFE\",\"amount\":1000}")
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("INVALID_DATE"))
                    .andExpect(jsonPath("$.field").value("date"));
        }
        assertThat(store.loadMonth("2026-12")).isEqualTo(before);
    }

    @Test
    void 모르는_항목이나_날짜_누락은_422_INVALID_FIELD() throws Exception {
        saveStartPlan();
        post(1, body("PIZZA", 1000, null))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVALID_FIELD"))
                .andExpect(jsonPath("$.field").value("category"));
        post(1, "{\"category\":\"CAFE\",\"amount\":1000}")
                .andExpect(jsonPath("$.code").value("INVALID_FIELD"))
                .andExpect(jsonPath("$.field").value("date"));
    }

    @Test
    void 계획_전에_지출하면_409_PLAN_REQUIRED() throws Exception {
        post(0, body("CAFE", 1000, null))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLAN_REQUIRED"));
    }

    @Test
    void 오래된_버전이면_409_STALE_VERSION이고_저장되지_않는다() throws Exception {
        saveStartPlan();
        post(1, body("CAFE", 1000, null)).andExpect(status().isCreated());
        post(1, body("CAFE", 1000, null))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_VERSION"));
        assertThat(store.loadMonth("2026-12").expenses()).hasSize(1);
    }

    @Test
    void 없는_지출_ID는_404_NOT_FOUND() throws Exception {
        saveStartPlan();
        mvc.perform(delete(BASE + "/expenses/999999").header("X-Plan-Version", "1"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mvc.perform(put(BASE + "/expenses/999999").header("X-Plan-Version", "1")
                        .contentType(MediaType.APPLICATION_JSON).content(body("CAFE", 1000, null)))
                .andExpect(status().isNotFound());
        assertThat(store.loadMonth("2026-12").version()).isEqualTo(1);
    }

    @Test
    void 다른_달의_지출_ID로는_수정할_수_없다() throws Exception {
        saveStartPlan();
        long id = expenseIdOf(post(1, body("CAFE", 1000, null)));
        mvc.perform(put("/api/v1/months/2027-01/plan").header("X-Plan-Version", "0")
                .contentType(MediaType.APPLICATION_JSON).content(Fixtures.SAMPLE_PLAN));
        mvc.perform(delete("/api/v1/months/2027-01/expenses/" + id).header("X-Plan-Version", "1"))
                .andExpect(status().isNotFound());
    }

    @Test
    void 버전_헤더_누락은_400_INVALID_REQUEST() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(BASE + "/expenses")
                        .contentType(MediaType.APPLICATION_JSON).content(body("CAFE", 1000, null)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }
}
