# chat — test-spec

요구사항·합격 기준(`CH-T###`)의 원본이다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 요구사항과 합격 기준

"원문" 열은 [source-plan.md](source-plan.md)의 기능 요구사항(C-xx)·테스트 명세(CHAT-xx)·절 번호와 구현 계획 표의 완료 기준이다. "담당"은 구현·검증 책임
작업([PROGRESS.md](PROGRESS.md))이고 둘 이상이면 마지막이 최종 검증 책임이다. 합격 기준은 요구 수준으로 적고, 미결([decisions.md](decisions.md) 2장)에 달린
값(오류 코드·형식·제한 알고리즘·주기 등)은 결정한 Issue가 이 표에 더한다. FE 화면 합격 기준의 원본은 [FE chat test-spec](../frontend/chat/test-spec.md)의
FE-T이고, 이 표는 원문 추적과 FE-T 링크만 둔다([FE-D091](../frontend/decisions.md#1-확정-결정) (3)). 테스트 클래스 이름은 구현할 때 3장에 더한다.

이 표는 추적(요구사항이 어느 작업·기준에 대응하는지)이다. 실행 결과는 [regression-log.md](regression-log.md)에만 적는다. 2026-12-15 기준
CH-W02 몫(CH-T001·CH-T016·CH-T037·CH-T046), CH-W03 몫(CH-T002~CH-T005·CH-T035·CH-T047·CH-T048), CH-W04 몫(CH-T006~CH-T012·CH-T026·CH-T036),
CH-W05 몫(CH-T004·CH-T007·CH-T008·CH-T012~CH-T019·CH-T022·CH-T032·CH-T049), CH-W06 몫(CH-T020), CH-W07 몫(CH-T018·CH-T021·CH-T022)만 실행했고(CH-T037은 CH-W03에서 재실행) 나머지 행은 **미실행**이다(2장 집계, 테스트 클래스는 3장). CH-T012의 호스트 Caddy 방식·다른 기기 실측은 미실행이고 CH-FE-05 몫이다([CH-D019](decisions.md#1-확정-결정) (2)).

**정책 확정과 검증 완료는 다르다.** "근거" 열에 결정(`CH-D###`)만 남은 행은 합격 기준의 값이 정해졌다(정책 확정)는 뜻일 뿐이고, 검증 완료는
[regression-log.md](regression-log.md)에 그 CH-T를 실제로 실행해 통과한 기록이 있을 때만이다. 집계는 2장에서 두 상태를 따로 센다.

| ID | 요구사항 | 합격 기준 | 원문 | 근거 | 담당 |
| --- | --- | --- | --- | --- | --- |
| CH-T001 | 메시지 영속 모델 | 메시지는 방송 ID로 구분해 PostgreSQL에 저장되고 별도 채팅방 테이블이 없다. 일반 메시지는 작성자 ID가 필수다. 방송·회원 ID는 ID 참조이고 다른 모듈 Entity에 의존하지 않는다. 결정 값으로 검증한다: 본문 입력 규칙(제어 문자·짝 없는 surrogate는 공백 제거 전 거부, 공백 제거 뒤 빈 값 거부, 코드 포인트 300 이하), 같은 회원·clientMessageId의 같은 방송·본문은 기존 한 건·다르면 거부·논리 삭제된 메시지는 되살리지 않음, 유형은 TEXT만이고 작성자 ID·clientMessageId NOT NULL, 닉네임 컬럼 없음, messageId는 직접 삽입할 수 없음. 도메인 규칙은 단위 테스트, 스키마 제약은 실제 PostgreSQL로 검증한다 | C-01, 3장, CH-BE-01 완료 기준 | CH-D002, CH-D006, CH-D007, CH-D009, CH-D010 | CH-W02 |
| CH-T002 | 기록 조회 | 비로그인으로 방송의 이전 메시지를 messageId 내림차순으로 조회한다. 기본 30건, size 1~100이고 범위 밖·형식 오류(size, before. 빈 값 `before=`·`size=` 포함, 생략은 기본값)는 400이다. nextCursor(`before`)로 다음 페이지를 조회한다. 같은 커서는 조회 대상 데이터가 같을 때 같은 결과를 준다. 페이지 조회 사이에 새 메시지가 저장돼도, 기존 조회 대상에 삭제·만료 등 변동이 없으면 before 탐색에 중복·누락이 없다. size+1 경계: 남은 건수가 size와 같을 때와 size+1일 때, 삭제·만료 메시지가 섞여 있을 때 모두 hasNext가 맞고, nextCursor는 hasNext=true일 때만 마지막 반환 항목의 messageId이며 false면 null이다 | C-05, CHAT-05, 10장 | CH-D008, CH-D012 | CH-W03 |
| CH-T003 | 조회 제외 대상 | 논리 삭제된 메시지의 본문과 보관기간(기본 30일)이 지난 메시지는 일반 조회에 나오지 않는다(물리 삭제 전 포함). CH-W03 몫: 논리 삭제 메시지는 행 전체가 빠지고, 만료 경계는 마이크로초 단위로 기준 시각(요청 시각 − 보관기간) 직후(1µs 뒤)에 생성된 메시지는 나오고, 정확히 기준 시각과 그 직전(1µs 앞)에 생성된 메시지는 나오지 않는다 | C-05, C-06, 5.3 | CH-D012, CH-D013 | CH-W03, CH-W08, CH-W11 |
| CH-T004 | 방송별 격리 | 한 방송의 기록 조회·구독에 다른 방송의 메시지·알림이 섞이지 않는다 | C-04, CHAT-04 | — | CH-W03, CH-W05, CH-W12 |
| CH-T005 | 방송 상태별 조회 | LIVE·INTERRUPTED·ENDED 방송의 기록을 조회한다. READY 방송은 메시지를 조회하지 않고 200 빈 목록(hasNext=false, nextCursor=null)을 준다. 없는 방송과 논리 삭제된 방송은 모두 404 `BROADCAST_NOT_FOUND`다 | C-08, 11장 | CH-D011 | CH-W03 |
| CH-T006 | 비로그인 구독·구독 정리 | 로그인하지 않은 사용자가 허용 출처에서 Access 쿠키 없이 `/ws/chat`에 연결해(CONNECT에 CSRF 토큰) 비로그인 읽기 연결이 되고 방송 채팅(`/topic/chat/{broadcastId}`)을 구독한다. 세션 저장소 장애 때도 비로그인 연결로 계속한다. 구독을 해제하거나 연결이 끊기면 서버의 구독이 정리된다 | C-02, CHAT-02 | [CH-D015](decisions.md#1-확정-결정), [CH-D017](decisions.md#1-확정-결정), G-D018 | CH-W04 |
| CH-T007 | 비로그인 전송 거부 | 로그인하지 않은 연결의 메시지 전송(SEND)은 거부되고 저장·전파되지 않는다. 거부는 오류 code만 담은 STOMP ERROR 프레임이고, 서버가 그 연결을 실제로 끊는다 | C-03, CHAT-03, 5.1 | [CH-D016](decisions.md#1-확정-결정), [CH-D017](decisions.md#1-확정-결정) | CH-W04, CH-W05 |
| CH-T008 | 발신자 위조 차단 | 작성자는 서버가 인증한 회원으로만 정해지고, 요청 본문의 발신자 값은 쓰이지 않는다. CH-W04 몫: SEND 재검증에 쓰는 memberId·sessionId·토큰 만료 시각은 핸드셰이크에서 서버가 검증한 인증 결과(Principal과 G-D023 details)만이고, 프레임 헤더·본문의 값은 쓰이지 않는다. 저장 몫은 CH-W05 | C-03, 5.1 | [CH-D015](decisions.md#1-확정-결정), [CH-D016](decisions.md#1-확정-결정) | CH-W04, CH-W05 |
| CH-T009 | Destination 인가 | SUBSCRIBE는 `/topic/chat/{broadcastId}`(1 이상 정수)이고 있는 방송이면 상태(READY·LIVE·INTERRUPTED·ENDED)와 무관하게 허용되고, 없는 방송과 논리 삭제된 방송은 같은 방식으로 거부된다. SEND는 `/app/chat/{broadcastId}/send`이고 로그인 연결일 때만 인가를 통과한다. `/topic/**`로의 직접 SEND, 허용 밖 Destination, 비로그인 연결의 `/user/queue/errors` 구독과 그 밖의 `/user/**` 구독, Destination이 없는 SEND·SUBSCRIBE, 지원하지 않는 명령(ACK·NACK·BEGIN·COMMIT·ABORT)은 ERROR 프레임과 연결 종료로 거부된다. CONNECT·UNSUBSCRIBE·DISCONNECT·heartbeat는 Destination 검사로 막히지 않는다. 로그인 연결의 `/user/queue/errors` 구독은 허용된다(CH-W05 몫) | 5.1 | [CH-D017](decisions.md#1-확정-결정), [CH-D011](decisions.md#1-확정-결정), [CH-D022](decisions.md#1-확정-결정) (5) | CH-W04, CH-W05 |
| CH-T010 | Origin·CSRF | 핸드셰이크 `Origin`이 허용 출처 목록에 정확히 있을 때만 연결된다. 목록에 없는 출처(요청과 같은 출처 포함, Spring 기본 동작에 의존하지 않음), `Origin` 헤더 없음, 값 `null`은 HTTP 403으로 거부된다. CONNECT 프레임의 CSRF 토큰(`X-XSRF-TOKEN`)이 없거나 맞지 않으면 ERROR 프레임과 연결 종료다(비로그인 연결 포함). 허용 목록이 비었거나 `*`·패턴, http·https가 아닌 scheme, path·query·fragment·userinfo가 있으면 애플리케이션이 시작되지 않고, port가 있거나 없는 정상 형식은 받아들인다 | 5.1 | G-D014, [CH-D015](decisions.md#1-확정-결정) | CH-W04 |
| CH-T011 | 로그인 세션 폐기·토큰 만료 | 로그인 연결의 SEND 시점에 로그인 세션이 폐기됐거나(로그아웃·정지·탈퇴 등) 없거나 회원이 다르면, Access Token 만료 시각이 지났으면(현재 시각이 만료 시각 이상), 세션 저장소 장애면 각각 ERROR 프레임을 받고 서버가 연결을 실제로 끊는다. 세션 폐기와 만료는 따로 검증한다. 만료 시각 전의 SEND는 인가를 통과한다. 인증된 연결에 만료 시각 details가 없거나 예상 타입이 아니면 같은 방식으로 거부된다(fail-closed) | C-10, CHAT-13, 5.1 | CH-D002 (1), [CH-D016](decisions.md#1-확정-결정), G-D007, G-D023 | CH-W04, CH-W12 |
| CH-T012 | 실제 연결 확인 | 실제 포트 서버에서 실제 Access 쿠키가 실린 WebSocket 연결로 핸드셰이크·CONNECT·구독·SEND 인가가 동작한다(CH-W04 전송 몫은 SEND 인가 통과·거부까지, 저장·전파 확인은 CH-W05). 실기기 HTTPS 출처(`Caddyfile.device`의 `/ws/chat`)를 거쳐서도 연결되며, HTTP Upgrade 성공과 STOMP CONNECT 성공을 구분해 기록한다(CH-W04는 컨테이너 Caddy 방식 smoke로 갈음, 호스트 Caddy 방식·다른 기기 실측은 CH-FE-05, [CH-D019](decisions.md#1-확정-결정) (2)). `/ws/chat` 밖의 `/ws/*`는 Spring으로 가지 않는다. Origin 필수 설정을 도입한 뒤에도 local·test·CI(`backend-ci`·`e2e-ci`)·로컬 E2E·실기기 실행 절차에서 앱이 기동한다 | CH-BE-03 완료 기준(Caddy 연결 호환) | CH-D005 (2)·(3), [CH-D019](decisions.md#1-확정-결정) | CH-W04, CH-W05, CH-FE-05 |
| CH-T013 | 메시지 저장·전파 | LIVE 방송에 로그인 회원이 보낸 메시지가 저장되고, 커밋 뒤 그 방송 구독자 모두에게 원문 4.4의 정보(메시지 ID·방송 ID·작성자·닉네임·유형·본문·생성 시각)를 `CHAT_MESSAGE` 봉투로 전달된다. 보낸 사람에게 별도 성공 응답은 없다 | C-03, C-04, CHAT-01, 4.4, 10장 | CH-D009, [CH-D018](decisions.md#1-확정-결정), [CH-D023](decisions.md#1-확정-결정) | CH-W05 |
| CH-T014 | 커밋 전 전파 금지·커밋 뒤 전파 실패 | 저장이 롤백되면 메시지가 전파되지 않고, 저장 전에 성공을 알리지 않는다. 커밋 뒤 전파가 실패하면(닉네임 조회 실패 포함) 저장은 남고 기록 조회에 나오며, 보낸 연결에 개인 오류·ERROR 프레임을 보내지 않는다(연결 유지). 자동 재전파는 없다. 실패 로그에는 broadcastId·messageId 등 추적 정보만 있고 본문·쿠키·토큰·세션 ID는 없다 | C-03, C-10, 초기 구현 주의점 | G-D019, [CH-D024](decisions.md#1-확정-결정) | CH-W05 |
| CH-T015 | 입력 검증 | 빈 메시지(공백만 포함), 300 코드 포인트를 넘는 메시지, 제어 문자·짝 없는 surrogate가 있는 메시지는 거부되고 저장·전파되지 않는다. 요청 형식 오류(JSON 파싱 실패, clientMessageId 누락·UUID 아님, content 누락)도 거부되고 저장·전파되지 않는다. 모두 보낸 연결에 개인 오류 `COMMON_INVALID_INPUT`이고 연결은 유지된다. 모르는 필드가 있어도 정상 처리되며, 이 무시는 SEND 요청 DTO에만 적용된다(전역 Jackson 설정 불변) | C-03, C-07, 5.2 | CH-D006, [CH-D022](decisions.md#1-확정-결정), [CH-D023](decisions.md#1-확정-결정) (1) | CH-W05 |
| CH-T016 | 전송 멱등성 | 같은 회원이 같은 clientMessageId로 여러 번(동시 포함) 보내도 메시지는 1건만 저장·전파된다. 같은 방송의 동시 재전송은 방송 잠금 뒤 조회로 기존 한 건이 된다. 다른 방송으로 같은 키가 동시에 오면 방송 잠금이 막지 못하므로 UNIQUE 위반을 충돌 오류로 바꾸고 그 트랜잭션을 롤백하는지 검증한다(멱등 키 전용 잠금은 두지 않는다). CH-W05 몫: 같은 키에 다른 본문 또는 다른 방송이면 `CHAT_MESSAGE_ID_CONFLICT`이고 저장·전파되지 않는다. 다른 방송 동시 전송은 멱등 키 제약(`uk_chat_messages_sender_client_message`) 위반만 `CHAT_MESSAGE_ID_CONFLICT`로 바뀌고, 그 밖의 DB 오류는 충돌·잠금 초과로 바뀌지 않는다. 같은 키·같은 방송·같은 본문 재전송은 방송이 LIVE에서 바뀐 뒤에도, 원본이 논리 삭제된 뒤에도 저장·재전파·개인 오류가 없고(조용한 성공) 삭제된 본문이 다시 나가지 않는다. 재전송도 SEND 재검증을 거친다(세션 폐기 뒤 재전송은 ERROR 프레임). 최초 저장이 롤백됐으면 같은 키 재전송은 새로 저장된다 | C-03, CHAT-14 | CH-D007, [CH-D022](decisions.md#1-확정-결정), [CH-D023](decisions.md#1-확정-결정) | CH-W02, CH-W05, CH-W12 |
| CH-T017 | 상태별 전송 차단 | READY·INTERRUPTED·ENDED 방송으로의 일반 메시지 전송은 거부되고 저장·전파되지 않는다. 판정은 방송별 저장 잠금을 얻은 뒤의 방송 상태 조회 결과다. READY·INTERRUPTED·ENDED는 개인 오류 `CHAT_BROADCAST_NOT_LIVE`, 없는 방송과 논리 삭제된 방송은 구분 없이 `BROADCAST_NOT_FOUND`다 | C-08, CHAT-09, CHAT-11, 4.7, 7장, 10장 | CH-D005 (1), BC-D015, [CH-D020](decisions.md#1-확정-결정), [CH-D022](decisions.md#1-확정-결정) | CH-W05 |
| CH-T018 | LIVE 복구 뒤 전송 | INTERRUPTED에서 LIVE로 복구된 방송에 다시 메시지를 보낼 수 있다. CH-W07 몫: 실제 중단·복구 전이(이벤트 발행·소비 포함) 뒤에 확인한다 | C-08, CHAT-10, 10장 | — | CH-W05, CH-W07 |
| CH-T019 | 개인 오류 응답 | 전송 실패 사유는 서버가 관리하는 WebSocket 세션 ID 기준으로 보낸 연결 하나에만 `/user/queue/errors`의 `{code, clientMessageId}`로 전달된다. 같은 회원·같은 로그인 세션의 다른 연결과 다른 회원 연결에는 가지 않는다. 클라이언트가 보낸 사용자 이름·세션 ID 헤더는 대상 결정에 쓰이지 않는다. 내부 예외 메시지·SQL·Stack Trace·인증 정보를 담지 않는다. 예상하지 못한 내부 오류는 개인 오류가 아니라 ERROR 프레임 `COMMON_INTERNAL_ERROR`와 연결 종료다(커밋 뒤 전파 실패는 제외, CH-T014) | 4.2, 5.2 | [CH-D016](decisions.md#1-확정-결정) (4), [CH-D022](decisions.md#1-확정-결정) | CH-W05 |
| CH-T020 | 전송 제한 | (1) 회원별 초당 2건·10초당 10건을 넘는 전송은 저장·전파되지 않고 보낸 연결에만 개인 오류 `COMMON_TOO_MANY_REQUESTS`가 가며 연결은 유지된다. (2) 창 구간은 (now − window, now]이고 경계 직전·정확·직후에서 한도를 넘지 않는다. (3) 동시 요청·같은 회원 여러 연결·여러 방송 합산에서도 넘을 수 없고, 같은 시각 동시 요청이 서로의 항목을 덮어쓰지 않는다(항목은 서버가 만든 시도별 UUID). 한 회원의 소진은 다른 회원에게 영향이 없다. (4) 허용된 요청은 키 TTL을 설정하고 이후 요청이 없으면 키가 자연 만료된다. 거부된 요청은 항목 추가·TTL 연장을 하지 않고, 항목 수는 설정된 long.limit을 넘지 않는다. (5) 요청 형식 오류와 본문 검증 실패([CH-D006](decisions.md#1-확정-결정))는 차감하지 않고, 멱등 재전송·방송 상태 거부는 차감하며, 제한 통과 뒤 저장 실패(멱등 충돌·잠금 초과·롤백)에도 차감을 되돌리지 않는다. 제한을 넘은 멱등 재전송은 제한 초과다. (6) 전송 제한 Redis 호출 때 저장 트랜잭션과 방송별 저장 잠금이 활성화되어 있지 않다. (7) SEND 재검증은 통과하고 전송 제한 Redis 호출만 실패하거나 null·예상 밖 값을 돌려주면 저장·전파 없이 개인 오류 `COMMON_RATE_LIMIT_UNAVAILABLE`, 연결 유지, 자동 재호출 없음이고 WARN 로그에 본문·쿠키·토큰·세션 ID·Redis 원본 명령·예외 메시지가 없다. (8) 로그아웃·연결 종료 때 제한 키를 지우지 않는다. (9) limit·window 0 이하, 시간 단위 변환 뒤 0·overflow, 변환 뒤 short window가 long window보다 작지 않은 설정은 기동 실패이고, 기본값이 아닌 설정값이 실제 제한에 적용된다 | C-07, CHAT-12 | [CH-D025](decisions.md#1-확정-결정)~[CH-D027](decisions.md#1-확정-결정) | CH-W06, CH-W12 |
| CH-T021 | 방송 상태 이벤트 처리 | 방송 시작·중단·복구·종료·삭제 이벤트를 커밋 뒤 받아 그 방송 구독자에게만 실시간 전파한다. (1) 시작·복구는 LIVE, 중단은 INTERRUPTED, 종료는 ENDED인 `BROADCAST_STATUS_CHANGED`이고 `occurredAt`은 이벤트 값 그대로다. 정상 전파 상황에서 이벤트마다 한 번 받는다(검증 기준이며 운영 환경의 Exactly-once 전달 보장이 아니다). (2) 삭제는 `BROADCAST_DELETED`이고 서버가 연결을 끊지 않으며, 이후 전송은 `BROADCAST_NOT_FOUND`다. (3) 롤백된 변경과 상태가 바뀌지 않은 요청은 알림이 없다. (4) 상태 알림의 발행 순서가 뒤바뀌어도 각 알림의 status·`occurredAt`은 원래 이벤트 값 그대로이고 DB의 방송 상태와 SEND 판정은 영향을 받지 않는다. (5) 이벤트가 늦거나 빠져도 전송 판정은 현재 방송 상태를 따른다. (6) 알림 발행이 실패해도 방송 상태 변경은 커밋되고 호출자는 성공 결과를 받으며, 로그에는 방송 ID·이벤트 ID·이벤트 종류만 남는다. (7) 방송이 삭제돼도 채팅 메시지는 지워지거나 바뀌지 않는다. (8) 삭제 뒤 신규 기록 조회 404·신규 구독 거부가 유지된다(기존 CH-T005·CH-T009의 테스트를 재실행해 확인하고 중복 작성하지 않는다) | 7장, CH-BE-06 완료 기준 | G-D019, [CH-D028](decisions.md#1-확정-결정)~[CH-D032](decisions.md#1-확정-결정) | CH-W07 |
| CH-T022 | 상태 전환 경쟁 | 방송 상태 전환과 메시지 전송이 겹쳐도 결정한 허용 기준(판정 시점에 커밋된 상태가 LIVE면 허용)을 지킨다(실제 PostgreSQL). CH-W05 몫: 전환 커밋이 상태 판정보다 앞서면 거부되고, 판정 뒤에 커밋되면 그 메시지는 저장된다. 두 순서를 동기화 장치로 고정해 결정적으로 검증하고 sleep에 기대지 않는다. CH-W07 몫: 실제 전이와 이벤트 소비자가 있는 상태에서 두 순서의 결과가 같다 | 11장, CH-BE-06 완료 기준 | [CH-D020](decisions.md#1-확정-결정) | CH-W05, CH-W07, CH-W12 |
| CH-T023 | 삭제 권한 | 작성자와 그 방송 소유자는 메시지를 지울 수 있고, 다른 회원은 403이다. 다른 방송의 메시지는 지울 수 없다 | C-06, CHAT-06, CHAT-07, CHAT-08 | G-D003, CH-U10 | CH-W08 |
| CH-T024 | 논리 삭제와 삭제 알림 | 삭제는 논리 삭제이고 그 방송 구독자에게 삭제 사실이 전달된다. 반복·동시 삭제를 결정한 기준대로 처리한다 | C-06, 4.5 | CH-U10, [CH-D018](decisions.md#1-확정-결정) | CH-W08 |
| CH-T025 | 누락 복구 | 연결이 끊긴 동안 저장된 메시지(전파 실패 포함)를 재연결 뒤 기록 조회로 빠짐없이 받는다. 메시지 ID로 중복을 없앨 수 있다 | C-05, C-10, CHAT-16, 10장 | CH-D008, CH-U09 | CH-W09 |
| CH-T026 | 재연결 인증 | 재연결할 때 핸드셰이크에서 로그인 세션과 Access Token을 다시 검증한다. 갱신한 유효 쿠키로 재연결하면 로그인 연결이 되고, 만료된 쿠키나 폐기된 세션으로 재연결하면 비로그인 읽기 연결이 된다 | C-10 | [CH-D015](decisions.md#1-확정-결정), [CH-D016](decisions.md#1-확정-결정) | CH-W04, CH-W09 |
| CH-T027 | 채팅 접속 상태·접속자 수 | 방송별 채팅 접속 상태를 Redis에 TTL로 관리하고 정상·비정상 종료, 중복 탭을 결정한 기준으로 반영한 접속자 수를 제공한다. Streaming 시청자 수와 별개다 | C-12 | CH-U11 | CH-W10 |
| CH-T028 | 30일 만료 삭제 | 생성 시각부터 30일이 지난 메시지가 하루 1회 작업에서 반복 물리 삭제된다(경계 시각 포함). 처리 단위는 원안 초기값 1,000건이고 세부는 결정 값이다 | C-11, CHAT-17, 10장 | G-D016, CH-U13 | CH-W11 |
| CH-T029 | 삭제 작업 반복·실패 | 삭제 작업을 반복하거나 중간에 실패해도 다음 실행에서 남은 대상을 지우고, 채팅 외 데이터(댓글·후원·녹화)는 지우지 않는다 | C-11, CHAT-18, 5.3 | CH-U13 | CH-W11 |
| CH-T030 | 후원 알림 생성 | 후원 완료 이벤트를 받아 DONATION 메시지(후원자·금액·후원 메시지)를 만들고 커밋 뒤 그 방송에 전파한다. 이 메시지도 30일 만료 삭제 대상이고 원본 후원 거래는 Donation이 보관한다 | C-09 | CH-D004, CH-U14 | CH-W13 |
| CH-T031 | 후원 알림 멱등성·재처리 | 같은 후원의 이벤트가 중복·동시에 와도 알림 메시지는 1건이다. 재처리(만료 삭제 뒤 오래된 이벤트 포함)는 결정한 기준대로 처리한다 | C-09, CHAT-15, 10장 | CH-U14 | CH-W13 |
| CH-T032 | XSS 안전 | 메시지 본문을 실행 가능한 코드로 해석하지 않고 그대로 저장·전달한다. 화면 렌더링은 CH-T040(FE-T105) | 5.2, CHAT-19 | — | CH-W05 |
| CH-T033 | 동시 다수 사용자 | 여러 사용자가 동시에 전송·삭제·구독해도 저장·전파·삭제 결과가 일관된다 | CHAT-20, 11장 | CH-U15 | CH-W12 |
| CH-T034 | 부하 측정 | 동시 접속·구독·전송의 처리량·지연·오류율·자원 사용량을 결정한 기준으로 측정하고 기록한다. 같은 방송 저장 잠금의 대기·처리량을 포함한다([CH-D008](decisions.md#1-확정-결정) (8)) | 9장, 11장, CH-BE-11 완료 기준 | CH-U15 | CH-W12 |
| CH-T035 | REST 명세 일치 | REST 응답·오류가 Swagger Spec과 일치한다. CH-W03 몫은 기록 조회의 200·400·404·500 | CHAT-21, 4.6, 10장 | G-D003 | CH-W03, CH-W08, CH-W12 |
| CH-T036 | STOMP 계약 일치 | 실제 STOMP 동작이 [stomp-protocol.md](stomp-protocol.md)와 일치한다. CH-W04 몫은 1장(구성)·2.2절(핸드셰이크·프레임 인가)·4장(오류 전달)·5장(경로)이고, CH-W05 몫은 2.2절 개인 오류 구독·3장(`CHAT_MESSAGE`·전송 요청과 처리)·4장 개인 오류 형식이다 | CHAT-22, 4.6, 10장 | CH-D001, [CH-D015](decisions.md#1-확정-결정)~[CH-D024](decisions.md#1-확정-결정) | CH-W04, CH-W12 |
| CH-T037 | 모듈 경계 | Chat은 member·broadcast의 공개 패키지만 참조하고, 다른 모듈은 Chat 내부를 참조하지 않는다 | 6장, 11장 | G-D015 | CH-W02, CH-W12 |
| CH-T038 | 장애 복구 | 연결 단절·전파 실패·서버 재시작 뒤에도 저장된 메시지를 조회로 복구한다 | CH-BE-11 완료 기준 | CH-U09 | CH-W12 |
| CH-T039 | 채팅 연결 기반(FE 추적) | [FE-T104](../frontend/chat/test-spec.md#1-요구사항과-합격-기준) | C-02, CH-FE-01 완료 기준 | CH-D005 (3) | CH-FE-01 |
| CH-T040 | 채팅 화면(FE 추적) | [FE-T105](../frontend/chat/test-spec.md#1-요구사항과-합격-기준) | C-02, C-04, C-05, CHAT-19 | — | CH-FE-02 |
| CH-T041 | 작성·삭제 화면(FE 추적) | [FE-T106](../frontend/chat/test-spec.md#1-요구사항과-합격-기준) | C-03, C-06, C-07 | — | CH-FE-03 |
| CH-T042 | 상태 연동·재연결 화면(FE 추적) | [FE-T107](../frontend/chat/test-spec.md#1-요구사항과-합격-기준) | C-08, C-10, 10장 | — | CH-FE-04 |
| CH-T043 | 채팅 접속자 수 표시(FE 추적) | [FE-T108](../frontend/chat/test-spec.md#1-요구사항과-합격-기준) | C-12 | — | CH-FE-05 |
| CH-T044 | 통합 E2E(FE 추적) | [FE-T109](../frontend/chat/test-spec.md#1-요구사항과-합격-기준) | 10장, CH-FE-05 완료 기준 | — | CH-FE-05 |
| CH-T045 | 후원 메시지 화면(FE 추적) | [FE-T110](../frontend/chat/test-spec.md#1-요구사항과-합격-기준) | C-09 | CH-D004 | CH-FE-06 |
| CH-T046 | 같은 방송 저장 직렬화 | 같은 방송의 메시지 저장은 ID 발급 전에 방송별 잠금을 얻어, 동시에 저장해도 messageId 순서와 커밋 순서가 같다. 다른 방송의 저장은 서로 기다리지 않고, 잠금 키가 다른 모듈의 advisory lock과 겹치지 않는다. 실제 PostgreSQL 통합 테스트로 검증한다(잠금 대기·처리량 측정은 CH-T034) | 11장, CH-BE-01 완료 기준 | CH-D008 | CH-W02, CH-W12 |
| CH-T047 | 기록 조회 닉네임 일괄 조회 | 실제 반환하는 메시지의 senderId만 중복 제거해 회원 일괄 조회를 한 번 부르고, 빈 페이지면 부르지 않는다. size=100에서 101건을 읽어도 일괄 조회 인자는 100개 이하다. 작성자를 찾지 못하면 500 `COMMON_INTERNAL_ERROR`와 ERROR 로그(broadcastId·senderId)다 | 4.4, C-05 | CH-D009, CH-D014 | CH-W03 |
| CH-T048 | 보관기간 설정 검증 | 보관기간 설정이 0이거나 음수이면 애플리케이션이 시작되지 않는다. 설정하지 않으면 30일이다 | 5.3 | CH-D013 | CH-W03 |
| CH-T049 | 저장 잠금 대기 한도 | 같은 방송의 저장 잠금을 한도(설정 `chat.message.lock-timeout`, 기본 2초) 안에 얻지 못하면 저장하지 않고 롤백하며, 잠금 실패 뒤 같은 트랜잭션에서 다른 쿼리를 실행하지 않는다. 롤백이 끝난 뒤 보낸 연결에 개인 오류 `CHAT_SEND_BUSY`를 보내고 연결은 유지된다. 잠금이 풀린 뒤 같은 clientMessageId로 다시 보내면 정상 저장·전파된다. 설정이 0 이하면 애플리케이션이 시작되지 않고, 1ms 미만 양수 등 양수 설정이 밀리초 변환으로 0(제한 없음)이 되지 않는다. 잠금 실패가 아닌 DB 오류는 `CHAT_SEND_BUSY`로 바뀌지 않는다(실제 PostgreSQL) | C-03, 11장 | [CH-D021](decisions.md#1-확정-결정), [CH-D022](decisions.md#1-확정-결정) | CH-W05 |

## 2. 집계

2026-12-15 CH-BE-06(Issue #161) 실행 기록 기준. 실행 결과는 [regression-log.md](regression-log.md)에 둔다.

| 구분 | 수 |
| --- | --- |
| CH-T 전체 | 49 (BE 합격 기준 42, FE 추적 7) |
| 정책 확정(근거의 미결이 CH-BE-06까지 모두 결정됨) | 25 (CH-T001·CH-T002·CH-T003·CH-T005~CH-T017·CH-T019~CH-T022·CH-T026·CH-T046·CH-T047·CH-T048·CH-T049) |
| 검증 완료(모든 담당 작업의 실행·통과 기록이 regression-log에 있음) | 19 (CH-T001·CH-T002·CH-T005·CH-T006·CH-T007·CH-T008·CH-T009·CH-T010·CH-T013·CH-T014·CH-T015·CH-T017·CH-T018·CH-T019·CH-T021·CH-T032·CH-T047·CH-T048·CH-T049) |
| 일부 담당 몫만 통과(최종 검증 작업 남음) | 12 (CH-T020: CH-W06 몫 통과, 최종 CH-W12 / CH-T016: CH-W02 저장소 몫·CH-W05 몫 통과, 최종 CH-W12 / CH-T037: CH-W02 몫 통과(CH-W03에서 broadcast·member 공개 계약 참조 추가 뒤 재실행 통과), 최종 CH-W12 / CH-T046: CH-W02 몫 통과, 최종 CH-W12 / CH-T003: CH-W03 몫 통과, CH-W08·CH-W11 남음 / CH-T004: CH-W03 조회 몫·CH-W05 전파 몫 통과, CH-W12 남음 / CH-T035: CH-W03 조회 몫 통과, CH-W08·CH-W12 남음 / CH-T011: CH-W04 몫 통과, 최종 CH-W12 / CH-T012: CH-W04 몫(실기기는 컨테이너 Caddy 방식 smoke)·CH-W05 전송 몫 통과, CH-FE-05 호스트 Caddy·다른 기기 남음 / CH-T026: CH-W04 몫 통과, CH-W09 남음 / CH-T036: CH-W04 몫 통과, 최종 CH-W12 / CH-T022: CH-W05·CH-W07 몫 통과, 최종 CH-W12) |
| 미실행 | 18 |
| 원문 기능 요구사항 C-01~C-12 | 12/12 추적 |
| 원문 테스트 명세 CHAT-01~CHAT-22 | 22/22 추적 |
| 원문 10장 완료 기준 5문장 | 5/5 추적 |
| 연결한 FE-T | 7 (FE-T104~FE-T110) |
| 후속 연동(Donation 선행, CH-D004) | CH-T030·CH-T031·CH-T045 |

## 3. 테스트 클래스

| CH-T | 테스트 클래스(`backend/modules/chat/src/test`, app은 `backend/app/src/test`) |
| --- | --- |
| [CH-T001](#1-요구사항과-합격-기준) | `chat.domain.MessageContentTest`, `chat.domain.ChatMessageTest`, `chat.out.ChatMessageSchemaConstraintTest`, `chat.out.ChatMessageRepositoryAdapterTest` |
| [CH-T037](#1-요구사항과-합격-기준) | app `architecture.ModuleBoundaryTest`(CH-W02 몫: chat이 다른 모듈 내부를 참조하지 않음) |
| [CH-T046](#1-요구사항과-합격-기준) | `chat.out.ChatMessageAppendLockIntegrationTest`, `chat.out.ChatMessageLockKeyTest` |
| [CH-T016](#1-요구사항과-합격-기준) | (CH-W02 저장소 몫·CH-W05 몫, 최종 검증은 CH-W12) `chat.out.ChatMessageAppendLockIntegrationTest#sameKeyRetryOnSameBroadcastReturnsExistingAfterLock`, `chat.app.ChatSendServiceTest`(조용한 성공·충돌·롤백 뒤 변환), `chat.out.ChatMessageSendFailureIntegrationTest`(제약 이름별 변환), `chat.out.ChatMessageConcurrentConflictIntegrationTest`(다른 방송 동시 같은 키: UNIQUE 대기 뒤 충돌), app `chat.ChatSendStateRaceIntegrationTest#concurrentSameRetryIsSavedAndPropagatedOnce`(같은 방송 동시 재전송), `chat.ChatMessageSendIntegrationTest`(재전송 1건, 다른 본문·방송 충돌, 종료 뒤·논리 삭제 뒤 조용한 성공, 재전송도 세션 재검증) |
| [CH-T002](#1-요구사항과-합격-기준) | `chat.app.ChatHistoryServiceTest`, `chat.out.ChatMessageHistoryQueryTest`, app `chat.ChatHistoryApiIntegrationTest` |
| [CH-T003](#1-요구사항과-합격-기준) | (CH-W03 몫, CH-W08·CH-W11 남음) `chat.out.ChatMessageHistoryQueryTest`, app `chat.ChatHistoryApiIntegrationTest#deletedAndExpiredMessagesAreExcluded` |
| [CH-T004](#1-요구사항과-합격-기준) | (조회 몫·CH-W05 전파 몫 app `chat.ChatMessageSendIntegrationTest#liveMessageIsSavedAndPropagatedToEverySubscriberOfThatBroadcastOnly`, CH-W12 남음) `chat.out.ChatMessageHistoryQueryTest#doesNotMixOtherBroadcast`, app `chat.ChatHistoryApiIntegrationTest#otherBroadcastMessagesDoNotMix` |
| [CH-T005](#1-요구사항과-합격-기준) | `chat.app.ChatHistoryServiceTest`, app `chat.ChatHistoryApiIntegrationTest` |
| [CH-T035](#1-요구사항과-합격-기준) | (CH-W03 조회 몫, CH-W08·CH-W12 남음) app `chat.ChatOpenApiIntegrationTest`, `chat.ChatHistoryApiIntegrationTest` |
| [CH-T047](#1-요구사항과-합격-기준) | `chat.app.ChatHistoryServiceTest`, app `chat.ChatHistoryApiIntegrationTest#missingSenderIsInternalErrorWithLog` |
| [CH-T048](#1-요구사항과-합격-기준) | `chat.app.ChatRetentionPropertiesTest` |
| [CH-T006](#1-요구사항과-합격-기준) | `chat.in.websocket.ChatMessageAuthorizationManagerTest`, app `chat.ChatWebSocketIntegrationTest`(비로그인 구독·수신, UNSUBSCRIBE·연결 종료 뒤 서버 구독 정리), `chat.ChatWebSocketSessionStoreFailureIntegrationTest#handshakeDuringSessionStoreOutageContinuesAsAnonymousReadConnection` |
| [CH-T007](#1-요구사항과-합격-기준) | (CH-W05 몫: app `chat.ChatMessageSendIntegrationTest#anonymousValidSendIsNeitherSavedNorPropagated`) `chat.in.websocket.ChatMessageAuthorizationManagerTest`, `chat.in.websocket.ChatStompErrorHandlerTest`, app `chat.ChatWebSocketIntegrationTest`#anonymousSendIsRejectedAndClosed |
| [CH-T008](#1-요구사항과-합격-기준) | (CH-W05 저장 몫: app `chat.ChatMessageSendIntegrationTest`의 본문 `senderId` 무시) `chat.in.websocket.ChatSendAuthenticationCheckTest`(Authentication·details만 사용), global `AccessTokenAuthenticationFilterTest` |
| [CH-T009](#1-요구사항과-합격-기준) | `chat.in.websocket.ChatMessageAuthorizationManagerTest`(개인 오류 큐 로그인만), `chat.app.ChatSubscriptionServiceTest`, app `chat.ChatWebSocketIntegrationTest`(구독 대상·허용 밖 Destination·Destination 없는 SEND·SUBSCRIBE·ACK), `chat.ChatMessageSendIntegrationTest#anonymousConnectionCannotSubscribePersonalErrorQueue` |
| [CH-T010](#1-요구사항과-합격-기준) | `chat.in.websocket.ChatWebSocketPropertiesTest`, `chat.in.websocket.ChatOriginHandshakeInterceptorTest`, app `chat.ChatWebSocketIntegrationTest`(Origin 6가지, CONNECT CSRF 원값·없음·틀림, CONNECT 전 SUBSCRIBE·SEND) |
| [CH-T011](#1-요구사항과-합격-기준) | `chat.in.websocket.ChatSendAuthenticationCheckTest`, `chat.in.websocket.ChatStompErrorHandlerTest`, app `chat.ChatWebSocketIntegrationTest`(세션 폐기·토큰 만료 각각, SEND 없는 연결은 재검증 안 함), `chat.ChatWebSocketSessionStoreFailureIntegrationTest#sendDuringSessionStoreOutageIsRejectedAndClosed` |
| [CH-T012](#1-요구사항과-합격-기준) | (CH-W04·CH-W05 몫, 전송은 app `chat.ChatMessageSendIntegrationTest`·`chat.ChatSendStateRaceIntegrationTest`) app `chat.ChatWebSocketIntegrationTest`·`chat.ChatWebSocketSessionStoreFailureIntegrationTest`(실제 포트), 실기기 경로는 `infrastructure/docker/streaming/smoke-device.sh` 3절(Upgrade·CONNECT 따로 판정, 실행 결과는 [regression-log.md](regression-log.md)) |
| [CH-T026](#1-요구사항과-합격-기준) | (CH-W04 몫, 누락 복구는 CH-W09) app `chat.ChatWebSocketIntegrationTest`(만료 쿠키·폐기 세션 재연결은 비로그인 읽기 연결, 갱신 쿠키 재연결은 로그인 연결) |
| [CH-T013](#1-요구사항과-합격-기준) | `chat.app.ChatSendServiceTest`(순서·커밋 뒤 전파), app `chat.ChatMessageSendIntegrationTest`(저장·전파 봉투·필드·createdAt, 성공 응답 없음, selector 무시) |
| [CH-T014](#1-요구사항과-합격-기준) | `chat.app.ChatSendServiceTest`(롤백 시 전파 없음, 외부 트랜잭션 거부, 전파·닉네임 실패 WARN 1건·본문 없음), app `chat.ChatMessageSendIntegrationTest#propagationFailureAfterCommitKeepsMessageAndIsNotReportedAsFailure` |
| [CH-T015](#1-요구사항과-합격-기준) | `chat.app.ChatSendServiceTest`(본문 규칙, 저장소 미접근), app `chat.ChatMessageSendIntegrationTest`(본문 규칙·300 코드 포인트, 형식 오류 id null, content 없음 id 유지, 모르는 필드 무시) |
| [CH-T017](#1-요구사항과-합격-기준) | `chat.app.ChatSendServiceTest`(잠금 뒤 판정·롤백), app `chat.ChatMessageSendIntegrationTest`(READY·INTERRUPTED·ENDED, 없음·삭제) |
| [CH-T018](#1-요구사항과-합격-기준) | (CH-W05·CH-W07 몫) app `chat.ChatMessageSendIntegrationTest#sendingWorksAgainAfterInterruptedBroadcastResumes` |
| [CH-T019](#1-요구사항과-합격-기준) | app `chat.ChatMessageSendIntegrationTest#personalErrorGoesOnlyToTheSendingConnection`(같은 회원·같은 로그인 세션 다른 연결, 다른 회원, 위조 헤더), `#unexpectedInternalErrorIsErrorFrameAndClose` |
| [CH-T020](#1-요구사항과-합격-기준) | (CH-W06 몫, 최종 CH-W12) `chat.app.ChatRateLimitPropertiesTest`(설정 검증·환경변수 바인딩), `chat.app.ChatSendServiceTest`(순서·차감·응답·로그), `chat.out.RedisChatSendRateLimiterTest`(인자·fail-closed·시각 인자 없음), `chat.out.RedisChatSendRateLimitScriptTest`(실제 Redis: 경계·덮어쓰기·TTL·동시 요청), app `chat.ChatSendRateLimitIntegrationTest`(실제 STOMP: 초과·합산·차감·로그아웃·트랜잭션 밖·Redis 실패) |
| [CH-T021](#1-요구사항과-합격-기준) | `chat.in.ChatBroadcastEventListenerTest`(이벤트별 변환·실패 격리·로그), app `chat.ChatBroadcastEventIntegrationTest`(전파·형식·삭제·커밋 전·롤백·트랜잭션 없음·변화 없음·순서 역전·발행 실패). (8)은 기존 `chat.ChatHistoryApiIntegrationTest#missingAndDeletedBroadcastAreNotFound`·`chat.ChatWebSocketIntegrationTest#deletedBroadcastSubscriptionIsRejectedLikeMissing` 재실행 |
| [CH-T022](#1-요구사항과-합격-기준) | (CH-W05·CH-W07 몫, 최종 CH-W12) app `chat.ChatSendStateRaceIntegrationTest`(판정 전·후 전환, latch, 상태 알림 소비자 포함) |
| [CH-T032](#1-요구사항과-합격-기준) | app `chat.ChatMessageSendIntegrationTest#scriptLikeContentIsStoredAndPropagatedVerbatim` |
| [CH-T049](#1-요구사항과-합격-기준) | `chat.app.ChatMessagePropertiesTest`, `chat.app.ChatSendServiceTest`, `chat.out.ChatMessageSendFailureIntegrationTest`(잠금·UNIQUE 대기 초과, SET LOCAL, 해제 뒤 재시도), app `chat.ChatMessageSendIntegrationTest#lockWaitBeyondLimitIsBusyAndSameKeyRetryAfterReleaseSucceeds` |
| [CH-T036](#1-요구사항과-합격-기준) | (CH-W04 몫: 1장·2.2절·4장·5장) app `chat.ChatWebSocketIntegrationTest`(Spring Security 인터셉터 순서·ERROR code·종료 1002), `chat.in.websocket.ChatStompErrorHandlerTest` |
