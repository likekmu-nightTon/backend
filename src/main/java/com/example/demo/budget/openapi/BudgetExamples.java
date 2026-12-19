package com.example.demo.budget.openapi;

/** 한 달의 계획에서 일정 등록 후 수정·삭제하거나, 등록 직후 정산하는 예시. */
public final class BudgetExamples {

	private BudgetExamples() {}

	private static final String LAST_AND_PRIORITY = """
			  "last": {
			    "FOOD": 250000, "TRANSIT": 80000, "SUBSCRIPTION": 50000, "SHOPPING": 100000,
			    "CAFE": 80000, "DAILY": 50000, "HOBBY": 50000
			  },
			  "priority": {
			    "FOOD": "REDUCE", "TRANSIT": "ESSENTIAL", "SUBSCRIPTION": "REDUCE", "SHOPPING": "REDUCE",
			    "CAFE": "REDUCE", "DAILY": "ESSENTIAL", "HOBBY": "INCREASE"
			  }
			""";
	public static final String PLAN = "{\n" + LAST_AND_PRIORITY + "}";
	public static final String PLAN_RESULT = """
			{"budget":{"FOOD":230000,"TRANSIT":80000,"SUBSCRIPTION":40000,"SHOPPING":80000,
			 "CAFE":60000,"DAILY":50000,"HOBBY":60000},"lastTotal":660000,"budgetTotal":600000}
			""";

	// 두 예시 모두 여유 금액이 10만 원이므로 같은 일정 등록 예시(CUT_CAFE)를 사용할 수 있다.
	private static final String PLAN_BUDGET = """
			  "budget":{"FOOD":230000,"TRANSIT":80000,"SUBSCRIPTION":40000,"SHOPPING":80000,
			            "CAFE":60000,"DAILY":50000,"HOBBY":60000},
			""";
	public static final String PLAN_WITH_GOAL = """
			{
			  "income":{"allowance":400000,"partTime":300000,"other":100000},
			""" + LAST_AND_PRIORITY + ",\n" + PLAN_BUDGET + """
			  "goal":{"name":"여행","targetDate":"2027-02-02","targetAmount":500000,"savedAmount":200000,"monthlySaving":100000}
			}
			""";
	public static final String PLAN_WITHOUT_GOAL = """
			{
			  "income":{"allowance":400000,"partTime":300000,"other":0},
			""" + LAST_AND_PRIORITY + ",\n" + PLAN_BUDGET + """
			  "goal":null
			}
			""";

