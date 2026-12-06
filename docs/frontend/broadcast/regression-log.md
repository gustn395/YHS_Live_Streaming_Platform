# frontend/broadcast — regression-log

FE broadcast 모듈에서 실제 실행한 테스트 결과다. 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 실행 기록

2026-12-05 FE 문서 구조 개편([FE-D090](../decisions.md#1-확정-결정) (3)) 이전 실행 기록은 공통 [regression-log.md](../regression-log.md)에 원문 그대로 있다. 이 모듈 관련 절(제목 그대로):

- 2026-12-04 BC-FE-01(Issue #73) 공개 방송 목록 — 브랜치 `feature/73-broadcast-public-list-fe`, 기준 커밋 623a375 + 작업 트리(커밋 전)

이후 이 모듈의 실행 기록은 이 파일에 적는다.

### 2026-12-05 BC-FE-01(Issue #73) main 병합·FE 문서 구조 개편 — 브랜치 `feature/73-broadcast-public-list-fe`, 병합 커밋 dd822d1 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| main 병합(BC-BE-05 #74, 0a10421) | `git merge --no-ff --no-commit origin/main` | 충돌 3곳(docs) 양쪽 행 유지로 해결 |
| 병합 상태 Vitest 전체 | `npx vitest run` | 74파일 1241건 통과(BC-BE-05의 로그인·OTP 코드 반영 확인용 1회) |
| 병합 상태 정적 검사 | `npm run lint` / `npm run typecheck` / `git diff --check` | 0 / 0 / 0 |
| 문서 개편 ID 검증 | 스크래치패드 일회성 스크립트(저장소 도구 아님) | FE-D 98·FE-U 14·FE-T 85·FE-W 13·E2E 16·수동 4, 누락 0·중복 0. 공통 D47·U11·T41·W4·E2E6·M1, member D45·U3·T38·W8·E2E10·M2, broadcast D6·T6·W1·M1 |
| 문서 개편 링크 검증 | 같은 스크립트(`docs/**`·`frontend/AGENTS.md`의 상대 링크 파일·앵커·ID 대상 행) | docs/frontend 관련 오류 0. 공통 regression-log(원문 보존) 안 옮긴 ID 링크 23건은 고치지 않음(앵커는 유효, 이동 표로 추적) |
| regression-log 보존 | 개편 전후 정렬 비교 | 내용 동일. BC-FE-01 절이 FE-11 절 중간(9e75611에서 잘못 넣음)에 있던 것을 끝으로 옮김 |
| 공백·비밀 값 | `git diff --check` / grep | 0 / 0 |
| Vitest·build | 실행하지 않음 | 코드 변경 없는 문서 개편(사용자 지시) |

### 2026-12-05 BC-FE-01(Issue #73) CodeRabbit 1차 대응 — 브랜치 `feature/73-broadcast-public-list-fe`, 기준 커밋 104fdf0 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| S8 판단 | 지적 8건 코드·문서 확인 | R1 미반영(링크 대상 기록이 공통 regression-log에 원문 보존), R2 부분(파일별 실제 기준), R3·R5·R7·R8 반영, R6 회귀 테스트만(같은 URL 재조회 회차 구분은 이미 구현), R4 실제 Backend 브라우저 확인(아래 별도 행) |
| R7 red | `npx vitest run src/app/pages/BroadcastListPage.test.tsx -t "다시 받은 400"` | 실패(기대): 같은 검색어 재제출 뒤 400에도 `aria-invalid="false"` |
| R5 red | 같은 파일, 빈 결과·범위 밖 테스트 | 실패 2(기대): 빈 결과 문구가 status 영역에 없음 |
| S6 지적 red | 같은 파일 `-t "다시 띄우지 않는다"` | 실패(기대): 서버 400 뒤 다른 검색어 제출 때 이전 400 `role="alert"`이 한 번 다시 붙음(MutationObserver 1건). 같은 검색어일 때만 편집 표시를 지우도록 고친 뒤 통과 |
| S6 지적(빈 결과 두 번 표시) | 같은 파일, 빈 결과·범위 밖 테스트 | status 영역에만 빈 결과 문장을 두도록 고친 뒤 문장 노드가 status 하나뿐임을 확인 |
| S4 불안정 테스트 | 같은 파일 `-t "COMMON_INVALID_INPUT도 같은"` 12회 반복 | 수정 전 7/12 실패(HEAD 코드로 되돌려 2/12, 기존부터 불안정). 원인: 포커스는 커밋 뒤 `useEffect`에서 옮겨지는데 `aria-invalid` 대기 직후 단언. 포커스를 `waitFor`로 기다린 뒤 0/12. 파일은 스크래치패드 백업에서 복원(해시 일치) |
| R8 변이 확인 | 기존 경쟁 방어 3곳(abort 확인·요청 키 비교·cleanup abort)을 함께 제거 → 같은 파일 늦은 응답 관련 5건 | 4건 실패(화면 이탈 1건은 언마운트로 원래 반영 불가라 통과). 원본 복구 해시 일치, 다시 5건 통과 |
| 관련 테스트 | `npx vitest run src/app/pages/BroadcastListPage.test.tsx src/features/broadcast` | 4파일 57건 통과(페이지 32건, 이번 추가 4건 포함). 고정 시간 대기 0곳 |
| 정적 검사 | `npm run lint` / `npm run typecheck` / `git diff --check` | 0 / 0 / 0 |
| Vitest 전체 | 실행하지 않음 | 사용자 지시(변경 관련 테스트만) |
| R4 사전 확인 | `yhs-e2e` 컨테이너·볼륨, 사용 포트 목록 | 기존 `yhs-e2e` 리소스 0, 15432·16379·11025·18025·18080·18098·5173 리스닝 0. 지울 것이 없어 시작 전 `down -v`는 하지 않음 |
| R4 기동 | [test-spec 3장](../test-spec.md#3-e2e-실행-절차-fe-d039-fe-d040) 2·4번(가짜 OIDC 공급자 대신 Google 주소만 로컬로 지정, 비밀 값은 실행 프로세스 환경의 난수), Backend는 이 작업 트리 `:app:bootRun`, Frontend dev 서버(MSW 없음) | compose healthy, `oidc_env_check` passed, Backend·dev 서버 응답 200 |
| R4 브라우저 확인 | 스크래치패드 일회성 Node 스크립트 + 설치된 `@playwright/test` 1.65.0 Chromium(헤드리스). 저장소·의존성·Fixture·DB 변경 없음 | 19/19 통과. 비로그인 `/broadcasts`: 목록 요청 1건 쿼리 `page=0`만, 200 `application/json`, 응답 키 items·page·size·totalElements·totalPages 정확히 일치(0건, size 20, totalPages 0), status 문구 `진행 중인 방송이 없습니다.`이고 그 문장 노드 1개, 목록·페이지 이동 없음. 검색 `  개발 라이브  ` Enter: 쿼리 `keyword=개발 라이브`(strip)·`page=0`, UTF-8 퍼센트 인코딩, 200, URL push(page 없음), status `검색 결과가 없습니다.`. 151자 검색어: 목록 요청 0건(1.5초 관찰), `role="alert"` 문구, `aria-invalid`·입력 칸 포커스. `?page=2`: 쿼리 `page=1`, 200, 응답 page 1, status 범위 밖 안내(노드 1개), 1페이지 링크 `/broadcasts`. 화면 캡처 4장은 스크래치패드에만 둠 |
| R4 콘솔 | 같은 스크립트(console error·pageerror 수집) | 스크립트 예외 0. `Failed to load resource … 401` 4건: 비로그인 인증 초기화의 `GET /api/v1/members/me`·`POST /api/v1/auth/refresh` 401(진입 2회 × 2요청)이 브라우저 네트워크 로그로 찍힌 것. 목록 외 API 요청은 `/me`·`/auth/csrf`·`/auth/refresh`뿐 |
| R4 미검증 | — | LIVE·INTERRUPTED를 만드는 API가 아직 없어(Fixture·DB 직접 입력 금지) 항목 필드(id·ownerNickname·status·시각)의 실제 직렬화와 항목 화면은 확인하지 못함 → broadcast BC-FE-03(SQL Fixture 4가지 상태 E2E)에서 확인. 400 화면 근거는 MSW(FE-T081) |
| M-04 재판정 | [test-spec](test-spec.md) M-04 기준 | **완료(빈 결과 범위)**: 기준이 정한 실제 Backend 비로그인 조회·정상 검색·쿼리 이름·응답 형식을 브라우저 Network 이벤트로 확인했고, 기준이 허용하는 대로 LIVE·INTERRUPTED 데이터 없이 빈 결과 화면까지 확인했다. 항목 필드는 위 미검증 행 |
| R4 정리 | 프로세스 트리 종료 + `docker compose -p yhs-e2e … down -v`(이번에 만든 리소스, 정리 전용 임시 값) | 컨테이너 0·볼륨 0·사용 포트 리스닝 0, Backend 로그 비밀 값 패턴 0 |
| S7 | 생략 | 이번 CodeRabbit 대응분은 사용자 승인으로 생략 |
| Skill 게이트 | `check_skills.py --since 2026-12-05T01:05:00+09:00 --gates S3,S4,S5,S6,S7,S8,E1,C1 --findings S6,S8 --review-fixed S6 --security no` | 종료 코드 1: S3 누락, S7 누락(승인 생략), S6 전 S5 없음, S6의 E1·C1이 S4 원인 설명과 한 번에 불려 S4 몫으로 집계. 세 가지(S3·순서·E1·C1 귀속)는 사용자 승인으로 건너뜀(근거: 위 red 행·반영 뒤 S5). 기준 시각은 S8 호출(01:05:12)이 빠져 01:05:13에서 01:05:00으로 정정 |
| build(Commit 직전) | `npm run build`(check-dist) | 성공, 가안 표지 없음. Vitest 전체는 실행하지 않음 |

### 2026-12-05 BC-FE-01(Issue #73) CodeRabbit 2차 대응 — 브랜치 `feature/73-broadcast-public-list-fe`, 기준 커밋 f5349f2 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| S8 판단 | Nitpick 1건(FE-T032 위치) 확인 | 수용: FE-T032 근거 결정 FE-D011·FE-D016·FE-D034가 모두 공통 decisions, 테스트도 공통 `features/auth`(authState·AuthProvider)라 공통 인증 상태·세대 전이 기준. 문서 개편 때 member 범위(FE-T024~FE-T039)에 묶여 옮겨졌던 것 |
| 문서 이동 | 스크래치패드 일회성 스크립트 | member test-spec에서 공통 test-spec(FE-T023 다음)으로 행 이동, 행 원문 동일(diff 비교). 공통 이동 표 member 범위를 FE-T024~FE-T031, FE-T033~FE-T039로, 이동 표 머리말에 되돌린 이유. 집계 공통 41→42·member 38→37 |
| 문서 정합성 | 같은 ID·링크 검증 스크립트 | FE-T 85(누락 0·초과 0), 공통 42·member 37·broadcast 6. 링크 오류는 알려진 backend README 앵커 한계 16건뿐, FE-W13 중복은 공통 PROGRESS 이동 안내 행(오탐). 과거 regression-log 원문 변경 없음 |
| 공백 | `git diff --check` | 0 |
| Vitest·lint·typecheck·build | 실행하지 않음 | 문서 전용 변경(사용자 지시) |
| Skill 게이트 | `check_skills.py --since 2026-12-05T01:52:00+09:00 --gates S5,S6,S7,S8,E1,C1 --findings S8 --security no` | 종료 코드 1: S6·S7 누락. 문서 전용·행 원문 동일·정합성 검증 통과를 근거로 사용자 승인으로 건너뜀. S8·S5·E1·C1 호출 |

### 2026-12-05 BC-FE-02(Issue #83) 공개 방송 상세 — 브랜치 `feature/83-broadcast-detail-fe`, 기준 커밋 6f00dc6 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| 준비 | `npm ci` | 성공(lockfile 기준, 새 의존성 없음) |
| S3 red | `npx vitest run src/features/broadcast/broadcastDetailApi.test.ts src/features/broadcast/detailId.test.ts src/app/pages/BroadcastDetailPage.test.tsx`(export만 둔 골격) | 67건 중 57건 실패(화면·경로 없음, 골격 `not implemented`). 통과 10건은 "계약 위반이면 던진다" 부정 테스트가 골격의 throw와 우연히 맞은 것 → 아래 변이 M7로 실제 검출 확인 |
| GREEN | `npx vitest run src/features/broadcast src/app/pages/BroadcastDetailPage.test.tsx src/app/pages/BroadcastListPage.test.tsx src/app/router.test.tsx` | 8파일 136건 통과. 도중 실패 2건: ① 목록 FE-T080의 "상세 링크 없음" 단언 → FE-D101 (3)에 맞게 "제목이 상세 링크"로 변경 ② 늦은 응답 테스트가 응답을 20초 붙잡아 공통 Client 기본 timeout(10초)으로 갱신 실패가 됨(의도한 동작) → 8초로 줄이고 요청 종료 화면 신호(`untilIdle`) 뒤에 시계를 움직이게 수정 |
| 안정성 | `npx vitest run src/app/pages/BroadcastDetailPage.test.tsx` 3회 | 3회 모두 36건 통과 |
| 변이 확인 | 스크래치패드 일회성 스크립트(한 줄 바꿔 실행 후 원상 복구·복구 비교) | 검출: 실패 뒤 탭 복귀 자동 조회(FE-T091), 같은 마감 확인 1회 표시 제거(FE-T090), INTERRUPTED interruptedAt 필수 제거(FE-T088), ID 안전 정수 상한 제거(FE-T087), ENDED polling 중지 제거(FE-T089), load 중첩 방지 제거(FE-T089 탭 숨김·복귀 중 요청 — 첫 실행 미검출이라 테스트 추가 뒤 검출), 마감 전에 시작한 요청을 마감 확인으로 기록(FE-T090 진행 중 요청). 정리: 마감 콜백의 숨김·실패·요청 중 검사는 타이머가 그 조건에서만 존재해 실행되지 않는 중복이라 제거(리팩터링, 테스트 유지). 미검출 유지: 성공 응답의 abort 확인(화면 key 재마운트·`disposed` 가드와 겹쳐 화면으로 관찰 불가한 이중 방어) |
| lint·typecheck | `npx eslint`(바꾼 파일)·`npm run typecheck` | 0·0 |
| S6 반영 red | `npx vitest run src/app/pages/BroadcastDetailPage.test.tsx` | 39건 중 2건 실패(기대): 갱신 실패 뒤 0초 안내가 확인 중 문구(지적 1), 다시 시도 버튼 aria-disabled 없음(지적 2). 같이 더한 Tab 이동·수동 새로고침 뒤 5초·진행 중 이탈 테스트는 기존 동작이 맞아 통과(검증 범위 보강) |
| S6 반영 GREEN | 위 GREEN 범위 명령 + `npx eslint`(바꾼 파일)·`npx tsc -b --noEmit` | 8파일 139건 통과, eslint 0(배지·시각 공용 상수를 컴포넌트 파일에 두자 react-refresh 규칙 2건 → `broadcastDisplay.ts`로 옮김), tsc 0. 상세 테스트 3회 모두 39건 통과(공용 상수 이동 전 실행, 이동 뒤에는 범위 1회) |
| 전체 Vitest(Commit 직전) | `npx vitest run` | 77파일 1317건 통과 |
| build(Commit 직전) | `npm run build`(check-dist) | 성공, 가안 표지 없음 |
| M-05 사전 확인 | yhs-e2e 컨테이너·볼륨 목록, 포트 리스닝 | 리소스 0, 15432·16379·11025·18025·18080·5173 리스닝 0 |
| M-05 기동 | 공통 test-spec 3장 2~4번(가짜 OIDC 공급자는 Google 로그인을 하지 않아 띄우지 않음, Google 주소만 로컬로 지정. 비밀 값은 실행 때 만든 난수, 스크래치패드 임시 파일은 끝난 뒤 삭제) + 메모리 메일 호스트 이름 조건. Backend는 이 Worktree(기준 main 6f00dc6, Backend 변경 없음) `:app:bootRun`, Frontend dev 서버 | compose healthy, `oidc_env_check` passed. Backend 첫 기동은 `MEMBER_OTP_MAIL_FROM` 누락으로 실패(backend/README 4장 필수 값, 3장 절차 2번 목록에는 없었음 — 실행 환경 누락이며 제품 결함 아님. 이 Issue에서 목록에 추가) → 값을 더해 재기동 성공 |
| M-05 확인 | 스크래치패드 Playwright 일회성 스크립트(화면 로그인·OTP는 Mailpit, 방송 생성은 POST `/api/v1/broadcasts`, 확인은 별도 비로그인 컨텍스트) | 19항목 통과: 가입 201·로그인·READY 생성 201. 비로그인 상세 API 200, 응답 키 11개가 FE 파서 기대와 정확히 일치, READY는 createdAt(UTC `Z`, 마이크로초 6자리)만 있고 나머지 시각 null. 화면: 제목·`방송 예정` 배지·닉네임·설명(HTML 태그가 글자로 보임)·등록 `<time dateTime>`=응답 원문, 재연결·영상 영역 없음, 상세 요청에 Authorization 없음, 직접 진입의 `목록으로`=`/broadcasts`, 5초 뒤 polling 1건 추가. 없는 id(999999999) API 404 `BROADCAST_NOT_FOUND`·화면 찾을 수 없음, `/broadcasts/00{id}` → 표준 경로, `/broadcasts/9007199254740993` 요청 0건·찾을 수 없음 |
| M-05 한계 | — | LIVE·INTERRUPTED·ENDED는 Streaming 없이 만들 수 없어 MSW(FE-T088~FE-T092)가 근거. 목록 제목 링크는 READY가 공개 목록에 나오지 않아 실제 환경에서 확인하지 않음(Vitest FE-T087). 브라우저 화면은 headless Chromium 자동화로만 봄 |
| M-05 정리 | 직접 띄운 Backend(java)·dev 서버(node) 프로세스 트리 종료 + `docker compose -p yhs-e2e … down -v` | 컨테이너 0·볼륨 0·사용 포트 리스닝 0 |

### 2026-12-05 BC-FE-02(Issue #83) CodeRabbit 1차 대응 — 브랜치 `feature/83-broadcast-detail-fe`, 기준 커밋 e165581 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| red | `npx vitest run src/app/pages/BroadcastDetailPage.test.tsx` | 48건 중 4건 실패(기대): 상태 변경 안내 없음(R3) 2건, 진행 중 탭 복귀 뒤 보류 조회 없음(R5), effect 시점 만료 시 0초 안내 없음(R4). R1(이미 지난 새 마감)·R5 보조(ENDED·실패·404·다시 숨김·마감 통합) 테스트는 기존 동작이 맞아 통과 |
| GREEN | `npx vitest run src/features/broadcast src/app/pages/BroadcastDetailPage.test.tsx src/app/pages/BroadcastListPage.test.tsx src/app/router.test.tsx` | 8파일 148건 통과. 상세 테스트 3회 모두 48건 통과 |
| R1 변이 1회 | 스크래치패드 일회성 스크립트(`schedule`의 이미 지난 마감 즉시 조회 분기 제거 후 복구·복구 비교) | 미검출(48건 통과): 등가 변이다. 같은 `schedule`이 확인하지 않은 마감에 `waitUntil`을 걸고, `waitUntil`은 이미 지난 마감이면 바로 `onDone`을 불러 같은 즉시 1회 조회가 된다. 동작 자체는 R1 테스트가 고정하며, 두 경로를 다 지우는 변이는 실행하지 않음(승인 범위 1회) |
| lint·typecheck | `npx eslint`(바꾼 파일)·`npx tsc -b --noEmit` | 0·0 |
| R2 320px 일회성(M-05와 별개) | Vite dev 서버만 기동, API는 Playwright `page.route` 가짜 응답(Backend·Docker 없음), 폭 320px headless Chromium, 스크래치패드 스크립트 | 10항목 통과: 공백 없는 영문 120자·한글 120자 제목은 문서 가로 넘침 없음(scrollWidth 320/320)·제목 잘림 없음(h1 288/288)·여러 줄, 짧은 제목은 한 줄 유지(높이 48 = 줄 높이), 목록 화면 가로 넘침 없음. 대조: `.header h1` 규칙을 잠시 빼면 영문 120자가 scrollWidth 2718로 넘침(한글은 기존 줄바꿈 규칙으로 넘치지 않음) → 규칙 복구 확인. 끝난 뒤 dev 서버 종료, 5173 리스닝 0 |
| S6 지적 반영 red | `npx vitest run src/app/pages/BroadcastDetailPage.test.tsx` | 50건 중 1건 실패(기대): 첫 조회 중 탭 복귀 뒤 보류 조회 없음. 같이 바꾼 테스트(404·ID 변경 분리, 같은 상태 MutationObserver 0건, 헬퍼 `statusNotices`)는 기존 동작이 맞아 통과 |
| S6 지적 반영 GREEN | 위 범위 Vitest 4개 경로·`npx eslint`·`npx tsc -b --noEmit` | 8파일 150건 통과, 상세 테스트 3회 모두 50건 통과, 0·0 |
| 전체 Vitest·M-05·CodeRabbit CLI | 실행하지 않음 | 사용자 지시(이번 대응분 범위 밖) |

### 2026-12-05 BC-FE-02(Issue #83) CodeRabbit 2차 대응 — 브랜치 `feature/83-broadcast-detail-fe`, 기준 커밋 a6f52be + 작업 트리(커밋 전, 테스트·문서만)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| 첫 실행 | `npx vitest run src/app/pages/BroadcastDetailPage.test.tsx` | 50건 중 1건 실패(의도하지 않음, 파일 전체 3회 모두 같음, 단독 실행은 통과): R3 테스트 `/me` 호출 수 기대 1·실제 2. 원인(S4): `/app` 레이아웃 프로필 조회(`useMemberProfile`, session 범위)가 인증 확인(initialization)과 같은 `GET /api/v1/members/me`를 부름 → 테스트 가정 오류, 운영 코드 결함 아님. 레이아웃 프로필 표시까지 기다린 뒤 상세로 가기 전 `/me` 수를 기준으로 401 전후 불변을 보도록 수정(S6 지적으로 고정값 2 대신 상대 비교) |
| GREEN | `npx vitest run src/features/broadcast src/app/pages/BroadcastDetailPage.test.tsx src/app/pages/BroadcastListPage.test.tsx src/app/router.test.tsx` | 8파일 150건 통과. 상세 테스트 3회 모두 50건 통과, R3 단독 통과 |
| 변이 각 1회 | 스크래치패드 일회성 스크립트(변이 → 상세 테스트 → 원본 복구·SHA-256 비교) | R1 정리 때 `abort()` 제거: 검출(취소 테스트 2건 실패). R2 정리 때 `clearTimers()` 제거: 검출(타이머 해제 테스트 1건 실패). R3 상세 조회 범위 `none`→`session`: 검출(R3 테스트 포함 41건 실패). 세 번 모두 복구 해시 일치 |
| lint·typecheck | `npx eslint`(바꾼 테스트)·`npx tsc -b --noEmit` | 0·0 |
| S6 지적 반영 | 위 범위 Vitest·상세 3회·eslint·tsc | 8파일 150건 통과, 상세 3회 모두 50건, R2·R3 단독 통과, eslint 0·tsc 0. R2 마감 타이머를 10:16:00(약 10분)·`delay > 60초`로 식별하고 polling은 `DETAIL_POLL_MS` import, R3 상대 비교. 변이는 S6 반영 전 테스트로 1회씩만 실행(승인 범위), 반영 뒤 변이 재실행은 하지 않음 |
| 전체 Vitest·M-05·Playwright·CodeRabbit CLI | 실행하지 않음 | 사용자 지시 |

### 2026-12-06 BC-FE-03(Issue #87) Broadcast 독립 E2E — 브랜치 `feature/87-frontend-broadcast-e2e`, 기준 커밋 ea03952 → main 9e03f2d fast-forward + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| Fixture RED | `npx vitest run e2e/support/dbFixture.test.ts` | 첫 실행은 모듈 없음(import 오류, 의도한 RED 아님) → 미구현 스텁으로 행동 RED 12/12 실패(`Error: 미구현`·단언 실패) |
| Fixture GREEN | 같은 명령 | 12/12 통과: 대상 컨테이너 확인 인자(compose 프로젝트·서비스 라벨·실행 상태)와 정확히 1개 조건, psql 인자(`-X -q -1 -v ON_ERROR_STOP=1`·`-f -`·값은 psql 변수), SQL 본문에 값 없음, 잘못된 ID·상태 값은 docker 호출 없음, psql 실패는 롤백 안내 예외. main 반영 뒤 재실행 12/12 통과 |
| 정적 검사 | `npx eslint e2e`·`npx tsc -b --noEmit`·`playwright test --list` | 0·0. E2E-16~19 4건, `--grep-invert @slow` 9건, 전체 19건 |
| 1차 기동(ea03952) | [공통 test-spec 3장](../test-spec.md#3-e2e-실행-절차-fe-d039-fe-d040) 2·4번 + HIBP·가짜 OIDC 스텁(8번) + 이 PC 메일 호스트 이름 조건. 비밀 값은 실행 프로세스 환경의 난수, 스크래치패드 스크립트 | `oidc_env_check` `passed=True`. compose 파일·DB 비밀번호 환경변수 없이 `docker compose -p yhs-e2e exec -T postgres psql`이 동작해 [FE-D105](decisions.md#1-확정-결정) 그대로 |
| 범위 1회차 | `npm --prefix frontend run e2e -- --grep "E2E-1[6-9]"` | E2E-17·18·19 통과(7.7s·9.3s·11.3s). **E2E-16 실패**(의도하지 않음): 로그인 복귀·JSP 빈 목록까지 통과 뒤 Header `서비스로 돌아가기` 링크 30초 시간 초과 |
| E2E-16 원인(S4) | 스크래치패드 일회성 Playwright 하네스(로그인 뒤 `/manage/broadcasts` 응답 원본 바이트, 5초) | `Content-Type` UTF-8, 본문 `.jsp` 한글은 UTF-8, `layout-top.jspf`의 Header 링크·title 접미사는 UTF-8→ISO-8859-1→UTF-8 이중 인코딩. 원인은 `.jspf`에 page encoding 선언이 없는 main 결함(테스트 결함 아님). ①의 운영 JSP 변경 금지에 따라 BC-W14(#91, PR #93, main 9e03f2d, [BC-D070](../../broadcast/decisions.md#1-확정-결정))에서 먼저 고쳤고 E2E-16 텍스트 단언은 바꾸지 않음 |
| RED 범위 구분 | — | E2E-17~19는 이미 구현된 화면·API를 검증하는 테스트라 "기능 없음" RED가 성립하지 않는다(처음부터 통과). E2E-16의 실패는 기존 main 결함이 원인이며 BC-FE-03 범위의 미구현이 아니다. Fixture는 Vitest로 RED를 확인했다 |
| main 반영 | `git merge --ff-only origin/main`(ea03952→9e03f2d: BC-BE-10 #89, BC-BE-14 #93) | BC-BE-10 영향 없음: 자동 종료는 `reconnectDeadlineAt <= now`인 INTERRUPTED만 대상이고 Fixture 마감은 DB `now()` + 180초·검증 약 10초. 기동 LIVE 대사는 운영 `ActiveStreamLookup` 구현체가 없어 건너뜀(Backend 로그 WARN 1줄 확인). Scheduler 설정·유예 변경 없음 |
| E2E-16 재실행(2차 기동, 9e03f2d) | `npm --prefix frontend run e2e -- --grep "E2E-16"` | 통과(8.5s). 같은 하네스도 통과(Header·title UTF-8, 이중 인코딩 없음). 하네스는 확인 뒤 삭제 |
| Full(깨끗한 환경) | 프로세스 종료·`down -v`·재기동 뒤 `npm --prefix frontend run e2e` | **19/19 통과, 5.8분**(E2E-16 8.1s·17 10.5s·18 11.5s·19 16.4s). HIBP 스텁 `ok` 20(@google 아닌 17건 이상)·`unexpected` 0, OIDC 통계 authorization 3·denied 1·token 2·jwks 2·`unexpected` 0. 요청은 가입 17·로그인 23·OTP 22회 안팎으로 IP 제한 안([공통 test-spec 3장](../test-spec.md#3-e2e-실행-절차-fe-d039-fe-d040) 5번) |
| R4 이월 | E2E-18 | **해소**: 공개 목록 API 항목 필드(id·ownerNickname·status·시각 ISO, 마감 − 중단 = 180초)의 실제 직렬화, LIVE·INTERRUPTED만 표시·READY·ENDED 미표시, 목록 화면의 제목 링크 표시(링크 이름으로 확인, 이동은 상세 주소로 직접 열어 확인) |
| M-05 이월 | E2E-17·18 | **해소(Fixture 범위)**: READY·LIVE·INTERRUPTED·ENDED 상세의 실제 응답(id·ownerId·status)·제목·배지 글자·상태별 시각(응답 필드 ISO와 같은 값의 `<time dateTime>`, 표시 개수, 아래 S6 반영 뒤 확인), INTERRUPTED 남은 시간·마감 표시, LIVE·INTERRUPTED 목록 제목 링크 표시. 등록·수정 뒤 READY 상세 반영과 삭제 뒤 찾을 수 없음은 E2E-17. 0초 뒤 동작·polling은 계속 MSW(FE-T089~FE-T092)가 근거 |
| Fixture와 Streaming 구분 | — | 상태는 SQL Fixture([FE-D105](decisions.md#1-확정-결정))로 만들었다. 실제 Streaming 상태 전이(Hook·재연결·자동 종료)는 검증하지 않았다([FE-D106](decisions.md#1-확정-결정) (4), Streaming 연동 뒤) |
| 전체 Vitest | `npx vitest run`(frontend) | 1회차 1340건 중 1건 실패: `SignupForm.test.tsx` "Retry-After가 없으면 시간 없이 안내하고 버튼을 막지 않는다"(이번 변경 밖, E2E 스택 실행 중). 출력을 보존하지 못해 원인 미확인. 그 파일 단독 3회 58/58, 전체 재실행 78파일 1340건 통과 |
| 정리 | 직접 띄운 프로세스 트리 종료(PID·명령줄 확인) + `docker compose -p yhs-e2e down -v`, 스텁 통계 파일 삭제 | 컨테이너 0·볼륨 0·사용 포트 리스닝 0 |
| S6 확인(중복 제출) | 스크래치패드 일회성 Playwright(가짜 페이지, Backend 없음) | 같은 태스크 안 `requestSubmit()` 2회는 가드가 없어도 POST 1회(브라우저가 앞서 예정된 이동을 대체), 별도 태스크(첫 응답 500ms 지연)는 가드 없음 2회·있음 1회. 위 E2E-17은 가드 누락을 잡지 못했음 |
| S6 반영 | `broadcast.spec.ts` | E2E-17: 첫 등록 POST를 `page.route`로 500ms 지연(실제 요청은 그대로 전달)·재제출은 별도 태스크(100ms), 수정 안내 문구 단언. E2E-18: 상태별 시각 필드·`time[datetime]` 표시·개수. 공용: 수정 링크 ID 헬퍼·고유 토큰 헬퍼. `dbFixture.ts` 내부 실행기 export 제거. eslint 0·tsc 0·Fixture Vitest 12/12 |
| S6 재실행 | 재기동 뒤 `npm --prefix frontend run e2e -- --grep "E2E-1[78]"` | 2/2 통과(13.8s·11.5s) |
| 변이 검사(BC-D040 가드) | 스크래치패드 일회성 spec: 등록 폼 응답 HTML에서만 `data-submit-once`를 빼 인라인 가드를 끔(운영 JSP 무변경), 고친 E2E-17과 같은 제출 방식 | 가드 있음 POST 1회, **가드 끔 POST 2회** → 고친 E2E-17의 `toBe(1)`이 가드 누락을 검출함. 실험 파일은 삭제 |
| Full(S6 반영 뒤, 깨끗한 환경) | 프로세스 종료·`down -v`·재기동 뒤 `npm --prefix frontend run e2e` | **19/19 통과, 5.9분**(E2E-16 10.3s·17 11.2s·18 12.2s·19 14.9s). HIBP 스텁 `ok` 20·`unexpected` 0, OIDC 통계 authorization 3·denied 1·token 2·jwks 2·`unexpected` 0. 위 첫 Full(5.8분)은 S6 반영 전 코드 기준 |
| 정리(S6 재검증) | 같은 방식 | 컨테이너 0·볼륨 0·사용 포트 리스닝 0, 스텁 통계·스크래치패드 실험 파일 삭제 |
| Commit 전 빌드 | `npm --prefix frontend run build` | 종료 0(`tsc -b`·Vite build·`check-dist` 가안 표지 없음). Backend·JSP는 바꾸지 않아 `:app:build`는 실행하지 않음 |
| GitHub E2E | — | 미실행: PR `e2e-ci`(9건)와 Merge 전 브랜치 수동 FULL(19건, [FE-D107](../decisions.md#1-확정-결정) (3))은 Push 뒤 |

### 2026-12-06 BC-FE-03(Issue #87) CodeRabbit 대응 — 브랜치 `feature/87-frontend-broadcast-e2e`, 기준 커밋 9c33f0d + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| R2 RED | `npx vitest run e2e/support/dbFixture.test.ts`(테스트 먼저: `ps --no-trunc`, 확인한 ID로 `docker exec -i`, ID 형식 검사, 확인 뒤 컨테이너가 사라지면 재탐색 없이 실패) | 14건 중 4건 실패(기대: 인자 불일치·ID 검사 없음) |
| R2 GREEN | 같은 명령 | 14/14 통과. 확인한 전체 컨테이너 ID(16진수 64자)로 `docker exec -i <ID> psql`, 라벨·개수·DB·행·트랜잭션·인젝션 방어 유지([FE-D108](decisions.md#1-확정-결정), FE-D105 (1)·(2) 보완) |
| R1 첫 시도 | 재기동 뒤 `npm --prefix frontend run e2e -- --grep "E2E-1[78]"` + 같은 방식 변이 검사 | **실패**(의도하지 않음): E2E-17 시간 초과, 변이 검사 2건 모두 시간 초과. E2E-18 통과(R2 실제 DB 동작 확인) |
| R1 원인(S4) | 스크래치패드 일회성 루프(가짜 페이지, Backend 없음, 5초) | 첫 POST를 route에서 붙잡은 동안 Node에서 보낸 두 번째 evaluate(locator·`page.evaluate`·미리 잡은 ElementHandle 모두)가 돌아오지 않고, 그 evaluate가 끝나야 요청을 놓아 주므로 교착. 리뷰가 제안한 "첫 POST 관측 뒤 별도 `page.evaluate` 재제출"은 이 환경에서 성립하지 않음 |
| R1 대안 확인 | 같은 루프 3회 | 첫 제출로 이동이 시작되면(`beforeunload`) 페이지 안 별도 태스크에서 재제출하고 `exposeBinding`으로 알린 뒤에야 route가 첫 POST를 놓아 줌: 3회 모두 가드 있음 POST 1·없음 2(각 약 0.5초), 고정 지연 없음 |
| R1 반영·재실행 | `broadcast.spec.ts` E2E-17(예외 때도 `finally`에서 신호 해제·`unroute`), `npm --prefix frontend run e2e -- --grep "E2E-1[78]"` | 2/2 통과(7.7s·9.2s). eslint 0·tsc 0 |
| 변이 검사(BC-D040 가드) | 스크래치패드 일회성 spec: 등록 폼 응답 HTML에서만 `data-submit-once`를 바꿔 가드를 끔(운영 JSP 무변경), 고친 E2E-17과 같은 방식 | 가드 있음 POST 1회, **가드 끔 POST 2회**. 실험 파일 삭제 |
| Full(깨끗한 환경) | 프로세스 종료·`down -v`·재기동 뒤 `npm --prefix frontend run e2e` | **19/19 통과, 5.3분**(E2E-16 7.4s·17 7.8s·18 9.1s·19 11.7s). HIBP 스텁 `ok` 20·`unexpected` 0, OIDC 통계 authorization 3·denied 1·token 2·jwks 2·`unexpected` 0 |
| 정리 | 직접 띄운 프로세스 트리 종료(PID·명령줄 확인) + `docker compose -p yhs-e2e down -v` | 컨테이너 0·볼륨 0·사용 포트 리스닝 0, 스텁 통계·실험 파일 삭제 |
| R1 방식 한계(사용자 수용, S6 Q2=a) | — | 재제출 시점은 "첫 POST 송신"이 아니라 "이동 시작(`beforeunload`)"이라 두 번째 제출이 첫 POST가 route에 잡히기 전에 일어날 수 있다. 가드가 있으면 POST는 항상 1회라 정상 테스트가 잘못 실패하지 않고, 가드가 없을 때 판별력만 이론상 약해진다(실측 4회 모두 2회). 추가 테스트 구조·변이 검사 반복은 하지 않음(사용자 판단) |
| S6 반영 | 주석 정확화(continue 실패 무시 범위)·이름(`verifiedE2eDatabaseContainerId`·`CONTAINER_ID_PATTERN`)·FE-D108 분리(Q1=a) 뒤 eslint·tsc·`npx vitest run e2e/support/dbFixture.test.ts` | eslint 0·tsc 0·14/14. 주석·이름·문서만 바뀌어 E2E 재실행 안 함 |
| 전체 Vitest·Backend 테스트·CodeRabbit CLI | 실행하지 않음 | 사용자 지시 |

### 2026-12-06 BC-FE-03(Issue #87) main 병합 뒤 검증 — 브랜치 `feature/87-frontend-broadcast-e2e`, 병합 커밋 531cf8d(8692ac4 + origin/main a4b4dd1, #92 BC-BE-12)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| 병합 | `git merge --no-ff origin/main`(일반 병합, rebase·stash 없음) | 충돌 1곳: `docs/broadcast/test-spec.md` BC-T 집계 줄(이 브랜치는 main #93 문구, main은 #92 문구). main 쪽 문구로 해결, 표 실제 행 수 67 확인, 충돌 표지 0. main과 다른 파일은 이 브랜치의 14개뿐 |
| BC-BE-12 영향 확인 | 코드·결정 읽기(BC-D068·BC-D069) | 생성 때 소유자 회원 행 공유 잠금 + ACTIVE가 아니면 403. E2E 계정은 생성 전 OTP 로그인으로 ACTIVE(MB-D003). Fixture는 `broadcasts`·`broadcast_stream_sessions`만 바꾸고 `members`를 잠그지 않음. Scheduler·유예·Rate Limit·스키마 무변경 |
| Full(깨끗한 환경) | 컨테이너 0·포트 리스닝 0 확인 뒤 기동, `npm --prefix frontend run e2e` | **19/19 통과, 5.3분**(E2E-16 7.4s·17 7.7s·18 8.9s·19 11.4s). HIBP 스텁 `ok` 20·`unexpected` 0, OIDC 통계 authorization 3·denied 1·token 2·jwks 2·`unexpected` 0 |
| 정리 | 직접 띄운 프로세스 트리 종료(PID·명령줄 확인) + `docker compose -p yhs-e2e down -v` | 컨테이너 0·볼륨 0·사용 포트 리스닝 0, 스텁 통계 삭제 |
| 전체 Vitest·Backend 테스트 | 실행하지 않음 | 병합으로 frontend 무변경, Backend는 main과 같은 코드(사용자 지시) |

### 2026-12-06 BC-FE-03(Issue #87) CodeRabbit 2차 대응 — 브랜치 `feature/87-frontend-broadcast-e2e`, 기준 커밋 45d6eb0 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| Fixture RED | `npx vitest run e2e/support/dbFixture.test.ts`(테스트 먼저: 사후 검사 `clock_timestamp()`, stdin 오류, `spawn` 모킹 `shell: false`, 종료 코드 3만 롤백·그 밖 결과 불명) | 18건 중 6건 실패(기대). stdin 2건은 리스너가 없어 처리되지 않은 `EPIPE`로 실패(지적 R4 재현). `shell: false` 확인은 기존 동작이라 처음부터 통과 |
| Fixture GREEN | 같은 명령 | 18/18 통과. INTERRUPTED 사후 검사만 `clock_timestamp()`(시각 생성은 `now()` 유지), stdin 오류 저장·docker 0 종료여도 실패, 비정상 종료는 종료 코드·stderr 그대로, 종료 코드 3 외 실패는 "결과 불명"과 `down -v` 초기화 안내(자동 재시도·복구 없음). eslint 0·tsc 0·`git diff --check` 정상 |
| E2E-18 | 기동 뒤 `npm --prefix frontend run e2e -- --grep "E2E-18"` | 1/1 통과(13.2s). 바뀐 합격 기준(라벨·datetime 연결, 남은 시간 범위)은 [test-spec](test-spec.md) E2E-18 행 |
| Full(깨끗한 환경) | 프로세스 종료·`down -v`·재기동 뒤 `npm --prefix frontend run e2e` | **19/19 통과, 5.5분**(E2E-16 9.0s·17 9.8s·18 12.3s·19 14.5s). HIBP 스텁 `ok` 20·`unexpected` 0, OIDC 통계 authorization 3·denied 1·token 2·jwks 2·`unexpected` 0 |
| 정리 | 직접 띄운 프로세스 트리 종료(PID·명령줄 확인) + `docker compose -p yhs-e2e down -v` | 컨테이너 0·볼륨 0·사용 포트 리스닝 0, 스텁 통계 삭제 |
| S6 반영 | 머리말 시각 기준 주석, 변수 이름, module.md 단위 검증 설명, 이 절의 기준 중복 정리 뒤 eslint·tsc·`npx vitest run e2e/support/dbFixture.test.ts`·`git diff --check` | 주석·이름·문서만 바뀌어 E2E 재실행 안 함(결과는 아래 S5 재검증) |
| 전체 Vitest·Backend 테스트·중복 제출 변이 반복·CodeRabbit CLI | 실행하지 않음 | 사용자 지시 |
