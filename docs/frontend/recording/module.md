# frontend/recording — module

FE recording 모듈의 설계·현재 상태다. FE 공통 구조·인증 기반·API Client·라우팅은 [공통 module.md](../module.md). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)
Backend REST 계약(원안)은 [recording module.md](../../recording/module.md) 1.4절이다.

## 1. To-Be 설계

### 1.1 다시보기 목록·상세·재생 (RC-FE-02)

Backend 계약은 바꾸지 않는다. 송출 화면의 자동 녹화·공개 안내는 [FE-D252](../streaming/decisions.md#1-확정-결정)이고 FE streaming이 소유한다.

| 구성 | 설계 | 근거 |
| --- | --- | --- |
| 화면 경로 | 공개 경로의 목록과 상세, 첫 화면·홈·Header의 링크 | [FE-D247](decisions.md#1-확정-결정) |
| 방송 상세 연결 | 종료된 방송에서만 조회해 링크만 표시. 실패가 다른 영역으로 번지지 않음 | [FE-D247](decisions.md#1-확정-결정) |
| 목록·상세 표시 | URL 페이지, 일부 녹화 표시, 이유를 구분하지 않는 안내 | [FE-D248](decisions.md#1-확정-결정) |
| 재생 URL 관리 | 만료 전 교체와 만료 뒤 즉시 발급, 발급 요청 하나, 재생 상태 복원, 캐시와 분리 | [FE-D249](decisions.md#1-확정-결정) |
| 재생 실패 복구 | 자동 1회 뒤 버튼, 실제 재생 진행으로 초기화, 대기 시간 준수 | [FE-D250](decisions.md#1-확정-결정) |

## 2. As-Is

### 2.1 다시보기 목록·상세·재생 (RC-FE-02, FE-W42, Issue #295)

`frontend/src/features/recording/`과 `frontend/src/app/pages/Recording{List,Detail}Page.tsx`다. 1.1절의 설계를 모두 구현했다.

| 파일 | 역할 |
| --- | --- |
| `recordingApi.ts` | 목록·방송별·상세·재생 URL 요청과 응답 검사. 모두 인증과 무관한 `none` 범위다. 상세의 타임라인은 읽지 않는다(RC-FE-04) |
| `recordingQueries.ts` | 목록·방송별·상세의 Query Key. 재생 URL은 Query 캐시에 두지 않는다 |
| `replayPlayback.ts` | 재생 URL의 발급·교체·실패 복구. React와 분리된 `startReplay({ video, issueUrl, recordingExpiresAt, onState })` |
| `ReplayPlayer.tsx` | `<video>`(기본 컨트롤, 자동 재생 없음)와 배속 선택, 제어기 상태의 안내, 다시 시도 버튼 |
| `ReplayList.tsx`, `RecordingInfo.tsx`, `ReplayLink.tsx` | 목록 항목, 공통 정보 표시, 종료된 방송 상세의 진입점 |
| `recordingPaths.ts`, `recordingText.ts` | 주소의 page·ID 판정과 목록 복귀, 길이 표시, 문구 |

- 발급은 `job` 하나가 맡는다. 타이머, 탭 복귀, 만료 뒤 재생·탐색, 재생 오류, 다시 시도가 모두 같은 입구를 지나고 `Retry-After`도 한 곳에서 지킨다. 이미 보낸 선제 갱신이
  있으면 만료 뒤 조작이 그 결과를 함께 쓴다. 그 선제 갱신이 실패하면 복구 횟수를 쓰지 않고 복구 발급으로 이어진다.
- 교체할 때 위치·배속·재생 여부를 `src`를 바꾼 직후 `<video>`에 되돌려 둔다. 따로 기억하는 값이 없어 불러오는 동안 사용자가 바꾼 값이 그대로 남는다.
- 이전 주소의 미디어 이벤트는 지금 `<video>`의 값으로 거른다. `src`를 바꾸면 `error`는 null, `readyState`는 0이 되므로 늦게 온 이벤트를 새 영상의 오류나 진행으로 보지 않는다.
- Chromium은 재생에 실패하면 `error` 직후 스스로 일시정지한다(158에서 실측). 실패를 알린 뒤 0.5초 안의 일시정지는 브라우저가 한 것으로 보고 복구한 뒤 재생을 잇는다.
  실패 전의 일시정지, 0.5초 뒤의 일시정지, 실패 뒤 다시 재생을 누른 다음의 일시정지는 시간과 관계없이 사용자의 조작으로 따른다.
  - 근거: `pause` 이벤트에는 누가 멈췄는지가 없다. 실측 간격은 약 1ms(Chromium 158, 정식 Chrome)이고, 0.5초는 이벤트 처리가 밀릴 때를 위해 여유를 둔 값이다.
  - 한계: 실패 직후 스스로 멈추지 않는 브라우저에서 사용자가 0.5초 안에 일시정지하거나, Chromium에서 스스로 멈추기 전 약 1ms 안에 일시정지하면 구분할 수 없어 복구 뒤 재생이
    이어진다. 반대로 브라우저의 일시정지가 0.5초보다 늦게 알려지면 사용자가 멈춘 것으로 보아 복구 뒤 멈춰 있고, 사용자가 다시 재생하면 된다.
- 5초 재생으로 복구 횟수를 초기화할 때 실패했거나 만료된 URL의 재생은 세지 않는다. 만료 뒤에도 받아 둔 영상은 잠시 더 재생되므로, 이를 세면 자동 재시도가 되풀이된다.
- 새 URL의 만료가 5초도 늦어지지 않으면 늘릴 수 없는 것으로 보고 선제 갱신을 하지 않는다. Backend는 녹화 만료에 맞출 때 1초를 빼고 초 단위로 버려 최대 3초 이르다.
- 볼 수 없음은 404이면서 코드가 `RECORDING_NOT_FOUND`·`RECORDING_FILE_NOT_FOUND`일 때만 확정한다. 다른 404는 일반 실패로 보아 복구와 다시 시도를 둔다.
- 받은 URL이 이미 만료된 것으로 보이면 기기 시계가 틀린 것으로 보고 그 URL의 만료를 추측하지 않는다. 재생 실패로만 판단해 발급이 되풀이되지 않는다.
- `ReplayLink`는 방송 상세가 ENDED로 보일 때(처음부터 ENDED이거나 보는 중에 바뀔 때) 한 번 조회하고, 그 뒤에는 "다시 확인"으로만 조회한다. 방송 없음(404)도 이 영역 안에서만 알린다.
- 한계: Storage가 만료 전 URL을 거부하면 정식 Chrome은 오류를 알리기까지 약 31초가 걸려 그만큼 복구가 늦다. 만료를 화면이 아는 경우에는 기다리지 않는다.

## 3. 공개 API

- 없다. 다른 feature가 쓰지 않고 `app/pages`가 내부 파일을 직접 조합한다.

## 4. 다른 모듈 의존

- broadcast의 공개 진입점에서 방송 시각 표시 형식(`BROADCAST_TIME_FORMAT`)만 쓴다. broadcast는 recording에 의존하지 않는다([FE-D247](decisions.md#1-확정-결정) (4)).
- Backend [recording module.md](../../recording/module.md) 1.4절의 공개 조회와 재생 URL API.

## 5. 데이터 모델

- 해당 없음 (구현 전)
