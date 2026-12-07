# streaming — regression-log

실제로 실행한 테스트 결과만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 실행 기록

| 일시 (KST) | 명령 | 결과 | 비고 |
| --- | --- | --- | --- |
| 2026-12-07 | (#100 ST-W07) `./gradlew :modules:streaming:test --tests '*StreamSessionTest'` (RED) | 컴파일 실패(의도). 13 오류 | `StreamSessionStatus`·`StreamSession` 등 구현 클래스 없음 |
| 2026-12-07 | 같은 명령 (GREEN) | 성공(exit 0). 43건 통과 | ST-T035, ST-T036 만료 경계 |
| 2026-12-07 | `./gradlew :modules:streaming:test --tests '*.out.*'` (영속성 RED, 마이그레이션 없음) | 31건 중 31 실패(의도) | 컨텍스트 실패 `Schema validation: missing table [stream_sessions]` |
| 2026-12-07 | 같은 명령 (마이그레이션 추가 뒤) | 31건 중 31 실패 | `wrong column type ... credential_hash; found bpchar, expecting varchar(64)` → 열을 `VARCHAR(64)`로 수정(길이는 형식 CHECK가 강제) |
| 2026-12-07 | 같은 명령 (수정 뒤) | 성공(exit 0). 31건 통과(스키마 27, Adapter 4) | ST-T003·ST-T005 ST-W07 몫, ST-T035 DB 불변식. Testcontainers `postgres:17-alpine` |
| 2026-12-07 | `./gradlew :modules:streaming:test --tests '*StreamSessionServiceIntegrationTest'` (RED) | 컴파일 실패(의도) | `StreamSessionService`·`StreamSessionOpenResult` 없음 |
| 2026-12-07 | 같은 명령 (GREEN) | 성공(exit 0). 12건 통과 | ST-T036(대체 CLOSED·FAILED, UPDATE→INSERT 순서, IN_USE, INSERT 실패 롤백, 트랜잭션 안 호출 거부, 동시 생성 CONFLICT, CONNECTING 커밋 먼저일 때 대체 CONFLICT(행 잠금 대기), 대체 커밋 뒤 낡은 사본의 CONNECTING 저장 낙관적 잠금 실패(순차)), ST-T005. 한계: `open()`끼리의 직접 경쟁은 재현하지 않았다(판정 경로인 부분 UNIQUE 위반·version 충돌은 각각 검증, 고른 순서만 증명) |
| 2026-12-07 | 같은 명령, 임시 변이 2종(원본 복원·`cmp` 일치 확인) | ① 닫기 즉시 flush 제거: 12건 중 3 실패 ② 모든 제약 위반을 CONFLICT로 변환: 12건 중 1 실패 | 테스트가 UPDATE→INSERT 순서와 예상된 경쟁만 변환함을 잡는지 확인 |
| 2026-12-07 | `./gradlew :modules:streaming:test :app:test --tests '*ModuleBoundaryTest' --tests '*LiveStreamingApplicationTests'` | 성공(exit 0). streaming 86건(단위 43, 스키마 27, Adapter 4, 서비스 12), app 16건(모듈 경계 13, 기동 3) | App 기동 Flyway에 `V20261207_1` 포함. 경고는 기존 member deprecation·swagger enum(이번 변경 무관) |
| 2026-12-07 | `./gradlew :modules:streaming:test --tests '*StreamSessionServiceIntegrationTest'` (S6 지적 1 반영: 롤백 테스트에 UPDATE→INSERT 실행 순서 단언 추가) | 성공(exit 0). 12건 통과 | |
| 2026-12-07 | 같은 명령, 임시 변이 ① 닫기 즉시 flush 제거(원본 복원·`cmp` 일치 확인) | 12건 중 4 실패(반영 전 3) | 롤백 테스트도 이제 이 회귀를 잡는다 |
| 2026-12-07 | `./gradlew :modules:streaming:test :app:test --tests '*ModuleBoundaryTest' --tests '*LiveStreamingApplicationTests' --rerun` (S6 반영 뒤 S5 재검증) | 성공(exit 0). streaming 86건, app 16건 통과(실패·오류 0) | S10 보안 리뷰 지적 0건 |
| 2026-12-07 | `./gradlew :app:build` (Commit 직전) | 성공(exit 0). app 테스트 447건 통과(44클래스, 실패·오류·건너뜀 0) | |
| 2026-12-07 | `./gradlew :modules:streaming:test --tests '*StreamSessionRepositoryAdapterTest'` (경쟁 판정 out 이동, RED) | 컴파일 실패(의도) | `StreamSessionConflictException` 없음 |
| 2026-12-07 | `./gradlew :modules:streaming:test --tests '*StreamSessionRepositoryAdapterTest' --tests '*StreamSessionServiceIntegrationTest'` (GREEN) | 성공(exit 0). Adapter 7건, 서비스 12건 통과 | ST-T036 경쟁 판정: 낙관적 잠금·유효 세션 중복은 포트 충돌, 해시 중복은 `DataIntegrityViolationException` 유지 |
| 2026-12-07 | 같은 명령, 임시 변이 3종(원본 복원·`cmp` 일치 확인) | ① Adapter가 모든 제약 위반을 포트 충돌로 변환: 19건 중 2 실패 ② 낙관적 잠금 미변환: 19건 중 2 실패 ③ 닫기 즉시 flush 제거: 19건 중 4 실패 | |
| 2026-12-07 | `./gradlew :modules:streaming:test :app:test --tests '*ModuleBoundaryTest' --tests '*LiveStreamingApplicationTests' --rerun` | 성공(exit 0). streaming 89건, app 16건 통과(실패·오류 0) | app·domain 계층에 `org.hibernate` import 0 |
| 2026-12-07 | `./gradlew :app:build` (Commit 직전, 경쟁 판정 이동 뒤) | 성공(exit 0). app 테스트 447건 통과(44클래스, 실패·오류·건너뜀 0) | |
| 2026-12-07 | `./gradlew :modules:streaming:test --rerun` (CodeRabbit R1: close 시작 시각 경계 테스트 2건 추가) | 성공(exit 0). 91건 통과(실패·오류 0, `StreamSessionTest` 45건) | ST-T035 종료 시각 경계(시작 −1µs 거부·필드 불변, 같은 시각 허용). 운영 코드 변경 없음 |
