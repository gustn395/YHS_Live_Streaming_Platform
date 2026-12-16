# comment — regression-log

실제로 실행한 테스트 결과만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 실행 기록

| 일시 (KST) | 명령 | 결과 | 비고 |
| --- | --- | --- | --- |
| 2026-12-14 19:39 | (#150 CM-W00) 문서 검증 스크립트(스크래치패드, 저장소에 넣지 않음): 변경 파일 상대 링크·앵커, docs 전체 CM·FE ID 정의 중복, CM-01~CM-07·CMT-01~17·12장 원안 별칭 추적, 본 저장소 작업 트리(Chat #149)의 FE-D·FE-T 최대 번호, 비밀값·이메일 패턴, source-plan 장 구성 | 성공(exit 0). 변경 md 20개, 링크 697개 중 깨진 링크·앵커 0, ID 정의 중복 0, CM-D 7·CM-U 13·CM-T 33, 추적 누락 0, Chat 트리 FE-D 최대 138·FE-T 최대 110. 패턴 2건은 main에 이미 있던 E2E 설정 문구(`docs/frontend/test-spec.md`)라 해당 없음. source-plan 본문 1~12장·CMT 17행·11장 65행 | 문서 정합성 검사이며 기능 테스트가 아니다. 첫 실행에서 FE-D138이 기존 streaming 결정과 겹쳐 FE-D139로 바꾼 뒤 다시 실행한 결과다. source-plan은 원문 입력 기록이라 ID 정의 검사에서 뺐다 |
| 2026-12-14 19:43 | (#150 CM-W00, S6 리뷰 반영 뒤) 같은 검증 스크립트 재실행 | 성공(exit 0). 변경 md 21개(이 regression-log 포함), 링크 701개 중 깨진 링크·앵커 0, ID 정의 중복 0, CM-D 7·CM-U 13·CM-T 33, 추적 누락 0, Chat 트리 FE-D 최대 138·FE-T 최대 110. 패턴 2건은 앞 행과 같은 기존 문구 | 기능 테스트 아님. 앞 행의 "변경 md 20개"는 그 실행 시점(이 파일 수정 전) 기준이다 |
| 2026-12-14 19:56 | (#150 CM-W00, Commit 직전) `backend`에서 `.\gradlew.bat :app:build` | 성공(BUILD SUCCESSFUL, 12분 35초, 작업 38개 실행) | 문서만 바뀐 상태에서 기존 코드 회귀 확인. Comment 기능 테스트는 구현 전이라 없음 |
| 2026-12-14 20:09 | (#150 CM-W00, CodeRabbit 리뷰 반영 뒤) 같은 문서 검증 스크립트 재실행 | 성공(exit 0). 커밋 e69ab46 대비 변경 md 4개, 링크 63개 중 깨진 링크·앵커 0, ID 정의 중복 0, CM-D 7·CM-U 13·CM-T 33, 추적 누락 0, Chat 트리 FE-D 최대 138·FE-T 최대 110, 패턴 0건. source-plan 변경 없음 | 기능 테스트 아님 |
| 2026-12-16 14:41 | (#175 CM-W02, 민감도 확인) `Comment`의 `@Version`과 목록 인덱스의 `id DESC`를 일시적으로 뺀 상태에서 `:modules:comment:test --tests '*AdapterTest' --tests '*SchemaTest'` | 의도한 실패: 13건 중 4건(버전 충돌, 수정 때 버전 증가, 인덱스 구성, 정렬 없는 실행 계획) | 테스트가 결함을 잡는지 본 것이다. 두 파일은 바로 복원하고 원본과 같은지 비교했다 |
| 2026-12-16 14:44 | (#175 CM-W02) `backend`에서 `.\gradlew.bat :modules:comment:test --rerun :app:test --tests '*ModuleBoundaryTest' --rerun` | 성공(BUILD SUCCESSFUL). comment 63건(`CommentContentTest` 42·`CommentTest` 8·`CommentRepositoryAdapterTest` 6·`CommentSchemaTest` 7), `ModuleBoundaryTest` 15건, 실패·건너뜀 0 | CM-T001, CM-T002(대표 SQL), CM-T006(Domain 규칙), CM-T030(현재 코드). PostgreSQL은 Testcontainers `postgres:17-alpine`. 실행 계획은 `SET LOCAL enable_seqscan = off`로 인덱스를 쓸 수 있는지만 봤고 성능 검증이 아니다 |
| 2026-12-16 14:47 | (#175 CM-W02, S6 리뷰 반영 뒤) 같은 명령 재실행 | 성공(BUILD SUCCESSFUL). comment 63건, `ModuleBoundaryTest` 15건, 실패·건너뜀 0 | 논리 삭제 때 `updated_at` 갱신 단언을 더했다. `ModuleBoundaryTest`는 모듈 사이 경계만 검사한다. comment 안의 계층 패키지 구조·의존 방향은 자동 검사가 아니라 코드 리뷰로 확인했다 |
| 2026-12-16 15:08 | (#175 CM-W02, Commit 직전) `backend`에서 `.\gradlew.bat :app:build` | 성공(BUILD SUCCESSFUL, 12분 8초, 작업 39개 중 5개 실행·34개 UP-TO-DATE). app 테스트 823건, 실패·건너뜀 0 | 전체 컨텍스트에서 comments 마이그레이션과 Entity 검증을 포함한 회귀 확인. 다른 도메인 모듈의 모듈 단위 테스트와 clean·전체 build는 실행하지 않았다 |
| 2026-12-16 15:46 | (#175 CM-W02, main `7b0111a`(#173) 병합 결과 사전 확인) 병합 결과를 임시 폴더에 풀어 `backend`에서 `.\gradlew.bat :modules:comment:test :app:build` | 성공(BUILD SUCCESSFUL, 13분 16초, 작업 41개 모두 실행). comment 63건, app 테스트 846건(`ModuleBoundaryTest` 15건 포함), 실패·건너뜀 0 | 양쪽에서 바꾼 파일은 `backend/README.md`·`docs/policy.md`이고 충돌은 없었다. 다른 도메인 모듈의 모듈 단위 테스트와 clean·전체 build는 실행하지 않았다 |
