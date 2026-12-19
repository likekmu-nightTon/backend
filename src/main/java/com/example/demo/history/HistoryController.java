package com.example.demo.history;

import java.time.LocalDate;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A04 GET /expenses: 일반 지출 + 정산한 일정을 날짜 내림차순으로 (명세서 5절, 13절 SQL).
 * A08 GET /events: 예정·정산 완료 일정을 날짜 오름차순으로 (명세서 6절).
 * 계획이 없는 달도 오류 없이 {"items":[]}를 돌려준다.
 */
@RestController
public class HistoryController {

    /** 명세서 13절 "A04 통합 지출 내역 조회 예시" 그대로. 정산 전 일정은 빼고, 0원 정산은 넣는다. */
    private static final String EXPENSE_HISTORY_SQL = """
            SELECT 'EXPENSE' AS kind, expense_id AS id, spent_on AS `date`,
                   amount, category, memo, NULL AS event_category, NULL AS start_time
            FROM expenses
            WHERE `month` = ?
            UNION ALL
            SELECT 'EVENT' AS kind, event_id AS id, event_date AS `date`,
                   actual_amount AS amount, NULL AS category, title AS memo, d.category, d.start_time
            FROM events LEFT JOIN event_details d USING (`month`, event_id)
            WHERE `month` = ? AND actual_amount IS NOT NULL
            ORDER BY `date` DESC, kind ASC, id DESC
            """;

    private static final String EVENTS_SQL = """
            SELECT event_id, title, event_date, expected_amount, actual_amount, d.category, d.start_time, d.google_event_id
            FROM events LEFT JOIN event_details d USING (`month`, event_id)
            WHERE `month` = ?
            ORDER BY event_date, event_id
            """;

    private final JdbcTemplate jdbc;

    public HistoryController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/v1/months/{month}/expenses")
    public Items<HistoryItem> expenses(@PathVariable String month) {
        return new Items<>(jdbc.query(EXPENSE_HISTORY_SQL,
                (rs, i) -> new HistoryItem(rs.getString("kind"), rs.getLong("id"),
                        rs.getObject("date", LocalDate.class), rs.getLong("amount"),
                        rs.getString("category"), rs.getString("memo"), rs.getString("event_category"), rs.getString("start_time")),
                month, month));
    }

    @GetMapping("/api/v1/months/{month}/events")
    public Items<EventItem> events(@PathVariable String month) {
        return new Items<>(jdbc.query(EVENTS_SQL, (rs, i) -> {
            Long expected = rs.getObject("expected_amount", Long.class);
            Long actual = rs.getObject("actual_amount", Long.class);
            String status = actual != null ? "SETTLED" : expected == null ? "UNESTIMATED" : "PLANNED";
            return new EventItem(rs.getLong("event_id"), rs.getString("title"),
                    rs.getObject("event_date", LocalDate.class), expected, actual, status,
                    rs.getString("category"), rs.getString("start_time"), rs.getString("google_event_id"));
        }, month));
    }

    /** {"items": [...]} */
    public record Items<T>(List<T> items) {}

    /** A04 한 줄. EXPENSE는 A06·A07로, EVENT는 B07·B08로 편집한다. 일정의 category는 null. */
    @JsonPropertyOrder({"kind", "id", "date", "amount", "category", "memo"})
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record HistoryItem(String kind, long id, LocalDate date, long amount,
            @Schema(types = {"string", "null"}, description = "일반 지출의 카테고리. 정산한 일정(kind=EVENT)이면 null")
            String category, String memo,
            @JsonInclude(JsonInclude.Include.NON_NULL) String eventCategory,
            @JsonInclude(JsonInclude.Include.NON_NULL) String startTime) {}

    /** A08 한 줄. 예상 미입력, 예정, 정산 완료 상태를 구분한다. */
    @JsonPropertyOrder({"eventId", "title", "date", "expectedAmount", "actualAmount", "status"})
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record EventItem(long eventId, String title, LocalDate date,
            @Schema(types = {"integer", "null"}, description = "예상 금액 미입력은 null, 0원과 구분") Long expectedAmount,
            @Schema(types = {"integer", "null"}, format = "int64",
                    description = "미정산(UNESTIMATED, PLANNED)이면 null. 0원도 정산 완료(SETTLED)에 해당합니다.")
            Long actualAmount, String status,
            @JsonInclude(JsonInclude.Include.NON_NULL) String category,
            @JsonInclude(JsonInclude.Include.NON_NULL) String startTime,
            @JsonInclude(JsonInclude.Include.NON_NULL) String googleEventId) {}
}
