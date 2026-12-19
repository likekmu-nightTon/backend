# 머니플랜 모바일 앱 API 명세서 및 DB 설계

**v1.4**  /  MySQL 8.4  /  2026-12-20  /  12시간 해커톤  /  백엔드 2명, 프론트엔드 1명, 디자인 1명

[역할 분담](#owners) · [API 목록](#routes) · [공통 규칙](#common) · [홈과 월간 계획](#plan) · [일반 지출](#expenses) · [일정](#events) · [정산](#settlement) · [오류](#errors) · [검수](#qa) · [확장 API](#finance) · [예산과 목표 이월](#extended)

[ERD](#erd) · [DB 테이블 명세](#tables) · [API별 DB 접근](#storage) · [테이블 생성 SQL](#ddl) · [수입·고정비·목표·절약·캘린더 확장](#finance)

기능명세서 H01~H06을 기준으로 한다. **일반 지출은 먼저 저장하고 초과분을 조정한다. 새 일정은 비용을 미리 계산한 뒤 사용자가 확정할 때 저장한다.** 실제 지출을 정산하면 해당 일정의 예상 비용을 실제 금액으로 교체한다.

<a id="owners"></a>
## 1. 백엔드 2명 역할 분담

두 명이 API 서버 한 대와 MySQL 8.4 데이터베이스 하나를 함께 쓴다. **백엔드 1은 월별 데이터 저장과 조회**, **백엔드 2는 예산 계산과 조정**을 맡는다. 각자 담당한 API의 요청 검증과 테스트까지 책임진다.

| 구분 | 백엔드 1 — 데이터 저장과 조회 | 백엔드 2 — 예산 계산과 조정 |
|---|---|---|
| 담당 API | A01~A08 총 8개 | B01~B08 총 8개 |
| 주요 작업 | 월 계획과 목표 저장, 예시 데이터, 일반 지출 등록·수정·삭제, 내역 및 일정 조회 | 예산 자동 생성, 여유 금액과 목표 달성률 계산, 초과 경고와 절감안, 일정 등록·수정·삭제 및 정산 |
| 공통 코드 담당 | 앱 실행 설정, 공통 오류 응답, DB 스키마, 월별 조회·저장 함수, 버전 검사 | 계산 함수, 선택지 생성, 변경 전후 비교, 조정안 재검증 |
| 구현 완료 기준 | 재실행 후 값 유지, 최신순 지출 내역, 중복 저장 방지, 한 번에 저장하거나 전체 취소 | 카페 1만 원 초과, 약속 2만 원 부족, 저축 예상 66%, 실제 지출 15만 원 사례 통과 |

### 두 사람이 먼저 맞출 함수

| 함수와 소유자 | 입력과 반환값 | 호출 시점 |
|---|---|---|
| `loadMonth(month)` — 백엔드 1 | `version, plan, expenses, events, eventCuts`를 담은 월별 데이터 반환 | 두 사람 모두 조회와 계산 전에 호출 |
| `saveMonth(month, expectedVersion, changes)` — 백엔드 1 | 변경할 계획·지출·일정만 한 번에 저장하고 새 버전과 대상 ID 반환 | 백엔드 2도 일정과 계획을 바꿀 때 이 함수를 사용 |
| `calculate(snapshot)` — 백엔드 2 | 월별 데이터로 `summary, categories, warnings` 반환 | 백엔드 1이 홈과 일반 지출 저장 응답에 사용 |
| `simulate(snapshot, action)` — 백엔드 2 | 저장 전 가상 결과와 선택지, 선택별 변경값 반환 | 일정과 정산의 미리보기 및 확정에서 같은 계산을 사용 |

백엔드 1은 `plan`, `expenses`, `events` 저장 구조와 샘플 1건을 먼저 공유한다. 백엔드 2는 그 샘플로 DB 없이 계산을 검증한다. 일반 지출 경고는 `calculate`에서 만들고 미리보기는 별도로 저장하지 않는다.

| 경과 시간 | 백엔드 1 | 백엔드 2 | 함께 확인할 결과 |
|---|---|---|---|
| 0~1시간 | 월별 데이터 형식과 저장 함수 확정 | 항목 코드, 계산식, 선택지 형식 확정 | 아래 예시 JSON을 프론트에 공유 |
| 1~4시간 | A01~A03, 월별 조회·저장, 예시 데이터 | B01, 홈 계산, 일반 지출 초과 판정 | 초기 여유 10만 원, 예상 달성률 60% |
| 4~7시간 | A04~A08, 일반 지출과 통합 내역 | B02~B06, 절감안과 일정 확정 | 일반 지출 경고와 약속 등록을 앱에서 확인 |
| 7~9시간 | 정산 내역 조회, 일괄 저장과 충돌 검증 | B07~B08, 차액 배분과 정산 수정 | 9만 원·15만 원 정산 분기 통과 |
| 9~12시간 | 저장 실패, 재실행, 시연 데이터 점검 | 계산 경계값, 중복 정산 점검 | 기능 추가를 멈추고 앱에서 시연 2회 |

<a id="routes"></a>
## 2. API 목록

모든 경로 앞에 `/api/v1/months/{month}`를 붙인다. 예를 들어 2026년 12월 홈 조회는 `GET /api/v1/months/2026-12/home`이다. ID의 A는 백엔드 1, B는 백엔드 2를 뜻한다.

| ID | 기능 | 메서드 | 상대 경로 | 동작 | 성공 |
|---|---|---|---|---|---|
| A01 | H01~H06 | GET | `/home` | 월 계획, 실제 지출, 여유 금액, 목표, 경고 조회 | 200 |
| A02 | H01, H04, H06 | GET | `/sample` | 입력 화면에 채울 예시 계획 조회 | 200 |
| A03 | H01, H04, H06 | PUT | `/plan` | 월 수입·생활비·목표 전체 저장 및 수정 | 200 |
| A04 | H02 | GET | `/expenses` | 일반 지출과 정산한 일정 통합 조회 | 200 |
| A05 | H03 | POST | `/expenses` | 일반 지출 기록 후 초과 경고 반환 | 201 |
| A06 | H03 | PUT | `/expenses/{expenseId}` | 일반 지출 전체 수정 | 200 |
| A07 | H03 | DELETE | `/expenses/{expenseId}` | 일반 지출 삭제 | 200 |
| A08 | H05 | GET | `/events` | 예정 및 정산 완료 일정 조회 | 200 |
| B01 | H06 | POST | `/plan/preview` | 지난달 지출과 우선순위로 예산 초안 계산 | 200 |
| B02 | H03, H06 | POST | `/adjustments` | 일반 지출 초과 조정안 적용 | 200 |
| B03 | H05 | POST | `/events/preview` | 일정 등록·수정·삭제 전 결과 계산 | 200 |
| B04 | H05 | POST | `/events` | 새 일정과 선택한 예산 변경 확정 | 201 |
| B05 | H05 | PUT | `/events/{eventId}` | 기존 일정 수정 및 예산 변경 확정 | 200 |
| B06 | H05 | DELETE | `/events/{eventId}` | 일정 삭제 확정 | 200 |
| B07 | H03, H05 | POST | `/events/{eventId}/settlement/preview` | 실제 지출과 예상 비용 비교 | 200 |
| B08 | H03, H04, H05 | PUT | `/events/{eventId}/settlement` | 실제 지출 정산 또는 정산 수정 | 200 |

### 프론트엔드 호출 순서

| 사용자 행동 | 호출 순서 |
|---|---|
| 첫 실행 | A01 → 계획이 없으면 직접 입력 또는 A02 → 자동 생성 시 B01 → A03 → A01 |
| 수입 또는 저축 목표 변경 | A01의 `plan`에서 해당 값만 바꾼 전체 객체를 A03으로 저장 → A01 |
| 일반 지출 입력 | A05 → 경고가 있으면 표시 → 조정 선택 시 B02 → A01, A04 갱신 |
| 일정 추가 | B03 → 선택지 비교 → B04 → A01, A08 갱신 |
| 기존 일정의 실제 지출 기록 | A08에서 일정 선택 → B07 → B08 → A01, A04, A08 갱신 |

<a id="common"></a>
## 3. 공통 규칙

- 시연용 사용자 1명, 월별 예산 1개, 여러 목표 중 대표 목표 1개를 기준으로 한다. 목표가 없어도 된다. 로그인과 금융기관 연동은 범위에서 제외한다. 실제 금융정보 없이 시연한다.
- JSON은 UTF-8을 사용한다. 본문이 있는 요청은 `Content-Type: application/json`을 보낸다. GET과 DELETE에는 본문이 없다. 통합 내역과 외부 일정 조회의 쿼리 값은 14절을 참고한다.
- `month`는 `YYYY-MM`, 날짜는 `YYYY-MM-DD`, 날짜 기준은 한국 시간이다. 지출일과 일정일은 경로의 월에 속해야 한다. 목표일은 다른 달도 가능하다.
- 금액은 원 단위 정수다. 일반 지출과 목표 금액은 1원 이상이다. 나머지 입력 금액은 0원 이상이다. 잔액과 변화량은 음수도 허용한다. ID는 서버가 발급한 양의 정수다.
- 입력 금액은 각각 1조 원(1,000,000,000,000원)까지 허용한다. 월 수입, 지난달 지출, 이번 달 항목별 예산, 일정 비용, 실제 지출은 각 그룹의 합계에도 같은 상한을 적용한다. 일정 비용은 미정산 일정의 예상액과 정산한 일정의 실제액을 합산한다. 실제 지출은 일반 지출과 정산한 일정의 실제액을 합산한다.
- 상한을 넘으면 `422 INVALID_AMOUNT`를 반환하며 데이터와 월 버전을 변경하지 않는다. 예산을 초과해도 금액 상한 이내의 일반 지출은 저장하고 경고를 반환한다.
- 선택이라고 표시한 값 외에는 모두 필수다. 이름과 제목은 공백만 입력할 수 없다. 유효하지 않은 날짜를 거절한다. 메모는 빈 문자열도 허용한다. 예시의 날짜와 ID는 가상 값이다.
- 모든 저장 요청과 B03, B07 미리보기에는 A01 응답의 `version` 값을 `X-Plan-Version` 헤더로 보낸다. 첫 저장은 `0`이다. GET과 B01에는 필요 없다.

```http
POST /api/v1/months/2026-12/expenses HTTP/1.1
Content-Type: application/json
X-Plan-Version: 1

{"date":"2026-12-19","category":"CAFE","amount":20000,"memo":"친구와 카페"}
```

### 저장과 재시도

1. 월별 버전은 계획·지출·일정·정산 중 하나를 저장할 때마다 1씩 증가한다. 관련 변경 여러 개를 한 번에 반영해도 1만 증가한다.
2. 서버는 저장 직전에 DB의 버전과 요청 버전을 비교한다. 다르면 `409 STALE_VERSION`을 반환하고 저장하지 않는다. 목표 잔액이 바뀌면 이월된 후속 월의 버전도 바뀐다. 15.5절을 참고한다.
3. 선택지 확정 시 서버가 같은 입력으로 다시 계산한다. 단일 조정은 `optionCode`를 사용한다. B02 분할 배분의 금액은 14절에 따라 검증한다. 미리보기 후 입력값을 바꾸면 다시 미리본다.
4. 통신이 끊기면 같은 버전으로만 재시도한다. 409가 오면 A01과 관련 목록을 다시 조회해 이미 반영됐는지 확인한다. 새 버전으로 자동 재전송하지 않는다.
5. 미리보기와 취소는 데이터를 바꾸지 않는다. 일반 지출을 저장한 뒤 경고를 닫으면 이미 기록한 지출은 유지한다.

<a id="plan"></a>
## 4. 홈, 수입, 목표, 월간 계획

### A01  GET `/home`

요청은 경로의 월만 사용한다. 아래는 시연 시작일을 2026-12-19로 둔 첫 저장 직후의 응답이다.

```json
{
  "version": 1,
  "plan": {
    "income": {"allowance": 400000, "partTime": 300000, "other": 100000},
    "last": {"FOOD": 250000, "TRANSIT": 80000, "SUBSCRIPTION": 50000, "SHOPPING": 100000, "CAFE": 80000, "DAILY": 50000, "HOBBY": 50000},
    "priority": {"FOOD": "REDUCE", "TRANSIT": "ESSENTIAL", "SUBSCRIPTION": "REDUCE", "SHOPPING": "REDUCE", "CAFE": "REDUCE", "DAILY": "ESSENTIAL", "HOBBY": "INCREASE"},
    "budget": {"FOOD": 230000, "TRANSIT": 80000, "SUBSCRIPTION": 40000, "SHOPPING": 80000, "CAFE": 60000, "DAILY": 50000, "HOBBY": 60000},
    "goal": {"name": "일본 여행", "targetDate": "2027-02-02", "targetAmount": 500000, "savedAmount": 200000, "monthlySaving": 100000}
  },
  "summary": {
    "incomeTotal": 800000,
    "budgetTotal": 600000,
    "livingCost": 600000,
    "eventCost": 0,
    "actualSpent": 0,
    "available": 100000,
    "daysLeft": 45,
    "currentRate": 40,
    "projectedRate": 60
  },
  "categories": [
    {"category": "FOOD", "spent": 0, "remaining": 230000},
    {"category": "TRANSIT", "spent": 0, "remaining": 80000},
    {"category": "SUBSCRIPTION", "spent": 0, "remaining": 40000},
    {"category": "SHOPPING", "spent": 0, "remaining": 80000},
    {"category": "CAFE", "spent": 0, "remaining": 60000},
    {"category": "DAILY", "spent": 0, "remaining": 50000},
    {"category": "HOBBY", "spent": 0, "remaining": 60000}
  ],
  "warnings": []
}
```

해당 월의 계획이 없으면 아래 응답으로 초기 입력 화면을 연다.

```json
{"version":0,"plan":null,"summary":null,"categories":[],"warnings":[]}
```

### A02  GET `/sample`  /  A03  PUT `/plan`

A02는 입력용 예시만 반환한다. 저장된 데이터를 바꾸지 않는다. **A02의 200 응답, A03의 요청 본문, A01의 `plan`은 동일한 객체**다. A03을 호출할 때 `plan`으로 한 번 더 감싸지 않는다.

```json
{
  "income": {"allowance": 400000, "partTime": 300000, "other": 100000},
  "last": {"FOOD": 250000, "TRANSIT": 80000, "SUBSCRIPTION": 50000, "SHOPPING": 100000, "CAFE": 80000, "DAILY": 50000, "HOBBY": 50000},
  "priority": {"FOOD": "REDUCE", "TRANSIT": "ESSENTIAL", "SUBSCRIPTION": "REDUCE", "SHOPPING": "REDUCE", "CAFE": "REDUCE", "DAILY": "ESSENTIAL", "HOBBY": "INCREASE"},
  "budget": {"FOOD": 230000, "TRANSIT": 80000, "SUBSCRIPTION": 40000, "SHOPPING": 80000, "CAFE": 60000, "DAILY": 50000, "HOBBY": 60000},
  "goal": {"name": "일본 여행", "targetDate": "2027-02-02", "targetAmount": 500000, "savedAmount": 200000, "monthlySaving": 100000}
}
```

| 필드 | 타입 | 규칙 |
|---|---|---|
| `income` | 객체 | `allowance` 용돈, `partTime` 아르바이트비, `other` 장학금·상금 등 기타 수입. 없는 항목은 0 |
| `last` | 항목별 정수 | 지난달 지출. 공통 6개와 `CAFE`, `SOCIAL` 중 하나 이상을 포함 |
| `priority` | 항목별 문자열 | 각 항목에 `ESSENTIAL` 필수, `KEEP` 유지, `REDUCE` 줄이기, `INCREASE` 늘리기 중 하나 |
| `budget` | 항목별 정수 | 사용자가 최종 확정한 이번 달 생활비. 자동 생성 후 직접 수정 가능 |
| `goal` | 객체 또는 `null` | 목표가 없으면 `null`. 있으면 이름, 목표일, 목표 금액, 현재 저축액, 이번 달 추가 저축 계획액을 모두 포함 |

A03은 보낸 계획만 교체한다. 이미 저장한 지출과 일정은 유지하고 조정 단위를 다시 적용하지 않는다. 첫 저장의 200 응답은 `{"version":1}`이다. 저장 후 A01로 계산 결과를 갱신한다.

### B01  POST `/plan/preview`

요청은 `last`와 `priority` 두 필드다. 반복 호출 시 매번 같은 지난달 금액에서 계산한다. 수동 입력 시 이 호출을 생략할 수 있다.

```json
{
  "last": {"FOOD": 250000, "TRANSIT": 80000, "SUBSCRIPTION": 50000, "SHOPPING": 100000, "CAFE": 80000, "DAILY": 50000, "HOBBY": 50000},
  "priority": {"FOOD": "REDUCE", "TRANSIT": "ESSENTIAL", "SUBSCRIPTION": "REDUCE", "SHOPPING": "REDUCE", "CAFE": "REDUCE", "DAILY": "ESSENTIAL", "HOBBY": "INCREASE"}
}
```

200 응답

```json
{
  "budget": {"FOOD": 230000, "TRANSIT": 80000, "SUBSCRIPTION": 40000, "SHOPPING": 80000, "CAFE": 60000, "DAILY": 50000, "HOBBY": 60000},
  "lastTotal": 660000,
  "budgetTotal": 600000
}
```

| 항목 | 코드 | 자동 생성 시 조정 단위 | 절감안의 1회 단가 |
|---|---|---:|---:|
| 식비 | `FOOD` | 20,000원 | 배달 10,000원 |
| 교통비 | `TRANSIT` | 10,000원 | 금액만 표시 |
| 구독비 | `SUBSCRIPTION` | 10,000원 | 금액만 표시 |
| 쇼핑 | `SHOPPING` | 20,000원 | 금액만 표시 |
| 카페 | `CAFE` | 20,000원 | 커피 5,000원 |
| 약속·행사 | `SOCIAL` | 20,000원 | 금액만 표시 |
| 생필품 | `DAILY` | 10,000원 | 금액만 표시 |
| 취미 | `HOBBY` | 10,000원 | 금액만 표시 |

`ESSENTIAL`과 `KEEP`은 유지하고 `REDUCE`는 한 단위를 빼되 0원 아래로 내리지 않는다. `INCREASE`는 한 단위를 더한다. 단위와 단가는 시연용 고정값이다.

### 백엔드 2의 공통 계산식

| 응답 필드 | 계산과 표시 기준 |
|---|---|
| `incomeTotal` | 용돈 + 아르바이트비 + 기타 수입 + 개별 추가 수입 |
| `budgetTotal` | 계획에 포함된 7~8개 항목의 예산 합계 |
| `categories[].spent` | 해당 항목의 일반 지출 누계 + 같은 항목으로 정산한 일정의 실제액 |
| `categories[].reserved` | 해당 항목에 배정한 미정산 일정의 예상액 합계. 0이면 생략 |
| `categories[].remaining` | 항목의 변동 예산 − `spent` − `reserved`. 음수면 초과 |
| `livingCost` | 각 항목의 `max(변동 예산, spent + reserved)` 합계에서 해당 항목들에 배정된 일정 비용을 뺀 값 |
| `eventCost` | 각 일정의 실제액을 합산하며 미정산이면 예상액을 쓰고 둘 다 없으면 0원으로 계산 |
| `actualSpent` | 일반 지출 합계 + 정산 완료 일정의 실제 지출 합계 |
| `available` | `incomeTotal − livingCost − eventCost − fixedCost − 모든 목표의 남은 monthlySaving − deposited`. 음수면 절댓값을 부족액으로 표시 |
| `daysLeft` | 목표일 − 한국 기준 오늘. 0은 D-Day, 음수는 지난 일수 |
| `currentRate` | `savedAmount / targetAmount × 100` |
| `projectedRate` | `(savedAmount + monthlySaving) / targetAmount × 100` |

비율은 퍼센트 단위로 소수 첫째 자리까지 반올림한다. 목표가 없으면 저축 계획액은 0으로 계산하고 남은 일수와 달성률은 `null`로 반환한다. 정산 시 선택한 추가 저축은 대표 목표의 `monthlySaving`만 변경한다. `savedAmount`는 기존 저축액과 14절의 실제 적립 내역을 합산한다.

<a id="expenses"></a>
## 5. 일반 지출과 예산 초과 경고

### A04  GET `/expenses`

해당 월의 일반 지출과 정산 완료 일정을 날짜 내림차순으로 반환한다. 같은 날에는 `kind` 오름차순, ID 내림차순으로 정렬한다. 빈 목록은 `{"items":[]}`이다. 실제 지출 합계에 예정 일정을 넣지 않는다.

```json
{
  "items": [
    {"kind":"EVENT","id":41,"date":"2026-12-24","amount":90000,"category":null,"memo":"크리스마스 약속"},
    {"kind":"EXPENSE","id":31,"date":"2026-12-19","amount":20000,"category":"CAFE","memo":"친구와 카페"}
  ]
}
```

`kind`와 `id`를 함께 사용한다. `EXPENSE`는 A06·A07로 편집한다. `EVENT`는 일정일을 지출일로, 일정명을 메모로 표시하며 실제 금액은 B07·B08에서 수정한다. 같은 지출을 A05로 다시 등록하지 않는다.

### A05  POST `/expenses`  /  A06  PUT `/expenses/{expenseId}`  /  A07  DELETE `/expenses/{expenseId}`

A05와 A06은 같은 본문을 사용한다. `memo`만 선택이며 생략하면 빈 문자열로 저장한다. 날짜 기본값은 앱에서 오늘로 채운다. 일정에 연결된 결제는 B07로 보낸다.

A05~A07은 지출 변경과 월 버전 증가, 월별 합계 및 경고 계산을 같은 트랜잭션에서 처리한다. 합계가 상한을 넘으면 `422 INVALID_AMOUNT`로 응답하고 지출과 버전을 원래 상태로 되돌린다. A05·A06에서 일반 지출과 정산액의 합계가 초과되면 `field`는 `amount`다.

```json
{"date":"2026-12-19","category":"CAFE","amount":20000,"memo":"친구와 카페"}
```

A05의 201 응답 예시다. 초기 계획 저장 후 카페 5만 원을 이미 입력한 상태에서 버전 2로 2만 원을 추가했다. 초과해도 지출은 저장한다.

```json
{
  "version": 3,
  "expenseId": 31,
  "warnings": [
    {
      "category": "CAFE",
      "budget": 60000,
      "spent": 70000,
      "excess": 10000,
      "available": 90000,
      "options": [
        {"code":"CUT_FOOD","label":"배달 1회 줄이기","budgetDelta":{"FOOD":-10000,"CAFE":10000},"savingDelta":0,"expectedDelta":0,"availableAfter":100000,"projectedRateAfter":60},
        {"code":"USE_AVAILABLE","label":"여유 금액 1만 원 사용","budgetDelta":{"CAFE":10000},"savingDelta":0,"expectedDelta":0,"availableAfter":90000,"projectedRateAfter":60}
      ]
    }
  ]
}
```

- A06은 기존 지출을 교체한다. 예를 들어 `PUT /expenses/31`에 `{"date":"2026-12-19","category":"CAFE","amount":10000}`을 보내면 누계가 6만 원이 된다. 200 응답은 `{"version":4,"expenseId":31,"warnings":[]}`이다.
- A07은 `DELETE /expenses/31`을 본문 없이 보낸다. 위 수정 직후 삭제하면 누계가 5만 원이 된다. 200 응답은 `{"version":5,"expenseId":31,"warnings":[]}`이다.
- `warnings`는 저장 후 초과 중인 모든 항목이다. A01에도 같은 배열을 반환한다. 일반 지출과 해당 항목의 일정 비용 합계가 변동 예산과 같으면 경고하지 않는다. 월 전체 부족액은 별도로 `summary.available`에서 확인한다.

### B02  POST `/adjustments`

위 A05 예시 직후 수정·삭제 대신 배달비를 줄이는 경우다. 버전 3에서 아래 본문을 보낸다.

```json
{"category":"CAFE","optionCode":"CUT_FOOD"}
```

200 응답은 `{"version":4}`이다. A01을 다시 조회하면 카페 예산은 7만 원, 식비는 22만 원, 여유 금액은 10만 원이다. `USE_AVAILABLE`을 고르면 식비 23만 원, 여유 금액 9만 원이 된다. 두 경우 모두 실제 지출은 7만 원이다.

### 선택지 공통 형식

| 필드 | 의미 |
|---|---|
| `code`, `label` | 해당 미리보기 안에서 고유한 코드와 화면 표시 문구. 확정 요청은 코드만 전달 |
| `budgetDelta` | 바뀌는 항목별 예산 증감액. 생략된 항목은 변화 없음 |
| `savingDelta`, `expectedDelta` | 이번 달 저축 계획액과 일정 예상액의 증감. 변경이 없으면 0 |
| `availableAfter`, `projectedRateAfter` | 이 안을 적용한 뒤의 여유 금액과 예상 달성률. 목표가 없으면 달성률은 `null` |

절감안의 재원은 `REDUCE`로 설정한 항목의 미사용분으로 제한한다. 이미 썼거나 일정에 예약한 금액은 줄일 수 없다. 여유 금액 사용은 충당 가능한 경우에만 제안한다. 유효한 안이 없으면 `options: []`를 반환하고 앱은 초과액과 지출 계획 수정 경로를 보여 준다. 경고를 닫으면 B02를 호출하지 않는다.

<a id="events"></a>
## 6. 일정 등록, 수정, 삭제

여기부터는 일반 지출 예시와 별개로 A03 첫 저장 직후인 버전 1에서 시작한다. 월 수입 80만 원, 생활비 60만 원, 저축 계획 10만 원으로 여유 금액은 10만 원이다.

### A08  GET `/events`

일정일 오름차순, 같은 날은 ID 오름차순으로 반환한다. 빈 목록은 `{"items":[]}`이다. 아래는 B04로 약속을 등록한 직후다.

```json
{
  "items": [
    {"eventId":41,"title":"크리스마스 약속","date":"2026-12-24","expectedAmount":120000,"actualAmount":null,"status":"PLANNED"}
  ]
}
```

실제액이 0원 이상이면 `SETTLED`다. 미정산 일정은 예상액이 없으면 `UNESTIMATED`, 0원 이상이면 `PLANNED`다. 정산한 뒤에도 원래 예상액을 보관해 비교에 사용한다.

### B03  POST `/events/preview`

`action`별로 다음 본문 중 하나를 보낸다. 미리보기는 DB를 수정하지 않는다.

| 작업 | 요청 본문 |
|---|---|
| 등록 | `{"action":"CREATE","title":"크리스마스 약속","date":"2026-12-24","expectedAmount":120000}` |
| 수정 | `{"action":"UPDATE","eventId":41,"title":"크리스마스 저녁","date":"2026-12-24","expectedAmount":100000}` |
| 삭제 | `{"action":"DELETE","eventId":41}` |

등록 미리보기의 200 응답

```json
{
  "version": 1,
  "status": "OVER_BUDGET",
  "availableBefore": 100000,
  "availableBeforeAdjustment": -20000,
  "shortfall": 20000,
  "options": [
    {"code":"LOWER_EXPECTED","label":"약속 예산을 10만 원으로 조정","budgetDelta":{},"savingDelta":0,"expectedDelta":-20000,"availableAfter":0,"projectedRateAfter":60},
    {"code":"CUT_CAFE","label":"카페 방문 4회 줄이기","budgetDelta":{"CAFE":-20000},"savingDelta":0,"expectedDelta":0,"availableAfter":0,"projectedRateAfter":60},
    {"code":"CUT_SHOPPING","label":"쇼핑 예산 2만 원 줄이기","budgetDelta":{"SHOPPING":-20000},"savingDelta":0,"expectedDelta":0,"availableAfter":0,"projectedRateAfter":60},
    {"code":"REDUCE_SAVING","label":"이번 달 저축 2만 원 줄이기","budgetDelta":{},"savingDelta":-20000,"expectedDelta":0,"availableAfter":0,"projectedRateAfter":56}
  ]
}
```

- `availableBefore`는 원래 여유 금액이다. `availableBeforeAdjustment`는 요청한 일정 변경만 가정한 값이다. `shortfall`은 월 부족액과 이번 일정으로 발생한 항목 부족액 중 큰 값이다. 항목별 계산은 15.3절을 참고한다.
- 예상액이 없으면 `UNESTIMATED`로 표시하고 `NONE`으로 등록한다. 예상액이 있고 부족액이 0원이면 `WITHIN_BUDGET`과 `options: []`를 반환한다. 이때 등록·수정은 `optionCode: "NONE"`으로 확정한다.
- 예상액이 있고 부족액이 있으면 `OVER_BUDGET`과 가능한 선택지만 반환한다. 확정 시 서버가 다시 계산해 부족액을 해소하는 안만 받는다. 가능한 안이 없으면 비용 또는 월 계획을 직접 수정한다.
- 수정은 해당 일정의 기존 비용을 먼저 제외하고 대체 비용을 넣는다. 정산 완료 일정은 제목·날짜·시간·분류를 변경할 수 있다. 예상액을 유지하고 실제 지출 수정은 B07·B08을 사용한다.
- 삭제 미리보기는 해당 비용을 제외한 후의 금액을 보여 준다. 삭제에는 조정안을 적용하지 않으며 `options`는 항상 빈 배열이다. 취소하면 B04~B06을 호출하지 않는다.

### B04  POST `/events`

B03에서 입력한 원래 일정 정보와 선택한 코드만 전송한다. `X-Plan-Version: 1`을 사용한다. `LOWER_EXPECTED`를 선택한 경우에도 원래 금액을 보낸다. 서버가 조정값을 한 번만 적용한다.

```json
{"title":"크리스마스 약속","date":"2026-12-24","expectedAmount":120000,"optionCode":"CUT_CAFE"}
```

201 응답은 `{"version":2,"eventId":41}`이다. 카페 예산을 6만 원에서 4만 원으로 바꾸고 약속 비용 12만 원을 예약한다. 여유 금액은 0원이다. 아직 실제 지출은 0원이다.

### B05  PUT `/events/{eventId}`

B04 다음에 수정하는 예시다. `PUT /events/41`에 버전 2와 아래 본문을 보낸다.

```json
{"title":"크리스마스 저녁","date":"2026-12-24","expectedAmount":100000,"optionCode":"NONE"}
```

200 응답은 `{"version":3,"eventId":41}`이다. 기존 12만 원 대신 10만 원만 반영해 여유 금액은 2만 원이다.

### B06  DELETE `/events/{eventId}`

이전 예시에서 삭제 미리보기 후 `DELETE /events/41`을 버전 3으로 호출한다. 본문은 없다. 200 응답은 `{"version":4,"eventId":41}`이다. 일정과 연결된 정산 내역을 함께 제외하고 조정한 생활비와 저축 계획은 유지한다. 여유 금액은 12만 원이다.

<a id="settlement"></a>
## 7. 실제 지출 정산과 차액 배분

아래 정산 예시는 B05·B06을 실행하지 않고 B04 직후의 버전 2에서 시작한다. 실제 지출을 입력하면 원래 예상액과 비교하되 월 예산에는 직전 반영액과의 차이만 적용한다.

### B07  POST `/events/{eventId}/settlement/preview`

기존 정산 금액 때문에 월 합계가 범위를 벗어난 경우에도 B07과 B08은 해당 금액을 교체한 뒤 검증한다. 수정 전 잔액 자체를 부호 있는 64비트 정수로 표현할 수 없는 경우에만 B07의 `availableBefore`는 `null`이다. 수정 후 금액과 선택지는 정상적으로 계산한다.

`POST /events/41/settlement/preview`에 다음 본문을 보낸다. `actualAmount`는 0원 이상이며 `null`은 허용하지 않는다.

```json
{"actualAmount":90000}
```

200 응답

```json
{
  "version": 2,
  "eventId": 41,
  "status": "UNDER",
  "expectedAmount": 120000,
  "actualAmount": 90000,
  "difference": 30000,
  "availableBefore": 0,
  "availableBeforeAdjustment": 30000,
  "shortfall": 0,
  "options": [
    {"code":"ADD_SAVING","label":"여행 저축에 3만 원 추가","budgetDelta":{},"savingDelta":30000,"expectedDelta":0,"availableAfter":0,"projectedRateAfter":66},
    {"code":"INCREASE_HOBBY","label":"취미 예산 3만 원 늘리기","budgetDelta":{"HOBBY":30000},"savingDelta":0,"expectedDelta":0,"availableAfter":0,"projectedRateAfter":60},
    {"code":"RESTORE_CAFE","label":"카페 예산 2만 원 복구","budgetDelta":{"CAFE":20000},"savingDelta":0,"expectedDelta":0,"availableAfter":10000,"projectedRateAfter":60},
    {"code":"NONE","label":"여유 금액으로 유지","budgetDelta":{},"savingDelta":0,"expectedDelta":0,"availableAfter":30000,"projectedRateAfter":60}
  ]
}
```

| 조건 | 상태와 처리 |
|---|---|
| `difference = expectedAmount − actualAmount`가 양수 | `UNDER`. 저축, `INCREASE` 항목 증액, 해당 일정에서 줄인 예산 복구, 잔액 유지 중 가능한 선택지 제시 |
| 예상액 없음 | `UNESTIMATED`. `difference`는 null이며 실제 지출은 그대로 정산 가능 |
| 차액이 0 | `EXACT`. 이번 정산으로 부족액이 생기지 않으면 `NONE`으로 정산 |
| 차액이 음수 | `OVER`. 여유 금액으로 충당하고도 부족하면 절감안 제시. 초과 지출 자체는 저장 가능 |

예를 들어 `{"actualAmount":150000}`을 보내면 `difference`는 -30,000원이고, 여유 금액이 0원이었으므로 `shortfall`은 30,000원이다. 이때 가능한 선택지는 다음과 같다.

```json
[
  {"code":"CUT_CAFE_FOOD","label":"카페 2회와 배달 2회 줄이기","budgetDelta":{"CAFE":-10000,"FOOD":-20000},"savingDelta":0,"expectedDelta":0,"availableAfter":0,"projectedRateAfter":60},
  {"code":"NONE","label":"지출만 기록하고 부족액 유지","budgetDelta":{},"savingDelta":0,"expectedDelta":0,"availableAfter":-30000,"projectedRateAfter":60}
]
```

정산을 수정하면 예상액 대비 결과와 실제 예산 변화가 다를 수 있다. 예를 들어 9만 원으로 정산한 뒤 10만 원으로 고치면 원래 예상보다 2만 원 적지만 직전보다 1만 원을 더 썼다. 새 저축을 제안하지 않고 1만 원을 추가 차감한다.

### B08  PUT `/events/{eventId}/settlement`

`PUT /events/41/settlement`에 버전 2와 아래 본문을 보낸다. 원래 일정 하나당 정산값 하나를 저장한다.

```json
{"actualAmount":90000,"optionCode":"ADD_SAVING"}
```

200 응답

```json
{"version":3,"eventId":41,"status":"SETTLED","actualAmount":90000}
```

- A01은 `eventCost=90000`, `actualSpent=90000`, `available=0`, `plan.goal.monthlySaving=130000`, `currentRate=40`, `projectedRate=66`을 반환한다. 현재 저축액은 20만 원이다.
- A04에는 `EVENT` 한 건이 보이고 A08은 `SETTLED` 상태로 갱신된다. 일반 지출 행을 추가하지 않는다.
- B04·B05에서 절감한 항목과 금액을 일정에 함께 기록해 복구 한도를 계산한다. 복구된 금액은 다시 복구할 수 없다. 정산 수정 시 이전에 확정한 예산 배분은 유지한다.
- 추가로 배분할 수 있는 금액은 예상 대비 절약액, 직전 반영액 대비 감소액, 반영 후 여유 금액과 해당 항목에서 풀린 예산의 합 중 가장 작은 값이다. 셋 중 하나라도 0 이하라면 추가 배분을 허용하지 않는다. 동일 금액으로 재정산할 때는 `NONE`만 허용한다.

<a id="errors"></a>
## 8. 오류 응답

모든 오류는 같은 JSON 구조로 반환한다. `field`는 관련 입력 필드가 없으면 `null`로 둔다.

```json
{
  "code": "INVALID_AMOUNT",
  "message": "일반 지출은 1원 이상 입력해 주세요.",
  "field": "amount"
}
```

| HTTP | code | 발생 조건 및 앱 처리 |
|---:|---|---|
| 400 | `INVALID_REQUEST` | JSON 형식 오류나 필수 헤더 누락. 요청 형식을 확인한다. |
| 404 | `NOT_FOUND` | 해당 월에 요청한 지출·일정·수입·고정비·목표가 없다. B02에서 잘못된 목표 ID를 보내면 `field`는 `leftover.goalId`다. 목록을 갱신한다. |
| 409 | `PLAN_REQUIRED` | 계획을 저장하기 전 지출·일정 작업 요청. A03으로 먼저 저장한다. A04·A08의 첫 조회는 빈 목록을 반환한다. |
| 409 | `STALE_VERSION` | 다른 요청이 월 데이터를 변경했다. 최신 상태를 다시 조회한다. |
| 409 | `INVALID_OPTION` | 선택지가 사라졌거나 현재 예산에서 적용할 수 없다. 미리보기를 다시 요청한다. |
| 409 | `SETTLED_EVENT` | 정산한 일정의 예상액 변경 시도. 실제 지출 수정으로 안내한다. |
| 422 | `INVALID_AMOUNT` | 음수, 소수, 일반 지출 0원, 목표 금액 0원, 개별 금액 또는 월별 합계의 상한 초과 |
| 422 | `INVALID_DATE` | 존재하지 않는 날짜 또는 경로의 월과 다른 지출일·일정일 |
| 422 | `INVALID_FIELD` | 필수값 누락, 빈 이름, 알 수 없는 코드 또는 항목 구성 불일치 |
| 500 | `SAVE_FAILED` | 저장 실패. 관련 변경을 모두 취소하고 입력값을 유지해 재시도를 안내한다. |

예산 초과는 정상적인 계산 결과다. 이미 쓴 지출은 A05의 201과 경고로 전달하고, 아직 등록하지 않은 일정은 B03의 200과 `OVER_BUDGET`으로 전달한다.

<a id="qa"></a>
## 9. 공동 인수 테스트

시작 상태는 A02 예시를 A03으로 처음 저장한 월이다. 각 행은 시작 조건을 따로 적용한다. 금액 단위는 원이다.

| 번호 | 시작 조건과 요청 | 기대 결과 | 주 담당 |
|---|---|---|---|
| T01 | B01에 같은 입력을 두 번 전달 | 지난달 660,000 → 이번 달 600,000. 반복 계산해도 금액 유지 | 백엔드 2 |
| T02 | 시작 상태에서 A01 | 실제 지출 0, 여유 100,000, 현재 40%, 예상 60% | 공동 |
| T03 | 카페 50,000 기록 후 10,000 추가 | 누계 60,000, 경고 없음, 여유 100,000 | 백엔드 1 |
| T04 | 카페 50,000 기록 후 20,000 추가, 경고 닫기 | 일반 지출 70,000 유지, 10,000 초과, 여유 90,000 | 공동 |
| T05 | T04에서 B02로 배달 1회 감액 | 식비 220,000, 카페 70,000, 여유 100,000, 경고 해제 | 백엔드 2 |
| T06 | B03에서 100,000 입력 | 예산 이내, 잔액 0, `NONE`으로 확정 가능 | 백엔드 2 |
| T07 | B03에서 120,000 입력 후 취소 | 20,000 부족, 카페 감액 시 예상 60%, 저축 감액 시 56%. 취소 후 여유 100,000 | 공동 |
| T08 | B04로 카페 20,000 감액 후 약속 120,000 등록 | 생활비 580,000, 일정 비용 120,000, 실제 지출 0, 여유 0 | 공동 |
| T09 | T08 후 실제 90,000, `ADD_SAVING` 확정 | 실제 지출 90,000, 저축 계획 130,000, 예상 66%, 현재 40% | 공동 |
| T10 | T08 후 실제 150,000, `CUT_CAFE_FOOD` 확정 | 생활비 550,000, 일정 비용 150,000, 여유 0, 예상 60% | 백엔드 2 |
| T11 | T08 후 실제 0, `NONE` 확정 | 정산 완료, 일정 비용 0, 여유 120,000. 미입력과 구분 | 공동 |
| T12 | T09 저장 요청을 기존 버전으로 재전송 | 409, 저축 계획 130,000 유지, 지출 내역 1건 | 백엔드 1 |
| T13 | T08 일정 삭제 전 미리보기 후 삭제 | 여유 120,000, 카페 예산 40,000 유지, 일정 목록 비움 | 공동 |
| T14 | 일정과 예산을 함께 저장하는 도중 실패 | 기존 일정, 예산, 버전 모두 유지. 앱 재실행 후 같은 상태 | 백엔드 1 |

### 팀에서 확인할 설계 가정

- 수입·지출 계획·목표는 한 번의 `PUT /plan`으로 저장한다. 목표 없이 시작하는 경우를 위해 `goal: null`을 허용한다.
- 일반 지출 경고 기준은 항목별 월 누계가 예산을 초과하는 시점이다. 일반 지출 조정 시 카테고리 간 이동과 여유 금액 사용을 지원한다.
- 일정은 한 건당 실제 지출 총액 한 개로 정산한다. 여러 번 결제한 약속은 합계를 입력한다. 정산한 일정의 표시 날짜는 일정일을 따른다.
- 기본 시나리오는 A01~A08과 B01~B08을 사용하며 14절에서 확장 계약을 설명한다.

<a id="erd"></a>
## 10. ERD와 데이터 저장 구조

기능명세서의 사용자 1명과 월별 계획 1개를 기준으로 **MySQL 8.4의 InnoDB 테이블 12개**를 사용한다. `month`가 한 달의 계획을 식별한다. 로그인과 다중 사용자를 추가할 때는 사용자 식별자를 월별 키와 조회 조건에 포함해야 한다.

```mermaid
erDiagram
    monthly_plans ||--|{ category_budgets : "항목별 예산 7~8개"
    monthly_plans ||--o| savings_goals : "기존 단일 목표"
    monthly_plans ||--o{ goal_accounts : "대표 및 추가 목표"
    monthly_plans ||--o{ fixed_expenses : "반복 고정비"
    monthly_plans ||--o{ additional_incomes : "추가 수입"
    goal_accounts |o--o{ additional_incomes : "목표 배정"
    goal_accounts ||--o{ goal_deposits : "저축 원장"
    goal_accounts ||--o| automatic_savings : "월말 설정과 결과"
    events ||--o| event_details : "분류와 시간"
    monthly_plans ||--o{ events : "월별 일정"
    category_budgets ||--o{ expenses : "일반 지출"
    events ||--o{ event_cuts : "일정별 절감 내역"
    category_budgets ||--o{ event_cuts : "절감한 항목"

    monthly_plans {
        CHAR(7) month PK
        BIGINT allowance
        BIGINT part_time
        BIGINT other_income
        BIGINT version
    }
    category_budgets {
        CHAR(7) month PK, FK
        VARCHAR(16) category PK
        BIGINT last_amount
        VARCHAR(16) priority
        BIGINT budget_amount
    }
    savings_goals {
        CHAR(7) month PK, FK
        VARCHAR(100) name
        DATE target_date
        BIGINT target_amount
        BIGINT saved_amount
        BIGINT monthly_saving
    }
    expenses {
        BIGINT expense_id PK "UNSIGNED AUTO_INCREMENT"
        CHAR(7) month FK
        VARCHAR(16) category FK
        DATE spent_on
        BIGINT amount
        VARCHAR(500) memo
    }
    events {
        BIGINT event_id PK "UNSIGNED AUTO_INCREMENT"
        CHAR(7) month FK
        VARCHAR(100) title
        DATE event_date
        BIGINT expected_amount
        BIGINT actual_amount "NULL이면 미정산"
    }
    event_cuts {
        CHAR(7) month PK, FK
        BIGINT event_id PK, FK "UNSIGNED"
        VARCHAR(16) category PK, FK
        BIGINT cut_amount
        BIGINT restored_amount
    }
```

| 부모 테이블 | 자식 테이블 | 관계와 의미 |
|---|---|---|
| `monthly_plans` | `category_budgets` | 월마다 항목 7~8개를 저장한다. A03이 세 객체의 구성을 확인한 뒤 한 번에 저장한다. |
| `monthly_plans` | `savings_goals` | 기존 월의 첫 변경 시 goal_accounts로 이전한다. 목표가 없으면 API는 `goal: null`을 반환한다. |
| `monthly_plans` | `events` | 한 달에 여러 일정을 등록할 수 있다. 일정 한 건에는 실제 지출 총액을 한 번만 기록한다. |
| `category_budgets` | `expenses` | 한 항목에 여러 건의 일반 지출이 연결된다. 월과 항목을 함께 참조한다. |
| `events`, `category_budgets` | `event_cuts` | 하나의 일정에 여러 항목을 연결하고 항목별 감액·복구 누계를 기록한다. 두 외래 키가 같은 월을 공유한다. |

**중복을 막는 기준**  일반 지출은 `expenses`에, 일정 정산액은 `events.actual_amount`에 저장한다. A04는 두 원본을 합쳐 조회한다. 여유 금액, 실제 지출 합계, 초과 경고, D-Day, 달성률, 일정 상태는 원본에서 계산한다. 미리보기와 예시 데이터 조회는 저장하지 않는다.

<a id="tables"></a>
## 11. DB 테이블 명세

금액은 모두 원 단위 정수다. `PK`는 기본 키, `FK`는 외래 키다. 같은 표에서 PK로 표시한 열이 여러 개면 그 조합이 기본 키다. 기본값이 ‘필수’인 열은 저장할 때 전달한다. 날짜와 월은 한국 시간 기준이다.

- 월은 `CHAR(7)`에 `YYYY-MM` 형식으로 저장한다. 지출일·일정일·목표일은 `DATE`로 저장하고 응답에서 `YYYY-MM-DD`로 직렬화한다.
- 금액은 `BIGINT`, 자동 발급 ID는 `BIGINT UNSIGNED`를 사용한다. API 응답에서는 ID와 금액을 정수로 전달한다.
- 이번 설계에서는 목표명·일정명은 100자, 메모는 500자까지로 제안한다. 길이를 초과하면 API에서 `422 INVALID_FIELD`를 반환한다.
- 모든 테이블의 문자 집합은 `utf8mb4`, 정렬 규칙은 `utf8mb4_0900_bin`으로 통일한다. 항목 코드와 우선순위는 대문자 그대로 저장한다.

### 11.1  `monthly_plans` — 월 수입과 저장 버전

| 컬럼 | 타입 | 키 | NULL 허용 | 기본값 | API 필드와 제약 |
|---|---|---|---|---|---|
| `month` | CHAR(7) | PK | 아니요 | 필수 | 경로의 `month`. 유효한 `YYYY-MM` |
| `allowance` | BIGINT | — | 아니요 | 0 | `plan.income.allowance`, 용돈 ≥ 0 |
| `part_time` | BIGINT | — | 아니요 | 0 | `plan.income.partTime`, 아르바이트비 ≥ 0 |
| `other_income` | BIGINT | — | 아니요 | 0 | `plan.income.other`, 기타 수입 ≥ 0 |
| `version` | BIGINT | — | 아니요 | 1 | `version`, 저장 시 1씩 증가. DB에 행이 없을 때만 API가 0 반환 |

### 11.2  `category_budgets` — 지난달 지출, 우선순위와 이번 달 예산

| 컬럼 | 타입 | 키 | NULL 허용 | 기본값 | API 필드와 제약 |
|---|---|---|---|---|---|
| `month` | CHAR(7) | PK, FK | 아니요 | 필수 | `monthly_plans.month` 참조 |
| `category` | VARCHAR(16) | PK | 아니요 | 필수 | `FOOD`, `TRANSIT`, `SUBSCRIPTION`, `SHOPPING`, `CAFE`, `DAILY`, `HOBBY`, `SOCIAL` |
| `last_amount` | BIGINT | — | 아니요 | 필수 | `plan.last[category]`, 지난달 지출 ≥ 0 |
| `priority` | VARCHAR(16) | — | 아니요 | 필수 | `plan.priority[category]`, `ESSENTIAL`, `KEEP`, `REDUCE`, `INCREASE` 중 하나 |
| `budget_amount` | BIGINT | — | 아니요 | 필수 | `plan.budget[category]`, 조정 결과를 포함한 현재 예산 ≥ 0 |

`(month, category)`로 중복을 막는다. A03은 세 객체의 키가 모두 같은 7~8개인지 확인한다. 예산을 재저장할 때 기존 행을 갱신해 일반 지출과 절감 내역의 연결을 유지한다.

### 11.3  `savings_goals` — 기존 단일 저축 목표

| 컬럼 | 타입 | 키 | NULL 허용 | 기본값 | API 필드와 제약 |
|---|---|---|---|---|---|
| `month` | CHAR(7) | PK, FK | 아니요 | 필수 | `monthly_plans.month` 참조. 같은 달 목표 중복 방지 |
| `name` | VARCHAR(100) | — | 아니요 | 필수 | `goal.name`, 공백만 입력할 수 없음 |
| `target_date` | DATE | — | 아니요 | 필수 | `goal.targetDate`, `YYYY-MM-DD`. 계획 월과 달라도 됨 |
| `target_amount` | BIGINT | — | 아니요 | 필수 | `goal.targetAmount`, 목표 금액 ≥ 1 |
| `saved_amount` | BIGINT | — | 아니요 | 0 | `goal.savedAmount`, 사용자가 기록한 저축 실적 ≥ 0 |
| `monthly_saving` | BIGINT | — | 아니요 | 0 | `goal.monthlySaving`, 이번 달 추가 저축 계획 ≥ 0 |

A03에 `goal: null`을 보내면 해당 월의 대표 목표에 14절의 삭제 규칙을 적용한다. B08에서 `ADD_SAVING`을 적용할 때는 `monthly_saving`에만 더한다.

### 11.4  `expenses` — 일반 지출

| 컬럼 | 타입 | 키 | NULL 허용 | 기본값 | API 필드와 제약 |
|---|---|---|---|---|---|
| `expense_id` | BIGINT UNSIGNED | PK | 아니요 | 자동 발급 | `expenseId`, A04에서는 `kind=EXPENSE`의 `id` |
| `month` | CHAR(7) | FK | 아니요 | 필수 | 지출일이 속한 월 |
| `category` | VARCHAR(16) | FK | 아니요 | 필수 | `category`, 해당 월 예산의 항목 코드 |
| `spent_on` | DATE | — | 아니요 | 필수 | `date`, `YYYY-MM-DD`. 경로의 월과 일치 |
| `amount` | BIGINT | — | 아니요 | 필수 | `amount`, 일반 지출액 ≥ 1 |
| `memo` | VARCHAR(500) | — | 아니요 | 빈 문자열 | `memo`, 요청에서 생략 가능 |

복합 FK `(month, category)`는 `category_budgets(month, category)`를 참조한다. A06에서 항목을 옮기면 이전 항목과 새 항목의 누계를 모두 다시 계산한다.

### 11.5  `events` — 일정과 실제 지출 정산

| 컬럼 | 타입 | 키 | NULL 허용 | 기본값 | API 필드와 제약 |
|---|---|---|---|---|---|
| `event_id` | BIGINT UNSIGNED | PK | 아니요 | 자동 발급 | `eventId`, A04에서는 `kind=EVENT`의 `id` |
| `month` | CHAR(7) | FK | 아니요 | 필수 | `monthly_plans.month` 참조 |
| `title` | VARCHAR(100) | — | 아니요 | 필수 | `title`, 공백만 입력할 수 없음 |
| `event_date` | DATE | — | 아니요 | 필수 | `date`, `YYYY-MM-DD`. 경로의 월과 일치 |
| `expected_amount` | BIGINT | — | **예** | `NULL` | `expectedAmount`, 미입력은 `NULL`, 입력 시 0 이상 |
| `actual_amount` | BIGINT | — | **예** | `NULL` | `actualAmount`, 미정산은 `NULL`, 정산 완료는 0 이상 |

`UNIQUE(month, event_id)`를 두어 절감 내역이 같은 달의 일정을 참조하도록 한다. 일정 비용에는 `COALESCE(actual_amount, expected_amount, 0)`를 사용한다. 0원으로 정산한 일정은 실제 지출 0원으로 계산한다.

### 11.6  `event_cuts` — 일정별 항목 감액과 복구 한도

| 컬럼 | 타입 | 키 | NULL 허용 | 기본값 | 저장 기준 |
|---|---|---|---|---|---|
| `month` | CHAR(7) | PK, FK | 아니요 | 필수 | 일정과 예산이 속한 월 |
| `event_id` | BIGINT UNSIGNED | PK, FK | 아니요 | 필수 | 절감안이 적용된 일정 ID |
| `category` | VARCHAR(16) | PK, FK | 아니요 | 필수 | 실제로 예산을 줄인 항목 |
| `cut_amount` | BIGINT | — | 아니요 | 필수 | B04·B05에서 해당 항목을 줄인 누적 금액 > 0 |
| `restored_amount` | BIGINT | — | 아니요 | 0 | B08에서 복구한 누적 금액. 0 이상, `cut_amount` 이하 |

- `(month, event_id)`는 `events(month, event_id)`를 참조한다. B06에서 일정을 삭제하면 해당 일정의 절감 내역도 함께 삭제한다. 기존에 바꾼 항목 예산과 저축 계획은 유지한다.
- `(month, category)`는 `category_budgets(month, category)`를 참조한다. 예산을 여러 번 줄이면 해당 행에 더한다. `budgetDelta`의 음수를 양수로 바꿔 기록한다. 저축 감액과 약속 비용 인하는 이 표에 넣지 않는다.
- 복구 한도는 `cut_amount − restored_amount`다. B07의 추가 배분 가능액과 이 한도 중 작은 값까지만 복구한다. B08은 예산 증액과 복구 누계 증가를 함께 저장한다.

예를 들어 일정 41번에 카페비 2만 원을 줄였다면 감액 누계는 20,000원이다. 3만 원을 아낀 뒤 `RESTORE_CAFE`를 선택하면 2만 원을 복구하고 1만 원은 여유 금액으로 남긴다. 이후 같은 건의 복구 한도는 0원이다.

<a id="storage"></a>
## 12. API별 DB 접근과 저장 순서

| 담당 | API | 조회·변경 범위 |
|---|---|---|
| 백엔드 1 | A01 | 계획, 항목 예산, 목표, 일반 지출, 일정을 같은 시점의 데이터로 읽고 `calculate` 호출 |
| 백엔드 1 | A02 | 고정 예시 반환. DB 변경 없음 |
| 백엔드 1 | A03 | `monthly_plans`, `category_budgets` 7~8행, 이월 목표와 대표 `goal_accounts`를 한 번에 저장 |
| 백엔드 1 | A04 | `expenses`와 정산된 `events`를 `UNION ALL`로 조회 |
| 백엔드 1 | A05~A07 | `expenses` 한 건 등록·수정·삭제 후 해당 월의 경고 재계산 |
| 백엔드 1 | A08 | `events`와 `event_details`에서 날짜순 조회. 실제액과 예상액으로 상태 구분 |
| 백엔드 2 | B01 | 요청의 지난달 지출과 우선순위만으로 초안 계산 |
| 백엔드 2 | B02 | 일반 지출과 일정 비용을 반영한 `category_budgets` 조정. 남은 금액의 목표 적립은 `goal_deposits`에 함께 기록 |
| 백엔드 2 | B03, B07 | 월별 데이터와 `event_cuts`의 복구 가능액 조회. 변경 없이 계산 |
| 백엔드 2 | B04, B05 | `events` 저장. 선택에 따라 `category_budgets`, `event_cuts`, `goal_accounts`, `event_details`도 반영 |
| 백엔드 2 | B06 | `events` 삭제. 해당 `event_cuts`는 외래 키로 함께 삭제 |
| 백엔드 2 | B08 | `events.actual_amount` 갱신. 선택에 따라 `monthly_saving`, 항목 예산, 복구 누계를 같은 트랜잭션에 반영 |

### 저장 충돌과 실패 처리

1. 백엔드 1은 `saveMonth`에서 같은 DB 연결로 `START TRANSACTION`을 실행한다. 기본 범위는 경로의 `month`다. 고정비와 목표 이월은 직전 계획을 조회하고, 누적 목표 잔액 변경은 연결된 후속 월까지 같은 트랜잭션으로 처리한다.
2. 첫 A03은 요청 버전이 0일 때 `monthly_plans`에 버전 1로 삽입한다. 동시 요청으로 같은 월의 기본 키가 중복되면 롤백하고 `409 STALE_VERSION`을 반환한다.
3. 기존 월은 아래 조건부 갱신을 먼저 한 번 실행한다. `?`에 요청 월과 `X-Plan-Version` 정수값을 순서대로 바인딩한다. 영향받은 행이 0개이면 월 존재 여부를 확인하고 롤백한다. 월이 없으면 `PLAN_REQUIRED`, 버전이 다르면 `STALE_VERSION`을 반환한다.
4. 버전 확인에 성공하면 같은 트랜잭션에서 `loadMonth`로 최신 데이터와 `eventCuts`를 읽는다. 백엔드 2는 조정안을 다시 검증한다. 관련 행을 모두 저장하고 `COMMIT`한 다음 새 버전을 응답한다.
5. ID 불일치, 유효하지 않은 선택지, 제약 위반 등으로 실패하면 `ROLLBACK`으로 버전 증가까지 취소한다. 미리보기는 버전을 바꾸지 않는다.

```sql
UPDATE monthly_plans
SET version = version + 1
WHERE `month` = ? AND version = ?;
```

위 쿼리는 저장 함수 안에서 실행하는 준비된 문장이다. A03으로 기존 계획을 수정할 때는 수입과 예산 행을 갱신하면서 `version`을 다시 올리지 않는다.

### 조회용 인덱스

| 인덱스 | 대상 컬럼 | 용도 |
|---|---|---|
| `idx_expenses_month_date` | `expenses(month, spent_on DESC, expense_id DESC)` | 일반 지출 최신순 조회 |
| `idx_expenses_month_category` | `expenses(month, category)` | 항목별 지출 합계 및 초과 판정 |
| `idx_events_month_date` | `events(month, event_date, event_id)` | 일정 날짜순 조회 |
| `idx_event_cuts_month_category` | `event_cuts(month, category)` | 월별 항목에 연결된 감액 확인 |

`event_cuts`는 기본 키의 앞 두 열 `(month, event_id)`로 일정별 절감 내역을 조회한다. 같은 열 조합으로 별도 인덱스를 추가할 필요가 없다.

<a id="ddl"></a>
## 13. MySQL 8.4 테이블 생성 SQL

아래 SQL은 개발용 `moneyplan` 스키마에 테이블 12개와 인덱스를 생성하는 예시다. 이미 팀에서 만든 빈 스키마를 쓴다면 첫 두 문장을 생략하고 해당 스키마를 선택한 뒤 `CREATE TABLE`부터 실행한다. 앱의 DB 연결 문자 집합은 `utf8mb4`로 설정한다.

테이블 생성은 12절의 데이터 저장 트랜잭션과 분리한다. MySQL에서 `CREATE TABLE`은 [암시적 커밋](https://dev.mysql.com/doc/refman/8.4/en/implicit-commit.html)을 일으킨다. 테이블 간 키의 타입과 정렬 규칙은 [외래 키 조건](https://dev.mysql.com/doc/refman/8.4/en/create-table-foreign-keys.html)에 맞췄다. 금액과 복구 한도는 [CHECK 제약조건](https://dev.mysql.com/doc/refman/8.4/en/create-table-check-constraints.html)으로 검증한다.

<details>
<summary>MySQL 스키마와 테이블 생성 SQL 펼치기</summary>

```sql
CREATE DATABASE IF NOT EXISTS moneyplan
    CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;
USE moneyplan;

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
```

</details>

### A04 통합 지출 내역 조회 예시

두 `?`에 같은 요청 월을 순서대로 바인딩한다. 예를 들어 2026년 12월이면 두 값 모두 `2026-12`다. 같은 ID는 `kind`로 구분한다. 정산 전 일정은 제외하고, 0원으로 정산한 일정은 포함한다.

```sql
SELECT 'EXPENSE' AS kind, expense_id AS id, spent_on AS `date`,
       amount, category, memo
FROM expenses
WHERE `month` = ?
UNION ALL
SELECT 'EVENT' AS kind, event_id AS id, event_date AS `date`,
       actual_amount AS amount, NULL AS category, title AS memo
FROM events
WHERE `month` = ? AND actual_amount IS NOT NULL
ORDER BY `date` DESC, kind ASC, id DESC;
```

### DB 검수 기준

| 상황 | 기대 결과 |
|---|---|
| 같은 월에 카페 예산을 중복 삽입 | 복합 기본 키가 두 번째 삽입을 거절한다. |
| 12월 일정의 감액 내역을 1월 예산에 연결 | 같은 월을 요구하는 복합 외래 키가 저장을 거절한다. |
| 일정 41번의 실제 지출을 `NULL`에서 0원으로 수정 | A04의 일정 내역이 0건에서 1건이 되고 실제 지출 증가는 0원이다. |
| 2만 원 감액 후 2만 원을 복구하고 1원을 더 복구 | 복구 한도 제약이 추가 갱신을 거절한다. |
| 카페 감액을 적용한 일정을 삭제 | 해당 감액 내역만 함께 삭제되고, 카페 예산과 일반 지출은 유지된다. |
| 정산 트랜잭션 도중 저장 실패 | 월 버전, 일정 정산액, 저축 계획액, 항목 예산이 모두 직전 상태다. |

<a id="finance"></a>
## 14. 월별 수입·고정비·목표·절약과 캘린더 확장 (#58)

모든 경로 앞에 `/api/v1/months/{month}`를 붙인다. 월 계획을 먼저 A03으로 생성한다. 변경 요청은 최신 `X-Plan-Version`을 사용한다. 저장 응답은 `{"version":2,"targetId":7}` 형태다. 생성한 수입·고정비·목표의 실제 ID를 받아 이후 요청에 사용한다. 목표 ID는 월별로 조회하며 `originMonth`와 `goalId` 조합으로 이월 관계를 식별한다. 자동 저축 해제는 대상이 없어 0을 돌려준다.

목록은 `{version, items}`, 단건은 `{version, item}`으로 응답한다. 조회를 나눠서 호출할 때 버전이 다르면 최신 상태를 다시 읽는다. 409 이후 금액을 자동으로 재적용하지 않는다.

### 14.1 수입과 지출 계획

| 메서드 | 경로 | 동작 |
|---|---|---|
| GET | `/finance` | 월 버전, 추가 수입·고정비·기타 목표의 계획액·이번 달 적립액 합계, 전체 목표, 수입, 고정비, 자동 저축 설정과 추천을 조회한다. |
| GET, POST | `/incomes` | 날짜 최신순 목록 조회, 추가 수입 등록 |
| PUT, DELETE | `/incomes/{incomeId}` | 수입 교체 또는 삭제. 기존 목표 연결도 함께 갱신한다. |
| GET | `/records?filter=ALL` | 월 통합 내역. `ALL`, `INCOME`, `EXPENSE`를 지원한다. |
| GET, POST | `/fixed-expenses` | 고정비 목록과 월 환산 금액 조회, 고정비 등록 |
| PUT, DELETE | `/fixed-expenses/{fixedId}` | 고정비 교체 또는 삭제 |

수입은 `PART_TIME`, `ALLOWANCE`, `SECONDHAND`, `SCHOLARSHIP`, `CASHBACK`, `OTHER` 중 하나를 선택한다. 날짜는 경로의 월에 속해야 하고 금액은 양수다. `goalId`를 생략하거나 null로 지정하면 전액을 여유 금액으로 사용한다.

```json
{"date":"2026-12-15","name":"중고거래","category":"SECONDHAND","amount":30000,"goalId":1}
```

기본 월 수입은 날짜가 없으므로 `baseIncome`으로 표시한다. `incomeTotal`은 기본 수입과 추가 수입의 합이며 `expenseTotal`은 일반 지출과 정산된 일정의 합이다. 필터는 날짜 내림차순 `items`에만 적용한다. 항목은 `kind`와 `id`로 구분한다. `EVENT`는 실제 지출이 0원이어도 한 건으로 반환한다.

고정비 분류는 `TELECOM`, `SUBSCRIPTION`, `TRANSPORT`, `HOUSING`, `INSURANCE`, `SCHOOL`, `ETC`다.

```json
{"name":"교통 정기권","category":"TRANSPORT","amount":40000,"cycle":"MONTHLY","payDay":25,"includedInBudget":true}
```

| 주기 | 결제 시점 | monthlyAmount |
|---|---|---|
| WEEKLY | payDay 0~6, 월요일부터 일요일 | 1회 금액 × 4 |
| MONTHLY | payDay 1~31 | 1회 금액 |
| YEARLY | payMonth 1~12, payDay 생략 시 1일 | 1회 금액 ÷ 12의 정수 부분 |

`includedInBudget`의 기본값은 false다. 교통비·구독비가 이미 월 예산에 포함돼 있으면 true로 지정한다. 예산 8만 원에 정기권 4만 원이 포함된 경우 변동 교통비는 4만 원이며 정기권을 포함한 총비용은 8만 원이다. 고정비는 계획액이므로 실제 결제를 자동으로 지출 내역에 생성하지 않는다. 새 계획을 처음 저장할 때 가장 가까운 이전 계획의 고정비를 한 번 복사한다. 아직 계획이 없는 달(`version` 0)에 `GET /fixed-expenses`나 `GET /finance`를 조회하면 그때 복사될 고정비를 `fixedId` 0으로 미리 보여 주며, 조회만으로는 계획이나 고정비를 만들지 않고 버전도 바꾸지 않는다. 앱은 첫 저장 전 여유 금액에서 `includedInBudget`이 false인 항목의 `monthlyAmount` 합계를 빼고, true인 항목은 해당 예산(교통비·구독비)보다 큰 부분만 뺀다. 그러면 저장 전후 여유 금액이 같다. 이미 계획이 있는 달은 그 달에 저장된 고정비만 반환한다. 기존 월의 고정비를 수정해도 이미 생성한 다른 월의 고정비는 바뀌지 않는다.

### 14.2 목표와 적립

| 메서드 | 경로 | 동작 |
|---|---|---|
| GET, POST | `/goals` | 대표 목표부터 목록 조회, 목표 생성과 최초 배분 |
| GET, PUT, DELETE | `/goals/{goalId}` | 상세 조회, 정보 변경, 목표 삭제 |
| PUT | `/goals/{goalId}/primary` | 본문 없이 대표 목표 지정 |
| GET | `/goals/{goalId}/history` | 적립 출처와 금액을 날짜순으로 조회 |
| POST | `/goals/{goalId}/deposits` | 여유 금액·월 저축 계획액·카테고리 절감액을 적립 |
| GET | `/savings/tips` | 적용할 수 있는 절약 방안과 권장 금액, 최대 감액 한도 |
| POST | `/goals/{goalId}/tips` | 추천 목록에서 선택한 항목을 목표에 적용 |
| GET | `/savings/comparison` | 항목별 지난달 지출, 변동 예산, 실지출, 잔액, 예상 지출과 증감, 사용률 |

목표 분류는 `TRAVEL`, `ELECTRONICS`, `EMERGENCY`, `EDUCATION`, `SHOPPING`, `OTHER`다. 첫 목표가 대표로 지정된다. A01과 A03의 `goal` 및 정산 시 저축 계획 변경은 대표 목표만 대상으로 한다. 기한이 없는 목표는 `daysLeft`와 `requiredMonthlySaving`이 null이다. 기한이 있으면 오늘부터 목표 월까지 양 끝 월을 포함해 남은 금액을 월수로 나누고 올림한다. 이미 기한이 지났다면 한 달로 계산한다.

```json
{"name":"노트북","category":"ELECTRONICS","targetDate":null,"targetAmount":1000000,
 "savedAmount":0,"monthlySaving":20000,"fromSpare":15000,
 "cuts":[{"category":"FOOD","amount":10000},{"category":"CAFE","amount":5000}]}
```

- 생성 시 `savedAmount`는 기존 저축액이다. 수정 시 조회한 현재 잔액을 전달하거나 생략한다. 이번 달 적립분보다 작게 수정할 수 없다. `monthlySaving`은 아직 실행하지 않은 저축 계획액이다.
- `/deposits`에는 `fromSpare`, `fromPlanned`, `cuts` 중 하나 이상을 보낸다. `fromPlanned`는 현재 저축액을 늘리고 남은 월 저축 계획액을 같은 만큼 줄인다. 여유 금액과 예상 달성률은 유지된다.
- `/tips`에는 예를 들어 `{"cuts":[{"category":"CAFE","amount":10000,"tipId":"CUT_CAFE"}]}`를 보낸다. 서버는 현재 추천 목록의 코드·항목·금액을 다시 검증한다. 같은 월의 동일 추천은 한 번만 적용한다. 직접 감액도 `REDUCE`의 미사용 금액만 허용한다.
- 적립 출처는 `INCOME`, `SPARE`, `PLANNED`, `CUT`, `TIP`, `AUTO`, `ADJUSTMENT`다. 목표에 연결한 수입은 수입 원본을 기준으로 집계한다. 삭제 시 적립 이력 또는 자동 저축 설정이 연결돼 있으면 409로 보호한다. 대표 목표가 삭제되면 남은 목표 중 먼저 만든 목표가 대표가 된다.
- 지난달 기준은 계획의 `last`다. 이번 달 예상액은 현재 지출을 경과 일수로 나눈 뒤 월 일수를 곱한 값의 정수 부분이다. 지난 월은 실지출을 사용하고 미래 월은 예산과 실지출 중 큰 값을 사용한다. 예산이 0이면 사용률은 null이다.

### 14.3 초과분 분할 배분과 자동 저축

B02는 기존 `optionCode` 하나 또는 아래 `allocations`를 받는다. 같은 자금을 중복 지정할 수 없다. 금액 합은 초과액 이상이어야 한다. 초과액보다 크면 15.4절의 `leftover`를 함께 보낸다. `USE_AVAILABLE`을 포함할 때 실제 감액 후에도 부족액이 남으면 거절한다. 선택지의 `totalCutAmount`는 음수인 `budgetDelta`의 절댓값 합계다.

```json
{"category":"CAFE","allocations":[{"optionCode":"CUT_FOOD","amount":10000},{"optionCode":"CUT_SHOPPING","amount":10000}]}
```

| 메서드 | 경로 | 동작 |
|---|---|---|
| GET | `/auto-saving` | 활성화 여부, 대상 목표, 처리일과 처리액 조회 |
| PUT | `/auto-saving` | `{"enabled":true,"goalId":1}`로 설정, `{"enabled":false}`로 해제 |
| POST | `/auto-saving/execute` | 지난달까지의 특정 월을 본문 없이 수동 처리 |

한국 시간 매시 5분에 종료된 월 중 미처리 설정만 조회한다. 자동 실행은 서버 설정 `moneyplan.auto-saving.scheduler=false`로 끌 수 있다. 잔액이 양수일 때만 앱 내부에 적립하고, 0원이나 적자도 처리 완료로 기록한다. 완료 후 같은 월의 최신 버전으로 다시 실행하면 버전·적립액이 유지된다. 처리한 설정은 변경할 수 없다.

### 14.4 캘린더와 카테고리 대응

| 앱 | 일반 지출·예산 | 일정 분류 |
|---|---|---|
| food | FOOD | FOOD |
| social | SOCIAL | SOCIAL |
| subscription | SUBSCRIPTION | 해당 없음 |
| transport | TRANSIT | 해당 없음 |
| shopping | SHOPPING | SHOPPING |
| essentials | DAILY | 해당 없음 |
| hobby | HOBBY | HOBBY |
| 카페 | CAFE | 해당 없음 |
| 기타 일정 | 해당 없음 | OTHER |

B03 생성·수정, B04, B05는 선택 필드 `category`, `startTime`(한국 시간 HH:mm), `googleEventId`를 받는다. 수정 시 생략하면 기존 값을 유지하고 시간에 null을 보내면 종일 일정으로 바뀐다. A08은 이 값을 반환한다. A04의 정산 행은 기존 `category: null`을 유지하고 `eventCategory`, `startTime`을 별도로 제공한다.

`GET /calendar/google`은 [Google Calendar 일정 목록 API](https://developers.google.com/workspace/calendar/api/v3/reference/events/list)를 사용한다. HTTPS 환경에서 앱이 읽기 동의를 받은 단기 OAuth 액세스 토큰을 Authorization Bearer 헤더로 전달한다. 기본 캘린더에서 해당 월에 시작하는 후보를 조회한다. `nextPageToken`이 있으면 다음 요청의 `pageToken`으로 전달한다. `alreadyImported`가 false인 후보를 선택한 다음 예상 금액을 선택적으로 입력해 B03과 B04로 저장한다. 동일 월·외부 ID의 중복 저장은 409다. 인증 오류는 401, 권한 오류는 403, 외부 조회 실패는 502다.

### 14.5 확장 테이블과 이전 절차

| 테이블 | 키 및 핵심 열 | 저장 규칙 |
|---|---|---|
| goal_accounts | PK (month, goal_id), origin_month, main_slot, category, name, target_date, target_amount, opening_saved, monthly_saving | 월별 main_slot 1은 한 행만 허용한다. 다른 행은 null이다. |
| additional_incomes | PK income_id, month, received_on, name, category, amount, goal_id | 목표는 선택 항목이며 같은 월만 연결한다. |
| goal_deposits | PK deposit_id, month, goal_id, source, category, amount, deposited_on, tip_id | (month, tip_id)는 중복될 수 없다. |
| fixed_expenses | PK fixed_id, month, name, category, amount, cycle, pay_day, pay_month, included_in_budget | 환산액은 조회 시 계산한다. |
| automatic_savings | PK month, goal_id, processed_on, amount | 한 달에 대상 하나만 설정한다. |
| event_details | PK (month, event_id), category, start_time, google_event_id | 일정 삭제 시 함께 삭제한다. |

전체 열 타입과 제약은 [실행 스키마](../src/main/resources/schema.sql)를 따른다. 기존 여섯 테이블이 있는 DB에도 같은 스키마를 적용한다. 첫 월 변경 전에는 기존 단일 목표를 그대로 읽는다. 첫 변경 시 월 버전을 잠근 트랜잭션에서 기존 목표를 대표 목표로 옮긴다. 저장에 실패하면 기존 행과 버전이 유지된다. 이전 후 구버전 서버는 새 목표를 읽을 수 없으므로 두 서버 버전의 동시 쓰기를 피한다.

<a id="extended"></a>
## 15. 예산·일정·목표 연동 규칙 (#58)

### 15.1 카페비와 약속비

`FOOD`, `TRANSIT`, `SUBSCRIPTION`, `SHOPPING`, `DAILY`, `HOBBY`는 공통이다. `CAFE`와 `SOCIAL`은 하나 이상을 선택한다. A03의 `last`, `priority`, `budget`에는 동일한 항목을 넣는다. B01도 `last`와 `priority`의 항목이 같아야 한다.

- A02는 기존 카페비 예시를 유지한다. 앱에서 약속비를 쓰려면 세 객체에 `SOCIAL`을 넣는다.
- 생략한 선택 항목의 기존 예산은 지출·절감 기록·연결된 일정이 없으면 계획 교체 시 제거한다. 연결된 항목을 빼면 `422 INVALID_FIELD`와 `budget.CAFE` 또는 `budget.SOCIAL`을 반환한다.
- 기존 계획에 없는 선택 항목에 처음 일반 지출을 기록하면 지난달 지출 0원, 예산 0원, 우선순위 `KEEP`으로 추가한다. 지출은 저장하고 초과 경고를 반환한다.

### 15.2 예상액이 없는 일정

| 요청 | B03, B04, B05 동작 |
|---|---|
| 등록 시 `expectedAmount` 생략 또는 null | 예상 미입력. `NONE`으로 등록하며 예산을 예약하지 않는다. |
| 수정 시 생략 | 기존 예상액을 유지한다. |
| 수정 시 null | 미정산 일정의 예상액을 지운다. |
| 0원 | 예상액을 0원으로 확정한다. 실제액과 비교할 수 있다. |

예상액을 비워도 B07과 B08에서 정산할 수 있다. 이때 B07의 `status`는 `UNESTIMATED`이며 `expectedAmount`와 `difference`는 null이다. 정산 후 A08의 상태는 `SETTLED`다. 정산된 예상액은 null인 경우에도 변경할 수 없다.

### 15.3 일정의 예산 점검과 정산

B03에 아래와 같이 요청한다. 해당 월 약속비 잔액은 60,000원, 월 여유 금액은 100,000원으로 가정한다.

```json
{"action":"CREATE","title":"동아리 모임","date":"2026-12-24","category":"SOCIAL","expectedAmount":85000}
```

응답 중 금액을 판단하는 필드만 발췌했다.

```json
{
  "status":"OVER_BUDGET",
  "availableBeforeAdjustment":75000,
  "shortfall":25000,
  "categoryImpact":{
    "category":"SOCIAL","remainingBefore":60000,"remainingAfter":-25000,
    "categoryShortfall":25000,"monthlyShortfall":0
  }
}
```

- 수정할 때는 원래 일정을 뺀 뒤 항목 잔액을 계산한다. `categoryShortfall`은 이번 일정으로 늘어난 부족액만 계산한다. 월 부족액과 겹치면 큰 쪽만 사용한다.
- `USE_AVAILABLE`을 선택하면 약속비를 25,000원 늘리고 월 여유 금액은 75,000원이 된다. 식비에서 줄일 수 있다면 `CUT_FOOD`로 25,000원을 옮겨 월 여유 금액을 100,000원으로 유지할 수 있다.
- 일정 분류에 맞는 예산이 없거나 `OTHER`인 경우 월 여유 금액만 확인한다. 이때와 삭제 미리보기에는 `categoryImpact`를 생략한다.
- 약속비 예산에는 "미정" 상태가 없다(#60). `SOCIAL`을 계획에 넣지 않으면 약속 봉투가 없는 것이므로 위처럼 월 여유 금액만 확인한다. `SOCIAL` 0원은 사용자가 정한 "약속에 쓰지 않음"이다. 앱은 약속에 쓸 금액을 넣고, 쓰지 않을 때만 0원을 보낸다.
- 예시 계획(여유 금액 100,000원)에서 120,000원 약속을 미리 보면 다음과 같다.

| 약속비 예산 | `shortfall` | `categoryImpact` | 대표 조정안 |
|---|---|---|---|
| 없음 | 20,000 | 생략 | `CUT_FOOD`, `CUT_SHOPPING`, `CUT_CAFE` "카페 방문 4회 줄이기", `LOWER_EXPECTED` "약속 예산을 10만 원으로 조정" |
| 0원 | 120,000 | `categoryShortfall` 120,000, `monthlyShortfall` 20,000 | `LOWER_EXPECTED` "약속 예산을 0원으로 조정". 카페 감액안은 120,000원을 메울 수 없어 나오지 않는다. |
| 60,000원, 약속 60,000원 | 0 | `remainingAfter` 0 | 없음(`WITHIN_BUDGET`) |
- 미정산 금액은 홈의 `reserved`에 포함한다. 정산하면 예약을 해제하고 실제액만 `spent`에 반영한다. B07에서 추가 저축이나 다른 항목 증액을 선택하면 필요에 따라 기존 항목의 예약에서 풀린 금액도 함께 옮긴다. B08 재정산은 직전 실제액을 교체한다.

### 15.4 예산 조정 후 남은 절감액

카페비 초과액 18,000원을 식비와 쇼핑에서 총 32,000원 줄여 해결하고 나머지 14,000원을 목표에 적립하는 B02 요청이다.

```json
{
  "category":"CAFE",
  "allocations":[{"optionCode":"CUT_FOOD","amount":24000},{"optionCode":"CUT_SHOPPING","amount":8000}],
  "leftover":{"type":"GOAL","goalId":1}
}
```

서버가 `recoveredAmount` 18,000원, `leftoverAmount` 14,000원을 계산해 버전과 사용처를 함께 반환한다. 목표 적립 이력의 출처는 `ADJUSTMENT`다.

| 잔액 사용처 | leftover |
|---|---|
| 목표 적립 | `{"type":"GOAL","goalId":1}` |
| 예산 증액 | `{"type":"CATEGORY","category":"HOBBY"}` |
| 여유 금액 유지 | `{"type":"AVAILABLE"}` |

총액이 초과액과 같으면 `leftover`를 생략한다. 남는 금액을 만들 때 `USE_AVAILABLE`을 섞거나 줄인 항목에 다시 배분할 수 없다. 잔액 사용처가 잘못되면 감액·증액·적립과 버전 변경을 모두 취소한다.

### 15.5 여러 달에 걸친 저축 목표

- A03 최초 저장 시 가장 가까운 이전 계획의 모든 목표와 실제 잔액을 이어받는다. 이전 달의 미실행 저축 계획액은 이월하지 않는다. 대표 목표의 이름과 목표일이 같으면 요청의 이번 달 계획액과 목표 금액을 적용하고 기존 실제 잔액을 유지한다. 다른 목표를 보내면 새 대표 목표로 생성한다.
- `goal: null`로 새 계획을 저장하면 이월한 대표 목표를 유지한다. 같은 월 계획을 다시 저장할 때도 이월 목표는 유지한다. 삭제는 해당 월의 목표 삭제 API를 사용한다.
- 목표 조회에서 `originMonth`는 최초 월, `savedAmount`는 누적 잔액, `deposited`는 조회한 달의 실제 적립액이다. 여유 금액에는 이번 달 적립액만 반영한다. `GET /goals/{goalId}/history`는 최초 월부터 조회 월까지 연결된 적립 기록을 최신순으로 반환한다.
- 예를 들어 11월에 10만 원, 12월에 15만 원, 다음 해 1월에 20만 원을 적립하면 1월 누적액은 45만 원이다. 목표액 50만 원의 달성률은 90%다. 12월 이력에는 1월 적립이 보이지 않는다.
- 과거 월의 수입 정정이나 월말 자동 저축으로 잔액이 바뀌면 연결된 후속 월의 시작 잔액과 버전도 한 번씩 변경한다. 이월 잔액은 출처가 되는 달에서 정정한다. 이미 별개로 저장된 월의 목표를 이름만 보고 자동으로 합치지 않는다.
- 13절 SQL은 기존 DB의 카테고리 제약, 예상액 null 허용 및 목표의 `origin_month` 열과 인덱스를 필요한 경우에만 변경한다. 기존 독립 목표의 `origin_month`가 null이면 해당 행의 월을 사용한다.
