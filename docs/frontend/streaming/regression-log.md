# frontend/streaming — regression-log

FE streaming 모듈에서 실제 실행한 테스트 결과다. 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 실행 기록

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
