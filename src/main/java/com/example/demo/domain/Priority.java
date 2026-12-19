package com.example.demo.domain;

/**
 * 항목별 소비 우선순위 4개 (API 명세서 4절).
 * JSON과 DB(category_budgets.priority)에는 대문자 이름 그대로 저장한다.
 */
public enum Priority {
    ESSENTIAL("필수"),
    KEEP("유지"),
    REDUCE("줄이기"),
    INCREASE("늘리기");

    private final String label;

    Priority(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
