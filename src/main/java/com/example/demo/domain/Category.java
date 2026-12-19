package com.example.demo.domain;

/**
 * 생활비 항목 코드 7개 (API 명세서 4절).
 * JSON과 DB(category_budgets.category)에는 대문자 이름 그대로 저장한다.
 */
public enum Category {
    FOOD("식비"),
    TRANSIT("교통비"),
    SUBSCRIPTION("구독비"),
    SHOPPING("쇼핑"),
    CAFE("카페"),
    DAILY("생필품"),
    HOBBY("취미");

    private final String label;

    Category(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
