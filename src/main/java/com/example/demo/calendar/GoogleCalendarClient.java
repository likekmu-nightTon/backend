package com.example.demo.calendar;

import com.example.demo.common.error.ApiException;
import com.example.demo.common.error.ErrorCode;
import com.example.demo.common.month.Months;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.Optional;

@Component
class GoogleCalendarClient {
    private static final String EVENTS = "https://www.googleapis.com/calendar/v3/calendars/primary/events";
    private final HttpClient http;
    private final JsonMapper mapper;

    GoogleCalendarClient(JsonMapper mapper) {
        this.mapper = mapper;
        this.http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(4)).build();
    }

    static final class CalendarFailure extends RuntimeException {
        private final int status;
        CalendarFailure(int status) {
            this.status = status;
        }
        int status() { return status; }
    }

    JsonNode list(YearMonth period, String authorization, String pageToken) {
        if (authorization == null || !authorization.matches("Bearer [a-zA-Z0-9._~+/=-]{1,8192}")) {
            throw new CalendarFailure(401);
        }
        if (pageToken != null && (pageToken.isBlank() || pageToken.length() > 4096)) {
            throw new ApiException(ErrorCode.INVALID_FIELD, null, "pageToken");
        }
        Instant start = period.atDay(1).atStartOfDay(Months.SEOUL).toInstant();
        Instant end = period.plusMonths(1).atDay(1).atStartOfDay(Months.SEOUL).toInstant();
        URI uri = UriComponentsBuilder.fromUriString(EVENTS)
                .queryParam("timeMin", start).queryParam("timeMax", end).queryParam("timeZone", "Asia/Seoul")
                .queryParam("singleEvents", true).queryParam("orderBy", "startTime")
                .queryParam("maxResults", 100).queryParam("fields", "nextPageToken,items(id,summary,start,status)")
                .queryParamIfPresent("pageToken", Optional.ofNullable(pageToken).map(t -> "{pageToken}"))
                .encode().buildAndExpand(pageToken == null ? "" : pageToken).toUri();
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
                .header("Authorization", authorization).header("Accept", "application/json").GET().build();
        try {
            var response = send(request);
            int status = response.statusCode();
            if (status != 200) throw new CalendarFailure(status == 401 || status == 403 ? status : 502);
            var data = mapper.readTree(response.body());
            if (data == null || !data.isObject() || !data.path("items").isArray()) throw new CalendarFailure(502);
            return data;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CalendarFailure(502);
        } catch (IOException | tools.jackson.core.JacksonException e) {
            throw new CalendarFailure(502);
        }
    }

    HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
