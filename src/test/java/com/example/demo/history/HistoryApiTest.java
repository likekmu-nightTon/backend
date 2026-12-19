package com.example.demo.history;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

import com.example.demo.DbTest;
import com.example.demo.Fixtures;
import com.example.demo.budget.Category;
import com.example.demo.month.MonthChange.AddEvent;
import com.example.demo.month.MonthChange.AddExpense;
import com.example.demo.month.MonthChange.SettleEvent;
import com.example.demo.month.MonthStore;

/** A04 지출 내역과 A08 일정 목록을 실제 MySQL(moneyplan_test)로 확인한다. 명세서 5·6절, #15 완료 기준. */
class HistoryApiTest extends DbTest {

    private static final String BASE = "/api/v1/months/2026-12";
    private static final LocalDate DEC_19 = LocalDate.of(2026, 12, 19);
    private static final LocalDate DEC_24 = LocalDate.of(2026, 12, 24);

    @Autowired
    MockMvc mvc;

    @Autowired
    MonthStore store;

    private void saveStartPlan() throws Exception {
        mvc.perform(put(BASE + "/plan").header("X-Plan-Version", "0")
                        .contentType(MediaType.APPLICATION_JSON).content(Fixtures.SAMPLE_PLAN))
                .andExpect(status().isOk());
    }

    /** 다음 저장에 쓸 현재 버전. */
    private long version() {
        return store.loadMonth("2026-12").version();
    }

    private long addEvent(String title, LocalDate date, long expected) {
        return store.saveMonth("2026-12", version(), List.of(new AddEvent(title, date, expected))).targetId();
    }

    private long addExpense(LocalDate date, Category category, long amount, String memo) {
        return store.saveMonth("2026-12", version(), List.of(new AddExpense(date, category, amount, memo))).targetId();
    }

    private void settle(long eventId, long actual) {
        store.saveMonth("2026-12", version(), List.of(new SettleEvent(eventId, actual)));
    }

    @Test
    void 계획이_없어도_빈_목록() throws Exception {
        mvc.perform(get(BASE + "/expenses"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"items\":[]}", JsonCompareMode.STRICT));
        mvc.perform(get(BASE + "/events"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"items\":[]}", JsonCompareMode.STRICT));
    }

    @Test
    void A04_명세서_예시_정산한_일정과_일반_지출이_날짜_내림차순() throws Exception {
        saveStartPlan();
        long expenseId = addExpense(DEC_19, Category.CAFE, 20000, "친구와 카페");
        long eventId = addEvent("크리스마스 약속", DEC_24, 120000);
        settle(eventId, 90000);

        mvc.perform(get(BASE + "/expenses"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"items": [
                          {"kind":"EVENT","id":%d,"date":"2026-12-24","amount":90000,"category":null,"memo":"크리스마스 약속"},
                          {"kind":"EXPENSE","id":%d,"date":"2026-12-19","amount":20000,"category":"CAFE","memo":"친구와 카페"}
                        ]}
                        """.formatted(eventId, expenseId), JsonCompareMode.STRICT));
    }

    @Test
    void A04_정산_전_일정은_빼고_0원_정산은_넣는다() throws Exception {
        saveStartPlan();
        long planned = addEvent("예정 약속", DEC_24, 50000);
        mvc.perform(get(BASE + "/expenses")).andExpect(jsonPath("$.items").isEmpty());

        settle(planned, 0);
        mvc.perform(get(BASE + "/expenses"))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].kind").value("EVENT"))
                .andExpect(jsonPath("$.items[0].amount").value(0));
    }

    @Test
    void A04_같은_날은_kind_오름차순_그다음_ID_내림차순() throws Exception {
        saveStartPlan();
        long first = addExpense(DEC_24, Category.CAFE, 1000, "");
        long second = addExpense(DEC_24, Category.FOOD, 2000, "");
        long eventId = addEvent("약속", DEC_24, 10000);
        settle(eventId, 10000);

        mvc.perform(get(BASE + "/expenses"))
                .andExpect(jsonPath("$.items[0].kind").value("EVENT"))
                .andExpect(jsonPath("$.items[1].id").value(second))
                .andExpect(jsonPath("$.items[2].id").value(first));
    }

    @Test
    void A08_일정은_날짜_오름차순이고_상태는_PLANNED_SETTLED() throws Exception {
        saveStartPlan();
        long christmas = addEvent("크리스마스 약속", DEC_24, 120000);
        long early = addEvent("동아리 회식", DEC_19, 30000);
        settle(christmas, 90000);

        mvc.perform(get(BASE + "/events"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"items": [
                          {"eventId":%d,"title":"동아리 회식","date":"2026-12-19","expectedAmount":30000,"actualAmount":null,"status":"PLANNED"},
                          {"eventId":%d,"title":"크리스마스 약속","date":"2026-12-24","expectedAmount":120000,"actualAmount":90000,"status":"SETTLED"}
                        ]}
                        """.formatted(early, christmas), JsonCompareMode.STRICT));
    }

    @Test
    void A08_0원_정산도_SETTLED() throws Exception {
        saveStartPlan();
        long eventId = addEvent("약속", DEC_24, 120000);
        settle(eventId, 0);
        mvc.perform(get(BASE + "/events"))
                .andExpect(jsonPath("$.items[0].actualAmount").value(0))
                .andExpect(jsonPath("$.items[0].status").value("SETTLED"));
    }

    @Test
    void 다른_달의_내역은_보이지_않는다() throws Exception {
        saveStartPlan();
        addExpense(DEC_19, Category.CAFE, 1000, "");
        mvc.perform(get("/api/v1/months/2027-01/expenses"))
                .andExpect(content().json("{\"items\":[]}", JsonCompareMode.STRICT));
    }

    @Test
    void 잘못된_month는_422_INVALID_DATE() throws Exception {
        mvc.perform(get("/api/v1/months/2026-13/events"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVALID_DATE"));
    }
}
