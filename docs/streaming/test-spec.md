# streaming — test-spec

요구사항·합격 기준(`ST-T###`)의 원본이다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 요구사항과 합격 기준

"원문" 열은 [source-plan.md](source-plan.md)의 기능 요구사항(S-xx)·테스트 명세(STR-xx)·절 번호, broadcast에서 넘겨받은 BRD-xx([BC-D014](../broadcast/decisions.md#1-확정-결정))와
[POC](../testing/poc-mediamtx-webrtc.md) 항목이다. "담당"은 구현·검증 책임 작업([PROGRESS.md](PROGRESS.md))이고 둘 이상이면 마지막이 최종 검증 책임이다.
합격 기준은 요구 수준으로 적고, 미결([decisions.md](decisions.md) 2장)에 달린 값(오류 코드·상태 이름·주기·TTL 등)은 결정한 Issue가 이 표에 더한다.
FE 화면·실기기 합격 기준의 원본은 [FE streaming test-spec](../frontend/streaming/test-spec.md)의 FE-T이고, 이 표는 원문 추적과 FE-T 링크만 둔다([FE-D091](../frontend/decisions.md#1-확정-결정) (3)).
테스트 클래스 이름은 구현할 때 더한다.

| ID | 요구사항 | 합격 기준 | 원문 | 근거 | 담당 |
| --- | --- | --- | --- | --- | --- |
| ST-T001 | 송출 준비 | 인증된 소유자가 READY 방송에 요청하면 송출 세션을 만들고 송출 주소(`live/<streamPathId>` WHIP 주소, `streamPathId` 별도 필드 없음)·세션 ID·자격증명 원문·만료 정보(TTL 300초)를 돌려준다. 응답에 `Cache-Control: no-store`가 있고 DB에는 해시만 저장된다. 이 응답만으로 방송은 LIVE가 되지 않는다 | S-05(1~5), 4.1, 4.3 | BC-D054, BC-D055, ST-D020, ST-D022 | ST-W09 |
| ST-T002 | 송출 준비 거부 | 비로그인 401(G-D003). 방송 없음·소유자 아님·회원 비ACTIVE·송출 불가 상태는 broadcast 송출 허용 결과에 따라, 송출 허용이어도 READY가 아닌 방송(마감 전 INTERRUPTED 포함)은 상태 조회 결과에 따라 거부하고 세션·자격증명을 만들지 않는다. 응답은 미인증 401, 방송 없음 404 `BROADCAST_NOT_FOUND`, 타인 방송·회원 비ACTIVE 403, 시작할 수 없는 상태 409 `STREAM_NOT_STARTABLE`, CONNECTING 이후 세션 있음 409 `STREAM_SESSION_IN_USE`, 동시 경쟁 409 `STREAM_SESSION_CONFLICT`이고 Spec과 같다 | S-05(1~3), 4.5 | BC-D011, BC-D055, BC-D056, G-D004, ST-D023 | ST-W09 |
| ST-T003 | Publish 인증 | 유효한 자격증명의 소유자 Publish는 MediaMTX 외부 HTTP 인증을 통과한다. 세션 `id`가 있는 요청만 PREPARING→CONNECTING·연결 식별자 기록을 커밋한 뒤 2xx이고, `id` 없는 요청은 상태를 바꾸지 않는다. 새 Publish 시도마다 broadcast 송출 허용·READY를 다시 확인하고 요청 경로가 그 방송 경로인지 확인한다. 인증 거부는 세션 상태를 바꾸지 않는다. 자격증명 원문이 로그·URL 쿼리에 없다. Member JWT를 자격증명으로 쓰지 않는다. 비밀값이 로그에 남지 않는다. ST-W07 몫: 자격증명 원문 열이 없고 SHA-256 해시만 UNIQUE로 저장되며, 해시로 세션을 찾는다(해시 변환·발급은 ST-W09). `StreamSessionSchemaConstraintTest`, `StreamSessionRepositoryAdapterTest` | S-05(5·7), 5.1, 5.4 | BC-D011, ST-D014, ST-D020 | ST-W07, ST-W09 |
| ST-T004 | 타 사용자 Publish | 다른 사용자의 요청·자격증명 없는 요청·다른 방송 자격증명(경로 불일치)은 Publish가 거부되고 세션 상태가 바뀌지 않는다 | STR-09, 5.1 | BC-D055, ST-D020 | ST-W09, ST-W16 |
| ST-T005 | 중복 Publish | 한 방송에 유효한 송출 세션이 동시에 둘 생기지 않고(DB 제약·동시 요청), 송출 중인 방송에 다른 Publish를 시도하면 거부되고 기존 송출은 끊기지 않는다(원문 STR-10). MediaMTX 단계에서도 송출 중인 경로의 새 송출을 거부한다(ST-W06 인프라 몫, 옛 세션 경로 점유 시간은 정상 종료·브라우저 강제 종료·네트워크 단절로 나눠 측정). ST-W07 몫([ST-D012](decisions.md#1-확정-결정), 실제 PostgreSQL): (1) 유효 세션이 없는 방송에 새 세션 INSERT가 겹치면 하나만 성공하고 다른 쪽은 충돌 결과다(부분 UNIQUE). (2) 두 요청이 겹쳐도 뒤 요청이 앞 요청의 커밋 뒤에 조회하면 앞 요청의 PREPARING 세션을 대체하므로 둘 다 생성 결과일 수 있다(앞 세션은 CLOSED·FAILED). 어느 경우에도 커밋된 유효 세션은 방송당 하나다. `StreamSessionSchemaConstraintTest`, `StreamSessionServiceIntegrationTest` | STR-10, 3장, 11.2 | BC-D055, ST-D008, ST-D012 | ST-W06, ST-W07, ST-W09, ST-W16 |
| ST-T006 | 자격증명 만료·폐기 | 만료된 자격증명(`now >= credential_expires_at`), 종료·실패한 세션의 자격증명, 이미 Publish 인증을 통과한 자격증명(1회 사용)으로 새 Publish가 거부된다 | 5.1, S-09, S-11, 11.3 | ST-D013, ST-D020 | ST-W09, ST-W13 |
| ST-T007 | 실제 송출 확인 뒤 LIVE | 실제 Publish가 확인된 뒤에만 송출 확인 명령을 호출해 READY가 LIVE가 된다(현재 세션 = 그 세션). 결과 enum별 후속 처리가 정의대로 동작한다: 성공·멱등 성공은 세션 ACTIVE, 거부는 FAILED(실제 연결은 끊지 않음), `CONFLICT`·시스템 예외는 503 | S-05(8·9), BRD-08, 11.4 | BC-D053, BC-D054, ST-D025~ST-D027 | ST-W10, ST-W16 |
| ST-T008 | 비정상 단절 | 송출 끊김(브라우저 강제 종료·네트워크 단절·화면 공유 종료·WebRTC 종료)을 감지해 현재 세션이면 비정상 중단 명령으로 INTERRUPTED가 된다. 명시적 종료와 구분한다(ENDED 방송의 끊김 신호는 방송 상태를 바꾸지 않는다). 실제 네트워크 단절 확인 포함 | S-07, STR-11, BRD-09, POC-10 | BC-D054, ST-D025 | ST-W10, ST-W16 |
| ST-T009 | 중복 신호 | 같은 송출 시작·끊김 신호가 여러 번 와도 상태·이벤트가 한 번만 바뀐다 | S-10, STR-15, 11.5 | BC-D019, ST-D025 | ST-W10, ST-W16 |
| ST-T010 | 오래된 신호 | 이전 세션의 신호와 순서가 뒤바뀐 신호가 현재 세션·방송 상태를 바꾸지 않는다. 끊김 뒤에 온 시작 신호는 LIVE를 만들지 않고, 송출 확인 커밋과 끊김 처리가 경쟁해도 끊긴 세션이 LIVE로 남지 않는다(실제 PostgreSQL) | S-10, STR-16, BRD-13, 5.3 | BC-D054, ST-D025 | ST-W10, ST-W16 |
| ST-T011 | 신호 출처 검증 | 출처를 검증하지 못한 신호·인증 요청은 거부되고 상태를 바꾸지 않는다. ST-W09 몫: 인증 요청 비밀이 없거나 틀린 요청은 401이고 세션이 바뀌지 않으며, 비밀·`Authorization`·요청 본문이 로그에 없다. ST-W10 몫: Hook 요청도 같은 비밀로 확인하고(없거나 틀리면 401, 상태 변화 없음), 전용 체인은 정확한 POST 경로에만 적용된다 | S-10, 5.4 | ST-D019, ST-D028 | ST-W09, ST-W10 |
| ST-T012 | 내부 경로 보호 | 내부 API와 MediaMTX Control API는 외부에서 접근할 수 없다. ST-W06 몫: 허용된 접근(호스트 localhost·컨테이너 서브넷)의 Control API 호출은 성공하고 LAN 주소로는 차단되며, Caddy 공개 주소로 `/internal/**`에 닿지 않는다. ST-W09 몫: 전용 보안 체인은 인증 엔드포인트와 송출 신호 엔드포인트(ST-W10 몫) 두 POST에만 적용되고 global 체인 동작(공개 경로·CSRF·인증)은 그대로다. `action=api`는 Control API 비밀과 허용 IP일 때만 허용되고, 그 밖의 action은 거부된다. 인증 전환 뒤에도 Control API 허용·LAN 차단과 Caddy `/internal/**` 차단이 유지된다(smoke) | 5.4, 11.3 | ST-D009, ST-D019, ST-D024, ST-D028 | ST-W06, ST-W09, ST-W10 |
| ST-T013 | 공개 시청 정보 | 비로그인 사용자가 시청 가능한 방송의 재생 정보를 받는다. 존재하는 방송은 상태와 관계없이 200이고 `playbackUrl`은 LIVE·INTERRUPTED만 있고 READY·ENDED는 null이다. 없거나 삭제된 방송은 404. 송출 경로 식별자는 `playbackUrl`의 경로에만 있고 별도 필드·자격증명·세션 ID는 없다. 다른 메서드·하위 경로는 공개되지 않는다 | S-06, STR-08, 4.4 | ST-D022, ST-D031 | ST-W11 |
| ST-T014 | 송출 상태 조회 | 공개 상태 조회가 방송·송출 상태를 돌려준다. Broadcast 비즈니스 상태와 송출 세션 상태를 섞지 않는다. `publishConfirmed`는 유효 세션이 ACTIVE일 때만 true이고, 방송 상태와 어긋나도(LIVE·false, INTERRUPTED·true 등) 두 값을 그대로 200으로 돌려준다. MediaMTX를 부르지 않는다. 없거나 삭제된 방송은 404 | 4.1, 3장 | BC-D013, BC-D056, ST-D032 | ST-W11 |
| ST-T015 | 시청 인증 | 시청(Read) 인증이 Publish 권한과 분리돼 있고 정해진 상태에서만 허용된다. ST-W09 몫: 자격증명 없이 LIVE·INTERRUPTED 방송 경로의 read는 허용, READY·ENDED·삭제·없는 방송·형식이 아닌 경로는 거부. 송출 자격증명으로 read 허용 여부가 바뀌지 않는다. ST-W11 몫: 재생 정보가 준 `playbackUrl`의 경로로 read가 허용되고, 같은 방송이 READY·ENDED일 때는 거부된다 | 5.1, 5.4 | ST-D021, ST-D031 | ST-W09, ST-W11 |
| ST-T016 | 마감 안 재연결 | INTERRUPTED에서 마감 전 소유자가 새 세션으로 재연결하고 실제 송출 확인 뒤 LIVE로 복구된다. 같은 방송 ID 유지. FE 화면 기준: [FE-T100](../frontend/streaming/test-spec.md#1-요구사항과-합격-기준) | S-08, STR-12, BRD-10 | BC-D010, BC-D054, BC-D059 | ST-W12, ST-W16 |
| ST-T017 | 마감 경과 재연결 | 마감 정각·이후 재연결 요청은 거부되고 새 자격증명을 발급하지 않는다(판정은 broadcast 결과) | S-08, STR-13 | BC-D010, BC-D055 | ST-W12 |
| ST-T018 | 재연결 권한·세션 구분 | 타인 재연결 거부, 이전에 쓴 세션으로는 재연결되지 않는다. INTERRUPTED가 아닌 방송(READY 등)의 재연결 요청은 거부되고 세션·자격증명을 만들지 않는다 | S-08 | BC-D055, BC-D056, BC-D059 | ST-W12 |
| ST-T019 | 명시적 종료 | LIVE·INTERRUPTED에서 소유자 종료는 ENDED를 먼저 커밋하고 그 뒤 자격증명 폐기·실제 송출 연결 종료로 송출이 실제로 끊긴다. 타인 거부, 중복 종료 멱등. FE 화면 기준: [FE-T101](../frontend/streaming/test-spec.md#1-요구사항과-합격-기준) | S-09, STR-14, BRD-12 | BC-D008, BC-D060 | ST-W13, ST-W16 |
| ST-T020 | 종료 뒤 차단 보장 | 연결 종료 실패를 재시도하고, 종료 응답 유실 뒤 멱등 재시도에서도 차단을 확인한다. ENDED 방송의 신규 송출은 거부된다 | S-09, 11.4 | BC-D008, ST-U04 | ST-W13, ST-W14 |
| ST-T021 | 재시작 대사 | 서버·MediaMTX 재시작 뒤 송출 세션 상태가 실제 미디어와 맞춰지고 broadcast 기동 LIVE 대사가 대사 포트로 동작한다 | S-11, STR-17, BRD-15 | BC-D063, ST-D015, ST-U11 | ST-W14, ST-W16 |
| ST-T022 | 신호 누락 보정 | 신호가 누락돼도 실제 상태 재조회로 보정되고, DB의 활성 세션이 실제로 없으면 정리된다(끊김 신호 유실로 방송 INTERRUPTED·세션 ACTIVE로 남은 경우 포함) | S-11, 11.5 | ST-U11 | ST-W14 |
| ST-T023 | MediaMTX 장애 | MediaMTX 조회·제어 장애는 비활성으로 오판하지 않고 오류 응답(Spec)으로 알리며 복구 뒤 정합성이 맞는다. ST-W08 몫: Control API 세션 조회의 Timeout(connect 1초·read 2초, Client 안 재시도 없음)·연결 실패·5xx·400·응답 형식 오류는 대사 포트에서 조회 불가(UNAVAILABLE)다([ST-D015](decisions.md#1-확정-결정)·[ST-D016](decisions.md#1-확정-결정)). 오류 응답(Spec)과 복구 뒤 정합성은 ST-W14. `MediaMtxSessionClientTest`, `MediaMtxPropertiesTest` | STR-19, 4.5, 11.5 | BC-D007, ST-D015, ST-D016, ST-U11 | ST-W08, ST-W14, ST-W16 |
| ST-T024 | 마감 경과 뒤 송출 차단 | broadcast 자동 종료로 ENDED가 된 방송·논리 삭제된 방송에 남은 실제 송출이 차단되고 자격증명이 무효화된다 | S-11, 4.6(180초 만료), BRD-11 | BC-D062, ST-U04 | ST-W14 |
| ST-T025 | 대사 포트 구현 | `ActiveStreamLookup`이 세션 단위로 활성·비활성·조회 불가를 구분하고 Timeout을 비활성으로 보지 않는다. Streaming이 켜진 환경에서 구현체 누락이 드러난다. 기준([ST-D015](decisions.md#1-확정-결정)·[ST-D017](decisions.md#1-확정-결정)): (1) DB 사전 판정 — 세션 없음·방송 ID 불일치·CLOSED·FAILED·PREPARING은 INACTIVE, CONNECTING·ACTIVE·STOPPING인데 연결 식별자 누락·UUID 형식 아님·DB 조회 실패는 UNAVAILABLE. (2) MediaMTX 판정 — 200·응답 `id` 일치·`state=publish`·`peerConnectionEstablished=true`만 ACTIVE, 정상 404만 INACTIVE, 200의 연결 미성립·`state=read`·`id` 불일치·필수 필드 누락·형식 오류는 UNAVAILABLE. (3) 포트는 DB·MediaMTX 상태를 바꾸지 않는다. (4) app 컨텍스트의 구현체는 정확히 하나이고 MediaMTX가 꺼져 있어도 앱이 기동하며, broadcast 기동 LIVE 대사가 실제 구현체로 동작한다. 검증: 스텁 HTTP 서버 자동 테스트 + 실제 MediaMTX 1회 실측(송출 중 ACTIVE, 종료 뒤 INACTIVE, MediaMTX 중지 UNAVAILABLE). `StreamActivityLookupTest`, `MediaMtxSessionClientTest`, app `StreamingReconciliationIntegrationTest`·`BroadcastLifecycleIntegrationTest` | 11.5 | BC-D007, BC-D057, BC-D063, ST-D015, ST-D017 | ST-W08 |
| ST-T026 | 시청자 수 | 정한 집계 기준으로 시청자 수를 제공하고 채팅 접속자 수와 분리된다. 중복 연결·연결 종료가 반영된다. FE 화면 기준: [FE-T102](../frontend/streaming/test-spec.md#1-요구사항과-합격-기준) | S-12, 11.5 | ST-U12 | ST-W15 |
| ST-T027 | 복합 경쟁 | 재연결·명시적 종료·자동 종료·송출 신호가 경쟁할 때 기존 전이 정책에 따른 커밋 순서·명령별 결과·최종 상태·현재 세션을 검증하고 실제 송출 상태와 방송 상태가 맞는다. 정상적인 연속 전이(예: 재연결 뒤 종료가 차례로 커밋)는 두 전이 모두 성공으로 허용하고, 충돌로 진 명령은 상태·세션에 반영되지 않는다 | 5.3, BRD-14, 원안 ST-BE-12 | BC-D052, BC-D062, BC-D072 | ST-W16 |
| ST-T028 | Swagger 일치 | 송출 제어·시청 REST API의 실제 응답·오류가 `ApiV1StreamingSpec`과 일치하고 내부 API는 공개 문서에 없다. ST-W11 몫: 공개 조회 두 개는 인증 요구가 없고 `publishConfirmed`의 의미와 보장하지 않는 것이 적혀 있다 | STR-20, 4.5, 4.2, 10장 | G-D008, G-D012, ST-D032 | ST-W09, ST-W11~ST-W13, ST-W15, ST-W16 |
| ST-T029 | 모듈 경계 | streaming은 broadcast·member 공개 패키지만 참조하고 순환 의존이 없다 | 11.1, 6장 | BC-D007, G-D015 | ST-W16 |
| ST-T030 | HTTPS·외부망 | HTTPS와 ICE·UDP 설정으로 외부 네트워크에서 송출·시청이 된다(TURN 필요 여부 판단 포함). ST-W06은 HTTPS·ICE·UDP 설정과 TURN 판단 기준 기록, 외부망 실측과 TURN 재검토는 ST-FE-07이다. FE 화면 기준: [FE-T103](../frontend/streaming/test-spec.md#1-요구사항과-합격-기준) | STR-18, 5.2 | ST-D005, ST-D010 | ST-W06, ST-FE-07 |
| ST-T031 | PC 송출(추적) | FE 원본: [FE-T093](../frontend/streaming/test-spec.md#1-요구사항과-합격-기준)·[FE-T094](../frontend/streaming/test-spec.md#1-요구사항과-합격-기준) | S-01, S-02, STR-01, STR-02 | — | ST-FE-02 |
| ST-T032 | 화면 오디오 믹싱(추적) | FE 원본: [FE-T095](../frontend/streaming/test-spec.md#1-요구사항과-합격-기준) | S-03, STR-03 | — | ST-FE-02 |
| ST-T033 | 모바일 송출(추적) | FE 원본: [FE-T096](../frontend/streaming/test-spec.md#1-요구사항과-합격-기준). 실기기 가능성 확인은 ST-W06 | S-04, STR-05, STR-06, POC-06·07 | — | ST-W06, ST-FE-03 |
| ST-T034 | 기기 간 시청(추적) | FE 원본: [FE-T097](../frontend/streaming/test-spec.md#1-요구사항과-합격-기준)·[FE-T098](../frontend/streaming/test-spec.md#1-요구사항과-합격-기준). 가능성 확인은 ST-W06 | S-06, STR-04, STR-07, POC-05·08 | — | ST-W06, ST-FE-04, ST-FE-07 |
| ST-T035 | 송출 세션 상태 전이 | [ST-D011](decisions.md#1-확정-결정) 전이표의 전이만 성공하고, 표에 없는 전이와 끝난 상태(CLOSED·FAILED)에서의 전이는 거부되며 상태가 바뀌지 않는다. STOPPING에서 종료 확인 실패는 STOPPING을 유지한다. DB 상태별 불변식 CHECK(PREPARING에서 온 CLOSED·FAILED는 연결 식별자·시작 시각 없이 허용). `StreamSessionTest`, `StreamSessionSchemaConstraintTest` | 3장, 정정표 9 | ST-D011 | ST-W07 |
| ST-T036 | PREPARING 대체·만료 경계 | 같은 방송에 PREPARING 세션이 있을 때 새 세션 요청은 한 트랜잭션에서 기존 세션을 닫고(만료 전 CLOSED, 만료 FAILED) 새 세션을 만든다(UPDATE→INSERT 순서). CONNECTING·ACTIVE·STOPPING이 있으면 거부되고 기존 세션은 바뀌지 않는다(만료·실제 연결 없는 CONNECTING 대체는 ST-T038, [ST-D023](decisions.md#1-확정-결정)). 대체와 그 세션의 CONNECTING 전환이 경쟁하면 한쪽만 성공하고 CONNECTING이 된 세션은 대체되지 않는다(실제 PostgreSQL). `now == credential_expires_at`이면 만료다. 새 INSERT가 실패하면 기존 PREPARING 종료도 롤백된다. 예상된 경쟁(낙관적 잠금·부분 UNIQUE)만 충돌 결과이고 다른 제약 위반은 예외로 전파된다. 자격증명 만료는 세션 상태를 바꾸지 않는다(ACTIVE 유지). `StreamSessionTest`, `StreamSessionRepositoryAdapterTest`(경쟁 판정), `StreamSessionServiceIntegrationTest` | 3장, 11.2 | ST-D012, ST-D013 | ST-W07 |
| ST-T037 | 자격증명 1회 사용 경쟁 | 같은 자격증명으로 세션 `id`가 있는 Publish 인증이 동시에 오면 하나만 2xx이고 CONNECTING·연결 식별자는 그 요청 값이다. 만료 경계에서 인증과 만료가 겹치면 `now >= credential_expires_at`인 요청은 거부된다. 분산 락 없이 `@Version`·트랜잭션으로 보장하고 2xx는 커밋 뒤다(실제 PostgreSQL) | 5.1, STR-10 | ST-D020 | ST-W09 |
| ST-T038 | CONNECTING 고착 대체 | 기존 세션이 CONNECTING일 때 송출 준비 요청은 만료됐고 MediaMTX 조회가 정상 404일 때만 같은 트랜잭션에서 FAILED 전환·새 세션 생성을 한다. 만료 전·MediaMTX ACTIVE·UNAVAILABLE(장애·Timeout·응답 이상)이면 409 `STREAM_SESSION_IN_USE`이고 기존 세션은 바뀌지 않는다. MediaMTX 조회는 DB 쓰기 트랜잭션 밖이고, 조회 뒤 세션 ID·상태·연결 식별자·만료를 다시 확인해 달라졌으면 대체하지 않는다. 대체끼리·대체와 다른 전이가 경쟁하면 한쪽만 반영되고 유효 세션은 방송당 하나다(실제 PostgreSQL) | 3장, 11.2 | ST-D012, ST-D015, ST-D023 | ST-W09 |
| ST-T039 | 내부 인증 비밀·기동 | 인증 요청 비밀·Control API 비밀 중 하나라도 없거나 비면 앱이 기동하지 않는다. 비밀 비교는 상수 시간이고 기본값이 없다. Control API Client가 Control API 비밀을 붙여 기동 LIVE 대사가 동작한다 | 5.4 | ST-D019, ST-D017 | ST-W09 |
| ST-T040 | 인증 전환 smoke | 실제 인증 설정에서 smoke가 PASS·FAIL·SKIP을 구분하고(SKIP은 성공 건수 제외), Control API 비밀 200·비밀 없음 401, 자격증명 없는 WHIP 거부와 정상 자격증명 WHIP 허용으로 Spring 인증 왕복을 확인한다. `overridePublisher: false`·네트워크 차단 확인을 유지하고 출력에 비밀이 없다. 정상 자격증명 실제 송출·Location 종료를 1회 이상 실측한다(regression-log) | 5.4, 10장 | ST-D008, ST-D024 | ST-W09 |
| ST-T041 | 신호 처리 실패 뒤 재시도 | 시작 신호의 보상 `interrupt`가 실패하면 503이고, 재전송하면 송출 확인 없이 같은 세션의 `interrupt`를 다시 불러 INTERRUPTED가 된다. 끊김 신호에서 세션 종료 커밋 뒤 `interrupt`가 실패하면 503이고, 재전송하면 세션이 이미 CLOSED·FAILED여도 같은 세션의 `interrupt`를 다시 불러 INTERRUPTED가 된다. 송출 확인 커밋(LIVE) 뒤 ACTIVE 저장이 실패하고 재전송에서 거부되면 세션은 FAILED, 방송은 INTERRUPTED가 된다(READY·ENDED·다른 세션의 LIVE는 그대로) | S-10, 11.5 | ST-D025, ST-D026, ST-D027 | ST-W10 |
| ST-T042 | Hook 전송 스크립트 | 실측: 연결 실패·5xx는 2초 간격 최대 10회 보내고 400·401·403은 바로 멈춘다. 시작 Hook 실행 중 송출이 끊겨도 남은 재전송만 이어 가고, HTTP 타임아웃과 최대 실행 시간 안에 프로세스가 끝난다. 비밀이 출력에 없다 | S-10, 11.5 | ST-D026 | ST-W10 |

## 2. 집계

2026-12-11 ST-W10(Issue #107) 기록 기준. 실행 결과는 [regression-log.md](regression-log.md)에 둔다.

| 구분 | 수 |
| --- | --- |
| ST-T 전체 | 42 (BE 합격 기준 38, FE 추적 4) |
| 원문 기능 요구사항 S-01~S-12 | 12/12 추적 |
| 원문 테스트 명세 STR-01~STR-20 | 20/20 추적 |
| 넘겨받은 BRD-08~BRD-15·POC-10 | 9/9 추적 |
| 연결한 FE-T | 10 (FE-T093~FE-T098, FE-T100~FE-T103). FE-T099(공통 기반)는 원문 S·STR가 없어 FE streaming test-spec에만 있다 |
