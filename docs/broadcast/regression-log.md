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
