# frontend/broadcast — module

FE broadcast 모듈(broadcast Backend 계약(공개 방송 목록 등)을 쓰는 화면)의 설계·현재 상태다. FE 공통 구조·인증 기반·API Client·라우팅은 [공통 module.md](../module.md). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. To-Be 설계

| 구성 요소 | 설계 요지 | 근거 |
| --- | --- | --- |
| 공개 방송 목록 (BC-FE-01) | 공개 `/broadcasts`(인증 초기화를 기다리지 않음, 첫 화면·로그인 뒤 홈·앱 Header 링크). URL 쿼리(`keyword`, 1부터 `page`)가 조회 조건의 원본, 제출할 때 검색, 이동은 push·정규화는 replace. 상태 배지 글자·제목·닉네임·시작 시각, 수동 새로고침. 검색어는 Java strip 기준 검사, `none` 범위, 자동 재시도 없음, 늦은 응답 무시. 조회 중에는 마지막 성공 목록을 busy로 유지, 끝 버튼은 `aria-disabled`, 오류 때 포커스 이동 | [FE-D093](decisions.md#1-확정-결정)~[FE-D096](decisions.md#1-확정-결정), [FE-D098](decisions.md#1-확정-결정) |
| 공개 방송 상세 (BC-FE-02) | 공개 `/broadcasts/:id`(인증 초기화 대기 없음, 유효한 숫자 id만 요청), 목록 제목 링크·목록 복귀 링크. 상태 배지 글자 4종과 상태별 시각. 시청 영역은 [FE streaming module 2.4](../streaming/module.md#24-시청-플레이어st-fe-04-fe-w19-issue-122)가 원본이다. 채팅 패널(시청자 수 아래·방송 정보 위)은 [FE chat module 1.2](../chat/module.md#12-채팅-패널-ch-fe-02)가 원본이다(CH-FE-02 #158). READY·LIVE·INTERRUPTED 5초 polling(완료 뒤 예약·중첩 없음·탭 숨김 중단·ENDED 중지·실패 뒤 자동 재요청 없음)과 수동 새로고침. 재연결 남은 시간은 `reconnectDeadlineAt`−`Date.now()`(1초 갱신, 마감 절대 시각 병기), 0초 뒤 INTERRUPTED 유지·마감당 1회 조회. 404·갱신 실패 처리, 이탈·ID 변경 때 정리 | [FE-D100](../decisions.md#1-확정-결정)~[FE-D104](decisions.md#1-확정-결정) |
| 서버 상태 캐시 (RF-06 #226) | 목록·상세 응답은 TanStack Query 캐시 하나에만 두고, 화면별 조율(polling·마감 확인·포커스)은 기존 Hook·화면이 맡는다. 아래 1.1 | [FE-D198](../decisions.md#1-확정-결정), [RF-D023](../../refactoring/decisions.md#1-확정-결정) |

### 1.1 서버 상태 캐시 (RF-06)

[RF-D023](../../refactoring/decisions.md#1-확정-결정)의 적용 설계다(Issue #226 ④ 설계 세부).

- 목록: 조건마다 key가 다르다(`broadcastKeys.list`, 정규화한 `keyword`·`page`). 다시 들어오면 받아 둔 목록을 busy로 바로 보이고 1회 다시 조회한다
  (앱 기본값은 끈 `refetchOnMount`를 이 화면만 켠다).
  조회 중에는 마지막으로 보인 목록을 남기고(`keepPreviousData`), 실패하면 받아 둔 목록을 보이지 않는다.
- 상세·스튜디오: 같은 방송이면 진행 중 요청과 캐시(`broadcastKeys.detail`)를 함께 쓴다. 조회는 각 Hook이 정한 때에만 하고, 화면은 같은 key를
  자동 조회 없이 구독해 읽는다. 각 화면의 polling 예약·탭 숨김 중단·실패 뒤 멈춤은 서로 영향을 주지 않는다. 예약된 polling은 다른 소비자의 진행 중 요청을 함께 쓰지만,
  그 시점 뒤에 시작한 응답이 필요한 조회(탭 복귀·마감 확인·수동 새로고침·상태 확인)는 진행 중 요청을 새 요청으로 바꾼다(`fetchFreshDetail`, `cancelRefetch`). 바뀐 쪽 소비자도 새 요청의 결과를 받는다. 결과가 실패면 그 소비자도 자기 실패 규칙(멈춤)을 따른다. 진행 중 요청 공유와 같은 성질이고, 상세와 스튜디오는 다른 라우트라 같은 탭에서 동시에 마운트되지 않는다. 다시 들어오면 캐시를 보이지 않고 로딩부터 시작하며,
  그 첫 조회가 실패해도 이전 방문의 캐시를 정상 응답이나 송출 판단 근거로 쓰지 않는다.
- 취소: 화면을 떠난 Hook은 자기 차례만 끝낸다. 공유 요청은 그 key를 구독하는 소비자가 모두 떠날 때 Query가 취소한다(수동 참조 카운터 없음).
  StrictMode의 첫 마운트가 취소한 요청은 반영하지 않고, 정상 완료된 요청만 반영한다.
- 방송 부재 표시: 서버가 확정한 부재(상세·댓글 조회의 404 `BROADCAST_NOT_FOUND`, 댓글 쓰기의 같은 404, 채팅 `BROADCAST_DELETED`)만 상세 key에 부재 표시
  (`notFoundDetail`, 상세 Query 전용 판별 유니온)로 남긴다. 요청 취소는 부재가 아니다. 삭제 확정은 공유 요청을 바로 취소하고(취소의 이전 상태 복원은 그 호출 안에서
  끝난다) 그 직후 표시를 넣어 이전 요청·예약된 polling이 덮지 못하게 한다. 진행 중 요청이 있던 소비자와 다음 polling을 기다리던 소비자 모두 구독으로 표시를 알고 멈춘다.
  들어올 때 이미 있던 표시(이전 방문)는 첫 조회를 막지 않는다. 이벤트 버스나 범용 구독 계층은 두지 않는다.
- 판정 근거: 서버가 확정한 방송 부재는 서버 상태라 화면 지역 상태로 두지 않는다는 RF-D023 (2)와 충돌하지 않는다. 표시 타입은 broadcast 상세 Query 안에서만 쓰고
  REST DTO·생성 타입·Parser·다른 feature에 퍼뜨리지 않는다(사용자 판정, 2026-12-21).

## 2. As-Is

기준 시점과 작업별 변경 요지는 [공통 module.md 2장](../module.md#2-as-is) 첫 문단을 따른다. 2026-12-05 FE 문서 구조 개편([FE-D090](../decisions.md#1-확정-결정) (3))으로 공통 문서에서 ID·본문·날짜를 바꾸지 않고 옮겼다(파일 위치가 바뀌어 상대 링크 경로만 조정).

- 공개 방송 목록(BC-FE-01, FE-D093~FE-D096), `src/features/broadcast/`:
  - `keywordRule.ts`: `javaStrip`(Java `Character.isWhitespace` 집합으로 앞뒤 제거. JS `trim()`과 달리 U+001C~U+001F는 지우고 U+00A0·U+2007·U+202F·U+FEFF는 남김)·
    `checkKeyword`(strip 뒤 비면 `none`, Cc·Cf 문자·150 code point 초과는 `invalid`). 짝 없는 서로게이트 거부는 Backend 규칙이 아니라 UTF-8 URL로 보낼 수 없는
    FE 직렬화 제약이다. 최종 판정은 Backend다.
  - `listQuery.ts`: `readListQuery`(URL 쿼리 → `{keyword, page}`, 값은 첫 번째 것, page는 1부터. `^[0-9]+$`가 아니거나 1 미만이거나 `MAX_PAGE`(107374183, Backend의
    `(page−1)×20 ≤ Integer.MAX_VALUE`)를 넘으면 1(앞자리 0은 같은 숫자), 규칙을 어긴 keyword는 해제, 앞뒤 공백은 strip. page·keyword가 표준 표기(기본값 생략·하나만·
    앞자리 0 없음)와 다르면 그 둘만 고친 `normalized`(다른 쿼리 유지), FE-D098 (2))·`toSearchParams`(1페이지·검색어 없음은 생략)·
    `toListReturnState`·`listPathFromState`(상세로 넘기는 history state `{ listSearch }`를 만들고 읽는 한 곳. `listSearch`가 `?`로 시작할 때만 그 조건의 목록, 아니면 `/broadcasts`, FE-D101 (3)).
  - `broadcastApi.ts`: `fetchPublicBroadcasts`(GET `/v1/broadcasts`, `none` 범위, `page`는 URL page−1, `keyword`는 있을 때만, `size`는 보내지 않음)·`isInvalidListInput`
    (400 `COMMON_INVALID_INPUT`)·`parsePublicBroadcastPage`(200만, status는 LIVE·INTERRUPTED만, id·ownerId 양의 안전한 정수, 시각은 공용 `parseIsoInstant`(FE-D043, UTC `Z`만,
    원문 문자열 유지, nullable 3개는 null 허용),
    `page`가 요청과 같음, size 1~100, 항목 수 ≤ size, totalPages = ceil(totalElements / size). 어긋나면 던져 `invalid-response`).
  - `BroadcastSearchForm.tsx`(제출할 때만 검사, 위반이면 요청하지 않고 `aria-invalid`·`aria-describedby`·`role="alert"` 오류와 입력 칸 포커스, 서버 400도 같은 문구·포커스,
    입력을 고치면 오류를 지움. 같은 검색어로 다시 제출하면 편집 표시를 지워 다시 받은 서버 400을 보이고, 다른 검색어면 이전 400을 다시 띄우지 않음), `BroadcastList.tsx`(조회 중 `aria-busy`, 응답 순서대로 상태 배지 글자·제목·닉네임·`<time dateTime>` 시작 시각, 제목은 상세 링크 `/broadcasts/{id}`이고 `toListReturnState` 결과를 history state로 넘김(BC-FE-02, FE-D101 (3))), `broadcastText.ts`,
    `broadcastDisplay.ts`(목록·상세 공용 시각 형식 `BROADCAST_TIME_FORMAT`(`Intl` ko-KR 날짜·시:분)과 상태 배지 스타일 `STATUS_BADGE`), `BroadcastList.module.css`.
  - `broadcastQueries.ts`(RF-06, 1.1): `broadcastKeys`(`['broadcast','list',{keyword,page}]`·`['broadcast','detail',id]`), `broadcastListQuery`(값은 응답과 그 조건)·`broadcastDetailQuery`·`fetchFreshDetail`(진행 중 요청을 새 요청으로 바꾸는 상세 조회)
    (응답마다 새 객체, `structuralSharing: false`), 부재 표시 `notFoundDetail`·`isDetailNotFound`. 공개 진입점(`index.ts`)으로 내보내지 않는다.
  - `src/app/pages/BroadcastListPage.tsx`(+`BroadcastListPage.module.css`): `useSearchParams`가 조회 조건의 원본이다. `normalized`가 있으면 `<Navigate replace>`만 하고 조회하지 않는다(`enabled: false`). 검색·페이지 이동은
    `setSearchParams`(push), 같은 조건으로 다시 제출하면 새로고침과 같이 다시 조회한다(`refetch`, 진행 중 요청은 취소). 조회는 `useQuery(broadcastListQuery)`이고 응답은 캐시에만 둔다.
    조건이 바뀌면 이전 조건의 요청을 취소하고, 취소한 요청의 결과는 반영하지 않는다. 400 `COMMON_INVALID_INPUT`은 입력 오류, 그 밖의 실패는 오류 안내와
    `다시 시도`(자동 재요청 없음, `canceled`는 abort로만 생겨 반영 안 됨). 빈 결과는 검색어 유무로 문구를 나누고, 2페이지 이상이 비면 목록이 바뀌었다는 안내와 첫 페이지
    링크를 보인다. 검색 폼은 URL keyword를 `key`로 받아 뒤로 가기 때 입력값을 다시 만든다.
    조회 중에는 마지막 성공 응답(Query의 이전 데이터, 다시 들어오면 그 조건의 캐시)의 목록·`n / N`을 busy로 남기고 항상 DOM에 있는 `role="status"`의 문구만 바꾼다(조회 중 로딩 문구, 받은 결과가 비었으면 빈 결과 안내, 그 밖은 빈 값, FE-D028). 빈 결과 문장은 이 영역에만 두고, 범위 밖이면 그 아래에 1페이지 링크만 보인다. 같은 URL 재조회(새로고침·다시 시도·같은 검색어 재제출)는 `refetch`가 진행 중 요청을 취소하고 새로 보낸다. 표시는 그 응답 기준, 이전·다음 이동은 URL의 현재
    page 기준(응답 전 연속 이동 가능), 끝 버튼은 `aria-disabled`(클릭 무시). 실패면 목록을 지우고 오류를 보이며, 결과 영역 안의 포커스가 사라졌으면(활성 요소가 문서 본문)
    `다시 시도` 또는 결과 영역(`tabIndex=-1`)으로 옮긴다(FE-D098 (1)).
  - 진입 링크: `PublicHome`·`ProtectedHome`·`AppLayout` Header의 `방송 보기`(`LAYOUT_TEXT.broadcastsLink`).
- 공개 방송 상세(BC-FE-02, FE-D100~FE-D104), `src/features/broadcast/`:
  - `detailId.ts`: `readBroadcastId`(`^[0-9]+$`이고 1 이상 `Number.MAX_SAFE_INTEGER` 이하만 `valid`, 앞자리 0은 같은 숫자로 `normalize`, 그 밖은 `invalid`. Backend `Long`보다 좁은 상한, FE-D101 (2)).
  - `broadcastApi.ts`: `fetchBroadcastDetail`(GET `/v1/broadcasts/{id}`, `none` 범위)·`parseBroadcastDetail`(200만, id는 요청 id와 같음, ownerId 양의 안전한 정수, description은 문자열 또는 null,
    status 4종만, 시각은 공용 `parseIsoInstant`. 상태별 필수 시각은 Backend 불변식 BC-D022 중 화면이 쓰는 것: LIVE·INTERRUPTED·ENDED 시작, INTERRUPTED 중단·마감, ENDED 종료. 어긋나면 `invalid-response`)·
    `isBroadcastNotFound`(404 `BROADCAST_NOT_FOUND`).
  - `useBroadcastDetail.ts`: 조회·갱신 hook(FE-D102~FE-D104). 요청은 한 번에 하나(진행 중이면 새 조회 안 함). 성공하면 READY·LIVE·INTERRUPTED는 응답 완료 5초 뒤(`DETAIL_POLL_MS`) 다음 조회를 `setTimeout`으로
    예약, ENDED·404는 멈춤. `visibilitychange`로 숨김 때 예약 해제, 복귀 때 즉시 조회(실패 상태·ENDED·404면 안 함). 복귀 때 요청(첫 조회 포함)이 진행 중이면 그 응답으로 대신하지 않고 `refetchAfterLoad`로 응답 뒤 1회
    조회(마감 확인과 겹치면 한 요청, 실패·404·ENDED·다시 숨김·이탈이면 안 함). 마감 확인: INTERRUPTED 마감이 지난 뒤 **시작한** 요청만 그 마감의 확인으로
    기록(`checkedDeadline`, 같은 마감 1회). 마감 순간(`shared/time/deadline.ts`의 `waitUntil`) 요청이 없고 탭이 보이고 실패가 아니면 즉시 조회, 요청이 진행 중이면 응답 뒤 여전히 같은 마감의
    INTERRUPTED일 때만 즉시 1회 조회(LIVE·ENDED·404·새 마감·실패면 안 함). 탭 숨김 중 마감은 조회하지 않고 복귀 조회가 확인을 겸함. 응답의 새 마감이 이미 지났으면 그 응답 뒤 즉시 1회 확인. `changedStatus`: 이전 응답과 상태가 달라진 성공 응답의 새 상태
    (첫 조회·같은 상태는 유지, 404면 null, id가 바뀌면 key 재마운트로 초기화). 실패하면 첫 조회는 `error`, 갱신은 마지막 정보 + `stale`이고
    시간·탭 복귀·마감으로 자동 조회하지 않음(수동 새로고침이나 시청 연결 실패 뒤의 상태 확인이 성공하면 재개). `checkStatus`는 시청 연결이 실패했을 때 상태를 1회 확인([FE-D126](../streaming/decisions.md#1-확정-결정)·[FE-D128](../streaming/decisions.md#1-확정-결정)). 채팅의 방송 상태 알림도 `checkStatus`를 부르고(`keepOnFailure`: 진행 중이던 조회가 실패해도 후속 조회를 1회 하고, 그 조회도 실패하면 멈춤) 삭제 알림은 `confirmDeleted`를 부른다. 진행 중 요청을 취소하고 404와 같은 최종 상태로 두어 늦은 응답·탭 복귀로 되살아나지 않는다(CH-FE-04 #172, [FE-D162](../chat/decisions.md#1-확정-결정)·[FE-D163](../chat/decisions.md#1-확정-결정)). 화면을 떠나면 타이머 해제, 그 뒤 결과는 반영 안 함. 공통 Client 기본 timeout(10초)을 넘긴 요청은 갱신 실패다.
    Query 공유(RF-06, 1.1): 예약 polling·첫 조회는 `queryClient.fetchQuery(broadcastDetailQuery)`, 탭 복귀·마감 확인·수동 새로고침·상태 확인은 `fetchFreshDetail`(진행 중 요청을 새 요청으로 바꿈), 화면은 같은 key를 `useQuery({ enabled: false })`로 읽는다. Hook 상태(`ViewState`)는 조율 상태만 갖고 방송 데이터는 캐시에서 읽는다.
    이 화면의 첫 성공 전에는 캐시를 보이지 않는다. 다른 소비자가 받은 응답(구독 데이터 변화)은 표시·`changedStatus`에만 반영하고 이 화면의 예약·멈춤은 바꾸지 않는다. 다만 그 응답이 ENDED면 직접 받은 ENDED처럼 예약과 기다리던 상태 확인을 끝낸다(끝난 방송을 다시 조회하지 않는다).
    조회가 돌려준 값이 조회 시작 때의 캐시 값 그대로이면(다른 소비자의 취소로 복원된 값) 응답이 아니므로 다음 차례를 이어 간다. 404면 부재 표시를 넣고, `confirmDeleted`는 공유 요청을 취소한 직후 표시를 넣는다.
  - `ReconnectCountdown.tsx`: 마감 `<time dateTime>`(ko-KR 날짜·시:분:초)과 `남은 시간 m분 s초`(`remainingUntil` = 마감 − `Date.now()`, 초 올림). polling과 별개 타이머로 남은 초가 바뀌는 순간에 맞춰
    다시 그림(effect 시점에 이미 지났으면 0ms tick으로 바로 0초 안내). 남은 시간은 live region 밖, 0초 뒤 안내만 상주 `role="status"`에 넣음(자동 갱신 중이면 확인 중, 갱신 실패로 멈췄으면 새로고침 안내, `autoRefresh`). 마감이 바뀌면 `key`로 새로 마운트.
  - `BroadcastDetailBody.tsx`: 배지 글자 4종(READY `방송 예정`·LIVE `방송 중`·INTERRUPTED `재연결 대기`·ENDED `방송 종료`, `STATUS_BADGE`, READY·ENDED는 테두리 배지)·닉네임·설명(null이면 생략)·상태별 시각
    (READY 등록, LIVE 시작, INTERRUPTED 시작·중단·마감, ENDED 시작·종료). 영상·미디어 영역 없음.
  - `src/app/pages/BroadcastDetailPage.tsx`: 공개 경로 `broadcasts/:id`(`router.tsx`, `RequireAuth` 밖). `normalize`면 `<Navigate replace>`(state 유지), `invalid`면 요청 없이 찾을 수 없음.
    방송별로 `key={id}` 마운트(`DetailSection`). 상주 `role="status"`는 첫 조회 중 로딩 문구, 그 뒤에는 `changedStatus`가 있을 때만 `방송 상태가 바뀌었습니다: {배지 글자}`(같은 상태·남은 시간 숫자는 넣지 않음, FE-D028).
    제목 `h1`은 `.header h1`(`min-width: 0`·`overflow-wrap: anywhere`)로 320px에서 줄바꿈(`BroadcastListPage.module.css`, 목록 제목과 공유). 새로고침·`다시 시도`는 요청 중 `aria-disabled`(클릭 무시, `RequestButton`). 404는 찾을 수 없음(갱신 중이면 상세 제거), 첫 조회 실패와 갱신 실패
    경고는 `role="alert"`와 `다시 시도`. `목록으로`는 `listPathFromState`.
- Broadcast 독립 E2E(BC-FE-03, [FE-D105·FE-D106](decisions.md#1-확정-결정)·[FE-D107](../decisions.md#1-확정-결정)), `frontend/e2e/`(공통 E2E 구성은 [공통 module.md 2장](../module.md#2-as-is)):
  - `broadcast.spec.ts`: E2E-16~E2E-19(모두 `@slow`, 테스트마다 새 계정). 방송 등록은 JSP 폼 제출로 하고 방송 ID는 목록의 수정 링크에서 읽는다. 상태 문구는 React 배지와 JSP 목록을 따로 상수로 둔다.
  - `support/dbFixture.ts`: SQL Fixture `applyBroadcastState`(그 테스트가 만든 READY 방송 1건을 LIVE·INTERRUPTED·ENDED로). 대상 확인·호출 방식·트랜잭션·불변식 확인 규칙의 원본은
    [FE-D105](decisions.md#1-확정-결정)(실행 대상 고정은 [FE-D108](decisions.md#1-확정-결정))이고, 구현은 셸 없는 `docker` CLI 인자 배열 + 상수 SQL(stdin)·psql 변수다. 단위 검증은 `support/dbFixture.test.ts`(Vitest, 가짜 실행기와 `spawn` 모킹, 실제 프로세스 없음).

## 3. 공개 API

- 다른 모듈이 import하는 공개 API는 없다. 화면 코드가 쓰는 공통 진입점은 [공통 module.md 3장](../module.md#3-공개-api).

## 4. 다른 모듈 의존

- broadcast Backend 공개 목록·상세 API 계약의 원본은 [broadcast module.md](../../broadcast/module.md)이다([BC-D026](../../broadcast/decisions.md#1-확정-결정), [BC-D031](../../broadcast/decisions.md#1-확정-결정)~[BC-D033](../../broadcast/decisions.md#1-확정-결정)). 이 화면의 사용 방식은 2장 `broadcastApi.ts` 항목.

## 5. 데이터 모델

- 서버 데이터 모델은 없다. 클라이언트 상태는 [공통 module.md 5장](../module.md#5-데이터-모델).
