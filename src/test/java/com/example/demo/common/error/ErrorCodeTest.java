package com.example.demo.common.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** 명세서 8절 표(HTTP, code)가 ErrorCode enum과 똑같은지 확인한다. */
class ErrorCodeTest {

    @Test
    void 오류_코드와_HTTP_상태가_명세서_8절과_같다() {
        Map<String, Integer> spec = new LinkedHashMap<>();
        spec.put("INVALID_REQUEST", 400);
        spec.put("NOT_FOUND", 404);
        spec.put("PLAN_REQUIRED", 409);
        spec.put("STALE_VERSION", 409);
        spec.put("INVALID_OPTION", 409);
        spec.put("SETTLED_EVENT", 409);
        spec.put("INVALID_AMOUNT", 422);
        spec.put("INVALID_DATE", 422);
        spec.put("INVALID_FIELD", 422);
        spec.put("SAVE_FAILED", 500);

        Map<String, Integer> actual = new LinkedHashMap<>();
        for (ErrorCode code : ErrorCode.values()) {
            actual.put(code.name(), code.status().value());
        }
        assertThat(actual).containsExactlyEntriesOf(spec);
    }
}
