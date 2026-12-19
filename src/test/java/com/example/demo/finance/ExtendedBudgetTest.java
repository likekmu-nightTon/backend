package com.example.demo.finance;

import com.example.demo.DbTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ExtendedBudgetTest extends DbTest {
    static final String BASE = "/api/v1/months/2025-11";
    static final String EVENTS = BASE + "/events";
    static final String EVENT = """
            {"title":"동아리","date":"2025-11-18","category":"SOCIAL","expectedAmount":85000,"optionCode":"CUT_FOOD"}
            """;
    static final String CUTS = """
            {"category":"CAFE","allocations":[{"optionCode":"CUT_FOOD","amount":24000},
            {"optionCode":"CUT_SHOPPING","amount":8000}],"leftover":%s}
            """;

    @Autowired MockMvc mvc;
    @Autowired JsonMapper mapper;

    private ResultActions send(MockHttpServletRequestBuilder req, long version, String body) throws Exception {
        return mvc.perform(req.header("X-Plan-Version", version).contentType("application/json").content(body));
    }

    private JsonNode result(ResultActions response) throws Exception {
        return mapper.readTree(response.andExpect(status().is2xxSuccessful()).andReturn().getResponse().getContentAsByteArray());
    }

    private String sample() throws Exception {
        return result(mvc.perform(get(BASE + "/sample"))).toString();
    }

    private void socialPlan() throws Exception {
        String plan = sample().replace("CAFE", "SOCIAL");
        result(send(put(BASE + "/plan"), 0, plan));
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.plan.budget.SOCIAL").value(60000))
                .andExpect(jsonPath("$.summary.available").value(100000));
    }

    @Test
    void cafeAndSocialAreIndependentInPlansAndExpenses() throws Exception {
        var plan = (tools.jackson.databind.node.ObjectNode) mapper.readTree(sample());
        plan.withObjectProperty("last").put("SOCIAL", 40000);
        plan.withObjectProperty("budget").put("SOCIAL", 20000);
        plan.withObjectProperty("priority").put("SOCIAL", "REDUCE");
        send(post(BASE + "/plan/preview"), 0, plan.toString()).andExpect(status().isOk())
                .andExpect(jsonPath("$.budget.SOCIAL").value(20000))
                .andExpect(jsonPath("$.budget.CAFE").value(60000));
        result(send(put(BASE + "/plan"), 0, plan.toString()));
        send(post(BASE + "/expenses"), 1, """
                {"date":"2025-11-02","category":"SOCIAL","amount":25000,"memo":"동아리"}
                """).andExpect(status().isCreated()).andExpect(jsonPath("$.warnings[0].category").value("SOCIAL"))
                .andExpect(jsonPath("$.warnings[0].excess").value(5000));
        result(send(post(BASE + "/adjustments"), 2, """
                {"category":"SOCIAL","optionCode":"CUT_CAFE"}
                """));
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.plan.budget.SOCIAL").value(25000))
                .andExpect(jsonPath("$.plan.budget.CAFE").value(55000))
                .andExpect(jsonPath("$.summary.available").value(80000));
    }

    @Test
    void changingOptionalCategoriesDoesNotLeaveAnOldBudgetOrLoseAnExpense() throws Exception {
        String plan = sample();
        String social = plan.replace("CAFE", "SOCIAL");
        result(send(put(BASE + "/plan"), 0, plan));
        result(send(put(BASE + "/plan"), 1, social));
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.plan.budget.CAFE").doesNotExist())
                .andExpect(jsonPath("$.summary.available").value(100000));
        send(post(BASE + "/goals/1/deposits"), 2, """
                {"cuts":[{"category":"CAFE","amount":1}]}
                """).andExpect(status().isConflict()).andExpect(jsonPath("$.field").value("cuts.category"));
        send(post(BASE + "/expenses"), 2, """
                {"date":"2025-11-15","category":"CAFE","amount":6000}
                """).andExpect(status().isCreated()).andExpect(jsonPath("$.warnings[0].excess").value(6000));
        send(put(BASE + "/plan"), 3, social).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.field").value("budget.CAFE"));
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.plan.budget.CAFE").value(0))
                .andExpect(jsonPath("$.summary.actualSpent").value(6000));
    }

    @Test
    void savingPlanAgainKeepsCarriedPrimaryAndTheOtherGoals() throws Exception {
        String later = "/api/v1/months/2025-12";
        var plan = (tools.jackson.databind.node.ObjectNode) mapper.readTree(sample());
        result(send(put(BASE + "/plan"), 0, plan.toString()));
        result(send(post(BASE + "/goals"), 1, """
                {"name":"여행","category":"TRAVEL","targetAmount":500000,"fromSpare":50000}
                """));
        plan.putNull("goal");
        result(send(put(later + "/plan"), 0, plan.toString()));
        result(send(put(later + "/plan"), 1, plan.toString()));
        mvc.perform(get(later + "/goals")).andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].primary").value(true))
                .andExpect(jsonPath("$.items[0].savedAmount").value(200000))
                .andExpect(jsonPath("$.items[1].savedAmount").value(50000));
        mvc.perform(get(later + "/home")).andExpect(jsonPath("$.summary.available").value(200000));
    }

    @Test
    void nullEstimatesDoNotBehaveLikeFreeEvents() throws Exception {
        socialPlan();
        String pending = EVENT.replace("85000", "null").replace("CUT_FOOD", "NONE");
        send(post(EVENTS + "/preview"), 1, pending.replace("\"optionCode\":\"NONE\"", "\"action\":\"CREATE\""))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UNESTIMATED"));
        long id = result(send(post(EVENTS), 1, pending.replace("\"expectedAmount\":null,", ""))).path("eventId").asLong();
        mvc.perform(get(EVENTS)).andExpect(jsonPath("$.items[0].expectedAmount").value(nullValue()))
                .andExpect(jsonPath("$.items[0].status").value("UNESTIMATED"));
        result(send(put(EVENTS + "/" + id), 2, pending.replace(":null", ":0")));
        mvc.perform(get(EVENTS)).andExpect(jsonPath("$.items[0].expectedAmount").value(0))
                .andExpect(jsonPath("$.items[0].status").value("PLANNED"));
        result(send(put(EVENTS + "/" + id), 3, pending));
        String settlement = EVENTS + "/" + id + "/settlement";
        send(post(settlement + "/preview"), 4, "{\"actualAmount\":30000}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UNESTIMATED"))
                .andExpect(jsonPath("$.difference").value(nullValue()));
        result(send(put(settlement), 4, "{\"actualAmount\":30000,\"optionCode\":\"NONE\"}"));
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.summary.actualSpent").value(30000))
                .andExpect(jsonPath("$.summary.available").value(100000));
        send(put(EVENTS + "/" + id), 5, pending.replace(":null", ":0")).andExpect(status().isConflict());
    }

    @Test
    void categoryDeficitUsesAnotherBudgetAndOnlyChargesOnce() throws Exception {
        socialPlan();
        String preview = EVENT.replace("\"optionCode\":\"CUT_FOOD\"", "\"action\":\"CREATE\"");
        send(post(EVENTS + "/preview"), 1, preview).andExpect(status().isOk())
                .andExpect(jsonPath("$.categoryImpact.remainingBefore").value(60000))
                .andExpect(jsonPath("$.categoryImpact.remainingAfter").value(-25000))
                .andExpect(jsonPath("$.categoryImpact.categoryShortfall").value(25000))
                .andExpect(jsonPath("$.categoryImpact.monthlyShortfall").value(0))
                .andExpect(jsonPath("$.availableBeforeAdjustment").value(75000));
        long id = result(send(post(EVENTS), 1, EVENT)).path("eventId").asLong();
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.summary.available").value(100000))
                .andExpect(jsonPath("$.summary.actualSpent").value(0))
                .andExpect(jsonPath("$.plan.budget.SOCIAL").value(85000))
                .andExpect(jsonPath("$.plan.budget.FOOD").value(205000));
        send(post(EVENTS + "/preview"), 2, preview.replace("\"CREATE\"", "\"UPDATE\",\"eventId\":" + id)
                .replace("85000", "90000")).andExpect(status().isOk())
                .andExpect(jsonPath("$.shortfall").value(5000));
        String settle = EVENTS + "/" + id + "/settlement";
        result(send(put(settle), 2, "{\"actualAmount\":65000,\"optionCode\":\"ADD_SAVING\"}"));
        result(send(put(settle), 3, "{\"actualAmount\":65000,\"optionCode\":\"NONE\"}"));
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.summary.actualSpent").value(65000))
                .andExpect(jsonPath("$.plan.budget.SOCIAL").value(65000))
                .andExpect(jsonPath("$.plan.goal.monthlySaving").value(120000))
                .andExpect(jsonPath("$.summary.available").value(100000));
    }

    @Test
    void reservationMovesBetweenCategoriesAndSettlementSpendsOnlyTheNewAmount() throws Exception {
        socialPlan();
        String original = EVENT.replace("85000", "50000").replace("CUT_FOOD", "NONE");
        long id = result(send(post(EVENTS), 1, original)).path("eventId").asLong();
        var categories = result(mvc.perform(get(BASE + "/home"))).path("categories");
        assertThat(categories.valueStream().filter(c -> c.path("category").asString().equals("SOCIAL")))
                .singleElement().satisfies(c -> {
                    assertThat(c.path("spent").asLong()).isZero();
                    assertThat(c.path("reserved").asLong()).isEqualTo(50000);
                    assertThat(c.path("remaining").asLong()).isEqualTo(10000);
                });
        String event = EVENTS + "/" + id;
        result(send(put(event), 2, """
                {"title":"모임 식사","date":"2025-11-18","category":"FOOD","optionCode":"NONE"}
                """));
        mvc.perform(get(EVENTS)).andExpect(jsonPath("$.items[0].expectedAmount").value(50000));
        result(send(post(EVENTS), 3, original));
        String settle = event + "/settlement";
        send(post(settle + "/preview"), 4, "{\"actualAmount\":240000}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.shortfall").value(10000))
                .andExpect(jsonPath("$.availableBeforeAdjustment").value(90000));
        result(send(put(settle), 4, "{\"actualAmount\":240000,\"optionCode\":\"USE_AVAILABLE\"}"));
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.summary.actualSpent").value(240000))
                .andExpect(jsonPath("$.summary.eventCost").value(290000))
                .andExpect(jsonPath("$.plan.budget.FOOD").value(240000))
                .andExpect(jsonPath("$.summary.available").value(90000))
                .andExpect(jsonPath("$.warnings").isEmpty());
    }

    @Test
    void availableAndLowerExpectedApplyThePreviewedCosts() throws Exception {
        socialPlan();
        result(send(post(EVENTS), 1, EVENT.replace("CUT_FOOD", "USE_AVAILABLE")));
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.summary.available").value(75000));
        result(send(post(EVENTS), 2, EVENT.replace("CUT_FOOD", "LOWER_EXPECTED")));
        mvc.perform(get(EVENTS)).andExpect(jsonPath("$.items[1].expectedAmount").value(0));
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.summary.available").value(75000));
    }

    @ParameterizedTest
    @ValueSource(strings = {"GOAL", "CATEGORY", "AVAILABLE"})
    void cutsCanExceedExcessAndAllocateTheRestExactlyOnce(String type) throws Exception {
        result(send(put(BASE + "/plan"), 0, sample()));
        result(send(post(BASE + "/expenses"), 1, """
                {"date":"2025-11-17","category":"CAFE","amount":78000}
                """));
        var url = BASE + "/adjustments";
        send(post(url), 2, CUTS.formatted("{\"type\":\"GOAL\",\"goalId\":99}")).andExpect(status().isNotFound());
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.plan.budget.FOOD").value(230000));
        if (type.equals("AVAILABLE")) {
            var valid = CUTS.formatted("{\"type\":\"AVAILABLE\"}");
            for (String input : new String[]{valid.replace("CUT_SHOPPING", "USE_AVAILABLE"),
                    valid.replace(",\"leftover\":{\"type\":\"AVAILABLE\"}", ""),
                    valid.replace("24000", "10000"),
                    CUTS.formatted("{\"type\":\"CATEGORY\",\"category\":\"FOOD\"}")}) {
                send(post(url), 2, input).andExpect(status().isConflict());
            }
        }
        String payload = CUTS.formatted(switch (type) {
            case "GOAL" -> "{\"type\":\"GOAL\",\"goalId\":1}";
            case "CATEGORY" -> "{\"type\":\"CATEGORY\",\"category\":\"HOBBY\"}";
            default -> "{\"type\":\"AVAILABLE\"}";
        });
        send(post(url), 2, payload).andExpect(status().isOk())
                .andExpect(jsonPath("$.recoveredAmount").value(18000))
                .andExpect(jsonPath("$.leftoverAmount").value(14000));
        send(post(url), 2, payload).andExpect(status().isConflict());
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.plan.budget.CAFE").value(78000))
                .andExpect(jsonPath("$.plan.budget.HOBBY").value(type.equals("CATEGORY") ? 74000 : 60000))
                .andExpect(jsonPath("$.plan.goal.savedAmount").value(type.equals("GOAL") ? 214000 : 200000))
                .andExpect(jsonPath("$.summary.available").value(type.equals("AVAILABLE") ? 114000 : 100000))
                .andExpect(jsonPath("$.warnings").isEmpty());
    }

    @Test
    void cumulativeSavingsRollFromNovemberIntoJanuaryWithoutReservingPastDepositsAgain() throws Exception {
        String december = "/api/v1/months/2025-12";
        String january = "/api/v1/months/2026-01";
        var plan = (tools.jackson.databind.node.ObjectNode) mapper.readTree(sample());
        plan.putNull("goal");
        result(send(put(BASE + "/plan"), 0, plan.toString()));
        result(send(post(BASE + "/goals"), 1, """
                {"name":"여행","category":"TRAVEL","targetAmount":500000,"fromSpare":100000}
                """));
        result(send(put(december + "/plan"), 0, plan.toString()));
        mvc.perform(get(december + "/home")).andExpect(jsonPath("$.summary.available").value(200000))
                .andExpect(jsonPath("$.plan.goal.savedAmount").value(100000));
        result(send(post(december + "/goals/2/deposits"), 1, "{\"fromSpare\":150000}"));
        result(send(put(january + "/plan"), 0, plan.toString()));
        result(send(post(january + "/goals/2/deposits"), 1, "{\"fromSpare\":200000}"));
        mvc.perform(get(january + "/goals/2")).andExpect(jsonPath("$.item.originMonth").value("2025-11"))
                .andExpect(jsonPath("$.item.savedAmount").value(450000))
                .andExpect(jsonPath("$.item.deposited").value(200000))
                .andExpect(jsonPath("$.item.currentRate").value(90.0));
        mvc.perform(get(january + "/goals/2/history")).andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].amount").value(200000));
        mvc.perform(get(december + "/goals/2/history")).andExpect(jsonPath("$.items.length()").value(2));
        mvc.perform(get(BASE + "/goals/2/history")).andExpect(jsonPath("$.items.length()").value(1));
        mvc.perform(get(january + "/home")).andExpect(jsonPath("$.summary.available").value(0));
        var id = result(send(post(january + "/goals"), 2, """
                {"name":"다른 목표","category":"OTHER","targetAmount":100000}
                """)).path("targetId").asLong();
        assertThat(id).isNotEqualTo(2);
        mvc.perform(get(january + "/goals/" + id + "/history")).andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void laterBalanceLimitRollsBackTheOriginalDepositAndBothVersions() throws Exception {
        var plan = (tools.jackson.databind.node.ObjectNode) mapper.readTree(sample());
        plan.withObjectProperty("goal").put("savedAmount", 999999999990L);
        String later = "/api/v1/months/2025-12";
        result(send(put(BASE + "/plan"), 0, plan.toString()));
        result(send(put(later + "/plan"), 0, plan.toString()));
        result(send(post(later + "/goals/1/deposits"), 1, "{\"fromSpare\":10}"));
        send(post(BASE + "/goals/1/deposits"), 1, "{\"fromSpare\":1}")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.field").value("savedAmount"));
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.plan.goal.savedAmount").value(999999999990L));
        mvc.perform(get(later + "/home")).andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.plan.goal.savedAmount").value(1000000000000L));
        mvc.perform(get(later + "/goals/1/history")).andExpect(jsonPath("$.items.length()").value(1));
    }

    @Test
    void lateChangesAndAutoSavingUpdateLaterBalancesAndInvalidateStaleRequests() throws Exception {
        String later = "/api/v1/months/2025-12";
        var plan = sample();
        result(send(put(BASE + "/plan"), 0, plan));
        String income = """
                {"date":"2025-11-01","amount":30000,"name":"추가 수입","category":"OTHER","goalId":1}
                """;
        long id = result(send(post(BASE + "/incomes"), 1, income)).path("targetId").asLong();
        result(send(put(later + "/plan"), 0, plan));
        mvc.perform(get(later + "/home")).andExpect(jsonPath("$.plan.goal.savedAmount").value(230000));
        result(send(put(BASE + "/incomes/" + id), 2, income.replace("30000", "50000")));
        mvc.perform(get(later + "/home")).andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.plan.goal.savedAmount").value(250000));
        send(post(later + "/goals/1/deposits"), 1, "{\"fromSpare\":1}").andExpect(status().isConflict());
        result(send(delete(BASE + "/incomes/" + id), 3, ""));
        result(send(put(BASE + "/auto-saving"), 4, "{\"enabled\":true,\"goalId\":1}"));
        result(send(post(BASE + "/auto-saving/execute"), 5, ""));
        result(send(post(BASE + "/auto-saving/execute"), 6, ""));
        mvc.perform(get(later + "/home")).andExpect(jsonPath("$.version").value(4))
                .andExpect(jsonPath("$.plan.goal.savedAmount").value(300000))
                .andExpect(jsonPath("$.summary.available").value(100000));
        mvc.perform(get(later + "/goals/1/history")).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].source").value("AUTO"));
    }
}
