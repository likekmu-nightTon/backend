package com.example.demo.finance;

import com.example.demo.DbTest;
import com.example.demo.month.MonthChange;
import com.example.demo.month.MonthStore;
import com.example.demo.plan.SamplePlan;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class FinanceApiTest extends DbTest {
    static final String MONTH = "2024-02";
    static final String BASE = "/api/v1/months/" + MONTH;
    static final String GOAL = """
            {"name":"노트북","category":"ELECTRONICS","targetDate":null,"targetAmount":1000000}
            """;
    static final String INCOME = """
            {"date":"2024-02-29","category":"SECONDHAND","name":"중고거래","amount":30000,"goalId":1}
            """;

    @Autowired MockMvc mvc;
    @Autowired MonthStore store;

    @BeforeEach
    void setupMonth() {
        store.saveMonth(MONTH, 0, List.of(new MonthChange.SavePlan(SamplePlan.PLAN)));
    }

    ResultActions write(MockHttpServletRequestBuilder req, long version, String body) throws Exception {
        return mvc.perform(req.header("X-Plan-Version", version).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    long save(MockHttpServletRequestBuilder req, long version, String body) throws Exception {
        String json = write(req, version, body).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(version + 1))
                .andReturn().getResponse().getContentAsString();
        return JsonMapper.builder().build().readTree(json).path("targetId").asLong();
    }

    void available(int version, long amount) throws Exception {
        mvc.perform(get(BASE + "/home")).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(version))
                .andExpect(jsonPath("$.summary.available").value(amount));
    }

    @Test
    void incomeMovesBetweenAccountsAndReversesExactlyOnce() throws Exception {
        long id = save(post(BASE + "/incomes"), 1, INCOME);
        available(2, 100000);
        mvc.perform(get(BASE + "/records?filter=INCOME")).andExpect(jsonPath("$.incomeTotal").value(830000))
                .andExpect(jsonPath("$.items[0].amount").value(30000));
        mvc.perform(get(BASE + "/goals/1")).andExpect(jsonPath("$.item.savedAmount").value(230000));
        save(post(BASE + "/goals"), 2, GOAL);
        save(put(BASE + "/incomes/" + id), 3, INCOME.replace("Id\":1", "Id\":3").replace("30000", "50000"));
        mvc.perform(get(BASE + "/goals/1/history")).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get(BASE + "/goals/3/history")).andExpect(jsonPath("$.items[0].amount").value(50000));
        write(delete(BASE + "/goals/3"), 4, "").andExpect(status().isConflict());
        save(put(BASE + "/incomes/" + id), 4, INCOME.replace("Id\":1", "Id\":null"));
        available(5, 130000);
        save(delete(BASE + "/incomes/" + id), 5, "");
        available(6, 100000);
        save(delete(BASE + "/goals/3"), 6, "");
    }

    @Test
    void monthlyEquivalentAndCarryOverAreStable() throws Exception {
        String weekly = """
                {"name":"회비","category":"ETC","amount":10000,"cycle":"WEEKLY","payDay":0}
                """;
        String yearly = """
                {"name":"구독","category":"SUBSCRIPTION","amount":120001,"cycle":"YEARLY","payMonth":3}
                """;
        long id = save(post(BASE + "/fixed-expenses"), 1, weekly);
        save(post(BASE + "/fixed-expenses"), 2, yearly);
        available(3, 50000);
        mvc.perform(get(BASE + "/fixed-expenses")).andExpect(jsonPath("$.items[0].monthlyAmount").value(40000))
                .andExpect(jsonPath("$.items[1].monthlyAmount").value(10000));
        store.saveMonth(MONTH, 3, List.of(new MonthChange.SavePlan(SamplePlan.PLAN)));
        available(4, 50000);
        store.saveMonth("2024-03", 0, List.of(new MonthChange.SavePlan(SamplePlan.PLAN)));
        assertThat(store.loadMonth("2024-03").plan().extras().fixedCost()).isEqualTo(50000);
        save(put(BASE + "/fixed-expenses/" + id), 4, weekly.replace("ETC", "TRANSPORT")
                .replace("0}", "0,\"includedInBudget\":true}"));
        available(5, 90000);
        save(delete(BASE + "/fixed-expenses/" + id), 5, "");
        available(6, 90000);
        write(post(BASE + "/fixed-expenses"), 6, weekly.replace("Day\":0", "Day\":7"))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void carriedFixedExpensesArePreviewedBeforeFirstSave() throws Exception {
        save(post(BASE + "/fixed-expenses"), 1, """
                {"name":"통신비","category":"TELECOM","amount":20000,"cycle":"MONTHLY","payDay":25}
                """);
        save(post(BASE + "/fixed-expenses"), 2, """
                {"name":"정기권","category":"TRANSPORT","amount":40000,"cycle":"MONTHLY","payDay":1,"includedInBudget":true}
                """);
        // 3월 계획 없이 4월로 건너뛰어도 가장 가까운 이전 계획(2월)에서 가져온다.
        String next = "/api/v1/months/2024-04";
        for (int i = 0; i < 2; i++) {
            mvc.perform(get(next + "/fixed-expenses")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(0))
                    .andExpect(jsonPath("$.items.length()").value(2))
                    .andExpect(jsonPath("$.items[0].fixedId").value(0))
                    .andExpect(jsonPath("$.items[0].name").value("통신비"))
                    .andExpect(jsonPath("$.items[0].monthlyAmount").value(20000))
                    .andExpect(jsonPath("$.items[0].includedInBudget").value(false))
                    .andExpect(jsonPath("$.items[1].includedInBudget").value(true));
        }
        mvc.perform(get(next + "/finance")).andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.fixedExpenses.length()").value(2));
        // 조회만으로는 고정비 행도, 계획도 만들지 않는다.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM fixed_expenses WHERE `month` = '2024-04'", Integer.class))
                .isZero();
        assertThat(store.loadMonth("2024-04").version()).isZero();

        // 저장 후 여유 금액 = 예산 밖 고정비(통신비 2만 원)만 뺀 금액. 예산에 포함한 정기권은 다시 빼지 않는다.
        store.saveMonth("2024-04", 0, List.of(new MonthChange.SavePlan(SamplePlan.PLAN)));
        mvc.perform(get(next + "/home")).andExpect(jsonPath("$.summary.available").value(80000));
        mvc.perform(get(next + "/fixed-expenses")).andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].fixedId").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.items[0].monthlyAmount").value(20000));

        // 같은 달을 다시 저장해도 두 번 이월하지 않고, 이미 계획이 있는 달은 그 달의 값을 쓴다.
        store.saveMonth("2024-04", 1, List.of(new MonthChange.SavePlan(SamplePlan.PLAN)));
        mvc.perform(get(next + "/home")).andExpect(jsonPath("$.summary.available").value(80000));
        String json = mvc.perform(get(next + "/fixed-expenses")).andReturn().getResponse().getContentAsString();
        long telecom = JsonMapper.builder().build().readTree(json).at("/items/0/fixedId").asLong();
        save(delete(next + "/fixed-expenses/" + telecom), 2, "");
        mvc.perform(get(next + "/fixed-expenses")).andExpect(jsonPath("$.items.length()").value(1));
        mvc.perform(get(next + "/home")).andExpect(jsonPath("$.summary.available").value(100000));
    }

    @Test
    void nothingIsCarriedWithoutAnEarlierPlan() throws Exception {
        mvc.perform(get("/api/v1/months/2024-01/fixed-expenses")).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void depositsAndTipsOnlyAffectSelectedGoal() throws Exception {
        save(post(BASE + "/goals"), 1, GOAL);
        save(put(BASE + "/goals/2/primary"), 2, "");
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.plan.goal.name").value("노트북"))
                .andExpect(jsonPath("$.summary.daysLeft").value(org.hamcrest.Matchers.nullValue()));
        String tip = """
                {"cuts":[{"category":"CAFE","amount":10000,"tipId":"CUT_CAFE"}]}
                """;
        save(post(BASE + "/goals/2/tips"), 3, tip);
        write(post(BASE + "/goals/2/tips"), 4, tip).andExpect(status().isConflict());
        save(post(BASE + "/goals/2/deposits"), 4, """
                {"fromSpare":15000,"cuts":[{"category":"FOOD","amount":10000},{"category":"SHOPPING","amount":5000}]}
                """);
        available(5, 85000);
        mvc.perform(get(BASE + "/goals")).andExpect(jsonPath("$.items[0].savedAmount").value(40000))
                .andExpect(jsonPath("$.items[1].savedAmount").value(200000));
        write(post(BASE + "/goals/2/deposits"), 5, """
                {"fromSpare":85001}
                """).andExpect(status().isConflict());
        write(post(BASE + "/goals/2/deposits"), 5, """
                {"cuts":[{"category":"TRANSIT","amount":1}]}
                """).andExpect(status().isConflict());
        available(5, 85000);
    }

    @Test
    void closedMonthIsProcessedOnce() throws Exception {
        save(put(BASE + "/auto-saving"), 1, """
                {"enabled":true,"goalId":1}
                """);
        save(post(BASE + "/auto-saving/execute"), 2, "");
        write(post(BASE + "/auto-saving/execute"), 3, "").andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(3));
        available(3, 0);
        mvc.perform(get(BASE + "/goals/1/history")).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].amount").value(100000));
    }

    @Test
    void invalidRequestsAndOverflowLeaveTheMonthIntact() throws Exception {
        write(post(BASE + "/incomes"), 1, INCOME.replace("2024-02-29", "2024-03-01"))
                .andExpect(status().isUnprocessableContent());
        write(post(BASE + "/incomes"), 1, INCOME.replace("30000", "1000000000000"))
                .andExpect(status().isUnprocessableContent());
        write(post(BASE + "/incomes"), 1, INCOME.replace("Id\":1", "Id\":999"))
                .andExpect(status().isNotFound());
        write(post(BASE + "/incomes"), 0, INCOME).andExpect(status().isConflict());
        available(1, 100000);
        mvc.perform(get(BASE + "/incomes")).andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void splitAdjustmentsRecheckTheWholeAllocation() throws Exception {
        store.saveMonth(MONTH, 1, List.of(new MonthChange.AddExpense(java.time.LocalDate.of(2024, 2, 1),
                com.example.demo.budget.Category.CAFE, 80000, "카페")));
        String split = """
                {"category":"CAFE","allocations":[{"optionCode":"CUT_FOOD","amount":10000},
                {"optionCode":"CUT_SHOPPING","amount":10000}]}
                """;
        var url = BASE + "/adjustments";
        write(post(url), 2, split.replace("SHOPPING", "FOOD")).andExpect(status().isUnprocessableContent());
        write(post(url), 2, split.replace("10000", "9999")).andExpect(status().isConflict());
        write(post(url), 2, split.replace("SHOPPING", "TRANSIT")).andExpect(status().isConflict());
        available(2, 80000);
        write(post(url), 2, split).andExpect(status().isOk());
        available(3, 100000);
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.warnings").isEmpty())
                .andExpect(jsonPath("$.plan.budget.CAFE").value(80000))
                .andExpect(jsonPath("$.plan.budget.FOOD").value(220000))
                .andExpect(jsonPath("$.plan.budget.SHOPPING").value(70000));
        write(post(url), 2, split).andExpect(status().isConflict());
    }

    @Test
    void calendarMetadataSurvivesLegacyEditsAndRepeatedSettlement() throws Exception {
        String input = """
                {"title":"약속","date":"2024-02-14","expectedAmount":120000,"optionCode":"CUT_CAFE",
                 "category":"SOCIAL","startTime":"19:00","googleEventId":"meeting_20240214"}
                """;
        String events = BASE + "/events";
        String preview = input.replace("\"optionCode\":\"CUT_CAFE\"", "\"action\":\"CREATE\"");
        write(post(events + "/preview"), 1, preview).andExpect(status().isOk())
                .andExpect(jsonPath("$.shortfall").value(20000));
        write(post(events), 1, input.replace("19:00", "25:99")).andExpect(status().isUnprocessableContent());
        var saved = write(post(events), 1, input).andExpect(status().isCreated()).andReturn().getResponse();
        long id = JsonMapper.builder().build().readTree(saved.getContentAsString()).path("eventId").asLong();
        write(post(events), 2, input).andExpect(status().isConflict()).andExpect(jsonPath("$.field").value("googleEventId"));
        mvc.perform(get(BASE + "/records")).andExpect(jsonPath("$.items").isEmpty());
        String url = events + "/" + id;
        write(put(url + "/settlement"), 2, """
                {"actualAmount":90000,"optionCode":"ADD_SAVING"}
                """).andExpect(status().isOk());
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.summary.projectedRate").value(66.0));
        write(put(url), 3, """
                {"title":"수정한 약속","date":"2024-02-15","expectedAmount":120000,"optionCode":"NONE"}
                """).andExpect(status().isOk());
        write(put(url + "/settlement"), 4, """
                {"actualAmount":0,"optionCode":"NONE"}
                """).andExpect(status().isOk());
        mvc.perform(get(events)).andExpect(jsonPath("$.items[0].category").value("SOCIAL"))
                .andExpect(jsonPath("$.items[0].startTime").value("19:00"))
                .andExpect(jsonPath("$.items[0].googleEventId").value("meeting_20240214"));
        mvc.perform(get(BASE + "/expenses")).andExpect(jsonPath("$.items[0].eventCategory").value("SOCIAL"));
        mvc.perform(get(BASE + "/records?filter=EXPENSE")).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].amount").value(0)).andExpect(jsonPath("$.items[0].startTime").value("19:00"));
    }

    @Test
    void legacyGoalMigratesWithoutDoubleCountingAndRollsBackOnFailure() throws Exception {
        jdbc.update("DELETE FROM goal_accounts WHERE `month` = ?", MONTH);
        jdbc.update("""
                INSERT INTO savings_goals (`month`,name,target_date,target_amount,saved_amount,monthly_saving)
                VALUES (?, '여행', '2027-02-02', 500000, 200000, 100000)
                """, MONTH);
        available(1, 100000);
        write(post(BASE + "/incomes"), 1, INCOME.replace("30000", "1000000000000"))
                .andExpect(status().isUnprocessableContent());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM savings_goals", Integer.class)).isOne();
        save(post(BASE + "/incomes"), 1, INCOME);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM savings_goals", Integer.class)).isZero();
        var json = mvc.perform(get(BASE + "/home")).andReturn().getResponse().getContentAsString();
        write(put(BASE + "/plan"), 2, JsonMapper.builder().build().readTree(json).path("plan").toString())
                .andExpect(status().isOk());
        available(3, 100000);
        mvc.perform(get(BASE + "/goals/1")).andExpect(jsonPath("$.item.savedAmount").value(230000));
    }

    @Test
    void primaryWithoutDeadlineRoundTripsAndKeepsOtherGoals() throws Exception {
        save(post(BASE + "/goals"), 1, GOAL);
        save(put(BASE + "/goals/2/primary"), 2, "");
        var json = mvc.perform(get(BASE + "/home")).andReturn().getResponse().getContentAsString();
        write(put(BASE + "/plan"), 3, JsonMapper.builder().build().readTree(json).path("plan").toString())
                .andExpect(status().isOk());
        mvc.perform(get(BASE + "/goals")).andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[1].savedAmount").value(200000));
    }

    @Test
    void convertingPlannedSavingsDoesNotChargeTheSameAmountTwice() throws Exception {
        save(post(BASE + "/goals/1/deposits"), 1, """
                {"fromPlanned":30000}
                """);
        available(2, 100000);
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.plan.goal.savedAmount").value(230000))
                .andExpect(jsonPath("$.plan.goal.monthlySaving").value(70000))
                .andExpect(jsonPath("$.summary.projectedRate").value(60.0));
        write(post(BASE + "/goals/1/deposits"), 2, """
                {"fromPlanned":70001}
                """).andExpect(status().isConflict());
        available(2, 100000);
    }

    @Test
    void goalCreateRollsBackBudgetAndAccountTogether() throws Exception {
        String funding = """
                {"name":"등록금","category":"EDUCATION","targetAmount":2500000,"monthlySaving":95000,
                 "fromSpare":10000,"cuts":[{"category":"CAFE","amount":5000}]}
                """;
        write(post(BASE + "/goals"), 1, funding).andExpect(status().isConflict());
        available(1, 100000);
        mvc.perform(get(BASE + "/goals")).andExpect(jsonPath("$.items.length()").value(1));
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.plan.budget.CAFE").value(60000));
        save(post(BASE + "/goals"), 1, funding.replace("95000", "5000"));
        available(2, 85000);
        mvc.perform(get(BASE + "/finance")).andExpect(jsonPath("$.goals[1].savedAmount").value(15000))
                .andExpect(jsonPath("$.totals.deposited").value(15000));
        mvc.perform(get(BASE + "/savings/comparison")).andExpect(jsonPath("$.items.length()").value(7))
                .andExpect(jsonPath("$.items[0].lastMonth").value(250000));
        mvc.perform(get(BASE + "/savings/tips")).andExpect(jsonPath("$.items").isNotEmpty());
    }

    @Test
    void autoSavingGuardsUnfinishedMonthAndSkipsDeficits() throws Exception {
        String setting = """
                {"enabled":true,"goalId":1}
                """;
        store.saveMonth("2099-01", 0, List.of(new MonthChange.SavePlan(SamplePlan.PLAN)));
        String future = "/api/v1/months/2099-01/auto-saving";
        save(put(future), 1, setting);
        write(post(future + "/execute"), 2, "").andExpect(status().isUnprocessableContent());
        save(put(BASE + "/auto-saving"), 1, setting);
        save(post(BASE + "/fixed-expenses"), 2, """
                {"name":"월세","category":"HOUSING","cycle":"MONTHLY","amount":200000,"payDay":31}
                """);
        save(post(BASE + "/auto-saving/execute"), 3, "");
        available(4, -100000);
        mvc.perform(get(BASE + "/auto-saving")).andExpect(jsonPath("$.item.amount").value(0))
                .andExpect(jsonPath("$.item.processedOn").isNotEmpty());
        mvc.perform(get(BASE + "/goals/1/history")).andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void expandedOperationsAreVisibleInOpenApi() throws Exception {
        var response = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse();
        var doc = JsonMapper.builder().build().readTree(response.getContentAsByteArray());
        var paths = doc.path("paths");
        String base = "/api/v1/months/{month}";
        for (String path : List.of("/incomes", "/fixed-expenses", "/goals", "/goals/{goalId}/history",
                "/savings/tips", "/savings/comparison", "/calendar/google", "/records", "/auto-saving")) {
            assertThat(paths.path(base + path).has("get")).as(path).isTrue();
        }
        assertThat(paths.path(base + "/goals").at("/post/requestBody/content/application~1json/schema/$ref").asString(""))
                .endsWith("/GoalCreate");
        assertThat(doc.at("/components/schemas/EventSaveRequest/properties").has("startTime")).isTrue();
    }
}
