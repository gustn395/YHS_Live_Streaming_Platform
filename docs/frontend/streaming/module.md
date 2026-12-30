# frontend/streaming — module

FE streaming 모듈(streaming Backend 계약을 쓰는 화면)의 설계·현재 상태다. FE 공통 구조·인증 기반·API Client·라우팅은 [공통 module.md](../module.md). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. To-Be 설계

원문은 [streaming source-plan.md](../../streaming/source-plan.md) 2장(S-01~S-04·S-06~S-09·S-12)·5.2·11.7이다. 아래는 작업 범위의 요지이며, 화면 세부·상태 갱신 방식·라이브러리는
각 ST-FE 작업에서 정한다([ST-D002](../../streaming/decisions.md#1-확정-결정)). Backend 응답 필드·경로가 미결([streaming decisions](../../streaming/decisions.md) 2장)인 부분은 그 결정을 따른다.

| 구성 요소 | 범위 요지 | 근거 |
| --- | --- | --- |
| 공통 기반 (ST-FE-01) | 공통 API Client·인증 기반 재사용, Streaming API(송출 준비·재생 정보·송출 상태) 호출·타입, WHIP·WHEP 연결과 PeerConnection 생명주기, 공통 오류 처리. 미디어 요청 출처는 [FE-D110](decisions.md#1-확정-결정), 전송 방식은 [FE-D111](decisions.md#1-확정-결정), 연결·캡처 책임과 세션 정리는 [FE-D112](decisions.md#1-확정-결정). 재연결·종료 API는 ST-FE-05 | 원문 원안 ST-FE-02, [FE-D090](../decisions.md#1-확정-결정) (2) |
| PC 스튜디오 (ST-FE-02) | getDisplayMedia(모니터·창·탭), getUserMedia 마이크, 음소거·입력 장치 변경, 권한 거부·화면 공유 종료 감지, Web Audio로 화면 오디오와 마이크를 단일 오디오 트랙으로 합성, 미지원 안내. 초기 검증 Windows Chrome. 범위·진입은 [FE-D113](decisions.md#1-확정-결정), 시작 순서는 [FE-D114](decisions.md#1-확정-결정), 화면 공유 종료는 [FE-D115](decisions.md#1-확정-결정), 소리는 [FE-D116](decisions.md#1-확정-결정), 중단·이탈은 [FE-D117](decisions.md#1-확정-결정) | 원문 S-01~S-03, 11.7 |
| 모바일 스튜디오 (ST-FE-03) | getUserMedia 카메라·마이크, 전면·후면 선택, 화면 회전, 권한 거부. 방송 방식 선택은 [FE-D119](decisions.md#1-확정-결정), 카메라 전환은 [FE-D120](decisions.md#1-확정-결정), 회전은 [FE-D121](decisions.md#1-확정-결정), 카메라 중단은 [FE-D122](decisions.md#1-확정-결정), 화면 꺼짐 방지는 [FE-D123](decisions.md#1-확정-결정) | 원문 S-04 |
| 시청 플레이어 (ST-FE-04) | 공개 방송 상세의 시청 영역([BC-D013](../../broadcast/decisions.md#1-확정-결정), 상세 화면 [FE-D101](../broadcast/decisions.md#1-확정-결정)), 비로그인 WHEP 재생, 자동재생 정책, 연결 오류, 실제 미디어 연결 상태와 방송 상태의 구분. 기본 상태 표시·재생 생명주기: 상태 문구는 [FE-D095](../broadcast/decisions.md#1-확정-결정)·[FE-D101](../broadcast/decisions.md#1-확정-결정) 재사용, INTERRUPTED는 재연결 대기 표시(read 허용과 실제 재생 가능 구분, [ST-D021](../../streaming/decisions.md#1-확정-결정)), ENDED에서 재생·재연결 중단. 범위·책임은 [FE-D124](decisions.md#1-확정-결정), 시작·자동재생은 [FE-D125](decisions.md#1-확정-결정), 연결 실패는 [FE-D126](decisions.md#1-확정-결정), 방송 상태와의 관계는 [FE-D127](decisions.md#1-확정-결정), 숨은 탭은 [FE-D128](decisions.md#1-확정-결정) | 원문 S-06 |
| 재연결·종료 UI (ST-FE-05) | 비정상 단절 감지, INTERRUPTED 안내, 서버 `reconnectDeadlineAt` 기준 남은 시간(0초에 ENDED로 확정하지 않음, [FE-D103](../broadcast/decisions.md#1-확정-결정)), 새 WHIP 연결, 시청자 재연결 대기 화면과 송출 재개 시 재생 자동 복구, ENDED 시 재연결 중단, 종료 API·트랙 종료, 방송자·시청자 종료 표시. 진입은 [FE-D129](decisions.md#1-확정-결정), 방송자 재연결은 [FE-D130](decisions.md#1-확정-결정), 시청자 재생 복구는 [FE-D131](decisions.md#1-확정-결정), 송출 중단·방송 종료는 [FE-D132](decisions.md#1-확정-결정) | 원문 S-07~S-09, 5.3 |
| 시청자 수 (ST-FE-06) | `GET /api/v1/broadcasts/{id}/viewers` polling으로 조회·표시. 계약·응답은 [ST-D047](../../streaming/decisions.md#1-확정-결정). 위치는 [FE-D133](decisions.md#1-확정-결정), 조회는 [FE-D134](decisions.md#1-확정-결정), 실패·검증은 [FE-D135](decisions.md#1-확정-결정), 문구·접근성은 [FE-D136](decisions.md#1-확정-결정) | 원문 S-12 |
| 실기기 E2E (ST-FE-07) | PC↔모바일, 비로그인, 오디오 믹싱, 권한 거부, 단절·재연결·종료, 시청자 INTERRUPTED 대기·자동 복구·ENDED 재연결 중단(FE-T100·FE-T101), 외부망. 일반 PR CI와 분리해 필요 시 실행. 실행 환경(실기기 HTTPS 출처)은 ST-W18, iOS Safari는 미검증([ST-D054](../../streaming/decisions.md#1-확정-결정)) | 원문 10장·11.8 |

- MediaMTX 장애 응답: 송출 준비·재연결은 503 `MEDIA_SERVER_UNAVAILABLE`을 줄 수 있다([ST-D043](../../streaming/decisions.md#1-확정-결정), Issue #120). 409 `STREAM_SESSION_IN_USE`(다른 송출 진행 중)와 다른 뜻이다. FE는 `streamErrorCode`로 이 코드를 구분하고 송출 시작·재연결 실패 때 전용 안내를 보인다(ST-FE-05, Issue #126, FE-T100, 2.1·2.5).
- 방송 비즈니스 상태 갱신은 기존 5초 조건부 REST polling([FE-D102](../broadcast/decisions.md#1-확정-결정))이 있다. Streaming 화면에 그대로 쓸지는 해당 ST-FE 작업에서 정한다.

## 2. As-Is

### 2.1 공통 기반(ST-FE-01, FE-W16, Issue #112)

위치는 `frontend/src/features/streaming/`이다.

| 파일 | 역할 |
| --- | --- |
| `streamingApi.ts` | 송출 준비·재연결·방송 종료·재생 정보·송출 상태 호출과 응답 검사, 업무 오류 코드 구분(`streamErrorCode`, 503 `MEDIA_SERVER_UNAVAILABLE` 포함) |
| `mediaUrl.ts` | 미디어 URL(`isMediaUrl`)·`Location`(`toSessionUrl`) 검증([FE-D110](decisions.md#1-확정-결정)). `Location`은 요청한 URL 바로 아래의 세션만 받는다 |
| `mediaFetch.ts` | 미디어 전용 `fetch`([FE-D111](decisions.md#1-확정-결정)): offer POST, 세션 DELETE, 실패 구분(`MediaFailure`) |
| `mediaConnection.ts` | WHIP 송출(`startPublish`)·WHEP 시청(`startPlayback`) 연결 하나의 생명주기([FE-D112](decisions.md#1-확정-결정)). 송출은 같은 연결의 영상 트랙 교체(`replaceVideoTrack`, 재협상 없음)를 더 준다([FE-D115](decisions.md#1-확정-결정)). 송출 영상은 H264를 우선 지정하고([FE-D243](decisions.md#1-확정-결정)), 연결된 뒤 통계로 실제 송출 코덱을 1초 간격 최대 10회 확인해 처음 확인한 값을 한 번 알린다([FE-D244](decisions.md#1-확정-결정)) |

- 상태 알림: `connected`·`disconnected`(저절로 복구될 수 있어 정리하지 않음)와 끝난 상태 `failed`·`closed`(둘 중 하나만 한 번). 끝난 뒤의 응답·이벤트·타이머는 무시한다.
- 정리: `close()`는 로컬 연결을 바로 닫고 서버 세션 정리 결과(`deleted`·`delete-failed`·`not-acquired`)를 돌려준다. 여러 번 불러도 DELETE는 한 번이고 결과가 같으며,
  `failed` 뒤에 부르면 그때의 정리 결과를 준다. DELETE 실패는 다시 보내지 않는다. 연결된 뒤의 DELETE는 404가 정상이다(로컬 연결이 닫히면 MediaMTX가 먼저 세션을 끝낸다). 그래서 404는 `deleted`로 본다. POST 중에 닫으면 요청을 끊지 않고 응답을 기다려 `Location`을 확보하면 DELETE한다.
- 시간 제한: ICE 후보 수집 3초(넘으면 모은 것까지로 진행), POST·DELETE 각 10초, 응답 뒤 연결 15초. 후보는 모은 뒤 한 번에 보낸다(trickle ICE 없음).

### 2.2 PC 스튜디오(ST-FE-02, FE-W17, Issue #115)

경로는 `/app/broadcasts/:id/studio`(`src/app/pages/StudioPage.tsx`, `RequireAuth` 아래)다. 나머지는 `frontend/src/features/streaming/`에 있다. 화면 방송과 카메라 방송(2.3)은 `Studio.tsx`에서 고른다.

| 파일 | 역할 | 카메라 방송 |
| --- | --- | --- |
| `capture.ts` | 캡처 실패 구분, 미지원 확인, 스트림 정지 | 함께 씀 |
| `screenCapture.ts` | PC 화면 선택(`getDisplayMedia`) | PC 전용 |
| `microphone.ts` | 마이크 획득·장치 변경·정리. 마지막 요청만 반영한다 | 함께 씀 |
| `audioMixer.ts` | 화면 소리와 마이크를 출력 트랙 하나로 합침 | 함께 씀 |
| `publisher.ts` | 송출 준비 또는 재연결 → WHIP → 중단. 중복 시작을 막고, 새 시도 전에 이전 시도를 취소하며 남은 연결을 닫는다. 재연결 시도만 취소(`cancelReconnect`)할 수 있다. 지금 연결의 송출 코덱을 알리고, 시작·재연결·중단·실패 때 모름(`null`)으로 되돌린다([FE-D244](decisions.md#1-확정-결정)) | 함께 씀 |
| `studioSession.ts` | 위를 묶은 스튜디오 상태(화면 교체·전체 정리) | PC 전용 |
| `PcStudio.tsx` | 화면 방송 화면 | PC 전용 |
| `StudioParts.tsx`·`useLeaveGuard.ts` | 미리보기, 마이크 조작, 시작·다시 연결·송출 중단·방송 종료, 각 확인과 이탈 확인, 재연결 남은 시간 | 함께 씀 |
| `Studio.tsx`·`broadcastEnding.ts` | 방송 종료 요청(`/stop`) 상태. 캡처·연결에 의존하지 않고, 스튜디오가 이 상태를 보고 정리한다 | 함께 씀 |
| `studioText.ts` | 문구. 녹화 불가 안내는 `recordingNotice`가 실제 송출 코덱과 브라우저 지원 여부로 하나만 고른다([FE-D245](decisions.md#1-확정-결정)). 그 안내가 없으면 두 스튜디오가 자동 녹화·공개 안내 `recordingPolicy`를 경고 밖에 보인다([FE-D252](decisions.md#1-확정-결정)) | 함께 씀 |

- 진입 확인: 소유자는 방송 상세 `ownerId`와 로그인 회원 ID를 비교하고, READY·INTERRUPTED는 들어올 때만 확인한다([FE-D129](decisions.md#1-확정-결정)). LIVE면 안내와 상태 조회만 하고 INTERRUPTED가 확인되면 들어온다. 최종 판정은 Backend다.
- 화면 소리에는 브라우저의 음성 통화용 처리(에코 제거·잡음 억제·자동 음량)를 끈다. 켜 두면 음악·게임 소리가 줄어든다. 마이크에는 기본값을 쓴다.
- 정리(`release`): 송출 중단, 화면 이탈, 서버 ENDED 확인 때 연결·캡처 트랙·믹서를 모두 정리한다. 교체를 기다리던 새 화면도 바로 멈추고, 정리 뒤에 늦게 얻은 트랙도 멈춘다. 연결 실패 때는 캡처를 유지하고, 재선택 도중이었다면 고른 화면을 미리보기로 쓴다. 송출 중이 아니면 "화면·마이크 끄기"로 남은 캡처를 정리할 수 있다. 트랙·Wake Lock 리스너는 자원을 얻을 때 그 자원 하나의 `AbortController`로 붙이고(`capture.ts`의 `listenTracks`, `wakeLock.ts`), 그 자원을 교체하거나 정리(`release`)할 때 그것만 뗀다. Wake Lock은 다시 얻을 때와 끌 때(`stop`: 송출 중이 아니게 될 때·정리 때, `cameraStudioSession.ts`)에 뗀다. 화면·카메라·Wake Lock은 트랙이 끝나거나 락이 풀려도 상태 표시를 위해 그때까지 리스너를 둔다. 마이크만 트랙이 끝나면(`ended`) 그 즉시 리스너를 떼고 마이크를 비운다(`microphone.ts`). 리스너를 떼는 것과 트랙을 멈추는 것(`stopStream`)은 따로다(RF-F46). 세션 객체는 `useState` 초기값으로 한 번 만들고, effect 정리에서 `release`한 뒤 StrictMode 재마운트에서 같은 객체를 다시 쓴다. 만들 때는 외부 자원을 얻지 않고, `release`는 여러 번 불러도 결과가 같으며, 정리 전 이벤트·늦은 응답은 다시 쓴 세션에 영향을 주지 않는다(RF-F47, 계약 [RF-D026](../../refactoring/decisions.md#1-확정-결정) (3), 검증 FE-T093·FE-T096 (7)).
- 로그아웃·세션 만료로 `/login`에 갈 때는 확인 없이 정리한다.
- 방송 상태는 [FE-D102](../broadcast/decisions.md#1-확정-결정) 조회를 쓰되, 캡처하는 동안에는 탭이 가려지거나 조회가 실패해도 계속한다([FE-D118](decisions.md#1-확정-결정), `useBroadcastDetail`의 `keepPolling`). 브라우저가 가려진 탭의 타이머를 늦추면 간격이 길어질 수 있다.

### 2.3 카메라 방송(ST-FE-03, FE-W18, Issue #119)

PC 스튜디오와 같은 경로·진입 확인·상태 조회를 쓴다. 위치는 `frontend/src/features/streaming/`이다.

| 파일 | 역할 |
| --- | --- |
| `Studio.tsx`·`studioMode.ts` | 방송 방식 선택과 기본값([FE-D119](decisions.md#1-확정-결정)). 화면 캡처를 지원하지 않거나 모바일이면 카메라가 기본이다. 캡처를 요청한 때부터 선택을 잠근다 |
| `CameraStudio.tsx` | 카메라 방송 화면. 전면 카메라는 미리보기만 좌우를 뒤집고 송출 영상은 그대로다 |
| `cameraStudioSession.ts` | 카메라·마이크·송출 상태, 전환과 복구, 중단 감지, 전체 정리 |
| `camera.ts` | 카메라 캡처. 1280x720·30fps는 희망값이다 |
| `wakeLock.ts` | 화면 꺼짐 방지([FE-D123](decisions.md#1-확정-결정)). 화면이 다시 보이면 다시 얻는다 |

- 전환([FE-D120](decisions.md#1-확정-결정)): 쓰던 카메라를 끈 뒤 새로 열고, 송출 중이면 `replaceVideoTrack`으로 같은 연결의 영상만 바꾼다. 실패하면 이전 카메라를 한 번 다시 연다. 송출 준비(`/start`) 중에는 전환하지 않는다.
- 중단([FE-D122](decisions.md#1-확정-결정)): 지금 쓰는 카메라의 `mute`·`unmute`·`ended`만 반영한다. 전환하려고 끌 때는 지켜보기를 먼저 멈춰 OS의 중단과 구분한다.
- 소리: 믹서에 마이크만 연결하고 화면 소리 입력은 만들지 않는다.
- 정리: PC와 같고, 정리 뒤에 늦게 얻은 카메라와 Wake Lock도 바로 정리한다.

### 2.4 시청 플레이어(ST-FE-04, FE-W19, Issue #122)

공개 방송 상세(`src/app/pages/BroadcastDetailPage.tsx`)에 있다. 나머지는 `frontend/src/features/streaming/`에 있다.

| 파일 | 역할 |
| --- | --- |
| `WatchPlayer.tsx`·`watchText.ts` | 시청 화면과 문구. 재생·음량·전체 화면은 브라우저 기본 컨트롤을 쓴다 |
| `playbackSession.ts` | 재생 정보 조회 → WHEP 연결 → 정리. 첫 자동 연결 한 번, INTERRUPTED→LIVE 전이마다 자동 연결 한 번(2.5), 수동 연결, 중복 방지, 늦은 응답·알림 무시 |
| `autoplay.ts` | 소리 → 음소거 → 직접 재생([FE-D125](decisions.md#1-확정-결정)) |

- 책임: 방송 상태 조회는 FE broadcast `useBroadcastDetail`, 연결·재생은 이 모듈이 맡고 상세 화면이 둘을 잇는다([FE-D124](decisions.md#1-확정-결정)).
- 상태 확인: 연결이 실패하면 `useBroadcastDetail`의 `checkStatus`로 1회 조회한다. 조회 중이면 그 응답 뒤에, 탭이 숨어 있으면 다시 보일 때 한다. 탭이 보일 때 접수했는데 기다리던 조회가 실패하면 더 조회하지 않고, 숨은 동안 접수했으면 그 실패와 관계없이 탭이 보일 때 1회 한다. 앞선 조회 실패로 멈춘 자동 조회는 확인이 성공하면 재개한다([FE-D126](decisions.md#1-확정-결정)).
- WebRTC `disconnected`는 안내만 하고 `failed`를 연결 실패로 본다. 음소거로 재생하는 동안에는 불안정 안내가 음소거 안내보다 먼저 보이고 `소리 켜기`는 남는다. 재생이 막힌 동안에는 `재생` 안내를 유지한다. 숨은 탭에서 처음 열리면 자동 연결을 탭이 보일 때까지 미룬다([FE-D128](decisions.md#1-확정-결정)).
- 실측 결과는 [regression-log](regression-log.md#2026-12-12-st-fe-04issue-122-시청-플레이어--브랜치-feature122-frontend-streaming-player-기준-faab56f--작업-트리커밋-전)에 있다.

### 2.5 재연결·종료(ST-FE-05, FE-W20, Issue #126)

PC·카메라 스튜디오(2.2·2.3)와 시청 플레이어(2.4)에 더했다.

- 방송자 재연결([FE-D130](decisions.md#1-확정-결정)): 서버 상태가 INTERRUPTED이고 마감 전이며 캡처가 있을 때만 `다시 연결`이 켜진다. 서버가 아직 LIVE면 끊김 확인 중이라고 안내한다. 연결이 `disconnected`로 남아 있어도 서버가 INTERRUPTED면 `다시 연결`이 켜지고, 재연결이 그 연결을 닫고 교체한다(`isPublishing`의 뜻은 바꾸지 않아 이탈 확인·화면 꺼짐 방지는 그대로다). 남은 시간의 마감 뒤 안내는 실제 자동 조회 상태(조회 실패로 멈췄는지)를 따른다. 마감은 `shared/time/deadline`의 `waitUntil`·`remainingUntil`로 보고 누를 때도 다시 확인하며, 남은 시간은 FE broadcast `ReconnectCountdown`을 쓴다. 0초가 지나도 상태는 서버 응답대로다. `/reconnect` 응답의 새 자격증명으로 같은 캡처 트랙·믹서 출력 트랙을 보낸다.
- 방송 종료([FE-D132](decisions.md#1-확정-결정)): `Studio.tsx`가 `broadcastEnding`을 두고, 종료 API가 ENDED를 확정하면 그 뒤의 상세 조회 응답보다 이 결과를 우선해 ENDED로 보인다. 종료 요청 중에는 정상 송출을 유지하고 진행 중인 재연결만 취소한다(`cancelReconnect`, WHIP 응답 대기 중이면 `close()`가 응답 뒤 DELETE한다). 실패하면 `checkStatus`(`keepOnFailure`)로 1회 확인한다. 이 확인은 그 전에 시작한 조회가 실패해도 끝내지 않는다. ENDED·404면 기존 상세 조회 결과대로 정리하고, ENDED가 확인되면 종료 실패 안내를 지운다. 화면 이탈은 송출 중단 그대로이고 `/stop`을 보내지 않는다.
- 시청자 재생 복구([FE-D131](decisions.md#1-확정-결정)): `playbackSession`이 직전 방송 상태를 기억해 INTERRUPTED→LIVE 전이마다 `waiting`으로 돌리고, 기존 자동 연결(숨은 탭이면 보일 때)을 다시 쓴다.
- LIVE 대기(FE-D129): 상태 조회가 실패하면 기존 실패 안내와 다시 시도 버튼을 함께 보인다.
- JSP 내 방송 목록: INTERRUPTED 방송에 `다시 연결` 링크를 둔다([BC-D076](../../broadcast/decisions.md#1-확정-결정)).

### 2.6 시청자 수(ST-FE-06, FE-W21, Issue #130)

공개 방송 상세(2.4)의 시청 플레이어 아래에 더했다. 상세 상태 갱신(`useBroadcastDetail`)과 시청 연결은 바꾸지 않았다.

- API: `streamingApi.fetchViewerCount`가 `GET /api/v1/broadcasts/{id}/viewers`를 none 범위(공통 Client)로 부른다. 200·`broadcastId` 일치·`viewerCount`가 null 또는 0 이상 안전 정수일 때만 받고, 어긋나면 형식 오류다([FE-D135](decisions.md#1-확정-결정) (4)).
- 조회([FE-D134](decisions.md#1-확정-결정)): `useViewerCount(client, broadcastId, status)`는 LIVE·INTERRUPTED 여부만 effect 의존성으로 써서 전이로는 다시 시작하지 않는다. 시작하면 바로 조회하고 응답 뒤 `setTimeout` 5초(`VIEWER_POLL_MS`)로 다음 조회를 예약한다. 탭이 숨으면 진행 중 요청을 abort하고 타이머를 지우며, 보이면 바로 조회한다(숨은 채 열리면 보일 때까지 조회하지 않음). 상세 화면은 `view.broadcast.status`를 넘기므로 상세가 stale이어도 마지막 상태로 계속한다.
- 실패([FE-D135](decisions.md#1-확정-결정)): null·실패는 `unknown`, 404(`isBroadcastNotFound`, 404와 `BROADCAST_NOT_FOUND` 코드가 함께 있을 때만. 코드 없는 404는 일반 실패)는 그 방송 ID를 기억해 숨기고 더 조회하지 않는다. 마지막 응답은 방송 ID와 함께 두어 다른 방송의 값을 보이지 않는다.
- 표시([FE-D136](decisions.md#1-확정-결정)): `ViewerCount.tsx`가 `시청 N`과 `시청 연결 기준`(작은 글씨), 또는 `시청자 수 확인 불가`를 일반 문단으로 그린다. 첫 응답 전·READY·ENDED·404에는 그리지 않는다. 문구는 `watchText.VIEWER_TEXT`, 스타일은 `WatchPlayer.module.css`.

### 2.7 실미디어 통합 E2E(ST-FE-07, FE-W22, Issue #144)

[FE-D138](decisions.md#1-확정-결정). 앱 소스(`src`)는 바뀌지 않았다.

| 파일 | 역할 |
| --- | --- |
| `frontend/playwright.media.config.ts` | 실미디어 전용 설정. `testDir` `./e2e-media`(일반 `e2e`와 다른 폴더라 기본 설정·CI가 수집하지 않음), `globalSetup`은 일반 E2E 것을 재사용, workers 1·재시도 0·timeout 300초, trace·스크린샷·영상 끔(자격증명·세션 주소·쿠키가 산출물에 남지 않게), 결과는 OS 임시 폴더 `yhs-e2e-media`, Chrome 가짜 카메라·마이크와 자동 재생 허용. 프로젝트는 둘이다: `chromium`(번들, `streaming.spec.ts`), `chrome`(설치된 Chrome, `publishCodec.spec.ts`) |
| `frontend/e2e-media/streaming.spec.ts` | 테스트 하나에 `test.step` M-1~M-4: 카메라 방식 송출 → 비로그인 시청 수신 → 시청자 수 0→1→2→1 → Control API로 이 방송 송출 세션만 끊은 뒤 대기·남은 시간·`다시 연결`·시청 자동 복구 → 종료 뒤 ENDED·시청자 수 숨김·새 WHEP 없음·경로 세션 0. 중간 실패·제한 시간 초과에도 `test.afterEach`에서 방송 종료 API와 컨텍스트 정리(제한 시간을 넘기면 본문의 `finally`는 실행되지 않는다). 시청 B는 페이지를 떠난 뒤 닫는다(강제 종료는 MediaMTX 세션이 약 30초 남음, [regression-log](regression-log.md)). 같은 방송에서 로그인 회원의 채팅·댓글도 LIVE·INTERRUPTED·LIVE 복귀·ENDED마다 확인한다([FE-D205](decisions.md#1-확정-결정)) |
| `frontend/e2e-media/publishCodec.spec.ts` | 송출 코덱([FE-D246](decisions.md#1-확정-결정)). C-1: H264 송출·시청과 재연결 뒤 새 연결의 H264, 안내 없음. C-2: 브라우저의 송출 지원 목록에서만 H264를 숨겨 다른 코덱의 송출·시청과 안내 전환. 실제 코덱은 앱의 안내와 별개로 `getStats`에서 읽는다 |
| `frontend/e2e-media/support/media.ts` | `RTCPeerConnection` 기록(`addInitScript`), 송출 영상의 실제 코덱·인코딩 프레임, `getStats` 수신 지표(영상 `framesDecoded`, 음성 `packetsReceived`·`totalAudioEnergy`)를 같은 연결 안에서만 비교, MediaMTX Control API(`E2E_MEDIAMTX_API_URL`·`E2E_MEDIAMTX_API_SECRET` 필수, 루프백 주소만), 응답에서 `id`·`state`·`path`만 남겨 실패 메시지에 주소가 나가지 않게 함, 대상 경로의 송출 세션이 정확히 하나일 때만 끊기 |
| `frontend/e2e-media/support/studio.ts` | 두 시나리오가 함께 쓰는 스튜디오 조작: 카메라·마이크 켜기, 방송 시작과 송출 경로 |
| `frontend/e2e-media/support/interaction.ts` | 채팅·댓글 단계의 도우미. 채팅 소켓은 관찰만 한다(열린 수, 살아 있는 수, 받은 상태 알림). 앱의 연결·인증·메시지는 바꾸지 않는다 |
| `frontend/e2e/support/broadcasts.ts` | READY 방송 생성 등 방송 준비 함수. `broadcast.spec.ts`에서 옮겨 두 spec이 함께 쓴다(동작 같음) |

실행: `npm run e2e:media`(일반 E2E 환경 + 실제 MediaMTX·Caddy 스택, 절차는 [test-spec 3장](test-spec.md#3-실미디어-e2e와-실기기-확인)).

## 3. 공개 API

후속 화면(ST-FE-02~05)이 쓰는 것: `prepareStream`·`reconnectStream`·`stopBroadcast`·`fetchStreamPlayback`·`fetchStreamStatus`·`streamErrorCode`, `startPublish`·`startPlayback`.

## 4. 다른 모듈 의존

- FE 공통: API Client(`shared/api`), 시각 검사(`shared/time`). FE broadcast: 방송 상태 타입·상태 문구·배지, 방송 상세 조회(`useBroadcastDetail`). FE member: 로그인 회원 ID(`principalMemberId`).
- 개발 서버의 `/live` 프록시([FE-D110](decisions.md#1-확정-결정) (2)): [공통 module.md](../module.md) 2장 "개발 서버".

## 5. 데이터 모델

- 해당 없음 (구현 전)
