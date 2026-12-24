# donation — regression-log

실제로 실행한 테스트 결과만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 실행 기록

아래 행에 없는 DN-T는 실행하지 않았다([test-spec.md](test-spec.md) 2장).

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
| 2026-12-24 17:22 | (#240 DN-W02) 같은 페이지에서 `orderId` 6자로 결제 요청(3회) | 3회 모두 `INVALID_ORDER_ID`로 거부 | 필드 설명의 하한 6자는 실제와 다름. 정확한 하한은 미확인(서버 `orderId`는 36자 UUID라 영향 없음) |
| 2026-12-24 17:23 | (#240 DN-W02) S6 지적 재현 테스트: 헤더에 쓸 수 없는 멱등키, `http://LOCALHOST`, JDK 내부 디버그 로거 | 수정 전 4건 실패(의도한 red) → 수정 뒤 donation 113, `ModuleBoundaryTest` 24, `LiveStreamingApplicationTests` 6 모두 통과 | gzip 응답·gzip 본문 정지 테스트는 수정 전에도 통과 |
| 2026-12-24 17:19~17:59 | (#240 DN-W02) 임시 위젯 페이지에서 결제 인증만 하고 승인하지 않은 결제 2건을 1분마다 조회, 약 12.5분 뒤 승인 시도 | 2건 모두 12분까지 조회 IN_PROGRESS → 승인은 400 `EXPIRED_PAYMENT`(Uncertain으로 분류) → 다음 조회부터 ABORTED, 36분까지 그대로 | 유효 시간 30분은 실제와 다르고 10분 안내와 어긋나지 않음(정확한 만료 시각은 미확인). 상태가 EXPIRED가 아니라 ABORTED였고, 승인을 시도하지 않은 결제의 상태 변화는 미확인 |
| 2026-12-24 17:24~18:00 | (#240 DN-W02, S6 반영 뒤) `./gradlew :modules:donation:test :app:compileLoadTestJava :app:build --continue` | **중단**(결과 없음). 테스트 JVM(기본 힙 512MB)의 Old 영역 99.9%, 약 35분 중 Full GC 17분 | 테스트 실패로 멈춘 것이 아님. 힙만 임시로 늘려(저장소 밖 init script) 다시 실행 |
| 2026-12-24 18:01~18:18 | (#240 DN-W02, S6 반영 뒤) 같은 명령을 app 테스트 힙만 1,536MB로 늘려 재실행(저장소 밖 init script) | 성공(BUILD SUCCESSFUL 17분 13초). donation 113, app 142개 클래스 1,392, 실패·오류·건너뜀 0. 남은 컨테이너 0 | Full GC 6회. GC 뒤 사용량이 최대 766MB라 기본 512MB로는 부족함 |
| 2026-12-24 | (#240 DN-W02) `backend/app/build.gradle.kts`에 app 테스트 힙 `1536m`을 넣고 `:app:test --dry-run`으로 적용 값 확인 | `maxHeapSize=1536m` | 설정을 넣은 뒤 `:app:build`는 다시 실행하지 않음(사용자 결정: 18:01 행이 같은 힙 값으로 통과) |
| 2026-12-24 18:42 | (#240 DN-W02, CodeRabbit 반영) `:app:test --tests '*TossHttpDebugOutputTest'`(기동 거부 구현 전) | 의도한 실패: 8건 중 3건. `-Djdk.internal.httpclient.debug=true`면 로거를 꺼도 `paymentKey`가 든 요청 URI가 stderr에 출력됨(JDK 17.0.16). 시크릿 키 출력은 없었음 | 앞의 `isLoggable` 확인으로는 잡지 못한 경로라 별도 JVM의 실제 출력 확인으로 바꿈 |
| 2026-12-24 18:44 | (#240 DN-W02, CodeRabbit 반영) `:modules:donation:test :app:test --tests '*TossHttpDebugOutputTest' --tests '*LiveStreamingApplicationTests' --tests '*ModuleBoundaryTest'` | 통과: donation 113, 별도 JVM 출력 8, app 기동 3, 모듈 경계 24 | 대조군: 로거를 켜면 키·`paymentKey` 표식이 출력돼 테스트가 실제 출력을 보는 것을 확인 |
| 2026-12-24 18:50 | (#240 DN-W02, 재리뷰 반영) `:app:test --tests '*TossHttpDebugOutputTest'`(HPACK 옵션 거부 구현 전) | 의도한 실패: 11건 중 2건. `-Djdk.internal.httpclient.hpack.log.level=NORMAL`·`extra`로도 기동됨 | 저장소 밖 JDK 17.0.16 실험(HTTP/2, 가짜 표식): 이 옵션의 `NORMAL`·`EXTRA`는 로거를 꺼도 Authorization 값과 요청 경로를 출력. `NONE`과 `jdk.httpclient.HttpClient.log=all`은 출력 없음 |
| 2026-12-24 18:52 | (#240 DN-W02, 재리뷰 반영) `:modules:donation:test :app:test --tests '*TossHttpDebugOutputTest' --tests '*LiveStreamingApplicationTests' --tests '*ModuleBoundaryTest'` | 통과: donation 113, 별도 JVM 출력 11, app 기동 3, 모듈 경계 24 | 대역 서버가 HTTP/1.1이라 HTTP/2 출력은 자동 테스트가 아니라 위 실험으로 확인 |
| 2026-12-24 19:11 | (#240 DN-W02, 리뷰 반영 뒤 Commit 직전) `:app:build` | 통과: app 143개 클래스 1,400건, 실패·건너뜀 0, 16분 51초 | 테스트 JVM 힙 1,536MB(`app/build.gradle.kts` 설정)로 실행 |
| 2026-12-24 19:18 | (#240 DN-W02, 확인 리뷰의 문서·주석 수정 뒤) `:app:test --tests '*TossHttpDebugOutputTest'` | 통과: 11건 | 19:11 build 뒤 바뀐 코드는 이 테스트의 주석뿐이라 `:app:build`는 다시 실행하지 않음 |
