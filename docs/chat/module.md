# chat — module

작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. To-Be 설계

기획안 원문은 [source-plan.md](source-plan.md)이고, 원문과 다른 확정 정책은 그 머리말 대조표에 있다. 미결의 후보안은 여기에 적지 않고
결정한 Issue가 이 절을 고친다([CH-D002](decisions.md#1-확정-결정)).

### 1.1 책임과 경계

- 소유: 채팅 메시지(저장·조회·논리 삭제·만료 삭제), WebSocket/STOMP 처리, 전송 제한, 채팅 접속 상태(원문 6장).
- 소유하지 않음: 방송 상태의 판정·전이(broadcast), 회원 인증·토큰 발급과 로그인 세션 폐기(member·global), 결제·후원 거래(donation),
  영상 송출과 시청자 수(streaming). Chat은 Streaming·MediaMTX에 의존하지 않고 방송 상태를 기준으로 동작한다(원문 11장).
- 다른 모듈의 Entity·Repository를 쓰지 않고 공개 계약과 ID만 쓴다([backend/README.md 5장](../../backend/README.md#5-모듈과-패키지-규칙), [G-D015](../policy.md#3-공통-결정-이력)).

### 1.2 기존 계약 재사용 (확정, 코드 기준 2026-12-13)

| 필요 | 쓰는 계약 | 원본 | 비고 |
| --- | --- | --- | --- |
| 현재 회원 | `@CurrentMember`(`AuthenticatedMember`: memberId·role·sessionId) | [G-D006](../policy.md#3-공통-결정-이력) | REST에 쓴다. WebSocket에서 인증 주체를 얻는 방식은 [CH-U03](decisions.md#2-미결) |
| 로그인 세션 유효성 | global `LoginSessionVerifier.verify(sessionId, memberId)` | [G-D007](../policy.md#3-공통-결정-이력) | 세션 폐기 반영. Access Token 유효기간과 별개([CH-D002](decisions.md#1-확정-결정) (1)) |
| 비로그인 허용 경로 | global `PublicEndpointContributor` | [G-D004](../policy.md#3-공통-결정-이력), [G-D018](../policy.md#3-공통-결정-이력) | 기록 조회·WebSocket 연결 경로 등록 |
| 회원 닉네임 | `member.app.api.MemberQueryApi`(`findById`, `findAllByIds` 최대 100개) | [member module.md](../member/module.md) 3장, [MB-D029](../member/decisions.md#1-확정-결정) | 탈퇴 회원은 고정 닉네임. 사용 방식은 [CH-U12](decisions.md#2-미결) |
| 방송 상태·소유자 | `broadcast.app.api.BroadcastQueryApi.findStatus` | [broadcast module.md](../broadcast/module.md) 3장, [BC-D015](../broadcast/decisions.md#1-확정-결정)·[BC-D056](../broadcast/decisions.md#1-확정-결정) | 삭제된 방송은 빈 결과. 현재 코드는 잠금 없이 읽는다 |
| 방송 상태 변화 | `BroadcastStarted`·`Interrupted`·`Resumed`·`Ended`·`DeletedEvent` | [BC-D058](../broadcast/decisions.md#1-확정-결정)·[BC-D061](../broadcast/decisions.md#1-확정-결정), Deleted는 [broadcast module.md](../broadcast/module.md) 2장, [G-D019](../policy.md#3-공통-결정-이력) | AFTER_COMMIT 소비, 유실 가능([CH-U19](decisions.md#2-미결)) |
| 오류 응답 | global ProblemDetail 형식 | [G-D003](../policy.md#3-공통-결정-이력) | REST |
| 상태 변경 보호 | CSRF 이중 제출 | [G-D014](../policy.md#3-공통-결정-이력) | REST 삭제. STOMP 적용은 [CH-U03](decisions.md#2-미결) |
| 정기 작업 | global 스케줄링, 모듈 설정값으로 자동 실행 끔 | [G-D016](../policy.md#3-공통-결정-이력) | 만료 삭제 |

### 1.3 다른 모듈 계약 부족·변경 필요

이번 문서 작업에서는 다른 모듈 코드를 바꾸지 않는다. 필요한 변경과 담당만 적는다.

| 필요 | 담당 | 시점 | 상태 |
| --- | --- | --- | --- |
| `DonationCompletedEvent` 공개 계약 | Donation | CH-BE-12 착수 전 | 없음(Donation 미구현, [PROGRESS.md](PROGRESS.md) 2장 차단 요소) |
| 실기기 Caddy 허용 목록에 WebSocket 경로 라우팅 추가(기존 접속 경로, Chat 전용 인프라 없음) | 변경은 Chat(CH-BE-03), 설정 파일은 Streaming 인프라(streaming Issue #134에서 작업 중, main 미병합) | Issue #134 병합 뒤 CH-BE-03 | 대기([CH-D005](decisions.md#1-확정-결정) (3), [CH-U17](decisions.md#2-미결)) |
| Vite 개발 프록시 WebSocket 연결 | Chat(CH-FE-01), 파일은 frontend | CH-FE-01 | 대기([CH-U17](decisions.md#2-미결)) |
| Broadcast 이벤트 유실 허용 범위 표시([BC-U06](../broadcast/decisions.md#2-미결) Chat 몫) | Chat(결정), broadcast decisions 행 갱신 | CH-BE-06 | 대기([CH-U19](decisions.md#2-미결)) |
| Member 탈퇴·닉네임 변경 알림 | 필요 여부는 [CH-U12](decisions.md#2-미결) 결과에 따름(필요하면 Member) | CH-BE-01 | 미정 |

### 1.4 REST API (원안, 원문 4.1)

확정 계약은 구현 때 Swagger Spec(`ApiV1ChatSpec`, Tag Chat)과 이 표에 적는다. 오류 형식은 [G-D003](../policy.md#3-공통-결정-이력)이다.

| Method | 경로 | 원안 권한 | 결정 시점 |
| --- | --- | --- | --- |
| GET | `/api/v1/broadcasts/{id}/chats` | 공개 | CH-BE-02([CH-U01](decisions.md#2-미결)·[CH-U02](decisions.md#2-미결)), 누락 복구 조회는 CH-BE-08([CH-U09](decisions.md#2-미결)) |
| DELETE | `/api/v1/broadcasts/{id}/chats/{messageId}` | 작성자·방송 소유자, Access 쿠키 + CSRF | CH-BE-07([CH-U10](decisions.md#2-미결)) |

### 1.5 WebSocket/STOMP

계약 원본은 [stomp-protocol.md](stomp-protocol.md)다.

## 2. As-Is

2026-12-13 저장소 기준(CH-W00 문서 작업, 코드 변경 없음).

- 빌드: [modules/chat/build.gradle.kts](../../backend/modules/chat/build.gradle.kts) — `yhs.domain-module-conventions`만 적용, 추가 의존성 없음.
- 코드: `com.yhs.livestreaming.chat` 기본 패키지의 `package-info.java`만 있다. 계층 패키지(`in`·`app`·`domain`·`out`)는 아직 없다.
- 테스트: 없음.

## 3. 공개 API

- 해당 없음 (구현 전)

## 4. 다른 모듈 의존

- 해당 없음 (구현 전)

## 5. 데이터 모델

원안은 [source-plan.md](source-plan.md) 3장(`chat_messages`, Redis 키 3종)이다. 확정은 CH-BE-01([CH-U05](decisions.md#2-미결)·[CH-U06](decisions.md#2-미결)·[CH-U07](decisions.md#2-미결)·[CH-U12](decisions.md#2-미결))이고,
후원 전용 컬럼은 Donation 계약 뒤 CH-BE-12에서 추가하는 것이 기본 방향이다([CH-D002](decisions.md#1-확정-결정) (4)). 방송·회원·후원 ID는 다른 모듈 데이터를 가리키는 ID 참조다(원문 3장 참조 관계). 다른 모듈 Entity와 JPA 연관을 두지 않는 것은 모듈 경계 규칙([backend/README.md 5장](../../backend/README.md#5-모듈과-패키지-규칙))을 따른다.

### 5.1 확정 스키마

- 미정 (결정 전)
