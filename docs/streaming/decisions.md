# streaming — decisions

streaming 모듈 결정 이력·이유·미결의 원본이다. 현재 유효한 업무 규칙은 [policy.md](../policy.md)에 둔다.
작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 확정 결정

- 미정 (결정 전)

## 2. 미결

broadcast 계획에서 넘어온 미결이다. broadcast가 정한 계약(BC-D)은 다시 정하지 않고, Streaming 쪽 구현 방식만 정한다.

| ID | 미결 | 상태 | 출처·결정 시점 |
| --- | --- | --- | --- |
| ST-U01 | 송출 자격증명 발급·검증 방식(POC Q4: WHIP 인증, 후보 `authHTTPAddress`). 발급과 기존 자격증명을 쓴 새 Publish 시도마다 broadcast "송출 허용 여부"(소유자·회원 ACTIVE·방송 상태)를 확인해야 한다 | 미결 | [BC-D011](../broadcast/decisions.md#1-확정-결정). 결정 시점: Streaming 설계 |
| ST-U02 | MediaMTX Hook 수신 방식과 broadcast 계약 호출(송출 세션 ID 포함, Hook 순서 경쟁). LIVE 중 송출 불허(broadcast 송출 허용 조회)로 거부된 새 세션의 재시도와, 방송이 INTERRUPTED인데 다른 세션의 활성 송출이 있을 때 그 세션의 송출 확인 재요청으로 복구([broadcast module.md](../broadcast/module.md) 1장 송출 세션 판정). READY에서 중단은 전이 거부이고 INTERRUPTED에서 재연결 전 새 세션의 중단은 현재 세션이 아니라 오래된 Hook 무시이며, 둘 다 아무것도 기록하지 않으므로([BC-D054](../broadcast/decisions.md#1-확정-결정) (2)), 송출 확인보다 중단 Hook이 먼저 처리되면 늦은 송출 확인(최초 시작·재연결, [BC-D059](../broadcast/decisions.md#1-확정-결정))이 이미 끊긴 세션으로 LIVE를 만들 수 있는 순서 역전. 협의 대상: (1) 송출 확인 전이나 처리 중에 도착한 중단 신호의 유실 방지, (2) 송출 확인 전 실제 세션 활성 확인만으로는 확인과 전이 사이 경쟁이 남으므로 그 경쟁의 처리, (3) 송출 확인 응답 유실 뒤 재요청 결과(최신 상태에 따라 멱등 성공·전이 거부·방송 없음 등)별 후속 처리, (4) INTERRUPTED 송출 허용 조회가 허용이어도 재연결 송출 확인은 이 방송에서 쓴 세션이거나 마감이 지나면 전이 거부이므로([BC-D054](../broadcast/decisions.md#1-확정-결정) (1)·[BC-D055](../broadcast/decisions.md#1-확정-결정)·[BC-D059](../broadcast/decisions.md#1-확정-결정)), 송출 확인이 거부된 뒤 이미 활성화된 실제 송출의 정리 책임과 그 정리 대상 세션의 식별(거부된 송출 확인의 송출 세션 ID)·정리 전 검증 조건(broadcast 현재 세션 등 유효한 송출을 끊지 않음). (5) 전이 명령이 결과 값이 아닌 시스템 예외(예: 시계 역행으로 앞선 전이 시각보다 이른 입력 오류, [BC-D050](../broadcast/decisions.md#1-확정-결정))를 던졌을 때 신호를 버리지 않는 처리. 모든 시스템 예외가 미커밋을 뜻한다고 단정하지 않고, 커밋 여부가 불명확하면 최신 상태를 다시 확인한다. 영구 오류를 무조건 반복 재시도하지 않으며, 실패 분류·재시도 방식은 정하지 않았다. 해법은 Streaming 설계에서 정하며, BC-W10 대사([BC-D057](../broadcast/decisions.md#1-확정-결정))는 보완 복구 수단이고 이를 대체하지 않는다 | 미결 | [BC-D008](../broadcast/decisions.md#1-확정-결정), [POC](../testing/poc-mediamtx-webrtc.md) 11장 8. 결정 시점: Streaming 설계 |
| ST-U03 | broadcast 대사 포트 구현(활성·비활성·조회 불가 구분, 장애·Timeout을 비활성으로 보지 않음)과, Streaming이 켜진 환경에서 필수 어댑터가 빠지는 문제의 방지(기동 검사 등). 포트는 방송 ID·송출 세션 ID로 그 세션의 활성 여부를 돌려주는 계약이다([BC-D063](../broadcast/decisions.md#1-확정-결정)). 비활성 판정의 정확성과 조회 Timeout 세부를 함께 정한다([BC-D066](../broadcast/decisions.md#1-확정-결정) (5)) | 미결 | [BC-D007](../broadcast/decisions.md#1-확정-결정). 결정 시점: Streaming 설계 |
| ST-U04 | ENDED 커밋 뒤 처리: ENDED 방송의 신규 송출 거부, 실제 연결 종료 실패의 재시도·대사, ENDED 커밋 뒤 서버 장애에서의 복구, 재시작 대사에서 ENDED 방송의 활성 송출을 발견했을 때의 차단, 종료 응답 유실 뒤 재시도가 멱등 성공(이벤트 없음, [BC-D060](../broadcast/decisions.md#1-확정-결정))이면 그 결과만으로는 송출 차단 완료를 알 수 없으므로 그때도 차단을 확인·수행, ENDED 방송이 논리 삭제돼 broadcast 조회가 없음이 된 뒤에도 정리 대상 식별·복구가 가능해야 함(저장 방식은 Streaming 설계) | 미결 | [BC-D008](../broadcast/decisions.md#1-확정-결정). 결정 시점: Streaming 설계 |

## 3. 변경 이력

| 날짜 | 변경 | 근거 |
| --- | --- | --- |
| 2026-12-01 | ST-U01~ST-U04 기록 | broadcast 구현 계획 검토(BC-D007·D008·D011) |
| 2026-12-01 | ST-U02에 순서 역전 재시도·복구 범위 추가 | PR #52 CodeRabbit 리뷰 |
| 2026-12-05 | ST-U02에 READY 순서 역전(중단 먼저·늦은 송출 확인), 중단 신호 유실 방지, 확인과 전이 사이 경쟁, 응답 유실 뒤 재요청 결과별 후속 처리를 협의 대상으로 추가(해법 미정) | BC-BE-08(Issue #79) PR #81 CodeRabbit 리뷰 R2, S8 Q2=a |
| 2026-12-05 | ST-U02에 BC-W09 전 재연결 송출 수용 금지와 송출 확인 거부 뒤 활성 송출 정리 책임을 협의 대상으로 추가(해법 미정) | BC-BE-08(Issue #79) PR #81 CodeRabbit 4차 리뷰 R2, S8 Q2=a |
| 2026-12-05 | ST-U02 순서 역전에 INTERRUPTED 재연결 전 새 세션 중단(오래된 Hook 무시) 추가, (4)를 BC-W09 반영 뒤 기준(사용한 세션·마감 경과 거부)으로 수정. ST-U04에 종료 응답 유실 뒤 멱등 재시도의 송출 차단, 논리 삭제 뒤 정리 대상 식별·복구 요구 추가(해법·저장 방식 미정) | BC-BE-09(Issue #82) PR #82 CodeRabbit R3·R4 |
| 2026-12-05 | ST-U02에 (5) 전이 명령 시스템 예외 뒤 처리(미커밋 단정 금지·커밋 불명확 시 최신 상태 재확인·영구 오류 무조건 반복 금지, 실패 분류·재시도 방식 미정) 추가 | BC-BE-09(Issue #82) PR #82 CodeRabbit 2차 R2 |
| 2026-12-05 | ST-U03에 세션 단위 포트 계약(BC-D063)과 비활성 판정 정확성·조회 Timeout 세부 협의 추가(해법 미정) | BC-BE-10(Issue #86) Phase 2-5 승인 |
