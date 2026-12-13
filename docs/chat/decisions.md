# chat — decisions

chat 모듈 결정 이력·이유·미결의 원본이다. 현재 유효한 업무 규칙은 [policy.md](../policy.md)에 둔다.
작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 확정 결정

| ID | 결정 | 이유 | 출처 |
| --- | --- | --- | --- |
| CH-D001 | 문서 구성: Chat 기획안 원문(2026-12-13 수신본)은 `source-plan.md`에 수정 없이 보관한다. 원문의 사실·표기 오류는 본문을 고치지 않고 머리말 정정표로, 기존 확정 정책(G-D·MB-D·BC-D·ST-D·FE-D)과 다른 원문 서술은 머리말 대조표에 결정 ID로 적는다. WebSocket/STOMP 메시지 계약(연결·Destination·프레임·메시지 형식·오류)의 원본은 `stomp-protocol.md`이고, REST 계약은 [module.md](module.md)의 REST 표와 구현 때 작성하는 Swagger Spec에 둔다. FE 화면 문서는 `docs/frontend/chat/`에 모듈 문서 7종으로 두며([FE-D137](../frontend/decisions.md#1-확정-결정)), 원문 요구 추적과 기존 양식에 필요한 최소 내용만 쓰고 확정되지 않은 FE 구현 세부를 미리 설계하지 않는다. | broadcast·streaming과 같은 입력 기록 방식([BC-D001](../broadcast/decisions.md#1-확정-결정)·[ST-D001](../streaming/decisions.md#1-확정-결정))이면 요구사항 누락을 원문과 대조할 수 있다. STOMP 계약은 OpenAPI로 표현하지 않으므로 별도 원본이 필요하다([ST-D010](../streaming/decisions.md#1-확정-결정)의 media-protocol과 같은 방식). | CH-W00 1라운드 Q1=a 및 사용자 조건(FE 최소 작성), Issue #136, 2026-12-13 |
| CH-D002 | 정책 결정 시점: CH-W00에서는 여러 Issue에 걸치는 문서 구조·ID·Issue 구성만 정한다. 구현 정책은 그 정책의 영향을 받는 가장 이른 Issue의 Phase 1에서 정하고, 미결마다 결정할 Issue를 2장 "결정 시점"에 적는다. 미결의 후보안은 module·ERD·API·STOMP 계약에 확정 설계로 적지 않는다. 미결별 조건: (1) [CH-U03](#2-미결)은 로그인 세션 유효성(폐기 여부)과 Access Token(JWT) 유효기간을 별개의 검증 대상으로 다룬다. (2) [CH-U07](#2-미결)의 결정 결과는 [CH-U09](#2-미결)의 누락 복구 계약에 반영하고 두 행은 서로 링크한다. (3) [CH-U12](#2-미결)는 Member 탈퇴 익명화([MB-D045](../member/decisions.md#1-확정-결정))를 훼손하지 않는 방식이어야 한다. (4) [CH-U14](#2-미결)의 후원 전용 스키마(원본 후원 ID·금액 등)는 CH-BE-01에서 미리 확정할 필요가 없다. Donation 계약이 확정된 뒤 CH-BE-12에서 Flyway로 추가하는 것을 기본 방향으로 하고, CH-BE-01 Phase 1에서 이 방향을 확인한다. | 구현 전에 정한 세부는 실제 STOMP·인증 동작을 확인한 뒤 바뀔 수 있다([ST-D002](../streaming/decisions.md#1-확정-결정)와 같은 원칙). NULL 허용 컬럼 추가는 기존 행을 다시 쓰지 않고, 30일 보관([source-plan.md](source-plan.md) C-11)으로 테이블 크기가 제한되며, Donation 계약 전에는 식별자 타입·금액 표기를 알 수 없다. | CH-W00 1라운드 Q2=a 및 사용자 조건 4건(CH-U14는 검토 결과 반영), Issue #136, 2026-12-13 |
| CH-D003 | 작업 ID 재편: 문서 작업은 CH-W00이다. Backend 작업은 CH-W02~CH-W13(별칭 CH-BE-01~CH-BE-12)이고, React 작업은 별칭 CH-FE-01~CH-FE-06으로 계획하며 착수할 때 `FE-W##`을 받는다([FE-D091](../frontend/decisions.md#1-확정-결정) (2)). broadcast 계획에서 넘어온 기존 CH-W01은 지우지 않고 상태를 "대체(→CH-W07·CH-FE-02·CH-FE-04)"로 바꾸며, 신규 Issue 19개에 집계하지 않는다. | broadcast PROGRESS가 chat PROGRESS를 링크하고 CH-W01이 [BC-D013](../broadcast/decisions.md#1-확정-결정)·[BC-D015](../broadcast/decisions.md#1-확정-결정) 추적을 맡는다. 같은 ID에 다른 뜻을 붙이면 기존 링크가 틀린 곳을 가리킨다([ST-D003](../streaming/decisions.md#1-확정-결정)과 같은 방식). | CH-W00 1라운드 Q3=a 및 사용자 조건(중복 집계 금지), Issue #136, 2026-12-13 |
| CH-D004 | Issue 구성: 문서 1(CH-W00), BE 12(CH-BE-01~12), FE 6(CH-FE-01~06), 합계 19개다. CH-BE-12·CH-FE-06은 후속 연동이며 선행은 Donation의 `DonationCompletedEvent` 공개 계약이다(계약 소유·정의는 Donation). Chat 독립 완료는 CH-BE-11과 CH-FE-05가 끝난 시점이다. 선행·완료 기준은 [PROGRESS.md](PROGRESS.md) 1장이다. | 선행 모듈이 없는 Issue를 같은 완료 묶음에 두면 Donation 일정이 Chat 완료를 막는다. 후원 알림 메시지는 Chat이 소유하는 데이터라 Chat 계획에 둔다([BC-D014](../broadcast/decisions.md#1-확정-결정)의 독립 완료 구분과 같은 방식). | CH-W00 1라운드 Q4=a, Issue #136, 2026-12-13 |
| CH-D005 | Issue 경계 보정(수는 그대로): (1) 방송 상태별 일반 메시지 전송 차단은 CH-BE-04가 구현하고, CH-BE-06은 Broadcast 이벤트 소비·상태 알림 전파·상태 전환 경쟁 검증만 맡는다. (2) 저장소에 기록이 없는 STOMP 연결 POC 몫(실제 핸드셰이크 쿠키 인증과 연결 확인)은 CH-BE-03 완료 기준에 넣는다. (3) WebSocket 경로 연결은 CH-BE-03(실기기 Caddy 설정, streaming Issue #134 병합 뒤)과 CH-FE-01(Vite 개발 프록시)이 맡는다. Caddy는 기존 접속 경로에 WebSocket 라우팅을 추가하는 방향을 먼저 검토하고 Chat 전용 인프라 구성을 만들지 않는다. 원안 문구는 [source-plan.md](source-plan.md)에 그대로 두고 확정 완료 기준은 [PROGRESS.md](PROGRESS.md)에 둔다. | 원안은 CH-BE-04("LIVE 상태 검증")와 CH-BE-06("상태별 채팅 작성 제어")이 같은 판정을 나눠 가져 두 PR이 같은 코드를 고친다. 연결 확인과 경로 연결은 어느 Issue에도 배정되지 않았다. | CH-W00 1라운드 Q5=a 및 사용자 조건(Caddy 기존 경로 우선), Issue #136, 2026-12-13 |

## 2. 미결

원문 11장 공통 정책 표의 CH-U01~CH-U15와 CH-W00 탐색에서 찾은 CH-U16~CH-U19다. broadcast·member가 정한 계약(BC-D·MB-D·G-D)은 다시 정하지 않고 Chat 쪽 방식만 정한다. "결정 시점"은 그 미결을 정할 Issue이고 별칭(CH-BE-xx·CH-FE-xx, [PROGRESS.md](PROGRESS.md))으로 적는다([CH-D002](#1-확정-결정)).

| ID | 미결 | 상태 | 출처·결정 시점 |
| --- | --- | --- | --- |
| CH-U01 | READY 방송의 채팅 조회: 거부, 빈 기록 반환 등(원문 C-08 "비공개 또는 빈 기록") | 미결 | 원문 C-08·11장. 결정 시점: CH-BE-02 |
| CH-U02 | 논리 삭제된 방송의 채팅: 기록 조회·구독 허용 여부, 메시지 보관·삭제 방식. `BroadcastQueryApi.findStatus`는 삭제된 방송을 빈 결과로 준다([BC-D056](../broadcast/decisions.md#1-확정-결정)) | 미결 | 원문 11장. 결정 시점: CH-BE-02(조회·접근), 이벤트 소비 몫은 CH-BE-06 |
| CH-U03 | WebSocket 인증 세부: Access Token이 HttpOnly 쿠키라 STOMP CONNECT 헤더에 넣을 수 없으므로 핸드셰이크 쿠키로 인증하는 방식, 로그인 세션 유효성(폐기)과 Access Token 유효기간(15분)을 별개 검증 대상으로 둔 연결 중 처리(SEND마다 재검증 범위, 만료 뒤 연결 유지·종료), 비로그인 연결과 로그인 연결 구분, STOMP CSRF·Origin([CH-D002](#1-확정-결정) (1)) | 미결 | 원문 5.1·11장, [G-D006](../policy.md#3-공통-결정-이력)·[G-D007](../policy.md#3-공통-결정-이력)·[G-D014](../policy.md#3-공통-결정-이력)·[MB-D012](../member/decisions.md#1-확정-결정)~[MB-D014](../member/decisions.md#1-확정-결정). 결정 시점: CH-BE-03 |
| CH-U04 | 방송 상태 전환과 메시지 저장이 겹칠 때의 허용 기준과 트랜잭션 경계(상태 조회는 [BC-D056](../broadcast/decisions.md#1-확정-결정) 계약이며 현재 코드는 잠금 없이 읽는다) | 미결 | 원문 11장. 결정 시점: CH-BE-04(검증은 CH-BE-06·CH-BE-11) |
| CH-U05 | 메시지 입력 검증 세부: 300자 기준(문자 단위), 앞뒤 공백·공백만·개행·제어 문자 처리 | 미결 | 원문 C-03·11장. 결정 시점: CH-BE-01(컬럼 정의) |
| CH-U06 | 원안 멱등 키 UNIQUE(sender_id, client_message_id)(원문 3장·11장)에서 같은 키로 다른 본문 또는 다른 broadcastId가 올 때의 처리 | 미결 | 원문 3장·11장. 결정 시점: CH-BE-01 |
| CH-U07 | 메시지 전파 순서: 동시 저장·커밋·전파의 순서 역전. ID(IDENTITY) 발급 순서와 커밋 순서가 달라 "마지막 수신 ID 이후" 조회에서 늦게 커밋된 메시지가 빠질 수 있는 문제 포함. 결정 결과는 [CH-U09](#2-미결)의 복구 계약에 반영한다([CH-D002](#1-확정-결정) (2)) | 미결 | 원문 11장, CH-W00 탐색. 결정 시점: CH-BE-01(스키마·커서 기준에 영향) |
| CH-U08 | Rate Limit 세부: 제한 알고리즘, Redis 장애 때 처리, 멱등 재요청의 제한 차감 여부 | 미결 | 원문 C-07·11장. 결정 시점: CH-BE-05 |
| CH-U09 | 재연결·누락 복구 세부: REST 조회와 STOMP 구독 사이의 경쟁, 복구 중 새 메시지, 단절 중 삭제된 메시지의 보정. [CH-U07](#2-미결)의 결정 결과(순서·커서 기준)를 복구 계약에 반영한다([CH-D002](#1-확정-결정) (2)) | 미결 | 원문 C-10·11장. 결정 시점: CH-BE-08(조회 API의 확장 가능한 커서 모양은 CH-BE-02) |
| CH-U10 | 삭제 세부: 이미 삭제된 메시지의 반복 삭제 응답, SYSTEM·DONATION 메시지 삭제 권한 | 미결 | 원문 C-06·11장. 결정 시점: CH-BE-07 |
| CH-U11 | 채팅 접속자 수 집계 기준: 연결 수와 사용자 수, 익명 사용자, 중복 탭. Streaming 시청자 수([ST-D045](../streaming/decisions.md#1-확정-결정))와 별개 지표 | 미결 | 원문 C-12·11장. 결정 시점: CH-BE-09 |
| CH-U12 | 발신자 닉네임: 작성 시점 저장 또는 표시할 때 조회(`MemberQueryApi`, [MB-D029](../member/decisions.md#1-확정-결정)). 탈퇴 회원 익명화([MB-D045](../member/decisions.md#1-확정-결정))를 훼손하지 않아야 한다([CH-D002](#1-확정-결정) (3)) | 미결 | 원문 11장. 결정 시점: CH-BE-01 |
| CH-U13 | 만료 삭제 배치 세부: 실행 시각, 트랜잭션 처리 단위, 실패 재시도 | 미결 | 원문 C-11·11장. 결정 시점: CH-BE-10 |
| CH-U14 | 후원 알림 세부: 금액 데이터 모델, 방송 종료 뒤 승인된 후원의 알림, 만료 삭제 뒤 오래된 이벤트 재처리. 후원 전용 스키마는 Donation 계약 확정 뒤 Flyway 추가가 기본 방향이다([CH-D002](#1-확정-결정) (4)) | 미결 | 원문 C-09·11장. 결정 시점: CH-BE-12(후원 전용 컬럼을 CH-BE-01에서 만들지 않는 방향 확인은 CH-BE-01) |
| CH-U15 | 부하 테스트 기준: 목표 동시 접속자 수, 메시지 처리량, 측정 환경·도구 | 미결 | 원문 11장. 결정 시점: CH-BE-11 |
| CH-U16 | 방송별 Topic 메시지 형식: 일반 메시지·삭제 알림·방송 상태 알림이 한 Topic에 섞일 때의 구분 필드와 공통 형식(원문 4.4 수신 응답에는 `type`이 없고 4.5 삭제 이벤트에는 있다) | 미결 | 원문 4.4·4.5, CH-W00 탐색. 결정 시점: CH-BE-03(CH-FE-01 타입 정의의 선행) |
| CH-U17 | WebSocket 경로 연결: 실기기 Caddy 허용 목록(streaming Issue #134에서 작업 중, 2026-12-13 기준 main 미병합. 그 브랜치 기준 `/ws` 경로가 React로 간다)과 Vite 개발 프록시(지금은 `/api`·`/manage`만). 기존 접속 경로에 라우팅만 추가([CH-D005](#1-확정-결정) (3)) | 미결 | CH-W00 탐색. 결정 시점: CH-BE-03(Caddy), CH-FE-01(Vite) |
| CH-U18 | 방송 상태를 채팅 화면에 반영하는 경로: 채팅 Topic의 상태 알림과 기존 방송 상세 5초 polling([FE-D102](../frontend/broadcast/decisions.md#1-확정-결정))의 관계. 서버의 SEND 판정은 현재 방송 상태 조회가 기준이다(원문 7장) | 미결 | 원문 7장, CH-W00 탐색. 결정 주체: Chat Backend와 frontend 협의(FE 몫은 FE-D). 결정 시점: CH-BE-06, CH-FE-04 |
| CH-U19 | Broadcast 이벤트 유실 허용 범위의 Chat 몫([BC-U06](../broadcast/decisions.md#2-미결)): AFTER_COMMIT 소비 실패·서버 장애로 상태 알림이 빠질 때의 영향과 보완([G-D019](../policy.md#3-공통-결정-이력)) | 미결 | [BC-U06](../broadcast/decisions.md#2-미결), [BC-D015](../broadcast/decisions.md#1-확정-결정). 결정 시점: CH-BE-06(정한 뒤 BC-U06 행에 Chat 몫 표시) |

## 3. 변경 이력

| 날짜 | 변경 | 근거 |
| --- | --- | --- |
| 2026-12-13 | CH-D001~CH-D005 기록, CH-U01~CH-U19 등록 | CH-W00(Issue #136) 1라운드 Q1~Q5와 사용자 조건, Phase 2-5 승인 |
