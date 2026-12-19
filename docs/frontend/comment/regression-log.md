# frontend/comment — regression-log

FE comment 모듈에서 실제로 실행한 테스트 결과만 적는다. 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 실행 기록

### 2026-12-17 CM-FE-01(Issue #191) 공개 댓글 목록, 댓글·채팅 공존 확인 — 브랜치 `feature/191-frontend-comment-list`, 기준 커밋 5bf2ee6 + 작업 트리(커밋 전)

| 단계 | 명령·대상 | 결과 |
| --- | --- | --- |
| RED·GREEN 응답 검사 | `npx vitest run src/features/comment` | 검사 없는 구현으로 14건 중 13건 실패 → 구현 뒤 14건 통과 |
| RED·GREEN 댓글 영역 | `npx vitest run src/features/comment/CommentSection.test.tsx` | 빈 화면으로 18건 모두 실패(조회 없음) → 구현 뒤 18건 통과. 이어서 "다시 시도" 뒤 포커스를 잃는 결함을 테스트로 재현(4건 실패)하고 고쳐 18건 통과 |
| RED·GREEN 상세 화면 연결 | `npx vitest run src/app/pages/BroadcastDetailPage.test.tsx` | 연결 전 새 8건 실패, 기존 113건 통과 → 연결 뒤 121건 통과 |
| 변이 확인(Vitest) | `useCommentList.ts`를 잠시 바꾸고 실행 뒤 되돌림 | 3개 모두 실패로 드러남: 성공 응답의 취소 확인 제거, 실패 응답의 취소 확인 제거, 다른 404·오류도 방송 없음으로 알림 |
| 로컬 E2E(④ 승인 범위) | CH-FE-08과 같은 실행 조건(`vite preview` 4173, HIBP·OIDC 스텁), `npx playwright test --grep "E2E-21"` | 1건 통과(11.0s). 이전 `yhs-e2e` 컨테이너의 Volume을 유지해 이전 테스트 데이터가 남은 상태였다. 끝난 뒤 컨테이너는 중지 |
| 변이 확인(E2E) | CSS를 잠시 바꾸고 실행 뒤 되돌림 | 2개 모두 실패로 드러남: `overflow-wrap` 제거(본문 가로 넘침 4323px), `white-space: pre-wrap` 제거(줄바꿈 유지) |
| 화면 확인 | 320px·1280px 스크린샷(비로그인, LIVE) | 가로 넘침 없음, 채팅·방송 정보 다음에 댓글 |
| 정적 검사·빌드 | `npx eslint .`, `npx tsc -b --noEmit`, `npm run build` | 0 / 0 / 0(500kB 초과 청크 경고) |
| 전체 Vitest | `npx vitest run`(기본 worker), `npx vitest run --maxWorkers=4` | 107파일 2212건. 기본 worker 6회 중 4회 전부 통과, 2회는 아래 기존 테스트 1건만 실패. `--maxWorkers=4` 1회 전부 통과 |
| 간헐 실패 원인 분석 | `AuthProvider.test.tsx`의 "오류 상태에서 retry를 연달아 두 번 불러도…"를 임시 파일로 옮겨 3000회씩 4회 반복 | 12000회 중 115회 실패. 115회 모두 테스트가 이전 렌더의 `retry`를 불러 재시도가 시작되지 않았다. 테스트의 `Capture`가 `useEffect`에서 `retry`를 저장해, DOM 커밋 뒤 effect 전에 깨어난 `waitFor`가 오래된 함수를 읽는다. 저장을 `useLayoutEffect`로 바꾸면 12000회 중 0회. 제품 코드와 이번 변경의 결함이 아니다(이 작업은 인증 파일을 바꾸지 않음). 임시 파일은 삭제 |
| 자체 리뷰 반영 뒤 최종 코드 | 정적 검사, `npx vitest run --maxWorkers=4`, 빌드, 로컬 E2E-21(위와 같은 조건) | 0 / 0 / 107파일 2214건 통과 / 0 / 1건 통과(12.6s). 동작 변경은 하나다: 전체 수가 목록보다 적을 때 "1 / 0 페이지"로 보이던 것(1건 실패로 재현한 뒤 수정). 그 밖에 중복 상태·시각 형식 상수 정리, 로그인 사용자 조회·`none` 범위·조회 중 페이지 표시 확인 추가. E2E에 방향 문자와 `unicode-bidi: isolate` 적용 확인 추가 |
| 문서 검사 | `docs_lint.py`(개인 하네스) | 종료 코드 1, 오류 244건. 모두 `docs/comment` 등이 `FE-` ID를 참조할 때 나는 기존 검사기 한계다(검사기는 고치지 않음). 링크 오류 0. 새로 참조한 ID는 정의가 있는지 따로 확인 |
| CodeRabbit 1차 반영(E2E-21) | 첫 댓글 조회가 끝나기 전에 댓글을 쓰면 첫 조회가 새 댓글을 읽어 빈 목록 확인이 실패할 수 있다는 지적. 첫 댓글 조회를 7초 늦추는 임시 코드로 수정 전후 비교 | 수정 전 1건 실패로 재현 → 빈 목록을 확인한 뒤 댓글을 쓰도록 고쳐 1건 통과. 임시 코드 제거 뒤 정적 검사 0 / 0, E2E-21 1건 통과. 제품 코드 변경 없음(Vitest·빌드 대상 코드는 앞 행과 같음) |
| 미실행 | — | 로컬 Full E2E 23건(④ 승인 범위는 E2E-21), GitHub CI(PR 이후) |

