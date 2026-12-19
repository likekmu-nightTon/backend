package com.example.demo.common.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.demo.domain.Category;
import com.example.demo.domain.Priority;

/** 명세서 8절 표(HTTP, code)와 4절의 코드 목록이 enum과 똑같은지 확인한다. */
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

    @Test
    void 항목_코드_7개와_우선순위_4개가_명세서와_같다() {
        assertThat(Category.values()).extracting(Enum::name)
                .containsExactly("FOOD", "TRANSIT", "SUBSCRIPTION", "SHOPPING", "CAFE", "DAILY", "HOBBY");
        assertThat(Priority.values()).extracting(Enum::name)
                .containsExactly("ESSENTIAL", "KEEP", "REDUCE", "INCREASE");
    }
}
