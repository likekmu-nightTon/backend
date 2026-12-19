# MoneyPlan backend

12-hour hackathon backend for a budgeting app for university students. React Native app calls this API.

## Stack
- Spring Boot 4.2.1, Java 21, Gradle (Groovy). Windows: run `gradlew.bat`.
- MySQL 8.0 (each developer uses a local MySQL). Credentials come from env vars `DB_USERNAME`, `DB_PASSWORD`.
- Schema lives in `src/main/resources/schema.sql` (spec section 13, `CREATE TABLE IF NOT EXISTS`). `spring.jpa.hibernate.ddl-auto=none`. Change the schema only by editing schema.sql.

## Specs (source of truth)
- `docs/api-spec.md`: API spec v1.2. Paths, JSON field names, option codes, error codes, test cases T01-T14.
- `docs/feature-spec.pdf`: feature spec H01-H06 with demo numbers.
- Follow the spec exactly. Do not rename fields, paths or codes. If the spec seems wrong or unclear, stop and ask instead of guessing.

## Ownership
- A part (Esc-04): A01-A08, `loadMonth` / `saveMonth`, version check, common error response, schema. DB access via JdbcTemplate.
- B part (kitae13): B01-B08, `calculate` / `simulate`, budget options.
- Do not modify the other part's code without asking. Shared contracts: the month snapshot object and the four functions in spec section 1.

## Rules
- All base paths start with `/api/v1/months/{month}`.
- Money is `long` in won. No floating point for money. Rates rounded to one decimal place.
- Every save request and the B03/B07 previews read the `X-Plan-Version` header. Saves go through `saveMonth` in one transaction with the conditional version update (spec section 12).
- Errors always return `{code, message, field}` with the HTTP status and code from spec section 8.
- Dates use Asia/Seoul.
- Write JUnit tests that reproduce the spec test cases (T01-T14) for the code you touch, and run `gradlew.bat test` before committing.

## Git
- One issue = one branch = one PR. Branch from the issue page, e.g. `10-setup-db`.
- Commit message: `feat: <what> (#<issue>)`. PR body includes `Closes #<issue>`.
- Never commit passwords or `.env` files.
