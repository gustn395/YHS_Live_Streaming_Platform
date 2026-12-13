# chat — stomp-protocol

WebSocket/STOMP 메시지 계약(연결·Destination·인증·인가·메시지 형식·오류)의 원본이다([CH-D001](decisions.md#1-확정-결정)). REST 계약은
[module.md](module.md) 1장과 Swagger Spec, 결정 이유는 [decisions.md](decisions.md), 실행 결과는 [regression-log.md](regression-log.md)에 둔다.
작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

구현 전이다. 각 절의 값은 결정한 Issue(괄호의 미결 ID)가 이 문서에 적는다. 원문 값은 "원안"이며 확정 계약이 아니다([CH-D002](decisions.md#1-확정-결정)).

## 1. 구성

원안([source-plan.md](source-plan.md) 4.2). 확정은 CH-BE-03([CH-U03](decisions.md#2-미결)·[CH-U17](decisions.md#2-미결)).

| 항목 | 원안 | 상태 |
| --- | --- | --- |
| 연결 Endpoint | `/ws/chat` | 원안 |
| 발신 Destination | `/app/chat/{broadcastId}/send` | 원안 |
| 구독 Destination | `/topic/chat/{broadcastId}` | 원안 |
| 개인 오류 Destination | `/user/queue/errors` | 원안 |
| 브로커 | Spring Simple Broker(단일 인스턴스 전제, [G-D016](../policy.md#3-공통-결정-이력)) | 원안 |

## 2. 인증·인가

### 2.1 전제 (기존 확정 사실)

- Access Token은 HttpOnly 쿠키 `__Host-yhs_at`(Path=/, SameSite=Strict, 15분)로만 전달되고 스크립트가 읽을 수 없다([MB-D012](../member/decisions.md#1-확정-결정)·[MB-D013](../member/decisions.md#1-확정-결정)).
- 로그인 세션 유효성은 global 포트 `LoginSessionVerifier`로 확인한다. 없으면 인증 실패, 저장소 오류는 통과시키지 않는다([G-D006](../policy.md#3-공통-결정-이력)·[G-D007](../policy.md#3-공통-결정-이력)).
  로그아웃·모든 기기 로그아웃·정지·역할 변경·탈퇴는 로그인 세션을 폐기한다([policy.md member 규칙](../policy.md#member)).
- CSRF는 `XSRF-TOKEN` 쿠키(스크립트에서 읽을 수 있음)와 헤더 이중 제출 방식이다([G-D014](../policy.md#3-공통-결정-이력)).
- 세션 유효성과 Access Token 유효기간은 별개 검증 대상이다([CH-D002](decisions.md#1-확정-결정) (1)).

### 2.2 연결·프레임 인증과 Destination 인가

- 미정 (결정 전)

## 3. 메시지 형식

원안은 [source-plan.md](source-plan.md) 4.3(전송 요청)·4.4(수신)·4.5(삭제 이벤트)다. 같은 구독 Destination에 오는 형식의 구분은
[CH-U16](decisions.md#2-미결)(CH-BE-03), 필드별 세부는 해당 Issue에서 정한다. 이미 정한 것: 본문 입력 규칙 [CH-D006](decisions.md#1-확정-결정), clientMessageId 멱등 판정 [CH-D007](decisions.md#1-확정-결정), 닉네임은 표시할 때 조회 [CH-D009](decisions.md#1-확정-결정), messageId 순서는 DB 커밋 순서이며 전파 순서가 아님 [CH-D008](decisions.md#1-확정-결정). 후원 필드는 [CH-U14](decisions.md#2-미결).

### 3.1 확정 형식

- 미정 (결정 전)

## 4. 오류

- 미정 (결정 전)

## 5. 경로 연결

- 미정 (결정 전)

## 6. 검증

- 해당 없음 (구현 전)
