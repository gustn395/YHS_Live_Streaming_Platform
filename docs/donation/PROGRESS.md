# donation — PROGRESS

작업 상태(`DN-W##`), 차단 요소, 배포 전 확인만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 작업 상태

Issue 구성은 [DN-D001](decisions.md#1-확정-결정)(문서 1·BE 8·FE 4, 합계 13개, 아래 기존 작업 DN-W01과 뒤에 추가한 테스트 수정 DN-W10 제외)다. "선행"은 그 Issue를 Merge하기 전에
main에 있어야 하는 작업이다. 구현 Issue(DN-W02~DN-W09, DN-FE-01~04)는 모두 Refactoring RF-09 뒤에 시작한다(2장). 합격 기준은
[test-spec.md](test-spec.md)의 DN-T(FE 화면은 [FE donation test-spec](../frontend/donation/test-spec.md)의 FE-T)이고, 각 작업의 미결은
[decisions.md](decisions.md) 2장의 결정 시점을 따른다. "원안"은 [source-plan.md](source-plan.md) 원문 1의 11장 표 순서 번호다(참고용, 확정 구성이 우선).

### Backend·문서

| ID | 별칭 | 원안 | 작업 | 선행 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| DN-W00 | DN-DOC-01 | — | 초기 기획·결정 문서화 | CM-FE-03 병합 | 원문 보관·정정표·대조표, DN-D001~D016·DN-U01~U09·[G-D024](../policy.md#3-공통-결정-이력), DON-01~20·D-01~D-12·10장 완료 기준 DN-T·FE-T 추적, 13개 계획, FE 최소 문서([FE-D197](../frontend/decisions.md#1-확정-결정)), 정합성 검증. 코드·빌드 변경 없음 | #213 | 완료(PR #214) |
| DN-W02 | DN-BE-01 | D-01 | Toss 클라이언트: 승인·조회(`paymentKey`), 고정 Idempotency-Key, 타임아웃, 결과 분류(성공·명확한 실패·불확실) | DN-W00, RF-09 | 대역으로 분류 테스트 통과, 실제 테스트 키 실측 기록([DN-D002](decisions.md#1-확정-결정), [DN-D016](decisions.md#1-확정-결정)). 결정: DN-U01 → [DN-D017](decisions.md#1-확정-결정)~[DN-D019](decisions.md#1-확정-결정), [DN-D025](decisions.md#1-확정-결정) | #240 | 완료(PR #243) |
| DN-W03 | DN-BE-02 | D-02, D-04 | 주문 스키마·생성·조회·결제 포기(CANCELED), 자격·금액 검증 | DN-W00, RF-09 | 생성·거부 규칙과 상태 전이 테스트, 멱등성·요청 제한·만료 테스트, API 계약 일치([DN-D003](decisions.md#1-확정-결정)~[DN-D005](decisions.md#1-확정-결정)). 결정: DN-U02 → [DN-D020](decisions.md#1-확정-결정)~[DN-D024](decisions.md#1-확정-결정) | #242 | 완료(PR #244) |
| DN-W04 | DN-BE-03 | D-03, D-06, D-07, D-10 | donations·Outbox 스키마, 승인(선점 → Toss → 확정), 공통 후원 확정 로직, 이벤트 페이로드 계약 | DN-W02, DN-W03 | 동시·중복 승인이 1건만 확정, 확정과 Outbox가 원자적, 금액 변조 거부. 승인 선점 때 `expiresAt`으로 만료 검사([DN-D006](decisions.md#1-확정-결정), [DN-D013](decisions.md#1-확정-결정) (3), [DN-D020](decisions.md#1-확정-결정) (4)). 결정: DN-U03 → [DN-D026](decisions.md#1-확정-결정)~[DN-D030](decisions.md#1-확정-결정) | #245 | 완료(PR #247) |
| DN-W05 | DN-BE-04 | D-08 | 대사 스케줄러: 만료, 고착 → UNKNOWN, 저장된 `paymentKey` 조회로 확정(공통 확정 로직 재사용), 전액 취소 → REFUNDED, 부분 취소 정책 확정 | DN-W04 | 승인 후 DB 실패·타임아웃·재시작에서 중복 확정 없이 복구, 부분 취소 오판정 없음([DN-D008](decisions.md#1-확정-결정), [DN-D010](decisions.md#1-확정-결정)). 결정: DN-U04·DN-U05 → [DN-D031](decisions.md#1-확정-결정)~[DN-D041](decisions.md#1-확정-결정) | #249 | 완료(PR #251) |
| DN-W06 | DN-BE-05 | D-10, D-11 | 소비 포트(`donation.app.api`), Outbox 전달기(백오프·24시간 기한·SENT·FAILED), 모듈 경계 검사 규칙 | DN-W04 | 소비자 대역으로 SENT 정의·재전달("이미 있음") 처리·기한·영구 거부 검증(실제 채팅 메시지 1건은 CH-W13·DN-FE-04, DN-T027. [DN-D011](decisions.md#1-확정-결정)~[DN-D014](decisions.md#1-확정-결정)). 병합하면 chat CH-W13(CH-BE-12) 차단 해제. 결정: DN-U06 → [DN-D042](decisions.md#1-확정-결정)~[DN-D047](decisions.md#1-확정-결정) | #253 | 완료(PR #255) |
| DN-W07 | DN-BE-06 | D-09 | 방송별 후원 목록·합계 공개 API | DN-W04 | 원본 거래와 일치, REFUNDED·부분 취소·삭제 방송 제외, 계약 일치([DN-D015](decisions.md#1-확정-결정), [DN-D007](decisions.md#1-확정-결정)), OpenAPI 스냅샷·FE 생성 타입 갱신, 조회 실행 계획 기록. #253(DN-BE-05)을 먼저 병합한다(마이그레이션 버전 순서). 결정: DN-U07 → [DN-D048](decisions.md#1-확정-결정)~[DN-D053](decisions.md#1-확정-결정), 리뷰 대응 [DN-D059](decisions.md#1-확정-결정) | #254 | 완료(PR #258) |
| DN-W08 | DN-BE-07 | — | Webhook: 전용 보안 체인, 저장된 `paymentKey` 재조회 트리거로 대사 로직 재사용 | DN-W05 | 위조·중복 Webhook이 PG 조회 결과대로만 반영, 다른 경로의 보안 영향 없음([DN-D009](decisions.md#1-확정-결정)), 조회가 중단된 주문은 PG를 조회하지 않음([DN-D041](decisions.md#1-확정-결정) (4)). 결정: DN-U08 → [DN-D054](decisions.md#1-확정-결정)~[DN-D058](decisions.md#1-확정-결정), [DN-D060](decisions.md#1-확정-결정), [DN-D061](decisions.md#1-확정-결정) | #256 | 완료(PR #259) |
| DN-W09 | DN-BE-08 | D-12 | BE 통합 검증: 승인·대사·Webhook 경합, 재시작 복구, 보안, Swagger 일치 | DN-W05~DN-W08 | 교차 시나리오 통과(DN-T071·DN-T072 포함), 롤백·재배포 절차 실행(DN-T073), regression-log 기록. 결정: [DN-D062](decisions.md#1-확정-결정)~[DN-D065](decisions.md#1-확정-결정) | #262 | 완료(PR #267) |
| DN-W10 | DN-BE-09 | — | 조회 예약 동시 처리 한도 테스트(`DonationLookupRequestServiceTest`)의 경쟁 상태 수정. 운영 코드 변경 없음 | DN-W08 | 같은 조건으로 4,200건 이상 반복해 실패 0, DN-T069 검증 유지, regression-log 기록 | #273 | 완료(PR #275) |

기존 작업(broadcast 계획에서 넘어온 행, [broadcast PROGRESS](../broadcast/PROGRESS.md)):

| ID | 작업 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- |
| DN-W01 | 방송 연계: 중단 중 신규 후원 주문 차단, 방송 상세의 후원 영역 | 신규 주문 생성 때 broadcast 공개 상태 조회로 판정하고 이벤트 지연·유실과 관계없는 경쟁 정책을 둠([BC-D015](../broadcast/decisions.md#1-확정-결정)), 방송 삭제와 관계없이 후원 거래 데이터 보존([broadcast 원문](../broadcast/source-plan.md) B-05), 상세 후원 영역 연결([BC-D013](../broadcast/decisions.md#1-확정-결정)) | — | 대체(→DN-W03·DN-W07·DN-FE-03, [DN-D004](decisions.md#1-확정-결정)·[DN-D007](decisions.md#1-확정-결정)) |

### Frontend (React)

React 작업은 착수 때 frontend [PROGRESS](../frontend/PROGRESS.md)에 `FE-W##`을 받는다([FE-D091](../frontend/decisions.md#1-확정-결정) (2)). 상태 원본은
[FE donation PROGRESS](../frontend/donation/PROGRESS.md)이고, 이 표는 계획(선행·완료 기준)과 FE-W 링크만 둔다. FE 문서 위치는 [FE-D197](../frontend/decisions.md#1-확정-결정).

| 별칭 | 원안 | 작업 | 선행 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- | --- | --- |
| DN-FE-01 | D-05 | 후원 폼·주문 생성, 결제위젯 V2 결제 요청, 사용자의 결제 포기 보고 | DN-W03, RF-09 | 위젯 대역으로 주문 → 결제 요청 → 결제 포기 보고 흐름 테스트 통과. 후원 시도마다 `clientRequestId`를 만들고 재요청에는 같은 키 유지([DN-D023](decisions.md#1-확정-결정)). 결정: DN-U09 → [FE-D206~FE-D214](../frontend/donation/decisions.md#1-확정-결정) | #246 | 완료(PR #248, [FE-W36](../frontend/donation/PROGRESS.md#1-작업-상태)) |
| DN-FE-02 | — | 승인 결과 화면: 승인 호출, 완료·처리 중·실패 표시, 재진입 안전 | DN-W04, DN-W05, DN-FE-01 | 중복 진입에도 결과가 일관되고, 처리 중 → 최종 상태 전환 확인. 202를 받으면 새 주문·승인 재호출 없이 기존 주문을 조회([DN-D026](decisions.md#1-확정-결정) (6)). 결정: DN-U09 → [FE-D215~FE-D222](../frontend/donation/decisions.md#1-확정-결정) | #250 | 완료(PR #252, [FE-W37](../frontend/donation/PROGRESS.md#1-작업-상태)) |
| DN-FE-03 | D-09 | 방송 상세 후원 내역·합계 표시, 승인 뒤 갱신 | DN-W07, DN-FE-02 | 목록·합계·빈 상태·삭제 방송 처리 테스트 통과. 목록은 커서로 이어서 조회한다(`nextCursor`를 해석하지 않고 돌려보내고 `hasNext`로 끝을 판단, 전체 수는 합계 API의 건수, [DN-D048](decisions.md#1-확정-결정)~[DN-D050](decisions.md#1-확정-결정)). 합계가 503 `DONATION_SUMMARY_BUSY`여도 목록은 유지하고 0원·0건으로 보이지 않는다([DN-D059](decisions.md#1-확정-결정), [FE-T117](../frontend/donation/test-spec.md#1-요구사항과-합격-기준)). 방송 상세 후원 영역 연결([BC-D013](../broadcast/decisions.md#1-확정-결정), DN-W01 대체 몫). 결정: DN-U09 → [FE-D225~FE-D230](../frontend/donation/decisions.md#1-확정-결정) | #260 | 완료(PR #264, [FE-W38](../frontend/donation/PROGRESS.md#1-작업-상태)) |
| DN-FE-04 | D-12 | 통합 E2E(위젯 대역): 주문 → 승인 → 내역·합계 → 채팅 후원 메시지, 실제 Toss·실기기 수동 회귀(실패 화면의 "이어서 결제하기" 포함, [FE-T118](../frontend/donation/test-spec.md#1-요구사항과-합격-기준)) | DN-W09, DN-FE-01~03, CH-W13(CH-BE-12), CH-FE-06. 실제 결제 연동 검증 전에 결제위젯의 가상계좌 제외 방법 확인(Issue #250 1라운드) | E2E 통과, 수동 회귀 기록([DN-D016](decisions.md#1-확정-결정)), Donation 완료 판정 | #269 | 완료(PR #271, [FE-W40](../frontend/donation/PROGRESS.md#1-작업-상태)) |

## 2. 차단 요소

- 구현 Issue는 Refactoring RF-01~RF-09가 끝난 뒤 시작한다([DN-D001](decisions.md#1-확정-결정) (4)). RF-W09 완료로 충족했다(2026-12-24). RF 계획과 상태는 [refactoring PROGRESS](../refactoring/PROGRESS.md)다.
- Chat 쪽 선행: DN-W06(DN-BE-05) → chat CH-W13(CH-BE-12) → CH-FE-06 → DN-FE-04. Chat 구현은 Chat Issue가 맡는다([chat PROGRESS](../chat/PROGRESS.md) 2장).
- 완료 판정([DN-D066](decisions.md#1-확정-결정)): 2026-12-26에 E2E-24·Full E2E(로컬)와 수동 회귀가 통과해 조건을 채웠고, PR #271 병합으로 **Donation 모듈을 완료로 표시한다**. DN-T067과 DN-T032의 남은 범위는 미검증이다.
- 결제위젯의 가상계좌: 제외 방법과 한계는 [DN-D067](decisions.md#1-확정-결정)이다. DN-FE-04 수동 회귀의 결제위젯에는 보이지 않았다.
- 운영 개선 후보(차단 요소 아님): 존재하지 않는 `paymentKey`를 낸 주문은 404여도 계속 다시 조회한다(첫 24시간에 최대 12번, 그 뒤 하루 최대 1번, 기한 없음). 쌓이면 조회 비용이 늘어난다. 지금은 제한을 두지 않는다([DN-D041](decisions.md#1-확정-결정) (5)).
- 운영 개선 후보(차단 요소 아님): 후원 합계는 요청마다 그 방송의 후원을 모두 읽는다. 한 방송의 후원이 10만 건이면 같은 쿼리를 반복할 때 실행 계획이 바뀌어 더 느려진다(수치는 [regression-log](regression-log.md) 2장). 그런 방송이 생기고 합계 요청이 많아지면 다시 정한다([DN-D050](decisions.md#1-확정-결정) (4)). 동시 실행 한도도 그때 함께 정한다([DN-D059](decisions.md#1-확정-결정)).

## 3. 배포 전 확인

대사(`V20261225_1`)를 처음 넣거나, 그 전 버전(구버전)으로 되돌렸다가 다시 올릴 때 지킨다. 근거와 누락 기준은 [DN-D040](decisions.md#1-확정-결정)과 [DN-D041](decisions.md#1-확정-결정) (3)이다.

**처음 배포**

1. 외부 트래픽을 막고 구버전을 종료한다. 프로세스가 끝났고 구버전의 DB 연결이 남지 않았는지 확인한다(`pg_stat_activity`).
2. 신버전을 기동한다. 마이그레이션이 이미 있는 주문의 일정을 채운다. 구버전이 떠 있는 동안 신버전을 기동하지 않는다.
3. 아래 SQL ①이 0행인지 확인한 뒤 트래픽을 연다. 0행이 아니면 트래픽을 열지 않고, 구버전이 아직 쓰고 있는지부터 확인한 뒤 ② → ①을 실행해 0행을 확인한다.

**롤백**

1. 외부 트래픽을 막고 신버전을 종료한다. 처음 배포 1번과 같이 연결이 남지 않았는지 확인한 뒤 구버전을 기동한다.
2. 추가된 컬럼과 Flyway 이력은 지우지 않는다. 구버전이 도는 동안에는 대사가 돌지 않는다.
3. `70a48ea`는 `V20261227_1`까지 적용된 스키마에서 기동과 주문 처리를 확인했다([regression-log 3장](regression-log.md#3-구버전-롤백과-재배포dn-w09)). 그 뒤에 마이그레이션이 추가됐거나 다른 버전으로 되돌리면 롤백 전에 다시 확인한다.

**롤백 뒤 다시 배포**

1. 외부 트래픽을 막고 구버전을 종료한다. 연결이 남지 않았는지 확인한다.
2. 신버전을 기동하기 전에 SQL ① → ② → ①을 실행한다. 마이그레이션은 다시 돌지 않으므로 이 단계를 빠뜨리면 누락이 남는다.
3. 마지막 ①이 0행이면 신버전을 기동하고, ①이 여전히 0행인지 확인한 뒤 트래픽을 연다. 0행이 아니면 열지 않고 원인을 확인한다(예: `donations` 행이 없는 COMPLETED).

① 대상 조회(보정 뒤에는 0행이어야 한다)

```sql
SELECT o.order_id, o.status, o.unknown_since, o.next_lookup_at, o.lookup_count, d.completed_at
FROM donation_orders o LEFT JOIN donations d ON d.order_id = o.id
WHERE (o.status = 'UNKNOWN' AND o.unknown_since IS NULL)
   OR (o.status = 'COMPLETED' AND o.next_lookup_at IS NULL AND o.lookup_count = 0)
ORDER BY o.id;
```

② 보정(대상만 바꾸므로 다시 실행해도 결과가 같다)

```sql
BEGIN;
UPDATE donation_orders
SET unknown_since = updated_at, next_lookup_at = COALESCE(next_lookup_at, now())
WHERE status = 'UNKNOWN' AND unknown_since IS NULL;
UPDATE donation_orders o SET next_lookup_at = d.completed_at + interval '1 day'
FROM donations d
WHERE d.order_id = o.id AND o.status = 'COMPLETED' AND o.next_lookup_at IS NULL AND o.lookup_count = 0;
COMMIT;
```

- 기한(확정 뒤 30일)은 `completed_at`으로 계산하므로 늘어나지 않는다. 보정할 때 이미 기한이 지난 주문은 대사가 PG를 조회하지 않고 일정을 끝내며, 외부 취소를 직접 확인하라는 ERROR 로그를 남긴다([DN-D038](decisions.md#1-확정-결정) (3)).
- `unknown_since`는 있고 `next_lookup_at`만 NULL인 UNKNOWN은 의도적으로 조회를 멈춘 주문이라 조회·보정 대상이 아니다. `next_lookup_at`만 보고 채우지 않는다.
- 한계: DB를 직접 고쳐 `lookup_count`·`unknown_since`·`next_lookup_at`이 바뀐 행은 이 기준으로 구분할 수 없다.
