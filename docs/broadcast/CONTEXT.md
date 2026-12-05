# broadcast — CONTEXT

작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 모듈 역할

- 역할 원문: [backend/README.md 5장](../../backend/README.md#5-모듈과-패키지-규칙)의 `broadcast/` 항목과
  [modules/broadcast/build.gradle.kts](../../backend/modules/broadcast/build.gradle.kts) 주석(방송: 방송 생성·수정·조회, 방송 상태 관리).
- 기획안 원문: [source-plan.md](source-plan.md) 1장. 방송 메타데이터·소유자·방송 비즈니스 상태·재연결 마감·논리 삭제를 소유하고,
  실제 WebRTC 연결·송출 자격증명·채팅·댓글·후원·녹화 데이터는 소유하지 않는다.

## 2. 액터

| 액터 | 설명 |
| --- | --- |
| 방송자 | 로그인한 ACTIVE 회원. 자기 방송을 등록·수정·삭제하고(JSP 관리 화면), Streaming을 통해 시작·재연결·종료한다 |
| 시청자 | 비로그인 포함. React에서 공개 방송 목록·상세를 조회한다 |
| Streaming 모듈 | 실제 송출 확인·단절 감지 결과로 Broadcast 공개 계약에 상태 전환을 요청하고, 송출 허용 여부를 조회한다([BC-D008](decisions.md#1-확정-결정)·[BC-D011](decisions.md#1-확정-결정)) |
| 시스템(Scheduler) | 재연결 마감이 지난 방송을 자동 종료하고, 재시작 때 상태를 대사한다([BC-D007](decisions.md#1-확정-결정)) |
| 연계 모듈 | Chat·Comment·Donation·Recording. 방송 이벤트를 받고 공개 상태 조회 계약을 쓴다([BC-D015](decisions.md#1-확정-결정)) |

## 3. 유스케이스

| 유스케이스 | 액터 | 원문 | 화면·진입점 |
| --- | --- | --- | --- |
| 방송 생성 | 방송자 | B-01 | JSP 등록(REST POST도 제공) |
| 공개 목록·검색 | 시청자 | B-02 | React 목록 |
| 방송 상세 | 시청자 | B-03 | React 상세 |
| 내 방송 목록 | 방송자 | 4.1, B-11 | JSP 내 방송 |
| 방송 수정·삭제 | 방송자 | B-04, B-05 | JSP 수정·삭제(REST PATCH·DELETE도 제공) |
| 최초 시작 | Streaming(방송자 요청) | B-06 | Streaming API → Broadcast 계약 |
| 비정상 중단 | Streaming | B-07 | Streaming Hook → Broadcast 계약 |
| 재연결 | Streaming(방송자 요청) | B-08 | Streaming API → Broadcast 계약 |
| 명시적 종료 | Streaming(방송자 요청) | B-09 | Streaming API → Broadcast 계약 |
| 자동 종료·재시작 대사 | 시스템 | B-10 | Scheduler |

## 4. 모듈 용어

두 모듈 이상이 쓰는 용어(방송 상태·송출 세션·재연결 마감·송출 경로 식별자)는 [GLOSSARY](../GLOSSARY.md)에 둔다.

| 용어 | 뜻 |
| --- | --- |
| 논리 삭제 | 행을 지우지 않고 `deleted_at`을 기록하는 삭제. 공개 조회·내 방송 목록에서 제외한다 |
| 재연결 유예 | 비정상 중단 뒤 재연결을 허용하는 180초([BC-D010](decisions.md#1-확정-결정)) |
| 대사(reconciliation) | 재시작 등으로 놓친 송출 변화를, Streaming이 구현한 포트로 실제 활성 송출을 조회해 방송 상태와 맞추는 일([BC-D007](decisions.md#1-확정-결정)) |
| 송출 허용 여부 | 소유자 일치·회원 ACTIVE·방송 상태로 정하는, 송출 자격증명 발급·새 Publish 가능 여부([BC-D011](decisions.md#1-확정-결정)) |
| 사용한 세션 | 이 방송에서 LIVE 전이가 커밋돼 현재 세션이 된 적 있는 송출 세션. 재연결은 사용한 세션이 아닌 세션만 허용한다([BC-D059](decisions.md#1-확정-결정)) |
