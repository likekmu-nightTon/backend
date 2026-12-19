package com.example.demo.home;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

import com.example.demo.DbTest;
import com.example.demo.budget.Category;
import com.example.demo.month.MonthChange.AddExpense;
import com.example.demo.month.MonthStore;
import com.example.demo.Fixtures;

/** A01 홈 조회를 실제 MySQL(moneyplan_test)로 확인한다. 명세서 4절 예시와 9절 T02·T04. */
class HomeApiTest extends DbTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    MonthStore store;

    /** 목표일(2027-02-02)까지 한국 기준 오늘부터 남은 일수. 명세서 예시(2026-12-19)에서는 45. */
    private static long daysLeft() {
        return ChronoUnit.DAYS.between(LocalDate.now(ZoneId.of("Asia/Seoul")), LocalDate.of(2027, 2, 2));
    }

    private void saveStartPlan() throws Exception {
        mvc.perform(put("/api/v1/months/2026-12/plan")
                        .header("X-Plan-Version", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(Fixtures.SAMPLE_PLAN))
                .andExpect(status().isOk());
    }

    @Test
    void 계획이_없는_달은_빈_응답() throws Exception {
        mvc.perform(get("/api/v1/months/2026-12/home"))
                .andExpect(status().isOk())
                .andExpect(content().json(
                        "{\"version\":0,\"plan\":null,\"summary\":null,\"categories\":[],\"warnings\":[]}",
                        JsonCompareMode.STRICT));
    }

    @Test
    void T02_첫_저장_직후_홈은_명세서_A01_예시와_같다() throws Exception {
        saveStartPlan();

        String expected = """
                {
                  "version": 1,
                  "plan": %s,
                  "summary": {
                    "incomeTotal": 800000, "budgetTotal": 600000, "livingCost": 600000, "eventCost": 0,
                    "actualSpent": 0, "available": 100000, "daysLeft": %d, "currentRate": 40, "projectedRate": 60
                  },
                  "categories": [
                    {"category": "FOOD", "spent": 0, "remaining": 230000},
                    {"category": "TRANSIT", "spent": 0, "remaining": 80000},
                    {"category": "SUBSCRIPTION", "spent": 0, "remaining": 40000},
                    {"category": "SHOPPING", "spent": 0, "remaining": 80000},
                    {"category": "CAFE", "spent": 0, "remaining": 60000},
                    {"category": "DAILY", "spent": 0, "remaining": 50000},
                    {"category": "HOBBY", "spent": 0, "remaining": 60000}
                  ],
                  "warnings": []
                }
                """.formatted(Fixtures.SAMPLE_PLAN, daysLeft());

        mvc.perform(get("/api/v1/months/2026-12/home"))
                .andExpect(status().isOk())
                .andExpect(content().json(expected, JsonCompareMode.STRICT));
    }

    @Test
    void T04_카페_50000_후_20000_추가하면_10000_초과_경고와_여유_90000() throws Exception {
        saveStartPlan();
        store.saveMonth("2026-12", 1, List.of(new AddExpense(LocalDate.of(2026, 12, 19), Category.CAFE, 50000, "")));
        store.saveMonth("2026-12", 2, List.of(new AddExpense(LocalDate.of(2026, 12, 19), Category.CAFE, 20000, "")));

        mvc.perform(get("/api/v1/months/2026-12/home"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.summary.actualSpent").value(70000))
                .andExpect(jsonPath("$.summary.available").value(90000))
                .andExpect(jsonPath("$.warnings.length()").value(1))
                .andExpect(jsonPath("$.warnings[0].category").value("CAFE"))
                .andExpect(jsonPath("$.warnings[0].budget").value(60000))
                .andExpect(jsonPath("$.warnings[0].spent").value(70000))
                .andExpect(jsonPath("$.warnings[0].excess").value(10000))
                .andExpect(jsonPath("$.warnings[0].available").value(90000))
                .andExpect(jsonPath("$.warnings[0].options[*].code",
                        Matchers.hasItems("CUT_FOOD", "USE_AVAILABLE")));
    }

    @Test
    void 잘못된_month는_422_INVALID_DATE() throws Exception {
        mvc.perform(get("/api/v1/months/2026-1/home"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVALID_DATE"))
                .andExpect(jsonPath("$.field").value("month"));
    }
}
