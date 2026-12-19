package com.example.demo.month;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import com.example.demo.budget.Category;
import com.example.demo.budget.MonthSnapshot;
import com.example.demo.budget.MonthlyCalculator;

import tools.jackson.databind.json.JsonMapper;

/**
 * 파트너에게 공유하는 docs/month-snapshot-sample.json이 MonthSnapshot으로 그대로 읽히는지 확인한다 (DB 없음).
 * 상태: A03 첫 저장(v1) → B04 카페 2만 원 감액 후 약속 12만 원 등록(v2) → A05 카페 2만 원 지출(v3).
 */
class MonthSnapshotSampleTest {

    @Test
    void 샘플_JSON이_MonthSnapshot으로_읽히고_계산된다() throws Exception {
        String json = Files.readString(Path.of("docs/month-snapshot-sample.json"));
        MonthSnapshot snapshot = JsonMapper.builder().build().readValue(json, MonthSnapshot.class);

        assertThat(snapshot.version()).isEqualTo(3);
        assertThat(snapshot.plan().budget()).hasSize(7);
        assertThat(snapshot.expenses()).singleElement()
                .satisfies(e -> assertThat(e.category()).isEqualTo(Category.CAFE));
        assertThat(snapshot.events()).singleElement()
                .satisfies(e -> assertThat(e.actualAmount()).isNull());
        assertThat(snapshot.eventCuts()).singleElement()
                .isEqualTo(new MonthSnapshot.EventCut(41, Category.CAFE, 20000, 0));

        // 생활비 580,000 (카페 4만 원 예산 안에서 2만 원 사용), 일정 120,000, 저축 100,000 → 여유 0
        var summary = new MonthlyCalculator().calculate(snapshot).summary();
        assertThat(summary.livingCost()).isEqualTo(580000);
        assertThat(summary.eventCost()).isEqualTo(120000);
        assertThat(summary.actualSpent()).isEqualTo(20000);
        assertThat(summary.available()).isZero();
        assertThat(summary.projectedRate()).isEqualByComparingTo(BigDecimal.valueOf(60));
    }
}
