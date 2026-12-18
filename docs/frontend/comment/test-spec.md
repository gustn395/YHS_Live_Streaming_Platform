# frontend/comment — test-spec

FE comment 모듈 화면의 요구사항·합격 기준(`FE-T###`) 원본이다. 공통 요구사항·E2E 실행 절차·FE 전체 집계는 [공통 test-spec.md](../test-spec.md). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 요구사항과 합격 기준

CM-W00(Issue #150)에서 원문 요구 추적에 필요한 행만 먼저 만들었다([FE-D139](../decisions.md#1-확정-결정) (2)). 합격 기준은 원문 요구 수준이며, 각 CM-FE 작업이 화면 결정과 함께
구체화하고 "테스트" 칸(`frontend/src/` 기준 테스트 파일 또는 E2E 기록)을 더한다. 원문 추적은 [comment test-spec](../../comment/test-spec.md)의 CM-T가 링크한다.
FE-T111(Issue #191)·FE-T112(Issue #195)·FE-T114(Issue #201)는 구현했고, FE-T113은 구현 전이라 미실행이다. 실행 결과는 [regression-log](regression-log.md).

| ID | 요구사항 | 합격 기준 | 원문 | 담당 | 테스트 |
| --- | --- | --- | --- | --- | --- |
| FE-T111 | 공개 댓글 목록 | 기존 공통 API Client로 목록을 호출하고, 방송 상세 화면의 댓글 영역에 비로그인 사용자도 댓글을 본다. 작성자 닉네임·작성·수정 시각을 표시하고 최신순으로 페이지를 넘긴다(페이지 형식은 [CM-D014](../../comment/decisions.md#1-확정-결정)). 댓글 영역은 네 방송 상태 모두에서 방송 상세의 맨 아래에 있다([FE-D176](decisions.md#1-확정-결정)). 로딩·빈 목록·범위 밖 페이지·오류 상태를 구분해 보이고 자동으로 다시 시도하지 않는다. 방송 ID가 바뀌면 1페이지부터 보이고 이전 방송·페이지 요청의 늦은 응답이 화면을 바꾸지 않는다([FE-D177](decisions.md#1-확정-결정)). 404 `BROADCAST_NOT_FOUND`만 방송 삭제로 상위 화면에 알리고, 일반 조회 오류와 다른 404는 댓글 영역의 오류로 보인다([FE-D178](decisions.md#1-확정-결정)). 줄바꿈을 유지하고 수정된 댓글만 수정 시각을 더하며, 공백 없는 긴 문자열도 가로로 넘치지 않는다([FE-D179](decisions.md#1-확정-결정)). 댓글과 채팅의 일반 오류가 서로의 동작에 영향을 주지 않는다([FE-D180](decisions.md#1-확정-결정)). 본문은 HTML로 해석하지 않고 안전하게 출력하며, 본문의 방향 제어 문자가 주변 UI 표시에 간섭하지 않도록 댓글 표시 영역을 격리한다([CM-D008](../../comment/decisions.md#1-확정-결정) (7)) | CM-02, CMT-15, 원안 CM-FE-01 | CM-FE-01 | `commentApi.test.ts`, `CommentSection.test.tsx`(`src/features/comment`), `src/app/pages/BroadcastDetailPage.test.tsx`(댓글 영역), [E2E-21](../chat/test-spec.md#1-요구사항과-합격-기준) |
| FE-T112 | 작성·수정·삭제 | 로그인 회원이 댓글을 쓰고, 작성자에게만 수정·삭제 수단을 보인다. 비로그인에게는 로그인 링크를 보인다. 환경별 키보드 규칙을 따르고 한글 조합 중에는 등록하지 않는다([FE-D182](decisions.md#1-확정-결정)). 빈 본문·1,000자 초과·허용하지 않는 문자는 보내지 않고(판정은 서버와 같은 정규화·코드 포인트 계산을 쓴다, [CM-D008](../../comment/decisions.md#1-확정-결정) (6)), 제출 중 중복 요청을 버튼과 실행 단계에서 막는다. 결과 불명과 명시적 거부를 구분해 안내하고 자동으로 다시 보내지 않으며, 이전 방송·인증 세대의 늦은 응답이 화면을 바꾸지 않는다([FE-D184](decisions.md#1-확정-결정)). 작업 뒤 목록을 갱신하고 갱신 실패를 쓰기 실패로 보이지 않으며, 이전 목록 요청의 늦은 응답이 쓰기 결과를 덮지 않는다([FE-D183](decisions.md#1-확정-결정)). 삭제는 댓글 자리에서 확인받고 409는 최신 본문과 수정 입력을 함께 유지하며 `COMMENT_NOT_FOUND`는 수정을 끝낸다([FE-D185](decisions.md#1-확정-결정)). 고친 수정 입력은 페이지 이동 전과 2페이지 이후의 새 댓글 등록 전에 확인받고, 확인받은 뒤 더 고친 내용은 버리지 않는다. 1페이지에서는 확인 없이 새 댓글을 등록하고 수정 입력을 유지한다. 대상이 현재 페이지에 없어도 수정 입력을 유지한다([FE-D186](decisions.md#1-확정-결정)). 서버가 본문을 거부하면(400 `COMMON_INVALID_INPUT`) 입력창의 오류로 표시하고, 사용자가 폼 밖으로 포커스를 옮기지 않았으면 입력창으로 옮기며, 다른 실패는 본문 오류로 표시하지 않는다([FE-D028](../decisions.md#1-확정-결정)). 응답 계약은 [CM-D017](../../comment/decisions.md#1-확정-결정)·[CM-D018](../../comment/decisions.md#1-확정-결정)이다. 본문은 안전하게 출력하고 댓글 표시 영역을 격리한다([CM-D008](../../comment/decisions.md#1-확정-결정) (7)) | CM-01, CM-03, CM-04, CMT-15, 원안 CM-FE-02 | CM-FE-02 | `commentApi.test.ts`, `commentWriteOutcome.test.ts`, `commentContent.test.ts`, `commentKeyboard.test.ts`, `CommentSection.write.test.tsx`(`src/features/comment`), `src/app/pages/BroadcastDetailPage.test.tsx`(댓글 영역), [E2E-21](../chat/test-spec.md#1-요구사항과-합격-기준)(작성만) |
| FE-T113 | Comment 독립 E2E | 비로그인 조회, 로그인 작성·수정·삭제, 작성자 권한, 방송 상태별(READY·LIVE·INTERRUPTED·ENDED) 댓글 이용, 삭제된 방송의 댓글 차단, 페이지 넘김이 실제 Backend와 동작하고 기존 방송 상세·시청 화면과 함께 동작한다. 댓글·채팅 공존 확인은 CM-FE-01이 맡는다([FE-D180](decisions.md#1-확정-결정), FE-T111과 [E2E-21](../chat/test-spec.md#1-요구사항과-합격-기준)) | 10장, 원안 CM-FE-03 | CM-FE-03 | — |
| FE-T114 | 댓글 작성의 회원 일치 | 작성 요청에만 화면 회원의 ID가 `expectedMemberId`로 실리고 수정·삭제 본문은 그대로다. 요청 준비 중 인증 세대나 회원이 바뀌면 기존 본문을 새 회원 ID와 함께 보내지 않는다. `expectedMemberId` 형식 오류는 본문 오류로 보이지 않고, 본문 오류가 함께 오면 본문 오류로 보인다([FE-D189](decisions.md#1-확정-결정)). 작성의 409 `MEMBER_EXPECTED_MEMBER_MISMATCH`는 결과 불명·`COMMENT_CHANGE_CONFLICT`와 구분되고, 재인증 필요로 바뀌며 전용 안내와 로그인 링크가 보인다. 다른 탭 알림·추가 로그아웃·`/me`·재전송은 없다. 이전 세대의 늦은 409는 화면을 바꾸지 않는다. 안내는 목록을 다시 조회해도 남고, 다시 로그인하거나 방송이 바뀌면 사라지며 버린 입력은 새 작성창에 나타나지 않는다([FE-D190](decisions.md#1-확정-결정)). 기존 Backend가 새 본문을 정상 저장한다([FE-D191](decisions.md#1-확정-결정)) | 원문에 없음(CM-U15) | CM-FE-06 | `commentApi.test.ts`, `commentWriteOutcome.test.ts`, `CommentSection.write.test.tsx`(`src/features/comment`), `src/app/pages/BroadcastDetailPage.memberMismatch.test.tsx`, E2E-21. 실제 Backend의 409는 미실행(Issue #200) |

## 2. 집계

| 구분 | 수 |
| --- | --- |
| FE-T(이 모듈) | 4 (FE-T111~FE-T114), 실행 3(FE-T111·FE-T112·FE-T114), 미실행 1(FE-T113, 구현 전) |
