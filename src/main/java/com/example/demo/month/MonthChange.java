package com.example.demo.month;

import java.time.LocalDate;
import com.example.demo.budget.event.EventMetadata;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot;

/**
 * saveMonth(month, expectedVersion, changes)의 changes 한 칸.
 * 저장할 변경을 하나씩 적은 기록이고, saveMonth가 목록 순서대로 한 트랜잭션 안에서 반영한다.
 *
 * 사용 예 (B04: 카페 2만 원 줄이고 약속 12만 원 등록):
 *   List.of(new AddEvent("크리스마스 약속", date, 120000),
 *           new ChangeBudget(Category.CAFE, -20000),
 *           new AddEventCut(null, Category.CAFE, 20000))
 */
public sealed interface MonthChange {

    /** A03: 수입, 지난달 지출, 우선순위, 예산, 목표를 통째로 저장한다. goal이 null이면 목표 행을 지운다. */
    record SavePlan(MonthSnapshot.Plan plan) implements MonthChange {}

    /** A05: 일반 지출 추가. 새 expenseId가 SaveResult.targetId가 된다. */
    record AddExpense(LocalDate date, Category category, long amount, String memo) implements MonthChange {}

    /** A06: 일반 지출 전체 교체. 없는 ID면 404 NOT_FOUND. */
    record UpdateExpense(long expenseId, LocalDate date, Category category, long amount, String memo)
            implements MonthChange {}

    /** A07: 일반 지출 삭제. 없는 ID면 404 NOT_FOUND. */
    record DeleteExpense(long expenseId) implements MonthChange {}

    /** B04: 일정 추가. 새 eventId가 SaveResult.targetId가 된다. */
    record AddEvent(String title, LocalDate date, Long expectedAmount) implements MonthChange {
        public AddEvent(String title, LocalDate date, int expectedAmount) {
            this(title, date, (long) expectedAmount);
        }
    }

    /** B05: 일정 제목·날짜·예상액 교체. 없는 ID면 404 NOT_FOUND. */
    record UpdateEvent(long eventId, String title, LocalDate date, Long expectedAmount) implements MonthChange {
        public UpdateEvent(long eventId, String title, LocalDate date, int expectedAmount) {
            this(eventId, title, date, (long) expectedAmount);
        }
    }

    record SaveEventMetadata(Long eventId, EventMetadata metadata) implements MonthChange {}

    /** B06: 일정 삭제. 연결된 절감 내역(event_cuts)도 DB가 함께 지운다. */
    record DeleteEvent(long eventId) implements MonthChange {}

    /** B08: 실제 지출 정산 (0원도 정산 완료). */
    record SettleEvent(long eventId, long actualAmount) implements MonthChange {}

    /** 선택지의 budgetDelta 한 칸: 항목 예산을 delta만큼 더한다 (음수면 감액). */
    record ChangeBudget(Category category, long delta) implements MonthChange {}

    /** 선택지의 savingDelta: 이번 달 저축 계획액(monthlySaving)을 delta만큼 더한다. 목표가 없으면 409 INVALID_OPTION. */
    record ChangeMonthlySaving(long delta) implements MonthChange {}

    record DepositSurplus(long goalId, long amount) implements MonthChange {}

    /**
     * B04·B05: 일정 때문에 줄인 예산을 기록한다 (같은 일정·항목이면 누적).
     * eventId가 null이면 "이번 저장에서 AddEvent로 새로 만든 일정"을 뜻한다.
     */
    record AddEventCut(Long eventId, Category category, long amount) implements MonthChange {}

    /** B08: 줄였던 예산을 amount만큼 복구했다고 기록한다. 복구 한도를 넘으면 저장이 실패한다. */
    record RestoreEventCut(long eventId, Category category, long amount) implements MonthChange {}
}
