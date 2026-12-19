package com.example.demo.calendar;

import com.example.demo.budget.MonthSnapshot;
import com.example.demo.month.MonthStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class GoogleCalendarTest {
    static class Stub extends GoogleCalendarClient {
        HttpRequest request;
        int status = 200;
        String json;
        Stub() { super(JsonMapper.builder().build()); }

        @Override
        @SuppressWarnings("unchecked")
        HttpResponse<String> send(HttpRequest request) {
            this.request = request;
            HttpResponse<String> result = mock(HttpResponse.class);
            when(result.statusCode()).thenReturn(status);
            when(result.body()).thenReturn(json);
            return result;
        }
    }

    @Test
    void handlesAllDaySeoulBoundaryPaginationAndAlreadyImported() {
        var client = new Stub();
        client.json = """
                {"items":[
                  {"id":"prev","start":{"dateTime":"2024-01-31T14:59:59Z"}},
                  {"id":"timed","summary":"약속","start":{"dateTime":"2024-01-31T15:00:00Z"}},
                  {"id":"day","start":{"date":"2024-02-29"}},
                  {"id":"removed","status":"cancelled","start":{"date":"2024-02-29"}}
                ],"nextPageToken":"more"}
                """;
        var store = mock(MonthStore.class);
        var event = new MonthSnapshot.Event(10, "약속", LocalDate.of(2024, 2, 1), 10000L,
                null, "SOCIAL", "00:00", "timed");
        when(store.loadMonth("2024-02")).thenReturn(new MonthSnapshot(3, null, List.of(), List.of(event), List.of()));
        var controller = new CalendarController(client, store);
        var response = controller.candidates("2024-02", "Bearer mock-value", "next+page");
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
        assertThat(response.getBody().items()).hasSize(2);
        assertThat(response.getBody().items().getFirst().alreadyImported()).isTrue();
        assertThat(response.getBody().items().getFirst().startTime()).isEqualTo("00:00");
        assertThat(response.getBody().items().getLast().allDay()).isTrue();
        assertThat(response.getBody().nextPageToken()).isEqualTo("more");
        assertThat(client.request.uri().getHost()).isEqualTo("www.googleapis.com");
        assertThat(client.request.uri().getQuery()).contains("timeMin=2024-01-31T15:00:00Z",
                "timeMax=2024-02-29T15:00:00Z").doesNotContain("mock-value");
        assertThat(client.request.uri().getRawQuery()).contains("next%2Bpage");
        verify(store, only()).loadMonth("2024-02");
    }

    @ParameterizedTest
    @CsvSource({"401,401", "403,403", "500,502", "302,502", "200,502"})
    void failedOrInvalidResponsesDoNotExposeTheUpstreamBody(int upstream, int expected) {
        var client = new Stub();
        client.status = upstream;
        client.json = "private response";
        assertThatThrownBy(() -> client.list(YearMonth.of(2024, 2), "Bearer mock-value", null))
                .isInstanceOfSatisfying(GoogleCalendarClient.CalendarFailure.class, ex -> {
                    assertThat(ex.status()).isEqualTo(expected);
                    assertThat(ex.getMessage()).isNull();
                });
    }

    @Test
    void unauthorizedRequestDoesNotCallGoogle() {
        var client = new Stub();
        assertThatThrownBy(() -> client.list(YearMonth.of(2024, 2), null, null))
                .isInstanceOf(GoogleCalendarClient.CalendarFailure.class);
        assertThat(client.request).isNull();
    }
}