	public static final String PREVIEW_CREATE = """
			{"action":"CREATE","title":"크리스마스 약속","date":"2026-12-24","expectedAmount":120000}
			""";
	public static final String PREVIEW_UPDATE = """
			{"action":"UPDATE","eventId":41,"title":"크리스마스 저녁","date":"2026-12-24","expectedAmount":100000}
			""";
	public static final String PREVIEW_DELETE = """
			{"action":"DELETE","eventId":41}
			""";
	public static final String EVENT_RESULT = """
			{
			  "version":1, "status":"OVER_BUDGET", "availableBefore":100000,
			  "availableBeforeAdjustment":-20000, "shortfall":20000,
			  "options":[
			    {"code":"LOWER_EXPECTED","label":"약속 예산을 10만 원으로 조정","budgetDelta":{},"totalCutAmount":0,
			     "savingDelta":0,"expectedDelta":-20000,"availableAfter":0,"projectedRateAfter":60},
			    {"code":"CUT_FOOD","label":"배달 2회 줄이기","budgetDelta":{"FOOD":-20000},"totalCutAmount":20000,
			     "savingDelta":0,"expectedDelta":0,"availableAfter":0,"projectedRateAfter":60},
			    {"code":"CUT_SUBSCRIPTION","label":"구독비 예산 2만 원 줄이기","budgetDelta":{"SUBSCRIPTION":-20000},"totalCutAmount":20000,
			     "savingDelta":0,"expectedDelta":0,"availableAfter":0,"projectedRateAfter":60},
			    {"code":"CUT_SHOPPING","label":"쇼핑 예산 2만 원 줄이기","budgetDelta":{"SHOPPING":-20000},"totalCutAmount":20000,
			     "savingDelta":0,"expectedDelta":0,"availableAfter":0,"projectedRateAfter":60},
			    {"code":"CUT_CAFE","label":"카페 방문 4회 줄이기","budgetDelta":{"CAFE":-20000},"totalCutAmount":20000,
			     "savingDelta":0,"expectedDelta":0,"availableAfter":0,"projectedRateAfter":60},
			    {"code":"REDUCE_SAVING","label":"이번 달 저축 2만 원 줄이기","budgetDelta":{},"totalCutAmount":0,
			     "savingDelta":-20000,"expectedDelta":0,"availableAfter":0,"projectedRateAfter":56}
			  ]
			}
			""";
	public static final String CREATE = """
			{"title":"크리스마스 약속","date":"2026-12-24","category":"SOCIAL","startTime":"19:00","googleEventId":"example1224","expectedAmount":120000,"optionCode":"CUT_CAFE"}
			""";
	public static final String UPDATE = """
			{"title":"크리스마스 저녁","date":"2026-12-24","category":"SOCIAL","startTime":"20:00","googleEventId":"example1224","expectedAmount":100000,"optionCode":"NONE"}
			""";
	public static final String SETTLEMENT_RESULT = """
			{
			  "version":2,"eventId":41,"status":"UNDER","expectedAmount":120000,"actualAmount":90000,
			  "difference":30000,"availableBefore":0,"availableBeforeAdjustment":30000,"shortfall":0,
			  "options":[
			    {"code":"ADD_SAVING","label":"여행 저축에 3만 원 추가","budgetDelta":{},"totalCutAmount":0,
			     "savingDelta":30000,"expectedDelta":0,"availableAfter":0,"projectedRateAfter":66},
			    {"code":"INCREASE_HOBBY","label":"취미 예산 3만 원 늘리기","budgetDelta":{"HOBBY":30000},"totalCutAmount":0,
			     "savingDelta":0,"expectedDelta":0,"availableAfter":0,"projectedRateAfter":60},
			    {"code":"RESTORE_CAFE","label":"카페 예산 2만 원 복구","budgetDelta":{"CAFE":20000},"totalCutAmount":0,
			     "savingDelta":0,"expectedDelta":0,"availableAfter":10000,"projectedRateAfter":60},
			    {"code":"NONE","label":"여유 금액으로 유지","budgetDelta":{},"totalCutAmount":0,
			     "savingDelta":0,"expectedDelta":0,"availableAfter":30000,"projectedRateAfter":60}
			  ]
			}
			""";
	public static final String SETTLEMENT_WITHOUT_GOAL = """
			{
			  "version":4,"eventId":41,"status":"UNDER","expectedAmount":120000,"actualAmount":90000,
			  "difference":30000,"availableBefore":0,"availableBeforeAdjustment":30000,"shortfall":0,
			  "options":[
			    {"code":"INCREASE_HOBBY","label":"취미 예산 3만 원 늘리기","budgetDelta":{"HOBBY":30000},"totalCutAmount":0,
			     "savingDelta":0,"expectedDelta":0,"availableAfter":0,"projectedRateAfter":null},
			    {"code":"RESTORE_CAFE","label":"카페 예산 2만 원 복구","budgetDelta":{"CAFE":20000},"totalCutAmount":0,
			     "savingDelta":0,"expectedDelta":0,"availableAfter":10000,"projectedRateAfter":null},
			    {"code":"NONE","label":"여유 금액으로 유지","budgetDelta":{},"totalCutAmount":0,
			     "savingDelta":0,"expectedDelta":0,"availableAfter":30000,"projectedRateAfter":null}
			  ]
			}
			""";
}
