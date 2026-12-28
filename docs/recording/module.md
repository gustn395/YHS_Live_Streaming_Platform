# recording — module

작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. To-Be 설계

결정 원문은 [decisions.md](decisions.md)에 두고 여기에는 구조와 ID만 적는다. 미결의 후보안은 적지 않고 결정한 Issue가 이 절을 고친다([RC-D001](decisions.md#1-확정-결정) (4)).
기획안 원문은 [source-plan.md](source-plan.md)이고, 3~5장의 예정 내용도 이 절에 둔다.

### 1.1 책임과 경계

- 소유·비소유는 [CONTEXT.md](CONTEXT.md) 1장. 패키지는 [backend/README.md 5장](../../backend/README.md#5-모듈과-패키지-규칙)을 따른다.
- 다른 모듈의 Entity·Repository를 쓰지 않고 공개 계약과 ID만 쓴다. Recording과 Chat은 서로 의존하지 않는다([RC-D002](decisions.md#1-확정-결정)).

### 1.2 다른 모듈 계약

| 상대 | 쓰는 것 | 상태 |
| --- | --- | --- |
| broadcast | 상태 이벤트(시작·중단·재개·종료·삭제) 소비. 신호로만 쓴다([RC-D009](decisions.md#1-확정-결정)) | 계약 있음 |
| broadcast | `BroadcastQueryApi.findStatusByStreamPathId`로 파일 경로를 방송에 연결([BC-D073](../broadcast/decisions.md#1-확정-결정), [BC-D079](../broadcast/decisions.md#1-확정-결정)) | 계약 있음 |
| broadcast | `BroadcastInfoQueryApi`로 제목·시작·종료 시각의 단건·일괄 조회와 시작한 방송 조회([BC-D080](../broadcast/decisions.md#1-확정-결정)~[BC-D082](../broadcast/decisions.md#1-확정-결정)). 복구 대상 판정과 회차 관리는 Recording이 한다 | 계약 구현(RC-BE-02, PR #278). Recording의 사용은 구현 전 |
| streaming | Java 계약은 쓰지 않는다. MediaMTX 설정과 녹화 Hook은 기존 송출 설정과 맞추고([RC-D015](decisions.md#1-확정-결정)), 경로별 녹화 중지가 송출·시청·인증·신호 Hook 설정에 영향을 주지 않게 한다([RC-D025](decisions.md#1-확정-결정) (6)). 녹화 Hook은 전용 비밀을, Control API는 기존 비밀을 쓴다([RC-D028](decisions.md#1-확정-결정)). 송출 연결과 트랙은 Control API로 직접 확인한다([RC-D032](decisions.md#1-확정-결정)) | 구현됨(RC-BE-03, 2장) |
| chat | 직접 쓰지 않는다. React가 시각 기준 채팅 조회와 타임라인을 조합한다([CH-D079](../chat/decisions.md#1-확정-결정)) | 시각 기준 조회 `from` 있음(RC-BE-09, [CH-D080](../chat/decisions.md#1-확정-결정)). 화면 조합은 없음(RC-FE-04) |

### 1.3 처리 흐름

```text
MediaMTX 녹화 파일 ─ Hook ─┐
방송 이벤트 ───────────────┼─→ DB 작업 상태 → 파일 마감 확인 → 병합·재생 검증·타임라인 → 업로드·확인 → 공개
주기 대사 ─────────────────┘                                  (단계마다 다시 실행해도 결과가 같다)
```

- 기준은 DB 작업 상태다. 이벤트·Hook·대사는 같은 처리를 시작하는 입구이고, 동시에 와도 한 번만 처리한다([RC-D009](decisions.md#1-확정-결정), [RC-D010](decisions.md#1-확정-결정)).
- 병합은 영상·음성 복사이고, Backend가 FFmpeg를 별도 프로세스로 실행한다. 동시 실행 수를 제한하고 중단 때 프로세스와 불완전한 결과를 정리한다([RC-D021](decisions.md#1-확정-결정), [RC-D022](decisions.md#1-확정-결정)).
- 완료 Hook과 파일의 존재는 정상 녹화의 증거가 아니다. 영상 패킷까지 확인한다([POC 4장](../testing/poc-recording.md#4-코덱과-녹화-트랙)).
- 한도 초과나 디스크 위험 때 DB의 중지 의도를 기준으로 녹화만 멈춘다([RC-D024](decisions.md#1-확정-결정), [RC-D025](decisions.md#1-확정-결정)). 의도 저장, Control API 호출, 결과 반영은 트랜잭션을 나눈다([RC-D026](decisions.md#1-확정-결정)).
- 검사는 기동 직후와 10초마다 한다. 방송당 누적값과 녹화 루트 파일시스템의 여유를 본다([RC-D030](decisions.md#1-확정-결정), [RC-D031](decisions.md#1-확정-결정)).
- 완료 Hook이 없는 파일은 간접 증거로 마감을 판정한다([RC-D033](decisions.md#1-확정-결정)).

```text
중지 의도·이유·마지막 포함 대상 파일의 경계(DB) → Control API로 녹화 중지 → 파일 마감 확인(마감 결과 기록)
     ↑ MediaMTX 재시작·API 실패·응답 유실이면 다시 적용      └→ 경계 뒤에 시작한 파일은 초과 파일: 마감 확인 뒤 삭제
실제 송출 종료 + 파일 마감 확인 → 중지 설정 제거(실패하면 대사)
```

- 파일 처리와 Storage 호출은 DB 트랜잭션 밖에서 한다([RC-D010](decisions.md#1-확정-결정)).
- 검증을 통과하지 못한 영상은 공개하지 않고 이유를 남긴다([RC-D006](decisions.md#1-확정-결정)).
- 삭제·만료의 공개 차단은 조회할 때 판정하고, 객체 삭제는 뒤에 재시도한다([RC-D012](decisions.md#1-확정-결정), [RC-D013](decisions.md#1-확정-결정)).

### 1.4 REST API(원안)

원문 4.1의 경로다. 응답·오류 코드·소유자용 조회 경로는 RC-BE-07([RC-U10](decisions.md#2-미결))과 RC-BE-08에서 정한다.

| Method | 경로 | 기능 | 권한 |
| --- | --- | --- | --- |
| GET | `/api/v1/recordings` | 다시보기 목록 | 공개 |
| GET | `/api/v1/recordings/{id}` | 다시보기 상세 | 공개 |
| GET | `/api/v1/broadcasts/{id}/recordings` | 방송별 다시보기 | 공개 |
| GET | `/api/v1/recordings/{id}/playback` | 서명 URL. 타임라인을 여기에 담을지는 RC-BE-07에서 정한다 | 공개 |
| DELETE | `/api/v1/recordings/{id}` | 다시보기 삭제 | 소유자 |

### 1.5 데이터 모델 요구

RC-BE-03이 만드는 녹화·구간의 규칙은 [RC-D026](decisions.md#1-확정-결정)·[RC-D027](decisions.md#1-확정-결정)·[RC-D034](decisions.md#1-확정-결정)다. 테이블은 5장이다. 원안은 원문 3장이다.

- 녹화: 방송마다 최대 하나이고 DB 차원에서도 중복 생성을 막는다(`broadcast_id` UNIQUE, 삭제된 녹화 포함, [RC-D003](decisions.md#1-확정-결정), [RC-D027](decisions.md#1-확정-결정)), 소유자 ID, 신규 허용 여부([RC-D026](decisions.md#1-확정-결정)), 작업 상태와 시도 횟수·이유, 최종 객체 위치·길이·크기, 방송 종료 시각 기준 만료 판정에 필요한 값, 누적 녹화 시간과 원본 크기([RC-D024](decisions.md#1-확정-결정)), 녹화 중지 의도와 마감 결과, 중지 이유, 마지막 포함 대상 파일의 경계(미요청·없음·미확정·확정을 구분)([RC-D025](decisions.md#1-확정-결정), [RC-D034](decisions.md#1-확정-결정)).
- 구간: 녹화 안에서 순서(파일 이름의 마이크로초 시작 시각)가 유일하고 같은 파일(정규화한 상대 경로)을 두 번 등록하지 않는다([RC-D027](decisions.md#1-확정-결정)). 길이는 추정값과 확정값을 구분한다([RC-D033](decisions.md#1-확정-결정)). 송출 세션 ID는 필수가 아니다([RC-D003](decisions.md#1-확정-결정)).
- 타임라인: 영상 위치와 실제 시각(UTC)의 대응. 구간 시작 시각은 파일 이름에서 읽어 ms로 저장한다([RC-D023](decisions.md#1-확정-결정)). 구간의 영상 위치는 완료 Hook의 길이가 아니라 병합에 쓰는 것과 같은 파일 길이로 누적한다. 부동소수점으로 더하면 경계의 첫 프레임이 앞 구간으로 넘어갈 수 있다(근거: [POC 6장](../testing/poc-recording.md#6-타임라인)).
- 다른 모듈 테이블로 가는 FK는 두지 않는다.

## 2. As-Is

2026-12-28 저장소 기준. 녹화 수집(RC-BE-03)까지 있다. 파일을 모으고 멈추는 데까지이고, 병합·업로드·공개·조회·대사는 없다. 녹화 기술 POC([poc/recording](../../poc/recording/))는 실험 전용이라 제품 코드·설정과 이어지지 않는다.

### 2.1 구성

| 위치 | 하는 일 |
| --- | --- |
| [mediamtx.yml](../../infrastructure/mediamtx/mediamtx.yml) `pathDefaults` | 모든 방송 자동 녹화(fMP4, 1시간 구간, 1초 조각, 자동 삭제 끔), 구간 생성·완료 Hook |
| [record-signal.sh](../../infrastructure/mediamtx/record-signal.sh) | Hook을 Backend로 전송. 연결 실패와 5xx만 최대 10회 재전송 |
| `in.RecordingHookController` | `POST /internal/recording/mediamtx/segments`(폼: `event=create\|complete`, `path`, `segmentPath`, `duration`). 204 처리함, 400 형식 오류·루트 밖 파일, 404 방송 없음, 503 다시 보내기(방송이 아직 READY, 파일 미확인). API 문서에서 숨긴다 |
| `in.RecordingHookSecurityConfig` | 위 경로의 `POST`만 맡는 전용 보안 체인. Basic 사용자 `mediamtx-recording`과 녹화 전용 비밀 |
| `in.RecordingInspectionRunner` | 전용 스레드 하나에서 기동 직후와 10초마다 검사. 방송 이벤트와 새 파일 Hook은 검사를 앞당기기만 하고 대기는 하나로 합친다 |
| `app.RecordingIngestService` | Hook 처리: 파일 확인, 녹화·구간 등록, 신규 허용 판정, 마감 |
| `app.RecordingInspectionService` | 주기 검사: 놓친 파일 등록, 한도·디스크·코덱 판정, 중지 적용, 간접 마감, 초과 파일 삭제, 중지 설정 제거 |
| `app.MediaClock` | Control API 응답의 `Date`로 MediaMTX와 Backend의 시계 차이를 재고, 파일이 신규 제한보다 먼저 시작했는지 가린다 |
| `app.RecordingDiskMonitor` | 디스크 여유 판정과, 신규 제한마다 모은 기존 파일 목록 |
| `app.CodecWatch` | 미지원 코덱 연결이 쓰는 파일을 크기 변화로 확인 |
| `app.RecordingStore` | 상태를 바꾸는 짧은 트랜잭션. 매번 녹화 행을 잠그고 현재 상태를 다시 본다 |
| `out.LocalRecordingFiles`, `out.MediaMtxRecordingClient` | 녹화 루트의 파일, MediaMTX Control API |

### 2.2 동작 기준(구현하면서 정한 세부)

- **중지 설정**: 그 방송 경로의 설정을 Control API `add`로 더한다(`record: false`). `replace`는 이미 있는 설정을 통째로 덮고, 녹화 외의 값이 바뀌면 송출이 끊겨 쓰지 않는다. `add`는 이미 있으면 거부된다. 지울 때는 `pathDefaults`와 `name`·`record`만 다른 설정만 우리 것으로 보고, 다르면 덮거나 지우지 않는다. 그래서 공통 값은 `pathDefaults`에만 둔다. `live/<경로 식별자>` 이름의 설정은 Recording이 관리한다고 전제하며 운영자가 직접 만들지 않는다.
- **외부 호출의 상한**: Control API는 연결 1초·응답 2초이고, 한 검사에서 10초를 넘기거나 통신이 3회 연속 실패하면 나머지 방송은 다음 검사로 미룬다. 중지 의도는 모든 방송에 대해 먼저 저장한다. 방송 하나의 예외는 그 방송에서 끝난다.
- **디스크 조회 횟수**는 10초 주기 검사에서만 센다. 이벤트로 앞당긴 검사는 세지 않는다. 기동 직후 주기 검사보다 먼저 온 Hook은 그 자리에서 한 번 잰다.
- **폴더 조회 실패**: 녹화를 만들 때 방송 폴더를 읽지 못하면 앞선 파일이 있는지 알 수 없다. 디스크 제한 중이고 알려진 파일이 제한 전에 시작했음이 분명하지 않으면, 녹화는 멈추되 경계를 미확정으로 두고 경계 미확정을 본 지 60초(단조 시계, 재시작하면 다시 센다)가 지난 뒤 폴더가 비어 있음을 확인했을 때만 `UNAVAILABLE`로 바꾼다. 중지 전에 등록되지 않은 파일이 하나라도 있으면 시각이 더 일러도 경계 미확정을 유지한다.
- **기존 파일 목록**: 신규 제한이 60초 이어지면 녹화 폴더 전체의 파일 이름을 한 번 모은다. MediaMTX는 첫 조각을 닫을 때 파일을 만들어서, 제한 전에 시작한 녹화의 파일이 보통 1초, 송출이 멈춰 있으면 연결이 끊길 때(실측 약 31초)까지 늦게 생기기 때문이다. 폴더를 하나라도 읽지 못하면 목록으로 쓰지 않고 다음 검사에 다시 읽는다. 목록이 없는 동안(보통 제한 시작 뒤 약 60~70초) 새로 등록되는 녹화는 멈추되 경계 미확정이다([RC-D035](decisions.md#1-확정-결정) (8)). 목록은 메모리에만 두고 잠금과 트랜잭션 밖에서 읽는다.
- **시계**: 경계와 순서는 MediaMTX 시계로 만든 값끼리만 비교한다. 신규 제한보다 먼저 시작했는지만 Backend 시점과 견주고, 이때는 `MediaClock`이 잰 차이의 범위로 판정한다([RC-D035](decisions.md#1-확정-결정)). 검사마다 Control API 응답으로 재고 응답이 없었으면 한 번 조회한다. 왕복 1초를 넘은 응답은 버리고, 30초 넘게 재지 못했거나 앞뒤 범위가 겹치지 않으면 처음부터 다시 잰다. 이때 이전 시계가 찍었을 수 있는 시각의 파일은 판정하지 않는다. 범위가 1초 남짓이라 제한 시작 앞뒤 약 1~2초에 시작한 녹화는 가리지 못한다. 경계 미확정은 중지 저장 전에 등록된 구간보다 뒤의 파일이 폴더에 하나도 없을 때만 확정하고, 있으면 미확정으로 두고 지우지 않는다([RC-D034](decisions.md#1-확정-결정) (6)).
- **미지원 코덱**: 같은 연결을 두 번 조회해 같을 때만 중지하기로 저장한다. 경계는 미확정으로 시작한다. 그 연결이 쓰는 파일을 확인하려고 보통 20초, 검사가 밀리지 않으면 최대 약 30초 동안 중지 적용을 미루고 크기를 본다. 5초 이상의 간격으로 연달아 두 번 커진 파일이 하나뿐이고 나머지가 모두 그 연결의 `availableTime`보다 앞서면 그 파일만 뺀다. 닫을 때 마지막 조각을 쓰거나 헤더를 고칠 수 있어 한 번 커진 것이나 수정 시각의 변화는 증거로 쓰지 않는다. 연결이 바뀌거나, 디스크가 진행 중 중지 기준에 닿거나, 재시작하면 확인을 그만두고 경계 미확정으로 멈춘다([RC-D035](decisions.md#1-확정-결정) (9)). 파일이 없으면 같은 연결이 20초 이어진 뒤 녹화 불가로 확정한다. 음성만 있는 송출과 모르는 코덱 이름은 미확정이다.
- **누적 시간 추정**: 쓰는 중인 파일은 수정 시각에서 시작 시각을 뺀다([RC-D033](decisions.md#1-확정-결정) (4)). 송출이 예고 없이 끊기면 MediaMTX가 끊김을 알아챌 때 마지막 조각을 써서, 완료 Hook이 오기 전의 추정값이 그만큼 길 수 있다([streaming 실측](../streaming/regression-log.md)에서 강제 종료 뒤 31초). 한도 바로 앞에서 이 일이 겹치면 그만큼 **일찍** 멈춘다. 정상 상황에서 한도를 **넘겨** 더 녹화해도 되는 30초([RC-D031](decisions.md#1-확정-결정) (2))와는 다른 값이다. 앞의 것은 끊긴 송출의 길이를 길게 어림한 오차이고, 뒤의 것은 검사 주기와 중지 적용에 걸리는 시간의 허용치다.
- **비밀**: 녹화 Hook 비밀은 Streaming Hook 비밀뿐 아니라 Control API 비밀과도 달라야 기동한다.

### 2.3 한계

- 재시작하면 이전의 신규 제한 시각과 시계 차이를 모른다. 신규 제한 중에 재시작했고 등록되지 않은 녹화가 남아 있으면, 실제로는 기존 녹화여도 경계 미확정으로 멈춘다. 파일은 남는다.
- `RECORDING_ROOT`가 비면 신규 녹화는 멈추고 진행 중 녹화는 5분 뒤 멈춘다. 그러나 MediaMTX와 **다른 폴더**를 가리키면 디스크 보호가 엉뚱한 파일시스템을 보고 녹화도 등록되지 않는다. 로그 "녹화 Hook이 알린 파일을 확인하지 못했다"로만 알 수 있다.
- 시작 이벤트와 Hook을 모두 놓친 채 재시작한 방송, 등록된 파일이 사라진 방송, 방송을 찾을 수 없는 파일은 RC-BE-06 대사의 몫이다.
- 신규 제한 중에 폴더를 읽지 못했거나 시작 시각을 가리지 못한 녹화는, 파일이 하나라도 있으면 경계 미확정으로 남는다. RC-BE-06이 판정한다.
- 두 측정 사이(약 10초)에 바뀌었다가 되돌아온 시계와, Backend가 꺼진 사이에 바뀐 시계는 알아채지 못한다. 그래도 기존 파일 목록에 있는 파일은 지우지 않는다. 대신 제한 뒤 파일을 기존 녹화로 잘못 허용할 수는 있다.
- 한도나 디스크로 진행 중 녹화를 멈추는 순간에 막 시작해 아직 파일이 없던 구간은 초과 파일이 된다. 잃는 길이는 멈추기 직전의 약 1초다.
- 운영자가 방송 경로 설정을 직접 만든 경우: 다른 값이 하나라도 다르면 덮거나 지우지 않는다. `record: false`만 다르면 우리 설정과 구분하지 못한다. 송출 전부터 있었으면 녹화 파일이 생기지 않아 보통 건드리지 않지만(2026-12-28 실측), 녹화 중에 만들었거나 미지원 코덱처럼 파일 없이 중지를 기록하는 방송이면 종료 뒤 지운다.
- 송출 시작 때 MediaMTX가 첫 키프레임을 버리는 경우가 있어 첫 파일의 앞 최대 2초가 재생되지 않을 수 있다([regression-log.md](regression-log.md) 2026-12-27). 허용 기준은 [RC-U07](decisions.md#2-미결)이다.

### 2.4 후처리(RC-BE-04)가 지킬 기준

- 녹화 행을 잠그고 `ingest_finished_at`이 있을 때만 시작한다. 이 값은 방송이 끝나고(또는 삭제되고), 송출이 없음을 확인하고, 모든 구간이 마감되고, 폴더의 파일과 등록된 구간이 일치할 때 생긴다.
- 상태가 `RECORDING`인 동안에는 늦은 Hook이나 새 파일이 `ingest_finished_at`을 다시 비울 수 있다. 수집은 그 밖의 상태를 되돌리지 않는다.
- 병합 직전에 파일의 크기와 수정 시각이 구간에 저장한 값과 같은지 다시 확인한다. 수집을 끝낸 뒤에는 주기 검사가 그 파일을 보지 않는다.
- 포함 대상은 경계(`boundary_state`, `boundary_order`)까지의 구간이다. 초과 파일이 남아 있어도 병합에 넣지 않는다.

## 3. 공개 API

- 다른 모듈에 주는 계약(`app.api`)과 공개 REST API는 아직 없다.

## 4. 다른 모듈 의존

- global: JPA 공통 설정, `BaseTimeEntity`, `Clock`.
- broadcast `app.api`: `BroadcastQueryApi`(방송 매핑·상태), 방송 이벤트 5종.
- streaming: 코드 의존 없음. `application.yml`이 Streaming Hook 비밀(같은지 비교만)과 Control API 비밀·주소를 넘긴다.

## 5. 데이터 모델

원본은 [마이그레이션](../../backend/modules/recording/src/main/resources/db/migration/)이다.

| 테이블 | 내용 |
| --- | --- |
| `recordings` | 방송마다 최대 하나(`broadcast_id` UNIQUE). 상태(`RECORDING`·`UNAVAILABLE`), 신규 허용 여부(`admitted`), 중지 이유·요청·적용·설정 제거 시각과 요청 때의 누적값, 경계(`boundary_state`·`boundary_order`), 수집 완료 시각(`ingest_finished_at`) |
| `recording_segments` | 파일 하나가 한 행. 녹화 안에서 `start_order`(시작 시각, 마이크로초)가 유일하고 `relative_path`가 유일하다. 마감 시각과 근거(`HOOK`·`INDIRECT`), 길이와 출처, 크기·수정 시각, 초과 삭제 시각 |

- 다른 모듈 테이블로 가는 FK는 없다. 누적 녹화 시간과 크기는 따로 저장하지 않고 구간의 합으로 구한다.
