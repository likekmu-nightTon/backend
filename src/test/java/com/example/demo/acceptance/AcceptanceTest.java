package com.example.demo.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.example.demo.DbTest;
import com.example.demo.Fixtures;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * #16 인수 테스트: 명세서 9절 T01~T13과 기능명세서 5쪽 검수 표를 앱과 같은 HTTP 요청 순서로 확인한다.
 * A파트(A01~A08)와 B파트(B01~B08) API를 함께 거친다. 각 테스트는 "A02 예시를 A03으로 처음 저장한 월"에서 시작한다.
 * T14(저장 도중 실패 시 전체 취소)는 HTTP로 실패를 일으킬 수 없어 MonthStoreTest의 T14 테스트로 확인한다.
 */
class AcceptanceTest extends DbTest {

    private static final String BASE = "/api/v1/months/2026-12";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    DataSource dataSource;

    // ------------------------------------------------------------------ 요청 도우미

    private ResultActions send(MockHttpServletRequestBuilder request, Long version, String body) throws Exception {
        if (version != null) {
            request.header("X-Plan-Version", String.valueOf(version));
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(request);
    }

    private static JsonNode json(ResultActions result) throws Exception {
        return JSON.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private JsonNode home() throws Exception {
        return json(mvc.perform(get(BASE + "/home")).andExpect(status().isOk()));
    }

    /** 시작 상태 (버전 1). */
    private void start() throws Exception {
        send(put(BASE + "/plan"), 0L, Fixtures.SAMPLE_PLAN).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
    }

    private ResultActions addExpense(long version, long amount) throws Exception {
        return send(post(BASE + "/expenses"), version,
                "{\"date\":\"2026-12-19\",\"category\":\"CAFE\",\"amount\":" + amount + "}");
    }

    /** T08: 카페 20,000 감액 후 약속 120,000 등록 (버전 2). 일정 ID를 돌려준다. */
    private long t08() throws Exception {
        start();
        JsonNode created = json(send(post(BASE + "/events"), 1L,
                "{\"title\":\"크리스마스 약속\",\"date\":\"2026-12-24\",\"expectedAmount\":120000,\"optionCode\":\"CUT_CAFE\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(2)));
        return created.get("eventId").asLong();
    }

    private ResultActions settle(long eventId, long version, long actual, String option) throws Exception {
        return send(put(BASE + "/events/" + eventId + "/settlement"), version,
                "{\"actualAmount\":" + actual + ",\"optionCode\":\"" + option + "\"}");
    }

    private static long categoryBudget(JsonNode home, String category) {
        return home.get("plan").get("budget").get(category).asLong();
    }

    private static double rate(JsonNode home, String field) {
        return home.get("summary").get(field).asDouble();
    }

    // ------------------------------------------------------------------ 명세서 9절

    @Test
    void T01_B01에_같은_입력을_두_번_보내도_660000에서_600000() throws Exception {
        String body = "{\"last\":" + JSON.readTree(Fixtures.SAMPLE_PLAN).get("last")
                + ",\"priority\":" + JSON.readTree(Fixtures.SAMPLE_PLAN).get("priority") + "}";
        for (int i = 0; i < 2; i++) {
            send(post(BASE + "/plan/preview"), null, body)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.lastTotal").value(660000))
                    .andExpect(jsonPath("$.budgetTotal").value(600000));
        }
    }

    @Test
    void T02_시작_상태_실제_지출_0_여유_100000_현재_40_예상_60() throws Exception {
        start();
        JsonNode home = home();
        assertThat(home.get("summary").get("actualSpent").asLong()).isZero();
        assertThat(home.get("summary").get("available").asLong()).isEqualTo(100000);
        assertThat(rate(home, "currentRate")).isEqualTo(40.0);
        assertThat(rate(home, "projectedRate")).isEqualTo(60.0);
    }

    @Test
    void T03_카페_50000_후_10000_추가_누계_60000_경고_없음_여유_100000() throws Exception {
        start();
        addExpense(1, 50000).andExpect(status().isCreated());
        addExpense(2, 10000).andExpect(status().isCreated()).andExpect(jsonPath("$.warnings").isEmpty());

        JsonNode home = home();
        assertThat(home.get("categories").get(4).get("spent").asLong()).isEqualTo(60000);
        assertThat(home.get("warnings")).isEmpty();
        assertThat(home.get("summary").get("available").asLong()).isEqualTo(100000);
    }

    @Test
    void T04_카페_50000_후_20000_추가_경고_닫기_지출_70000_초과_10000_여유_90000() throws Exception {
        start();
        addExpense(1, 50000).andExpect(status().isCreated());
        addExpense(2, 20000).andExpect(status().isCreated())
                .andExpect(jsonPath("$.warnings[0].excess").value(10000));

        // 경고를 닫으면 B02를 부르지 않는다. 지출은 그대로 남는다.
        JsonNode home = home();
        assertThat(home.get("summary").get("actualSpent").asLong()).isEqualTo(70000);
        assertThat(home.get("warnings").get(0).get("excess").asLong()).isEqualTo(10000);
        assertThat(home.get("summary").get("available").asLong()).isEqualTo(90000);
    }

    @Test
    void T05_T04에서_배달_1회_감액_식비_220000_카페_70000_여유_100000_경고_해제() throws Exception {
        start();
        addExpense(1, 50000);
        addExpense(2, 20000);
        send(post(BASE + "/adjustments"), 3L, "{\"category\":\"CAFE\",\"optionCode\":\"CUT_FOOD\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(4));

        JsonNode home = home();
        assertThat(categoryBudget(home, "FOOD")).isEqualTo(220000);
        assertThat(categoryBudget(home, "CAFE")).isEqualTo(70000);
        assertThat(home.get("summary").get("available").asLong()).isEqualTo(100000);
        assertThat(home.get("warnings")).isEmpty();
    }

    @Test
    void T06_B03에서_100000_입력하면_예산_이내_잔액_0_NONE으로_확정() throws Exception {
        start();
        send(post(BASE + "/events/preview"), 1L,
                "{\"action\":\"CREATE\",\"title\":\"크리스마스 약속\",\"date\":\"2026-12-24\",\"expectedAmount\":100000}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WITHIN_BUDGET"))
                .andExpect(jsonPath("$.availableBeforeAdjustment").value(0))
                .andExpect(jsonPath("$.options").isEmpty());
        send(post(BASE + "/events"), 1L,
                "{\"title\":\"크리스마스 약속\",\"date\":\"2026-12-24\",\"expectedAmount\":100000,\"optionCode\":\"NONE\"}")
                .andExpect(status().isCreated());
        assertThat(home().get("summary").get("available").asLong()).isZero();
    }

    @Test
    void T07_B03에서_120000_입력_후_취소_부족_20000_카페감액_60_저축감액_56_취소후_여유_100000() throws Exception {
        start();
        JsonNode preview = json(send(post(BASE + "/events/preview"), 1L,
                "{\"action\":\"CREATE\",\"title\":\"크리스마스 약속\",\"date\":\"2026-12-24\",\"expectedAmount\":120000}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OVER_BUDGET"))
                .andExpect(jsonPath("$.shortfall").value(20000)));

        assertThat(optionRate(preview, "CUT_CAFE")).isEqualTo(60.0);
        assertThat(optionRate(preview, "REDUCE_SAVING")).isEqualTo(56.0);

        // 취소 = B04를 부르지 않음. 미리보기는 저장하지 않는다.
        JsonNode home = home();
        assertThat(home.get("version").asLong()).isEqualTo(1);
        assertThat(home.get("summary").get("available").asLong()).isEqualTo(100000);
    }

    private static double optionRate(JsonNode preview, String code) {
        for (JsonNode option : preview.get("options")) {
            if (option.get("code").asString().equals(code)) {
                return option.get("projectedRateAfter").asDouble();
            }
        }
        throw new AssertionError("선택지 " + code + "가 없습니다: " + preview.get("options"));
    }

    @Test
    void T08_카페_20000_감액_후_약속_120000_등록_생활비_580000_일정_120000_실제_0_여유_0() throws Exception {
        t08();
        JsonNode summary = home().get("summary");
        assertThat(summary.get("livingCost").asLong()).isEqualTo(580000);
        assertThat(summary.get("eventCost").asLong()).isEqualTo(120000);
        assertThat(summary.get("actualSpent").asLong()).isZero();
        assertThat(summary.get("available").asLong()).isZero();
    }

    @Test
    void T09_T08_후_실제_90000_ADD_SAVING_실제_90000_저축_130000_예상_66_현재_40() throws Exception {
        long eventId = t08();
        // 기능명세서 5쪽 A1: 실제 9만 원 입력 → 여유 3만 원 (미리보기)
        send(post(BASE + "/events/" + eventId + "/settlement/preview"), 2L, "{\"actualAmount\":90000}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNDER"))
                .andExpect(jsonPath("$.availableBeforeAdjustment").value(30000));

        settle(eventId, 2, 90000, "ADD_SAVING").andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.status").value("SETTLED"));

        JsonNode home = home();
        assertThat(home.get("summary").get("actualSpent").asLong()).isEqualTo(90000);
        assertThat(home.get("plan").get("goal").get("monthlySaving").asLong()).isEqualTo(130000);
        assertThat(rate(home, "projectedRate")).isEqualTo(66.0);
        assertThat(rate(home, "currentRate")).isEqualTo(40.0);
        assertThat(home.get("summary").get("available").asLong()).isZero();
    }

    @Test
    void T10_T08_후_실제_150000_CUT_CAFE_FOOD_생활비_550000_일정_150000_여유_0_예상_60() throws Exception {
        long eventId = t08();
        // 기능명세서 5쪽 B1: 실제 15만 원 입력 → 3만 원 부족 (미리보기)
        send(post(BASE + "/events/" + eventId + "/settlement/preview"), 2L, "{\"actualAmount\":150000}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OVER"))
                .andExpect(jsonPath("$.shortfall").value(30000));

        settle(eventId, 2, 150000, "CUT_CAFE_FOOD").andExpect(status().isOk());

        JsonNode home = home();
        assertThat(home.get("summary").get("livingCost").asLong()).isEqualTo(550000);
        assertThat(home.get("summary").get("eventCost").asLong()).isEqualTo(150000);
        assertThat(home.get("summary").get("available").asLong()).isZero();
        assertThat(rate(home, "projectedRate")).isEqualTo(60.0);
    }

    @Test
    void T11_T08_후_실제_0_NONE_정산_완료_일정_비용_0_여유_120000() throws Exception {
        long eventId = t08();
        settle(eventId, 2, 0, "NONE").andExpect(status().isOk());

        JsonNode home = home();
        assertThat(home.get("summary").get("eventCost").asLong()).isZero();
        assertThat(home.get("summary").get("available").asLong()).isEqualTo(120000);
        // 미입력(null)과 구분: 0원도 SETTLED, A04에 1건
        mvc.perform(get(BASE + "/events"))
                .andExpect(jsonPath("$.items[0].actualAmount").value(0))
                .andExpect(jsonPath("$.items[0].status").value("SETTLED"));
        mvc.perform(get(BASE + "/expenses")).andExpect(jsonPath("$.items.length()").value(1));
    }

    @Test
    void T12_T09_저장을_기존_버전으로_재전송하면_409_저축_130000_유지_지출_내역_1건() throws Exception {
        long eventId = t08();
        settle(eventId, 2, 90000, "ADD_SAVING").andExpect(status().isOk());

        settle(eventId, 2, 90000, "ADD_SAVING")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_VERSION"));

        assertThat(home().get("plan").get("goal").get("monthlySaving").asLong()).isEqualTo(130000);
        mvc.perform(get(BASE + "/expenses")).andExpect(jsonPath("$.items.length()").value(1));
    }

    @Test
    void T13_T08_일정_삭제_전_미리보기_후_삭제_여유_120000_카페_40000_유지_일정_목록_비움() throws Exception {
        long eventId = t08();
        send(post(BASE + "/events/preview"), 2L, "{\"action\":\"DELETE\",\"eventId\":" + eventId + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.options").isEmpty());
        send(delete(BASE + "/events/" + eventId), 2L, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(3));

        JsonNode home = home();
        assertThat(home.get("summary").get("available").asLong()).isEqualTo(120000);
        assertThat(categoryBudget(home, "CAFE")).isEqualTo(40000);
        mvc.perform(get(BASE + "/events")).andExpect(jsonPath("$.items").isEmpty());
    }

    // ------------------------------------------------------------------ 재실행

    @Test
    void 서버를_다시_켜도_schema_sql이_데이터를_지우지_않는다() throws Exception {
        long eventId = t08();
        settle(eventId, 2, 90000, "ADD_SAVING").andExpect(status().isOk());
        String before = home().toString();

        // 서버 시작 때마다 실행되는 schema.sql을 한 번 더 실행한다 (CREATE TABLE IF NOT EXISTS)
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(dataSource);

        assertThat(home().toString()).isEqualTo(before);
    }
}
