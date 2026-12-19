package com.example.demo;

/** 여러 테스트가 함께 쓰는 고정 데이터. */
public final class Fixtures {

    private Fixtures() {
    }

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
