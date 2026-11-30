# broadcast — module

작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. To-Be 설계

설계 원문은 [source-plan.md](source-plan.md) 3~7장이고, 아래는 확정 결정으로 바뀌거나 보완된 요지다.

- 계층: `in`(REST `ApiV1BroadcastController`·`ApiV1BroadcastSpec`, JSP `BroadcastViewController`) → `app`(Facade·UseCase·조회 서비스,
  포트) → `domain`(Broadcast·BroadcastStatus·이벤트) ← `out`(JPA Repository). REST와 JSP는 같은 app 서비스와 권한 규칙을 쓴다(원문 5.3).
- 상태 머신: READY→LIVE, LIVE→INTERRUPTED, LIVE→ENDED, INTERRUPTED→LIVE, INTERRUPTED→ENDED. ENDED 재시작은 거부한다. 전이는 조건부(`@Version`
  또는 조건부 UPDATE)로 하고, 상태가 바뀌지 않은 요청은 이벤트를 내지 않는다.
- 재연결: 마감 = `interruptedAt + 180초`(도메인 상수, global Clock), 허용 조건 `now < reconnectDeadlineAt`([BC-D010](decisions.md#1-확정-결정)).
  재인증은 세션·소유자·ACTIVE([BC-D009](decisions.md#1-확정-결정)).
- 종료: ENDED를 먼저 커밋하고 Streaming이 송출을 끊는다. 중복 종료와 ENDED 이후 Hook은 상태·이벤트 변화가 없다([BC-D008](decisions.md#1-확정-결정)).
- Streaming 연계: 시작·재연결·종료 API와 Hook 수신은 Streaming이 맡고, Broadcast 공개 계약으로 요청자 memberId·송출 세션 ID와 함께 전이를 요청한다.
  Broadcast는 MediaMTX를 직접 호출하지 않는다.
- 송출 세션 판정([BC-D008](decisions.md#1-확정-결정)·[BC-D009](decisions.md#1-확정-결정)의 적용): 현재 세션(`active_stream_session_id`)은
  LIVE 전이가 커밋될 때만 바뀐다. 최초 시작이면 그 세션으로 정하고, 재연결이면 새 세션으로 바꾼다. INTERRUPTED·ENDED로 바뀔 때는 마지막
  세션을 그대로 둔다. 요청별 판정은 다음과 같다.
  - 시작(실제 송출 확인): READY이면 어느 세션이든 LIVE로 전이한다. INTERRUPTED이면 이 방송에서 한 번도 쓰지 않은 새 세션일 때만
    재연결로 LIVE가 된다. 현재 세션과 이전에 쓴 세션은 거부하고 상태·이벤트를 바꾸지 않는다. 새 세션 판정 방식은 [BC-U09](decisions.md#2-미결)에서
    정한다. LIVE·ENDED이면 상태를 바꾸지 않는다.
  - 비정상 중단 Hook: LIVE이고 요청 세션이 현재 세션일 때만 INTERRUPTED가 된다. 그 밖의 경우(재연결 뒤 늦게 도착한 이전 세션의 Hook 등)는
    상태와 이벤트를 바꾸지 않는다.
  - 순서 역전 예방: 송출 허용 조회([BC-D011](decisions.md#1-확정-결정))는 LIVE 방송에 새 송출을 허용하지 않는다. 그래서 현재 세션 A가 LIVE인 동안
    새 세션 B는 송출할 수 없고, A의 중단이 반영돼 INTERRUPTED가 된 뒤 B가 다시 시도해 재연결된다. 예방을 거치지 않은 불일치(방송은 INTERRUPTED인데
    다른 세션의 활성 송출이 있음)는 Streaming이 그 세션의 송출 확인을 다시 요청해 위 재연결 규칙으로 복구하고, 마감이 지나 ENDED면 그 송출을
    차단한다([ST-U02](../streaming/decisions.md#2-미결)·[ST-U04](../streaming/decisions.md#2-미결)).
  - 명시적 종료: 세션이 아니라 소유자와 상태로 판정한다.
- 이벤트: Started·Interrupted·Resumed·Ended·Deleted, 커밋 뒤 전달. 발행 방식은 [BC-U01](decisions.md#2-미결)(BC-W03에서 결정).
- 화면: React는 공개 목록·상세, JSP(`/manage/broadcasts/**`)는 방송 관리([BC-D003](decisions.md#1-확정-결정)). JSP 기반은 [BC-D004](decisions.md#1-확정-결정).
- 상세 응답에는 Broadcast 소유 데이터만 담는다([BC-D013](decisions.md#1-확정-결정)).

## 2. As-Is

2026-11-25 저장소 기준.

- 빌드: [modules/broadcast/build.gradle.kts](../../backend/modules/broadcast/build.gradle.kts) — `yhs.domain-module-conventions`만 적용, 추가 의존성 없음.
- 코드: `com.yhs.livestreaming.broadcast` 기본 패키지의 `package-info.java`만 있다. 계층 패키지(`in`·`app`·`domain`·`out`)는 아직 없다.
- 테스트: 없음.

## 3. 공개 API

- 해당 없음 (구현 전)

## 4. 다른 모듈 의존

To-Be([BC-D007](decisions.md#1-확정-결정)). 구현 전이다.

| 방향 | 내용 |
| --- | --- |
| broadcast → global | 인증 주체(`@CurrentMember`), 공개 경로 등록(`PublicEndpointContributor`), 오류 응답, Clock, 스케줄링 |
| broadcast → member | `member.app.api`의 `MemberQueryApi`(닉네임 일괄 조회 최대 100개, 활성 회원 여부, MB-D029) |
| streaming → broadcast | `broadcast.app.api`(상태 전환 명령, 상태·소유·송출 허용 조회) |
| 포트(broadcast 정의, streaming 구현) | 활성 송출 조회(활성·비활성·조회 불가). 구현체가 없으면 LIVE 대사를 건너뛴다 |
| chat·comment·donation·recording → broadcast | 이벤트 수신, 공개 상태 조회([BC-D015](decisions.md#1-확정-결정)) |

## 5. 데이터 모델

To-Be는 [source-plan.md](source-plan.md) 3장 `broadcasts` 표(15열)와 권장 인덱스 3개다. 바뀐 점: `stream_key`는 비밀이 아닌 송출 경로
식별자이고 이름은 [BC-U04](decisions.md#2-미결)에서 정한다([BC-D006](decisions.md#1-확정-결정)). `owner_id`·`active_stream_session_id`는
다른 모듈 데이터를 가리키는 논리 참조이며 FK·JPA 연관을 두지 않는다. 테이블은 아직 없다(구현 전).
