# broadcast — PROGRESS

작업 상태(`BC-W##`)와 차단 요소만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 작업 상태

별칭 체계는 [BC-D002](decisions.md#1-확정-결정), 구성 근거는 [BC-D005](decisions.md#1-확정-결정)다. "선행"은 그 Issue를 Merge하기 전에
main에 있어야 하는 작업이다. API 계약(Spec)이 정해지면 Mock으로 먼저 개발을 시작할 수 있다. 합격 기준은 [test-spec.md](test-spec.md)의 BC-T다.

### Backend·문서

| ID | 별칭 | 우선 | 작업 | 선행 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| BC-W00 | BC-DOC-01 | P0 | 구현 계획·기획안 원문 문서화([BC-D017](decisions.md#1-확정-결정)) | — | 원문·보충 원문 보관, BC-D001~D017·BC-U01~U09, BC-T 추적, 다른 모듈 이관 기록, 정합성 검증 | #52 | 완료(PR #54) |
| BC-W01 | BC-BE-01 | P0 | 도메인·영속성 기반 | Member 완료 | Entity와 상태 Enum, 5개 전이·불변식(ENDED 재시작 거부), 180초 상수·Clock·정각 경계([BC-D010](decisions.md#1-확정-결정)), Flyway(`V<yyyymmdd>_<순번>`), Repository, 권장 인덱스 3개를 실행 계획으로 확인, `@Version`·도메인 조건 검사(조건부 UPDATE는 BC-W10, [BC-D021](decisions.md#1-확정-결정)), 식별자 이름·형식([BC-D018](decisions.md#1-확정-결정)), 결정 BC-D018~D023 반영, Gradle 의존 broadcast→global·member | #56 | 완료(PR #57) |
| BC-W02 | BC-BE-02 | P0 | 방송 생성·상세·내 방송 조회 | BC-W01 | REST 3개(POST, GET `{id}`, GET `/me`)·`ApiV1BroadcastSpec`, 입력 검증([BC-D024](decisions.md#1-확정-결정)), 상세·생성·내 방송 응답([BC-D025](decisions.md#1-확정-결정)·[BC-D026](decisions.md#1-확정-결정)·[BC-D027](decisions.md#1-확정-결정)), ownerId는 인증 정보로, 식별자 생성(공개 응답 제외, [BC-D006](decisions.md#1-확정-결정)), 공개 경로는 숫자 ID 상세만 등록, 닉네임은 `MemberQueryApi`, 보안 테스트(비로그인 상세 허용, 비로그인 `/me`·생성 401) | #64 | 완료(PR #65) |
| BC-W03 | BC-BE-03 | P0 | 방송 수정·논리 삭제·소유권 | BC-W02 | PATCH·DELETE·Spec([BC-D028~BC-D030](decisions.md#1-확정-결정)), app 소유권 검증, [G-D019](../policy.md#3-공통-결정-이력) 기반 BroadcastDeletedEvent, BC-T008~014의 담당 범위·BC-T041 검증. BC-W02 완료 표시·BC-W12 이월 기록 포함, BC-W12 구현 제외 | #68 | 완료(PR #70) |
| BC-W04 | BC-BE-04 | P0 | 공개 목록·검색·페이징 | BC-W02 | LIVE·INTERRUPTED만 노출·LIVE 우선 정렬·INTERRUPTED 표시·삭제 방송 제외([BC-D031](decisions.md#1-확정-결정)), 제목 검색([BC-D032](decisions.md#1-확정-결정)), 페이징(크기 100 이하)·닉네임 일괄 조회([BC-D033](decisions.md#1-확정-결정)), 성능 확인(JPA, MyBatis 없음, [BC-D034](decisions.md#1-확정-결정)), 비로그인 목록 허용 테스트 | #69 | 완료(PR #72) |
| BC-W05 | BC-BE-05 | P1 | JSP 실행·인증 공통 기반 | Member 완료 | [BC-D004](decisions.md#1-확정-결정) 범위 전체와 [BC-U02](decisions.md#2-미결) 결정, 재사용할 레이아웃·오류 페이지로 실제 렌더링 검증, REST 미인증 401 JSON 유지·Member·React 인증 회귀 | #71 | 완료(PR #74) |
| BC-W06 | BC-BE-06 | P1 | JSP 방송 등록·내 방송 목록(Controller·View) | BC-W02, BC-W05 | `/manage/broadcasts`(GET·POST)·`/new`, 인증·인가·CSRF·PRG, 제출 중 중복 클릭 방지([BC-D012](decisions.md#1-확정-결정)), 현재 상태 표시, 실제 렌더링 테스트, React에서 JSP로 들어가는 링크. 세부 [BC-D038~BC-D041](decisions.md#1-확정-결정)·[FE-D099](../frontend/decisions.md#1-확정-결정), BC-T029·T047·T048, BC-W05 이월(폼 안 CSRF 필드·사용자 입력 이스케이프 검증) | #75 | 완료(PR #77) |
| BC-W07 | BC-BE-07 | P1 | JSP 방송 수정·삭제(Controller·View) | BC-W03, BC-W06, BC-W13 | `/manage/broadcasts/{id}/edit`(GET·POST)·`/delete`, 타인 거부, 상태별 삭제 제한 안내, CSRF·PRG, 실제 렌더링 테스트. 세부 [BC-D042~BC-D044](decisions.md#1-확정-결정), BC-T030·T050·T051. BC-W13 검증 뒤 구현 | #78 | 완료(PR #80) |
| BC-W08 | BC-BE-08 | P1 | Streaming 연계 계약·최초 시작·비정상 중단 | BC-W01, BC-W03 | 공개 패키지 `broadcast.app.api`(전이 명령, 상태·소유·송출 허용 조회, [BC-D011](decisions.md#1-확정-결정)·[BC-D015](decisions.md#1-확정-결정)), 대사 포트(3가지 결과, 구현체 없어도 기동, [BC-D007](decisions.md#1-확정-결정)), 요청자 소유권 판정([BC-D008](decisions.md#1-확정-결정)), 회원 ACTIVE 확인, LIVE 중 송출 불허(순서 역전 예방), 송출 세션 ID로 오래된 Hook 무시, READY→LIVE·LIVE→INTERRUPTED(마감 저장), Started·Interrupted 이벤트, 낙관적 잠금(`@Version`, 조건부 UPDATE 없음 [BC-D052](decisions.md#1-확정-결정))으로 중복 전이·이벤트 없음과 동시성 테스트, ArchUnit 규칙([G-D015](../policy.md#3-공통-결정-이력)), 테스트 대역. 세부 [BC-D050~BC-D058](decisions.md#1-확정-결정), BC-T060~T065 | #79 | 완료(PR #81) |
| BC-W09 | BC-BE-09 | P1 | 180초 재연결·명시적 종료 | BC-W08 | INTERRUPTED→LIVE(재인증 3요건·`now < deadline`·쓴 적 없는 새 세션, 이전 세션 재사용 거부·판정 [BC-D059](decisions.md#1-확정-결정), [BC-D009](decisions.md#1-확정-결정)·[BC-D010](decisions.md#1-확정-결정)), LIVE·INTERRUPTED→ENDED(소유자, ENDED 먼저 커밋), 중복 종료는 이벤트 없이 성공, ENDED 이후 Hook 무시, 종료와 중단 Hook 경합, 종료 로직 하나로 공유, Resumed·Ended 이벤트, 경계값·동시성 테스트. 세부 [BC-D059~BC-D061](decisions.md#1-확정-결정), BC-T066·T067 | #82 | 완료(PR #84) |
| BC-W10 | BC-BE-10 | P1 | 자동 종료 Scheduler·재시작 상태 대사 | BC-W09 | 5초 주기 자동 종료(저장된 마감 기준, 방송별 트랜잭션에서 BC-W09 종료 로직 재사용, 종료 시각 = 마감, 조건부 UPDATE 미도입과 version·updated_at 검토 기록 [BC-D021](decisions.md#1-확정-결정)·[BC-D062](decisions.md#1-확정-결정)), 기동 뒤 1회 LIVE 대사(세션 단위 포트, 같은 세션의 LIVE만 INTERRUPTED, 조회 불가는 상태 유지·재처리, 구현체 없으면 WARN·건너뜀, [BC-U08](decisions.md#2-미결)→[BC-D063](decisions.md#1-확정-결정)), 실행 구조·모듈 설정으로 끄기([BC-D064](decisions.md#1-확정-결정), [G-D016](../policy.md#3-공통-결정-이력)), 실패 격리·백오프·포기와 커밋 불명확 시 최신 상태 재확인([BC-D065](decisions.md#1-확정-결정), PR #82 CodeRabbit 2차), 한 주기 상한·제외 조회([BC-D066](decisions.md#1-확정-결정)), 만료와 재연결 기본 경쟁 테스트. BC-T023~T025·T065·T068·T069 | #86 | 완료(PR #89) |
| BC-W11 | BC-BE-11 | P2 | 복합 경쟁·모듈 통합 검증 | BC-W01~W10, BC-W12, BC-W13, BC-W14 | 만료·재연결·종료·Hook 복합 경쟁, 중복 이벤트 없음, Swagger 상태 Enum·응답·오류와 Spec 일치, 모듈 경계, 원문 완료 기준 1·3·4 확인, module.md As-Is·test-spec 집계 마무리 | #95 | 완료(PR #96) |
| BC-W12 | BC-BE-12 | P1 | 회원 탈퇴·정지와 방송 생성 경합 대응 | BC-W03 | 생성 트랜잭션에서 member 공개 계약으로 회원 행 공유 잠금 뒤 상태 판정·잠금 실패 처리([BC-D068](decisions.md#1-확정-결정)·[BC-D069](decisions.md#1-확정-결정)·[BC-D071](decisions.md#1-확정-결정), member [MB-D049](../member/decisions.md#1-확정-결정)), 실제 PostgreSQL 경쟁 검증 BC-T070~T074·MB-T133~T135, S10. 기존 방송 처리(BC-U05)는 범위 밖 | #90 | 완료(PR #92) |
| BC-W13 | BC-BE-13 | P1 | 관리 화면 렌더링 예외 오류 응답([BC-U11](decisions.md#2-미결) 결함 수정) | BC-W05 | JSP 렌더링 단계 예외가 [BC-D036](decisions.md#1-확정-결정)의 500 HTML 오류 화면·실제 상태 코드로 응답(현재 401 빈 본문). 검증: 실제 JSP 렌더링 예외(`RANDOM_PORT`), ERROR 디스패치 인가, 직접 `/error` 접근, 오류 처리 재귀 방지, 기존 REST 오류 계약(ProblemDetail) 유지, 응답 commit 뒤 오류의 한계 구분, S10(global 보안 체인 변경). 해법 [G-D022](../policy.md#3-공통-결정-이력), BC-T049. BC-W07과 같은 Issue에서 먼저 구현·검증 | #78 | 완료(PR #80) |
| BC-W14 | BC-BE-14 | P1 | JSP 공통 레이아웃 조각 한글 인코딩 수정 | BC-W05 | `.jspf` 3개 page encoding 선언([BC-D070](decisions.md#1-확정-결정)), 실제 렌더링 RED/GREEN(BC-T075, 홈·오류 화면, 응답 헤더·바이트 기준 UTF-8), 기존 JSP 렌더링·오류 응답·보안 회귀 없음, `:app:build` 실행 WAR·plain WAR 생성 확인, 외부 Tomcat 실제 배포는 미실행으로 구분 기록. BC-FE-03 E2E-16 재검증은 이 작업 완료 조건이 아니다(Merge 뒤 BC-FE-03 몫) | #91 | 완료(PR #93) |

### Frontend (React)

React 작업은 착수 때 frontend [PROGRESS](../frontend/PROGRESS.md)에 `FE-W##`을 받는다(BC-D002).

| 별칭 | 우선 | 작업 | 선행 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- | --- | --- |
| BC-FE-01 | P0 | Broadcast API 연동·React 방송 목록 | BC-W04 | 공통 API Client·인증 기반 재사용, FE-U06 결정([BC-U07](decisions.md#2-미결)), 목록·검색·페이징·상태 표시, 비로그인 조회 | #73 | 완료(PR #76, [FE-W13](../frontend/broadcast/PROGRESS.md#1-작업-상태)) |
| BC-FE-02 | P0 | React 방송 상세·상태별 UI·재연결 안내 | BC-FE-01, BC-W02 | 상태 갱신 방식 결정(BC-U07), 남은 시간은 서버의 `reconnectDeadlineAt` 기준, 0초가 돼도 ENDED로 확정하지 않음, 4가지 상태 MSW 테스트 | #83 | 완료(PR #85, [FE-W14](../frontend/broadcast/PROGRESS.md#1-작업-상태)) |
| BC-FE-03 | P2 | Broadcast 독립 E2E | BC-FE-01, BC-FE-02, BC-W07, BC-W14 | React↔JSP 흐름(로그인 뒤 `/manage` 복귀 포함), 인증·권한·오류, 불변식을 지키는 SQL Fixture로 4가지 상태([BC-D014](decisions.md#1-확정-결정)). 세부 [FE-D105·FE-D106](../frontend/broadcast/decisions.md#1-확정-결정)·[FE-D107](../frontend/decisions.md#1-확정-결정), E2E-16~E2E-19 | #87 | 완료(PR #94, [FE-W15](../frontend/broadcast/PROGRESS.md#1-작업-상태)) |

### 다른 모듈로 이관한 작업

담당 모듈 문서에 기록했다. 이 표는 링크만 둔다.

| 작업 | 담당 | 기록 위치 |
| --- | --- | --- |
| 송출 자격증명·신규 Publish 검증, 시작·재연결·종료 API, Hook 수신, 대사 포트 구현, ENDED 차단·종료 실패 복구, 실제 미디어 통합 검증·E2E(원문 완료 기준 2) | streaming | [streaming PROGRESS](../streaming/PROGRESS.md) |
| 중단 중 채팅 일시 정지, 상세 채팅 영역, 이벤트 소비 | chat | [chat PROGRESS](../chat/PROGRESS.md) |
| 중단 중 신규 후원 주문 차단(상태 조회·경쟁 정책), 상세 후원 영역 | donation | [donation PROGRESS](../donation/PROGRESS.md) |
| 삭제 방송의 공개 접근 처리, 상세 댓글 영역 | comment | [comment PROGRESS](../comment/PROGRESS.md) |
| 녹화 이벤트 소비, 다시보기 영역 | recording | [recording PROGRESS](../recording/PROGRESS.md) |

Recording 계획에 있지만 broadcast가 소유하는 작업은 RC-BE-02(공개 조회 계약 확장)다. 계획과 상태는 [recording PROGRESS](../recording/PROGRESS.md) RC-W03, 결정과 합격 기준은 이 모듈의 BC-D·BC-T에 적는다([RC-D001](../recording/decisions.md#1-확정-결정) (3)).

## 2. 차단 요소

- 배포 전 확인(BC-BE-09, [BC-D059](decisions.md#1-확정-결정) (6), PR #82 CodeRabbit R5): 사용한 세션 backfill은 마이그레이션 때 한 번만 돈다. 단일 인스턴스 배포([G-D016](../policy.md#3-공통-결정-이력))라도 배포 중 구버전 쓰기가 없다고 단정하지 않는다. 순서: (1) 마이그레이션 전에 구버전의 쓰기(방송 시작)를 멈춘다. (2) 마이그레이션 뒤, 그리고 구버전으로 롤백했다가 다시 올린 뒤에는 트래픽을 열기 전에 현재 세션이 이력에 없는 방송을 찾는다(`SELECT b.id FROM broadcasts b WHERE b.active_stream_session_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM broadcast_stream_sessions s WHERE s.broadcast_id = b.id AND s.stream_session_id = b.active_stream_session_id)`). (3) 있으면 같은 backfill로 현재 세션을 채우고(`INSERT … SELECT id, active_stream_session_id, started_at … ON CONFLICT DO NOTHING`) (2)를 다시 조회해 0건을 확인한다. (4) 그 뒤에 트래픽(재연결)을 연다. 한계: 이 SQL은 현재 세션만 복구한다. 누락 상태에서 재연결로 세션이 바뀐 방송의 과거 세션은 복구할 수 없다.
- 배포 전 확인(RC-BE-02, [BC-D084](decisions.md#1-확정-결정)): `V20261227_3`은 인덱스를 만드는 동안 `broadcasts` 쓰기를 막는다. (1) 기존 앱을 멈춰 요청·쓰기 트랜잭션이 끝난 것을 확인한다. (2) 새 앱을 기동한다. (3) 기동이 SQLSTATE 55P03이나 57014로 실패하면 BC-D084 (3)대로 대응한다.
- BC-W08~W10의 실제 미디어 연동과 원문 완료 기준 2는 Streaming 모듈 구현이 필요하다([BC-D014](decisions.md#1-확정-결정)). Broadcast 독립 구현·검증은 막지 않는다.
- ~~BC-FE-03(#87) E2E-16("서비스로 돌아가기" 링크)은 BC-W14(#91) Merge 뒤 main을 반영해 다시 검증한다(FE 단언 유지, [BC-D070](decisions.md#1-확정-결정)). main 병합 때 PROGRESS의 양쪽 변경(BC-FE-02·BC-FE-03 행과 BC-W14 선행)을 모두 살린다.~~ — 해소: main 9e03f2d 반영 뒤 E2E-16 통과, 양쪽 변경 보존(2026-12-06, [FE broadcast regression-log](../frontend/broadcast/regression-log.md)).
- 후속 후보(BC-FE-03 #87, [FE-D106](../frontend/broadcast/decisions.md#1-확정-결정) (5)): JSP 내 방송 목록에서 React 공개 상세로 가는 링크([BC-D041](decisions.md#1-확정-결정)이 React 상세 뒤로 미룬 부분). BC-FE-03은 운영 코드를 바꾸지 않아 넣지 않았다. 별도 Issue는 착수 때 만든다.
- ~~BC-FE-01은 frontend Worktree 작업 순서(FE-09 진행 중) 뒤에 시작한다.~~ — 해소: FE-W13(#73)으로 착수.
