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
| 재연결·종료 UI (ST-FE-05) | 비정상 단절 감지, INTERRUPTED 안내, 서버 `reconnectDeadlineAt` 기준 남은 시간(0초에 ENDED로 확정하지 않음, [FE-D103](../broadcast/decisions.md#1-확정-결정)), 새 WHIP 연결, 시청자 재연결 대기 화면과 송출 재개 시 재생 자동 복구, ENDED 시 재연결 중단, 종료 API·트랙 종료, 방송자·시청자 종료 표시 | 원문 S-07~S-09, 5.3 |
| 시청자 수 (ST-FE-06) | `GET /api/v1/broadcasts/{id}/viewers` polling으로 조회·표시. 계약·응답은 [ST-D047](../../streaming/decisions.md#1-확정-결정) | 원문 S-12 |
| 실기기 E2E (ST-FE-07) | PC↔모바일, 비로그인, 오디오 믹싱, 권한 거부, 단절·재연결·종료, 시청자 INTERRUPTED 대기·자동 복구·ENDED 재연결 중단(FE-T100·FE-T101), 외부망. 일반 PR CI와 분리해 필요 시 실행 | 원문 10장·11.8 |

- MediaMTX 장애 응답: 송출 준비·재연결은 503 `MEDIA_SERVER_UNAVAILABLE`을 줄 수 있다([ST-D043](../../streaming/decisions.md#1-확정-결정), Issue #120). 409 `STREAM_SESSION_IN_USE`(다른 송출 진행 중)와 다른 뜻이다. 현재 FE 코드는 이 코드를 따로 구분하지 않으며, 구분과 안내 문구는 FE 후속이다.
- 방송 비즈니스 상태 갱신은 기존 5초 조건부 REST polling([FE-D102](../broadcast/decisions.md#1-확정-결정))이 있다. Streaming 화면에 그대로 쓸지는 해당 ST-FE 작업에서 정한다.

## 2. As-Is

### 2.1 공통 기반(ST-FE-01, FE-W16, Issue #112)

위치는 `frontend/src/features/streaming/`이다.

| 파일 | 역할 |
| --- | --- |
| `streamingApi.ts` | 송출 준비·재생 정보·송출 상태 호출과 응답 검사, 업무 오류 코드 구분(`streamErrorCode`) |
| `mediaUrl.ts` | 미디어 URL(`isMediaUrl`)·`Location`(`toSessionUrl`) 검증([FE-D110](decisions.md#1-확정-결정)). `Location`은 요청한 URL 바로 아래의 세션만 받는다 |
| `mediaFetch.ts` | 미디어 전용 `fetch`([FE-D111](decisions.md#1-확정-결정)): offer POST, 세션 DELETE, 실패 구분(`MediaFailure`) |
| `mediaConnection.ts` | WHIP 송출(`startPublish`)·WHEP 시청(`startPlayback`) 연결 하나의 생명주기([FE-D112](decisions.md#1-확정-결정)). 송출은 같은 연결의 영상 트랙 교체(`replaceVideoTrack`, 재협상 없음)를 더 준다([FE-D115](decisions.md#1-확정-결정)) |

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
| `publisher.ts` | 송출 준비 → WHIP → 중단. 중복 시작을 막는다 | 함께 씀 |
| `studioSession.ts` | 위를 묶은 스튜디오 상태(화면 교체·전체 정리) | PC 전용 |
| `PcStudio.tsx` | 화면 방송 화면 | PC 전용 |
| `StudioParts.tsx`·`useLeaveGuard.ts` | 미리보기, 마이크 조작, 시작·중단, 중단·이탈 확인 | 함께 씀 |
| `studioText.ts` | 문구 | 함께 씀 |

- 진입 확인: 소유자는 방송 상세 `ownerId`와 로그인 회원 ID를 비교하고, READY는 들어올 때만 확인한다. 최종 판정은 Backend다.
- 화면 소리에는 브라우저의 음성 통화용 처리(에코 제거·잡음 억제·자동 음량)를 끈다. 켜 두면 음악·게임 소리가 줄어든다. 마이크에는 기본값을 쓴다.
- 정리(`release`): 송출 중단, 화면 이탈, 서버 ENDED 확인 때 연결·캡처 트랙·믹서를 모두 정리한다. 교체를 기다리던 새 화면도 바로 멈추고, 정리 뒤에 늦게 얻은 트랙도 멈춘다. 연결 실패 때는 캡처를 유지하고, 재선택 도중이었다면 고른 화면을 미리보기로 쓴다. 송출 중이 아니면 "화면·마이크 끄기"로 남은 캡처를 정리할 수 있다.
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
| `playbackSession.ts` | 재생 정보 조회 → WHEP 연결 → 정리. 첫 자동 연결 한 번과 수동 연결, 중복 방지, 늦은 응답·알림 무시 |
| `autoplay.ts` | 소리 → 음소거 → 직접 재생([FE-D125](decisions.md#1-확정-결정)) |

- 책임: 방송 상태 조회는 FE broadcast `useBroadcastDetail`, 연결·재생은 이 모듈이 맡고 상세 화면이 둘을 잇는다([FE-D124](decisions.md#1-확정-결정)).
- 상태 확인: 연결이 실패하면 `useBroadcastDetail`의 `checkStatus`로 1회 조회한다. 조회 중이면 그 응답 뒤에, 탭이 숨어 있으면 다시 보일 때 한다. 탭이 보일 때 접수했는데 기다리던 조회가 실패하면 더 조회하지 않고, 숨은 동안 접수했으면 그 실패와 관계없이 탭이 보일 때 1회 한다. 앞선 조회 실패로 멈춘 자동 조회는 확인이 성공하면 재개한다([FE-D126](decisions.md#1-확정-결정)).
- WebRTC `disconnected`는 안내만 하고 `failed`를 연결 실패로 본다. 음소거로 재생하는 동안에는 불안정 안내가 음소거 안내보다 먼저 보이고 `소리 켜기`는 남는다. 재생이 막힌 동안에는 `재생` 안내를 유지한다. 숨은 탭에서 처음 열리면 자동 연결을 탭이 보일 때까지 미룬다([FE-D128](decisions.md#1-확정-결정)).
- 실측 결과는 [regression-log](regression-log.md#2026-12-12-st-fe-04issue-122-시청-플레이어--브랜치-feature122-frontend-streaming-player-기준-faab56f--작업-트리커밋-전)에 있다.

## 3. 공개 API

후속 화면(ST-FE-02~05)이 쓰는 것: `prepareStream`·`fetchStreamPlayback`·`fetchStreamStatus`·`streamErrorCode`, `startPublish`·`startPlayback`.

## 4. 다른 모듈 의존

- FE 공통: API Client(`shared/api`), 시각 검사(`shared/time`). FE broadcast: 방송 상태 타입·상태 문구·배지, 방송 상세 조회(`useBroadcastDetail`). FE member: 로그인 회원 ID(`principalMemberId`).
- 개발 서버의 `/live` 프록시([FE-D110](decisions.md#1-확정-결정) (2)): [공통 module.md](../module.md) 2장 "개발 서버".

## 5. 데이터 모델

- 해당 없음 (구현 전)
