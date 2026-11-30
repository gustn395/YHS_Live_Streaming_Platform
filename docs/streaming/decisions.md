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
| ST-U02 | MediaMTX Hook 수신 방식과 broadcast 계약 호출(송출 세션 ID 포함, Hook 순서 경쟁). LIVE 중 송출 불허(broadcast 송출 허용 조회)로 거부된 새 세션의 재시도와, 방송이 INTERRUPTED인데 다른 세션의 활성 송출이 있을 때 그 세션의 송출 확인 재요청으로 복구([broadcast module.md](../broadcast/module.md) 1장 송출 세션 판정) | 미결 | [BC-D008](../broadcast/decisions.md#1-확정-결정), [POC](../testing/poc-mediamtx-webrtc.md) 11장 8. 결정 시점: Streaming 설계 |
| ST-U03 | broadcast 대사 포트 구현(활성·비활성·조회 불가 구분, 장애·Timeout을 비활성으로 보지 않음)과, Streaming이 켜진 환경에서 필수 어댑터가 빠지는 문제의 방지(기동 검사 등) | 미결 | [BC-D007](../broadcast/decisions.md#1-확정-결정). 결정 시점: Streaming 설계 |
| ST-U04 | ENDED 커밋 뒤 처리: ENDED 방송의 신규 송출 거부, 실제 연결 종료 실패의 재시도·대사, ENDED 커밋 뒤 서버 장애에서의 복구, 재시작 대사에서 ENDED 방송의 활성 송출을 발견했을 때의 차단 | 미결 | [BC-D008](../broadcast/decisions.md#1-확정-결정). 결정 시점: Streaming 설계 |

## 3. 변경 이력

| 날짜 | 변경 | 근거 |
| --- | --- | --- |
| 2026-12-01 | ST-U01~ST-U04 기록 | broadcast 구현 계획 검토(BC-D007·D008·D011) |
| 2026-12-01 | ST-U02에 순서 역전 재시도·복구 범위 추가 | PR #52 CodeRabbit 리뷰 |