### 2026-12-17 CM-FE-02(Issue #195) 댓글 작성·수정·삭제 — 브랜치 `feature/195-frontend-comment-write`, 기준 커밋 8318bce + 작업 트리(커밋 전)

| 단계 | 명령·대상 | 결과 |
| --- | --- | --- |
| RED·GREEN 본문·키보드·요청 | `npx vitest run src/features/comment` | 모듈·함수 없음으로 3파일 실패(실행된 61건 중 28건) → 구현 뒤 4파일 100건 통과 |
| RED·GREEN 쓰기 화면 | `npx vitest run src/features/comment/CommentSection` | 입력창·버튼 없음으로 65건 실패, 기존 조회 19건 통과 → 구현 뒤 모두 통과. 이어서 다시 보내는 동안 이전 실패 안내가 남는 결함을 테스트로 재현(6건 실패)하고 고침 |
| 변이 확인(Vitest) | 방어 코드 9개를 하나씩 바꾸고 실행 뒤 되돌림 | 8개가 실패로 드러남: 실행 단계 중복 차단, 이전 요청 무시, 세대 변경 때 잠금 비우기·상태 폐기, 조회 중 수정이면 재조회, 빈 페이지 앞 이동, 전송 전 실패 판정, 409 재조회. 기다리는 동안 고친 내용의 폐기 1개는 잡지 못해 테스트를 더한 뒤 실패로 드러남 |
| 기존 테스트 간헐 실패 분석(이 작업에서 고치지 않음) | `BroadcastDetailPage.test.tsx`의 "확인 중에 방송을 바꾸면 이전 확인 응답으로 연결하지 않는다"를 임시 사본에서 반복(25회 × 동시 10개). 변경 전(8318bce)과 이 작업 트리를 번갈아 4회씩 | 전체 Vitest에서 2회 연속 실패해 분석했다. 변경 전 1,000회 중 134회, 이 작업 995회 중 146회 실패(회차별 12~73회 / 22~66회)로 차이가 뚜렷하지 않아 **이 작업과 무관한 기존 결함**으로 판단했다. 원인은 방송 5의 `/me`가 처리기에 닿기 전에 이동하면 방송 6의 요청이 첫 번째가 되어 끝나지 않는 응답을 받는 것이다. 이동 전에 `/me` 도착을 기다리면 변경 전 사본에서 250회 중 실패 0이었다. 수정은 별도 작업으로 분리했다 |
| 로컬 E2E-21·22(자체 리뷰 전) | CM-FE-01과 같은 실행 조건, `npx playwright test --grep "E2E-2[12]"` | E2E-21 실패. 네 번 실행해 모두 댓글 단계 전, `docker` CLI로 방송 상태를 바꾸는 준비 단계에서 제한 시간을 넘겼다(마지막은 전체 제한을 240초로 늘린 실행). Docker Desktop 업데이트 뒤 `docker ps` 한 번이 8~50초 걸리는 PC 환경 문제다. 바꾸지 않은 E2E-22는 첫 실행에서 같은 곳에서 실패하고 나머지 세 번은 통과 |
| 실제 Backend 확인(임시 E2E) | docker CLI 준비가 없는 READY 방송으로 만든 임시 시나리오. 실행 뒤 삭제 | 1건 통과(5.2s). 작성(E2E-21과 같은 `writeComment`·본문), 비로그인 표시와 로그인 링크, Shift+Enter 줄바꿈과 Enter 저장, 삭제, 320px 가로 넘침 없음을 확인 |
| 전체 Vitest | `npx vitest run` 2회 | 110파일 2350건. 1회는 `eslintBoundaries.test.ts` 1건이 5초 제한을 넘겨 실패, 1회는 전부 통과. 앞선 실행에서 `PasswordResetPage.test.tsx` 1건이 한 번 실패했으나 그 파일을 동시 8개로 16회 돌려도 재현되지 않았다(원인 미확인, 이 작업이 바꾼 코드를 쓰지 않음) |
| 정적 검사·빌드 | `npx eslint .`, `npx tsc -b --noEmit`, `npm run build` | 0 / 0 / 0(`check-dist: 가안 표지 없음`) |
| RED·GREEN 자체 리뷰 반영 | `npx vitest run src/features/comment` | 지적 5건을 테스트로 재현(6건 실패) → 고친 뒤 172건 통과: 폐기 확인 중에 고친 글이 사라짐, 확인 뒤 옛 본문으로 수정창이 열림, 확인창이 자리를 옮기며 포커스를 빼앗음, 누르고 있는 Enter가 줄을 바꿈, 자리를 옮긴 수정창의 버튼 포커스를 잃음 |
| 최종 코드 로컬 E2E-21·22(④ 승인 범위) | 같은 실행 조건과 기본 제한 시간(30초). PC 재부팅 뒤 `docker ps` 약 0.4초 | **2건 통과**(E2E-21 12.0s, E2E-22 9.0s) |
| 최종 코드 전체 검증 | `npx vitest run` 2회, `npx eslint .`, `npx tsc -b --noEmit`, `npm run build`. 위 채팅 테스트의 대기 추가를 넣은 상태로 실행했고, 그 뒤 분리하며 되돌렸다 | 111파일 2356건. 1회는 전부 통과, 1회는 `eslintBoundaries.test.ts`의 같은 1건이 5초 제한을 넘겨 실패 / 0 / 0 / 0(`check-dist: 가안 표지 없음`) |
| RED·GREEN CodeRabbit 리뷰 반영(aff5c8e 이후 작업 트리) | `npx vitest run src/features/comment` | 지적 3건을 테스트로 재현(6건 실패) → 고친 뒤 181건 통과: 서버의 본문 거부가 입력창과 연결되지 않음(`COMMON_BAD_REQUEST`는 본문 오류에서 제외), 폐기에 동의한 뒤 더 고친 내용이 사라짐, 저장 직후 화면이 다시 그려지기 전에 온 이전 조회가 저장한 본문을 덮음. 등록을 기다리는 동안 새 수정창이 열리지 않는 것은 기존 동작이며 테스트로 고정했다 |
| CodeRabbit 리뷰 반영 뒤 전체 검증 | `npx vitest run` 2회, `npx eslint .`, `npx tsc -b --noEmit`, `npm run build`, 로컬 E2E-21·22 | 111파일 2365건 2회 모두 통과 / 0 / 0 / 0 / 2건 통과(12.0s, 7.8s). 그 뒤 함수 이름 두 개를 바꾸고 E2E를 뺀 검사를 한 번 더 실행해 같은 결과를 확인했다 |
| 미실행 | — | 로컬 Full E2E, Backend 빌드(Backend 무변경), GitHub CI(PR 이후) |

