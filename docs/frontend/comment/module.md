# frontend/comment — module

FE comment 모듈(comment Backend 계약을 쓰는 화면)의 설계·현재 상태다. FE 공통 구조·인증 기반·API Client·라우팅은 [공통 module.md](../module.md). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. To-Be 설계

### 1.1 공개 댓글 목록 (CM-FE-01)

공개 방송 상세(`/broadcasts/:id`)에 두는 읽기 전용 영역이다. Backend 계약은 [comment module](../../comment/module.md) 1.4이고 바꾸지 않는다. 작성·수정·삭제는 1.2다.

| 구성 | 설계 | 근거 |
| --- | --- | --- |
| 위치 | 방송 상세의 맨 아래(후원 영역 다음, 후원 영역이 없는 READY에서는 방송 정보 다음), 네 방송 상태 모두 | [FE-D176](decisions.md#1-확정-결정), [FE-D225](../donation/decisions.md#1-확정-결정) |
| 조회 | 공통 API Client, 인증 영향 범위 `none`, 자동 재시도 없음 | [FE-D010](../decisions.md#1-확정-결정), [FE-D007](../decisions.md#1-확정-결정) |
| 상태 | 컴포넌트 지역 상태(페이지 포함), 이전 요청 취소·늦은 응답 무시 | [FE-D177](decisions.md#1-확정-결정), [FE-D181](../decisions.md#1-확정-결정) |
| 갱신·방송 삭제 | 첫 진입·페이지 이동·버튼과 쓰기 뒤(1.2)에만 조회. 방송 없음은 상위 화면에 알리기만 함 | [FE-D178](decisions.md#1-확정-결정) |
| 표시 | 일반 텍스트, 줄바꿈 유지, 표시 영역 격리, 수정된 댓글만 수정 시각 | [FE-D179](decisions.md#1-확정-결정) |
| 검증 | Vitest + E2E-21 확장(댓글·채팅 공존 확인) | [FE-D180](decisions.md#1-확정-결정) |

### 1.2 댓글 작성·수정·삭제 (CM-FE-02)

1.1의 댓글 영역에 더한다. Backend 계약은 [comment module](../../comment/module.md) 1.4·1.5이고 바꾸지 않는다.

| 구성 | 설계 | 근거 |
| --- | --- | --- |
| 요청 | 공통 API Client, 인증 영향 범위 `session`, 상태 변경 요청의 자동 재전송 없음 | [FE-D010](../decisions.md#1-확정-결정), [FE-D047](../decisions.md#1-확정-결정) |
| 입력 | 목록 위 작성창, 댓글 자리의 수정창, 비로그인 로그인 링크, 환경별 키보드 등록 | [FE-D182](decisions.md#1-확정-결정) |
| 본문 검증 | 작성·수정이 함께 쓰는 Comment 전용 정규화·검증 | [FE-D182](decisions.md#1-확정-결정), [CM-D008](../../comment/decisions.md#1-확정-결정) |
| 목록 갱신 | 작성 1페이지 재조회, 수정 해당 댓글 교체, 삭제 현재 페이지 재조회 | [FE-D183](decisions.md#1-확정-결정) |
| 결과 판정 | 결과 불명과 명시적 거부 구분, 중복 실행 차단, 이전 방송·인증 세대의 늦은 응답 무시 | [FE-D184](decisions.md#1-확정-결정) |
| 삭제·충돌 | 댓글 자리 확인, 409·404 처리 | [FE-D185](decisions.md#1-확정-결정) |
| 수정 상태 | 목록 항목과 분리, 대상이 페이지에 없으면 목록 위에 표시 | [FE-D186](decisions.md#1-확정-결정) |
| 검증 | Vitest + E2E-21의 댓글 준비를 작성 화면으로 교체 | [FE-D187](decisions.md#1-확정-결정) |

### 1.3 댓글 작성의 회원 일치 (CM-FE-06)

1.2의 작성 요청에 더한다. 계약은 comment 결정 [CM-D024](../../comment/decisions.md#1-확정-결정)가 원본이다.

| 구성 | 설계 | 근거 |
| --- | --- | --- |
| 전송 | 작성 본문에만 `expectedMemberId`. 작성창의 인증 세대와 묶인 회원 ID를 쓰고 따로 비교하지 않음 | [FE-D189](decisions.md#1-확정-결정) |
| 불일치 | 명시적 거부로 분류하고 공통 인증의 재인증 필요 전환에 알리기만 함 | [FE-D190](decisions.md#1-확정-결정) |
| 안내 | 로그인 안내 자리의 전용 안내. 상태는 Comment 안에서 관리 | [FE-D190](decisions.md#1-확정-결정) |
| 검증 | Vitest + E2E-21의 작성 요청 본문 확인과 실제 Backend의 불일치 거부(409·미저장·재인증 필요 전환·다시 보내지 않음) 확인 | [FE-D191](decisions.md#1-확정-결정) |

### 1.4 Comment 독립 E2E (CM-FE-03)

제품 코드를 바꾸지 않고 실제 Backend로 1.1~1.3을 확인한다. 합격 기준은 [FE-T113](test-spec.md#1-요구사항과-합격-기준)이다.

| 구성 | 설계 | 근거 |
| --- | --- | --- |
| 배치 | 새 E2E·로그인 없이 기존 E2E 확장. 수정·삭제·삭제된 방송 차단은 E2E-17, 상태별 이용·페이지 넘김은 E2E-18, 작성자 권한은 E2E-19, 조회·작성은 E2E-21 | [FE-D195](decisions.md#1-확정-결정) |
| 권한 | 다른 회원 화면에 수정·삭제 수단 없음만 확인. 권한 거부 응답은 Backend 테스트 | [FE-D195](decisions.md#1-확정-결정) (3) |
| 페이지 데이터 | E2E 전용 SQL Fixture(소유자 댓글 21건, 고정 간격의 과거 작성 시각), 같은 방송이면 상태별 작성보다 먼저 검증 | [FE-D196](decisions.md#1-확정-결정) |
| 실행 | `@slow`(PR 제외), 병합 전 수동 실행 FULL | [FE-D195](decisions.md#1-확정-결정) (5) |

### 1.5 서버 상태 캐시 (RF-06)

[RF-D023](../../refactoring/decisions.md#1-확정-결정)의 적용 설계다(Issue #226 ④ 설계 세부). 조회 시점과 쓰기 결과 판정(1.1~1.3)은 바꾸지 않고, 응답을 둘 곳만 TanStack Query 캐시로 옮긴다.

| 구성 | 설계 | 근거 |
| --- | --- | --- |
| key | `['comment','list',방송 ID,페이지]`, 방송 prefix `['comment','list',방송 ID]`로 그 방송의 페이지만 고른다 | [RF-D023](../../refactoring/decisions.md#1-확정-결정) (4) |
| 다시 들어옴 | 같은 방송이면 받아 둔 첫 페이지를 조회 중으로 바로 보이고 1회 다시 조회한다. 다른 방송의 댓글은 보이지 않는다. 첫 조회가 실패하면 받아 둔 목록을 보이지 않는다 | [RF-D023](../../refactoring/decisions.md#1-확정-결정) (3) |
| 작성·삭제 뒤 | (6)의 prefix 무효화를 이렇게 적용한다: 그 방송의 비활성 페이지 캐시는 지우고(조회 중인 페이지 제외), 보이는 페이지는 FE-D183 재조회가 바꾼다. 무효화 표시만 하면 다시 들어올 때 작성 전 목록이 잠깐 보이므로 지운다. 다른 방송의 캐시는 그대로다 | [RF-D023](../../refactoring/decisions.md#1-확정-결정) (6) |
| 수정 뒤 | 진행 중 조회가 있으면 먼저 취소하고(이전 상태 복원은 그 호출 안에서 끝남) 그 방송에서 같은 댓글이 든 캐시만 바꾼 뒤 1회 다시 조회한다. 취소할 조회는 저장을 누른 때가 아니라 응답이 온 때 진행 중인 조회다(그사이 앞 페이지로 옮겼을 수 있다). 진행 중 조회가 없으면 다시 조회하지 않는다. 예외: 저장하는 동안 떠난 화면의 쓰기가 끝났으면(쓰기 표지가 저장 시작 때와 다름) 이 응답이 마지막 커밋이라는 보장이 없어 반영한 뒤 1회 다시 조회한다. 무관한 비활성 페이지 캐시는 지우지 않는다. 낙관적 갱신 없음 | [RF-D023](../../refactoring/decisions.md#1-확정-결정) (6), [RF-D027](../../refactoring/decisions.md#1-확정-결정) (3), [FE-D183](decisions.md#1-확정-결정) |
| 화면을 떠난 뒤 | 쓰기(작성·수정·삭제) 성공이 늦게 와도 작성 주체(인증 세대·회원)가 그대로일 때만 반영한다. 세대가 바뀐 session 요청은 공통 Client가 취소로 바꾸고, 성공을 받은 동기 구간에서 주체를 확인해 바로 반영하므로 기다리는 구간이 없다. 반영은 `settleAwayWrite` 하나다: 본문을 캐시에 쓰지 않고, 그 방송 목록의 진행 중 조회를 취소하고, 비활성 페이지 캐시를 지운 뒤 쓰기 표지를 바꾼다. 그 방송을 보는 화면이 없으면 요청은 없다 | [RF-D023](../../refactoring/decisions.md#1-확정-결정) (5), [RF-D027](../../refactoring/decisions.md#1-확정-결정) (2), [FE-D184](decisions.md#1-확정-결정) |
| 쓰기 표지 | key `['comment','writes',방송 ID]`(페이지 prefix 밖), 값은 매번 새 `Symbol`. 목록 Hook이 `QueryObserver`로 구독해 화면에 있는 동안 GC되지 않는다. 목록 Hook은 조회 시작 때 표지를 기억해 끝났을 때·끝난 결과가 있을 때 지금 표지와 비교하고, 표지를 바꾼 쪽의 취소도 같은 신호로 본다. 실패한 결과는 실패를 확인한 때의 표지를 기록해, 그 뒤 새 쓰기가 끝났을 때만 1회 다시 보낸다(실패한 조회 자체는 다시 보내지 않는다). 재조회·실패 규칙과 판정의 방향은 RF-D027 (4)·(5). 공개 진입점에 두지 않는다 | [RF-D027](../../refactoring/decisions.md#1-확정-결정) (4)·(5), FE-D007 |

## 2. As-Is

공개 댓글 목록(FE-W29, Issue #191), 댓글 작성·수정·삭제(FE-W31, Issue #195), 작성의 회원 일치 처리(FE-W33, Issue #201)가 있다. 코드는 `src/features/comment`에 있다.

- 조회(`commentApi.ts`): `fetchComments(client, broadcastId, page, signal?)`가 `GET /api/v1/broadcasts/{id}/comments`를 `none` 범위로 부른다. 화면 페이지는 1부터, 요청 `page`는 0부터이고 `size`는 보내지 않는다.
  `parseCommentPage`가 응답을 검사하고 어긋나면 `invalid-response`다(다른 방송의 댓글 포함). 항목 수와 전체 수의 일시적 불일치([CM-D014](../../comment/decisions.md#1-확정-결정) (4))는 오류로 보지 않는다.
- 상태(`useCommentList.ts`, [FE-D177](decisions.md#1-확정-결정)): 요청 객체 하나가 조회 하나의 신원이다. 조건이 바뀌거나 화면을 떠나면 취소하고, 취소한 요청의 늦은 결과는 목록·페이지·로딩·오류를 바꾸지 않으며 방송 없음도 알리지 않는다.
  목록·페이지 표시·전체 수는 같은 응답 하나에서 읽는다. 조회 중에는 앞 조회의 응답을 유지하고 실패하면 비운다.
  응답은 Query 캐시에만 둔다(RF-06, 1.5, `commentQueries.ts`). 조회는 요청마다 `queryClient.fetchQuery`, 화면은 보일 페이지의 key를 `useQuery({ enabled: false })`로 읽는다.
  Hook은 어느 요청이 끝났는지·어느 페이지를 보일지·실패 여부만 갖는다. 예외로 쓰기 뒤 앞 페이지로 옮기는 동안에는 시작할 때 보이던 목록을 표시용으로 붙잡아 둔다(지금 페이지의 캐시가 빈 응답으로 바뀌기 때문).
  전체 수가 잠시 목록보다 적어도 전체 페이지 수는 현재 페이지보다 작게 보이지 않는다. 빈 목록 안내와 전체 수가 잠깐 어긋나는 것은 막지 않으며 다시 조회하면 맞는다.
- 방송 없음([FE-D178](decisions.md#1-확정-결정)): `isBroadcastNotFound`(broadcast 기능이 공개한 판정 함수, 채팅·시청자 수와 같이 씀)가 참일 때만 `onBroadcastNotFound`를 부른다. `BroadcastDetailPage`가 여기에 `confirmDeleted`를 넘겨 화면 전체를 끝낸다.
- 화면(`CommentSection.tsx`): `BroadcastDetailPage`에서 후원 영역 다음, 맨 아래에 둔다([FE-D176](decisions.md#1-확정-결정), [FE-D225](../donation/decisions.md#1-확정-결정)). 상세 영역의 `key`로 방송마다 새로 마운트된다.
  - 제목 옆에 전체 댓글 수를 보인다. 버튼 이름은 같은 화면의 방송 "새로고침"과 구분되게 "댓글 새로고침"·"댓글 다시 시도"다.
  - 조회 중 이전 목록 유지, 이전/다음의 `aria-disabled`, 상주 `role="status"`, 포커스 복구는 방송 목록과 같은 방식이다([FE-D094](../broadcast/decisions.md#1-확정-결정), [FE-D096](../broadcast/decisions.md#1-확정-결정), [FE-D098](../broadcast/decisions.md#1-확정-결정)).
    누른 "댓글 다시 시도"가 사라질 때는 조회가 끝나기를 기다리지 않고 바로 결과 영역으로 포커스를 옮긴다.
  - 닉네임은 `<bdi>`, 본문은 `dir="auto"`와 `unicode-bidi: isolate`로 격리하고, `white-space: pre-wrap`과 `overflow-wrap: anywhere`로 줄바꿈을 살리고 넘침을 막는다([FE-D179](decisions.md#1-확정-결정)).
- 쓰기 요청(`commentApi.ts`): `createComment`(201)·`updateComment`(200)·`deleteComment`(204)를 `session` 범위로 부른다. 상태 코드, 방송, 수정 대상 ID가 계약과 다르면 `invalid-response`다.
  `commentWriteOutcome.ts`의 `classifyWriteFailure`가 [FE-D184](decisions.md#1-확정-결정) (2)대로 실패를 나눈다. 저장되지 않았음이 계약으로 보장된 상태·오류 코드의 조합만 적어 두고, 나머지 응답은 모두 결과 불명이다.
- 작성의 회원 일치([FE-D189](decisions.md#1-확정-결정), [FE-D190](decisions.md#1-확정-결정)): `useCommentWrites`가 인증 세대와 회원 ID를 `CommentAuthor` 한 묶음으로 받고, 작성 요청은 그 묶음의 회원 ID를 `expectedMemberId`로 보낸다. 요청 준비 중 세대가 바뀌면 공통 API Client가 보내지 않고 취소한다.
  - 409 `MEMBER_EXPECTED_MEMBER_MISMATCH`는 `memberMismatch`다. 작성이면 `CommentSection`이 공통 인증의 `reportSessionEnd(세대, 'reauthRequired')`를 부르고, 전환이 일어났을 때만 안내를 켠다. 알림은 화면 수명과 따로 둔다: 응답 전에 화면을 떠나 결과 처리가 생략돼도 작성 주체(세대·회원)가 그대로면 알리고, 주체가 바뀌었으면 알리지 않는다. 수정·삭제는 결과 불명으로 안내한다.
  - 안내 표시 여부는 쓰기 상태와 따로 갖는다. 쓰던 내용은 인증이 끝나면 버려지지만 안내는 남고, 다시 로그인하거나 방송이 바뀌어 새로 마운트되면 사라진다.
  - 400 `COMMON_INVALID_INPUT`의 오류 필드가 `expectedMemberId`뿐이면 본문 거부가 아니라 저장되지 않은 실패로 안내한다.
  - Backend는 컨트롤러가 이 값을 작성 서비스에 넘기고, 서비스가 인증한 회원과 다르면 저장하기 전에 409로 거부한다([CM-D024](../../comment/decisions.md#1-확정-결정)). 형식이 틀리면 400이다.
- 본문 규칙(`commentContent.ts`)과 등록 키(`commentKeyboard.ts`)는 작성·수정이 같이 쓰는 입력창(`CommentForm.tsx`)만 쓴다. 채팅과 공유하지 않는다([FE-D182](decisions.md#1-확정-결정)).
- 쓰기 상태(`useCommentWrites.ts`): 작성 입력, 수정 중인 댓글, 확인, 진행, 안내를 인증 세대·회원과 묶어 갖는다. 세대나 회원이 바뀌면 모두 버린다.
  쓰기마다 잠금 객체를 만들고, 응답은 자기 잠금이 남아 있을 때만 반영한다. 세대·회원이 바뀌거나 화면을 떠나면 잠금을 비우므로, 늦은 응답은 입력·목록·안내·잠금·진행 표시를 바꾸지 않는다.
- 쓰기 뒤 목록(`useCommentList.ts`, [FE-D183](decisions.md#1-확정-결정)): `reloadAfterWrite`는 빈 페이지면 앞 페이지를 조회하고, `replace`는 그 방송에서 같은 댓글이 든 캐시만 바꾼다(`replaceInCache`). 조회 중이었거나 저장하는 동안 쓰기 표지가 바뀌었으면 진행 중 조회를 먼저 취소하고 표지를 바꿔 다시 조회한다(`markListStale`, 1.5).
  작성·삭제 성공은 `useCommentWrites`가 그 방송의 비활성 페이지 캐시를 지운다. 화면을 떠난 뒤 끝난 성공은 작성 주체가 그대로일 때만 `settleAwayWrite`로 처리한다: 본문은 캐시에 쓰지 않고 보는 화면이 다시 조회하게 한다(1.5, [RF-D027](../../refactoring/decisions.md#1-확정-결정)).
- 수정창은 댓글 자리와 목록 위에서 같은 `CommentEditor`를 쓴다([FE-D186](decisions.md#1-확정-결정)). 자리를 옮기면 입력은 남지만 입력창 요소는 새로 만들어져 커서 위치는 유지되지 않는다.
- 쓰기를 기다리는 동안에는 새 수정창을 열지 않는다. 그때 수정창이 이미 열려 있으면 댓글 페이지도 옮기지 않는다([FE-D186](decisions.md#1-확정-결정) (6)).
- 서버가 본문을 거부하면(`invalid`) 입력창에 `aria-invalid`와 오류 설명을 연결한다. 포커스는 그 입력 폼 안에 있거나 없을 때만 입력창으로 옮기고, 글을 고치면 안내를 지운다.
- 폐기에 동의하고 등록을 기다리는 동안 더 고쳤으면 등록에 성공해도 수정창을 닫지 않는다. 그동안 새 수정창을 열 수 없으므로 동의한 때의 글과 비교해 판단한다.
- 폐기 확인은 할 일만 기억하고, 등록할 본문과 새로 열 댓글은 확인한 시점의 입력과 목록에서 읽는다.
- 없는 것: 자동 갱신, 화면을 떠날 때의 입력 보존과 경고([FE-D186](decisions.md#1-확정-결정) (1)).
- 실제 Backend 검증: 1.4 배치대로 기존 E2E에 들어 있다(단언은 [broadcast test-spec](../broadcast/test-spec.md#1-요구사항과-합격-기준) E2E-17~19).
  페이지 넘김 데이터는 `frontend/e2e/support/dbFixture.ts`의 `insertComments`(최대 100건, 댓글이 없는 소유자 방송에만, 1시간 전부터 1초 간격)가 넣는다([FE-D196](decisions.md#1-확정-결정)). 제품 코드는 바뀌지 않았다.

## 3. 공개 API

| 이름 | 파일 | 용도 |
| --- | --- | --- |
| `CommentSection` | `CommentSection.tsx` | 방송 상세의 댓글 영역. 방송이 바뀌면 `key`로 새로 마운트해 쓴다. 로그인 주소는 상위 화면이 넘긴다 |

## 4. 다른 모듈 의존

- Backend: comment 공개 목록·작성·수정·삭제 API([comment module](../../comment/module.md) 1.4·1.5)
- `features/auth`의 `useAuth`·`principalMemberId`(내 댓글 판정, 인증 세대, 회원 불일치의 `reportSessionEnd`)
- `features/broadcast`의 `isBroadcastNotFound`·`BROADCAST_TIME_FORMAT`, 공통 API Client(`shared/api`)와 시각 검사(`shared/time`)

## 5. 데이터 모델

- 서버에 따로 저장하는 데이터 없음.
- 목록 응답과 쓰기 표지는 앱 공통 Query 캐시에 둔다(1.5). 화면을 떠나도 gcTime([RF-D023](../../refactoring/decisions.md#1-확정-결정) (3)) 동안 남아 같은 방송으로 다시 들어오면 쓴다. 새로고침하면 사라진다.
- 쓰던 내용(작성·수정 입력, 확인, 안내)은 화면이 떠 있는 동안만 컴포넌트 상태로 둔다.
