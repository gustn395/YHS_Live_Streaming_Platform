# frontend/recording — test-spec

FE recording 모듈 화면의 요구사항·합격 기준(`FE-T###`) 원본이다. 공통 요구사항·E2E 실행 절차·FE 전체 집계는 [공통 test-spec.md](../test-spec.md). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 요구사항과 합격 기준

RC-DOC-01(Issue #266)에서 원문 요구 추적에 필요한 행만 먼저 만들었다([FE-D236](../decisions.md#1-확정-결정) (2)). 합격 기준은 요구 수준이며, 각 RC-FE 작업이 화면 결정과 함께
구체화하고 "테스트" 칸을 더한다. 원문 추적은 [recording test-spec](../../recording/test-spec.md)의 RC-T가 링크한다. 이 표는 추적이며 실행한 결과는 [regression-log](regression-log.md)에 있다.

| ID | 요구사항 | 합격 기준 | 원문 | 담당 | 테스트 |
| --- | --- | --- | --- | --- | --- |
| FE-T130 | 다시보기 목록·상세·플레이어 | 비로그인 사용자가 목록과 방송 상세에서 다시보기를 찾아 재생·일시정지·탐색·배속을 쓴다. 다시보기를 공개하는 동안 서명 URL이 만료되면 새 URL을 받아 같은 위치에서 재생과 탐색을 복구한다. 녹화 만료, 방송·다시보기 삭제 등으로 공개 자격을 잃으면 새 URL 발급과 복구를 요구하지 않고 볼 수 없음을 안내한다. 일부 녹화를 표시하고 댓글은 보이지 않는다. 없음·만료·삭제는 공개 계약이 구분하는 범위에서만 표시한다([RC-D008](../../recording/decisions.md#1-확정-결정)). 세부: (1) 빈 페이지에서도 이동할 수 있고, 방송 상세의 다시보기 조회는 ENDED에서만 하며 실패해도 방송 상세·댓글·후원 내역이 그대로다([FE-D247](decisions.md#1-확정-결정), [FE-D248](decisions.md#1-확정-결정)). (2) 만료 전 교체와 만료 뒤 즉시 발급이 되고, 여러 원인이 겹쳐도 발급 요청은 하나다. 짧은 URL을 받아도 반복 발급하지 않고, 위치·배속·재생 여부가 복원되며 교체 중 조작이 유지된다. 선제 갱신 횟수를 다 써도 만료 뒤에 복구한다([FE-D249](decisions.md#1-확정-결정)). (3) 자동 복구는 1회이고, 실제 재생이 진행되거나 짧게 남은 끝까지 정상 재생된 뒤에만 횟수가 초기화된다. 모든 발급 경로가 `Retry-After`를 지킨다([FE-D250](decisions.md#1-확정-결정)). (4) 로컬 실재생 확인을 기록한다([FE-D251](decisions.md#1-확정-결정)) | R-08, R-09 | RC-FE-02 | Vitest `replayPlayback`·`recordingApi`·`recordingPaths`·`RecordingListPage`·`RecordingDetailPage`·`BroadcastDetailPage`, E2E-25(`e2e/recording.spec.ts`), 로컬 실재생. [regression-log](regression-log.md) 2026-12-30 통과. R2·실기기는 RC-FE-05 |
| FE-T131 | 방송자 녹화 관리 | 소유자만 처리 상태, 녹화 불가·공개 보류 이유, 만료일, 삭제 기능을 본다. 내부 오류는 보이지 않는다. 삭제 전에 복구할 수 없음을 알리고 삭제 뒤 목록·상세가 일관된다. 세부: (1) 종료된 방송의 소유자에게만 보이고, 비로그인과 다른 회원의 화면은 상태 API를 부르지 않는다([FE-D258](decisions.md#1-확정-결정)). (2) 상태 8개, 중지 이유 6개, 보류 이유 4개, 녹화 없음이 정한 문구로 보이고, 중지 이유가 있는 공개 녹화는 둘 다 보인다([FE-D259](decisions.md#1-확정-결정)). (3) "다시 확인"이 상태와 공개 링크를 함께 갱신한다. 한쪽만 실패하면 성공한 쪽을 반영하고, 상태가 공개가 아니면 링크가 없다. 알 수 없는 404는 녹화 없음으로 보지 않는다([FE-D260](decisions.md#1-확정-결정)). (4) 중복 삭제 요청과 자동 재전송이 없다. 삭제하지 않았음이 계약으로 보장되지 않는 응답은 결과를 모르는 것으로 본다. 결과를 모르면 상태를 다시 조회하고, 상태가 그대로여도 실패로 단정하지 않는다. 삭제할 수 있는 상태가 확인된 때만 다시 삭제할 수 있으며, 재조회도 실패하면 결과를 단정하지 않는다. 늦은 조회 응답이 삭제된 녹화를 되살리지 않는다([FE-D261](decisions.md#1-확정-결정)). (5) 로그아웃하거나 회원이 바뀌면 이전 회원의 상태가 화면과 캐시에 남거나 다시 나타나지 않는다([FE-D262](decisions.md#1-확정-결정)) | R-10 | RC-FE-03 | Vitest `ReplayLink`·`recordingApi`·`BroadcastDetailPage`, E2E-25. [regression-log](regression-log.md) 2026-12-31. JSP 링크는 broadcast [BC-T048](../../broadcast/test-spec.md#1-요구사항과-합격-기준) |
| FE-T132 | Chat Replay | 채팅이 영상의 현재 위치에 맞고 탐색·일시정지·배속을 따른다. 중단 구간의 채팅은 다음 구간 시작에 모이고 경계에서 중복·누락이 없으며, 뒤따르는 영상이 없는 채팅은 제외된다. 채팅 없음·조회 실패·만료 가능성을 구분하고, 채팅이 실패해도 영상은 재생된다. 채팅 조회가 503 `CHAT_HISTORY_BUSY`([CH-D083](../../chat/decisions.md#1-확정-결정))여도 같고 정한 횟수를 넘겨 자동 재시도하지 않는다(근거 [RC-D016](../../recording/decisions.md#1-확정-결정)~[RC-D019](../../recording/decisions.md#1-확정-결정)). 세부: (1) 구간 시작점과 0초로 탐색하면 그 위치에 모인 채팅이 빠짐없이 messageId 순서로 보인다. 받아 둔 범위인지와 관계없이 탐색하면 이전 채팅이 비워진다. 같은 영상의 URL이 바뀌어도 채팅이 비워지거나 중복되지 않고, 교체 중의 사용자 탐색은 반영된다([FE-D254](decisions.md#1-확정-결정)). (2) 연속 탐색의 늦은 응답이 섞이지 않고 같은 구간을 중복 요청하지 않는다. 보관 상한을 지키고, 미리 읽기를 재개해도 빠지지 않으며, 제거된 구간으로 탐색하면 다시 조회한다. 배속을 바꾸면 미리 읽는 범위가 따라 바뀐다([FE-D255](decisions.md#1-확정-결정)). (3) 자동·수동 재시도와 탐색이 대기 시간을 지키고, 대기 중 여러 번 탐색해도 끝난 뒤 마지막 위치만 한 번 조회한다. 의도적인 취소는 실패로 세지 않고, 영상 변경·화면 이탈 때 예약과 요청이 정리된다([FE-D256](decisions.md#1-확정-결정)). (4) E2E-25에서 실제 Backend의 타임라인·채팅 조회와 탐색을 확인하고 기존 URL 교체·재생 연속성 검증을 유지한다([FE-D257](decisions.md#1-확정-결정)) | — | RC-FE-04 | Vitest `replayTimeline`·`recordingApi`·`replayPlayback`·`chatApi`·`chatReplay`·`ChatReplayPanel`·`RecordingDetailPage`, E2E-25. [regression-log](regression-log.md) 2026-12-30. R2·실기기는 RC-FE-05 |
| FE-T133 | Recording 통합 E2E | 방송 → 재연결 → 종료 → 다시보기 → Chat Replay → 삭제가 실제 Backend와 동작한다. 미검증 항목(iOS Safari 등)을 기록한다([RC-D020](../../recording/decisions.md#1-확정-결정)). 세부: (1) 자동 E2E: 중단·재연결 1회를 거친 실제 송출이 녹화·병합·업로드·공개되고, 녹화 결과·타임라인·공개 상태를 DB에 넣지 않는다. 재연결 전에 후원 메시지 2건이 저장되고, 그 시각이 최종 타임라인의 무송출 구간에 들며, 다음 구간 시작점에 messageId 순서로 중복·누락 없이 나온다. 비동기 처리가 상한을 넘으면 멈춘 단계를 알린다([FE-D265](decisions.md#1-확정-결정)). (2) R2: 두 녹화가 업로드·재생·탐색된다. 1시간 URL이 재생 중에 교체되고, 새 서명 URL로 나간 R2 요청이 성공하며, 위치·배속·재생 여부·Chat Replay가 유지된다. 교체 뒤와 기존 URL이 만료된 뒤에도 탐색·재생이 된다. 삭제 뒤 공개 조회와 새 URL 발급이 막히고, 그와 별도로 객체가 실제로 지워진다([FE-D266](decisions.md#1-확정-결정)). (3) 실기기: PC와 Android 각각에서 실제 H264로 송출하고 중단·재연결한다. PC에서 송출한 녹화와 Android에서 송출한 녹화를 두 기기에서 교차 재생해 영상과 음성을 확인한다. 좁은 화면에서 방송자의 상태·이유·삭제 확인 영역, 플레이어, Chat Replay가 보인다([FE-D267](decisions.md#1-확정-결정)). (4) 동기화: 녹화 2개 × 재생 기기 2개 × 정상 구간 5개 지점의 절대 오차가 모두 2초 이하다([FE-D268](decisions.md#1-확정-결정)). (5) 실행 기록에 최종 검증 대상 커밋, 주요 환경 버전, PC·Android 녹화 각각의 영상 길이와 방송 종료부터 공개까지 걸린 시간, 20개 지점의 부호 있는 오차와 절대 오차, URL 교체 때의 재생 중단 시간을 적는다. 공개까지 걸린 시간과 중단 시간에는 합격 기준이 없다([FE-D264](decisions.md#1-확정-결정) (5)) | REC-09, REC-17, REC-18, 10장 | RC-FE-05 | 자동 E2E(1): `frontend/e2e-media/recording.spec.ts`, 판정 도우미 `frontend/e2e/support/recordingWait.test.ts`(3장). (2)~(4)는 수동 회귀 |

## 2. 집계

| 구분 | 수 |
| --- | --- |
| FE-T(이 모듈) | 4 (FE-T130~FE-T133), 모두 실행. FE-T133의 iOS Safari는 미검증 |
| E2E | 1 (E2E-25) |

## 3. 실제 녹화 E2E 실행 (FE-T133 (1))

[실미디어 E2E](../streaming/test-spec.md#3-실미디어-e2e와-실기기-확인)의 환경에 아래를 더한다. 결정은 [FE-D265](decisions.md#1-확정-결정)이고 CI에서는 돌지 않는다.

- **녹화와 Storage**: Backend와 MediaMTX의 `RECORDING_ROOT`를 같은 폴더로 두고, 로컬 Storage(`infrastructure/docker/storage/compose.yml`)를 띄워 버킷을 만든 뒤
  Backend에 `RECORDING_FFMPEG_PATH`, `RECORDING_FFPROBE_PATH`, `RECORDING_STORAGE_*`를 넣는다. 그 디스크의 빈 공간이 20GB보다 적으면 새 방송을 녹화하지 않아 실패한다.
- **Toss 스텁**: 공통 절차의 Toss 승인 스텁과 가짜 클라이언트 키, `E2E_TOSS_STUB_URL`이 필요하다. 중단 중의 채팅은 후원으로만 만들 수 있다.
- **대사**: `STREAMING_RECONCILIATION_ENABLED`는 끄지 않는다. 일반 E2E를 이어서 돌리려면 `false`로 Backend를 다시 띄운다.
- **실행**: `npm run e2e:media -- --project=chrome recording.spec.ts`. 설치된 Chrome이 필요하다. 상한은 종료부터 공개까지 5분, 삭제부터 객체 정리까지 2분이다.
- **실패 조사**: 출력에 방송자에게 보이는 상태의 변화와 내부 단계(`dbFixture.ts`의 `readRecordingStage`, 읽기 전용)가 나온다. 내부 단계는 진단용이고 합격 판정에 쓰지 않는다.
- **비밀**: 재생 URL은 출력하지 않는다. trace·스크린샷·영상도 만들지 않는다.
