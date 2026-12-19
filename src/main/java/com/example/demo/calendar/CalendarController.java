package com.example.demo.calendar;

import com.example.demo.common.month.Months;
import com.example.demo.common.text.NameValidator;
import com.example.demo.month.MonthStore;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

@RestController
@SecurityScheme(name = "GoogleCalendar", type = SecuritySchemeType.HTTP, scheme = "bearer",
        description = "HTTPS에서만 Google Calendar 읽기 권한을 가진 단기 액세스 토큰을 사용하세요.")
public class CalendarController {
    private final GoogleCalendarClient google;
    private final MonthStore store;

    CalendarController(GoogleCalendarClient google, MonthStore store) {
        this.google = google;
        this.store = store;
    }

    public record Candidate(String googleEventId, String title, LocalDate date, String startTime,
                            boolean allDay, boolean alreadyImported) {}
    public record Page(long version, List<Candidate> items, String nextPageToken) {}

    @Operation(tags = "일정", summary = "Google 기본 캘린더의 일정 후보 조회",
            description = "해당 월에 시작하는 일정을 한국 시간으로 조회합니다. 저장하려면 선택한 후보로 B03과 B04를 호출합니다.",
            security = @SecurityRequirement(name = "GoogleCalendar"))
    @GetMapping("/api/v1/months/{month}/calendar/google")
    public ResponseEntity<Page> candidates(@PathVariable String month,
            @RequestHeader(name = "Authorization", required = false) String authorization,
            @RequestParam(required = false) String pageToken) {
        var period = Months.parse(month);
        var data = google.list(period, authorization, pageToken);
        var snapshot = store.loadMonth(month);
        var linked = snapshot.events().stream().map(e -> e.googleEventId()).collect(Collectors.toSet());
        var result = new ArrayList<Candidate>();
        for (var item : data.path("items")) {
            if ("cancelled".equals(item.path("status").asString(""))) continue;
            String id = item.path("id").asString("");
            if (!id.matches("[a-zA-Z0-9_-]{1,1024}")) continue;
            var start = item.path("start");
            LocalDate date;
            String time = null;
            try {
                if (start.hasNonNull("date")) {
                    date = LocalDate.parse(start.path("date").asString(""));
                } else {
                    var local = OffsetDateTime.parse(start.path("dateTime").asString("")).atZoneSameInstant(Months.SEOUL);
                    date = local.toLocalDate();
                    time = local.format(DateTimeFormatter.ofPattern("HH:mm"));
                }
            } catch (DateTimeParseException e) {
                continue;
            }
            if (!Months.contains(month, date)) continue;
            String title = item.path("summary").asString("");
            if (title.codePointCount(0, title.length()) > 100) title = title.substring(0, title.offsetByCodePoints(0, 100));
            result.add(new Candidate(id, NameValidator.isBlank(title) ? "제목 없는 일정" : title,
                    date, time, time == null, linked.contains(id)));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Page(snapshot.version(),
                result, data.path("nextPageToken").asString(null)));
    }

    public record CalendarError(String code, String message, String field) {}

    @ExceptionHandler(GoogleCalendarClient.CalendarFailure.class)
    ResponseEntity<CalendarError> failure(GoogleCalendarClient.CalendarFailure error) {
        var body = switch (error.status()) {
            case 401 -> new CalendarError("CALENDAR_AUTH", "Google 인증이 필요하거나 만료됐습니다.", "Authorization");
            case 403 -> new CalendarError("CALENDAR_FORBIDDEN", "캘린더 읽기 권한을 확인해 주세요.", "Authorization");
            default -> new CalendarError("CALENDAR_UNAVAILABLE", "캘린더를 조회할 수 없습니다.", null);
        };
        return ResponseEntity.status(error.status()).cacheControl(CacheControl.noStore()).body(body);
    }
}
