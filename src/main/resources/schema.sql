-- MoneyPlan schema (API spec v1.4, section 13)
-- Runs on every server start; IF NOT EXISTS keeps existing data.

CREATE TABLE IF NOT EXISTS monthly_plans (
    `month`       CHAR(7) NOT NULL,
    allowance     BIGINT NOT NULL DEFAULT 0,
    part_time     BIGINT NOT NULL DEFAULT 0,
    other_income  BIGINT NOT NULL DEFAULT 0,
    version       BIGINT NOT NULL DEFAULT 1,
    PRIMARY KEY (`month`),
    CONSTRAINT ck_plan_month CHECK (
        REGEXP_LIKE(`month`, '^[1-9][0-9]{3}-(0[1-9]|1[0-2])$')
    ),
    CONSTRAINT ck_plan_income CHECK (
        allowance >= 0 AND part_time >= 0 AND other_income >= 0
    ),
    CONSTRAINT ck_plan_version CHECK (version >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS category_budgets (
    `month`        CHAR(7) NOT NULL,
    category       VARCHAR(16) NOT NULL,
    last_amount    BIGINT NOT NULL,
    priority       VARCHAR(16) NOT NULL,
    budget_amount  BIGINT NOT NULL,
    PRIMARY KEY (`month`, category),
    CONSTRAINT fk_budget_plan FOREIGN KEY (`month`)
        REFERENCES monthly_plans (`month`),
    CONSTRAINT ck_budget_category_v2 CHECK (category IN (
        'FOOD', 'TRANSIT', 'SUBSCRIPTION', 'SHOPPING',
        'CAFE', 'DAILY', 'HOBBY', 'SOCIAL'
    )),
    CONSTRAINT ck_budget_priority CHECK (priority IN (
        'ESSENTIAL', 'KEEP', 'REDUCE', 'INCREASE'
    )),
    CONSTRAINT ck_budget_amounts CHECK (last_amount >= 0 AND budget_amount >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS savings_goals (
    `month`         CHAR(7) NOT NULL,
    name            VARCHAR(100) NOT NULL,
    target_date     DATE NOT NULL,
    target_amount   BIGINT NOT NULL,
    saved_amount    BIGINT NOT NULL DEFAULT 0,
    monthly_saving  BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (`month`),
    CONSTRAINT fk_goal_plan FOREIGN KEY (`month`)
        REFERENCES monthly_plans (`month`),
    CONSTRAINT ck_goal_name CHECK (CHAR_LENGTH(TRIM(name)) > 0),
    CONSTRAINT ck_goal_amounts CHECK (
        target_amount >= 1 AND saved_amount >= 0 AND monthly_saving >= 0
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS expenses (
    expense_id  BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `month`     CHAR(7) NOT NULL,
    category    VARCHAR(16) NOT NULL,
    spent_on    DATE NOT NULL,
    amount      BIGINT NOT NULL,
    memo        VARCHAR(500) NOT NULL DEFAULT '',
    PRIMARY KEY (expense_id),
    INDEX idx_expenses_month_date (`month`, spent_on DESC, expense_id DESC),
    INDEX idx_expenses_month_category (`month`, category),
    CONSTRAINT fk_expense_budget FOREIGN KEY (`month`, category)
        REFERENCES category_budgets (`month`, category),
    CONSTRAINT ck_expense_month CHECK (
        YEAR(spent_on) = CAST(LEFT(`month`, 4) AS UNSIGNED) AND
        MONTH(spent_on) = CAST(RIGHT(`month`, 2) AS UNSIGNED)
    ),
    CONSTRAINT ck_expense_amount CHECK (amount >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS events (
    event_id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `month`          CHAR(7) NOT NULL,
    title            VARCHAR(100) NOT NULL,
    event_date       DATE NOT NULL,
    expected_amount  BIGINT NULL,
    actual_amount    BIGINT NULL DEFAULT NULL,
    PRIMARY KEY (event_id),
    UNIQUE KEY uq_events_month_event (`month`, event_id),
    INDEX idx_events_month_date (`month`, event_date, event_id),
    CONSTRAINT fk_event_plan FOREIGN KEY (`month`)
        REFERENCES monthly_plans (`month`),
    CONSTRAINT ck_event_title CHECK (CHAR_LENGTH(TRIM(title)) > 0),
    CONSTRAINT ck_event_month CHECK (
        YEAR(event_date) = CAST(LEFT(`month`, 4) AS UNSIGNED) AND
        MONTH(event_date) = CAST(RIGHT(`month`, 2) AS UNSIGNED)
    ),
    CONSTRAINT ck_event_amounts CHECK (
        expected_amount >= 0 AND (actual_amount IS NULL OR actual_amount >= 0)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS event_cuts (
    `month`          CHAR(7) NOT NULL,
    event_id         BIGINT UNSIGNED NOT NULL,
    category         VARCHAR(16) NOT NULL,
    cut_amount       BIGINT NOT NULL,
    restored_amount  BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (`month`, event_id, category),
    INDEX idx_event_cuts_month_category (`month`, category),
    CONSTRAINT fk_cut_event FOREIGN KEY (`month`, event_id)
        REFERENCES events (`month`, event_id) ON DELETE CASCADE,
    CONSTRAINT fk_cut_budget FOREIGN KEY (`month`, category)
        REFERENCES category_budgets (`month`, category),
    CONSTRAINT ck_cut_amounts CHECK (
        cut_amount > 0 AND restored_amount BETWEEN 0 AND cut_amount
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- 월별 확장 데이터. 기존 단일 목표는 해당 월을 처음 수정할 때 같은 트랜잭션에서 옮긴다.
CREATE TABLE IF NOT EXISTS goal_accounts (
    `month` CHAR(7) NOT NULL,
    goal_id BIGINT NOT NULL,
    origin_month CHAR(7) NULL,
    INDEX idx_goal_series (origin_month, goal_id, `month`),
    main_slot TINYINT NULL CHECK (main_slot = 1),
    UNIQUE KEY single_primary (`month`, main_slot),
    category VARCHAR(24) NOT NULL,
    name VARCHAR(100) NOT NULL,
    target_date DATE NULL,
    target_amount BIGINT NOT NULL CHECK (target_amount > 0),
    opening_saved BIGINT NOT NULL CHECK (opening_saved >= 0),
    monthly_saving BIGINT NOT NULL CHECK (monthly_saving >= 0),
    PRIMARY KEY (`month`, goal_id),
    FOREIGN KEY (`month`) REFERENCES monthly_plans (`month`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS additional_incomes (
    income_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    `month` CHAR(7) NOT NULL,
    received_on DATE NOT NULL,
    name VARCHAR(100) NOT NULL,
    category VARCHAR(24) NOT NULL,
    amount BIGINT NOT NULL CHECK (amount > 0),
    goal_id BIGINT NULL,
    INDEX income_history (`month`, received_on, income_id),
    FOREIGN KEY (`month`) REFERENCES monthly_plans (`month`) ON DELETE CASCADE,
    FOREIGN KEY (`month`, goal_id) REFERENCES goal_accounts (`month`, goal_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goal_deposits (
    deposit_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    `month` CHAR(7) NOT NULL,
    goal_id BIGINT NOT NULL,
    source VARCHAR(24) NOT NULL,
    category VARCHAR(24) NULL,
    amount BIGINT NOT NULL CHECK (amount > 0),
    deposited_on DATE NOT NULL,
    tip_id VARCHAR(64) NULL,
    UNIQUE KEY unique_tip (`month`, tip_id),
    FOREIGN KEY (`month`, goal_id) REFERENCES goal_accounts (`month`, goal_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS fixed_expenses (
    fixed_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    `month` CHAR(7) NOT NULL,
    name VARCHAR(100) NOT NULL,
    category VARCHAR(24) NOT NULL,
    amount BIGINT NOT NULL CHECK (amount > 0),
    cycle VARCHAR(12) NOT NULL,
    pay_day INT NOT NULL,
    pay_month INT NULL,
    included_in_budget BOOLEAN NOT NULL DEFAULT FALSE,
    FOREIGN KEY (`month`) REFERENCES monthly_plans (`month`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS automatic_savings (
    `month` CHAR(7) PRIMARY KEY,
    goal_id BIGINT NOT NULL,
    processed_on DATE NULL,
    amount BIGINT NOT NULL DEFAULT 0 CHECK (amount >= 0),
    FOREIGN KEY (`month`, goal_id) REFERENCES goal_accounts (`month`, goal_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS event_details (
    `month` CHAR(7) NOT NULL,
    event_id BIGINT UNSIGNED NOT NULL,
    category VARCHAR(24) NULL,
    start_time CHAR(5) NULL,
    google_event_id VARCHAR(1024) CHARACTER SET ascii COLLATE ascii_bin NULL,
    PRIMARY KEY (`month`, event_id),
    UNIQUE KEY unique_calendar_event (`month`, google_event_id),
    FOREIGN KEY (`month`, event_id) REFERENCES events (`month`, event_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- 기존 데이터베이스는 필요한 변경만 한 번 수행한다. 신규 설치와 반복 실행은 DDL을 생략한다.
SET @mp_upgrade = IF(EXISTS(
    SELECT 1 FROM information_schema.table_constraints
    WHERE constraint_schema = DATABASE() AND table_name = 'category_budgets' AND constraint_name = 'ck_budget_category'
), 'ALTER TABLE category_budgets DROP CHECK ck_budget_category, ADD CONSTRAINT ck_budget_category_v2 CHECK (category IN (''FOOD'',''TRANSIT'',''SUBSCRIPTION'',''SHOPPING'',''CAFE'',''DAILY'',''HOBBY'',''SOCIAL''))', 'DO 0');
PREPARE mp_stmt FROM @mp_upgrade;
EXECUTE mp_stmt;
DEALLOCATE PREPARE mp_stmt;

SET @mp_upgrade = IF(EXISTS(
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'events' AND column_name = 'expected_amount' AND is_nullable = 'NO'
), 'ALTER TABLE events MODIFY COLUMN expected_amount BIGINT NULL', 'DO 0');
PREPARE mp_stmt FROM @mp_upgrade;
EXECUTE mp_stmt;
DEALLOCATE PREPARE mp_stmt;

SET @mp_upgrade = IF(NOT EXISTS(
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'goal_accounts' AND column_name = 'origin_month'
), 'ALTER TABLE goal_accounts ADD COLUMN origin_month CHAR(7) NULL, ADD INDEX idx_goal_series (origin_month, goal_id, `month`)', 'DO 0');
PREPARE mp_stmt FROM @mp_upgrade;
EXECUTE mp_stmt;
DEALLOCATE PREPARE mp_stmt;
