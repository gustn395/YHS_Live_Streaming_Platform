# frontend/streaming — test-spec

FE streaming 모듈 화면의 요구사항·합격 기준(`FE-T###`) 원본이다. 공통 요구사항·E2E 실행 절차·FE 전체 집계는 [공통 test-spec.md](../test-spec.md). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 요구사항과 합격 기준

ST-DOC-01(Issue #97)에서 원문 요구 추적에 필요한 행만 먼저 만들었다([FE-D109](../decisions.md#1-확정-결정) (2)). 합격 기준은 원문 요구 수준이며, 각 ST-FE 작업이 화면 결정과 함께
구체화하고 "테스트" 칸(`frontend/src/` 기준 테스트 파일 또는 실기기 기록)을 더한다. 원문 추적은 [streaming test-spec](../../streaming/test-spec.md)의 ST-T가 링크한다.

| ID | 요구사항 | 합격 기준 | 원문 | 담당 | 테스트 |
| --- | --- | --- | --- | --- | --- |
| FE-T093 | PC 화면 캡처·송출 | (1) 스튜디오 진입: 비로그인·타인 방송·없는 방송·READY가 아닌 방송을 구분해 안내한다([FE-D113](decisions.md#1-확정-결정)). (2) 모니터·창·탭을 골라 미리보기로 확인한 뒤 송출하고, 시작을 여러 번 눌러도 `/start`는 한 번이다([FE-D114](decisions.md#1-확정-결정)). (3) 권한 거부·선택 취소·미지원을 안내한다. (4) 공유가 끝나면 연결과 소리를 유지하고 재선택을 안내하며, 같은 연결에서 영상을 바꾼다. 취소·교체 실패 때 연결을 유지하고, 종료 뒤 늦게 얻은 트랙을 정리한다([FE-D115](decisions.md#1-확정-결정)). (5) 송출 중단·React 이동·브라우저 이탈 전에 확인하고, 중단을 취소하면 송출이 유지된다. 끝나면 연결·캡처 트랙을 정리하며 INTERRUPTED·ENDED를 임의로 확정하지 않는다([FE-D117](decisions.md#1-확정-결정)). (6) 캡처하는 동안 탭이 가려지거나 조회가 실패해도 ENDED를 알아내 정리한다([FE-D118](decisions.md#1-확정-결정)). 검증: Vitest, Windows Chrome과 실제 MediaMTX 실측 1회(기존 E2E 기반을 재사용해 자동화하고 불가능한 항목만 수동, FE-T094·FE-T095 포함) | S-01, STR-01 | ST-FE-02, ST-FE-07 | `app/pages/StudioPage.test.tsx`, `features/streaming/`의 `studioSession`·`publisher`·`mediaConnection` `.test.ts`. 실측 기록 [regression-log](regression-log.md) |
| FE-T094 | PC 마이크 캡처·제어 | 마이크 권한 요청·음성 송출, 음소거, 입력 장치 변경, 권한 거부 안내. 마이크가 없어도 경고와 함께 송출할 수 있다. 장치를 바꿔도 송출 오디오 트랙은 같다([FE-D116](decisions.md#1-확정-결정)) | S-02, STR-02 | ST-FE-02, ST-FE-07 | `app/pages/StudioPage.test.tsx`, `features/streaming/`의 `studioSession`·`audioMixer` `.test.ts`. 실측 기록 [regression-log](regression-log.md) |
| FE-T095 | 화면 오디오 믹싱 | 지원 환경(초기 Windows Chrome)에서 화면 오디오와 마이크를 하나의 오디오 트랙으로 동시 송출한다. 미지원 환경은 안내한다. 미리보기 음소거는 송출 소리에 영향을 주지 않고, 종료 때 AudioContext·믹서 노드를 정리한다([FE-D116](decisions.md#1-확정-결정)) | S-03, STR-03 | ST-FE-02, ST-FE-07 | `app/pages/StudioPage.test.tsx`, `features/streaming/`의 `studioSession`·`audioMixer` `.test.ts`. 실측 기록 [regression-log](regression-log.md) |
| FE-T096 | 모바일 송출 | (1) 모바일 브라우저에서 카메라 영상·마이크 음성을 송출한다. 카메라 권한 거부·장치 없음·미지원을 구분해 안내하고, 마이크가 없거나 거부돼도 경고와 함께 송출할 수 있다. (2) 기기 판별이 틀려도 방송 방식을 직접 바꿀 수 있고 캡처 중에는 바꿀 수 없다. 카메라 방송에서 PC 화면 오디오 로직이 실행되지 않는다([FE-D119](decisions.md#1-확정-결정)). (3) 송출 중 전면·후면을 바꿔도 PeerConnection·송출 세션·오디오 출력 트랙이 같고 `/start` 재호출과 재협상이 없다. 전환 중 중복 요청을 막고, 카메라 획득·`replaceTrack()` 실패 모두 이전 카메라로 복구하며, 복구도 실패하면 연결과 소리를 유지하고 안내한다. 중단·이탈·ENDED 뒤에 얻은 트랙과 교체 대기 트랙이 남지 않는다([FE-D120](decisions.md#1-확정-결정)). (4) 회전 전후 PeerConnection과 송출 세션이 같고, 미리보기뿐 아니라 송출 영상이 실제로 전달된다([FE-D121](decisions.md#1-확정-결정)). (5) `mute`면 안내하고 `unmute`면 해제하며, `ended` 뒤에는 사용자가 요청할 때만 다시 획득한다. 전환하려고 끈 트랙은 중단으로 처리하지 않는다([FE-D122](decisions.md#1-확정-결정)). (6) Wake Lock을 화면 재활성화 때 다시 요청하고, 중단·연결 실패·이탈 때 해제하며, 늦게 얻은 것도 바로 해제하고 리스너를 남기지 않는다. 미지원·실패면 안내하고 송출을 유지한다([FE-D123](decisions.md#1-확정-결정)). 검증: Vitest, Android Chrome 실기기 실측 1회. 실측 전에 `adb reverse` 환경의 인증·API·WHIP 동일 출처·ICE 연결을 확인하고, 기존 E2E·ADB 기반으로 최대한 자동화해 실제 영상·음성 전달, LIVE 전환, 카메라 전환·회전, 중단 후 리소스 정리를 확인한다. 보안 정책 완화·영구 인프라 변경은 하지 않으며, iOS는 ST-FE-07 몫이다 | S-04, STR-05, STR-06 | ST-FE-03, ST-FE-07 | `app/pages/StudioPage.test.tsx`, `features/streaming/`의 `cameraStudioSession`·`wakeLock` `.test.ts`. 실측 기록 [regression-log](regression-log.md) |
| FE-T097 | 시청 플레이어 | 비로그인 사용자가 방송 상세에서 영상·음성을 함께 재생한다. 자동재생 제한·미디어 연결 오류를 안내한다. 상태 문구는 목록·상세 배지와 같다([FE-D095](../broadcast/decisions.md#1-확정-결정)·[FE-D101](../broadcast/decisions.md#1-확정-결정)). INTERRUPTED는 시청 연결이 허용돼도 송출자가 없으므로 미디어 오류가 아니라 `재연결 대기`로 표시한다([ST-D021](../../streaming/decisions.md#1-확정-결정)). ENDED가 되면 재생을 멈추고 WHEP 재연결 시도를 하지 않는다 | S-06, STR-08 | ST-FE-04, ST-FE-07 | — |
| FE-T098 | 기기 간 실시간 시청 | PC 송출을 모바일에서, 모바일 송출을 PC에서 실시간 시청한다(실기기) | STR-04, STR-07, 10장 | ST-FE-07 | — |
| FE-T099 | 공통 송출·시청 연결 | (1) 송출 준비·재생 정보·송출 상태 API의 정상 응답·형식 오류·오류 코드를 구분한다(503 `MEDIA_SERVER_UNAVAILABLE` 구분은 후속, [ST-D043](../../streaming/decisions.md#1-확정-결정)). (2) 다른 출처이거나 허용하지 않은 경로인 미디어 URL·`Location`에는 요청을 보내지 않는다([FE-D110](decisions.md#1-확정-결정)). (3) 미디어 요청에 쿠키가 실리지 않고 리다이렉트를 따라가지 않으며 자격증명이 로그에 남지 않는다([FE-D111](decisions.md#1-확정-결정)). (4) WHIP·WHEP 연결 성공·거부·시간 초과·취소·끊김을 구분한다. (5) 종료·실패·취소 때 PeerConnection을 정리하고, `Location`을 확보한 세션(취소 뒤 늦게 온 응답 포함)은 DELETE를 시도하며, 연결 실패·끊김에도 캡처 트랙을 멈추지 않고 자동 재시도하지 않는다([FE-D112](decisions.md#1-확정-결정)). 캡처 트랙 정리는 후속 화면 몫이다. 검증: Vitest, Chrome과 실제 MediaMTX 실측 1회(송출·시청·WHIP/WHEP 세션 종료. 방송 종료 API·ENDED 전환은 제외) | 원안 ST-FE-02 | ST-FE-01 | `features/streaming/`의 `streamingApi`·`mediaUrl`·`mediaFetch`·`mediaConnection` `.test.ts`, `../scripts/mediaProxy.test.ts` |
| FE-T100 | 비정상 단절·재연결 UI | 단절 시 방송자·시청자에게 대기 상태를 보이고, 서버 `reconnectDeadlineAt` 기준 남은 시간을 안내하며(0초 뒤에도 ENDED로 단정하지 않음, [FE-D103](../broadcast/decisions.md#1-확정-결정)), 마감 전 새 송출로 LIVE 복구, 마감 뒤 재연결 거부를 표시한다. 시청자 화면은 송출이 재개돼 LIVE가 되면 재생을 자동으로 복구하고, ENDED가 되면 재연결 시도를 멈춘다. ST-FE-07 몫: 실제 송출·시청 통합 E2E로 시청자 화면의 INTERRUPTED 대기 표시·카운트다운, LIVE 복귀 시 자동 재생 복구, ENDED 시 재연결 중단을 확인한다 | S-07, S-08, STR-11~STR-13, 5.3 | ST-FE-05, ST-FE-07 | — |
| FE-T101 | 종료 UI | 종료 API 호출 뒤 송출 트랙·연결을 끝내고 방송자·시청자에게 ENDED를 표시한다. 시청자 쪽 재생·WHEP 재연결 시도가 멈춘다 | S-09, S-06, STR-14 | ST-FE-05, ST-FE-07 | — |
| FE-T102 | 시청자 수 표시 | Backend 집계 계약대로 시청자 수를 표시·갱신한다 | S-12 | ST-FE-06 | — |
| FE-T103 | 외부망 실기기 E2E | HTTPS와 외부 네트워크에서 PC·모바일 송출·시청 핵심 시나리오가 통과한다 | STR-18, 10장 | ST-FE-07 | — |

## 2. 집계

| 구분 | 수 |
| --- | --- |
| FE-T(이 모듈) | 11 (FE-T093~FE-T103), 실행 5(FE-T093~FE-T096·FE-T099. 실기기 몫 ST-FE-07 제외) |
