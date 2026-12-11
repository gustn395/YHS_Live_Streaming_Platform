# frontend/streaming — decisions

FE streaming 모듈 화면의 결정 이력·이유·미결 원본이다. FE 공통 결정·ID 규칙은 [공통 decisions.md](../decisions.md), 문서 위치는 [FE-D109](../decisions.md#1-확정-결정).
작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 확정 결정

| ID | 결정 | 이유 | 출처·날짜 |
| --- | --- | --- | --- |
| FE-D110 | 미디어 요청 출처([FE-D002](../decisions.md#1-확정-결정) 보완): (1) WHIP·WHEP 요청은 화면과 같은 출처로만 보내고 CORS를 열지 않는다. (2) 개발 중에는 Vite dev server가 `/live`를 프록시하고, 로컬 Backend의 `STREAMING_MEDIA_PUBLIC_BASE_URL`을 화면 출처로 맞춘다. (3) Backend가 준 미디어 URL과 응답 `Location`의 세션 URL 모두 동일 출처와 허용 경로([ST-D007](../../streaming/decisions.md#1-확정-결정))를 검증하고, 어긋나면 요청을 보내지 않는다 | 화면과 미디어 주소의 출처가 다른데 MediaMTX는 CORS를 열지 않는다(`webrtcAllowOrigins: []`). 같은 출처만 허용하면 송출 자격증명이 다른 곳으로 나가지 않는다 | ST-FE-01 1라운드 Q2=a + 사용자 보완, Issue #112, 2026-12-11 |
| FE-D111 | 미디어 전용 `fetch`([FE-D013](../decisions.md#1-확정-결정)의 예외): (1) WHIP·WHEP 요청과 세션 종료는 Streaming 내부(`features/streaming`)의 전용 `fetch`로 보내고 [FE-D110](#1-확정-결정)의 허용 경로에만 쓴다. (2) `credentials: 'omit'`으로 쿠키를 보내지 않고, 리다이렉트를 따라가지 않으며, 송출 자격증명을 로그에 남기지 않는다. (3) 공통 Axios Client의 `/api` 제한은 그대로 둔다 | 공통 Client의 XHR은 같은 출처 요청에서 쿠키를 뺄 수 없다. MediaMTX에는 로그인 쿠키가 필요 없다. 공통 Client를 `/live`까지 넓히면 모든 API의 보안 검사가 함께 넓어진다 | ST-FE-01 1라운드 Q3=a + 사용자 보완, Issue #112, 2026-12-11 |
| FE-D112 | 연결과 캡처의 책임, 세션 정리: (1) 연결 관리(PeerConnection·WHIP/WHEP 세션)와 캡처 관리(카메라·마이크·화면)를 분리한다. 연결이 실패하거나 끊기면 연결만 정리하고 캡처는 유지한다. (2) 공통 연결 기반은 방송 상태 판단, 자동 재시도, 재연결 API 호출을 하지 않는다. (3) 캡처는 후속 화면이 명시적 종료·화면 이탈·ENDED 확정 때 정리한다. (4) 취소·실패 때 `Location`을 확보한 세션은 DELETE로 정리를 시도한다. 취소 뒤 늦게 도착한 응답도 포함한다. 확보하지 못한 세션은 로컬 연결만 정리하고 서버 측 정리 정책에 맡긴다 | 캡처를 유지하면 재연결할 때 화면 공유를 다시 고르지 않는다. 송출 자격증명이 1회용이라([ST-D020](../../streaming/decisions.md#1-확정-결정)) 연결 기반이 혼자 재시도할 수 없다. `Location` 없이는 브라우저가 서버 세션을 끝낼 수 없다 | ST-FE-01 1라운드 Q4=a + 사용자 보완, ② 보완, Issue #112, 2026-12-11 |

## 2. 미결

- 미정 (결정 전)

## 3. 변경 이력

| 날짜 | 변경 |
| --- | --- |
| 2026-12-07 | 문서 신설(Issue #97, ST-DOC-01, FE-D109). 화면 결정은 각 ST-FE 작업에서 정한다([ST-D002](../../streaming/decisions.md#1-확정-결정)) |
| 2026-12-11 | FE-D110~FE-D112 기록(Issue #112, ST-FE-01 1라운드 Q2~Q4, ② 보완) |
