package com.example.demo.finance;

import java.time.LocalDate;
import java.time.Month;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot.Goal;
import com.example.demo.common.error.ApiException;
import com.example.demo.common.month.Months;
import com.example.demo.finance.Finance.*;
import tools.jackson.databind.JsonNode;

import static com.example.demo.common.error.ErrorCode.*;
import static com.example.demo.common.json.JsonFields.*;

final class FinanceInput {
    private FinanceInput() {}

    static Long goalId(JsonNode body) {
        var id = body.path("goalId");
        if (id.isMissingNode() || id.isNull()) return null;
        if (!id.isIntegralNumber()) throw new ApiException(INVALID_FIELD, null, "goalId");
        return pathId(id.asString(), "goalId");
    }

    static Income income(String month, long id, JsonNode body) {
        LocalDate date = date(body, "date", "date");
        if (!Months.contains(month, date)) throw new ApiException(INVALID_DATE, "해당 월의 날짜를 선택해 주세요.", "date");
        return new Income(id, date, text(body, "name", "name", 100, false),
                code(body, "category", "category", IncomeCategory.class), amount(body, "amount", "amount", 1), goalId(body));
    }

    static Fixed fixed(long id, JsonNode body) {
        var cycle = code(body, "cycle", "cycle", Cycle.class);
        Integer payMonth = cycle == Cycle.YEARLY ? integer(body, "payMonth", 1, 12) : null;
        if (payMonth == null && body.hasNonNull("payMonth")) {
            throw new ApiException(INVALID_FIELD, "연간 고정비에만 결제 월을 지정합니다.", "payMonth");
        }
        int day = cycle == Cycle.WEEKLY ? integer(body, "payDay", 0, 6)
                : payMonth != null && !body.has("payDay") ? 1
                : integer(body, "payDay", 1, payMonth == null ? 31 : Month.of(payMonth).maxLength());
        if (body.has("includedInBudget") && !body.path("includedInBudget").isBoolean()) {
            throw new ApiException(INVALID_FIELD, null, "includedInBudget");
        }
        boolean included = body.path("includedInBudget").asBoolean(false);
        var result = new Fixed(id, text(body, "name", "name", 100, false),
                code(body, "category", "category", FixedCategory.class), amount(body, "amount", "amount", 1),
                cycle, day, payMonth, included);
        if (included && result.category() != FixedCategory.TRANSPORT && result.category() != FixedCategory.SUBSCRIPTION) {
            throw new ApiException(INVALID_FIELD, "교통비와 구독비에만 기존 예산을 사용할 수 있습니다.", "includedInBudget");
        }
        result.monthlyAmount();
        return result;
    }

    private static int integer(JsonNode body, String key, int min, int max) {
        var n = required(body, key, key);
        if (!n.isIntegralNumber() || !n.canConvertToInt() || n.intValue() < min || n.intValue() > max) {
            throw new ApiException(INVALID_FIELD, "결제 주기에 맞는 값을 입력해 주세요.", key);
        }
        return n.intValue();
    }

    static Goal goal(JsonNode body, Goal current) {
        var date = body.hasNonNull("targetDate") ? date(body, "targetDate", "targetDate") : null;
        return new Goal(text(body, "name", "name", 100, false), date, amount(body, "targetAmount", "targetAmount", 1),
                optionalAmount(body, "savedAmount", current == null ? 0 : current.savedAmount()),
                optionalAmount(body, "monthlySaving", current == null ? 0 : current.monthlySaving()));
    }

    private static long optionalAmount(JsonNode body, String key, long fallback) {
        return body.has(key) ? amount(body, key, key, 0) : fallback;
    }

    record Cut(Category category, long amount, String tipId) {}
    record Funding(long fromSpare, long fromPlanned, List<Cut> cuts) {}

    static Funding funding(JsonNode body) {
        var cuts = new ArrayList<Cut>();
        var seen = EnumSet.noneOf(Category.class);
        if (body.has("cuts")) {
            if (!body.path("cuts").isArray()) throw new ApiException(INVALID_FIELD, null, "cuts");
            for (var item : body.path("cuts")) {
                Category category = code(item, "category", "cuts.category", Category.class);
                if (!seen.add(category)) throw new ApiException(INVALID_FIELD, "같은 항목을 두 번 줄일 수 없습니다.", "cuts");
                String tip = item.hasNonNull("tipId") ? text(item, "tipId", "cuts.tipId", 64, false) : null;
                cuts.add(new Cut(category, amount(item, "amount", "cuts.amount", 1), tip));
            }
        }
        return new Funding(optionalAmount(body, "fromSpare", 0), optionalAmount(body, "fromPlanned", 0), List.copyOf(cuts));
    }
}