### 2026-12-17 main CI 확인(CM-FE-02 이월) — main 959f2c5(PR #196)

| Workflow | Run | 결과 |
| --- | --- | --- |
| Frontend CI | 50063505548 | 성공 |
| Backend CI | 50063505363 | 성공 |
| E2E CI | 50063505399 | 성공 |

### 2026-12-18 CM-FE-06(Issue #201) 댓글 작성의 예상 회원 전송과 불일치 처리 — 브랜치 `feature/201-frontend-comment-expected-member`, 기준 커밋 959f2c5 + 작업 트리(커밋 전)

| 단계 | 명령·대상 | 결과 |
| --- | --- | --- |
| RED | `npx vitest run src/features/comment src/app/pages/BroadcastDetailPage.memberMismatch.test.tsx` | 194건 중 7건 실패, 모두 기능 없음 때문: `expectedMemberId` 미전송, 409가 결과 불명으로 분류, 재인증 보고 없음, 전용 안내 없음 |
| GREEN | 같은 명령에 `src/features/auth`·`src/features/withdrawal`과 로그아웃·탈퇴 화면 테스트 추가 | 32파일 628건 통과, `npx tsc -b --noEmit`·`npx eslint` 0 |
| 변이 확인(Vitest) | 방어 코드 6개를 하나씩 바꾸고 실행 뒤 되돌림 | 6개 모두 실패로 드러남: 인증 전환 여부를 보지 않고 안내, 다시 로그인해도 안내 유지, 이전 요청 무시 제거, 이전 포커스 위치를 보지 않고 로그인 링크로 이동, 본문 오류가 섞여도 회원 ID 오류로 분류, 방송 상세의 방송별 `key` 제거 |
| 변이 확인(전송 차단) | 자체 리뷰 지적 확인. `csrfToken.ts`의 signal 취소, `apiClient.ts`의 세대 확인, 전송에 걸린 세대 signal을 차례로 끄고 CSRF 준비 중 세대 변경 테스트 실행 뒤 되돌림 | 앞의 둘만 끄면 셋째가 막아 POST가 나가지 않음(통과). 셋 모두 끄면 POST가 나가 테스트 실패. 대기를 늘리지 않은 원래 테스트로 회귀를 잡는다 |
| 하위 호환(현재 Backend) | CM-FE-02와 같은 실행 조건(`vite preview` 4173, HIBP·OIDC 스텁), 이 브랜치의 Backend(959f2c5, main 3ce05f1과 Backend 같음), `npx playwright test --grep "E2E-21"` | 1건 통과(15.3s). `expectedMemberId`가 실린 작성 요청을 Backend가 201로 저장하고 작성자가 로그인 회원이다. 이전 `yhs-e2e` 컨테이너의 Volume을 유지해 이전 테스트 데이터가 남은 상태였다. 끝난 뒤 컨테이너는 중지 |
| 전체 Vitest(자체 리뷰 전) | `npx vitest run --maxWorkers=4` | 첫 실행에서 `BroadcastDetailPage.test.tsx` 2건 실패: 작성 본문 기대값이 `{ content }`뿐이었다. 기대값에 `expectedMemberId`를 더한 뒤 112파일 2378건 통과 |
| 자체 리뷰 반영 뒤 최종 코드 | `npx tsc -b --noEmit`, `npx eslint .`, `npx vitest run --maxWorkers=4`, `npm run build` | 0 / 0 / 112파일 2378건 통과 / 0(500kB 초과 청크 경고, `check-dist: 가안 표지 없음`). 반영은 주석·테스트 제목·문서뿐이다 |
| RED·GREEN CodeRabbit 1차 반영(f04edc7 이후 작업 트리) | `npx vitest run src/features/comment/CommentSection.write.test.tsx -t "화면을 떠나도"` → `npx vitest run src/features/comment src/app/pages/BroadcastDetailPage.memberMismatch.test.tsx` | 등록을 기다리는 동안 화면을 떠나면 불일치 409의 재인증 알림이 생략되는 결함을 1건 실패로 재현(`expected [] to deeply equal [ [ 1, 'reauthRequired' ] ]`) → 알림을 화면 수명과 분리해 7파일 195건 통과. 작성 주체 확인 조건을 빼는 변이는 "인증 세대가 바뀐 뒤 도착한 불일치" 테스트가 실패로 잡음 |
| CodeRabbit 1차 반영 뒤 전체 검증 | `npx tsc -b --noEmit`, `npx eslint .`, `npx vitest run --maxWorkers=4`, `npm run build` | 0 / 0 / 112파일 2379건 통과 / 0(`check-dist: 가안 표지 없음`). E2E는 다시 실행하지 않음(작성 성공 경로 무변경) |
| CodeRabbit 1차 반영의 자체 리뷰 반영(주석·테스트 제목만) | `npx tsc -b --noEmit`, `npx eslint src/features/comment`, `npx vitest run src/features/comment src/app/pages/BroadcastDetailPage.memberMismatch.test.tsx` | 0 / 0 / 7파일 195건 통과. 전체 Vitest·빌드는 동작 변경이 없어 다시 실행하지 않음(사용자 지시) |
| 미실행 | — | 실제 Backend의 409·저장 차단·재인증 전환 통합 검증(Issue #200), 로컬 Full E2E(④ 승인 범위는 E2E-21), GitHub CI(PR 이후) |

### 2026-12-18 CM-BE-06(Issue #200) E2E-21 회원 불일치 단계 추가 — 브랜치 `feature/200-comment-expected-member`, 기준 커밋 d46bc6f(main 9bbac45 병합) + 작업 트리(커밋 전)

[FE-D191](decisions.md#1-확정-결정) (2)의 실제 Backend 통합 검증이다. 다른 회원이 로그인한 context의 인증 쿠키를 소유자 페이지에 넣어 불일치를 만들고, 탭 사이 동기화 코드와 Backend 응답은 바꾸지 않았다.

| 단계 | 명령·대상 | 결과 |
| --- | --- | --- |
| 정적 검사 | `npx tsc -b --noEmit`, `npx eslint e2e/chat.spec.ts`와 주석을 고친 3개 파일 | 0 / 0 |
| 실행 산출물 | Backend는 16:29 `:modules:comment:test :app:build` 실행의 `:app:bootWar`가 만든 war(그 실행은 chat 부하 테스트의 Redis 포트 충돌로 실패, [comment regression-log](../../comment/regression-log.md)). 16:46 재실행(성공)에서 `:app:bootWar`가 UP-TO-DATE였고 그 뒤 `backend` 소스 변경이 없음을 확인. Frontend는 `dist`가 없어 `npm ci` 뒤 `npm run build`(0, `check-dist: 가안 표지 없음`) | 현재 구현과 같은 산출물 |
| 실행 조건 | CI와 같은 값(`vite preview` 4173, HIBP·OIDC 스텁, `java -jar` war)과 이 PC의 메일 호스트 이름 설정. 이전 작업이 남긴 `yhs-e2e` 컨테이너를 다시 시작해 썼고(DB 비밀번호만 이번 값으로 바꿈) 끝난 뒤 중지 | `oidc-env-check: passed=True`, HIBP 스텁 `ok=6 unexpected=0` |
| 정상 Backend | `npx playwright test --grep "E2E-21"` | 1건 통과(23.9s). 자체 리뷰에서 비로그인 화면의 미저장 확인이 응답을 기다리지 않아 실패할 수 없음을 찾아, 실제 목록 응답으로 판정하게 고친 뒤 아래에서 다시 실행 |
| 민감도 확인 | `CommentCreateService`의 일치 검사를 끈 war를 따로 만들어(소스는 바로 되돌리고 해시로 확인) Backend를 바꿔 띄움. 18080 포트의 프로세스가 그 war인지, war 안 클래스에 불일치 오류 참조가 없는지 확인한 뒤 같은 명령 | 의도한 실패: `Expected: 409, Received: 201`(불일치 단계) |
| 복구 뒤 정상 Backend | 원래 war로 다시 띄우고 18080 포트의 프로세스를 확인한 뒤 같은 명령 | 1건 통과(17.9s) |
| 자체 리뷰 반영 뒤 정상 Backend | 미저장 판정을 비로그인 화면의 목록 응답(`totalElements` 1, 거부된 본문 없음)으로 바꾸고 단언 메시지를 나눈 뒤, 같은 실행 조건에서 18080 포트의 프로세스가 원래 war인지 확인하고 같은 명령 | 1건 통과(14.8s), HIBP 스텁 `ok=2 unexpected=0`. 끝난 뒤 프로세스·컨테이너 중지 |
| 미실행 | — | GitHub CI(PR), 로컬 Full E2E(승인 범위는 E2E-21. [test-spec](../test-spec.md) 3장 5번 "Commit 전 Full 1회"와 다르다), Vitest(운영 코드는 주석만 바뀜) |

로그인이 1회 늘어 E2E-21이 7.5~15s에서 18~24s가 됐다(테스트 제한 30s). Full 한 실행의 로그인 1차 인증은 30회로 IP 제한(10분 30회, 수치 원본 MB-D018)에 닿는다([test-spec](../test-spec.md) 3장 5번 갱신).
한계: 쿠키는 인증 쿠키 2개만 바꾸고 CSRF 쿠키는 소유자 것을 쓴다. 실제 다른 탭의 로그인은 CSRF 쿠키도 바꿀 수 있다. 실행 환경은 [test-spec](../test-spec.md) 3장 3·7번의 `down -v` 대신 기존 컨테이너를 다시 시작하고 중지했다.

### 2026-12-19 CM-FE-03(Issue #210) Comment 독립 E2E·방송 상세 통합 검증 — 브랜치 `feature/210-frontend-comment-e2e`, 기준 커밋 2637a7b + 작업 트리(커밋 전)

| 단계 | 명령·대상 | 결과 |
| --- | --- | --- |
| RED·GREEN Fixture | `npx vitest run e2e/support/dbFixture.test.ts` | `insertComments` 없이 새 테스트 7건 실패(`insertComments is not a function`), 기존 23건 통과 → 구현 뒤 30건 통과 |
| 정적 검사 | `npm run typecheck`, `npm run lint` | 오류 0 / 0 |
| 전체 Vitest | `npm test` | 1회차 2건 실패(Backend war 빌드와 동시 실행, 출력을 잘라 받아 실패한 테스트 이름 미확인), 2·3회차 통과(3회차 112파일 2386건). 바꾼 파일 중 Vitest 대상은 `dbFixture.test.ts`뿐이다 |
| 로컬 E2E 실행 조건 | CI와 같은 값(`java -jar` war, `vite preview` 4173, HIBP·OIDC 스텁)과 이 PC의 메일 호스트 이름 설정(`SPRING_APPLICATION_JSON`). 기존 `yhs-e2e` 컨테이너를 다시 시작해 썼고(Volume 유지, DB 비밀번호만 이번 값) 끝난 뒤 중지 | `oidc-env-check: passed=True` |
| 무효 실행 | 같은 시각에 다른 작업(Issue #209)이 같은 E2E 포트·컨테이너를 쓰고 있어 이 작업의 Backend·preview가 뜨지 못하고 Playwright가 그 작업의 서버에 붙음 | 결과를 쓰지 않는다 |
| 무효 실행 | 메일 호스트 이름을 환경변수 이름(`SPRING_MAIL_PROPERTIES_...`)으로 넘겨 적용되지 않음. 로그인 뒤 OTP 화면이 10초 안에 뜨지 않아 4건 실패 | `SPRING_APPLICATION_JSON`으로 바꾸고 다시 실행 |
| 로컬 E2E(④ 승인 범위) | `npx playwright test e2e/broadcast.spec.ts e2e/chat.spec.ts --grep "E2E-(17\|18\|19\|21)"` | **4건 통과(44.5s)**: E2E-17 11.3s, E2E-18 9.2s, E2E-19 12.2s, E2E-21 10.1s. HIBP 스텁 `ok=6 unexpected=0` |
| 민감도 | E2E-18의 예상 순서를 오래된 순으로 바꿔 `--grep "E2E-18"` | 기대대로 실패(`1페이지 응답: 최신순 20건`). 원본 복원 뒤 파일 해시 일치, `frontend/src` diff 0 |
| 자체 리뷰 반영 뒤 | 두 번째 페이지가 채팅 `BROADCAST_DELETED` 알림(FE-D163 (3))으로 먼저 화면을 끝낼 수 있어 그 알림도 POST 판정 뒤까지 보관하도록 E2E-17을 고침, 댓글 수 0건 단위 테스트 추가 | `dbFixture.test.ts` 31건 통과, typecheck·lint 오류 0, 전체 Vitest 112파일 2387건 통과, `npm run build` 성공 |
| 로컬 E2E 재실행 | 같은 조건·명령 | **4건 통과(39.0s)**: E2E-17 9.7s, E2E-18 7.3s, E2E-19 9.6s, E2E-21 10.0s. 클릭 전에 삭제 알림이 실제로 와서 보관됐다(`보관한 채팅 삭제 알림` 단언 통과). HIBP 스텁 `ok=6 unexpected=0` |
| 문서 검사 | 개인 하네스 `docs_lint.py`를 기준 커밋 2637a7b와 작업 트리에 각각 실행해 오류 목록 비교(도구 수정 없음) | 284 → 287. 늘어난 3건은 `docs/comment/PROGRESS.md` CM-FE-03 행의 FE-D195·FE-D196·FE-W35 "알 수 없는 접두어"로, 같은 행 형식의 CM-FE-01·02 행을 포함해 기준에 이미 224건 있는 유형이다(사용자 판정: 기존 형식 유지). 그 밖의 새 오류 0 |
| main 병합 뒤(7bfd84d, origin/main 3388b4e #209) | 충돌은 `dbFixture.test.ts` import 한 줄(양쪽 함수 모두 가져오도록 해결). `dbFixture` 단위, typecheck·lint, 전체 Vitest, `npm run build` | 40건 통과, 오류 0 / 0, 112파일 2396건 통과, 성공 |
| main 병합 뒤 로컬 E2E | 같은 조건·명령(Backend 변경 없어 같은 war) | **4건 통과(41.6s)**: E2E-17 11.9s, E2E-18 7.8s, E2E-19 10.5s, E2E-21 9.2s. HIBP 스텁 `ok=6 unexpected=0` |
| Bot 리뷰 반영(CodeRabbit, 042236f 뒤) | E2E-17이 댓글 목록만 보고 채팅 보류를 켜 채팅 연결이 늦으면 CONNECTED까지 붙잡혀 구독·삭제 알림이 없다는 지적. 대상 방송 토픽 SUBSCRIBE의 `receipt`와 같은 `receipt-id`의 RECEIPT를 본 뒤(제한 10s) 보류를 켜도록 고침 | typecheck·`eslint e2e/broadcast.spec.ts` 오류 0 / 0 |
| 지연 조건 전후 | 검증용 임시 변경으로 서버 CONNECTED를 3초 늦춰 `--grep "E2E-17"`(같은 실행 조건, 끝난 뒤 최종본 복원·파일 일치 확인) | 수정 전: **실패**(`보관한 채팅 삭제 알림` Expected > 0, Received 0, 10s 초과). 수정 후: **통과(9.3s)** |
| 반영 뒤 로컬 E2E | 최종본 `--grep "E2E-17"` | **통과(5.3s)**. HIBP 스텁 `ok=3 unexpected=0`. E2E-18·19·21, 전체 Vitest, `npm run build`는 바뀌지 않은 코드라 다시 돌리지 않음(사용자 지시) |
| 미실행 | — | 로컬 Full E2E, 병합 전 그 브랜치의 수동 실행(`workflow_dispatch`) FULL([FE-D195](decisions.md#1-확정-결정) (5)), GitHub CI |

로그인 수는 늘지 않았다(E2E-17·18 각 1, E2E-19 2, 새 E2E 없음). 실행 환경은 [test-spec](../test-spec.md) 3장이다.
