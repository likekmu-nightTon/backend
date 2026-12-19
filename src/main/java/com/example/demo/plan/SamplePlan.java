package com.example.demo.plan;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.Map;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot.Goal;
import com.example.demo.budget.MonthSnapshot.Income;
import com.example.demo.budget.MonthSnapshot.Plan;
import com.example.demo.budget.MonthSnapshot.Priority;

/** A02 예시 계획 (명세서 4절, 기능명세서 2쪽·5쪽의 시연 숫자). 고정값이고 DB와 상관없다. */
public final class SamplePlan {

    public static final Plan PLAN = build();

    private SamplePlan() {
    }

    private static Plan build() {
        Map<Category, Long> last = amounts(250000, 80000, 50000, 100000, 80000, 50000, 50000);
        Map<Category, Long> budget = amounts(230000, 80000, 40000, 80000, 60000, 50000, 60000);
        var priority = new EnumMap<Category, Priority>(Category.class);
        priority.put(Category.FOOD, Priority.REDUCE);
        priority.put(Category.TRANSIT, Priority.ESSENTIAL);
        priority.put(Category.SUBSCRIPTION, Priority.REDUCE);
        priority.put(Category.SHOPPING, Priority.REDUCE);
        priority.put(Category.CAFE, Priority.REDUCE);
        priority.put(Category.DAILY, Priority.ESSENTIAL);
        priority.put(Category.HOBBY, Priority.INCREASE);
        Goal goal = new Goal("일본 여행", LocalDate.of(2027, 2, 2), 500000, 200000, 100000);
        return new Plan(new Income(400000, 300000, 100000), last, priority, budget, goal);
    }

    /** FOOD, TRANSIT, SUBSCRIPTION, SHOPPING, CAFE, DAILY, HOBBY 순서의 금액. */
    private static Map<Category, Long> amounts(long... values) {
        var map = new EnumMap<Category, Long>(Category.class);
        Category[] categories = Category.planKeys(true, false).toArray(Category[]::new);
        for (int i = 0; i < categories.length; i++) {
            map.put(categories[i], values[i]);
        }
        return map;
    }
}
