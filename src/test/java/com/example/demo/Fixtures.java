package com.example.demo;

import java.util.List;

/** 여러 테스트가 함께 쓰는 고정 데이터. */
public final class Fixtures {

    private Fixtures() {
    }

    /** 요청 JSON의 이름 자리에 넣을 공백·비표시 문자 (JSON 이스케이프 상태). */
    public static final List<String> BLANK_NAMES_JSON = List.of(
            "", "   ", "\\t\\n", "\\u00A0", " \\u2007\\t\\u202F", "\\u0085",
            "\\u200B", "\\uFEFF", "\\u3164", "\\u200D", " \\u00A0\\u200B\\uFEFF\\u3164\\t");

    /** 한글 96자, 공백, 조합 이모지 3코드 포인트. */
    public static final String NAME_100_CODE_POINTS = "가".repeat(96) + " 👩‍🎓";

    /** 명세서 4절 A02 예시 계획 JSON (= A03 요청 본문 = A01의 plan). */
    public static final String SAMPLE_PLAN = """
            {
              "income": {"allowance": 400000, "partTime": 300000, "other": 100000},
              "last": {"FOOD": 250000, "TRANSIT": 80000, "SUBSCRIPTION": 50000, "SHOPPING": 100000, "CAFE": 80000, "DAILY": 50000, "HOBBY": 50000},
              "priority": {"FOOD": "REDUCE", "TRANSIT": "ESSENTIAL", "SUBSCRIPTION": "REDUCE", "SHOPPING": "REDUCE", "CAFE": "REDUCE", "DAILY": "ESSENTIAL", "HOBBY": "INCREASE"},
              "budget": {"FOOD": 230000, "TRANSIT": 80000, "SUBSCRIPTION": 40000, "SHOPPING": 80000, "CAFE": 60000, "DAILY": 50000, "HOBBY": 60000},
              "goal": {"name": "일본 여행", "targetDate": "2027-02-02", "targetAmount": 500000, "savedAmount": 200000, "monthlySaving": 100000}
            }
            """;
}
