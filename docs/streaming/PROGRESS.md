# streaming — PROGRESS

작업 상태(`ST-W##`)와 차단 요소만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 작업 상태

broadcast 계획에서 넘어온 작업이다. Issue 단위와 순서는 Streaming 계획 때 정한다.

| ID | 작업 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- |
| ST-W01 | 송출 자격증명·WHIP 인증 | 발급과 새 Publish마다 broadcast "송출 허용 여부" 확인, 정지·탈퇴 회원과 ENDED 방송의 신규 연결·재연결 거부([ST-U01](decisions.md#2-미결)) | — | 대기 |
| ST-W02 | 시작·재연결·종료 API와 MediaMTX Hook 연동 | 인증된 요청자 memberId·송출 세션 ID를 broadcast 계약으로 전달, 실제 Publish 확인 뒤에만 시작·재연결 요청, ENDED 커밋 뒤 실제 송출 종료([ST-U02](decisions.md#2-미결)) | — | 대기 |
| ST-W03 | broadcast 대사 포트 구현과 종료 실패 복구 | 3가지 결과 구분, 필수 어댑터 누락 방지, ENDED 방송의 활성 송출 차단·종료 실패 재시도([ST-U03](decisions.md#2-미결)·[ST-U04](decisions.md#2-미결)) | — | 대기 |
| ST-W04 | 실제 미디어 통합 검증·E2E | broadcast 원문 완료 기준 2(상태와 실제 미디어 일관), BRD-08~BRD-15를 실제 MediaMTX로 확인, [POC](../testing/poc-mediamtx-webrtc.md)-10 실제 단절, 실제 미디어 E2E([BC-D014](../broadcast/decisions.md#1-확정-결정)) | — | 대기 |
| ST-W05 | 방송 상세의 시청 영역 연결 | React 상세에 시청(WHEP) 영역 연결([BC-D013](../broadcast/decisions.md#1-확정-결정)) | — | 대기 |

## 2. 차단 요소

- ST-W01~W05는 broadcast 공개 계약(BC-W08)이 main에 들어간 뒤 시작한다([broadcast PROGRESS](../broadcast/PROGRESS.md)).
