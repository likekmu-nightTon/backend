package com.example.demo.plan;

import static com.example.demo.common.json.JsonFields.amount;
import static com.example.demo.common.json.JsonFields.code;
import static com.example.demo.common.json.JsonFields.date;
import static com.example.demo.common.json.JsonFields.object;
import static com.example.demo.common.json.JsonFields.text;

import java.util.EnumMap;
import java.util.Map;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot.Goal;
import com.example.demo.budget.MonthSnapshot.Income;
import com.example.demo.budget.MonthSnapshot.Plan;
import com.example.demo.budget.MonthSnapshot.Priority;
import com.example.demo.common.error.ApiException;
import com.example.demo.common.error.ErrorCode;
import com.example.demo.common.money.MoneyLimits;

import tools.jackson.databind.JsonNode;

/** A03 요청 본문(= A02 응답 = A01의 plan)을 검사해서 Plan으로 바꾼다 (명세서 4절 표). */
final class PlanRequest {

    static final int NAME_MAX = 100;

    private PlanRequest() {
    }

    static Plan parse(JsonNode body) {
        return parse(body, false);
    }

    static Plan parse(JsonNode body, boolean allowUndated) {
        if (body == null || !body.isObject()) {
            throw new ApiException(ErrorCode.INVALID_REQUEST, "요청 본문은 JSON 객체여야 합니다.", null);
        }
        JsonNode incomeNode = object(body, "income", "income");
        Income income = new Income(
                amount(incomeNode, "allowance", "income.allowance", 0),
                amount(incomeNode, "partTime", "income.partTime", 0),
                amount(incomeNode, "other", "income.other", 0));
        long earned = MoneyLimits.add(income.allowance(), income.partTime(), "income");
        MoneyLimits.add(earned, income.other(), "income");

        Map<Category, Long> last = amounts(body, "last");
        Map<Category, Priority> priority = priorities(body);
        Map<Category, Long> budget = amounts(body, "budget");

        if (!last.keySet().equals(budget.keySet()) || !priority.keySet().equals(budget.keySet())) {
            throw new ApiException(ErrorCode.INVALID_FIELD, "지난달 지출·우선순위·예산의 카테고리를 일치시켜 주세요.", "budget");
        }
        return new Plan(income, last, priority, budget, goal(body, allowUndated));
    }

    /** last, budget: 계획 항목 모두 0원 이상 정수. */
    private static Map<Category, Long> amounts(JsonNode body, String name) {
        JsonNode node = object(body, name, name);
        var result = new EnumMap<Category, Long>(Category.class);
        long total = 0;
        for (Category category : Category.planKeys(node.has("CAFE"), node.has("SOCIAL"))) {
            long value = amount(node, category.name(), name + "." + category.name(), 0);
            total = MoneyLimits.add(total, value, name);
            result.put(category, value);
        }
        rejectUnknownKeys(node, name);
        return result;
    }

    /** priority: 모든 계획 항목에 ESSENTIAL, KEEP, REDUCE, INCREASE 중 하나. */
    private static Map<Category, Priority> priorities(JsonNode body) {
        JsonNode node = object(body, "priority", "priority");
        var result = new EnumMap<Category, Priority>(Category.class);
        for (Category category : Category.planKeys(node.has("CAFE"), node.has("SOCIAL"))) {
            result.put(category, code(node, category.name(), "priority." + category.name(), Priority.class));
        }
        rejectUnknownKeys(node, "priority");
        return result;
    }

    private static void rejectUnknownKeys(JsonNode node, String name) {
        if (node.size() != Category.planKeys(node.has("CAFE"), node.has("SOCIAL")).size()) {
            throw new ApiException(ErrorCode.INVALID_FIELD, "지원하는 소비 항목만 입력해 주세요.", name);
        }
    }

    /** goal: null(목표 없음) 또는 다섯 값을 모두 가진 객체. 키 자체가 없으면 INVALID_FIELD. */
    private static Goal goal(JsonNode body, boolean allowUndated) {
        JsonNode value = body.path("goal");
        if (value.isMissingNode()) {
            throw new ApiException(ErrorCode.INVALID_FIELD, "목표가 없으면 goal에 null을 보내 주세요.", "goal");
        }
        if (value.isNull()) {
            return null;
        }
        if (!value.isObject()) {
            throw new ApiException(ErrorCode.INVALID_FIELD, "형식을 확인해 주세요.", "goal");
        }
        return new Goal(
                text(value, "name", "goal.name", NAME_MAX, false),
                allowUndated && value.path("targetDate").isNull() ? null : date(value, "targetDate", "goal.targetDate"),
                amount(value, "targetAmount", "goal.targetAmount", 1),
                amount(value, "savedAmount", "goal.savedAmount", 0),
                amount(value, "monthlySaving", "goal.monthlySaving", 0));
    }
}
