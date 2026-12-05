# broadcast — test-spec

요구사항·합격 기준(`BC-T###`)의 원본이다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 요구사항과 합격 기준

"원문" 열은 [source-plan.md](source-plan.md)의 기능 요구사항(B-xx)·테스트 명세(BRD-xx)·절 번호다([BC-D001](decisions.md#1-확정-결정)).
"담당"은 구현·검증 책임 작업([PROGRESS.md](PROGRESS.md))이고, 둘 이상이면 마지막이 최종 검증 책임이다. 테스트 클래스 이름은
구현할 때 이 표에 더한다. 실제 미디어(MediaMTX) 기반 검증은 이 표가 아니라 streaming 작업의 완료 기준이다([BC-D014](decisions.md#1-확정-결정)).

| ID | 요구사항 | 합격 기준 | 원문 | 근거 | 담당 |
| --- | --- | --- | --- | --- | --- |
| BC-T001 | 정상 생성 | 201·`Location: /api/v1/broadcasts/{id}`·상세 본문, 상태 READY, ownerId는 인증 회원(본문에 넣은 ownerId 무시), 송출 경로 식별자 생성·UNIQUE, 응답에 식별자 없음. `BroadcastApiIntegrationTest` | B-01, BRD-01 | BC-D006, BC-D026 | BC-W02 |
| BC-T002 | 비로그인 생성 | 401 `AUTH_UNAUTHENTICATED`(G-D003), CSRF 토큰 없음 403 `AUTH_CSRF_INVALID`, 둘 다 저장 0건. `BroadcastApiIntegrationTest` | B-01, BRD-02 | G-D004, G-D014 | BC-W02 |
| BC-T003 | 생성 입력 검증 | 400 `errors[]`: 제목 누락·공백만·151자(code point, 보조 평면 문자 포함)·Cc·Cf, 설명 501자·`\n`·`\r`·`\t` 외 Cc·Cf. 통과: 제목 150자, 설명 500자·줄바꿈·탭, 저장 값은 strip, 빈 설명은 null. `BroadcastCreateRequestTest`(규칙 경계), `BroadcastApiIntegrationTest`(웹 연결) | B-01 | BC-D024 | BC-W02 |
| BC-T004 | 공개 상세 | 비로그인 200. id·ownerId·ownerNickname·title·description·status·시작·중단·종료 시각·reconnectDeadlineAt·createdAt. 식별자 없음. 탈퇴 회원 닉네임은 member 값 그대로. 없는 방송과 논리 삭제 방송(Fixture)은 404 `BROADCAST_NOT_FOUND`. `BroadcastApiIntegrationTest`, `BroadcastRepositoryAdapterTest` | B-03, 4.4 | BC-D011, BC-D013, BC-D026 | BC-W02 |
| BC-T005 | 내 방송 | 비로그인 `/me`는 401(공개 상세 패턴에 걸리지 않음), 로그인하면 자기 방송만·타 회원과 삭제 방송(Fixture) 제외, createdAt·id 내림차순(같은 createdAt 안정 정렬), page<0·size 0·101·page×size > `Integer.MAX_VALUE`는 400 `COMMON_INVALID_INPUT`, 마지막 페이지. `BroadcastApiIntegrationTest`, `BroadcastRepositoryAdapterTest` | 4.1 | G-D004, BC-D025 | BC-W02 |
| BC-T040 | 소유자 없음 | `MemberQueryApi`가 소유자를 찾지 못하면 상세 500 `COMMON_INTERNAL_ERROR`·ERROR 로그(broadcastId·ownerId), 생성은 500·저장 0건(롤백, 요청이 끝난 뒤 확인). `BroadcastApiIntegrationTest` | — | BC-D027 | BC-W02 |
| BC-T006 | 공개 목록 | 비로그인 200, LIVE·INTERRUPTED만 노출(READY·ENDED·논리 삭제 방송(Fixture) 제외), LIVE 다음 INTERRUPTED·startedAt·id 내림차순, status로 INTERRUPTED 표시, 항목에 description·송출 경로 식별자 없음, 방송자 닉네임(ownerId 중복 제거 뒤 일괄 조회 1회, 빈 페이지는 조회 없음), 소유자 없음은 500 `COMMON_INTERNAL_ERROR`·ERROR 로그. 로그인 세션 저장소 장애 때 공개 목록은 익명 200이고 기존 보호 경로(`/me`·생성)는 인증 필요·503 유지(G-D018). `BroadcastPublicListApiIntegrationTest`, `BroadcastRepositoryAdapterTest`(노출·삭제 제외·정렬), `RedisUnavailableIntegrationTest`(G-D018) | B-02, BRD-03 | BC-D031, BC-D033, G-D018 | BC-W04 |
| BC-T007 | 검색·페이징 | `keyword` 대소문자 무시 부분 일치, `%`·`_`·`\` 리터럴 검색과 파라미터 바인딩(통합 테스트), strip 뒤 빈 값은 검색 없음, 151자(code point)·Cc·Cf는 400 `COMMON_INVALID_INPUT`. page<0·size 0·101·page×size > `Integer.MAX_VALUE`는 400, 마지막·빈 페이지. 같은 데이터 상태에서 페이지 경계 안정(같은 startedAt은 id로). Content Query와 Count Query의 상태·논리 삭제·검색 필터 일치(totalElements = 조건에 맞는 실제 건수). `BroadcastRepositoryAdapterTest`(검색·리터럴·실제 SQL·필터 일치·페이지 경계), `BroadcastPublicListApiIntegrationTest`(웹 연결·400 경계) | B-02 | BC-D031, BC-D032, BC-D033, MB-D029 | BC-W04 |
| BC-T042 | 공개 목록 성능 측정 | 1만 건 Fixture(4가지 상태·논리 삭제 포함)·ANALYZE 뒤 Content·Count Query(첫 페이지·검색·깊은 페이지)의 `EXPLAIN (ANALYZE, BUFFERS)` 실행 계획·시간을 regression-log에 기록. 시간 상한·인덱스 강제 없음(측정 기록이 합격 기준). `BroadcastPublicListPlanTest` | 3장 | BC-D023, BC-D034 | BC-W04 |
| BC-T008 | 소유자 수정 | 미삭제 READY·LIVE·INTERRUPTED·ENDED에서 제목·설명 수정 204·본문 없음. 정규화 후 실제 변경 시 updatedAt·version 갱신, 동일 값 요청은 204·updatedAt·version 유지. 기존 JPA Dirty Checking을 사용하고 강제 UPDATE·버전 증가 없음. 동일 값 요청에서 UPDATE가 없을 때 충돌 검출을 요구하지 않음. 제목 누락·null·빈 요청 400, 설명 생략·null·공백은 삭제. BC-D024 정규화·길이·금지 문자 경계 검증. Swagger에 제목 필수·설명 삭제 의미 명시 | B-04, BRD-04 | BC-D024, BC-D028 | BC-W03 |
| BC-T009 | 수정·삭제 권한 | 삭제 제외 조회 → 소유권 → 상태. 없는/삭제된 방송 404, 존재하는 타인 방송은 LIVE 포함 403, 비로그인 401(유효 CSRF), CSRF 누락·불일치 403. 거부 시 데이터 변경·이벤트 소비 없음 | B-04, B-05, BRD-05, 5.3 | BC-D029, G-D014 | BC-W03 |
| BC-T010 | 변경 불가 필드 | ownerId·상태·식별자는 요청으로 바뀌지 않음 | B-04 | — | BC-W03 |
| BC-T011 | LIVE 삭제 | 409, 상태·deleted_at 변화 없음(Fixture로 LIVE 준비) | B-05, BRD-06 | BC-D014 | BC-W03 |
| BC-T012 | INTERRUPTED 삭제 | 409, 변화 없음 | B-05, BRD-07 | BC-D014 | BC-W03 |
| BC-T013 | 논리 삭제 | READY·ENDED 삭제 204·본문 없음, deleted_at 기록, 공개 상세 404·내 방송 목록 제외, BroadcastDeletedEvent 정상 커밋 후 1회 소비, 다른 모듈 데이터 변경 없음. 재삭제 404·deleted_at 유지·추가 이벤트 없음. 공개 목록 제외는 BC-W04에서 검증 | B-05, 5.3 | BC-D029, G-D019 | BC-W03, BC-W04 |
| BC-T014 | 이벤트 공통 | eventId·broadcastId·ownerId·(해당 시)streamSessionId·occurredAt. 트랜잭션 내부 발행·AFTER_COMMIT 소비, 일반 @EventListener의 커밋 전 업무 처리 없음. 정상 커밋 시 소비·롤백 시 미소비를 실제 트랜잭션 종료 후 검증(테스트 자동 롤백만으로 판단하지 않음). 실제 소비자의 유실 허용·별도 트랜잭션 경계는 BC-U06에서 재검토 | 7장 | G-D019 | BC-W03, BC-W08~W10 |
| BC-T041 | 수정·삭제 경쟁 | PATCH/PATCH·PATCH/DELETE·DELETE/DELETE 경쟁에서 같은 version으로 갱신을 시도한 요청 중 충돌 요청은 409·롤백, 자동 재시도 없음. 커밋된 변경만 남고 롤백된 삭제 이벤트는 소비하지 않음. 삭제가 커밋된 뒤 조회한 후속 요청은 BC-D029의 404와 구분 | — | BC-D021, BC-D030, G-D019 | BC-W03 |
| BC-T015 | 최초 시작 | READY에서 송출 확인 계약 호출로만 LIVE, startedAt 저장, 요청 세션을 현재 세션으로 저장, BroadcastStartedEvent. 타인 요청은 거부, LIVE·ENDED의 시작 요청은 상태·이벤트 변화 없음(INTERRUPTED는 BC-T018) | B-06, BRD-08 | BC-D008 | BC-W08 |
| BC-T016 | 비정상 중단 | LIVE에서 INTERRUPTED, interruptedAt 저장, reconnectDeadlineAt = interruptedAt + 180초, BroadcastInterruptedEvent | B-07, BRD-09 | BC-D010 | BC-W08 |
| BC-T017 | 송출 허용 조회 | 소유자 불일치·회원 비ACTIVE·LIVE(이미 현재 세션이 송출 중)·ENDED·삭제 방송·마감 지난 INTERRUPTED는 불허 | B-08, 5.3 | BC-D011 | BC-W08 |
| BC-T018 | 마감 안 재연결 | INTERRUPTED + 재인증 3요건 + `now < deadline` + 이 방송에서 쓴 적 없는 새 세션의 송출 확인이면 LIVE, 현재 세션을 새 세션으로 갱신, 방송 ID 유지, BroadcastResumedEvent. 현재 세션(중단된 세션)과, 현재 세션은 아니지만 이전에 쓴 세션(예: A→B 재연결 뒤 B 중단 상태에서 A의 송출 확인)은 거부하고 상태·이벤트 변화 없음 | B-08, BRD-10 | BC-D009, BC-U09 | BC-W09 |
| BC-T019 | 마감 경계 | 마감 직전(최소 정밀도 단위 전) 허용, 마감 정각 거부(고정 Clock) | 5.2 | BC-D010 | BC-W09 |
| BC-T020 | 명시적 종료 | LIVE·INTERRUPTED에서 소유자 종료면 ENDED(먼저 커밋), BroadcastEndedEvent. 타인 거부 | B-09, BRD-12 | BC-D008 | BC-W09 |
| BC-T021 | 종료 뒤 처리 | ENDED 재시작 거부, 중복 종료는 상태 유지·이벤트 없음, ENDED 이후 Hook 무시 | B-09, 5.4 | BC-D008 | BC-W09 |
| BC-T022 | 오래된 Hook | 비정상 중단 Hook은 LIVE이고 요청 세션이 현재 세션일 때만 반영된다. 현재 세션이 아닌 세션의 중단 Hook(재연결 뒤 늦게 도착한 이전 세션 Hook 포함)과 LIVE 중 시작 요청은 상태·이벤트 변화 없음. 순서 역전(현재 세션 A가 LIVE일 때 새 세션 B의 확인이 A의 중단 Hook보다 먼저 옴): B의 확인은 무시되고 A의 Hook으로 INTERRUPTED가 된 뒤, B의 재확인(마감 안, BC-T018 조건)으로 LIVE·현재 세션 B·Resumed 1회. LIVE 중 송출 허용 조회는 불허(BC-T017). 세션 판정 기준은 [module.md](module.md) 1장 | B-10, BRD-13 | BC-D008 | BC-W08, BC-W09, BC-W11 |
| BC-T023 | 자동 종료 | 저장된 마감이 지난 INTERRUPTED는 ENDED, Scheduler 지연과 관계없이 마감 이후 재연결 불가, 같은 종료 로직·이벤트 | B-10, BRD-11 | BC-D010, G-D016 | BC-W10 |
| BC-T024 | 만료·복구 경쟁 | 같은 방송에 만료와 재연결이 동시에 와도 하나만 성공, 이벤트 1회 | B-10, BRD-14 | — | BC-W10, BC-W11 |
| BC-T025 | 재시작 복구·대사 | 재시작 뒤 미완료 중단 방송의 마감 처리. LIVE 대사: 활성은 유지, 비활성은 BC-U08 결정대로, 조회 불가는 상태 유지, 포트 구현체가 없으면 건너뛰고 WARN·정상 기동 | B-10, BRD-15, 5.4 | BC-D007, BC-U08 | BC-W10 |
| BC-T026 | 중복 전이 | 같은 전이 요청을 반복해도 상태 변경·이벤트는 1회 | 5.4, BRD-16 | — | BC-W08~W10, BC-W11 |
| BC-T027 | 종료와 중단 경합 | 명시적 종료와 비정상 중단 Hook이 경합하면 먼저 커밋된 전이만 유효, 이벤트 중복 없음 | 5.4 | BC-D008 | BC-W09, BC-W11 |
| BC-T028 | JSP 기반 | 세부 합격 기준은 BC-T043~BC-T046, React 쪽은 frontend [FE-T078·FE-T079](../frontend/test-spec.md#1-요구사항과-합격-기준) | B-11 | BC-D004, G-D021, BC-D035~BC-D037 | BC-W05 |
| BC-T043 | 관리 화면 미인증 흐름 | `/manage`·`/manage/**` 미인증 GET(쿠키 없음·잘못된 토큰·만료 Access)은 302 `Location: /login?from=<원래 경로와 쿼리, 인코딩>`, 유효 CSRF가 있는 미인증 비GET은 303 `/login?from=/manage`(자동 재제출 없음). `/management`·`/manage-other`는 관리 경로 처리 대상이 아님(기존 401 JSON). `/api/**` 미인증은 401 ProblemDetail 유지. `from`에 외부 주소·`//`로 시작하는 값이 들어가지 않음. Refresh 쿠키 Path `/api/v1/auth` 변경 없음 | B-11 | G-D021, MB-D013 | BC-W05 |
| BC-T044 | 폼·SPA CSRF 공존 | JSP 렌더링 응답에 meta `_csrf`(쿠키 원값과 다른 XOR 값). 폼 숨김 필드는 공통 조각 `manage/csrf-field.jspf`로 제공하고, 폼 안 렌더링 확인은 처음 폼을 만드는 BC-W06에서 한다(BC-T047). `XSRF-TOKEN` 쿠키가 없으면 렌더링 응답에서 발급(Secure·SameSite=Strict·Path=/, HttpOnly 아님). 테스트 전용 POST에 정상 토큰은 통과(303 PRG), 누락·변조는 인증 여부와 관계없이 403 HTML 오류 화면. SPA 헤더(`X-XSRF-TOKEN`) 요청, 로그인 최종 성공·로그아웃 때 갱신, Refresh 때 유지는 회귀 없음 | B-11 | G-D021, G-D014 | BC-W05 |
| BC-T045 | 세션 없음·PRG·장애 | 관리 화면 렌더링·미인증 리다이렉트·PRG·오류 화면 응답에 `JSESSIONID` 없고 서버에서 실제 HttpSession도 생성되지 않음. PRG 결과 코드는 허용 목록만 반영(모르는 코드 무시, 임의 문구 없음). 로그인 세션 저장소 장애 때 `/manage/**`는 503 HTML 오류 화면(인증 주체 없이 통과하지 않음), 공개 경로 익명 처리 유지(G-D018). 테스트 전용 POST Controller는 운영 WAR에 없음 | B-11 | G-D004, G-D018, BC-D035, BC-D037 | BC-W05 |
| BC-T046 | 실제 렌더링·오류 화면 | `RANDOM_PORT` 내장 Tomcat에서 `/manage` 첫 화면 200 HTML(공통 레이아웃, 출력은 JSTL `c:out`. 이번 화면이 출력하는 값은 허용 목록 결과 문구뿐이라 사용자 입력 이스케이프 검증은 사용자 입력을 처음 출력하는 BC-W06에서 한다(BC-T047·BC-T048)). 403·404(존재하지 않는 관리 경로)·500은 HTML 오류 화면이고 실제 상태 코드 유지(200 아님), 내부 예외 정보 없음. `/api/**` 오류는 ProblemDetail 유지 | B-11 | BC-D036, BC-D037 | BC-W05 |
| BC-T029 | JSP 등록·내 방송 목록 | 세부 합격 기준은 BC-T047(등록)·BC-T048(내 방송 목록), React 진입 링크는 frontend [FE-T086](../frontend/test-spec.md#1-요구사항과-합격-기준) | B-11, BRD-17 | BC-D003, BC-D012, BC-D038~BC-D041 | BC-W06 |
| BC-T047 | JSP 방송 등록 | `GET /manage/broadcasts/new` 200 폼(공통 레이아웃, 폼 안 `_csrf` 숨김 필드 렌더링, 제목 `required`·`maxlength` 없음, 중복 제출 방지 스크립트·표지). 로그인 회원 정상 `POST /manage/broadcasts`는 303 `/manage/broadcasts?result=created`·READY 저장·ownerId는 인증 회원(요청의 ownerId 무시)이고, 이어진 GET에 "방송을 등록했습니다." 표시. 검증 실패(REST BC-T003과 같은 경계: 제목 누락·공백만·151자·Cc·Cf, 설명 501자·금지 문자)는 400 폼 재렌더링·입력 보존·필드별 문구·저장 0건·이벤트 없음. `<script>`·따옴표 등을 넣은 입력·문구는 `RANDOM_PORT` 실제 렌더링에서 이스케이프(BC-T046 이월). CSRF 누락·변조 403 HTML 오류 화면·저장 0건(BC-T044 이월), 미인증 GET 302·유효 CSRF 미인증 POST 303 로그인(G-D021). 응답에 `JSESSIONID` 없고 HttpSession 미생성 | B-11, BRD-17 | BC-D024, BC-D038~BC-D040, G-D021 | BC-W06 |
| BC-T048 | JSP 내 방송 목록 | `GET /manage/broadcasts` 200, 자기 방송만(타 회원·삭제 방송(Fixture) 제외), createdAt·id 내림차순, 크기 20, 제목·상태 문구(READY "방송 준비"·LIVE "방송 중"·INTERRUPTED "재연결 대기"·ENDED "방송 종료")·등록 시각(`Asia/Seoul` `yyyy-MM-dd HH:mm`, `<time datetime>` ISO 원값). `page` 비숫자·1 미만·숫자 범위 초과·offset 범위 초과는 첫 페이지, 마지막 페이지 초과는 빈 목록 안내·첫 페이지 링크, 이전·다음 링크. 제목 이스케이프. 모르는 `result`는 무시. `/manage` 첫 화면에 내 방송 목록 링크 | B-11, 4.1 | BC-D025, BC-D035, BC-D041 | BC-W06 |
| BC-T030 | JSP 수정·삭제 | 소유자 수정·삭제(PRG), 타인 거부, LIVE·INTERRUPTED 삭제 거부 안내, REST와 같은 규칙 | B-11, BRD-17, 5.3 | BC-D003 | BC-W07 |
| BC-T031 | Swagger 상태 Enum | Spec의 상태 Enum이 도메인 Enum과 일치. BC-W02·BC-W04: `BroadcastOpenApiIntegrationTest` | 4.5, BRD-18 | G-D008 | BC-W02~W04, BC-W11 |
| BC-T032 | 응답·오류 Spec | REST 6개의 응답과 401·403·404·409가 Spec과 일치. BC-W02(생성·상세·내 방송)·BC-W04(공개 목록): `BroadcastOpenApiIntegrationTest` | 4.5, BRD-19 | G-D003 | BC-W02~W04, BC-W11 |
| BC-T033 | 모듈 경계 | 다른 모듈은 `broadcast.app.api`만 참조(ArchUnit), broadcast는 다른 모듈 Repository를 참조하지 않음. BC-W03: `ModuleBoundaryTest`에서 공개 이벤트 경계·내부 타입 노출 금지 및 양성·음성 fixture 검증 | 6장 | G-D015, BC-D007 | BC-W03, BC-W08, BC-W11 |
| BC-T034 | React 목록·상세 | 목록·검색·페이징·상태 표시: 합격 기준 원본은 frontend [FE-T080~FE-T085](../frontend/broadcast/test-spec.md#1-요구사항과-합격-기준)([FE-D091](../frontend/decisions.md#1-확정-결정) (3)). 상세·4가지 상태 표시, 남은 시간은 `reconnectDeadlineAt` 기준, 0초에도 ENDED로 확정하지 않음(MSW): BC-FE-02에서 FE-T로 둔다 | B-02, B-03 | BC-U07 | BC-FE-01, BC-FE-02 |
| BC-T035 | Broadcast 독립 E2E | React↔JSP 흐름, 인증·권한·오류, Fixture로 준비한 4가지 상태 화면 | 10장 | BC-D014 | BC-FE-03 |
| BC-T036 | 상태 머신·불변식 | 5개 전이와 결과(CHANGED·ALREADY_APPLIED·STALE_IGNORED·REJECTED), ENDED 재시작 거부, 비정상 중단은 현재 세션만, 재연결은 현재 세션과 다른 세션·`now < deadline`(정각 1µs 전 허용·정각 거부, 나노초 입력은 마이크로초로 자름), 재연결 뒤 마감 NULL·중단 시각 유지, 경계는 고정 `Clock`으로 확인, 시각 null·역행(시작·중단보다 이른 중단·재중단·재연결·종료)은 입력 오류로 상태·세션·마감 유지, 송출 경로 식별자 형식. `BroadcastTest`, `StreamPathIdGeneratorTest` | B-06~B-09, 5.2 | BC-D010, BC-D018, BC-D019, BC-D020 | BC-W01 |
| BC-T037 | DB 상태 제약 | 정상 4가지 상태(삭제 포함)는 저장, 상태 값·상태별 필수·금지 열·마감과 중단·시각 선후·LIVE·INTERRUPTED 삭제 위반 SQL과 `stream_path_id` 중복은 거부, 제약에 180초 정의 없음. `BroadcastSchemaConstraintTest` | 3장 | BC-D014, BC-D022 | BC-W01 |
| BC-T038 | 영속성·낙관적 잠금 | 저장·재조회 왕복(ddl-auto=validate), 재조회 뒤 시각 값·마감 경계 판정 유지, 낡은 version 저장은 `ObjectOptimisticLockingFailureException`(근본 원인 Hibernate `StaleObjectStateException`)이고 DB 값 유지. `BroadcastRepositoryAdapterTest` | 3장, 5.4 | BC-D021 | BC-W01 |
| BC-T039 | 인덱스 사용 가능성 | 부분 인덱스 3개를 대표 쿼리가 쓸 수 있음(`enable_seqscan=off` EXPLAIN, 성능 검증 아님). `BroadcastIndexPlanTest` | 3장 | BC-D023 | BC-W01 (성능: BC-W04·BC-W10) |

## 2. 집계

- BC-T 48건. BC-T047·T048은 BC-W06(#75) 작업 트리에서 구현·통과했다(`ManageBroadcastSecurityIntegrationTest`·`ManageBroadcastRenderingIntegrationTest`, Merge 전, [regression-log](regression-log.md)). BC-T044의 폼 안 숨김 필드 렌더링·실제 제출과 BC-T046의 사용자 입력 이스케이프도 같은 테스트로 확인했다. BC-T036~T039는 BC-W01, BC-T001~T005·T040은 BC-W02, BC-T006·T007·T042는 BC-W04, BC-T043~T046은 BC-W05에서 구현·통과했고 BC-T031·T032는 merge 뒤 BC-W02~W04 범위(REST 6개)를 확인한다([regression-log](regression-log.md)). BC-T013의 공개 목록 제외는 BC-T006 검증에 포함된다. 나머지는 구현 전이다. 원문 BRD-01~19는 모두 대응 행이 있다.
- BC-W03 구현·검증: BC-T008~T013은 `BroadcastMutationApiIntegrationTest`·`BroadcastMutationTest`·`BroadcastUpdateRequestTest`, BC-T014의 Deleted 및 BC-T041은 `BroadcastMutationTransactionIntegrationTest`, BC-T031·T032의 현재 REST 5개는 `BroadcastOpenApiIntegrationTest`로 확인한다. 실제 결과는 [regression-log](regression-log.md)를 따른다. 전체 Workflow 검증은 진행 중이다. 공개 목록(BC-W04), 나머지 이벤트(BC-W08~W10) 등 후속 담당 범위는 완료로 보지 않는다.
- 원문 완료 기준: 1·3·4는 BC-W11에서 확인한다. 2(실제 미디어 상태와 일관)는 streaming 작업의 완료 기준이다([BC-D014](decisions.md#1-확정-결정)).
- React 화면(BC-T034·BC-T035)의 세부 합격 기준은 착수 때 frontend [test-spec](../frontend/test-spec.md)에 FE-T로 옮기고 이 행은 링크만 남긴다.
