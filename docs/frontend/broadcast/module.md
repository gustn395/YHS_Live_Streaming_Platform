# frontend/broadcast — module

FE broadcast 모듈(broadcast Backend 계약(공개 방송 목록 등)을 쓰는 화면)의 설계·현재 상태다. FE 공통 구조·인증 기반·API Client·라우팅은 [공통 module.md](../module.md). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. To-Be 설계

| 구성 요소 | 설계 요지 | 근거 |
| --- | --- | --- |
| 공개 방송 목록 (BC-FE-01) | 공개 `/broadcasts`(인증 초기화를 기다리지 않음, 첫 화면·로그인 뒤 홈·앱 Header 링크). URL 쿼리(`keyword`, 1부터 `page`)가 조회 조건의 원본, 제출할 때 검색, 이동은 push·정규화는 replace. 상태 배지 글자·제목·닉네임·시작 시각, 수동 새로고침. 검색어는 Java strip 기준 검사, `none` 범위, 자동 재시도 없음, 늦은 응답 무시. 조회 중에는 마지막 성공 목록을 busy로 유지, 끝 버튼은 `aria-disabled`, 오류 때 포커스 이동 | [FE-D093](decisions.md#1-확정-결정)~[FE-D096](decisions.md#1-확정-결정), [FE-D098](decisions.md#1-확정-결정) |

## 2. As-Is

기준 시점과 작업별 변경 요지는 [공통 module.md 2장](../module.md#2-as-is) 첫 문단을 따른다. 2026-12-05 FE 문서 구조 개편([FE-D090](../decisions.md#1-확정-결정) (3))으로 공통 문서에서 ID·본문·날짜를 바꾸지 않고 옮겼다(파일 위치가 바뀌어 상대 링크 경로만 조정).

- 공개 방송 목록(BC-FE-01, FE-D093~FE-D096), `src/features/broadcast/`:
  - `keywordRule.ts`: `javaStrip`(Java `Character.isWhitespace` 집합으로 앞뒤 제거. JS `trim()`과 달리 U+001C~U+001F는 지우고 U+00A0·U+2007·U+202F·U+FEFF는 남김)·
    `checkKeyword`(strip 뒤 비면 `none`, Cc·Cf 문자·150 code point 초과는 `invalid`). 짝 없는 서로게이트 거부는 Backend 규칙이 아니라 UTF-8 URL로 보낼 수 없는
    FE 직렬화 제약이다. 최종 판정은 Backend다.
  - `listQuery.ts`: `readListQuery`(URL 쿼리 → `{keyword, page}`, 값은 첫 번째 것, page는 1부터. `^[0-9]+$`가 아니거나 1 미만이거나 `MAX_PAGE`(107374183, Backend의
    `(page−1)×20 ≤ Integer.MAX_VALUE`)를 넘으면 1(앞자리 0은 같은 숫자), 규칙을 어긴 keyword는 해제, 앞뒤 공백은 strip. page·keyword가 표준 표기(기본값 생략·하나만·
    앞자리 0 없음)와 다르면 그 둘만 고친 `normalized`(다른 쿼리 유지), FE-D098 (2))·`toSearchParams`(1페이지·검색어 없음은 생략).
  - `broadcastApi.ts`: `fetchPublicBroadcasts`(GET `/v1/broadcasts`, `none` 범위, `page`는 URL page−1, `keyword`는 있을 때만, `size`는 보내지 않음)·`isInvalidListInput`
    (400 `COMMON_INVALID_INPUT`)·`parsePublicBroadcastPage`(200만, status는 LIVE·INTERRUPTED만, id·ownerId 양의 안전한 정수, 시각은 공용 `parseIsoInstant`(FE-D043, UTC `Z`만,
    원문 문자열 유지, nullable 3개는 null 허용),
    `page`가 요청과 같음, size 1~100, 항목 수 ≤ size, totalPages = ceil(totalElements / size). 어긋나면 던져 `invalid-response`).
  - `BroadcastSearchForm.tsx`(제출할 때만 검사, 위반이면 요청하지 않고 `aria-invalid`·`aria-describedby`·`role="alert"` 오류와 입력 칸 포커스, 서버 400도 같은 문구·포커스,
    입력을 고치면 오류를 지움. 같은 검색어로 다시 제출하면 편집 표시를 지워 다시 받은 서버 400을 보이고, 다른 검색어면 이전 400을 다시 띄우지 않음), `BroadcastList.tsx`(조회 중 `aria-busy`, 응답 순서대로 상태 배지 글자·제목·닉네임·`<time dateTime>` 시작 시각(`Intl` ko-KR 날짜·시:분), 상세 링크 없음), `broadcastText.ts`,
    `BroadcastList.module.css`.
  - `src/app/pages/BroadcastListPage.tsx`(+`BroadcastListPage.module.css`): `useSearchParams`가 조회 조건의 원본이다. `normalized`가 있으면 `<Navigate replace>`만 하고 조회하지 않는다. 검색·페이지 이동은
    `setSearchParams`(push), 같은 조건으로 다시 제출하면 새로고침과 같이 다시 조회한다. 결과는 요청 키(조건 + 다시 조회 횟수)와 함께 두고 키가 다른 결과는 보이지 않으며,
    조건이 바뀌거나 화면을 떠나면 이전 요청을 abort하고 abort된 요청의 결과는 반영하지 않는다. 400 `COMMON_INVALID_INPUT`은 입력 오류, 그 밖의 실패는 오류 안내와
    `다시 시도`(자동 재요청 없음, `canceled`는 abort로만 생겨 반영 안 됨). 빈 결과는 검색어 유무로 문구를 나누고, 2페이지 이상이 비면 목록이 바뀌었다는 안내와 첫 페이지
    링크를 보인다. 검색 폼은 URL keyword를 `key`로 받아 뒤로 가기 때 입력값을 다시 만든다.
    조회 중에는 마지막 성공 응답(`lastLoaded`)의 목록·`n / N`을 busy로 남기고 항상 DOM에 있는 `role="status"`의 문구만 바꾼다(조회 중 로딩 문구, 받은 결과가 비었으면 빈 결과 안내, 그 밖은 빈 값, FE-D028). 빈 결과 문장은 이 영역에만 두고, 범위 밖이면 그 아래에 1페이지 링크만 보인다. 같은 URL 재조회(새로고침·다시 시도·같은 검색어 재제출)도 요청 키의 다시 조회 횟수로 회차를 구분한다. 표시는 그 응답 기준, 이전·다음 이동은 URL의 현재
    page 기준(응답 전 연속 이동 가능), 끝 버튼은 `aria-disabled`(클릭 무시). 실패면 목록을 지우고 오류를 보이며, 결과 영역 안의 포커스가 사라졌으면(활성 요소가 문서 본문)
    `다시 시도` 또는 결과 영역(`tabIndex=-1`)으로 옮긴다(FE-D098 (1)).
  - 진입 링크: `PublicHome`·`ProtectedHome`·`AppLayout` Header의 `방송 보기`(`LAYOUT_TEXT.broadcastsLink`).

## 3. 공개 API

- 다른 모듈이 import하는 공개 API는 없다. 화면 코드가 쓰는 공통 진입점은 [공통 module.md 3장](../module.md#3-공개-api).

## 4. 다른 모듈 의존

- broadcast Backend 공개 목록 API 계약의 원본은 [broadcast module.md](../../broadcast/module.md)이다([BC-D031](../../broadcast/decisions.md#1-확정-결정)~[BC-D033](../../broadcast/decisions.md#1-확정-결정)). 이 화면의 사용 방식은 2장 `broadcastApi.ts` 항목.

## 5. 데이터 모델

- 서버 데이터 모델은 없다. 클라이언트 상태는 [공통 module.md 5장](../module.md#5-데이터-모델).
