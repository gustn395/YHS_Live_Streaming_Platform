# donation — regression-log

실제로 실행한 테스트 결과만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 실행 기록

합격 기준별 실행 여부는 [test-spec.md](test-spec.md) 2장 집계다.

| 일시 (KST) | 명령 | 결과 | 비고 |
| --- | --- | --- | --- |
| 2026-12-19 22:45 | (#213 DN-W00) 문서 검증 스크립트(스크래치패드, 저장소에 넣지 않음): 변경 파일 상대 링크·앵커, docs 전체 DN·FE·G ID 정의 중복, D-01~D-12·DON-01~20·10장 완료 기준 추적, 정의 없는 DN·G-D024·FE-D197·FE-T115~118 참조, 추가된 줄의 비밀 패턴 | 이번 변경분 문제 0. 변경 md 23개, 링크 1,204개 중 깨진 링크·앵커 0, DN-D 16·DN-U 9·DN-T 38·DN-W 10·FE-T 4, 추적 누락 0, 비밀 패턴 0. 스크립트 종료 코드는 1(기존 ID 중복 4건 FE-D022·FE-D093·FE-T080·FE-D118과 기존 FE-D039 행의 패턴 일치, 이번에 바꾸지 않은 줄) | FE-D·FE-T 최대 번호 FE-D197·FE-T118 |
| 2026-12-19 22:45 | (#213 DN-W00) `python -I .claude/harness/tools/docs_lint.py` | 실패(exit 1, 오류 303). HEAD 기준 사본 비교: 새 오류 12건은 기존과 같은 유형뿐(도구가 `FE-` 접두어를 모름 11건, 이번에 G-D019 ID 칸을 `G-D019 (보완 → G-D024)`로 바꿔 생긴 정의 인식 1건. 같은 표기의 G-D006 등 선례가 있고 같은 유형이 HEAD에 각각 231건·10건 이상 있음). links 오류 0 | 하네스 도구는 Workflow 필수 절차가 아님 |
| 2026-12-19 22:52 | (#213 DN-W00, S6 리뷰 반영 뒤) 같은 문서 검증 스크립트·docs_lint 재실행 | 검증 스크립트: 이번 변경분 문제 0(링크 1,205개 중 깨진 링크·앵커 0, DN-D 16·DN-U 9·DN-T 38). docs_lint: files·sections·links·markers 오류 0, ids는 HEAD 대비 FE 접두어 유형과 G-D019 표기 1건만 늘어남 | 문서 외 변경 없음 확인 |
| 2026-12-19 22:55 | (#213 DN-W00, Commit 직전) `backend`에서 `.\gradlew.bat :app:build` | **미실행**(시작 뒤 중단) | 문서만 바뀌어 빌드가 이번 변경을 검증하지 않으므로 사용자 승인으로 이번 Commit에서 건너뜀 |
| 2026-12-19 23:25 | (#213 CodeRabbit·S6 반영 뒤) 같은 문서 검증 스크립트·docs_lint 재실행, HEAD 기준 사본과 오류 비교 | 검증 스크립트: 이번 변경분 문제 0(링크 1,211개, 추적 누락 0). docs_lint: 실패(exit 1, 오류 311). links·markers 오류 0. HEAD 대비 새 오류 20건은 모두 "알 수 없는 접두어"(도구가 FE 접두어를 모름) 유형으로, 이 Issue가 더한 FE 결정·화면 합격 기준 링크와 위 22:45 행의 ID 기록에서 나온다. 같은 유형이 HEAD에 231건 있다. 그 밖의 새 오류 0(G-D019 정의 인식 오류는 ID 칸 수정으로 해결). 기존 오류(같은 유형의 G-D006 ID 칸 표기 1건, migration 2건 등)는 이번 범위 밖이라 고치지 않음 | Issue 완료 기준 "docs_lint 통과" 예외 승인 요청 대상 |
| 2026-12-24 16:27 | (#240 DN-W02) `./gradlew :modules:donation:test`(구현 전 뼈대) | 의도한 실패: 106개 중 105개 실패 | red 확인. 통과한 1개는 뼈대도 만족하는 설정 바인딩 테스트 |
| 2026-12-24 16:29 | (#240 DN-W02) `./gradlew :modules:donation:test` | 통과: `TossPaymentsClientTest` 89, `TossPaymentsPropertiesTest` 17, 실패 0 | DN-T020, DN-T014 클라이언트 몫 |
| 2026-12-24 16:31 | (#240 DN-W02) 저장소 밖 사본에서 요청 본문 로그 가리기와 읽기 타임아웃을 뺀 뒤 관련 테스트 5개 | 5개 모두 실패(기대대로) | 테스트가 보호 코드의 제거를 잡는지 확인 |
| 2026-12-24 16:33 | (#240 DN-W02) `./gradlew :app:compileLoadTestJava :app:test --tests '*LiveStreamingApplicationTests' --tests '*ModuleBoundaryTest'` | 통과. 직전 실행은 JDK 로거를 끄기 전이라 `jdkHttpClientRequestLogIsOff` 1건 실패(의도한 red) | App 전체 테스트는 아직 미실행 |
| 2026-12-24 16:35 | (#240 DN-W02) 실제 Toss 테스트 API(문서 예제용 위젯 테스트 키, 저장소 밖 스크립트): 오류 재현 헤더, 멱등, 없는 결제 조회 | Allowlist 5개의 HTTP 상태가 [DN-D017](decisions.md#1-확정-결정) (3)과 같음(403 3개, 400 2개). 오류 본문은 최상위 `code`·`message`. 거절 응답 뒤 **같은 멱등키로 다시 보내면 재현 헤더가 없거나 금액이 달라도 처음 오류(403)를 그대로 돌려줌**. 없는 `paymentKey` 승인·조회는 404 `NOT_FOUND_PAYMENT`, `orderId` 조회는 404 `NOT_FOUND_MERCHANT` | DN-T021 일부. 멱등 결과는 거절(403) 응답 하나로만 확인. 승인 성공·만료 시간·orderId 길이는 브라우저 결제가 필요해 미실행 |
| 2026-12-24 16:36 | (#240 DN-W02) 실제 `TossPaymentsClient`로 없는 결제 승인·조회 | 둘 다 Uncertain(404 `NOT_FOUND_PAYMENT`), 승인 507ms | 운영 주소·기본 타임아웃 |
| 2026-12-24 17:12(종료) | (#240 DN-W02, 리뷰 반영 전) `./gradlew :modules:donation:test --rerun :app:test --continue` | 통과: donation 106, app 1,390, 실패·오류·건너뜀 0(35분 41초) | 실제 키 없이 가짜 키로 실행 |
| 2026-12-24 17:19 | (#240 DN-W02) 저장소 밖 임시 위젯 페이지(문서 예제용 위젯 테스트 키)에서 1,000원 결제 인증 뒤 실제 `TossPaymentsClient`로 승인·조회 | 승인 전 조회 IN_PROGRESS → 승인 Approved(DONE, 1,000 KRW, 795ms) → 조회 DONE → 같은 멱등키로 다시 승인해도 Approved. `paymentKey` 24자 | DN-T021의 DN-W02 몫. 결제 인증은 사용자가 브라우저에서 함. 공식 샌드박스에서 승인 전 `paymentKey`를 얻을 수 있는지는 브라우저 확장 미연결로 미확인 |
| 2026-12-24 17:19~17:59 | (#240 DN-W02) 임시 위젯 페이지에서 결제 인증만 하고 승인하지 않은 결제 2건을 1분마다 조회, 약 12.5분 뒤 승인 시도 | 2건 모두 12분까지 조회 IN_PROGRESS → 승인은 400 `EXPIRED_PAYMENT`(Uncertain으로 분류) → 다음 조회부터 ABORTED, 36분까지 그대로 | 유효 시간 30분은 실제와 다르고 10분 안내와 어긋나지 않음(정확한 만료 시각은 미확인). 상태가 EXPIRED가 아니라 ABORTED였고, 승인을 시도하지 않은 결제의 상태 변화는 미확인 |
| 2026-12-24 17:20~17:42 | (#242 DN-W03) 구현 전 실패 확인(RED): `:modules:donation:test`(도메인, 저장소·Redis·설정, 서비스), `:app:test --tests 'com.yhs.livestreaming.donation.*'` | 의도한 실패. 도메인 60건 중 48건, 서비스 40건 중 40건, app 78건 중 71건(엔드포인트 없음). app의 동시성 6건은 앞서 구현한 서비스로 처음부터 통과 | 저장소·Redis·설정은 구현이 없어 실패한 것만 확인하고 건수는 세지 않음 |
| 2026-12-24 17:22 | (#240 DN-W02) 같은 페이지에서 `orderId` 6자로 결제 요청(3회) | 3회 모두 `INVALID_ORDER_ID`로 거부 | 필드 설명의 하한 6자는 실제와 다름. 정확한 하한은 미확인(서버 `orderId`는 36자 UUID라 영향 없음) |
| 2026-12-24 17:23 | (#240 DN-W02) S6 지적 재현 테스트: 헤더에 쓸 수 없는 멱등키, `http://LOCALHOST`, JDK 내부 디버그 로거 | 수정 전 4건 실패(의도한 red) → 수정 뒤 donation 113, `ModuleBoundaryTest` 24, `LiveStreamingApplicationTests` 6 모두 통과 | gzip 응답·gzip 본문 정지 테스트는 수정 전에도 통과 |
| 2026-12-24 17:24~18:00 | (#240 DN-W02, S6 반영 뒤) `./gradlew :modules:donation:test :app:compileLoadTestJava :app:build --continue` | **중단**(결과 없음). 테스트 JVM(기본 힙 512MB)의 Old 영역 99.9%, 약 35분 중 Full GC 17분 | 테스트 실패로 멈춘 것이 아님. 힙만 임시로 늘려(저장소 밖 init script) 다시 실행 |
| 2026-12-24 17:46 | (#242 DN-W03) `:app:test --tests 'com.yhs.livestreaming.donation.*' --tests '*ModuleBoundaryTest'` | 실패 1건(102건 중). `persistencePortPredicateFindsExactlyTheDatabasePorts`: 고정 목록에 새 DB Port `DonationOrderRepository`가 없음 | 목록에 더하고 donation 공개 API 경계 규칙을 추가함. 17:49 재실행 104건 통과 |
| 2026-12-24 18:01~18:18 | (#240 DN-W02, S6 반영 뒤) 같은 명령을 app 테스트 힙만 1,536MB로 늘려 재실행(저장소 밖 init script) | 성공(BUILD SUCCESSFUL 17분 13초). donation 113, app 142개 클래스 1,392, 실패·오류·건너뜀 0. 남은 컨테이너 0 | Full GC 6회. GC 뒤 사용량이 최대 766MB라 기본 512MB로는 부족함 |
| 2026-12-24 18:05 | (#242 DN-W03) `:modules:donation:test`, `:app:test --tests 'com.yhs.livestreaming.donation.*' --tests '*ModuleBoundaryTest' --tests '*OpenApi*'` | 성공. 모듈 8개 클래스 154건, app 15개 클래스 151건, 실패·건너뜀 0 | Testcontainers PostgreSQL 17·Redis 7.4. DN-T001~T007·T039~T042, T029·T032·T034 일부. 스냅샷은 `:app:openApiSnapshot`으로 갱신(기존 항목 변경 0) |
| 2026-12-24 18:07 | (#242 DN-W03) `frontend`에서 `npm run api:generate`, `npx vitest run scripts/generateApiTypes.test.ts`, `npm run typecheck`, `npm run lint`(17:52 이후) | 성공. 4건 통과, 타입·lint 오류 0 | 생성 타입만 바뀜(추가만). FE 전체 테스트·E2E는 미실행 |
| 2026-12-24 18:15~18:25 | (#242 DN-W03, S6 반영) `:app:test --tests '*DonationOrderApiIntegrationTest'`로 결함 재현 뒤 수정하고, 18:05 행의 모듈·app 범위를 `cleanTest` 뒤 다시 실행 | 재현: 72건 중 3건 실패(숫자·불리언 `message`가 문자열로 저장됨). 수정 뒤 성공: 모듈 8개 클래스 154건, app 15개 클래스 156건, 실패·건너뜀 0 | `message`는 JSON 문자열과 null만 받는다 |
| 2026-12-24 | (#240 DN-W02) `backend/app/build.gradle.kts`에 app 테스트 힙 `1536m`을 넣고 `:app:test --dry-run`으로 적용 값 확인 | `maxHeapSize=1536m` | 설정을 넣은 뒤 `:app:build`는 다시 실행하지 않음(사용자 결정: 18:01 행이 같은 힙 값으로 통과) |
| 2026-12-24 18:35~18:53 | (#242 DN-W03, Commit 직전) `backend`에서 `./gradlew :app:build`. app 테스트 힙은 1,536MB(저장소 밖 init script, DN-W02가 `backend/app/build.gradle.kts`에 넣는 값과 같음) | 성공(17분 59초). app 146개 클래스 1,474건, 실패·건너뜀 0 | 이 뒤 바뀐 파일은 이 기록뿐이다. clean·전체 build와 다른 모듈의 테스트는 미실행 |
| 2026-12-24 18:42 | (#240 DN-W02, CodeRabbit 반영) `:app:test --tests '*TossHttpDebugOutputTest'`(기동 거부 구현 전) | 의도한 실패: 8건 중 3건. `-Djdk.internal.httpclient.debug=true`면 로거를 꺼도 `paymentKey`가 든 요청 URI가 stderr에 출력됨(JDK 17.0.16). 시크릿 키 출력은 없었음 | 앞의 `isLoggable` 확인으로는 잡지 못한 경로라 별도 JVM의 실제 출력 확인으로 바꿈 |
| 2026-12-24 18:44 | (#240 DN-W02, CodeRabbit 반영) `:modules:donation:test :app:test --tests '*TossHttpDebugOutputTest' --tests '*LiveStreamingApplicationTests' --tests '*ModuleBoundaryTest'` | 통과: donation 113, 별도 JVM 출력 8, app 기동 3, 모듈 경계 24 | 대조군: 로거를 켜면 키·`paymentKey` 표식이 출력돼 테스트가 실제 출력을 보는 것을 확인 |
| 2026-12-24 18:50 | (#240 DN-W02, 재리뷰 반영) `:app:test --tests '*TossHttpDebugOutputTest'`(HPACK 옵션 거부 구현 전) | 의도한 실패: 11건 중 2건. `-Djdk.internal.httpclient.hpack.log.level=NORMAL`·`extra`로도 기동됨 | 저장소 밖 JDK 17.0.16 실험(HTTP/2, 가짜 표식): 이 옵션의 `NORMAL`·`EXTRA`는 로거를 꺼도 Authorization 값과 요청 경로를 출력. `NONE`과 `jdk.httpclient.HttpClient.log=all`은 출력 없음 |
| 2026-12-24 18:52 | (#240 DN-W02, 재리뷰 반영) `:modules:donation:test :app:test --tests '*TossHttpDebugOutputTest' --tests '*LiveStreamingApplicationTests' --tests '*ModuleBoundaryTest'` | 통과: donation 113, 별도 JVM 출력 11, app 기동 3, 모듈 경계 24 | 대역 서버가 HTTP/1.1이라 HTTP/2 출력은 자동 테스트가 아니라 위 실험으로 확인 |
| 2026-12-24 19:11 | (#240 DN-W02, 리뷰 반영 뒤 Commit 직전) `:app:build` | 통과: app 143개 클래스 1,400건, 실패·건너뜀 0, 16분 51초 | 테스트 JVM 힙 1,536MB(`app/build.gradle.kts` 설정)로 실행 |
| 2026-12-24 19:18 | (#240 DN-W02, 확인 리뷰의 문서·주석 수정 뒤) `:app:test --tests '*TossHttpDebugOutputTest'` | 통과: 11건 | 19:11 build 뒤 바뀐 코드는 이 테스트의 주석뿐이라 `:app:build`는 다시 실행하지 않음 |
| 2026-12-24 19:41~19:43 | (#242 DN-W03, PR #244 리뷰) `:app:test`로 `member.RedisUnavailableIntegrationTest`와 `DonationOrderRedisUnavailableIntegrationTest`를 클래스 순서를 바꿔 실행(저장소 밖 init script의 JUnit 무작위 순서, seed 1은 Member 먼저, seed 2는 Donation 먼저) | 수정 전: Member 먼저일 때 Donation 테스트 1건 실패(CSRF 쿠키를 받지 못함). 수정 뒤: 양쪽 순서 모두 11건 통과, 실패 0 | Member 테스트의 `csrf()`가 공유 컨텍스트의 CSRF 저장소를 바꿔 둔 것이 원인이다. `RealCsrf`로 바꿨고 제품 코드는 그대로다 |
| 2026-12-24 20:19~20:20 | (#242 DN-W03, main 1d1adc6 병합) `:modules:donation:test :app:build` | 실패: donation 267건 중 1건(`TossPaymentsClientTest.keysAreNotLoggedEvenAtTraceLevel`), app 테스트는 미실행 | 같은 JVM에서 `@DataJpaTest`가 먼저 돌면 JDK 로그가 SLF4J로 들어와 TRACE에서 `paymentKey`가 찍힌다(조합 재현 2/2, 단독은 통과). 테스트에서 JDK 내부·대역 서버 로거를 끄고 끝나면 되돌리게 고쳤다 |
| 2026-12-24 20:29 | (#242 DN-W03) `:app:test --tests '*TossHttpDebugOutputTest'`(내부 로거 검증 2건 추가) | 통과 13건. `jdk.internal.httpclient: OFF`를 뺀 설정 사본(저장소 밖)에서는 새 검증 1건만 실패(기대대로) | 기존 테스트는 이 설정이 빠져도 통과했다. 운영 설정은 바꾸지 않았다 |
| 2026-12-24 20:30~20:48 | (#242 DN-W03, 병합 커밋 직전) `:modules:donation:cleanTest :modules:donation:test :app:build` | 성공(17분 14초). donation 10개 클래스 267건, app 147개 클래스 1,487건, 실패·건너뜀 0 | 이 뒤 바뀐 파일은 이 기록뿐이다. clean·전체 build와 다른 모듈의 자체 테스트, FE 전체 테스트, E2E는 미실행 |
| 2026-12-24 21:29~21:36 | (#245 DN-W04) 구현 전 실패 확인(RED): 뼈대로 `:modules:donation:test`, 스키마를 넣은 뒤 DB 테스트, 엔드포인트 없이 app `DonationConfirmIntegrationTest`·`DonationOpenApiIntegrationTest` | 의도한 실패. 모듈 351건 중 120건(이 가운데 66건은 테이블이 없어 컨텍스트가 뜨지 않은 것), 스키마를 넣은 뒤 DB 테스트 66건 중 29건, app은 승인 응답 테스트와 Spec 테스트 | app의 서비스 직접 호출 경합 테스트 일부는 앞서 구현한 서비스로 처음부터 통과 |
| 2026-12-24 21:41~21:44 | (#245 DN-W04) `:modules:donation:test`, `:app:test --tests 'com.yhs.livestreaming.donation.*' --tests '*ModuleBoundaryTest' --tests '*OpenApi*' --tests '*LiveStreamingApplicationTests'` | 실패 1건(app 217건 중). `persistencePortPredicateFindsExactlyTheDatabasePorts`: 고정 목록에 새 DB Port 2개가 없음 | 목록에 `DonationRepository`·`DonationOutboxRepository`를 더함 |
| 2026-12-24 21:45~21:47 | (#245 DN-W04) 같은 명령에 `:app:compileLoadTestJava`를 더해 재실행 | 성공. donation 13개 클래스 351건, app 18개 클래스 217건, 실패·건너뜀 0 | DN-T005·T007~T014·T032·T034·T042~T045의 DN-W04 몫. 결제는 대역이고 실제 Toss 승인은 이 작업에서 미실행 |
| 2026-12-24 21:44 | (#245 DN-W04) `frontend`에서 `npm run api:generate`, `npm run typecheck`, `npx vitest run scripts/generateApiTypes.test.ts`, `npm run lint` | 성공. 4건 통과, 타입·lint 오류 0 | 스냅샷은 `:app:openApiSnapshot`으로 갱신(추가만). FE 전체 테스트·E2E는 미실행 |
| 2026-12-24 21:55~21:57 | (#245 DN-W04, S6 반영 뒤) `cleanTest` 뒤 21:45 행의 모듈·app 범위(`compileLoadTestJava` 제외) 재실행, FE 타입 재생성·`typecheck`·생성 테스트 4건 | 성공. donation 13개 클래스 351건, app 18개 클래스 219건, 실패·건너뜀 0 | 커밋 성공 뒤 예외, 취소된 주문에 다른 주문의 `paymentKey`를 보낸 경우 2건 추가 |
| 2026-12-24 21:59~22:17 | (#245 DN-W04, Commit 직전) `backend`에서 `./gradlew :app:build` | 성공(18분 14초). app 148개 클래스 1,534건, 실패·건너뜀 0 | 이 뒤 바뀐 파일은 이 기록뿐이다. clean·전체 build와 다른 모듈의 테스트, 실제 Toss 승인은 미실행 |
| 2026-12-24 22:35 | (#245 DN-W04, CodeRabbit 반영) `DonationConfirmIntegrationTest`에 승인·결제 포기의 행 잠금 대기 중 만료 재현 2건을 더해 실행(수정 전) | 의도한 실패: 2건 모두 만료된 요청이 성공함 | 앞선 트랜잭션이 만료 시각까지 잠금을 쥔 뒤 롤백하는 상황. 결제 포기는 DN-W03부터 있던 문제다 |
| 2026-12-24 22:40~22:43 | (#245 DN-W04) 승인만 행 잠금 조회 뒤 만료를 판정하게 고친 뒤 `cleanTest`와 `:modules:donation:test`, `:app:test --tests 'com.yhs.livestreaming.donation.*' --tests '*ModuleBoundaryTest' --tests '*OpenApi*' --tests '*LiveStreamingApplicationTests'` | 성공. donation 13개 클래스 351건, app 18개 클래스 220건, 실패·건너뜀 0 | 결제 포기는 아직 고치지 않아 재현 테스트를 빼고 실행. 이 방식은 `paymentKey` UNIQUE 대기 중 만료를 막지 못해 아래 방식으로 바꿈 |
| 2026-12-24 22:48 | (#245 DN-W04) `:app:test --tests '*DonationConfirmIntegrationTest.anOrderThatExpires*'` | 의도한 실패: 3건 중 2건(승인의 UNIQUE 대기, 결제 포기의 행 잠금 대기) | 통과한 1건은 위에서 고친 승인의 행 잠금 대기 |
| 2026-12-24 22:49~22:55 | (#245 DN-W04) 승인·결제 포기 모두 UPDATE 성공 뒤 커밋 전에 만료를 다시 검사하게 바꾼 뒤 22:40 행의 범위를 2회 실행 | 2회 모두 성공. donation 13개 클래스 352건, app 18개 클래스 222건, 실패·건너뜀 0 | 두 번째는 승인 코드 변경량을 줄인 뒤 실행. 행 잠금 조회는 제거함 |
| 2026-12-24 22:57~23:18 | (#245 DN-W04, 리뷰 반영 뒤 Commit 직전) `:modules:donation:cleanTest :modules:donation:test :app:build` | 성공(20분 2초). donation 13개 클래스 352건, app 148개 클래스 1,537건, 실패·건너뜀 0 | 시작한 뒤 바뀐 파일은 이 기록과 `test-spec.md` 문구뿐이다. clean·전체 build와 다른 모듈의 테스트, 실제 Toss 승인, FE 테스트, E2E는 미실행 |
| 2026-12-25 00:15 | (#249 DN-W05) 구현 전 실패 확인(RED): 뼈대로 `:modules:donation:test` | 의도한 실패: 448건 중 94건 | 실패는 새 컬럼·판정·설정·실행기가 없어서 난 것이다 |
| 2026-12-25 00:19 | (#249 DN-W05) 구현 뒤 `:modules:donation:test` | 실패: 448건 중 3건 | 모두 테스트 결함. 실행기 테스트 2건은 설정 빈을 중복 등록했고, 부분 취소 1건은 24시간 뒤 정상으로 남는 장기 미해결 ERROR까지 셌다. 제품 코드는 바꾸지 않음 |
| 2026-12-25 00:20 | (#249 DN-W05) `:modules:donation:test` | 성공. donation 18개 클래스 448건, 실패·건너뜀 0 | DN-T015~T019·T046~T052. Testcontainers PostgreSQL 17 |
| 2026-12-25 00:23 | (#249 DN-W05) `:app:compileLoadTestJava :app:test --tests 'com.yhs.livestreaming.donation.*' --tests '*ModuleBoundaryTest' --tests '*SharedTaskSchedulerIntegrationTest' --tests 'perfload.*'` | 성공(2분 19초). app 27개 클래스 304건, 실패 0, 건너뜀 0 | 결제는 대역이다. 실제 Toss 실측, FE 테스트, E2E는 미실행 |
| 2026-12-25 00:28 | (#249 DN-W05) `:modules:donation:cleanTest :modules:donation:test`, 00:23 행의 app 범위에 `*LiveStreamingApplicationTests`·`*OpenApi*`를 더해 재실행 | 성공(3분 6초). donation 18개 클래스 448건, app 38개 클래스 354건, 실패·건너뜀 0 | S6 리뷰 전 검증 |
| 2026-12-25 14:29 | (#249 DN-W05, S6 지적 재현) `LookupScheduleTest`·`TossPaymentsClientTest` | 의도한 실패: 129건 중 3건 | 조회가 주기만큼 늦어지면 30일째 조회가 빠짐 1건, 본문을 해석할 수 없는 503·429를 PG 장애로 세지 않음 2건 |
| 2026-12-25 14:35 | (#249 DN-W05, S6 반영 뒤) `:modules:donation:cleanTest :modules:donation:test :app:test --tests 'com.yhs.livestreaming.donation.*' --tests '*ModuleBoundaryTest'` | 성공(2분 46초). donation 18개 클래스 452건, app 7개 클래스 176건, 실패·건너뜀 0 | 실제 Toss 실측과 `:app:build`는 아직 미실행 |
| 2026-12-25 14:52 | (#249 DN-W05) 저장소 밖 임시 위젯 페이지(문서 예제용 위젯 테스트 키)에서 5,000원 결제 후 전액 취소. 조회는 Toss API와 실제 `TossPaymentsClient` 둘 다 | 승인 DONE·잔액 5,000 → 전액 취소 CANCELED·잔액 0. `totalAmount` 5,000과 `approvedAt`은 취소 뒤에도 그대로, `method`는 `계좌이체`. 클라이언트가 읽은 값도 같음 | 결제 인증은 사용자가 브라우저에서 함. **계좌이체로만 실측했다. 카드·간편결제의 응답(`method` 값과 취소 뒤 상태)은 미확인**이고, 추가 실측은 이 Issue의 필수 조건이 아니다(사용자 결정) |
| 2026-12-25 14:53 | (#249 DN-W05) 같은 페이지에서 5,000원 결제 후 2,000원 부분 취소, 이어서 남은 3,000원 취소 | 부분 취소 PARTIAL_CANCELED·잔액 3,000 → 잔액 취소 뒤에도 상태는 **PARTIAL_CANCELED**이고 잔액 0(취소 2건) | **정책과 충돌**: [DN-D034](decisions.md#1-확정-결정)는 전액 취소를 CANCELED로만, [DN-D035](decisions.md#1-확정-결정)는 부분 취소를 잔액이 0보다 클 때만 인정하므로 이 거래는 REFUNDED가 되지 않았다. 사용자 결정으로 [DN-D037](decisions.md#1-확정-결정)을 더해 해결. 이 결과도 계좌이체로만 확인했고 카드·간편결제는 미확인이다 |
| 2026-12-25 14:58 | (#249 DN-W05, DN-D037 구현 전) `DonationReconciliationPersistenceTest` | 의도한 실패: 60건 중 4건 | PARTIAL_CANCELED + 잔액 0의 네 경우(UNKNOWN·COMPLETED × 부분 취소를 먼저 감지했는지). CANCELED의 같은 네 경우는 통과 |
| 2026-12-25 15:02 | (#249 DN-W05, DN-D037 구현 뒤) 14:35 행과 같은 명령 | 성공(2분 47초). donation 18개 클래스 462건, app 7개 클래스 176건, 실패·건너뜀 0 | DN-T053 포함. `:app:build`는 아직 미실행 |
| 2026-12-25 15:07 | (#249 DN-W05, S6 재리뷰 반영 뒤) `:modules:donation:cleanTest :modules:donation:test :app:compileLoadTestJava`와 `:app:test`의 donation·`*ModuleBoundaryTest`·`*SharedTaskSchedulerIntegrationTest`·`perfload.*`·`*LiveStreamingApplicationTests`·`*OpenApi*` | 성공(3분 1초). donation 18개 클래스 463건, app 38개 클래스 354건, 실패·건너뜀 0 | `:app:build`는 아직 미실행 |
| 2026-12-25 15:40 | (#249 DN-W05, Commit 전) `:app:build` | 성공(21분 55초). app 148개 클래스 1,541건, 실패·건너뜀 0, war 생성 | clean·전체 build는 미실행 |
| 2026-12-25 15:47 | (#249 DN-W05, DN-D038 구현 전) `DonationReconciliationPersistenceTest`·`LookupScheduleTest` | 의도한 실패: 94건 중 13건 | 마지막 1시간 재조회 9건, 마지막 조회 실패 로그 4건 |
| 2026-12-25 15:50 | (#249 DN-W05, DN-D038 구현 뒤) 14:35 행과 같은 명령 | 성공(2분 51초). donation 18개 클래스 483건, app 7개 클래스 176건, 실패·건너뜀 0 | DN-T054 포함 |
| 2026-12-25 16:09 | (#249 DN-W05, DN-D038 구현 뒤) `:modules:donation:test :app:build` | 실패(17분 23초). donation 483건 통과, app 1,541건 중 6건 실패: `chatload.ServerProcessTest` 5건·`chatload.SendProbeServerTest` 1건, 모두 Redis 컨테이너 시작 실패(`Bind for 127.0.0.1:26379 failed: port is already allocated`) | 코드 결함이 아니라 실행 환경 문제다. 부하 도구가 쓰는 고정 포트를 같은 PC의 다른 작업이 쓰고 있었다. 포트가 빈 것을 확인하고 다시 실행한다 |
| 2026-12-25 16:29 | (#249 DN-W05) 16:09 행과 같은 명령 재실행 | 실패(18분 21초). donation 483건 통과, app 1,541건 중 14건 실패: `chatload` 4개 클래스 13건·`ChatServerRestartRecoveryTest` 1건, 모두 같은 포트 충돌 | 실행하는 동안 다른 작업의 Redis 컨테이너가 26379를 썼다(16:11~16:24). 실행 시간이 겹치지 않게 조정하고 다시 실행한다 |
| 2026-12-25 16:36 | (#249 DN-W05) 포트가 빈 상태에서 16:29에 실패한 14건의 5개 클래스만 `:app:test --tests`로 재실행, 이어서 `:app:build -x :app:test` | 성공. 14건 통과(2분 51초), war 생성을 포함한 나머지 빌드 단계 통과 | 코드는 16:29 실행과 같다. 16:29에 통과한 1,527건과 합쳐 app 1,541건이 모두 한 번 이상 통과했다. 한 번의 `:app:build`로 전부 통과한 기록은 DN-D038 구현 전(15:40)이며, 다시 전체를 돌리지 않은 것은 사용자 결정이다 |
| 2026-12-25 18:01 | (#249 CodeRabbit 대응, 수정 전) `:modules:donation:test`의 `DonationOrderSchemaTest`·`DonationReconciliationPersistenceTest`와 `:app:test`의 `DonationConfirmIntegrationTest` | 의도한 실패. donation 96건 중 5건, app 55건 중 2건 | 고착 판정에 잠금 대기 시간이 들어감 2, 기한이 지난 뒤 PG 조회 2, 장기 미해결 로그 유실·횟수 2, 제약 테스트가 중단된 트랜잭션(25P02)에서 앞 위반을 다시 읽던 것 1 |
| 2026-12-25 18:05 | (#249 CodeRabbit 대응, 수정 뒤) `:modules:donation:test`와 `:app:test --tests '*livestreaming.donation.*' --tests '*ModuleBoundaryTest'` | 성공(3분 9초). donation 18개 클래스 490건, app 7개 클래스 178건, 실패·건너뜀 0 | DN-T046·T049·T051·T054 보강. `:app:build`는 18:33 행 |
| 2026-12-25 18:09 | (#249 CodeRabbit 대응, 수동 1회) [PROGRESS 3장](PROGRESS.md#3-배포-전-확인)의 SQL을 임시 PostgreSQL 17에 donation 마이그레이션을 적용하고 실행 | 성공. 주문 13건(누락 6, 정상 7) 중 누락 6건만 조회·보정, 보정 뒤 0행, 재실행 변경 0건 | `next_lookup_at`·`unknown_since` 외의 주문 값과 후원 행은 바뀌지 않음. 마지막 15분 구간의 누락과 정상 종료를 구분함. 이 스키마에서 구버전 기동은 미실행 |
| 2026-12-25 18:33 | (#249 CodeRabbit 대응과 자체 리뷰 반영 뒤, 최종 코드) `:modules:donation:test :app:build` | 성공(20분 24초). donation 18개 클래스 490건, app 148개 클래스 1,543건, 실패·건너뜀 0 | 한 번의 실행으로 전부 통과. E2E와 로컬 clean·전체 build는 미실행 |
| 2026-12-25 19:01 | (#249 CodeRabbit 2차 대응, 수정 전) `:modules:donation:test --tests '*DonationReconciliationPersistenceTest'` | 의도한 실패. 94건 중 5건 | 다른 주문의 결제를 반복 조회 4, 도중에 중단한 조회 1. 중단만 구현하고 다시 실행했을 때 뒤의 1건이 남아, 대상을 고른 뒤 중단한 조회가 되살아나는 경합을 확인하고 막음 |
| 2026-12-25 19:05 | (#249 CodeRabbit 2차 대응, 수정 뒤) `:modules:donation:test`와 `:app:test --tests '*livestreaming.donation.*' --tests '*ModuleBoundaryTest'` | 성공(2분 27초). donation 18개 클래스 510건, app 7개 클래스 178건, 실패·건너뜀 0 | DN-T055 추가 |
| 2026-12-25 19:06 | (#249 CodeRabbit 2차 대응, 수동 1회) 누락 기준을 바꾼 [PROGRESS 3장](PROGRESS.md#3-배포-전-확인)의 SQL을 임시 PostgreSQL 17에 donation 마이그레이션을 적용하고 실행 | 성공. 주문 11건 중 구버전 누락 3건만 조회·보정, 보정 뒤 0행, 재실행 변경 0건 | 조회를 멈춘 UNKNOWN 2건(횟수 1과 0)은 조회·보정되지 않음. `next_lookup_at`·`unknown_since` 외의 주문 값과 후원 행은 바뀌지 않음 |
| 2026-12-25 19:31 | (#249 CodeRabbit 2차 대응과 자체 리뷰 반영 뒤, 최종 코드) `:modules:donation:test :app:build` | 성공(18분 25초). donation 18개 클래스 511건, app 148개 클래스 1,543건, 실패·건너뜀 0 | 빌드 시작 뒤에는 문서만 바뀜. E2E와 로컬 clean·전체 build는 미실행 |
| 2026-12-25 20:16 | (#253 DN-W06) `./gradlew :modules:donation:test --tests '*Outbox*'`(구현 전 뼈대) | 의도한 실패: 60개 중 56개 실패 | red 확인. 통과한 4개는 뼈대도 만족하는 값 바인딩·"바뀌지 않음" 테스트 |
| 2026-12-25 20:19 | (#253 DN-W06) `./gradlew :modules:donation:test`(구현 뒤) | 실패: 569개 중 1개 | `startsAfterTheApplicationIsReadyUnlessDisabled`. 테스트가 설정 Bean을 중복 등록한 탓이고 제품 코드 문제가 아니다. 테스트를 고침 |
| 2026-12-25 20:23 | (#253 DN-W06) `./gradlew :modules:donation:test :app:test --tests '*Donation*' --tests '*donation*' --tests '*ModuleBoundaryTest' --tests 'perfload.*' :app:compileLoadTestJava` | 통과: donation 569, app 308 | DN-T016(Outbox 몫)·T025·T026·T028·T029·T056~T060. 소비자는 대역이고 실제 Chat 구현체는 CH-W13 |
| 2026-12-25 20:31 | (#253 DN-W06 자체 리뷰) `./gradlew :modules:donation:test --tests '*DonationOutboxDispatchPersistenceTest'`(테스트 보강, 수정 전. 재시도 유무 확인과 호출 직전 기한 검사는 일부러 빼고 실행) | 의도한 실패: 45개 중 4개 | 뺀 두 검사를 새 테스트가 잡고, 소비자의 Error 격리와 조회 실패 로그 간격은 수정 전 코드에서 실패함을 확인. 뺀 검사는 되돌림 |
| 2026-12-25 20:35 | (#253 DN-W06 자체 리뷰 반영 뒤) 20:23과 같은 범위(`:app:compileLoadTestJava` 제외) | 통과: donation 573, app 308 | 뒤에는 문서만 바뀜 |
| 2026-12-25 21:03 | (#253 DN-W06, 자체 리뷰 반영 뒤 최종 코드) `:app:build` | 성공(18분 16초). app 150개 클래스 1,547건, 실패·건너뜀 0 | donation 모듈 테스트(573건)는 20:35 실행. E2E와 로컬 clean·전체 build는 미실행 |
| 2026-12-25 20:45~21:08 | (#254 DN-W07) 구현 전 실패 확인(RED): 커서·서비스, 저장소(PostgreSQL), 인덱스 회귀, app REST·Swagger를 차례로 실행 | 의도한 실패. 커서·서비스 52건 중 51건(나머지 1건은 테스트의 대역 설정 오류라 고침), 저장소 16건 중 16건, 인덱스 전 읽은 행 수 1건(40,002행), app 52건 중 30건 | 단계마다 구현 뒤 통과를 확인하고 다음으로 넘어감. app에서 처음부터 통과한 22건은 기존 Swagger 5건과 인증 차단 17건 |
| 2026-12-25 21:12 | (#254 DN-W07) `:app:openApiSnapshot`, `frontend`에서 `npm ci`·`npm run api:generate`·`npx vitest run scripts/generateApiTypes.test.ts`·`npm run typecheck` | 성공. 4건 통과, 타입 오류 0 | 스냅샷은 추가만 있고 삭제 줄이 없음. FE 전체 테스트·E2E는 미실행 |
| 2026-12-25 21:15 | (#254 DN-W07) `:modules:donation:test`와 `:app:test --tests 'com.yhs.livestreaming.donation.*' --tests '*OpenApi*' --tests '*ModuleBoundaryTest' --tests '*SecurityChainIntegrationTest'` | 실패. donation 580건 통과, app 289건 중 2건 실패 | 둘 다 테스트를 고침. DB 포트 고정 목록에 `PublicDonationRepository`가 없었고, 누락 로그 테스트가 같은 JVM에서 닫히던 다른 컨텍스트의 Netty ERROR 줄까지 셌다 |
| 2026-12-25 21:18 | (#254 DN-W07) 같은 명령에 `:app:compileLoadTestJava`와 `*LiveStreamingApplicationTests`를 더해 재실행 | 성공(2분 12초). donation 580건, app 292건, 실패·건너뜀 0 | DN-T018의 공개 조회 몫, DN-T022~T024, DN-T032의 DN-W07 몫. `:app:build`는 아직 미실행 |
| 2026-12-25 21:35 | (#254 DN-W07, S6 반영 뒤) `cleanTest`를 더해 21:18 행의 범위를 재실행 | 성공. donation 580건, app 292건, 실패·건너뜀 0 | 공개 경로 클래스 이름, SQL 상수 접근 범위, 로그 테스트의 필터를 고친 뒤다. `:app:build`는 아직 미실행 |
| 2026-12-25 22:03 | (#256 DN-W08) 구현 전 뼈대로 `:modules:donation:test --tests '*DonationLookupRequestPersistenceTest' --tests '*DonationWebhookPropertiesTest'` | 의도한 실패: 65개 중 59개 | red 확인. 통과한 6개는 아무것도 하지 않아야 하는 기준과 정상 설정값 |
| 2026-12-25 22:10 | (#256 DN-W08) 수신 엔드포인트가 없는 상태로 `:app:test --tests '*DonationWebhookIntegrationTest' --tests '*SecurityFilterChainOrderIntegrationTest' --tests '*DonationOpenApiIntegrationTest'` | 의도한 실패: 36개 중 29개 | red 확인(403, 체인 3개) |
| 2026-12-25 22:16 | (#256 DN-W08) `:app:test --tests 'com.yhs.livestreaming.donation.*' --tests 'com.yhs.livestreaming.security.*' --tests 'com.yhs.livestreaming.openapi.*' --tests '*ModuleBoundaryTest'` | 통과: 250 | DN-T030·T031(DN-W08 몫)·T032(Webhook 제외)·T061·T062 |
| 2026-12-25 22:17 | (#254 DN-W07, #253을 병합한 main 47bf56d 반영 뒤 최종 코드) `:modules:donation:cleanTest :modules:donation:test :app:cleanTest :app:build`. 앞서 21:53에 OpenAPI 스냅샷·FE 타입 재생성, 생성 테스트 4건, `typecheck`, `lint` | 성공(24분 2초). donation 25개 클래스 642건, app 151개 클래스 1,596건, 실패·건너뜀 0, war 생성. 스냅샷과 FE 타입은 재생성해도 같음 | 이 뒤 바뀐 파일은 이 기록뿐이다. FE 전체 테스트, E2E, 다른 모듈의 자체 테스트, 로컬 clean·전체 build는 미실행 |
| 2026-12-25 22:18 | (#256 DN-W08) `:modules:donation:test` | 통과: 640 | DN-T061(예약 저장 몫)·T063~T066과 기존 대사 회귀. 직전 실행의 스키마 테스트 1건 실패는 중단된 트랜잭션에서 INSERT를 이어 한 테스트 오류라 둘로 나눔 |
| 2026-12-25 22:19~22:23 | (#256 DN-W08) 보호 코드를 하나씩 뺀 변형 4개로 `DonationLookupRequestPersistenceTest`(조회 중 수신 무시, 실패 중 수신으로 기한 갱신, 결과 처리의 행 잠금, 조회 시작 때 예약 종료) | 3개는 바로 실패, 행 잠금은 처음에 통과 → 경합 테스트 보강 뒤 실패 | 되돌린 코드는 해시로 확인했고 58개 통과 |
| 2026-12-25 22:29 | (#256 DN-W08) `:modules:donation:test :app:compileLoadTestJava :app:test --tests 'com.yhs.livestreaming.donation.*' --tests 'com.yhs.livestreaming.security.*' --tests 'com.yhs.livestreaming.openapi.*' --tests '*ModuleBoundaryTest' --tests 'perfload.*'` | 통과: donation 640, app 376 | 실제 Webhook 수신(DN-T067)은 미실행(별도 승인) |
| 2026-12-25 22:35 | (#256 DN-W08 자체 리뷰) 수정 전 코드로 `DonationLookupRequestPersistenceTest`·`DonationWebhookIntegrationTest`(재현 테스트 추가) | 의도한 실패: 3건 | 정상 종료로 끊긴 조회가 예약을 지움(2건), boundary 없는 multipart가 500(1건) |
| 2026-12-25 22:41~22:46 | (#254 DN-W07, PR #258 리뷰 대응) 구현 전 실패 확인(RED): `DonationSummaryLimitIntegrationTest` 2건, `PublicDonationServiceTest`·`DonationSummaryPropertiesTest`·`DonationOpenApiIntegrationTest` | 의도한 실패. 제한이 없으면 합계 12건이 겹쳐도 거부 응답이 10초 안에 오지 않는다. 단위 27건 중 10건, OpenAPI 7건 중 1건 실패 | 구현 뒤 모두 통과 |
| 2026-12-25 22:43 | (#256 DN-W08 자체 리뷰 반영 뒤) 22:29와 같은 범위 | 통과: donation 642, app 380 | 뒤에는 문서만 바뀜 |
| 2026-12-25 22:55 | (#254 DN-W07, PR #258 리뷰 대응) `:modules:donation:cleanTest :modules:donation:test :app:cleanTest :app:compileLoadTestJava :app:test --tests 'com.yhs.livestreaming.donation.*' --tests '*OpenApi*' --tests '*ModuleBoundaryTest' --tests '*SecurityChainIntegrationTest' --tests '*LiveStreamingApplicationTests'`. 앞서 OpenAPI 스냅샷·FE 타입 재생성, 생성 테스트 4건, `typecheck`, `lint` | 성공. donation 654건, app 298건 | DN-T068 포함. 결제사만 대역이고 PostgreSQL·커넥션 풀은 실제다. 처리량은 재지 않았다 |
| 2026-12-25 23:16 | (#256 DN-W08 Commit 직전) `:app:build` | 통과: 종료 코드 0, app 1580(약 20분) | 로컬 E2E와 DN-T067(실제 Webhook 실측)은 미실행 |
| 2026-12-25 23:37 | (#254 DN-W07, PR #258 리뷰 대응과 자체 리뷰 반영 뒤 최종 코드) `:modules:donation:cleanTest :modules:donation:test :app:cleanTest :app:build` | 성공(20분 56초). donation 26개 클래스 654건, app 152개 클래스 1,598건, 실패·건너뜀 0, war 생성 | 이 뒤 바뀐 파일은 이 기록뿐이다. FE 전체 테스트, E2E, 다른 모듈의 자체 테스트, 로컬 clean·전체 build, 동시 부하 측정은 미실행 |
| 2026-12-25 22:38~22:51 | (#257 chat CH-W13) App의 `donation.*`·`ModuleBoundaryTest`를 chat 테스트와 함께 실행. 명령·결과는 [chat regression-log](../chat/regression-log.md) 같은 시각 행 | 통과 | DN-T027의 CH-W13 몫(`chat.ChatDonationIntegrationTest`), DN-T029(실제 구현체) |
| 2026-12-25 23:50~23:51 | (#256 DN-W08 CodeRabbit 반영) 동작 없는 뼈대로 새 테스트 실행: donation(`DonationLookupRequest*`·`DonationWebhookPropertiesTest`·`TossWebhookControllerTest`·`DonationReconciliationOffNoticeTest`), app(`DonationWebhook*`) | 의도한 실패: 기한 재검사 3건, UTF-8 7건, 동시 처리 한도·설정 12건, WARN 2건 | 첫 실행에서는 테스트 자체의 오류(mock 예외, 설정 빈 중복)도 있어 고친 뒤 다시 실패를 확인했다 |
| 2026-12-25 23:54 | (#256 DN-W08 CodeRabbit 반영) `:modules:donation:test`, `:app:test --tests '*DonationWebhook*'` | 통과: donation 679, app 35 | |
| 2026-12-25 23:54~23:57 | (#256 DN-W08 CodeRabbit 반영) 보호 코드를 바꾼 변형 4개(거부 때도 허가 반환, 예약이 없으면 기한 안에도 생략, 예약이 있어도 기한이면 생략, 한도 100) | 4개 모두 테스트가 실패로 잡음 | 한도 100에서는 풀이 바닥나 `DonationWebhookPoolIntegrationTest`가 시간 초과로 실패했다. 변형은 원복해 해시를 확인했다 |
| 2026-12-26 00:10 | (#256 DN-W08, #254를 병합한 main bd62d32 반영 뒤) `:app:test --tests '*DonationWebhookPool*' --tests '*SecurityFilterChainOrder*'` | 통과: 4 | 합계 2건과 Webhook 2건이 함께 연결을 쥔 상황(DN-T069)을 추가했다. 기존 코드가 이미 만족하는 동작이라 아래 변형으로 검출력을 확인했다 |
| 2026-12-26 00:11~00:13 | (#256 DN-W08) 합계·Webhook 한도를 하나씩 100으로 바꾼 변형 2개로 `DonationWebhookPoolIntegrationTest` | 2개 모두 실패로 잡음 | 되돌린 코드는 해시로 확인했다 |
| 2026-12-26 00:18 | (#256 DN-W08) `:modules:donation:cleanTest :modules:donation:test :app:cleanTest :app:compileLoadTestJava :app:test --tests 'com.yhs.livestreaming.donation.*' --tests 'com.yhs.livestreaming.security.*' --tests 'com.yhs.livestreaming.openapi.*' --tests '*ModuleBoundaryTest' --tests '*SecurityChainIntegrationTest'` | 통과(4분 50초): donation 760, app 308 | 공개 GET 2개·Webhook 전용 체인·OpenAPI 제외 회귀 포함 |
| 2026-12-26 00:44 | (#256 DN-W08 Commit 직전, 자체 리뷰 반영 뒤 최종 코드) `:modules:donation:cleanTest :modules:donation:test :app:cleanTest :app:build` | 통과(21분 57초): donation 760, app 1,634, 실패·건너뜀 0, war 생성 | 이 뒤 바뀐 파일은 이 기록뿐이다. 로컬 E2E와 DN-T067(실제 Webhook 실측)은 미실행 |
| 2026-12-26 15:36~15:46 | (#262 DN-W09) 새 통합 테스트 6개 클래스를 하나씩 작성하며 실행 | 통과: `DonationHttpPaymentIntegrationTest` 4, `DonationPathRaceIntegrationTest` 23, `DonationCancellationPublicViewIntegrationTest` 1, `DonationSecurityIntegrationTest` 3, `DonationApiContractIntegrationTest` 15, `DonationRestartIntegrationTest` 1 | DN-T071·T072와 DN-T011·T012·T016·T018·T019·T023·T024·T031~T034·T048·T053·T055의 DN-W09 몫. 이미 구현된 동작이라 처음부터 통과했다(컴파일 오류 1회 수정). 검출력은 아래 변형으로 확인했다. 운영 코드 변경 없음, 제품 결함 0건 |
| 2026-12-26 15:47~16:02 | (#262 DN-W09) 저장소 밖 사본에서 보호 코드를 하나씩 바꾼 변형 14개로 관련 테스트 실행: 부분 취소 주문 확정, 끝난 주문 재확정, 불확실 결과의 COMPLETED 덮어쓰기, 부분 취소의 공개 조회 포함, 누적 전액 취소 미인식, 멈춘 주문 재조회, 예약 조회 생략, 고착 복구 생략, `ALREADY_EXISTS` 미완료 처리, Webhook 체인 확대, 소유자 미확인, null 필드 생략, 카드사 거절 미인식, UNKNOWN 미확정 | 14개 모두 실패로 잡음 | 저장소 코드는 바꾸지 않았다 |
| 2026-12-26 16:03~16:05 | (#262 DN-W09) 롤백·재배포 검증(DN-T073). 저장소 밖 스크립트로 `70a48ea`와 `709ffe5`의 WAR를 임시 PostgreSQL 17·Redis 7.4 컨테이너에 차례로 기동 | 32개 항목 모두 통과. 세부와 한계는 [3장](#3-구버전-롤백과-재배포dn-w09) | 앞선 2회는 스크립트 오류(Java 경로, 대역이 chunked 본문을 읽지 못함)로 중단해 고친 뒤 처음부터 다시 실행했다 |
| 2026-12-26 16:06~16:11 | (#262 DN-W09) `:app:test --tests 'com.yhs.livestreaming.donation.*' --tests '*ModuleBoundaryTest' :modules:donation:test --rerun` | 통과(5분 20초): app 316, donation 760, 실패·건너뜀 0 | 새 테스트 47건의 클래스별 시간 합은 약 56초다. 이어서 경합·재시작 테스트만 3회 더 반복해 모두 통과 |
| 2026-12-26 16:20~16:24 | (#262 DN-W09) main `ef4afd6`(#257 병합, 실제 Chat 소비자 포함)의 저장소 밖 사본에 새 테스트를 얹어 `:app:test --tests 'com.yhs.livestreaming.donation.*' --tests '*ModuleBoundaryTest'` | 통과: 315 | 브랜치에는 아직 main을 병합하지 않았다. DN-T067(실제 Webhook 실측), 로컬 E2E, `:app:build`는 미실행 |
| 2026-12-26 16:33~16:41 | (#262 DN-W09 자체 리뷰 반영 뒤 최종 코드) 경합 테스트가 예약 조회의 실행과 부분 취소 뒤 미확정을 직접 확인하게 고치고, 변형 2개(부분 취소 주문 확정, 예약 조회 생략)로 `DonationPathRaceIntegrationTest`, 이어서 16:06과 같은 범위 | 변형은 모두 실패로 잡음(예약 조회 생략은 9건). 전체는 통과: app 316, donation 760, 실패·건너뜀 0 | 순서를 정하지 않은 5개 시나리오는 시점이 맞아야 결함을 잡는다. 순서를 정한 18개 조합이 주된 검출 수단이다 |
| 2026-12-26 16:57~17:40 | (#262 DN-W09 Commit 직전, 최종 코드) `:app:build --rerun-tasks`. 이어서 main `ef4afd6`의 저장소 밖 사본에 새 테스트를 얹어 같은 명령 | 둘 다 통과, war 생성: 브랜치 app 1,681(21분 4초), main 사본 app 1,692. 실패·건너뜀 0 | 이 뒤 바뀐 파일은 이 기록뿐이다. DN-T067(실제 Webhook 실측)과 로컬 E2E는 미실행 |
| 2026-12-26 17:48~17:54 | (#262 DN-W09, main `085eb65` 병합 결과) `:app:test --tests 'com.yhs.livestreaming.donation.*' --tests '*ChatDonation*' --tests '*ModuleBoundaryTest' --tests '*OpenApiSnapshotTest' --rerun`, `:modules:donation:test --rerun` | 통과: app 328, donation 760, 실패·건너뜀 0 | 병합 뒤 `:app:build`는 다시 실행하지 않았다. 병합 결과의 `backend/` 추적 파일 1,119개와 `docs/api/openapi.json`이 위 `ef4afd6` 사본과 같고(줄바꿈 차이 제외), 사본에만 있는 backend 파일이 없음을 확인했다 |
| 2026-12-26 18:12~18:40 | (#262 DN-W09, CodeRabbit 리뷰 반영: HTTP 메서드를 정하지 않은 API와 `$ref` 옆 규칙을 놓치지 않게 함) `:app:test --tests 'com.yhs.livestreaming.donation.*' --tests '*ChatDonation*' --tests '*ModuleBoundaryTest' --tests '*OpenApiSnapshotTest' --rerun`, `:app:build` | 통과: 앞 명령 app 329, build app 1,693(19분 55초). 실패·건너뜀 0 | 수정 전에는 저장소 밖 사본에 메서드 없는 매핑을 더해도 통과했고 수정 뒤에는 경로와 핸들러를 적고 실패했다. `$ref` 옆 규칙의 새 테스트도 수정 전에 실패했다. 이 뒤 바뀐 파일은 이 기록뿐이다. donation 모듈 테스트는 입력이 같아 다시 실행하지 않았다 |
| 2026-12-26 23:45경 | (#273 DN-W10 수정 전 근거, #269 작업 중 측정) `DonationLookupRequestServiceTest`의 저장소 밖 복사본(클래스 이름만 바꿈)을 한 JVM에서 600회 반복, 추가 CPU 부하 없음 | 실패: 4,200건 중 29건, 모두 수정 전 124행 | PR #271 CI(실행 51956695899)의 Backend 1·2차 실패와 같은 위치다. 가짜 저장소가 신호(`storing.release()`)를 보낸 뒤 `hold`를 읽어, 테스트가 먼저 `hold`를 끄면 멈추지 않고 허가를 반환했다. 운영 코드의 결함이 아니다. 테스트 파일은 PR #259 뒤 바뀌지 않아 수정 전 코드를 다시 반복 실행하지 않았다 |
| 2026-12-27 00:28~00:29 | (#273 DN-W10) 저장소의 `DonationLookupRequestServiceTest`를 수정 전과 같은 조건으로 600회 반복(첫 실행) | 실패: 4,200건 모두 | 저장소 밖 실행기의 준비 문제다. 새 Worktree에 다른 모듈의 jar가 아직 없어 mock을 만들지 못했다(`NoClassDefFoundError`) |
| 2026-12-27 00:30~00:32 | (#273 DN-W10) `:modules:donation:test` | 통과(2분 2초): 760, 실패·건너뜀 0 | `hold`를 신호 전에 읽게 고친 뒤다 |
| 2026-12-27 00:32 | (#273 DN-W10) 저장소의 `DonationLookupRequestServiceTest`(수정한 코드를 컴파일한 클래스)를 수정 전과 같은 조건으로 600회 반복 | 통과: 4,200건 중 실패 0 | 00:28 실행 뒤 테스트 코드는 바꾸지 않았다. 실행기는 저장소에 넣지 않았다 |
| 2026-12-27 00:47~01:09 | (#273 DN-W10 Commit 직전, 최종 코드) `:app:build` | 통과(21분 38초), war 생성: app 1,693, 실패·건너뜀 0 | 이 뒤에는 CI 설정(`backend-build` 제한 시간)과 문서만 바뀌었다 |

## 2. 공개 후원 조회의 실행 계획(DN-W07)

2026-12-25 측정. [DN-D050](decisions.md#1-확정-결정) (5)의 인덱스 채택 근거다. 저장소 밖 스크립트로 임시 PostgreSQL 17.12 컨테이너에 donation 마이그레이션을 적용하고, 운영 어댑터의 SQL을 `EXPLAIN (ANALYZE, BUFFERS)`로 실행했다.

- 데이터: 후원 250,000건, 주문 325,000건(후원 없는 주문 75,000건). 방송별 후원은 100,000건 1개, 10,000건 10개, 50건 1,000개이고 여러 방송의 후원이 시간순으로 섞여 있다. 후원의 3%는 REFUNDED, 1%는 부분 취소다.
- 조건: 각 측정 전 `VACUUM (ANALYZE)`, `jit=off`, 7회 가운데 뒤 5회의 실행 시간 중앙값. 모든 블록이 메모리에 있던 상태(디스크 읽기 0)이고 `size=20`(21행 조회)이다. 버퍼는 8KB 블록 접근 수다.

| 조회 | 인덱스 전: 시간 / `donations`에서 읽은 행 / 버퍼 | 인덱스 후: 시간 / 읽은 행 / 버퍼 |
| --- | --- | --- |
| 100,000건 방송, 첫 페이지 | 26.61ms / 약 250,000 / 4,172 | 0.23ms / 21 / 91 |
| 100,000건 방송, 1,000건 뒤 | 33.91ms / 약 250,000 / 4,114 | 0.21ms / 21 / 90 |
| 100,000건 방송, 90,000건 뒤 | 14.66ms / 약 250,000 / 4,114 | 0.23ms / 21 / 89 |
| 10,000건 방송, 첫 페이지 | 17.59ms / 약 250,000 / 4,172 | 0.18ms / 21 / 100 |
| 10,000건 방송, 9,000건 뒤 | 13.23ms / 약 250,000 / 4,126 | 0.21ms / 24 / 110 |
| 50건 방송, 첫 페이지 | 11.92ms / 약 250,000 / 4,176 | 0.35ms / 22 / 116 |
| 50건 방송, 25건 뒤 | 13.59ms / 약 250,000 / 4,128 | 0.46ms / 24 / 129 |
| 100,000건 방송, 합계 | 67.10ms / 약 250,000 / 11,329 | 104.58ms / 약 250,000 / 11,329(계획·버퍼는 같음. 방송별 계획을 강제해 12번씩 다시 재면 인덱스 전 61~73ms, 후 60~82ms로 겹친다) |
| 10,000건 방송, 합계 | 47.79ms / 약 250,000 / 11,329 | 38.17ms / 약 10,000 / 11,019 |
| 50건 방송, 합계 | 12.91ms / 약 250,000 / 4,202 | 0.70ms / 50 / 256 |

준비된 문장을 `plan_cache_mode=auto`로 12번 반복한 합계 시간(PostgreSQL은 6번째부터 방송 크기를 모르는 범용 계획을 쓸 수 있다):

| 방송 | 인덱스 전 | 인덱스 후 |
| --- | --- | --- |
| 100,000건 | 73~103ms | 처음 5번 58~69ms, 6번째부터 170~273ms(버퍼 404,495) |
| 10,000건 | 처음 5번 44~73ms, 6번째부터 33~42ms | 처음 5번 36~44ms, 6번째부터 21~24ms |

- **판단: 채택.** 목록은 방송 크기와 페이지 깊이에 관계없이 필요한 행만 읽는다. 인덱스 크기는 9.9MB(테이블 31MB)다.
- **대가**: 후원이 100,000건인 방송의 합계는 반복 실행에서 범용 계획이 주문을 한 건씩 찾아 약 2~3배 느려진다. 10,000건 이하에서는 빨라지거나 같다. 합계는 공개 후원 전체를 읽는 설계라 방송의 후원 수에 비례한다.
- 범용 계획의 목록 조회도 같은 인덱스를 쓴다(첫 페이지 0.15ms, 90,000건 뒤 0.21ms). 쓰기 비용은 재지 않았다.

## 3. 구버전 롤백과 재배포(DN-W09)

2026-12-26 실행. [PROGRESS 3장](PROGRESS.md#3-배포-전-확인)의 절차와 거기 적힌 SQL ①·②를 문서에서 그대로 읽어 실행했다. 앱은 WAR를 별도 프로세스로 띄웠고, 결제·메일·유출 비밀번호 확인은 로컬 대역과 가짜 키를 썼다. 주문은 회원가입·로그인을 거쳐 API로 만들었다.

| 단계 | 확인한 것 |
| --- | --- |
| 신버전(`709ffe5`) | 대사가 [DN-D041](decisions.md#1-확정-결정)로 멈춘 주문, 재조회 중인 UNKNOWN, 정상 COMPLETED, 정기 조회가 끝난 COMPLETED를 만들었다. 이 상태에서 SQL ①은 0행이다 |
| 구버전(`70a48ea`) | 최신 스키마에서 기동한다. Flyway는 "스키마 버전이 더 새것"이라는 WARN만 남긴다. 기존 행을 바꾸지 않고, 주문 조회·승인(UNKNOWN·COMPLETED·FAILED)·취소가 동작하며 결제를 조회하지 않는다 |
| 보정 | SQL ①은 구버전이 만든 UNKNOWN 1건·COMPLETED 2건만 고른다. ②는 그 주문의 `unknown_since`·`next_lookup_at`만 바꾼다. 정상 일정, 멈춘 주문, 끝난 거래, 거래 정보, 후원·Outbox 행은 그대로다. ②를 다시 실행하면 0건이다 |
| 신버전 재기동 | 스케줄러가 UNKNOWN을 확정하고(후원·Outbox 각 1건) 외부 취소를 REFUNDED로 반영했다. 멈춘 주문과 차례가 아닌 주문은 조회하지 않았고 승인을 다시 요청하지 않았다. 공개 합계는 취소된 후원만 뺀 값이다 |

한계:

- 외부 취소 반영은 시험 주문의 확정 시각을 이틀 앞당겨 확인했다. 다른 COMPLETED는 일정이 확정 + 1일로 채워진 것만 확인했다. 실제로 하루가 지난 뒤의 조회는 확인하지 않았다. 정기 조회가 끝난 거래도 확정 시각을 31일 앞당겨 만들었다.
- 두 버전 모두 프로세스를 강제로 종료하고 DB 연결이 0인 것을 확인했다. 정상 종료 절차와 외부 트래픽 차단은 이 검증에 없다.
- `DonationRestartIntegrationTest`는 같은 JVM에서 Spring 컨텍스트를 닫고 새로 띄운다. 요청·전달 처리 중 프로세스가 강제로 끝나는 순간은 재현하지 않는다([DN-D063](decisions.md#1-확정-결정) (4)). 고착 시간 2분은 선점 시각을 앞당겨 대신했다.

## 4. API 문서 대조 범위(DN-W09)

`DonationApiContractIntegrationTest`가 [DN-D064](decisions.md#1-확정-결정)에 따라 대조한 범위다. API마다 문서의 상태 코드와 대조한 상태 코드를 비교해, 아래 제외 외에 빠진 것이 있으면 테스트가 실패한다.

- 대조: 공개 문서의 Donation API 6개. 성공 응답(200·201·202), 400·401·403·404·409·429, 주문 생성의 요청 제한 저장소 503, 합계의 동시 실행 한도 503.
- 제외: 모든 API의 500, 주문 조회·취소·승인의 503(로그인 세션 저장소 장애). 주문 생성의 503 가운데 로그인 세션 저장소 장애도 확인하지 않았다.
- 한 상태 코드에 오류 코드가 여럿이면 대표만 확인했다. 요청 본문의 스키마는 대조하지 않는다.
