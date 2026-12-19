package com.example.demo.month;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthSnapshot.Goal;
import com.example.demo.budget.MonthSnapshot.Income;
import com.example.demo.budget.MonthSnapshot.Plan;
import com.example.demo.budget.MonthSnapshot.Priority;
import com.example.demo.budget.MonthlyCalculation;
import com.example.demo.budget.MonthlyCalculator;
import com.example.demo.common.error.ApiException;
import com.example.demo.common.error.ErrorCode;
import com.example.demo.month.MonthChange.AddEvent;
import com.example.demo.month.MonthChange.AddEventCut;
import com.example.demo.month.MonthChange.AddExpense;
import com.example.demo.month.MonthChange.ChangeBudget;
import com.example.demo.month.MonthChange.ChangeMonthlySaving;
import com.example.demo.month.MonthChange.DeleteExpense;
import com.example.demo.month.MonthChange.SavePlan;
import com.example.demo.month.MonthChange.SettleEvent;
import com.example.demo.month.MonthChange.UpdateEvent;
import com.example.demo.month.MonthChange.UpdateExpense;

/**
 * loadMonth / saveMonth를 실제 MySQL로 확인한다. 명세서 9절의 T03, T08, T09, T12, T14 숫자를 그대로 쓴다.
 * 실제 데이터를 건드리지 않도록 테스트 전용 스키마 moneyplan_test를 쓰고, 테스트마다 비운다.
 * 실행하려면 DB_USERNAME, DB_PASSWORD 환경 변수가 필요하다.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:mysql://localhost:3306/moneyplan_test"
        + "?createDatabaseIfNotExist=true&serverTimezone=Asia/Seoul&characterEncoding=UTF-8")
class MonthStoreTest {

    private static final String MONTH = "2026-12";
    private static final LocalDate DEC_19 = LocalDate.of(2026, 12, 19);
    private static final LocalDate DEC_24 = LocalDate.of(2026, 12, 24);

    @Autowired
    MonthStore store;

    @Autowired
    JdbcTemplate jdbc;

    /** 파트너(B)의 계산 함수. 읽기만 하고 고치지 않는다. */
    final MonthlyCalculator calculator = new MonthlyCalculator();

    @BeforeEach
    void emptyTables() {
        for (String table : List.of("event_cuts", "expenses", "events", "savings_goals", "category_budgets",
                "monthly_plans")) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    /** 명세서 4절 A02 예시 계획. */
    static Plan samplePlan() {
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

    private static Map<Category, Long> amounts(long... values) {
        var map = new EnumMap<Category, Long>(Category.class);
        Category[] categories = Category.values();
        for (int i = 0; i < categories.length; i++) {
            map.put(categories[i], values[i]);
        }
        return map;
    }

    /** 시작 상태: A02 예시를 A03으로 처음 저장한 월 (버전 1). */
    private void saveStartPlan() {
        assertThat(store.saveMonth(MONTH, 0, List.of(new SavePlan(samplePlan()))).version()).isEqualTo(1);
    }

    /** T08 상태: 버전 1에서 카페 2만 원 감액 후 약속 12만 원 등록 (버전 2). 일정 ID를 돌려준다. */
    private long saveT08() {
        saveStartPlan();
        SaveResult result = store.saveMonth(MONTH, 1, List.of(
                new AddEvent("크리스마스 약속", DEC_24, 120000),
                new ChangeBudget(Category.CAFE, -20000),
                new AddEventCut(null, Category.CAFE, 20000)));
        assertThat(result.version()).isEqualTo(2);
        return result.targetId();
    }

    private MonthlyCalculation calculate() {
        return calculator.calculate(store.loadMonth(MONTH));
    }

    private static void assertRate(BigDecimal actual, int expected) {
        assertThat(actual).isEqualByComparingTo(BigDecimal.valueOf(expected));
    }

    // ------------------------------------------------------------------ 기본 동작

    @Test
    void 계획이_없는_달은_version_0과_빈_데이터() {
        MonthSnapshot snapshot = store.loadMonth(MONTH);
        assertThat(snapshot.version()).isZero();
        assertThat(snapshot.plan()).isNull();
        assertThat(snapshot.expenses()).isEmpty();
        assertThat(snapshot.events()).isEmpty();
        assertThat(snapshot.eventCuts()).isEmpty();
    }

    @Test
    void 첫_저장은_버전_1이고_저장한_계획을_그대로_읽는다_T02() {
        saveStartPlan();

        MonthSnapshot snapshot = store.loadMonth(MONTH);
        assertThat(snapshot.version()).isEqualTo(1);
        assertThat(snapshot.plan()).isEqualTo(samplePlan());

        // T02: 실제 지출 0, 여유 100,000, 현재 40%, 예상 60%
        var summary = calculator.calculate(snapshot).summary();
        assertThat(summary.actualSpent()).isZero();
        assertThat(summary.available()).isEqualTo(100000);
        assertRate(summary.currentRate(), 40);
        assertRate(summary.projectedRate(), 60);
    }

    @Test
    void 버전_0으로_두_번_첫_저장하면_409_STALE_VERSION() {
        saveStartPlan();
        assertThatThrownBy(() -> store.saveMonth(MONTH, 0, List.of(new SavePlan(samplePlan()))))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.STALE_VERSION));
        assertThat(store.loadMonth(MONTH).version()).isEqualTo(1);
    }

    @Test
    void 계획_없이_지출을_저장하면_409_PLAN_REQUIRED() {
        for (long version : new long[] {0, 1}) {
            assertThatThrownBy(() -> store.saveMonth(MONTH, version,
                    List.of(new AddExpense(DEC_19, Category.CAFE, 20000, "카페"))))
                    .isInstanceOfSatisfying(ApiException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PLAN_REQUIRED));
        }
    }

    @Test
    void 계획을_다시_저장하면_지출은_남고_goal_null이면_목표만_지운다() {
        saveStartPlan();
        store.saveMonth(MONTH, 1, List.of(new AddExpense(DEC_19, Category.CAFE, 50000, "카페")));

        Plan withoutGoal = new Plan(samplePlan().income(), samplePlan().last(), samplePlan().priority(),
                samplePlan().budget(), null);
        assertThat(store.saveMonth(MONTH, 2, List.of(new SavePlan(withoutGoal))).version()).isEqualTo(3);

        MonthSnapshot snapshot = store.loadMonth(MONTH);
        assertThat(snapshot.plan().goal()).isNull();
        assertThat(snapshot.expenses()).hasSize(1);
    }

    // ------------------------------------------------------------------ 명세서 9절

    @Test
    void T03_카페_50000_기록_후_10000_추가하면_누계_60000_경고_없음_여유_100000() {
        saveStartPlan();
        SaveResult first = store.saveMonth(MONTH, 1, List.of(new AddExpense(DEC_19, Category.CAFE, 50000, "")));
        SaveResult second = store.saveMonth(MONTH, 2, List.of(new AddExpense(DEC_19, Category.CAFE, 10000, null)));
        assertThat(first.version()).isEqualTo(2);
        assertThat(second.version()).isEqualTo(3);
        assertThat(second.targetId()).isNotNull().isNotEqualTo(first.targetId());

        MonthlyCalculation result = calculate();
        var cafe = result.categories().stream().filter(c -> c.category() == Category.CAFE).findFirst().orElseThrow();
        assertThat(cafe.spent()).isEqualTo(60000);
        assertThat(result.warnings()).isEmpty();
        assertThat(result.summary().available()).isEqualTo(100000);

        // 생략한 메모는 빈 문자열로 저장, 최신 ID가 먼저 나온다 (A04 순서)
        assertThat(store.loadMonth(MONTH).expenses().get(0).memo()).isEmpty();
        assertThat(store.loadMonth(MONTH).expenses().get(0).expenseId()).isEqualTo(second.targetId());
    }

    @Test
    void A06_A07_지출_수정과_삭제() {
        saveStartPlan();
        store.saveMonth(MONTH, 1, List.of(new AddExpense(DEC_19, Category.CAFE, 50000, "")));
        long id = store.saveMonth(MONTH, 2, List.of(new AddExpense(DEC_19, Category.CAFE, 20000, "친구와 카페")))
                .targetId();

        // 명세서 5절: 2만 원을 1만 원으로 고치면 누계 6만 원, 삭제하면 5만 원
        SaveResult updated = store.saveMonth(MONTH, 3, List.of(new UpdateExpense(id, DEC_19, Category.CAFE, 10000, null)));
        assertThat(updated).isEqualTo(new SaveResult(4, id));
        assertThat(cafeSpent()).isEqualTo(60000);

        SaveResult deleted = store.saveMonth(MONTH, 4, List.of(new DeleteExpense(id)));
        assertThat(deleted).isEqualTo(new SaveResult(5, id));
        assertThat(cafeSpent()).isEqualTo(50000);

        assertThatThrownBy(() -> store.saveMonth(MONTH, 5, List.of(new DeleteExpense(id))))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
        assertThat(store.loadMonth(MONTH).version()).isEqualTo(5);
    }

    private long cafeSpent() {
        return calculate().categories().stream().filter(c -> c.category() == Category.CAFE).findFirst()
                .orElseThrow().spent();
    }

    @Test
    void T08_카페_20000_감액_후_약속_120000_등록() {
        long eventId = saveT08();

        MonthSnapshot snapshot = store.loadMonth(MONTH);
        assertThat(snapshot.plan().budget().get(Category.CAFE)).isEqualTo(40000);
        assertThat(snapshot.events()).singleElement().satisfies(event -> {
            assertThat(event.eventId()).isEqualTo(eventId);
            assertThat(event.expectedAmount()).isEqualTo(120000);
            assertThat(event.actualAmount()).isNull();
        });
        assertThat(snapshot.eventCuts()).singleElement()
                .isEqualTo(new MonthSnapshot.EventCut(eventId, Category.CAFE, 20000, 0));

        // 생활비 580,000, 일정 비용 120,000, 실제 지출 0, 여유 0
        var summary = calculator.calculate(snapshot).summary();
        assertThat(summary.livingCost()).isEqualTo(580000);
        assertThat(summary.eventCost()).isEqualTo(120000);
        assertThat(summary.actualSpent()).isZero();
        assertThat(summary.available()).isZero();
    }

    @Test
    void T09_실제_90000_ADD_SAVING_확정() {
        long eventId = saveT08();
        SaveResult result = store.saveMonth(MONTH, 2, List.of(
                new SettleEvent(eventId, 90000), new ChangeMonthlySaving(30000)));
        assertThat(result).isEqualTo(new SaveResult(3, eventId));

        // 실제 지출 90,000, 저축 계획 130,000, 예상 66%, 현재 40%
        MonthSnapshot snapshot = store.loadMonth(MONTH);
        assertThat(snapshot.plan().goal().monthlySaving()).isEqualTo(130000);
        var summary = calculator.calculate(snapshot).summary();
        assertThat(summary.actualSpent()).isEqualTo(90000);
        assertRate(summary.projectedRate(), 66);
        assertRate(summary.currentRate(), 40);
    }

    @Test
    void T12_T09_저장을_기존_버전으로_재전송하면_409이고_한_번만_반영() {
        long eventId = saveT08();
        List<MonthChange> t09 = List.of(new SettleEvent(eventId, 90000), new ChangeMonthlySaving(30000));
        store.saveMonth(MONTH, 2, t09);

        assertThatThrownBy(() -> store.saveMonth(MONTH, 2, t09))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.STALE_VERSION));

        // 저축 계획 130,000 유지, 지출 내역 1건 (A04에는 일반 지출 0건 + 정산한 일정 1건)
        MonthSnapshot snapshot = store.loadMonth(MONTH);
        assertThat(snapshot.version()).isEqualTo(3);
        assertThat(snapshot.plan().goal().monthlySaving()).isEqualTo(130000);
        assertThat(snapshot.expenses()).isEmpty();
        assertThat(snapshot.events()).filteredOn(e -> e.actualAmount() != null).hasSize(1);
    }

    @Test
    void T14_일정과_예산을_함께_저장하다_DB에서_실패하면_모두_직전_상태() {
        long eventId = saveT08();

        // 예산 복구 + 일정 수정 후, 다른 달 날짜의 일정 추가가 DB 제약(ck_event_month)에 걸려 실패
        assertThatThrownBy(() -> store.saveMonth(MONTH, 2, List.of(
                new ChangeBudget(Category.CAFE, 20000),
                new UpdateEvent(eventId, "크리스마스 저녁", DEC_24, 100000),
                new AddEvent("새해 모임", LocalDate.of(2027, 1, 1), 50000))))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.SAVE_FAILED));

        assertUnchangedT08(eventId);
    }

    @Test
    void T14_없는_ID로_실패해도_앞의_변경과_버전이_모두_취소된다() {
        long eventId = saveT08();

        assertThatThrownBy(() -> store.saveMonth(MONTH, 2, List.of(
                new ChangeBudget(Category.CAFE, 20000),
                new UpdateEvent(eventId, "크리스마스 저녁", DEC_24, 100000),
                new SettleEvent(999999, 0))))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));

        assertUnchangedT08(eventId);
    }

    /** 기존 일정, 예산, 버전이 T08 그대로인지. */
    private void assertUnchangedT08(long eventId) {
        MonthSnapshot snapshot = store.loadMonth(MONTH);
        assertThat(snapshot.version()).isEqualTo(2);
        assertThat(snapshot.plan().budget().get(Category.CAFE)).isEqualTo(40000);
        assertThat(snapshot.events()).singleElement().satisfies(event -> {
            assertThat(event.eventId()).isEqualTo(eventId);
            assertThat(event.title()).isEqualTo("크리스마스 약속");
            assertThat(event.expectedAmount()).isEqualTo(120000);
        });
        assertThat(snapshot.eventCuts()).hasSize(1);
    }

    @Test
    void 다른_달의_버전에는_영향이_없다() {
        saveStartPlan();
        store.saveMonth("2027-01", 0, List.of(new SavePlan(samplePlan())));
        store.saveMonth(MONTH, 1, List.of(new AddExpense(DEC_19, Category.CAFE, 1000, "")));
        assertThat(store.loadMonth("2027-01").version()).isEqualTo(1);
        assertThat(store.loadMonth("2027-01").expenses()).isEmpty();
    }
}
