# frontend/recording — test-spec

FE recording 모듈 화면의 요구사항·합격 기준(`FE-T###`) 원본이다. 공통 요구사항·E2E 실행 절차·FE 전체 집계는 [공통 test-spec.md](../test-spec.md). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 요구사항과 합격 기준

RC-DOC-01(Issue #266)에서 원문 요구 추적에 필요한 행만 먼저 만들었다([FE-D236](../decisions.md#1-확정-결정) (2)). 합격 기준은 요구 수준이며, 각 RC-FE 작업이 화면 결정과 함께
구체화하고 "테스트" 칸을 더한다. 원문 추적은 [recording test-spec](../../recording/test-spec.md)의 RC-T가 링크한다. 이 표는 추적이며 실행한 결과는 [regression-log](regression-log.md)에 있다.

| ID | 요구사항 | 합격 기준 | 원문 | 담당 | 테스트 |
| --- | --- | --- | --- | --- | --- |
| FE-T130 | 다시보기 목록·상세·플레이어 | 비로그인 사용자가 목록과 방송 상세에서 다시보기를 찾아 재생·일시정지·탐색·배속을 쓴다. 다시보기를 공개하는 동안 서명 URL이 만료되면 새 URL을 받아 같은 위치에서 재생과 탐색을 복구한다. 녹화 만료, 방송·다시보기 삭제 등으로 공개 자격을 잃으면 새 URL 발급과 복구를 요구하지 않고 볼 수 없음을 안내한다. 일부 녹화를 표시하고 댓글은 보이지 않는다. 없음·만료·삭제는 공개 계약이 구분하는 범위에서만 표시한다([RC-D008](../../recording/decisions.md#1-확정-결정)). 세부: (1) 빈 페이지에서도 이동할 수 있고, 방송 상세의 다시보기 조회는 ENDED에서만 하며 실패해도 방송 상세·댓글·후원 내역이 그대로다([FE-D247](decisions.md#1-확정-결정), [FE-D248](decisions.md#1-확정-결정)). (2) 만료 전 교체와 만료 뒤 즉시 발급이 되고, 여러 원인이 겹쳐도 발급 요청은 하나다. 짧은 URL을 받아도 반복 발급하지 않고, 위치·배속·재생 여부가 복원되며 교체 중 조작이 유지된다. 선제 갱신 횟수를 다 써도 만료 뒤에 복구한다([FE-D249](decisions.md#1-확정-결정)). (3) 자동 복구는 1회이고, 실제 재생이 진행되거나 짧게 남은 끝까지 정상 재생된 뒤에만 횟수가 초기화된다. 모든 발급 경로가 `Retry-After`를 지킨다([FE-D250](decisions.md#1-확정-결정)). (4) 로컬 실재생 확인을 기록한다([FE-D251](decisions.md#1-확정-결정)) | R-08, R-09 | RC-FE-02 | Vitest `replayPlayback`·`recordingApi`·`recordingPaths`·`RecordingListPage`·`RecordingDetailPage`·`BroadcastDetailPage`, E2E-25(`e2e/recording.spec.ts`), 로컬 실재생. [regression-log](regression-log.md) 2026-12-30 통과. R2·실기기는 RC-FE-05 |
| FE-T131 | 방송자 녹화 관리 | 소유자만 처리 상태, 녹화 불가·공개 보류 이유, 만료일, 삭제 기능을 본다. 내부 오류는 보이지 않는다. 삭제 전에 복구할 수 없음을 알리고 삭제 뒤 목록·상세가 일관된다 | R-10 | RC-FE-03 | — |
| FE-T132 | Chat Replay | 채팅이 영상의 현재 위치에 맞고 탐색·일시정지·배속을 따른다. 중단 구간의 채팅은 다음 구간 시작에 모이고 경계에서 중복·누락이 없으며, 뒤따르는 영상이 없는 채팅은 제외된다. 채팅 없음·조회 실패·만료 가능성을 구분하고, 채팅이 실패해도 영상은 재생된다. 채팅 조회가 503 `CHAT_HISTORY_BUSY`([CH-D083](../../chat/decisions.md#1-확정-결정))여도 같고 정한 횟수를 넘겨 자동 재시도하지 않는다(근거 [RC-D016](../../recording/decisions.md#1-확정-결정)~[RC-D019](../../recording/decisions.md#1-확정-결정)). 세부: (1) 구간 시작점과 0초로 탐색하면 그 위치에 모인 채팅이 빠짐없이 messageId 순서로 보인다. 받아 둔 범위인지와 관계없이 탐색하면 이전 채팅이 비워진다. 같은 영상의 URL이 바뀌어도 채팅이 비워지거나 중복되지 않고, 교체 중의 사용자 탐색은 반영된다([FE-D254](decisions.md#1-확정-결정)). (2) 연속 탐색의 늦은 응답이 섞이지 않고 같은 구간을 중복 요청하지 않는다. 보관 상한을 지키고, 미리 읽기를 재개해도 빠지지 않으며, 제거된 구간으로 탐색하면 다시 조회한다. 배속을 바꾸면 미리 읽는 범위가 따라 바뀐다([FE-D255](decisions.md#1-확정-결정)). (3) 자동·수동 재시도와 탐색이 대기 시간을 지키고, 대기 중 여러 번 탐색해도 끝난 뒤 마지막 위치만 한 번 조회한다. 의도적인 취소는 실패로 세지 않고, 영상 변경·화면 이탈 때 예약과 요청이 정리된다([FE-D256](decisions.md#1-확정-결정)). (4) E2E-25에서 실제 Backend의 타임라인·채팅 조회와 탐색을 확인하고 기존 URL 교체·재생 연속성 검증을 유지한다([FE-D257](decisions.md#1-확정-결정)) | — | RC-FE-04 | Vitest `replayTimeline`·`recordingApi`·`replayPlayback`·`chatApi`·`chatReplay`·`ChatReplayPanel`·`RecordingDetailPage`, E2E-25. [regression-log](regression-log.md) 2026-12-30. R2·실기기는 RC-FE-05 |
| FE-T133 | Recording 통합 E2E | 방송 → 재연결 → 종료 → 다시보기 → Chat Replay → 삭제가 실제 Backend와 동작한다. PC에서 송출한 녹화와 모바일에서 송출한 녹화를 각각 재생해 영상과 음성을 확인한다(H264 송출 기준, 송출·재생 기기의 모든 조합은 요구하지 않는다). PC·Android 실기기와 R2 수동 회귀, 미검증 항목(iOS Safari 등)을 기록한다([RC-D020](../../recording/decisions.md#1-확정-결정)) | REC-09, REC-17, REC-18, 10장 | RC-FE-05 | — |

## 2. 집계

| 구분 | 수 |
| --- | --- |
| FE-T(이 모듈) | 4 (FE-T130~FE-T133), 실행 2(FE-T130·FE-T132), 미실행 2(구현 전) |
| E2E | 1 (E2E-25) |
