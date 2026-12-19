package com.example.demo;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 실제 MySQL을 쓰는 테스트의 공통 부모.
 * 시연 데이터를 건드리지 않도록 테스트 전용 스키마 moneyplan_test를 쓰고, 테스트마다 모든 표를 비운다.
 * DB 계정은 환경 변수 DB_USERNAME/DB_PASSWORD 또는 local.properties에서 읽는다.
 */
@SpringBootTest(properties = "spring.datasource.url=${MONEYPLAN_TEST_URL:jdbc:mysql://localhost:3306/moneyplan_test"
        + "?createDatabaseIfNotExist=true&serverTimezone=Asia/Seoul&characterEncoding=UTF-8}")
@AutoConfigureMockMvc
public abstract class DbTest {

    @Autowired
    protected JdbcTemplate jdbc;

    @BeforeEach
    void emptyTables() {
        for (String table : List.of("event_cuts", "expenses", "events", "savings_goals", "category_budgets",
                "monthly_plans")) {
            jdbc.update("DELETE FROM " + table);
        }
    }
}
