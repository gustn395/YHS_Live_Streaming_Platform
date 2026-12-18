# comment — test-spec

요구사항·합격 기준(`CM-T###`)의 원본이다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 요구사항과 합격 기준

"원문" 열은 [source-plan.md](source-plan.md)의 기능 요구사항(CM-xx)·8장 테스트 명세(CMT-xx)·절 번호와 12장 원안 완료 기준(원안 별칭 CM-BE-xx·CM-FE-xx)이다.
"담당"은 구현·검증 책임 작업([PROGRESS.md](PROGRESS.md))이고 둘 이상이면 마지막이 최종 검증 책임이다. 원안 CM-BE-04~07을 합친 Issue의 완료 기준도
여기서 행 단위로 추적한다([CM-D005](decisions.md#1-확정-결정) (1)). 합격 기준은 요구 수준으로 적고, 미결([decisions.md](decisions.md) 2장)에 달린 값(상태 코드·
오류 코드·페이지 형식·입력 규칙 등)은 결정한 Issue가 이 표에 더한다. FE 화면 합격 기준의 원본은 [FE comment test-spec](../frontend/comment/test-spec.md)의
FE-T이고, 이 표는 원문 추적과 FE-T 링크만 둔다([FE-D091](../frontend/decisions.md#1-확정-결정) (3)). 테스트 클래스 이름은 구현할 때 더한다.

이 표는 추적(요구사항이 어느 작업·기준에 대응하는지)이다. 실행 결과는 [regression-log.md](regression-log.md)에만 적으며, 2026-12-17 기준 CM-W02~CM-W05 담당분과
CM-T031(CM-FE-01)·CM-T032(CM-FE-02)(결과는 [FE comment regression-log](../frontend/comment/regression-log.md))만 실행했고(전부·일부 구분은 2장) 나머지는 구현 전이라 **미실행**이다.

| ID | 요구사항 | 합격 기준 | 원문 | 근거 | 담당 |
| --- | --- | --- | --- | --- | --- |
| CM-T001 | 댓글 영속 모델 | 댓글은 방송 ID·작성자 ID·본문·version·작성·수정·삭제 시각을 PostgreSQL에 저장한다(시각은 TIMESTAMPTZ). 방송·회원 ID는 ID 참조이고 다른 모듈 테이블 FK·Entity 연관이 없다. 논리 삭제 기반(`deleted_at`)이 동작한다. `@Version` 충돌 감지는 실제 PostgreSQL의 독립된 트랜잭션에서 검증한다: 두 트랜잭션이 같은 version의 댓글을 읽으면 먼저 커밋한 변경만 남고 나중 변경은 낙관적 잠금 예외로 실패한다. 입력 규칙은 CM-D008로 검증한다(실제 PostgreSQL, Flyway). 테스트: `CommentContentTest`·`CommentTest`·`CommentRepositoryAdapterTest`·`CommentSchemaTest` | 3장, 원안 CM-BE-01 | CM-D001, CM-D003, CM-D008 | CM-W02 |
| CM-T002 | 조회 인덱스 | 방송별 목록 쿼리가 `(broadcast_id, created_at DESC, id DESC)` 인덱스를 쓸 수 있는지 실행 계획으로 확인한다. 테스트 데이터가 적어 PostgreSQL이 Sequential Scan을 선택하는 것 자체는 실패가 아니다. 작성자 조회 인덱스는 없다. 테스트: `CommentSchemaTest`(대표 SQL), `CommentListPlanTest`(실제 목록 SQL) | 3장, 11장, 원안 CM-BE-01·CM-BE-07(조회 쿼리·인덱스) | CM-D003, CM-D009 | CM-W02, CM-W04, CM-W06 |
| CM-T003 | 정상 작성 | 로그인 회원이 존재하는 방송에 댓글을 쓰면 저장되고 작성 시각이 기록된다. 201과 CM-D012의 7개 필드를 돌려주며 `Location`은 없다. 본문(정규화한 값)과 시각은 저장된 값과 같다. 저장이나 커밋이 실패하면 성공 응답이 나가지 않는다. 테스트: `CommentCreateApiIntegrationTest`, `CommentRepositoryAdapterTest`(저장된 시각) | CM-01, CMT-01, 10장 | CM-D012 | CM-W03 |
| CM-T004 | 비로그인 작성 거부 | 로그인하지 않은 작성 요청은 유효한 CSRF 토큰이 있으면 401 `AUTH_UNAUTHENTICATED`, CSRF 토큰이 없으면 공통 CSRF 보호의 403 `AUTH_CSRF_INVALID`이고 두 경우 모두 저장되지 않는다(참고 [BC-T002](../broadcast/test-spec.md#1-요구사항과-합격-기준)). 테스트: `CommentCreateApiIntegrationTest` | CM-01, CMT-02 | G-D003, G-D014 | CM-W03 |
| CM-T005 | 작성자 위조 차단 | 작성자는 서버가 인증한 회원으로만 정해지고 요청 본문의 작성자 값은 쓰이지 않는다. 테스트: `CommentCreateApiIntegrationTest` | CM-01, 5장 | CM-D003 | CM-W03 |
| CM-T006 | 본문 검증 | 빈 본문은 400, 1,000자를 넘는 본문은 400이고 저장·변경되지 않는다. 작성·수정의 400은 `COMMON_INVALID_INPUT`과 `errors[]`(field=content)다(CM-D013). 1,000자 경계는 허용한다. 작성·수정에 같은 규칙(CM-D008)을 쓴다. 규칙의 경계값은 Domain 테스트로 확인한다: 1,000·1,001 코드 포인트, 보조 평면 문자, `\r\n`·`\r` 통일, NBSP만·Cf만 있는 본문 거부, 결합 이모지 허용, 제어 문자·짝 없는 surrogate 거부. 테스트: `CommentContentTest`(Domain 규칙), `CommentContentProblemsTest`·`CommentCreateApiIntegrationTest`(작성 응답), `CommentChangeServiceTest`·`CommentChangeApiIntegrationTest`(수정) | CM-01, CM-03, CMT-09, CMT-10, 5장 | CM-D008, CM-D013 | CM-W02(Domain 규칙), CM-W03, CM-W05 |
| CM-T007 | 방송 상태별 작성 | READY·LIVE·INTERRUPTED·ENDED 방송 모두에 작성할 수 있다(Chat과 달리 LIVE에 묶이지 않는다). 테스트: `CommentCreateApiIntegrationTest` | CM-01, CM-05, CMT-11, CMT-12, 10장 | CM-D003 | CM-W03 |
| CM-T008 | 없는·삭제된 방송 작성 차단 | 없는 방송과 논리 삭제된 방송에 대한 작성은 모두 404 `BROADCAST_NOT_FOUND`이고 저장되지 않는다. 테스트: `CommentCreateApiIntegrationTest` | CM-01, CM-06, CMT-13, 원안 CM-BE-02 | CM-D006, CM-D013 | CM-W03 |
| CM-T009 | 공개 조회 | 비로그인 사용자가 방송별 댓글 목록을 조회하고 항목마다 작성자 닉네임·작성 시각·수정 시각을 받는다. 다른 방송의 댓글은 섞이지 않는다. READY·LIVE·INTERRUPTED·ENDED 방송 모두 조회할 수 있다. 테스트: `CommentListApiIntegrationTest`, `CommentRepositoryAdapterTest` | CM-02, CM-05, CMT-03, 4.3, 10장 | CM-D003, CM-D015 | CM-W04 |
| CM-T010 | 정렬·페이지 | 최신순(작성 시각 내림차순, 같으면 ID 내림차순)으로 페이지를 나눈다. 응답은 items·page·size·totalElements·totalPages이고 생략하면 page 0·size 20이다. page 음수, size 0·101, page×size가 `Integer.MAX_VALUE`를 넘는 요청은 400 `COMMON_INVALID_INPUT`이다. int로 곱하면 음수나 작은 양수가 되는 값(page 2147483647·size 2, page 42949673·size 100)도 400이고, 한도 안의 가장 큰 값(page 21474836·size 100)은 200 빈 목록이다. 마지막 페이지를 넘으면 200과 빈 items다. 페이지 사이의 중복·누락과 목록·COUNT의 일시적 불일치는 받아들인 한계라 보장하지 않는다. 테스트: `CommentListServiceTest`, `CommentRepositoryAdapterTest`, `CommentListApiIntegrationTest` | CM-02, CMT-14 | CM-D014 | CM-W04 |
| CM-T011 | 삭제된 댓글 제외 | 삭제된 댓글은 공개 목록에 나오지 않고 totalElements·totalPages에도 세지 않는다. 테스트: `CommentRepositoryAdapterTest`, `CommentListApiIntegrationTest`(CM-W04, 삭제 API를 거친 통합은 CM-W06) | CM-02, CM-04, 원안 CM-BE-03·CM-BE-05 | CM-D001, CM-D014 | CM-W04, CM-W06 |
| CM-T012 | 삭제된 방송 공개 조회 차단 | 없는 방송과 논리 삭제된 방송의 댓글 목록은 모두 404 `BROADCAST_NOT_FOUND`다. 테스트: `CommentListApiIntegrationTest`, `CommentListServiceTest` | CM-06, CMT-13, 원안 CM-BE-03 | CM-D006, CM-D016 | CM-W04 |
| CM-T013 | 닉네임 조회·N+1 없음 | 작성자 닉네임을 얻는 조회가 페이지 항목 수에 비례해 늘지 않는다(N+1 없음). 작성자 ID 중복을 없애 한 번만 일괄 조회하고 빈 페이지면 조회하지 않는다. 조회 결과의 순서가 달라도 닉네임이 작성자에 맞는다. 탈퇴한 회원은 고정 닉네임, 정지 회원은 현재 닉네임이다. 작성자를 찾지 못하면 500 `COMMON_INTERNAL_ERROR`와 ERROR 로그(broadcastId·authorId)다. 회원 조회 장애는 작성자 누락으로 처리하지 않으며, 두 경우 모두 응답에 내부 오류 정보가 없다. 테스트: `CommentListServiceTest`, `CommentListApiIntegrationTest` | CM-02, 원안 CM-BE-03(N+1 방지) | CM-D015 | CM-W04 |
| CM-T014 | 작성자 수정 | 작성자가 본문을 수정하면 저장되고 updatedAt·version이 갱신된다. 200과 CM-D012의 7개 필드를 돌려주며 본문(정규화한 값)과 시각은 DB에 저장된 값과 같다. authorNickname은 회원 상태 확인 때 조회한 값이고 회원을 다시 조회하지 않는다. 정규화한 본문이 같으면 200이고 UPDATE가 실행되지 않으며 updatedAt·version이 유지된다. 저장이나 커밋이 실패하면 성공 응답이 나가지 않는다. 본문 검증은 CM-T006. 테스트: `CommentChangeServiceTest`, `CommentRepositoryAdapterTest`, `CommentTest`, `CommentChangeApiIntegrationTest` | CM-03, CMT-04 | CM-D017 | CM-W05 |
| CM-T015 | 다른 회원 수정 거부 | 작성자가 아닌 회원(방송 소유자 포함)의 수정은 403 `AUTH_ACCESS_DENIED`이고 변경되지 않는다. 이미 삭제된 댓글에도 403이다. 테스트: `CommentChangeServiceTest`, `CommentChangeApiIntegrationTest` | CM-03, CMT-05 | G-D003, CM-D018 | CM-W05 |
| CM-T016 | 삭제된 댓글 수정 거부 | 삭제된 댓글을 작성자가 수정하면 404 `COMMENT_NOT_FOUND`이고 변경되지 않는다. 테스트: `CommentChangeServiceTest`, `CommentTest`, `CommentChangeApiIntegrationTest` | CM-03, CMT-08 | CM-D018 | CM-W05 |
| CM-T017 | 동시 수정 충돌 | 같은 댓글의 변경이 겹치면 낙관적 잠금으로 한쪽만 반영되고 다른 쪽은 409 `COMMENT_CHANGE_CONFLICT`다. 여기서 변경은 UPDATE가 실행되는 수정·삭제다. 정규화한 본문이 같은 수정은 UPDATE가 없어 충돌을 감지하지 않으며, 다른 변경과 겹쳐도 200이다(CM-D017 (3)·(6)). CM-W05는 응답 변환을 확인한다: flush·commit 시점의 낙관적 잠금 충돌은 수정·삭제 모두 409이고, 다른 저장 장애는 409가 되지 않는다. 실제 경쟁은 CM-W06이 CM-T025의 테스트를 공동 근거로 확인하고 따로 구현하지 않는다. 테스트: `CommentRepositoryAdapterTest`(실제 PostgreSQL의 독립 트랜잭션에서 flush·커밋 때 전달되는 예외 타입), `CommentChangeApiIntegrationTest`(응답 변환, 테스트 전용 트리거로 일으킨 충돌·장애이며 동시 요청이 아니다) | CM-03, 3장, 4.4, 원안 CM-BE-04 | CM-D003, CM-D017, CM-D018 | CM-W05, CM-W06 |
| CM-T018 | 작성자 삭제 | 작성자가 삭제하면 204이고 논리 삭제(삭제 시각 기록)되며 행과 본문은 남는다. 저장이나 커밋이 실패하면 성공 응답이 나가지 않는다. 테스트: `CommentChangeServiceTest`, `CommentChangeApiIntegrationTest` | CM-04, CMT-06 | CM-D003, CM-D018 | CM-W05 |
| CM-T019 | 다른 회원 삭제 거부 | 작성자가 아닌 회원(방송 소유자 포함)의 삭제는 403 `AUTH_ACCESS_DENIED`이고 변경되지 않는다. 이미 삭제된 댓글에도 403이다. 테스트: `CommentChangeServiceTest`, `CommentChangeApiIntegrationTest` | CM-04, CMT-07, 5장 | CM-D003, CM-D018 | CM-W05 |
| CM-T020 | 중복 삭제 안전 처리 | 작성자가 이미 삭제된 댓글을 다시 삭제하면 204이고 UPDATE가 실행되지 않으며 deletedAt·updatedAt·version이 유지된다. 삭제 충돌로 409를 받은 작성자가 다시 삭제할 때도, 댓글이 이미 삭제돼 있고 선행 판정(회원·방송·댓글·작성자)을 모두 통과하면 204다. 테스트: `CommentChangeServiceTest`, `CommentRepositoryAdapterTest`, `CommentChangeApiIntegrationTest` | CM-04, 원안 CM-BE-05 | CM-D018 | CM-W05 |
| CM-T021 | 방송·댓글 관계 | 없는 댓글과 URL의 방송에 속하지 않은 댓글(다른 방송 접근 포함)의 수정·삭제는 모두 404 `COMMENT_NOT_FOUND`이고 변경되지 않는다. 테스트: `CommentChangeServiceTest`, `CommentChangeApiIntegrationTest` | 원안 CM-BE-04·CM-BE-05(방송·댓글 관계 검증)·CM-BE-07(교차 방송 접근) | CM-D018 | CM-W05, CM-W06 |
| CM-T022 | 방송 상태별 댓글 수정·삭제 | READY·LIVE·INTERRUPTED·ENDED 방송 모두에서 수정·삭제할 수 있다. 없거나 논리 삭제된 방송의 댓글 수정·삭제는 모두 404 `BROADCAST_NOT_FOUND`이고 변경되지 않는다. 테스트: `CommentChangeServiceTest`, `CommentChangeApiIntegrationTest` | CM-06, 11장 | CM-D006, CM-D019 | CM-W05 |
| CM-T023 | 이벤트 비의존 차단·데이터 보존 | 방송 삭제 이벤트를 소비하지 않아도 방송 삭제 커밋 직후부터 신규 작성·공개 조회가 막힌다. 방송 삭제 때문에 댓글 행·삭제 시각이 바뀌지 않는다(작성자의 수정·삭제는 CM-T022) | CM-06, 7장, 원안 CM-BE-06(삭제 방송 접근 차단·이벤트 지연·누락·데이터 보존) | CM-D006 | CM-W06 |
| CM-T024 | 방송 삭제와 댓글 요청 경쟁 | 작성: 방송 삭제와 겹치면 허용 기준(CM-D010)을 지킨다. 방송 판정 전에 삭제가 커밋됐으면 404, 판정 뒤에 커밋됐으면 저장·201이다. 조회: 허용 기준은 CM-D016이다. 방송 확인 전에 삭제가 커밋됐으면 404, 확인 뒤에 커밋됐으면 그 요청은 200이다. 수정·삭제: 허용 기준은 CM-D019다. 방송 확인 전에 삭제가 커밋됐으면 404, 확인 뒤에 커밋됐으면 그 요청은 성공한다. CM-W03(작성)·CM-W04(조회)·CM-W05(수정·삭제)는 서비스 수준에서 확인하고, CM-W06은 작성·조회·수정·삭제와 방송 삭제의 실제 트랜잭션 경쟁과 삭제 커밋 이후 공개 조회가 막히는지를 실제 PostgreSQL에서 확인한다. 테스트: `CommentCreateServiceTest`(CM-W03)·`CommentListServiceTest`(CM-W04)·`CommentChangeServiceTest`(CM-W05), 모두 서비스 수준 | 원안 CM-BE-07 | CM-D006, CM-D010, CM-D016, CM-D019 | CM-W03, CM-W04, CM-W05, CM-W06 |
| CM-T025 | 동시 수정·삭제 경쟁 | 같은 댓글의 수정·수정, 수정·삭제, 삭제·삭제가 겹쳐도 먼저 커밋한 변경만 남고 다른 쪽은 409이며 삭제된 댓글이 수정되지 않는다(실제 PostgreSQL). 여기서 수정은 본문이 실제로 바뀌는 수정이다. 본문이 같은 수정은 CM-T017의 예외대로 겹쳐도 200이고 상대 변경을 바꾸지 않는다. 이 테스트가 CM-T017 실제 경쟁 몫의 근거도 된다 | 원안 CM-BE-07 | CM-D017, CM-D018 | CM-W06 |
| CM-T026 | 인증·인가·CSRF | 작성·수정·삭제는 Access 쿠키와 CSRF 토큰이 필요하고 목록 조회만 공개다. 테스트: `CommentCreateApiIntegrationTest`(작성), `CommentListApiIntegrationTest`(목록 GET만 공개), `CommentChangeApiIntegrationTest`(수정·삭제) | 4.1, 원안 CM-BE-07(인증·인가) | G-D004, G-D014, G-D018 | CM-W03, CM-W04, CM-W05, CM-W06 |
| CM-T027 | XSS 안전(서버) | 서버는 본문을 실행 가능한 코드로 해석하지 않는다. 안전 출력(화면 렌더링)은 CM-T031·CM-T032(FE-T)다. 저장·반환하는 값은 CM-D008로 정규화한 본문이다. 테스트: `CommentCreateApiIntegrationTest` | 5장, CMT-15 | CM-D008 | CM-W03 |
| CM-T028 | 보관 정책 | 작성 뒤 30일이 지난 댓글도 자동 삭제되지 않고 조회된다. Chat 만료 삭제 작업이 댓글을 지우지 않는다 | CM-07, CMT-16, 10장, 원안 CM-BE-07(댓글 보관 정책) | CM-D003 | CM-W06 |
| CM-T029 | REST 명세 일치 | 4개 API의 요청·응답·오류(400·401·403·404·409 중 해당하는 것)가 Swagger Spec과 일치한다. 테스트: `CommentOpenApiIntegrationTest` | CMT-17, 4.4, 10장, 원안 CM-BE-02~05·CM-BE-07(API 계약) | G-D003 | CM-W03, CM-W04, CM-W05, CM-W06 |
| CM-T030 | 모듈 등록·경계 | comment 모듈이 애플리케이션에 등록되고 계층 패키지가 [backend/README.md 5장](../../backend/README.md#5-모듈과-패키지-규칙) 구조를 따른다. Comment는 member·broadcast의 공개 패키지만 참조하고 다른 모듈의 Repository·Entity를 쓰지 않는다 | 6장, 11장, 원안 CM-BE-01(모듈 등록·패키지 구조)·CM-BE-07(모듈 경계) | G-D015, CM-D001 | CM-W02, CM-W06 |
| CM-T031 | 댓글 목록 화면(FE 추적) | [FE-T111](../frontend/comment/test-spec.md#1-요구사항과-합격-기준) | CM-02, CMT-15, 원안 CM-FE-01 | CM-D014, [FE-D176](../frontend/comment/decisions.md#1-확정-결정)~[FE-D180](../frontend/comment/decisions.md#1-확정-결정) | CM-FE-01 |
| CM-T032 | 작성·수정·삭제 화면(FE 추적) | [FE-T112](../frontend/comment/test-spec.md#1-요구사항과-합격-기준) | CM-01, CM-03, CM-04, CMT-15, 원안 CM-FE-02 | [FE-D182](../frontend/comment/decisions.md#1-확정-결정)~[FE-D187](../frontend/comment/decisions.md#1-확정-결정) | CM-FE-02 |
| CM-T033 | Comment 독립 E2E(FE 추적) | [FE-T113](../frontend/comment/test-spec.md#1-요구사항과-합격-기준) | 10장, 원안 CM-FE-03 | CM-D005 (2) | CM-FE-03(댓글·채팅 공존 확인은 CM-FE-01, [FE-D180](../frontend/comment/decisions.md#1-확정-결정)) |
| CM-T034 | 작성 회원의 상태 확인 | ACTIVE가 아닌 회원의 작성은 403 `AUTH_ACCESS_DENIED`, 회원 조회 결과가 없으면 401 `AUTH_UNAUTHENTICATED`, 회원 조회 장애는 401이 아니라 500 `COMMON_INTERNAL_ERROR`다. 세 경우 모두 저장되지 않는다. 테스트: `CommentCreateServiceTest`, `CommentCreateApiIntegrationTest` | 원문에 없음(CM-BE-02 사용자 조건) | CM-D011 | CM-W03 |
| CM-T035 | 회원 상태 변경과 작성의 경쟁 | 회원 상태 확인 전에 탈퇴·정지가 커밋됐으면 거부하고, 확인 뒤에 커밋됐으면 저장·201이다. CM-W03은 서비스 수준에서, CM-W06은 실제 트랜잭션 경쟁(실제 PostgreSQL)으로 확인한다. 테스트: `CommentCreateServiceTest`(CM-W03) | 원문에 없음(CM-BE-02 사용자 조건) | CM-D011 | CM-W03, CM-W06 |
| CM-T036 | 수정·삭제 회원의 상태 확인과 경쟁 | ACTIVE가 아닌 회원의 수정·삭제는 403 `AUTH_ACCESS_DENIED`, 회원 조회 결과가 없으면 401 `AUTH_UNAUTHENTICATED`, 회원 조회 장애는 500 `COMMON_INTERNAL_ERROR`이고 모두 변경되지 않는다. 확인 전에 탈퇴·정지가 커밋됐으면 거부하고, 확인 뒤에 커밋됐으면 그 요청은 성공한다. CM-W05는 서비스 수준에서, CM-W06은 실제 트랜잭션 경쟁(실제 PostgreSQL)으로 확인한다. 테스트: `CommentChangeServiceTest`, `CommentChangeApiIntegrationTest` | 원문에 없음(CM-BE-04 사용자 조건) | CM-D020 | CM-W05, CM-W06 |
| CM-T037 | 예상 회원 일치와 판정 순서 | `expectedMemberId`가 인증된 회원과 같으면 기존과 같은 201이고 작성자는 인증된 회원이다. 다르면 409 `MEMBER_EXPECTED_MEMBER_MISMATCH`이고 저장되지 않으며 응답이 쿠키를 바꾸지 않는다. 불일치하면 회원 상태 조회·방송 조회·저장이 호출되지 않는다. 불일치와 본문 규칙 위반이 겹치면 409, `expectedMemberId` 형식 오류와 본문 규칙 위반이 겹치면 `expectedMemberId` 오류만 돌려준다. 미인증 401과 CSRF 403이 요청 본문의 오류·불일치보다 먼저다. 수정·삭제 계약은 바뀌지 않는다. 테스트: `CommentCreateServiceTest`(조회·저장 미호출, 순서), `CommentCreateApiIntegrationTest`, `CommentOpenApiIntegrationTest`(명세) | 원문에 없음(CM-U15) | CM-D024 | CM-W07 |
| CM-T038 | 예상 memberId 형식 | 실제 애플리케이션의 Jackson 설정에서 확인한다. 없음·null·0·음수는 400 `COMMON_INVALID_INPUT`(field=expectedMemberId), 요청 본문 없음·JSON 문법 오류·숫자 문자열·소수(`n.0` 포함)·지수·boolean·배열·객체·Long 범위 초과는 400 `COMMON_BAD_REQUEST`이고 모두 저장되지 않는다. 전역 역직렬화 설정은 바꾸지 않는다. 테스트: `CommentCreateApiIntegrationTest` | 원문에 없음(CM-BE-06 사용자 조건) | CM-D024 | CM-W07 |

## 2. 집계

2026-12-18 CM-W05(Issue #188)와 CM-FE-01(Issue #191)·CM-FE-02(Issue #195)·CM-W07(Issue #200) 기록 기준. 실행 결과는 [regression-log.md](regression-log.md)와 FE comment 기록에 둔다.

| 구분 | 수 |
| --- | --- |
| CM-T 전체 | 38 (BE 합격 기준 35, FE 추적 3) |
| 실행 | 전부 24(CM-T001·T003~T010·T012~T016·T018~T020·T022·T027·T031·T032·T034·T037·T038), 일부 10(CM-T002·T011·T017·T021·T024·T026·T029·T030·T035·T036, 남은 몫은 뒤 담당 작업) |
| 원문 기능 요구사항 CM-01~CM-07 | 7/7 추적 |
| 원문 테스트 명세 CMT-01~CMT-17 | 17/17 추적 |
| 원문 10장 완료 기준 4문장 | 4/4 추적 |
| 원안 12장 BE 7행·FE 3행 완료 기준 | 10/10 추적(합친 Issue 포함, [CM-D005](decisions.md#1-확정-결정) (1)) |
| 연결한 FE-T | 3 (FE-T111~FE-T113) |
