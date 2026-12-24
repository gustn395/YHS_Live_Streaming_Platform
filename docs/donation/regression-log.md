# donation — regression-log

실제로 실행한 테스트 결과만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 실행 기록

합격 기준별 실행 여부는 [test-spec.md](test-spec.md) 2장 집계다.

| 일시 (KST) | 명령 | 결과 | 비고 |
| --- | --- | --- | --- |
| 2026-12-19 22:45 | (#213 DN-W00) 문서 검증 스크립트(스크래치패드, 저장소에 넣지 않음): 변경 파일 상대 링크·앵커, docs 전체 DN·FE·G ID 정의 중복, D-01~D-12·DON-01~20·10장 완료 기준 추적, 정의 없는 DN·G-D024·FE-D197·FE-T115~118 참조, 추가된 줄의 비밀 패턴 | 이번 변경분 문제 0. 변경 md 23개, 링크 1,204개 중 깨진 링크·앵커 0, DN-D 16·DN-U 9·DN-T 38·DN-W 10·FE-T 4, 추적 누락 0, 비밀 패턴 0. 스크립트 종료 코드는 1(기존 ID 중복 4건 FE-D022·FE-D093·FE-T080·FE-D118과 기존 FE-D039 행의 패턴 일치, 이번에 바꾸지 않은 줄) | FE-D·FE-T 최대 번호 FE-D197·FE-T118 |
| 2026-12-19 22:45 | (#213 DN-W00) `python -I .claude/harness/tools/docs_lint.py` | 실패(exit 1, 오류 303). HEAD 기준 사본 비교: 새 오류 12건은 기존과 같은 유형뿐(도구가 `FE-` 접두어를 모름 11건, 이번에 G-D019 ID 칸을 `G-D019 (보완 → G-D024)`로 바꿔 생긴 정의 인식 1건. 같은 표기의 G-D006 등 선례가 있고 같은 유형이 HEAD에 각각 231건·10건 이상 있음). links 오류 0 | 하네스 도구는 Workflow 필수 절차가 아님 |
| 2026-12-19 22:52 | (#213 DN-W00, S6 리뷰 반영 뒤) 같은 문서 검증 스크립트·docs_lint 재실행 | 검증 스크립트: 이번 변경분 문제 0(링크 1,205개 중 깨진 링크·앵커 0, DN-D 16·DN-U 9·DN-T 38). docs_lint: files·sections·links·markers 오류 0, ids는 HEAD 대비 FE 접두어 유형과 G-D019 표기 1건만 늘어남 | 문서 외 변경 없음 확인 |
| 2026-12-19 22:55 | (#213 DN-W00, Commit 직전) `backend`에서 `.\gradlew.bat :app:build` | **미실행**(시작 뒤 중단) | 문서만 바뀌어 빌드가 이번 변경을 검증하지 않으므로 사용자 승인으로 이번 Commit에서 건너뜀 |
| 2026-12-19 23:25 | (#213 CodeRabbit·S6 반영 뒤) 같은 문서 검증 스크립트·docs_lint 재실행, HEAD 기준 사본과 오류 비교 | 검증 스크립트: 이번 변경분 문제 0(링크 1,211개, 추적 누락 0). docs_lint: 실패(exit 1, 오류 311). links·markers 오류 0. HEAD 대비 새 오류 20건은 모두 "알 수 없는 접두어"(도구가 FE 접두어를 모름) 유형으로, 이 Issue가 더한 FE 결정·화면 합격 기준 링크와 위 22:45 행의 ID 기록에서 나온다. 같은 유형이 HEAD에 231건 있다. 그 밖의 새 오류 0(G-D019 정의 인식 오류는 ID 칸 수정으로 해결). 기존 오류(같은 유형의 G-D006 ID 칸 표기 1건, migration 2건 등)는 이번 범위 밖이라 고치지 않음 | Issue 완료 기준 "docs_lint 통과" 예외 승인 요청 대상 |
| 2026-12-24 17:20~17:42 | (#242 DN-W03) 구현 전 실패 확인(RED): `:modules:donation:test`(도메인, 저장소·Redis·설정, 서비스), `:app:test --tests 'com.yhs.livestreaming.donation.*'` | 의도한 실패. 도메인 60건 중 48건, 서비스 40건 중 40건, app 78건 중 71건(엔드포인트 없음). app의 동시성 6건은 앞서 구현한 서비스로 처음부터 통과 | 저장소·Redis·설정은 구현이 없어 실패한 것만 확인하고 건수는 세지 않음 |
| 2026-12-24 17:46 | (#242 DN-W03) `:app:test --tests 'com.yhs.livestreaming.donation.*' --tests '*ModuleBoundaryTest'` | 실패 1건(102건 중). `persistencePortPredicateFindsExactlyTheDatabasePorts`: 고정 목록에 새 DB Port `DonationOrderRepository`가 없음 | 목록에 더하고 donation 공개 API 경계 규칙을 추가함. 17:49 재실행 104건 통과 |
| 2026-12-24 18:05 | (#242 DN-W03) `:modules:donation:test`, `:app:test --tests 'com.yhs.livestreaming.donation.*' --tests '*ModuleBoundaryTest' --tests '*OpenApi*'` | 성공. 모듈 8개 클래스 154건, app 15개 클래스 151건, 실패·건너뜀 0 | Testcontainers PostgreSQL 17·Redis 7.4. DN-T001~T007·T039~T042, T029·T032·T034 일부. 스냅샷은 `:app:openApiSnapshot`으로 갱신(기존 항목 변경 0) |
| 2026-12-24 18:07 | (#242 DN-W03) `frontend`에서 `npm run api:generate`, `npx vitest run scripts/generateApiTypes.test.ts`, `npm run typecheck`, `npm run lint`(17:52 이후) | 성공. 4건 통과, 타입·lint 오류 0 | 생성 타입만 바뀜(추가만). FE 전체 테스트·E2E는 미실행 |
| 2026-12-24 18:15~18:25 | (#242 DN-W03, S6 반영) `:app:test --tests '*DonationOrderApiIntegrationTest'`로 결함 재현 뒤 수정하고, 18:05 행의 모듈·app 범위를 `cleanTest` 뒤 다시 실행 | 재현: 72건 중 3건 실패(숫자·불리언 `message`가 문자열로 저장됨). 수정 뒤 성공: 모듈 8개 클래스 154건, app 15개 클래스 156건, 실패·건너뜀 0 | `message`는 JSON 문자열과 null만 받는다 |
| 2026-12-24 18:35~18:53 | (#242 DN-W03, Commit 직전) `backend`에서 `./gradlew :app:build`. app 테스트 힙은 1,536MB(저장소 밖 init script, DN-W02가 `backend/app/build.gradle.kts`에 넣는 값과 같음) | 성공(17분 59초). app 146개 클래스 1,474건, 실패·건너뜀 0 | 이 뒤 바뀐 파일은 이 기록뿐이다. clean·전체 build와 다른 모듈의 테스트는 미실행 |
| 2026-12-24 19:41~19:43 | (#242 DN-W03, PR #244 리뷰) `:app:test`로 `member.RedisUnavailableIntegrationTest`와 `DonationOrderRedisUnavailableIntegrationTest`를 클래스 순서를 바꿔 실행(저장소 밖 init script의 JUnit 무작위 순서, seed 1은 Member 먼저, seed 2는 Donation 먼저) | 수정 전: Member 먼저일 때 Donation 테스트 1건 실패(CSRF 쿠키를 받지 못함). 수정 뒤: 양쪽 순서 모두 11건 통과, 실패 0 | Member 테스트의 `csrf()`가 공유 컨텍스트의 CSRF 저장소를 바꿔 둔 것이 원인이다. `RealCsrf`로 바꿨고 제품 코드는 그대로다 |
