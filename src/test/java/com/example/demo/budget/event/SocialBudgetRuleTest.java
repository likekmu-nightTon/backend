package com.example.demo.budget.event;

import com.example.demo.DbTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.json.JsonMapper;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * #60: 약속·행사(SOCIAL) 예산 규칙. 팀 합의로 "미정" 상태는 두지 않는다.
 * SOCIAL을 계획에 넣지 않으면 약속 봉투가 없는 것이고, 0원은 사용자가 정한 "약속에 쓰지 않음"이다.
 * 예시 계획 기준 여유 금액 10만 원에서 12만 원 약속을 미리 본다.
 */
class SocialBudgetRuleTest extends DbTest {
    static final String BASE = "/api/v1/months/2025-10";
    static final String EVENTS = BASE + "/events";
    static final String MEETING = """
            {"title":"동기 모임","date":"2025-10-17","category":"SOCIAL","expectedAmount":%d,%s}
            """;

    @Autowired MockMvc mvc;
    @Autowired JsonMapper mapper;

    private ResultActions send(MockHttpServletRequestBuilder req, long version, String body) throws Exception {
        return mvc.perform(req.header("X-Plan-Version", version).contentType("application/json").content(body));
    }

    private ObjectNode sample() throws Exception {
        String json = mvc.perform(get(BASE + "/sample")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return (ObjectNode) mapper.readTree(json);
    }

    private void savePlan(ObjectNode plan) throws Exception {
        send(put(BASE + "/plan"), 0, plan.toString()).andExpect(status().is2xxSuccessful());
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.summary.available").value(100000));
    }

    private ResultActions preview(long amount) throws Exception {
        return send(post(EVENTS + "/preview"), 1, MEETING.formatted(amount, "\"action\":\"CREATE\""))
                .andExpect(status().isOk());
    }

    private void create(long amount, String optionCode) throws Exception {
        send(post(EVENTS), 1, MEETING.formatted(amount, "\"optionCode\":\"" + optionCode + "\""))
                .andExpect(status().isCreated());
    }

    @Test
    void withoutSocialBudgetOnlyTheMonthlyShortfallIsAdjusted() throws Exception {
        savePlan(sample());
        preview(120000)
                .andExpect(jsonPath("$.status").value("OVER_BUDGET"))
                .andExpect(jsonPath("$.shortfall").value(20000))
                .andExpect(jsonPath("$.categoryImpact").doesNotExist())
                .andExpect(jsonPath("$.options[*].code").value(hasItem("CUT_CAFE")))
                .andExpect(jsonPath("$.options[*].code").value(hasItem("CUT_FOOD")))
                .andExpect(jsonPath("$.options[*].code").value(hasItem("CUT_SHOPPING")))
                .andExpect(jsonPath("$.options[*].label").value(hasItem("카페 방문 4회 줄이기")))
                .andExpect(jsonPath("$.options[*].label").value(hasItem("약속 예산을 10만 원으로 조정")));
        create(120000, "CUT_CAFE");
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.summary.available").value(0))
                .andExpect(jsonPath("$.plan.budget.CAFE").value(40000))
                .andExpect(jsonPath("$.plan.budget.SOCIAL").doesNotExist());
    }

    @Test
    void zeroSocialBudgetMeansNoMoneyForEventsSoTheWholeCostIsOver() throws Exception {
        var plan = sample();
        plan.withObjectProperty("last").put("SOCIAL", 0);
        plan.withObjectProperty("priority").put("SOCIAL", "KEEP");
        plan.withObjectProperty("budget").put("SOCIAL", 0);
        savePlan(plan);
        preview(120000)
                .andExpect(jsonPath("$.status").value("OVER_BUDGET"))
                .andExpect(jsonPath("$.shortfall").value(120000))
                .andExpect(jsonPath("$.categoryImpact.remainingBefore").value(0))
                .andExpect(jsonPath("$.categoryImpact.categoryShortfall").value(120000))
                .andExpect(jsonPath("$.categoryImpact.monthlyShortfall").value(20000))
                .andExpect(jsonPath("$.options[*].code").value(not(hasItem("CUT_CAFE"))))
                .andExpect(jsonPath("$.options[*].label").value(hasItem("약속 예산을 0원으로 조정")));
        create(120000, "LOWER_EXPECTED");
        mvc.perform(get(EVENTS)).andExpect(jsonPath("$.items[0].expectedAmount").value(0));
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.summary.available").value(100000))
                .andExpect(jsonPath("$.plan.budget.SOCIAL").value(0));
    }

    @Test
    void positiveSocialBudgetCoversEventsInsideTheEnvelope() throws Exception {
        String json = sample().toString().replace("CAFE", "SOCIAL");
        savePlan((ObjectNode) mapper.readTree(json));
        preview(60000)
                .andExpect(jsonPath("$.status").value("WITHIN_BUDGET"))
                .andExpect(jsonPath("$.shortfall").value(0))
                .andExpect(jsonPath("$.categoryImpact.remainingAfter").value(0))
                .andExpect(jsonPath("$.options").isEmpty());
        create(60000, "NONE");
        mvc.perform(get(BASE + "/home")).andExpect(jsonPath("$.summary.available").value(100000))
                .andExpect(jsonPath("$.plan.budget.SOCIAL").value(60000));
    }
}
