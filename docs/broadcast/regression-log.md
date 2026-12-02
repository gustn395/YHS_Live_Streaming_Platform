# broadcast — regression-log

실제로 실행한 테스트 결과만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 실행 기록

| 일시 (KST) | 명령 | 결과 | 비고 |
| --- | --- | --- | --- |
| 2026-12-01 | (#56 BC-W01) `.\gradlew.bat :modules:broadcast:test --tests "*BroadcastTest*"` (RED, 컴파일용 빈 골격) | 23건 중 23 실패(의도) | 전이 결과 null, 마감 null, 유예 상수 0초 |
| 2026-12-01 | `.\gradlew.bat :modules:broadcast:test --tests "*BroadcastTest*"` (GREEN) | 성공(exit 0). 23건 통과 | BC-T036 |
| 2026-12-01 | `.\gradlew.bat :modules:broadcast:test --tests "*StreamPathIdGeneratorTest*"` (RED → GREEN) | 2건 실패(빈 문자열, 의도) → 2건 통과 | BC-T036 |
| 2026-12-01 | `.\gradlew.bat :modules:broadcast:test` (영속성 RED, 마이그레이션 없음) | 63건 중 38 실패(의도) | 컨텍스트 실패 `Schema validation: missing table [broadcasts]` |
| 2026-12-01 | `.\gradlew.bat :modules:broadcast:test` (마이그레이션 추가 뒤) | 성공(exit 0). 63건 통과 | BC-T036~T039 |
| 2026-12-01 | `.\gradlew.bat :modules:broadcast:test --rerun` (S5) | 성공(exit 0). 63건 통과(단위 25, 영속성 38) | Testcontainers `postgres:17-alpine` |
| 2026-12-01 | `.\gradlew.bat :modules:broadcast:test --tests "*BroadcastTest*" --tests "*BroadcastRepositoryAdapterTest*"` (S6 지적 회귀 테스트, 수정 전 RED) | 31건 중 3 실패(의도) | `InvalidTime`: null 시각·시작보다 이른 중단·이른 종료가 예외 없이 처리됨. 근본 원인 `StaleObjectStateException` 확인은 기존 동작이라 통과 |
| 2026-12-01 | 같은 명령 (S6 반영 후) | 성공(exit 0). 31건 통과 | |
| 2026-12-01 | `.\gradlew.bat :modules:broadcast:test --rerun` (S5 재검증) | 성공(exit 0). 67건 통과(단위 29, 영속성 38) | |
| 2026-12-01 | `.\gradlew.bat :app:build` (Commit 직전) | 성공(exit 0). app 테스트 218건 통과(Flyway에 broadcast 마이그레이션 포함 기동), WAR 2개 | |
| 2026-12-01 | `.\gradlew.bat :modules:broadcast:test --tests "*BroadcastTest*"` (CodeRabbit PR 지적 회귀 테스트, 수정 전 RED) | 31건 중 2 실패(의도) | 중단 시각보다 이른 재연결·재중단이 예외 없이 처리됨. 정상 재연결·재중단 2건은 통과 |
| 2026-12-01 | `.\gradlew.bat :modules:broadcast:test --rerun` (S5, 반영 후) | 성공(exit 0). 71건 통과 | |
| 2026-12-01 | `.\gradlew.bat :app:build` (Commit 직전) | 성공(exit 0). app 테스트 218건 통과 | |
| 2026-12-02 | (#64 BC-W02) `.\gradlew.bat :modules:broadcast:test` (RED, Docker 미기동) | DTO 25건 실패(의도, 빈 record). 영속성 3클래스 initializationError | Testcontainers가 Docker에 연결하지 못함(환경). Docker 기동 뒤 다시 실행 |
| 2026-12-02 | `.\gradlew.bat :modules:broadcast:test --tests "*BroadcastCreateRequestTest"` (GREEN) | 성공(exit 0). 26건 통과 | BC-T003 |
| 2026-12-02 | `.\gradlew.bat :modules:broadcast:test` (영속성 RED, 빈 조회 메서드) | 99건 중 2 실패(의도) | `findActiveById`·`findActiveByOwner` 빈 결과 |
| 2026-12-02 | `.\gradlew.bat :app:test --tests "com.yhs.livestreaming.broadcast.*"` (RED, 엔드포인트 없음) | 19건 중 16 실패(의도) | 통과 3건은 기존 보안 기본값(비로그인 401·CSRF 없음 403·공개 경로 경계) |
| 2026-12-02 | `.\gradlew.bat :modules:broadcast:test` (GREEN) | 성공(exit 0). 99건 통과 | BC-T003·BC-T004·BC-T005 영속성, 기존 BC-T036~T039 |
| 2026-12-02 | `.\gradlew.bat :app:test --tests "com.yhs.livestreaming.broadcast.*"` (GREEN) | 성공(exit 0). 19건 통과(API 15, OpenAPI 4) | BC-T001~T005·T031·T032(이번 3개)·T040 |
| 2026-12-02 | `.\gradlew.bat :app:test --tests "com.yhs.livestreaming.security.*" --tests "com.yhs.livestreaming.architecture.*" --tests "com.yhs.livestreaming.openapi.*" --tests "*MemberOpenApiIntegrationTest" --tests "*AuthOpenApiIntegrationTest"` (회귀) | 성공(exit 0). 50건 통과 | 보안 체인·CSRF·Access 쿠키·모듈 경계·OpenAPI |
| 2026-12-02 | `.\gradlew.bat :modules:broadcast:test --rerun`, `.\gradlew.bat :app:test --tests "com.yhs.livestreaming.broadcast.*" --rerun` (S5) | 성공(exit 0). 99건·19건 통과 | |
| 2026-12-02 | 같은 두 명령 `--rerun` (S6 반영 뒤 S5: 로그 단언 강화·변수 이름) | 성공(exit 0). 99건·19건 통과 | ERROR 로그 줄과 `broadcastId=<숫자>, ownerId=987654`를 테스트 출력에서 확인 |
| 2026-12-02 | `.\gradlew.bat :modules:broadcast:test --rerun :app:build` (S10 뒤 S5, Commit 직전 App build, clean 없음) | 성공(exit 0). 모듈 99건, app 246건 통과(실패·건너뜀 0) | app 전체 테스트 포함 |
| 2026-12-02 | `.\gradlew.bat :app:test --tests "com.yhs.livestreaming.broadcast.BroadcastOpenApiIntegrationTest"` (CodeRabbit R1 Swagger 설명 수정 뒤) | 성공(exit 0). 4건 통과 | 컴파일·OpenAPI 생성 확인. R2는 문서만 |
| 2026-12-02 | `.\gradlew.bat :app:build` (CodeRabbit R1·R2 반영 뒤 S5, Commit 직전, clean 없음) | 성공(exit 0). app 246건 통과(실패 0) | |
