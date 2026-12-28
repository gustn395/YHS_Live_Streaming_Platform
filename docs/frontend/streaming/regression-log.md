# frontend/streaming — regression-log

FE streaming 모듈에서 실제 실행한 테스트 결과다. 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 실행 기록

### 2026-12-28 RC-FE-01(Issue #282) H264 우선 송출·녹화 불가 안내(FE-T129) — 브랜치 `feature/282-frontend-h264-publish`, 기준 58f761c + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED → GREEN(연결) | `npx vitest run src/features/streaming/mediaConnection.test.ts` | 12건 실패(미구현) / 31건 통과 → 43건 통과 |
| RED → GREEN(송출 관리) | `npx vitest run src/features/streaming/publisher.test.ts` | 4건 실패(미구현) / 19건 통과 → 23건 통과 |
| RED → GREEN(PC·카메라 화면 안내) | `npx vitest run src/app/pages/StudioPage.test.tsx -t '녹화 불가 안내'` | 12건 중 10건 실패(미구현. 통과 2건은 "지원 여부를 모르면 알리지 않는다"라 구현 전에도 통과) → 통과 |
| Vitest 전체 | `npx vitest run` | 140파일 3079건 통과 |
| 정적 검사·빌드 | `npm run lint` / `npm run build`(typecheck 포함) | 0 / 0. 처음 build는 기존 테스트 한 곳에 새 필수 옵션이 없어 타입 오류로 실패했고, 고친 뒤 통과 |
| 실미디어 E2E(신규) | `npm run e2e:media`의 `--project=chrome` | 2건 통과(47.8초). C-1: 첫 송출과 재연결한 새 연결의 실제 코덱이 모두 `video/H264`, 시청 재생, 안내 없음. C-2: 지원 목록에서 H264를 숨기면 다른 코덱으로 송출·시청 재생, 시작 전 안내 → 연결 후 안내 |
| 실미디어 E2E(기존 M) | `--project=chromium` | 1건 통과(1.2분) |
| 변이 | H264 우선 지정 호출을 뺀 뒤 C-1 | 의도대로 실패(기대 `video/H264`, 실제 `video/VP8`). 원래 파일로 되돌리고 해시 확인 |
| 리뷰 지적 반영 뒤(E2E 조작 도우미 공유, 송출 관리의 연결 비우기 통일) | `npx vitest run` / `npm run lint` / `npm run build` / `npm run e2e:media` | 140파일 3079건 통과 / 0 / 0 / 3건 통과(1.8분) |

- 환경: 설치된 Chrome(headless, 가짜 카메라·마이크), 이 브랜치의 실행 WAR, Vite 5300, `yhs-e2e` 묶음(볼륨 유지, DB 비밀번호만 재설정), 미디어는 별도 Compose
  프로젝트 `yhs-rcfe01-media`. 8443이 Windows 예약 포트 범위라 저장소 밖 override로 Caddy 호스트 포트만 18443으로 바꿨다. 대사는 껐다. 실행마다 끝난 뒤 WebRTC 세션 0, 컨테이너 중지.

