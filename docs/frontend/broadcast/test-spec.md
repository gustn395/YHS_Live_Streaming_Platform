# frontend/broadcast — test-spec

FE broadcast 모듈 화면의 요구사항·합격 기준(`FE-T###`) 원본이다. 공통 요구사항·E2E 실행 절차·FE 전체 집계는 [공통 test-spec.md](../test-spec.md). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 요구사항과 합격 기준

"테스트" 칸은 `frontend/src/` 기준 테스트 파일이다. 2026-12-05 FE 문서 구조 개편([FE-D090](../decisions.md#1-확정-결정) (3))으로 공통 문서에서 ID·본문·날짜를 바꾸지 않고 옮겼다(파일 위치가 바뀌어 상대 링크 경로만 조정).

| ID | 요구사항 | 합격 기준 | 근거 | 테스트 |
| --- | --- | --- | --- | --- |
| FE-T080 | 공개 방송 목록 조회·표시 | `/broadcasts`는 비로그인·로그인 상태 모두 `GET /api/v1/broadcasts`를 `none` 범위로 1건 조회하고 목록을 보인다(로그인 상태에서도 인증 상태 변화 없음). 항목은 제목·방송자 닉네임·상태 배지(LIVE `방송 중`, INTERRUPTED `재연결 대기`, 글자로 구분)·시작 시각이고 순서는 응답 순서 그대로. `새로고침` 버튼은 현재 조건으로 다시 조회. LIVE·INTERRUPTED가 아닌 status가 있으면 응답 형식 오류 안내. 상세 링크·남은 시간·자동 갱신 없음 | FE-D093, FE-D095, FE-D096 | `app/pages/BroadcastListPage.test.tsx`(목록 조회·표시) |
| FE-T081 | 방송 검색·클라이언트 검증 | 검색은 버튼·Enter 제출 때만 요청하고 새 검색은 1페이지(`page=0`). 앞뒤 공백은 Java `String.strip()` 기준으로 제거: U+00A0·U+FEFF는 제거하지 않고 판정에 남기며, U+001C~U+001F·U+3000 등 `Character.isWhitespace` 문자는 제거한다. 제거 뒤 빈 값이면 `keyword` 없이 전체 목록, 150 code point(이모지 1자=1) 초과·Cc·Cf 포함이면 요청 0건·입력 오류(라벨·`aria-invalid`·`aria-describedby` 연결, `role="alert"`, 입력 칸 포커스, FE-D028). 서버 400 `COMMON_INVALID_INPUT`(MSW)도 같은 입력 오류 안내·포커스. 입력을 고치면 오류를 숨기고, 같은 검색어로 다시 제출해 다시 받은 400은 다시 보이며, 다른 검색어 제출 때는 이전 400을 다시 띄우지 않는다 | FE-D094, FE-D096, FE-D098, BC-D032 | `app/pages/BroadcastListPage.test.tsx`(검색), `features/broadcast/keywordRule.test.ts` |
| FE-T082 | 방송 목록 페이징·URL | URL `?keyword=…&page=N`(N은 1부터)이 원본: API `page=N−1`·`size` 미지정(기본 20). 검색·이전·다음은 history push(뒤로 가기로 이전 조건 복원, 새로고침에도 유지), 10진 숫자가 아니거나(소수·지수·`Infinity`·부호·앞뒤 공백 포함) 1 미만이거나 107374183을 넘는 page는 1로, 규칙 위반 keyword는 해제로 replace(기록 1개 늘지 않음). 앞자리 0은 같은 숫자로(`page=02` → `page=2`, `page=01`·`page=1`은 생략), page·keyword 중복은 첫 값 하나로 replace하고 다른 쿼리는 유지. `n / N 페이지` 표시, 첫 페이지 `이전`·마지막 페이지 `다음`은 `aria-disabled`(누른 버튼 포커스 유지, 눌러도 요청 없음). 조회 중에는 마지막 성공 응답의 목록·`n / N`을 `aria-busy`로 남기고 `role="status"` 로딩 안내, 응답 전 연속 이동은 URL 기준으로 이어지고 마지막 요청 결과만 보인다. 이동한 페이지 조회가 실패하면 이전 목록·페이지 표시를 지우고 오류 안내, 포커스는 `다시 시도`. 요청 페이지가 전체 페이지를 넘어 빈 결과면 목록이 바뀌었다는 안내와 1페이지 링크 | FE-D094, FE-D096, FE-D098 | `app/pages/BroadcastListPage.test.tsx`(페이징·URL), `features/broadcast/listQuery.test.ts` |
| FE-T083 | 방송 목록 오류·빈 결과 | 5xx·Network Error·Timeout(공통 Client 실패 대체)·응답 형식 오류는 오류 안내와 `다시 시도` 버튼, 자동 재요청 0건. `다시 시도`는 같은 조건으로 1건. 401·403 응답도 인증 상태·인증 세대 불변, Refresh·`/me` 요청 0건. 결과 0건이면 검색어 없을 때 `진행 중인 방송이 없습니다`, 있을 때 `검색 결과가 없습니다`. 빈 결과 안내(범위 밖 안내 포함)는 상주 `role="status"` 영역에 한 번만 보이고 알린다. 결과가 있으면 status는 빈 값(FE-D028) | FE-D096, FE-D007, FE-D010 | `app/pages/BroadcastListPage.test.tsx`(오류·빈 결과), `features/broadcast/broadcastApi.test.ts`(계약·응답 검사) |
| FE-T084 | 방송 목록 늦은 응답 무시 | 검색·페이지를 바꿔 요청이 겹칠 때(MSW로 첫 응답을 늦춤) 늦게 도착한 이전 요청의 결과·오류가 최신 요청의 결과를 덮어쓰지 않는다. 화면을 떠난 뒤 도착한 응답도 상태를 바꾸지 않는다. 같은 URL 재조회도 회차를 구분해 앞선 회차 응답을 반영하지 않고 마지막 목록을 busy로 둔다. | FE-D096 | `app/pages/BroadcastListPage.test.tsx`(늦은 응답 무시) |
| FE-T085 | 방송 목록 진입 링크 | 첫 화면 `/`, 로그인 뒤 홈 `/app`, 앱 레이아웃 Header에 `방송 보기` 링크가 있고 `/broadcasts`로 이동. `/broadcasts`는 인증 초기화를 기다리지 않고 공통 Header 없이 보인다 | FE-D093 | `app/pages/BroadcastListPage.test.tsx`(진입 링크) |
| M-04 | 방송 목록 실제 Backend 수동 확인 | 개발 서버 + 실제 Backend(main BC-BE-04 공개 목록 API)로 비로그인 `/broadcasts` 공개 조회, 정상 검색어 제출, 요청 쿼리 이름(`keyword`·`page`)과 응답 형식(items·page·size·totalElements·totalPages, 항목 필드)이 FE 처리와 맞는지 Network 탭에서 확인한다. LIVE·INTERRUPTED 데이터를 만들 수 없으면 빈 결과 화면까지만 확인하고 그 사실을 적는다. 400 화면은 MSW(FE-T081)가 근거다. 하지 않았으면 PASS로 적지 않는다 | FE-D097 | 수동 |

## 2. 집계

- 요구사항 6건(FE-T080~FE-T085) + E2E 0건 + 수동 1건(M-04).
  FE 전체 집계(요구사항·E2E·수동·Vitest 수)는 [공통 test-spec.md 2장](../test-spec.md#2-집계), E2E 실행 절차는 [공통 test-spec.md 3장](../test-spec.md#3-e2e-실행-절차-fe-d039-fe-d040)이다.