일반 E2E 회귀(`npm run e2e`, [test-spec 3장](test-spec.md#3-실미디어-e2e와-실기기-확인)). `yhs-e2e` 볼륨은 지우지 않고 실행마다 빈 Redis DB 번호로 요청 제한을 격리했다.

| 실행 | HIBP | 결과 |
| --- | --- | --- |
| 최초 전체 | 실제 | **실패**: 24건 중 23건 통과, E2E-20 실패(테스트 계정 가입 503) |
| E2E-20 반복 5회 | 실제 | 5회 모두 통과 |
| 전체 재실행 | 스텁([공통 test-spec 3장](../test-spec.md#3-e2e-실행-절차-fe-d039-fe-d040) 8번) | 24건 모두 통과(6.6분). 스텁 확인 28건, 예상하지 못한 요청 0. 실제 HIBP 연동 확인을 대신하지 않는다 |

- 최초 실패 원인: 가입 중 실제 HIBP 응답이 제한 시간(연결 1초, 응답 2초)을 넘어 Backend가 의도대로 503을 냈다. 근거: 같은 시각의 Backend 로그 `HIBP 유출 비밀번호 확인 불가: timeout`,
  HIBP가 응답하지 않게 만든 실행에서 같은 503 재현, HIBP 직접 호출 15회 중 1회가 7.9초(나머지 0.7초 미만). 지연이 HIBP 서버와 중간 네트워크 중 어디서 생겼는지는 확인하지 못했다.
- 이번 변경과의 관련: 없음. Backend 변경이 없고 실패 지점은 송출 화면을 쓰지 않는 가입 API다.

실기기 확인([FE-D246](decisions.md#1-확정-결정) (2)·(3), 각 1회). 가짜 미디어·코덱 모의·권한 자동 허용 없이 했다. 로그인·송출·시청·단절은 저장소 밖 일회성 Playwright 스크립트(기존 E2E 도우미
재사용)가 조작했고, 공유 화면 선택·카메라와 마이크 권한 허용·영상과 소리 관찰은 사용자가 했다.

| 기기 | 시점 | 브라우저 `getStats` | MediaMTX 수신 트랙 | 시청 수신(영상·음성) |
| --- | --- | --- | --- | --- |
| Windows Chrome 151(실제 탭과 탭 소리 공유) | 첫 송출 | H264 | H264, Opus | 증가 |
| | 화면 교체 뒤(같은 연결, 새 트랙) | H264 | H264, Opus | 증가 |
| | 송출 세션 강제 단절 뒤 재연결(새 연결) | H264 | H264, Opus | 증가 |
| Android 12 Chrome 159(SM-G977N, 720×1280) | 첫 송출(전면 카메라) | H264 | H264, Opus | 증가 |
| | 후면 카메라 전환 뒤(같은 연결, 새 트랙) | H264 | H264, Opus | 증가 |
| | 송출 세션 강제 단절 뒤 재연결(새 연결) | H264 | H264, Opus | 증가 |

- 두 기기 모두 전체 구간에서 "녹화"가 들어간 문구가 보이지 않았고, 종료 뒤 남은 WebRTC 세션은 0이다. 관측한 코덱 변경이 없어 정책 재검토 조건([FE-D246](decisions.md#1-확정-결정) (3))에 해당하지 않는다.
- 사용자 관찰: PC는 화면 전환과 소리 정상. Android는 영상, 카메라 전환, 재연결, 소리 모두 정상.
- 연결: Android는 USB 포트 전달로 `http://localhost:5300`을 열고 미디어는 같은 Wi-Fi로 보냈다. 시청은 둘 다 PC Chrome이다. 실제 네트워크 단절(Wi-Fi 끊김)과 외부망은 이번 범위가 아니다.
- 첫 Android 실행은 스크립트가 기본 주소를 붙이지 않아 로그인 화면을 열기 전에 실패했다(제품 결함 아님). 고친 뒤 1회 통과.

### 2026-12-23 Refactoring RF-09(Issue #235) 실미디어 방송의 채팅·댓글(FE-T126) — 기준 6d46910 + 작업 트리(커밋 전), 앱 소스 무변경

실행 기록의 원본은 [refactoring regression-log 8.2절](../../refactoring/regression-log.md#82-실미디어-통합-시나리오-fe-t126)이다. `npm run e2e:media` 통과(1건)와 변이 검증.

### 2026-12-22 Refactoring RF-07(Issue #229) 스튜디오 자원 정리·StudioPage 판정·실미디어 E2E — 기준 668817f·1a6d093 + 작업 트리(커밋 전)

실행 기록의 원본은 [refactoring regression-log](../../refactoring/regression-log.md) 1장 RF-07 표와 6.6절이다. 대상: FE-T093·FE-T096 (7) 리스너 해제·재사용 테스트,
RF-06 반영 뒤 전체 Vitest·StudioPage 단독 반복(간헐 실패 판정), `npm run e2e:media`·`npm run e2e`.

### 2026-12-15 CH-FE-07(Issue #162) StudioPage 테스트 예방적 수정·날짜 의존 결함 수정 — 기준 d4d0444 + 작업 트리(커밋 전), 제품 코드 무변경

종료 정리 간헐 실패의 **원인은 미확정**이고, 아래 종료 정리 수정은 예방적 수정이다([FE-D154](decisions.md#1-확정-결정) (5)). effect를 늦춘 실험은 테스트의 취약성과 수정 효과를 확인한 것이며 원인 확정 근거가 아니다.

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED(날짜 의존) | 재연결 테스트의 시각을 실제 실패 때의 남은 시간(511742999분 18초)이 되는 2026-12-15T08:03:42Z로 고정하고 `npx vitest run src/app/pages/StudioPage.test.tsx -t "여러 번 눌러도 요청과 연결은 하나다"` | 1건 실패: `Found multiple elements with the text: /2999/`(실제 실패와 같음) |
| RED(effect 지연) | 임시 설정으로 종료·이탈 화면이 DOM에 반영된 뒤 React 스케줄러가 실행하는 작업만 100ms 늦춰 같은 파일 실행 | 정리 단언 4건 실패(아래 "수정" 행)와 위 날짜 의존 1건 실패, 83건 통과. 처음 만든 지연은 준비 단계까지 늦춰 41건이 실패해 근거로 쓰지 않았다 |
| GREEN | 같은 지연 설정 / 일반 설정 | 88건 통과 / 88건 통과 |
| 정리 누락 검출 | `PcStudio`·`CameraStudio`의 정리 effect를 임시로 제거하고 같은 파일 실행 | ENDED 정리 제거: 6건 실패(수정한 ENDED 3건 포함). 언마운트 정리 제거: 5건 실패(수정한 404 1건 포함). 원복 뒤 두 파일의 해시가 원본과 같음 |
| 정적 검사 | `npm run lint` / `npm run typecheck` | 0 / 0 |
| 단독 반복(S6 반영 전) | `npx vitest run src/app/pages/StudioPage.test.tsx`(상한 30회) | 20회 연속 88건 통과(520초) |
| 전체 반복(S6 반영 전) | `npx vitest run`(상한 5회) | 3회 연속 100파일 1893건 통과(227초) |
| S6 리뷰 반영(RED → GREEN) | 캡처하는 동안의 상태 조회 ENDED 2건에서 응답을 실제 시간 300ms 늦춰 `act` 뒤에 도착하게 하고 effect 지연 설정으로 실행 | 2건 실패 → 정리 자체를 기다리게 바꾼 뒤 88건 통과. ENDED 정리 effect를 임시로 제거하면 이 2건을 포함해 6건 실패, 원복 뒤 해시 일치. 일반 설정 1회 88건 통과, lint·typecheck 0 |
| 최종 코드 단독 반복 | `npx vitest run src/app/pages/StudioPage.test.tsx`(상한 30회를 새로 적용) | 20회 연속 88건 통과(524초) |
| 최종 코드 전체 반복 | `npx vitest run`(상한 5회를 새로 적용) | 3회 연속 100파일 1893건 통과(218초). 반복 전후 테스트 파일 해시 일치 |
| 빌드 | `npm run build` | 성공(500 kB 초과 청크 경고 있음) |
| E2E | — | 미실행: 제품 코드 변경이 없어 생략(사용자 결정) |

같은 패턴 테스트의 판정(정리 `stop`의 호출 경로와 effect 지연 실험 기준):

| 판정 | 테스트 | 이유 |
| --- | --- | --- |
| 수정(정리 자체를 기다림) | 화면·카메라의 "ENDED가 확인되면…" 2건, "종료가 실패했지만 상태 확인이" ENDED·404 2건 | 조회 응답으로 바뀐 화면이 반영된 뒤 정리 effect가 따로 예약돼 실행된다 |
| 수정(S6 리뷰 반영) | 캡처하는 동안의 상태 조회 "조회가 실패해도 다음 주기에…"·"탭이 가려져 있어도…" 2건 | 평소에는 응답이 `act` 안에서 처리돼 effect까지 끝나지만, 응답이 `act` 뒤에 도착하면 위와 같은 경합이 생긴다 |
| 제외 | "이동을 확인하면 정리하고 나간다", "송출 전에는 확인 없이 이동하고…", "송출 중 화면 이동은 확인하고, 나가면 정리한다" | 이동 클릭을 처리하는 `act`가 단언 전에 effect까지 실행한다 |
| 제외 | "화면을 떠나면 송출 중단으로 처리하고…" | 자원 정리를 단언하지 않는다 |
| 제외 | "LIVE 방송은 확인을 받은 뒤 종료하고…" | 종료 API 성공은 화면 반영과 정리가 같은 동기 구간에서 실행된다 |
| 제외 | "로그아웃하면 확인 없이 정리하고…" | 기다리는 로그인 화면 이동이 `<Navigate>`의 effect에서 일어나고, 언마운트 정리가 그보다 먼저 실행된다 |
| 제외 | "연결이 끊긴 뒤 남은 화면과 마이크를…", "중단을 확인하면 연결과 캡처를…", "화면을 고른 뒤에는 바꿀 수 없고…", "중단을 확인하면 연결과 카메라를…", "연결이 끊기면 카메라를 유지하고…", "송출을 중단해 캡처를 모두 끈 뒤에도…", "종료 응답을 잃었을 때…" | 송출 중단·캡처 끄기 버튼의 클릭 처리 중에 바로 정리한다 |

- 한계: `waitFor` 기본 1초 안의 정리 지연은 이 테스트로 구분하지 못한다. main Frontend CI는 Merge(PR #166, 33841d3) 뒤 통과했다(2026-12-15 사용자 확인).

### 2026-12-15 CH-FE-07(Issue #162) StudioPage 종료 테스트 간헐 실패 재현 — 기준 d4d0444, 제품·테스트 코드 무변경

판정 기준은 [FE-D154](decisions.md#1-확정-결정)다. **재현 상한 안에서 실패가 나오지 않아 원인 미확정**이고, 이 단계에서는 테스트와 제품 코드를 고치지 않았다.

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| 준비 | `npm ci` | 성공 |
| 자연 재현 | 임시 진단 설정으로 `vitest run src/app/pages/StudioPage.test.tsx` 30회(상한 30회 또는 15분) | 완료한 30회 모두 88건 통과. 이와 별도로 23회째 첫 시도 1회는 실행 도구 시간 제한으로 중단돼 결과가 없다 |
| 부하 재현 | 논리 CPU 12개 PC에서 CPU 점유 프로세스 14개를 함께 돌리며 같은 명령 6회(상한 10회 또는 10분, 560초에 중단) | 6회 모두 88건 통과 |
| 순서 측정 | 위 실행에서 문구 표시·트랙 정지(`stop`)·마지막 단언(`allEnded`) 시각과 `stop` 호출 경로 기록 | 종료 실패 뒤 ENDED·404 정리는 모두 React passive effect에서 실행됐다. 정리 뒤 단언까지의 여유(최소/중앙값): 종료 실패 뒤 ENDED 1.15/1.27ms, 404 0.12/0.21ms. 다른 정리 테스트의 중앙값은 11.73ms 이상이다(여유는 첫 22회 기준) |
| 추가 재현(진단 코드 없음) | `npx vitest run src/app/pages/StudioPage.test.tsx` 20회(상한 20회 또는 10분, 사용자 추가 승인) | 20회 모두 88건 통과(513초) |
| 마지막 로컬 재현(전체 실행) | `npx vitest run` 10회(합산 상한 10회 또는 20분, 704초): 진단 코드 없이 9회, 최소 진단(단언·`stop` 시각만 메모리에 기록) 1회 | 종료 정리 테스트 실패 0. 9회는 100파일 1893건 통과. 9회째 1회는 **다른 테스트 1건 실패**: `StudioPage.test.tsx:885` "INTERRUPTED면 남은 시간과 함께 다시 연결하고…", `Found multiple elements with the text: /2999/` |

- 새 실패의 원인(로그로 확인, 종료 정리와 무관): `findByText(/2999/)`가 마감 시각 "2999. 12. 11."과 함께 "남은 시간 511742999분 18초"에도 맞았다. 남은 분의 숫자에 2999가 들어가는 시각에만 실패하는 날짜 의존 테스트 결함이다. 수정은 위 절에 적었다.
- 관찰: 실패 기록이 있는 두 테스트의 여유가 가장 작다. 문구를 찾은 뒤 effect보다 먼저 단언한다는 가설과 맞지만, 실패한 실행의 순서를 관찰하지 못해 확정 근거로 쓰지 않는다.
- 한계: 자연·부하 재현 36회는 진단 코드(로드할 때 `allEnded`를 감싸고 DOM 변경과 `stop`을 기록)를 넣고 돌렸다. 진단 코드가 없는 20회도 모두 통과해 진단 코드가 실패를 가렸다는 근거는 얻지 못했다. 로컬 재현은 여기서 끝냈다(사용자 결정: 상한을 더 늘리지 않음). 진단 파일은 저장소에서 삭제했다.

### 2026-12-13~14 ST-FE-07(Issue #144) 실미디어 통합 E2E·LAN 실기기 — 기준 96abcab + 작업 트리(커밋 전)

자동 확인(같은 PC, 설정 근거)과 실기기 관찰(다른 기기, 실측 근거)을 나눠 적는다. 주소·계정·비밀 값은 적지 않는다. 외부망(FE-T103)은 표 맨 아래, 외부망 HTTPS 접근·원복(ST-T057)은 [streaming regression-log](../../streaming/regression-log.md)에 따로 적는다.

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| 준비 | `npm ci` | 성공 |
| 정적 검사 | `npx tsc -p tsconfig.e2e.json` / `npx eslint e2e e2e-media playwright.media.config.ts` | 0 / 0 |
| CI 수집 제외 | `npx playwright test --list` / `-c playwright.media.config.ts --list` | 기본 설정 19건·7파일, `e2e-media` 0건 / 실미디어 설정 1건(FE-D138) |
| RED | `npm run e2e:media`(송출 없는 READY 방송에 비로그인 시청) | 실패: 수신 판정 `수신 연결 없음`(의도한 실패) |
| GREEN 1차 | 같은 명령(송출·M-1~M-4 확장) | 실패: M-2에서 시청 B 컨텍스트를 닫은 뒤 30초 안에 `시청 1`로 돌아오지 않음 |
| 원인 분석(S4) | 임시 탐침 spec(2초마다 MediaMTX 시청 세션 수·시청자 수 API·화면, 분석 뒤 삭제) | `browserContext.close()`(강제 종료): 시청 세션이 약 31초 동안 2로 남고 API·화면은 MediaMTX 값을 따라감. 페이지 이동(정상 이탈): 세션 즉시 1, 화면 약 6초에 `시청 1`. 이 환경의 실측값이며 보장된 최대 시간이 아니다. spec은 페이지 이동 뒤 닫도록 바꿈 |
| GREEN | `npm run e2e:media` 3회 | 3회 통과(53.9~54.5초). 송출 LIVE, 비로그인 시청 영상 `framesDecoded`·음성 `packetsReceived`·`totalAudioEnergy` 증가, 시청자 수 API 0 → 화면 1→2→1, Control API로 이 방송 송출 세션만 끊은 뒤 대기·남은 시간 → `다시 연결` → 새 PeerConnection으로 자동 복구·수신 재확인, 종료 뒤 ENDED·시청자 수 숨김·12초 동안 새 WHEP 0건·경로 세션 0개 |
| S6 반영 뒤 | `npm run e2e:media` 1회(정리를 `test.afterEach`로 옮기고 Control API 세션 응답을 `id`·`state`·`path`만 남김) | 통과(55.9초, 정상 경로의 `afterEach` 정리 포함). 확인: 제한 시간을 넘기면 본문 `finally`는 실행되지 않고 `afterEach`는 호출된다(저장소 밖 일회용 Playwright 테스트). **미검증**: 이 spec이 실제로 제한 시간을 넘겼을 때 방송 종료·컨텍스트·MediaMTX 세션이 정리되는지(제한 시간 초과를 만들어 실행하지 않음) |
| CodeRabbit 반영 뒤 | 정리 요청(`/csrf`·`/stop`)에 요청마다 5초 제한·컨텍스트는 `Promise.allSettled`로 모두 닫기, M-4 WHEP 감시를 종료 전에 시작해 ENDED 표시 전·뒤로 나눠 셈. 저장소 밖 일회용 Playwright 테스트 2건 + `npm run e2e:media` 1회 | 일회용: 응답하지 않는 서버에서 정리 5.1초에 끝나고 열린 컨텍스트 0, 종료 직후 WHEP 요청이 감시에 잡힘(표시 전 1·뒤 0. 예전 등록 위치에서는 세지 못함). 실미디어 통과(57.2초, Backend WARN·ERROR 0). 실제 spec에서 정리 요청이 응답하지 않는 상황은 만들지 않음 |
| FE CI 항목 | `npm run lint` / `npx vitest run` / `npm run build` | 0 / 93파일 1780건 통과 / 성공 |
| 일반 E2E 회귀 | `npm run e2e`(Full, Backend 대사 끔, 새 `yhs-e2e`) + HIBP·OIDC 스텁 검사 | 19건 통과(5.3분) / 두 검사 통과 |
| Backend | — | 코드 변경 없어 실행하지 않음(`:app:build` 제외, 사용자 지시) |
| 실기기 환경 자동 확인 | `smoke-device.sh`(호스트 Caddy 방식, Mailpit 포함, 실측 전용 DB) | PASS 104 / FAIL 0 / SKIP 0(같은 PC, 설정 근거) |
| 실기기 HTTPS | Windows Chrome(시크릿 창)·Android Chrome, 호스트 Caddy 루트 CA를 두 기기에 설치(지문 확인) | 두 기기 모두 경고 없는 HTTPS, `isSecureContext` 참. Security 패널 인증서 신뢰·TLS 1.3·자원 모두 HTTPS. 일반 프로필 창의 "주의 요함"은 이전 인증서 예외가 남은 프로필 상태로 보고 분석하지 않음 |

LAN 실기기 체크리스트(사용자 관찰 24개 항목, 서버 근거는 MediaMTX 로그·Caddy 접근 로그·방송 상태):

| 묶음 | 항목 | 사용자 관찰 | 서버 근거 | 판정 |
| --- | --- | --- | --- | --- |
| A 권한(FE-T093 (3)·T094·T096 (1)) | PC 화면 선택 취소, PC 마이크 거부, Android 카메라·마이크 거부 | 4개 OK | 송출 전이라 세션 없음(해당 없음) | 통과(사용자 관찰) |
| B PC 송출 → Android 비로그인 시청(FE-T098·T093·T094·T095·T097) | 시작, 영상, 화면 오디오, 마이크 오디오, `시청 1`, 음소거, 장치 변경, 공유 중지·재선택 | 8개 OK | PC WHIP 201 → Android WHEP 201(20초 뒤), 경로 트랙 Opus·VP8. 음소거·장치 변경·재선택 동안 송출·시청 세션이 바뀌지 않음(같은 연결) | 통과 |
| C1 송출 중단 | Android 재연결 대기 | OK | 송출 세션 종료와 같은 시각 INTERRUPTED 기록, 시청 세션 종료 | 통과 |
| C2 다시 연결 | Android 자동 복구 | OK | 22초 뒤 새 WHIP 201, 4초 뒤 Android 새 WHEP 201 | 통과 |
| C3 Android Wi-Fi 단절·복귀 | 자동 복구 | OK | Android 새 WHEP 201 두 번(5초 간격), 이전 시청 세션 정리 | 통과 |
| C4 PC Wi-Fi 단절·복귀 | 송출 재연결·Android 복구 | OK | 송출 세션이 다시 연결 시점부터 종료까지 하나로 유지됨. 새 WHIP 없음, 두 번째 INTERRUPTED 없음. Android 시청 세션은 종료 35초 전에 닫힌 뒤 다시 생기지 않음 | **미검증**: 송출 측 실제 단절과 재연결이 서버에 관측되지 않음 |
| C5 방송 종료 | Android 재생·시청자 수 정리 | OK | ENDED, 송출 세션 종료(이때 시청 세션 없음) | 종료는 통과, 시청 화면 정리는 사용자 관찰만 |
| D Android 송출 → PC 시청(FE-T098 반대 방향·T096) | 시작, PC 수신·시청자 수, 전면·후면 전환, 회전, Wake Lock, 화면 잠금·복귀, 종료 | 7개 OK | Android WHIP 201 → PC WHEP 201. 종료까지 4분 37초 동안 송출·시청 세션이 바뀌지 않음(전환·회전·잠금 복귀 동안 같은 연결), INTERRUPTED 없음, 종료 때 두 세션 정리 | 통과(Wake Lock 획득·해제 자체는 사용자 관찰만) |

- Backend 경고·오류 0건. 종료 때 MediaMTX `[API] session not found` 1건은 종료 정리가 이미 닫힌 세션을 찾은 기록이고, 연결 뒤 닫을 때 Location DELETE 404는 이전 실측에서 확인한 정상 동작이다.
- iOS Safari는 미검증(ST-D054).

외부망 실기기(FE-T103, 2026-12-14 13:52~13:57, 공개 창은 별도 승인. 서버 근거는 MediaMTX 로그·Control API 세션 통계·Caddy 접근 로그):

| 항목 | 사용자 관찰 | 서버 근거 | 판정 |
| --- | --- | --- | --- |
| 외부 HTTPS·동일 출처 | Android LTE/5G 경고 없이 접속(최초 시도 로딩 지속, 재시도 뒤 정상) | NAT Loopback 됨, PC·Android가 같은 공인 IP 출처 사용(FE-D110 유지). 최초 지연은 원인 미확인 | 통과 |
| E1 PC 송출 → Android(LTE/5G) 비로그인 시청·종료 | OK | 58초. 송출 RTP 10,534건·손실 0, 시청 쪽 약 9.3MB 송신(약 2.3Mbps)·Android RTCP 293건 수신. TURN 서버 없는 구성이라 relay 후보는 원래 없다(관측값 아님). 종료와 같은 시각 두 세션 정리 | 통과 |
| E2 Android(LTE/5G) 송출 → PC 시청·종료 | OK | 29초. WHIP 출발 이동통신망, 송출 RTP 3,275건·손실 0(TURN 서버 없는 구성). 종료와 같은 시각 두 세션 정리 | 통과 |
| TURN 판단 | — | 판정 근거는 서버 쪽 지표다(기기 `webrtc-internals` 후보 쌍은 기록하지 않음, 계측 한계). 시그널링(WHIP/WHEP 201)·ICE(양방향 성립)·NAT·포트(UDP 8189 포워딩과 공인 IP 후보)·방화벽·미디어(RTP 증가, 손실 0)가 모두 정상 | **TURN 불필요**([media-protocol 4장](../../streaming/media-protocol.md#4-네트워크turn-판단-기준)) |

- 계측 한계: MediaMTX에는 Docker Desktop UDP 전달 때문에 원격 후보가 Docker 게이트웨이(prflx)로 보여, 기기 쪽 실제 후보 유형(host·srflx)은 알 수 없다. 기기의 `chrome://webrtc-internals` 선택 후보 쌍은 기록하지 않았다(추가 실측 없이 진행, 사용자 결정). 측정 시간은 방송마다 1분 이하이고 이동통신망 1곳(같은 통신사)만 봤다. UDP를 막는 망·포워딩 없는 서버는 시험하지 않았다.
- LAN에서 확인한 세부 기능(권한·음소거·전환·회전·재연결)은 외부망에서 반복하지 않았다(사용자 지시).

### 2026-12-13 ST-FE-06(Issue #130) 시청자 수 표시 — 기준 c63bfa7 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| 준비 | `npm ci` | 성공 |
| RED(API) | `npx vitest run src/features/streaming/streamingApi.test.ts` | 52건 중 8건 실패(`fetchViewerCount` 없음) |
| GREEN(API) | 같은 명령 | 52건 통과 |
| RED(Hook) | `npx vitest run src/features/streaming/useViewerCount.test.ts` | 파일 실패(`./useViewerCount` 모듈 없음) |
| GREEN(Hook) | 같은 명령 | 20건 중 3건 실패 → 요청이 MSW에 도착하기 전에 단언한 테스트 타이밍을 고친 뒤 20건 통과 |
| 변이 확인(Hook) | 같은 명령, 변이 3종을 하나씩 넣고 원복 | 상태를 의존성에 넣음 → 전이 테스트 1건 실패, 숨김 때 취소 안 함 → 늦은 응답 테스트 1건 실패, 404에서 계속 조회 → 404 테스트 1건 실패. 원복 뒤 20건 통과 |
| RED(화면) | `npx vitest run src/app/pages/BroadcastDetailPage.test.tsx` | 87건 중 6건 실패(`VIEWER_TEXT`·시청자 수 조회 없음) |
| GREEN(화면) | 같은 명령 | 87건 통과 |
| 전체 1회차 | `npx vitest run` | 93파일 1778건 중 2건 실패(`useViewerCount` "앞 요청이 끝난 뒤 5초마다…", "5xx면…") |
| 원인 분석(S4) | `npx vitest run src/features/streaming/useViewerCount.test.ts src/app/pages` 3회 | 3회 모두 1건 실패(4,999ms 시점에 요청 2건). 가짜 타이머 `shouldAdvanceTime: true`가 부하 때 실제 경과 시간을 더해 5초 타이머가 앞당겨짐. 이 파일만 `vi.useFakeTimers()`로 바꾼 뒤 같은 명령 3회 모두 362건 통과. 제품 코드 변경 없음 |
| 최종 | `npx vitest run` 2회 / `npm run lint` / `npm run build` | 두 번 모두 93파일 1778건 통과 / 0 / 성공(청크 500kB 경고는 기존 경고, 이번 변경과 무관한지는 미확인) |
| S6 리뷰 반영 | `npx vitest run src/features/streaming src/app/pages/BroadcastDetailPage.test.tsx` / 변이(상세에 `status="LIVE"` 고정) / 변이(늦은 응답 `aborted` 확인 제거) | 389건 통과 / 새 페이지 테스트 중 READY·ENDED 2건 실패 후 원복 / 숨은 탭 늦은 응답 테스트 1건 실패 후 원복 |
| 최종(S6 리뷰 반영 뒤) | `npx vitest run` / `npm run lint` / `npm run build` / `git diff --check` | 93파일 1780건 통과 / 0 / 성공 / 0 |
| Backend | — | 변경 없어 실행하지 않음(`:app:build` 제외, ② 사용자 지시) |
| 실제 MediaMTX | — | 미실행(ST-FE-07 몫) |

### 2026-12-13 ST-FE-05(Issue #126) CodeRabbit 리뷰 반영 — 기준 b0d33c2(main 병합) + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED | `npx vitest run src/features/streaming/publisher.test.ts src/app/pages/StudioPage.test.tsx` | 105건 중 6건 실패: 끊긴 채 남은 연결(`disconnected`)을 재연결이 교체하지 못함(송출 1·화면 1), LIVE 대기 중 조회 실패 안내 없음, 조회가 멈춰도 마감 뒤 "확인 중" 안내, 상태 확인 ENDED 뒤 종료 실패 안내가 남음, 종료 전 시작한 조회가 실패하면 종료 확인 조회를 하지 않음 |
| GREEN | 같은 명령 | 105건 통과 |
| 최종 1회차 | `npx vitest run` / `npm run lint` / `npm run build` | 92파일 1741건 중 2건 실패(`eslintBoundaries` "shared → features" 9.9초, `StudioPage` "종료가 실패했지만 상태 확인이 ENDED면 모두 정리한다"), 실패 원문은 남기지 못했다 / 0 / 실패(테스트 응답 함수 타입 오류 1건) → 타입을 고치고 두 파일만 다시 돌려 111건 통과 |
| 최종 2·3회차 | `npx vitest run` 2회 / `npm run build` / `npm run lint` | 두 번 모두 92파일 1741건 통과 / 성공 / 0. 1회차 실패 2건은 재현되지 않았다(원인 미확인) |
| RED(S6 리뷰 반영) | `npx vitest run src/features/streaming/cameraStudioSession.test.ts src/app/pages/StudioPage.test.tsx` | 124건 중 2건 실패(끊긴 연결을 바꾸려고 누른 `다시 연결`이 사라질 때 포커스가 빠짐, 끊긴 연결이 남은 채 캡처가 없을 때 다시 켜라는 안내 없음). 함께 더한 2건(카메라 재연결 동안 화면 꺼짐 방지 유지, 종료 전 시작한 조회가 성공해도 종료 확인 조회를 한 번 더 함)은 기존 동작의 누락 테스트라 처음부터 통과 |
| 최종(S6 리뷰 반영 뒤) | `npx vitest run` / `npm run lint` / `npm run build` | 92파일 1744건 통과 / 0 / 성공 |
| Backend | — | 변경 없어 다시 실행하지 않음 |
| 간헐 실패 재현(S4) | `npx vitest run src/app/pages/StudioPage.test.tsx` 5회 / `npx vitest run src/test/eslintBoundaries.test.ts` 3회(2026-12-13 사용자 조건: 전체 반복 금지, 횟수 제한, 추측에 의한 시간 제한 증가·코드 수정 금지) | StudioPage 5회 중 1회 실패: 1회차 전체 실행과 다른 테스트 "종료가 실패했지만 상태 확인이 404면 모두 정리한다"에서 404 안내가 보인 직후 캡처 트랙 정지 확인(`allEnded`)이 `false`. 두 실패 모두 화면 문구를 찾은 바로 다음 줄에서 트랙 정지를 확인하는데, 정리는 React passive effect(`PcStudio.tsx` 언마운트 정리와 ENDED 정리)에서 일어난다. 그래서 문구가 그려진 뒤 effect가 돌기 전에 확인하는 테스트 타이밍 문제로 추정한다(횟수 제한으로 실험 검증은 못 함, 원인 미확정). eslintBoundaries는 3회 모두 통과(각 약 1.6초). 1회차 9.9초 실패는 전체 실행 부하 중 첫 ESLint 초기화가 기본 시간 제한을 넘은 것으로 추정한다(재현 안 됨, 미확정). 코드는 바꾸지 않았다 |
| 실측 환경(교체 경로) | 일회성 Playwright 스크립트 `measure2.spec.ts`(저장소 밖, 기존 도구 재사용), `:app:bootWar` WAR(b0d33c2 기준 다시 빌드) + Vite + 기존 Compose 프로젝트 `yhs-stfe05-e2e`·`yhs-stfe05-media` | 실행 전 다른 `yhs-stfe05` 컨테이너·포트 사용 없음 확인. 끝나면 `stop`(Volume 유지, [FE-D039](../decisions.md#1-확정-결정) 예외는 #126 한정 승인 그대로). 성공 판정은 누른 순간 이전 PeerConnection이 `disconnected`이고 서버가 INTERRUPTED인 경우만(2026-12-13 사용자 조건) |
| 실측 1회차(교체 경로) | `python -I run2.py <WAR>` | 통과(36.2초), 1회로 종료. MediaMTX Control API로 송출 세션을 끊은 뒤 이전 연결이 7.7초에 `disconnected`, 8.5초에 `다시 연결`이 켜져 누름. 그 순간 이전 연결 `disconnected`(ICE도 `disconnected`), 화면은 재연결 대기·불안정 안내·송출 중단 버튼. 결과: `/reconnect` 1회, 새 WHIP 1회. **DELETE 수행**: 이전 세션 DELETE 1회를 새 WHIP POST보다 먼저 보냄, 응답 404(서버가 먼저 끊은 세션). **세션 잔존**: MediaMTX 세션 `publish`·`read` 각 1개로 이전 송출 세션 남지 않음, 이전 연결 최종 `closed`. 시청자는 클릭 없이 복구(2초에 60프레임·음성 101패킷·소리 에너지 증가). 종료 뒤 세션 0, 미디어 요청 7건 중 쿠키 0, 페이지 오류 0 |

### 2026-12-12 ST-FE-05(Issue #126) 재연결·종료 UI — 브랜치 `feature/126-frontend-streaming-reconnect`, 기준 8eef033 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| 준비 | `npm ci` | 296개 설치 |
| RED(API) | `npx vitest run src/features/streaming/streamingApi.test.ts` | 44건 중 17건 실패(`reconnectStream`·`stopBroadcast` 없음, 503 코드 구분 없음) |
| RED(송출) | `npx vitest run src/features/streaming/publisher.test.ts` | 18건 중 8건 실패(`reconnect`·`cancelReconnect` 없음) |
| RED(종료) | `npx vitest run src/features/streaming/broadcastEnding.test.ts` | 모듈 없음으로 실행 실패 |
| RED(스튜디오 세션) | `npx vitest run src/features/streaming/studioSession.test.ts` / `cameraStudioSession.test.ts` | 40건 중 3건 / 35건 중 3건 실패(`reconnect` 없음). PC 1건은 이후 테스트의 공유 종료 흉내(`stop`→`endByUser`)를 고쳤다 |
| RED(재생 복구) | `npx vitest run src/features/streaming/playbackSession.test.ts` | 31건 중 4건 실패(INTERRUPTED→LIVE 자동 연결 없음). FE-D127 (2) 기대 테스트 2건은 FE-D131 기대로 바꿨다 |
| RED(스튜디오 화면) | `npx vitest run src/app/pages/StudioPage.test.tsx` | 78건 중 18건 실패(진입·다시 연결·방송 종료 없음). 처음부터 통과한 503 구분 1건은 컴파일 때문에 문구를 먼저 넣었기 때문이고, 이탈 때 `/stop` 미호출 1건은 기존 동작 회귀 확인이다 |
| 상세 화면 | `npx vitest run src/app/pages/BroadcastDetailPage.test.tsx` | FE-D127 (2) 기대 테스트 2건을 FE-D131 기대로 바꾸고 1건을 더했다. `playbackSession` 구현 뒤에 바꿔 화면 단위 RED는 관찰하지 않았다. 1건은 실패 뒤 상태 확인 조회로 응답 순번이 밀리는 테스트 가정 오류를 고쳤다. 81건 통과 |
| 최종 | `npx vitest run` / `npm run lint` / `npm run build` | 92파일 1732건 통과 / 0 / 성공(build에서 테스트 타입 오류 1건을 고친 뒤 재실행) |
| RED(S6 리뷰 반영) | `npx vitest run src/app/pages/StudioPage.test.tsx` | 82건 중 2건 실패(종료 실패 안내가 송출 유지로 단정하고 거부 이유를 안 보임, 이탈 확인 취소 때 포커스가 방송 종료 버튼으로 감). 함께 더한 2건(캡처를 모두 끈 뒤 재연결, 종료 실패 뒤 확인 조회 실패)은 기존 동작의 누락 테스트라 처음부터 통과 |
| 최종(S6 리뷰 반영 뒤) | `npx vitest run` / `npm run lint` / `npm run build` | 92파일 1736건 통과 / 0 / 성공 |
| 실측 환경 | 일회성 Playwright 스크립트(저장소 밖), Windows Chrome headless, `:app:bootWar` WAR + Vite + 새 Compose 프로젝트 `yhs-stfe05-e2e`·`yhs-stfe05-media` | ST-FE-02·ST-FE-04 실측 도구를 재사용했다. 서브넷 10.246.0.0/24, Caddy 28443, 탭 캡처(빨간 화면·440Hz), 시청 탭은 자동재생 허용 플래그를 썼다(자동재생 제한 대응은 ST-FE-04 실측). 끊김은 MediaMTX Control API로 송출 세션을 끊어 흉내 냈다. 실행 전 컨테이너·포트·서브넷 충돌이 없음을 확인했고, #125 컨테이너(`yhs-stbe10-*`)는 건드리지 않았다 |
| 실측 정리([FE-D039](../decisions.md#1-확정-결정) 예외) | `docker compose up -d --wait -V`(E2E 묶음)·`up -d`(미디어) → 끝나면 `stop` | 프로젝트 이름과 `down -v` 정리를 따르지 않는 것은 2026-12-12 사용자 승인이며 Issue #126 실측에만 적용한다. 컨테이너 5개는 중지 상태로 남아 있다 |
| 실측 1차·2차 | 같은 스크립트 | 실패(측정 환경 문제). 1차: Vite 포트 5273이 Windows 예약 포트 범위(5187~5286)에 들어가 개발 서버가 뜨지 않음 → 실측 포트만 5300으로 바꿈. 2차: 1~4단계 통과 뒤 종료 확인 문구를 정확한 문자열("다시 연결할 수 없")로 찾아 실패. 화면 문구는 "다시 연결하거나 이어서 송출할 수 없습니다"로 요구에 맞아 판정만 고쳤다 |
| 실측 3차 | 같은 스크립트 | 통과(3.4분). **LIVE 진입**: 다른 탭의 스튜디오는 안내만, 캡처 0. 끊김 뒤 그 탭은 INTERRUPTED를 확인하고 스튜디오를 열며 캡처가 없어 `다시 연결`이 꺼짐. **끊김**: 송출 세션을 끊은 뒤 약 18초에 재연결 대기·`다시 연결` 켜짐·남은 시간 표시, 캡처 유지. **재연결**: 두 번 클릭에 `/reconnect` 1회·새 WHIP 1회, LIVE, 세션 publish·read. **시청자 복구**: 클릭 없이 새 WHEP 1회, 2초에 약 60프레임·음성 101패킷·소리 에너지 증가(음소거 아님). 두 번째 끊김 뒤에도 같음. **재진입**: JSP 목록의 INTERRUPTED 행에 `다시 연결` 링크만 있음(`방송하기` 없음) → 캡처 없이 진입, `다시 연결` 꺼짐·안내 → 화면 선택 뒤 재연결 → LIVE. **종료**: 확인 문구 "…다시 연결하거나 이어서 송출할 수 없습니다", `/stop` 1회, 방송 종료 표시, 캡처 트랙 모두 정지, WHIP DELETE 1회(404, 서버가 먼저 끊음), MediaMTX 세션 0, 시청자 "방송이 끝났습니다."·영상 없음, 이후 `/stop`·`/reconnect` 추가 없음. **마감**(B 방송): 마감 전 `다시 연결` 켜짐, 마감 0.1초 뒤 꺼짐·상태는 재연결 대기 그대로, 5.1초 뒤 서버 자동 종료로 방송 종료 표시·캡처 정지. 미디어 요청 14건 중 쿠키 0. 페이지 오류 0 |
| 실측하지 않은 것 | — | 경쟁 조건(재연결 중 종료, 늦은 WHIP 응답의 Location 정리, 종료 실패·응답 유실, 이전 조회 응답의 ENDED 덮어쓰기)은 강제 실측하지 않고 Vitest로 확인했다(2026-12-12 사용자 조건). 실제 네트워크 단절·숨은 탭·모바일 카메라 재연결·외부망은 ST-FE-07 |

### 2026-12-12 ST-FE-04(Issue #122) CodeRabbit 리뷰 반영 — 기준 323ca3f + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED | `npx vitest run src/app/pages/BroadcastDetailPage.test.tsx` | 79건 중 3건 실패(숨은 탭에서 접수한 확인 유실, 보이는 탭에서 접수한 확인의 탭 복귀 조회, 음소거 중 불안정 안내 가려짐). 76건 통과 |
| RED(자체 리뷰 반영) | 같은 명령 | 80건 중 1건 실패(재생이 막힌 동안 불안정 안내가 직접 재생 안내를 가림). 79건 통과 |
| 최종 | `npx vitest run` / `npm run lint` / `npm run build` | 전체 3회 중 2회는 1건씩 실패(1675건 중 1674건 통과), 마지막 1회는 1675건 모두 통과 / 0 / 0. 실패한 테스트는 실행마다 달랐고 둘 다 이번에 바꾸지 않은 인증 테스트다(`AuthProvider.test.tsx`의 retry 두 번 호출, 재설정 204 → `/login` 이동). `AuthProvider.test.tsx` 단독 3회는 통과했다. 다른 작업의 테스트가 함께 돌던 때라 부하로 인한 시간 의존 실패로 추정하며, 원인은 확인하지 않았다. 실측은 다시 하지 않았다 |

### 2026-12-12 ST-FE-04(Issue #122) 시청 플레이어 — 브랜치 `feature/122-frontend-streaming-player`, 기준 faab56f + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| 변경 전 기준 | `npx vitest run` | 1611건 통과 |
| RED(로직) | `npx vitest run src/features/streaming/playbackSession.test.ts src/features/streaming/autoplay.test.ts` | 34건 중 28건 실패(동작 없는 뼈대). 통과 6건은 "하지 않아야 한다"는 단언이다 |
| RED(화면) | `npx vitest run src/app/pages/BroadcastDetailPage.test.tsx` | 72건 중 22건 실패(시청 영역 없음). 통과 50건은 기존 상세 테스트 |
| GREEN·전체 회귀(리뷰 전) | `npx vitest run` / `npm run lint` / `npm run build` | 91파일 1668건 통과 / 0 / 0 |
| RED(자체 리뷰 반영) | `npx vitest run src/app/pages/BroadcastDetailPage.test.tsx` | 76건 중 3건 실패(숨은 탭 상태 확인 누락, 안내 영역 교체, 포커스 유실). 73건 통과 |
| 최종 | `npx vitest run` / `npm run lint` / `npm run build` | 91파일 1671건 통과 / 0 / 0 |
| 실측 환경 | 일회성 Playwright 스크립트(저장소 밖), Chrome headless, 실행 WAR + Vite + 새 Compose 프로젝트 `yhs-stfe04-e2e`·`yhs-stfe04-media` | ST-FE-02 실측 스크립트를 재사용했다. 서브넷 10.248.0.0/24, Caddy 28443, 자동재생 허용 플래그 없음. 송출은 화면 대신 앱 모듈로 했다 |
| 실측 정리([FE-D039](../decisions.md#1-확정-결정) 예외) | `docker compose up -d --wait -V`(E2E 묶음)·`up -d`(미디어) → 끝나면 `stop` | 프로젝트 이름과 `down -v` 정리를 따르지 않는 것은 2026-12-12 사용자 승인이며 Issue #122 실측에만 적용한다. 새 익명 볼륨(`-V`)으로 시작했고, 컨테이너 5개는 중지 상태로 남아 있다 |
| 실측 1차~3차 | 같은 스크립트 | 실패(측정 환경 문제). 1차: 볼륨 경로 오타로 미디어 서버가 뜨지 않음. 2차: 연결이 생기기 전에 통계를 읽음. 3차: Playwright의 페이지 검사가 사용자 조작으로 인정돼 자동재생 제한이 풀림 → 재생을 시작할 때까지 시청 페이지를 건드리지 않게 했다 |
| 실측 4차, 5차(리뷰 반영 뒤) | 같은 스크립트 | 둘 다 통과(각 1.6분). **자동재생 제한**: READY로 연 뒤 LIVE가 되자 자동 연결, 사용자 조작 없이 소리 재생이 `NotAllowedError`로 막혀 음소거로 재생하고 `소리 켜기`로 소리가 남. **목록 클릭 진입**: 안내 없이 소리까지 재생. **비로그인 재생**: 2초에 약 60프레임·음성 패킷 100개. **반복 조회** 3회에도 WHEP 요청은 늘지 않음. **연결 실패**(WHEP 차단): 상태 조회 1회, 12초 동안 WHEP 시도 1회, `다시 연결` 두 번 클릭에 연결 하나. **이탈**: 서버 시청 세션이 사라짐. **송출 끊김**: 시청 연결의 `failed` 알림보다 5초 조회가 먼저 INTERRUPTED를 알아, 오류 표시 없이 INTERRUPTED 안내로 바뀌고 시청 세션 0. **LIVE 복귀**: 8초 동안 자동 WHEP 요청 0, `다시 연결`로 재생(INTERRUPTED로 들어온 화면 포함). **ENDED**: 종료 API 뒤 안내만 남고 8초 동안 요청 0, 세션 0. 미디어 요청 12건에 쿠키 없음, WHEP에 `Authorization` 없음 |
| 실측하지 않은 것 | — | 숨은 탭, 음소거 재생까지 막히는 경우, 404는 Vitest로만 확인했다. 기존 E2E(E2E-16~E2E-19)는 실행하지 않았다. 모바일 시청·외부망은 ST-FE-07 |

### 2026-12-11 ST-FE-03(Issue #119) 모바일 방송 스튜디오 — 브랜치 `feature/119-frontend-streaming-mobile-studio`, 기준 c6f0f23 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED(로직) | `npx vitest run src/features/streaming/wakeLock.test.ts src/features/streaming/cameraStudioSession.test.ts` | 41건 중 38건 실패(동작 없는 뼈대). 통과 3건은 "하지 않아야 한다"는 단언이다 |
| RED(화면) | `npx vitest run src/app/pages/StudioPage.test.tsx` | 60건 중 24건 실패(방송 방식 선택·카메라 화면 없음). 통과 36건은 기존 PC 테스트 |
| 중간 실패 | `npm run lint` | 6건. 함수 이름 `use`가 React Hook 규칙에 걸려 `adopt`로 바꿨다 |
| GREEN·전체 | `npx vitest run` / `npm run lint` / `npm run build` | 89파일 1606건 통과 / 0 / 0 |
| RED(리뷰 반영) | `npx vitest run` 대상 3파일 | 5건 실패: 소리 안내 모순, 전환 중 옛 안내 잔류, 되돌림 안내 잔류, Wake Lock 자동 해제 안내 없음, 앞 실패로 남은 리스너의 여파 1건. 실기기 실측 뒤의 수정이며 실측은 다시 하지 않았다 |
| GREEN·전체(리뷰 반영 뒤) | `npx vitest run` / `npm run lint` / `npm run build` | 89파일 1611건 통과 / 0 / 0 |
| 실측 환경 | 일회성 자동화(저장소 밖): 휴대폰은 새 탭 하나에만 붙는 CDP, 시청은 PC Chrome(Playwright). `:app:bootWar`로 만든 WAR + Vite + 새 Compose 프로젝트 `yhs-stfe03-e2e`·`yhs-stfe03-media` | Galaxy S10 5G(SM-G977N, Android 12), Chrome 159. `adb reverse`로 휴대폰의 `http://127.0.0.1:5273`을 PC Vite에 연결했고 영상은 Wi-Fi UDP 8189로 흘렀다. 미디어 설정 사본으로 서브넷 10.249.0.0/24를 썼다(저장소 설정·보안 정책은 그대로). ADB는 공식 platform-tools를 임시 폴더에 받아 썼다 |
| 실측 정리([FE-D039](../decisions.md#1-확정-결정) 예외) | E2E 묶음 `docker compose up -d --wait -V`, 미디어 묶음 `up -d` → 끝나면 `stop` | 프로젝트 이름과 `down -v` 정리를 따르지 않는 것은 2026-12-11 사용자 승인이며 Issue #119 실측에만 적용한다. 새 익명 볼륨(`-V`)으로 시작했고, 컨테이너 5개는 중지 상태로 남아 있다. ADB는 이번에 더한 `reverse`·`forward` 하나씩만 제거했다. 휴대폰은 시작 전 `127.0.0.1`에 쿠키·저장소가 없음을 확인했고, 끝날 때마다 테스트 쿠키 3개를 지우고 탭을 닫았다. 회전 설정은 원래 값이다 |
| 자동화 시험 | 같은 스크립트, PC Chrome(임시 프로필·가짜 카메라) | 통과. 실기기 결과로 치지 않는다. 방향이 없는 카메라에서 전환이 실패해 이전 카메라로 되돌아가는 것을 확인했다 |
| 사전 확인 1차·2차 | 휴대폰에서 인증·API·WHIP·ICE까지 | 1차 실패(Android Chrome이 `/json/new` 탭 만들기를 거절. `Target.createTarget`으로 바꿈) → 2차 통과. ICE 원격 후보 `host/udp` 휴대폰 Wi-Fi |
| 본 실측 1차 | 같은 스크립트 전체 | 자동 판정은 통과했으나 후면 영상이 단색이라 후면은 확인하지 못한 것으로 처리(휴대폰이 놓여 있었다). 단색이면 실패하도록 판정을 강화했다 |
| 본 실측 2차 | 같은 스크립트 전체(후면 렌즈가 보이게 세움) | 통과(1.2분). **송출**: 전면 카메라 720x1280·마이크, `/start` 1회, LIVE. **비로그인 시청**: 3초에 약 90프레임, 실제 장면(밝기 편차 70)·소리 수신. **음소거**: 소리 0.00003, 해제 뒤 다시 들림. **전환**: 후면·전면 모두 실제 장면 전달, 옛 트랙 정지. **회전**: 시청 영상 720x1280 → 1280x720 → 720x1280으로 계속 재생, 미리보기 잘림·가로 넘침 없음. **홈 화면 왕복**: 영상이 이어지고 Wake Lock을 다시 얻음. **동일성**(음소거·전환·회전·왕복 뒤): PeerConnection 1개·offer 1회·오디오 출력 트랙·서버 송출 세션이 그대로. **중단**: 카메라·마이크 트랙·AudioContext·PeerConnection 정리, Wake Lock 모두 해제하고 다시 요청하지 않음, 서버 세션 없음, 화면은 서버의 `재연결 대기` 표시. 미디어 요청에 쿠키 없음 |
| 미실행 | — | iOS Safari·외부망(ST-FE-07), OS가 카메라를 멈추는 상황(전화 등)과 권한 거부·장치 없음의 실기기 재현, 실기기의 전환 실패 복구, 서버 ENDED 전환(모두 Vitest로만 확인) |

### 2026-12-11 ST-FE-02(Issue #115) PC 방송 스튜디오 — 브랜치 `feature/115-frontend-streaming-pc-studio`, 기준 26f7223 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED(로직) | `npx vitest run src/features/streaming/{audioMixer,publisher,pcStudio,mediaConnection}.test.ts` | 71건 중 49건 실패(미구현 스텁 46, `replaceVideoTrack` 없음 3). 통과 22건은 기존 테스트 |
| RED(화면) | `npx vitest run src/app/pages/StudioPage.test.tsx` | 28건 모두 실패(경로 없음) |
| 중간 실패 | 같은 명령 | 22건 실패. Windows에서 `pcStudio.ts`와 `PcStudio.tsx`의 이름이 겹친 것이 원인이라 `studioSession.ts`로 바꿨다. 1건은 테스트의 인증 오류 코드가 계약과 달랐다 |
| GREEN | 같은 명령들 | 모두 통과 |
| JSP 링크 | Backend 기록은 [broadcast regression-log](../../broadcast/regression-log.md) | RED → GREEN |
| 실측 환경 | 일회성 Playwright 스크립트(저장소 밖), Chrome headless, 실행 WAR + Vite + 새 Compose 프로젝트 `yhs-stfe02-e2e`·`yhs-stfe02-media` | 서브넷 10.253.0.0/24, Caddy 18443. 탭 캡처와 Chrome 가짜 마이크를 썼다 |
| 실측 정리([FE-D039](../decisions.md#1-확정-결정) 예외) | `docker compose up -d --wait -V`(E2E 묶음)·`up -d`(미디어) → 끝나면 `stop` | 프로젝트 이름과 `down -v` 정리를 따르지 않는 것은 2026-12-11 사용자 승인이며 Issue #115 실측에만 적용한다. 승인이 컨테이너·볼륨 삭제를 빼고 실행·중지만 허용해 `down -v`는 하지 않았다. 대신 E2E 묶음을 새 익명 볼륨(`-V`)으로 시작해 이전 데이터가 섞이지 않게 했다. 최종 코드 재실측은 다른 작업이 `yhs-e2e`를 쓰고 있어 `yhs-stfe02b-e2e`·`yhs-stfe02b-media`로 했다. 네 프로젝트의 컨테이너·볼륨·네트워크는 중지 상태로 남아 있다 |
| 실측 1차 | 같은 스크립트 | 실패. 송출·LIVE·영상은 정상이나 시청 소리가 무음. 원인은 Playwright 기본 플래그 `--mute-audio`(빼면 캡처 원본에 소리가 잡힘) |
| 원인 분석에서 찾은 결함 | 화면 소리의 원본·믹서·수신 음량 동시 측정 | Chrome이 화면 소리에 음성 통화용 처리를 켜 440Hz 지속음이 약 0.11에서 0.006으로 줄었다. `screenCapture.ts`에서 끈 뒤 세 지점 모두 0.05로 일정(원음 0.05). 회귀 테스트 1건 추가(RED → GREEN) |
| 실측 2차 | 같은 스크립트 | 통과(1건 44초). **진입·송출**: JSP 링크 → 스튜디오 → 탭 선택 → "방송 시작" 두 번 클릭에 `/start` 1회, LIVE. **비로그인 시청**: 화면 색과 440Hz 확인. **공유 종료**(캡처 탭 닫기): 안내 표시, 같은 서버 세션. **재선택 2회**: 영상 색·소리가 새 화면 것으로 바뀌고 이전 화면 소리는 빠짐, 서버 세션·PeerConnection 1개 유지, 옛 트랙 정지. **마이크**: 켜면 들리고 음소거하면 무음, 해제·장치 변경 뒤 다시 들림. **이탈 취소**: 송출 유지. **중단**: 트랙·AudioContext·PeerConnection 정리, 서버 세션 0, 화면은 서버의 `재연결 대기`를 표시하고 JSP 링크가 사라짐 |
| Vitest 전체·정적 검사·빌드(실측 뒤) | `npx vitest run` / `npm run lint` / `npm run build` | 87파일 1528건 통과 / 0 / 0 |
| 리뷰 지적 반영 | `npx vitest run src/app/pages/StudioPage.test.tsx src/features/streaming/studioSession.test.ts` (RED → GREEN) | 4건 실패(의도: 로그인 화면 이동 확인 누락, 중단 확인 재등장, 동의 없는 이동, 교체 실패 문구) → 통과. 보안 리뷰 지적 0건 |
| FE-D118(캡처 중 조회 유지) | `npx vitest run src/app/pages/StudioPage.test.tsx` (RED → GREEN) | 추가 5건 중 3건 실패(의도. 2건은 기존 동작 유지 확인) → 통과 |
| 반영 뒤 전체 | `npx vitest run` / `npm run lint` / `npm run build` | 87파일 1536건 통과 / 0 / 0 |
| 최종 코드 재실측(Commit 직전) | 위 실측과 같은 자동화. 다른 작업의 로컬 환경과 겹치지 않게 Compose 이름·포트·네트워크를 분리 | 1건 통과(55.5초): `/start` 1회로 LIVE, 시청 영상·소리, 공유 종료와 재선택 2회에도 같은 서버 세션, 마이크 음소거·장치 변경, 이탈 취소, 중단 뒤 정리. 탭 숨김(모의)과 조회 500(주입) 중에도 조회·송출이 이어짐(FE-D118). 쓴 컨테이너는 중지 |
| CodeRabbit 리뷰 반영(커밋 5ccd70e 뒤) | `npx vitest run src/features/streaming/studioSession.test.ts src/app/pages/StudioPage.test.tsx` (RED → GREEN) | 추가·보강한 테스트 중 3건 실패(의도: 교체 대기 화면이 정리되지 않음, 새 마이크를 얻어도 오류가 남음, 연결 실패 뒤 캡처를 끌 수 없음) → 통과. 방어 코드 제거 변이 4건 모두 검출 |
| 반영 뒤 전체 | `npx vitest run` / `npm run lint` / `npm run build` | 첫 실행은 1건 실패(`eslintBoundaries.test.ts`가 5초 제한을 넘김. 변경과 무관하며 다시 실행하니 통과) → 87파일 1541건 통과 / 0 / 0. 실측은 하지 않았다 |
| 미실행 | — | 모니터·창 캡처와 시스템 소리, 실제 마이크, 브라우저 이탈 확인 창(`beforeunload`)의 실제 표시, 서버 ENDED 전환(Vitest로만 확인) |

### 2026-12-11 ST-FE-01(Issue #112) Streaming API·WebRTC 공통 기반 — 브랜치 `feature/112-frontend-streaming-webrtc-base`, 기준 fa760cf + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED(API·URL·fetch) | `npx vitest run src/features/streaming` | 75건 중 73건 실패(미구현 스텁). 통과 2건은 "하지 않아야 한다"는 단언이라 스텁에서도 통과했고, 아래 변이로 검출을 확인했다 |
| RED(연결·프록시) | `npx vitest run src/features/streaming/mediaConnection.test.ts scripts/mediaProxy.test.ts` | 28건 모두 실패(미구현 스텁) |
| GREEN | `npx vitest run src/features/streaming scripts/mediaProxy.test.ts` | 5파일 103건 통과 |
| 변이 검사 | 방어 코드를 하나씩 제거(15건) | 14건 검출. 미검출 1건(`createOffer` 뒤 종료 확인)은 뒤쪽 확인과 겹치는 코드라 지웠다 |
| Vitest 전체 | `npx vitest run` | 83파일 1449건 통과 |
| 정적 검사·빌드 | `npm run lint` / `npm run build`(typecheck 포함) | 0 / 0 |
| 리뷰 반영 뒤(실측 뒤) | `npx vitest run` / `npm run lint` / `npm run build` | 83파일 1450건 통과 / 0 / 0. 취소 테스트 1건 추가·단언 보강(POST를 일찍 끊는 변이에서 2건 실패 확인), 상태 값 목록을 `Record`로 변경(상태 누락 변이에서 컴파일 실패 확인). 연결 동작 코드는 바뀌지 않아 실측은 다시 하지 않았다 |
| 실제 MediaMTX 실측 환경 | 일회성 Playwright 스크립트(저장소 밖), Chrome headless, 실행 WAR + Vite + 별도 Compose 프로젝트 `yhs-stfe01-e2e`·`yhs-stfe01-media`([FE-D039](../decisions.md#1-확정-결정) 예외, 이번 실측 한정 승인) | Caddy 호스트 포트 18443. 10.251.0.0/24를 다른 프로젝트 네트워크가 쓰고 있어 설정 사본과 `STREAMING_PUBLISH_APIALLOWEDNETWORKS`로 10.252.0.0/24를 썼다(저장소 설정은 그대로). 요청 확인용 중계를 Vite와 Caddy 사이에 두었다 |
| 실측 1차·2차 | 같은 스크립트 | 실패(측정 환경 문제). 1차: 연결·영상·음성은 정상이었으나 Playwright가 `keepalive` DELETE를 관찰하지 못해 요청 수 확인 실패 → 중계로 확인. 2차: DB 볼륨에 이전 실행의 비밀번호가 남아 Backend 기동 실패 → 새 익명 볼륨으로 실행 |
| 실측 3차 | 같은 스크립트 | 통과(1건 22초). **송출**: 로그인·OTP·방송 생성 뒤 WHIP 201, 방송 LIVE·`publishConfirmed` true. **비로그인 시청**: 5초 동안 영상 151프레임·음성 251패킷 증가, 패킷 손실 0, 화면 색 변화 확인. **종료**: `close()` 3회에 DELETE 1회, 결과 `deleted`, MediaMTX 세션 목록에서 사라짐(시청·송출 각각), 캡처 트랙은 `live` 유지. **POST 도중 취소**: 201 뒤 DELETE 200, 남은 세션 없음. 미디어 요청 6건 모두 쿠키 없음, `Authorization`은 WHIP POST에만 있음 |
| 실측에서 확인한 동작 | 위와 같음 | 연결된 뒤 닫으면 DELETE 응답이 404다. 로컬 연결을 닫는 순간 MediaMTX가 세션을 먼저 끝내기 때문이며, 404를 정리 성공으로 보는 처리가 맞다. 방송 종료 API·ENDED는 범위 밖이라 확인하지 않았다 |
