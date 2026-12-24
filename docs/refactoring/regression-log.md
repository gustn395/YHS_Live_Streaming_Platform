# refactoring — regression-log

실제로 실행한 측정·테스트 결과만 적는다. 기준선 기록 항목은 [RF-D011](decisions.md#1-확정-결정) (4)를 따른다(커밋 SHA·주요 실행
설정·측정 조건). 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 실행 기록

RF-01(#215, 브랜치 `feature/215-refactoring-baseline-audit`). 측정 시점의 운영 코드는 `origin/main` ff19ecc와 같다. 작업 트리에는
RF-01 변경(측정 도구·측정용 프로파일·검증 테스트·문서)만 있었다. 시각은 KST.

| 시각 | 명령 | 결과 | 비고 |
| --- | --- | --- | --- |
| 2026-12-19(23:56 이전) | `./gradlew :app:test --tests "perfload.PerfProfileIntegrationTest"` (측정용 프로파일 파일 없이) | 실패(의도한 RED). 8건 중 4건 실패: 관리 포트가 앱 포트와 같음, Statistics 꺼짐, 비루프백 연결 허용, 관리 포트 metrics 401 | 앞선 두 번은 테스트 코드 오류(메서드 이름 충돌로 컴파일 실패, 설정 클래스 탐색 실패)라 RED로 치지 않았다 |
| 2026-12-19 23:56 | 같은 명령(`application-perf.yml` 추가 뒤) | 7건 통과, 1건 실패: 관리 포트 익명 metrics 401 | 관리 포트에도 같은 보안 체인이 걸린다. 인가 규칙을 바꾸지 않고(RF-D012 (2)·(4)) 테스트를 "익명 401, 인증 200"으로 나눴다 |
| 2026-12-19 23:57 | 같은 명령 | 성공. 8건 통과 | 2장 표 |
| 2026-12-20 00:04 | `./gradlew :app:perfBaseline --args="--warmup=50 --measure=300 --server-env=…(메일 호스트 이름 2개)"` | 성공(exit 0). 결과는 쓰지 않는다 | 공개 목록은 LIVE·INTERRUPTED만 보여 주는데([BC-D031](../broadcast/decisions.md#1-확정-결정)) 공개 대상 데이터가 60건뿐이라 깊은 페이지가 비었다. Lettuce 명령 지표가 노출되지 않았다. 데이터 분포와 Redis 측정 방식(서버 `INFO commandstats`)을 고쳐 다시 쟀다 |
| 2026-12-20 00:07 | 같은 명령 | 성공(exit 0). 00:49 재측정으로 대체 | 2.1절. 보고서 원본 `backend/app/build/perf/baseline-20261220-000737.md`(Git 밖). 측정 컨테이너는 끝나며 정리됐다 |
| 2026-12-20 00:10 | `npm run e2e:perf` (frontend) | 성공(3건 통과). 결과는 쓰지 않는다 | STOMP 대역이 구독 RECEIPT를 보내지 않아 화면이 60초 동안 6번 다시 연결했다. 대역을 고쳐 다시 쟀다 |
| 2026-12-20 00:13 | 같은 명령 | 성공(3건 통과). 00:56 재측정으로 대체(값 같음) | 2.2절. 원본 OS 임시 폴더 `yhs-e2e-perf/request-counts.md` |
| 2026-12-20 00:15 | `npm run build` (frontend, 시간 측정) | 성공. 10.4초(명령 전체, `tsc -b` 포함). Vite 번들 단계 271ms | 2.3절 |
| 2026-12-20 00:15 | `npm test` (frontend, 시간 측정) | 성공. 112 파일, 2,396건 통과. Vitest Duration 68.0초, 명령 전체 68.9초 | 2.3절. 직전에 `npm ci`로 의존성을 lockfile과 맞췄다(로컬 `node_modules`에 `@stomp/stompjs`가 없어 타입 검사가 실패했다) |
| 2026-12-20 00:17~00:27 | `./gradlew :app:perfBaseline --args="--serve=600"` + 실측용 Caddy 컨테이너(`compose.yml` + `compose.device.yml`, caddy만) | 3장 | 노출 경계 실측. 실측 뒤 Caddy 컨테이너를 멈췄다(삭제 안 함) |
| 2026-12-20(00:20 무렵) | `./gradlew :app:bootWar` 뒤 `jar tf` | 성공. WAR의 설정 파일은 `WEB-INF/classes/application.yml` 하나이고 `application-perf.yml`·`perfload`·`chatload` 항목 없음 | 측정용 프로파일이 운영에서 켜지지 않음(RF-D012 (3)) |
| 2026-12-20 00:24 | `./gradlew :app:test --tests "perfload.PerfProfileIntegrationTest" --tests "*SecurityChainIntegrationTest" --tests "*LiveStreamingApplicationTests" --tests "*ModuleBoundaryTest"` | 성공. 8 + 15 + 3 + 17건 통과 | 기본 프로파일의 Actuator 정책(G-D011)·보안 체인·모듈 경계가 그대로인지 확인 |
| 2026-12-20 00:28 | `python -I .claude/harness/tools/docs_lint.py` | 실패(종료 코드 1). 오류 321. RF-01 전(`origin/main` 문서) 311 | 늘어난 10건은 모두 "알 수 없는 접두어 ID"다: `RF-D###` 8건(backend/README·docs/INDEX·chat·comment·streaming PROGRESS·donation decisions), streaming PROGRESS의 `FE-T100`·`FE-T103` 2건(FE 접두어는 기존에도 같은 오류). 검사기는 RF 접두어와 `docs/refactoring/` 폴더를 모르므로 이 폴더는 검사 대상 밖이다. 검사기는 고치지 않았다(④ 조건) |
| 2026-12-20 00:31~00:35 | `./gradlew :app:perfBaseline --args="--serve=900"` + 실측용 Caddy 컨테이너 재시작 | 3장(같은 PC 컨테이너의 인증 요청 범위, 토큰 잔존 검색) | RF-D014 조건 확인. 끝난 뒤 서버 작업을 멈추고 실측용 Compose 프로젝트(컨테이너 1·Volume 2·네트워크 1, 다른 프로젝트와 공유 없음 확인)를 `down -v`로 지웠다 |
| 2026-12-20 00:36 | `./gradlew :app:test --tests "perfload.PerfProfileIntegrationTest"` (`application-perf.yml` 주석 추가 뒤) | 성공. 8건 통과 | |
| 2026-12-20 00:37 | `./gradlew :app:compileLoadTestJava :app:test` (00:24와 같은 4개 테스트 클래스) | 성공. 8 + 15 + 3 + 17건 통과 | S5 검증 |
| 2026-12-20 00:49 | `./gradlew :app:perfBaseline --args="--warmup=50 --measure=300 --server-env=…(메일 호스트 이름 2개)"` | 성공(exit 0). 기준선으로 쓴다 | S6 지적 반영 뒤 재측정: 측정 서버 종료 대기·로그 실패 원인 보존, 로그인·OTP 확인·refresh의 요청당 SQL 수, 통계 명령 자체 SQL 확인([RF-D015](decisions.md#1-확정-결정)). 보고서 `backend/app/build/perf/baseline-20261220-005057.md`(Git 밖). 끝난 뒤 남은 컨테이너 0 |
| 2026-12-20 00:53 | `./gradlew :app:perfBaseline --args="--serve=900 --server-env=…(메일 호스트 이름 2개) --server-env=CHAT_WEBSOCKET_ALLOWED_ORIGINS=http://127.0.0.1:4174"` + `npm run e2e:perf`(아래 환경변수) | 성공(4건 통과). 결과는 쓰지 않는다 | 로그인 상태 시나리오 첫 실행. 채팅 연결 1회가 실제로 성립했는지 결과에 남지 않아, STOMP `CONNECTED` 수신 확인을 테스트에 넣고 다시 쟀다 |
| 2026-12-20 00:56 | 같은 서버로 `npm run e2e:perf` 재실행 | 성공(4건 통과). 01:39 재측정으로 대체(비로그인 3개를 실제 Backend로 바꿈, 값 같음) | 실제 Backend 시나리오 값은 첫 실행과 같다. 끝난 뒤 서버 작업을 멈췄고 남은 컨테이너 0 |
| 2026-12-20 01:00 | `./gradlew :app:compileLoadTestJava :app:test`(00:24와 같은 4개 테스트 클래스), FE `tsc -p tsconfig.e2e.json`·`eslint`(측정 파일), `docs_lint` | 성공. 8 + 15 + 3 + 17건 통과, 타입·lint 오류 0. docs_lint 오류 321(00:28과 같은 목록, 새 오류 없음) | S6 지적 반영 뒤 S5 재검증 |
| 2026-12-20 01:31 | `./gradlew :app:build` | 성공(BUILD SUCCESSFUL in 17m). App 테스트 결과 1179건, 실패·오류·건너뜀 0 | Commit 직전 App build |
| 2026-12-20 01:36 | `./gradlew :app:perfBaseline --args="--serve=1500 --server-env=CHAT_WEBSOCKET_ALLOWED_ORIGINS=http://127.0.0.1:4174"` + `npm run e2e:perf`(아래 환경변수) | 실패(3건 통과, 1건 실패). 결과는 쓰지 않는다 | 비로그인 3개를 실제 Backend로 바꾼 첫 실행([RF-D016](decisions.md#1-확정-결정)). 로그인 시나리오가 "로그인 중…"에서 멈췄다. 이 PC에 필요한 메일 호스트 이름 2개를 `--server-env`로 주지 않은 실행 조건 누락이다(00:53·00:56은 줬다). 서버를 멈추고 같은 조건으로 다시 띄웠다 |
| 2026-12-20 01:39 | `./gradlew :app:perfBaseline --args="--serve=1500 --server-env=…(메일 호스트 이름 2개) --server-env=CHAT_WEBSOCKET_ALLOWED_ORIGINS=http://127.0.0.1:4174"` + `npm run e2e:perf`, FE `tsc -p tsconfig.e2e.json`·`eslint`(측정 파일) | 성공(4건 통과, 1.9m). 타입·lint 오류 0. 기준선으로 쓴다 | 2.2절. 네 시나리오 모두 실제 Backend. 비로그인 값은 대역 응답 측정(00:56)과 같다. 비밀번호·OTP 출력 0건. 끝난 뒤 서버 작업을 멈췄고 남은 컨테이너 0. Backend 코드·설정은 바뀌지 않아 `:app:build`(01:31)는 다시 돌리지 않았다 |
| 2026-12-20 01:47 | FE `tsc -p tsconfig.e2e.json`·`eslint`(측정 파일), 문서 링크 검사, `docs_lint` | 성공. 타입·lint 오류 0, 링크 문제 0. docs_lint 오류 321(00:28과 같은 목록, 새 오류 없음) | RF-D016 반영 뒤 영향 범위 S5 재검증. Backend 코드·설정은 01:31 `:app:build` 뒤 바뀌지 않았다 |
| 2026-12-20 02:38 | `./gradlew :app:test --tests "perfload.PerfServerEnvGuardTest"`, `--tests "perfload.PerfMetricParseTest"` | red 확인: 13건 중 12건, 3건 중 2건 실패(거부해야 할 키를 받음, 비정상 응답·통계 누락을 0으로 바꿈) → 구현 뒤 16건 통과 | Bot 리뷰 반영([RF-D017](decisions.md#1-확정-결정) (1)(3)). 테스트를 먼저 쓰고 지금 동작으로 실패를 확인했다 |
| 2026-12-20 02:41 | `./gradlew :app:perfBaseline --args="--warmup=50 --measure=300 --server-env=…(메일 호스트 이름 2개, 허용 목록)"` | 성공(BUILD SUCCESSFUL in 2m 2s). 확인 실행으로 쓰고 2.1절 기준선(00:49)은 바꾸지 않는다 | 지표 수집 실패 처리·응답 제한 시간 반영 뒤. 관리 포트 지표를 모두 정상으로 읽었다(HikariCP 대기 0, 최대 풀 10). 요청당 SQL 수는 00:49와 모두 같고, p50·p95는 실행 간 변동 범위다(예: 목록 첫 페이지 8.2·11.1ms, refresh 12.8·16.4ms). 보고서 `backend/app/build/perf/baseline-20261220-024115.md`(Git 밖). 남은 컨테이너 0 |
| 2026-12-20 02:44 | 측정 서버(`--serve`, 허용 목록 인자 3개) + `npm run e2e:perf`(전체) → 로그인 spec만 → 비로그인 spec만 | 전체 4건 통과, 비로그인만 3건 통과. 로그인 spec만 실행은 실패(결과 쓰지 않음). 보고서는 세 실행 모두 새로 만들어졌다(실행 시각 갱신, 그 실행의 시나리오만 들어감) | 보고서 초기화를 실행 단위 globalSetup으로 옮긴 확인. 로그인 단독 실패 원인: 직전 전체 실행과 같은 계정으로 60초 안에 다시 로그인해 OTP 재발급 간격([MB-D015](../member/decisions.md#1-확정-결정))에 걸림(직접 요청으로 같은 계정 곧바로 재로그인 429 `AUTH_OTP_RATE_LIMITED`, 다른 계정 200 확인) |
| 2026-12-20 02:50 | 같은 서버로 로그인 spec만(최근 로그인한 계정) → 로그인 spec만(다른 계정) → 전체(다른 계정), FE `tsc`·`eslint` | 첫 실행은 의도한 실패(로그인 응답 Expected 200, Received 429). 둘째 1건 통과(24.4s), 셋째 4건 통과(1.8m), 값 6·38·18·20(01:39와 같음). 타입·lint 오류 0. 비밀번호·OTP 출력 0건. 서버 작업을 멈췄고 남은 컨테이너 0 | 로그인 spec이 로그인 응답 상태를 확인해 원인이 보이게 실패하도록 고침. 연달아 실행할 때 시드 계정을 바꾸라는 안내를 spec 머리말에 적음 |
| 2026-12-20 02:53 | `./gradlew :app:compileLoadTestJava :app:test --tests "perfload.*"` + SecurityChain·App·ModuleBoundary | 성공. 3 + 8 + 13 + 15 + 3 + 17건 통과 | Bot 리뷰 반영 뒤 영향 범위 재검증 |
| 2026-12-20 02:55 | 문서 링크 검사, `docs_lint` | 링크 문제 0. docs_lint 실패(종료 코드 1), 오류 323: 00:28 목록에서 2건 늘었다. 둘 다 `docs/comment/PROGRESS.md`에 새로 쓴 FE 접두어 참조(02:57 S6 반영 뒤 `FE-U15`, 다시 검사해 같은 2건)의 "알 수 없는 접두어 ID"로, 같은 파일의 FE 접두어 참조에 이미 있는 유형이다. 검사기는 고치지 않았다 | Bot 리뷰 반영 뒤 |
| 2026-12-20 02:57 | 자체 리뷰(S6) 반영 뒤 `./gradlew :app:compileLoadTestJava :app:test --tests "perfload.*"`(3개 클래스), FE `tsc`·`eslint` | 성공. 3 + 8 + 13건 통과, 타입·lint 오류 0 | OTP 대기의 메일 검색도 남은 마감 시간을 넘지 않게 함, 허용 목록을 "값 제한 없음"·"정해진 값" 두 상수로 나눔 |
| 2026-12-20 02:58 | `./gradlew :app:perfBaseline --args="--server-env=SPRING_DATASOURCE_URL=…"` | 의도한 실패(BUILD FAILED in 4s): `IllegalArgumentException: --server-env로 바꿀 수 없는 설정이다(허용: …): SPRING_DATASOURCE_URL`. 컨테이너·서버를 만들기 전에 끝남(남은 컨테이너 0) | [RF-D017](decisions.md#1-확정-결정) (3) 실제 실행 확인 |
| 2026-12-20 02:58 | `./gradlew :app:perfBaseline --args="--warmup=50 --measure=300 --server-env=…(메일 호스트 이름 2개)"` | 성공(BUILD SUCCESSFUL in 1m 53s). 로그인·OTP 확인·refresh 모두 200, 요청당 SQL 수는 00:49와 같음. 확인 실행이라 2.1절은 바꾸지 않음. 남은 컨테이너 0 | OTP 대기 경로 수정 뒤 실제 로그인 경로 확인 |
| 2026-12-20 03:05 | 문서 링크 검사, `docs_lint`, 공개 점검 grep | 링크 문제 0. docs_lint 실패(종료 코드 1), 오류 323: 00:28 목록 대비 늘어난 2건은 `docs/comment/PROGRESS.md`의 `FE-D199` 참조 "알 수 없는 접두어 ID"(02:55 행과 같은 유형, FE-U15 참조가 FE-D199로 바뀜). 비밀 값·내부 IP 0건 | FE-D199 기록(FE-U15 Q1=a) 뒤 |
| 2026-12-20 03:21 | `./gradlew :app:build` | 성공(BUILD SUCCESSFUL in 16m 45s). App 테스트 결과 파일 107개 모두 이번 실행, 실패·오류 0 | Bot 리뷰 반영 커밋 전 App build |
| 2026-12-20 15:15 | 부모 환경에 `management.server.address=0.0.0.0`을 두고 `./gradlew :app:perfBaseline --args="--serve=120 --server-env=…(메일 호스트 이름 2개)"`, `netstat` | 재현: 관리 포트가 `0.0.0.0`·`[::]`에 열렸다(앱 포트는 127.0.0.1) | 2차 Bot 리뷰 확인(고치기 전, bff8c0e). 접두사 차단이 점 표기 키를 놓쳤다 |
| 2026-12-20 15:18 | 부모 환경에 `spring.datasource.url=…:1/elsewhere`, `--serve=30` | 우회 안 됨: 서버가 측정용 DB로 떴다 | 도구가 넣는 `SPRING_DATASOURCE_URL`이 같은 속성에서 우선했다 |
| 2026-12-20 15:19 | 부모 환경에 `spring.datasource.hikari.jdbc-url=…:1/elsewhere`, `--serve=30` | 재현: 서버가 그 주소로 접속하다 실패(`Connection refused`, "서버가 답하지 않는다") | 경쟁하는 값이 없는 다른 키 이름으로는 DB 대상이 바뀐다. Redis `spring.data.redis.url`도 같은 구조(실행 안 함) |
| 2026-12-20 15:20 | `./gradlew :app:test --tests "perfload.PerfHttpTimeoutTest"` | red: 지금 동작(`HttpRequest.timeout`만)으로 헤더 뒤 본문이 멈춘 응답에서 5초 안에 끝나지 않음 → 구현 뒤 통과. 인터럽트 테스트는 인터럽트 분기의 취소를 지운 변형에서 실패("연결이 끊긴다"), 되돌린 뒤 3건 통과 | [RF-D018](decisions.md#1-확정-결정) (1). 서버 쪽에서 이어 쓰기가 실패하는 것으로 요청 취소를 확인한다 |
| 2026-12-20 15:21 | `./gradlew :app:test --tests "perfload.PerfServerIsolationTest"` → `--tests "perfload.*"` | red: 3건 모두 실패(점 표기 키가 남음, 고정 인자 없음) → 구현 뒤 perfload 5개 클래스 3 + 3 + 8 + 13 + 3건 통과 | [RF-D018](decisions.md#1-확정-결정) (2)(3) |
| 2026-12-20 15:22 | 부모 환경에 관리 주소·Hikari jdbc-url·Redis URL·메일 호스트 우회 값 4개를 두고 `--serve=60`, `netstat` | 앱·관리 포트 모두 `127.0.0.1`에만 열림 | 고친 뒤 15:15·15:19 재현 조건 확인 |
| 2026-12-20 15:23 | 같은 우회 값 4개를 둔 채 `./gradlew :app:perfBaseline --args="--warmup=50 --measure=300 --server-env=…(메일 호스트 이름 2개)"` | 성공(BUILD SUCCESSFUL in 1m 53s). 로그인(OTP 메일)·refresh(Redis 요청당 15.02회)·공개 조회 모두 200, 요청당 SQL 수는 00:49와 같음. 서버 로그에 우회 대상 접속 0건. 확인 실행이라 2.1절은 바꾸지 않음. 남은 컨테이너 0 | DB·Redis·SMTP가 측정용 저장소를 쓴 것을 실제 경로로 확인 |
| 2026-12-20 15:26 | 측정 서버(`--serve`, 허용 목록 인자 3개) + `npm run e2e:perf`(전체) | 4건 통과(2.0m), 값 6·38·18·20(01:39와 같음). 비밀번호·OTP 출력 0건 | 환경을 허용 목록으로 바꾼 뒤 FE 측정 확인 |
| 2026-12-20 15:46 | `./gradlew :app:compileLoadTestJava :app:test --tests "perfload.*"` + SecurityChain·App·ModuleBoundary, 문서 링크 검사, `docs_lint`, 공개 점검 grep | 성공. perfload 3 + 3 + 8 + 13 + 3건, 15 + 3 + 17건 통과. 링크 문제 0. docs_lint 실패(종료 코드 1), 오류 323(03:05와 같은 목록, 새 오류 없음). 비밀 값·내부 IP 0건 | 2차 Bot 리뷰 반영 뒤 S5 재검증 |
| 2026-12-20 15:48 | 실행 폴더에 `app/config/application.yml`(`spring.data.redis.url: redis://127.0.0.1:1`)을 잠시 두고 `./gradlew :app:perfBaseline --args="--warmup=5 --measure=10 --server-env=…(메일 호스트 이름 2개)"` | 재현: 실패(exit 1). 로그인이 503 `COMMON_RATE_LIMIT_UNAVAILABLE`(서버가 그 Redis로 접속). 파일은 실행 뒤 지움 | 2차 자체 리뷰(Spec) 확인. 허용 목록·인자 고정 뒤에도 실행 폴더 설정 파일로 Redis 대상이 바뀐다(`url`이 host·port보다 우선) |
| 2026-12-20 15:51 | `./gradlew :app:test --tests "perfload.*"` | red: OTP 대기 중 메일 서버가 본문을 멈추면 마감 판정 대신 `HttpTimeoutException`으로 끝남(1건 실패) → 구현 뒤 perfload 4 + 3 + 8 + 13 + 4건 통과 | [RF-D018](decisions.md#1-확정-결정) (1). 요청이 제한 시간을 넘으면 마감까지 다시 시도하고 "OTP 메일이 오지 않았다"로 끝난다 |
| 2026-12-20 15:52 | 같은 설정 파일을 둔 채 같은 명령(측정 서버를 빈 임시 작업 폴더에서 띄우도록 고친 뒤) | 성공(BUILD SUCCESSFUL in 1m 41s). 로그인·refresh 200, Redis 요청당 15.02회. 파일은 실행 뒤 지움. 임시 작업 폴더 남은 것 0, 남은 컨테이너 0 | 15:48 재현 조건 확인 |
| 2026-12-20 16:03 | 15:46과 같은 명령 | 성공. perfload 4 + 3 + 8 + 13 + 4건, 15 + 3 + 17건 통과. 링크 문제 0. docs_lint 실패(종료 코드 1), 오류 323(같은 목록). 비밀 값·내부 IP 0건 | 2차 자체 리뷰(S6) 반영 뒤 S5 재검증 |
| 2026-12-20 16:23 | `./gradlew :app:build` | 성공(exit 0). App 테스트 1203건, 실패·오류·건너뜀 0. 남은 컨테이너 0 | 2차 Bot 리뷰 반영 Commit 직전 |
| 2026-12-20 19:17 | `./gradlew :app:perfBaseline --args="--warmup=50 --measure=300 --server-env=…(메일 호스트 이름 2개)"` | 성공(BUILD SUCCESSFUL in 1m 54s). 보고서 `baseline-20261220-191715.md`. 측정 전후 소스 해시 같음, 남은 컨테이너 0 | 2.1절 최종 기준선 재측정([RF-D018](decisions.md#1-확정-결정) (4)). 측정 소스는 2.1절 표. FE·Chat SEND는 반복하지 않음 |

RF-02(#217, 브랜치 `feature/217-refactoring-module-boundary`, 기준 `origin/main` dcc162a). TDD 순서대로 적는다. 시각은 KST이고, 20:25
이전 행은 시각을 따로 남기지 않았다.

| 시각 | 명령 | 결과 | 비고 |
| --- | --- | --- | --- |
| 2026-12-20(20:25 이전) | `./gradlew :app:test --tests "*ModuleBoundaryTest"` | 실패(의도한 RED). 24건 중 2건: 영속 Port 판정 조건이 비어 기대 11개를 못 찾음, 위반 대상에서 예외 없음 → 판정 구현 뒤 24건 통과 | 공개 API·계층 규칙은 처음부터 통과(현재 위반 0, fixture로 금지 판정 확인). GL-T019 |
| 2026-12-20(20:25 이전) | `:modules:global:test --tests "*PageArgsTest"`, `:modules:member:test --tests "*AdminMemberQueryServiceTest"` | RED: 골격(예외)으로 10건 실패, 관리자 문구 테스트 9건 중 1건 실패 → 구현·교체 뒤 통과 | GL-T025. 컴파일 실패는 RED로 치지 않고 골격을 둔 뒤 확인 |
| 2026-12-20(20:25 이전) | `:modules:global:test --tests "*ProblemResponsesTest"` | RED 2건 실패(골격) → 구현 뒤 1건 실패: 테스트가 `type`을 `about:blank`로 기대했으나 Spring이 만든 값은 null | 테스트 기대를 "바꾸기 전 조립(`forStatus`)과 같은 값"으로 고쳐 통과. 구현은 바꾸지 않음. GL-T026 |
| 2026-12-20(20:25 이전) | 모듈 특성 테스트 4개 클래스(broadcast·comment·member·chat, 6건) | 교체 전 코드에서 통과 → `ProblemResponses`로 교체 뒤 같은 테스트와 global·member·broadcast·comment·chat 모듈 테스트 통과 | 응답 필드·값·순서 동일 확인(④ Q3) |
| 2026-12-20(20:25 이전) | `:modules:broadcast:test --tests "*BroadcastReconciliationRunnerTest"` | RED 6건 중 1건: `stop()`이 진행 중 작업 완료 전에 돌아옴 → 종료 대기 추가 뒤 통과 | BC-T069, RF-F08 |
| 2026-12-20(20:25 이전) | `:app:test --tests "*SecurityFilterChainOrderIntegrationTest"` | 통과(특성 테스트). MediaMTX 체인 순서를 +110 → +90으로 잠시 바꾸면 2건 모두 실패, 원복 뒤 diff 없음 | GL-T027, 운영 코드 변경 없음 |
| 2026-12-20(20:25 이전) | `:modules:streaming:test --tests "*ConnectionIdsTest"` → `:modules:streaming:test` | RED 17건(골격) → 세 함수 교체 뒤 streaming 테스트 전체 통과 | ST-T061. 기존 발행 인가·신호 테스트가 거부·대문자 조건을 함께 확인 |
| 2026-12-20 20:25~20:34 | `./gradlew :modules:global:test :modules:member:test :modules:broadcast:test :modules:comment:test :modules:chat:test :modules:streaming:test`, 이어서 `:app:test`(관련 22개 클래스: `ModuleBoundaryTest`, 보안 체인 2개, OpenAPI 5개, broadcast·comment·chat·member API 통합 14개) | 성공. global 136, member 632, broadcast 259, comment 138, chat 545, streaming 649, app 326건. 실패·오류·건너뜀 0. 남은 컨테이너 0 | 전체 `:app:build`는 Commit 직전에 실행 |
| 2026-12-20(20:50경) | S6 리뷰 반영 뒤 `:modules:global:test :modules:streaming:test`, `:app:test`(`ModuleBoundaryTest`, `ChatHistoryApiIntegrationTest`, `PasswordChangeApiIntegrationTest`, `BroadcastMutationTransactionIntegrationTest`, `SecurityChainIntegrationTest`) | 성공. global 136, streaming 649, app 88건. 실패·오류 0. 남은 컨테이너 0 | 통합 테스트 3개에 `application/problem+json` 확인을 더함(바꾸기 전에도 같은 동작이라 RED 없음, GL-T026) |
| 2026-12-20(21:00경) | S10·S7 뒤 G-D025 (2)·audit 기록을 마치고 `:modules:global:test :modules:streaming:test :modules:member:test :modules:broadcast:test :modules:comment:test :modules:chat:test`, `:app:test`(20:50경과 같은 5개 클래스) | 성공. member 632, broadcast 259, comment 138, chat 545건 실행, 실패·오류 0. global·streaming·app 테스트는 입력이 20:50경 실행과 같아 UP-TO-DATE(다시 실행하지 않음) | 문서만 바뀐 뒤의 재확인(S5) |
| 2026-12-20 21:04~21:21 | `./gradlew :app:build` (Commit 직전) | 성공(BUILD SUCCESSFUL 17분 11초). app 테스트 110개 클래스 1,212건, 실패·오류·건너뜀 0. 남은 컨테이너 0 | clean·전체 build 미실행(메모리 빌드 정책) |
| 2026-12-20 21:35~21:39 | CodeRabbit 리뷰 반영: `BroadcastReconciliationRunnerTest.stopWaitsForTheRunningStepToFinish`를 고정 300ms 대기에서 해제 latch·별도 스레드 `stop()`·종료 대기(`TIMED_WAITING`) 확인으로 바꾼 뒤 `:modules:broadcast:test --tests "*BroadcastReconciliationRunnerTest"` | 운영 코드 그대로 통과 → `setAwaitTerminationSeconds`를 잠시 지우면 6건 중 1건 실패(의도한 RED, "작업이 해제되기 전에는 stop()이 돌아오지 않고 종료를 기다린다") → 되돌려 통과(운영 코드 diff 0). 같은 테스트 10회 반복 실패 0. 이어서 `:modules:broadcast:test --rerun` 259건 통과, `:app:build` UP-TO-DATE 성공(테스트만 바뀌어 App 입력 변화 없음). 남은 컨테이너 0 | BC-T069. 모든 대기에 제한 시간, 실패해도 `finally`에서 해제·정리 |

RF-03(#219, 브랜치 `feature/219-refactoring-member-broadcast-integrity`, 기준 `origin/main` cccaf46). TDD 순서대로 적는다. 시각은
따로 남기지 않았고(2026-12-20 밤, KST) 행 순서가 실행 순서다.

| 시각 | 명령 | 결과 | 비고 |
| --- | --- | --- | --- |
| 2026-12-20 | `./gradlew :modules:member:test --tests "*MemberProfileServiceTest"` | RED 2건(불일치에 예외 없음, 정지 회원이 불일치보다 먼저 403) → 서비스 구현 뒤 14건 통과 | MB-T145 |
| 2026-12-20 | `./gradlew :app:test --tests "*MemberProfileApiIntegrationTest"` | RED 15건 중 3건(409 기대에 403, 필드 없는 요청 400 기대에 200, 불일치 409 기대에 200) → DTO·Controller 뒤 15건 통과, 같은 실행에서 `MemberOpenApiIntegrationTest` 5건 통과 | MB-T145 |
| 2026-12-20 | `./gradlew :modules:broadcast:test --tests "*BroadcastServiceCreateTest" --tests "*BroadcastCreateRequestTest"` | RED 39건 중 2건(서비스 불일치 미거부, DTO 필수 검증 없음). 시그니처만 넓힌 골격에서 실행 | BC-T079 |
| 2026-12-20 | `./gradlew :app:test`(`BroadcastApiIntegrationTest`·`ManageBroadcastSecurityIntegrationTest`·`ManageBroadcastRenderingIntegrationTest`·`BroadcastOpenApiIntegrationTest`·`MemberOpenApiIntegrationTest`·`BroadcastCreateLockTimeoutIntegrationTest`·`BroadcastMemberStatusRaceIntegrationTest`) | RED 78건 중 26건(검증 없음, 등록 폼에 숨은 필드 없음, OpenAPI 미갱신) | BC-T079·T080 |
| 2026-12-20 | `./gradlew :modules:broadcast:test :modules:member:test` | 성공(두 모듈 전체) | 구현 뒤 |
| 2026-12-20 | `./gradlew :app:test`(위 7개 + `MemberProfileApiIntegrationTest`·`LogoutAllApiIntegrationTest`·`WithdrawalApiIntegrationTest`·`BroadcastPublicListApiIntegrationTest`·`RedisUnavailableIntegrationTest`) | 134건 중 1건 실패: 테스트가 없는 `broadcast_events` 테이블을 조회 → 그 단정을 지우고 `BroadcastApiIntegrationTest` 20건 통과 | 테스트 쪽 오류. 방송 이벤트는 애플리케이션 이벤트라 관리 화면 테스트가 따로 본다 |
| 2026-12-20 | `./gradlew :app:test --tests "*ExpectedMemberMismatchContractTest" --tests "*BroadcastMutationApiIntegrationTest"` | 성공. 1 + 24건 | GL-T028. 계약을 고정하는 테스트라 처음부터 통과(RED 없음) |
| 2026-12-20 | `./gradlew :modules:member:test --tests "*RedisMemberAuthStateRevokerTest"` | 성공. 14건 | MB-T146(RF-F22). 지금 구현이 적절한지 판정하는 테스트라 처음부터 통과(RED 없음) |
| 2026-12-20 | `./gradlew :modules:member:test --tests "*RedisOtpChallengeStoreTest"` | 성공. 30건 | MB-T147(RF-F23). 처음부터 통과(RED 없음) |
| 2026-12-20 | `./gradlew :app:test --tests "*BroadcastLifecycleConcurrencyIntegrationTest" --tests "*MemberProfileApiIntegrationTest" --tests "*BroadcastApiIntegrationTest" --tests "*ExpectedMemberMismatchContractTest"` | 성공. 23 + 15 + 20 + 1건 | RF-F21 회귀, GL-T028 범위 조정(문구 비교 제거·ProblemDetail 형식 단정) 뒤 |
| 2026-12-20 | `bash -n infrastructure/docker/streaming/smoke-device.sh` | 성공(문법 오류 없음) | 아래 smoke 범위 |
| 2026-12-20 | `./gradlew :modules:member:test :modules:broadcast:test :app:test`(관련 17개 클래스: 위 클래스 + `ModuleBoundaryTest`·`CommentCreateApiIntegrationTest`·`BroadcastMutationApiIntegrationTest`·`ExpectedMemberMismatchContractTest`·`BroadcastLifecycleConcurrencyIntegrationTest`) | 성공. member 638건, broadcast 261건, App 250건 | S5 |
| 2026-12-20 | `./gradlew :modules:member:test --tests "*RedisOtpChallengeStoreTest" :modules:broadcast:test :app:test --tests "*ManageBroadcastSecurityIntegrationTest" --tests "*ManageBroadcastRenderingIntegrationTest"` | 성공. 30 + 261 + 40건 | S6 반영 뒤 재검증(관리 화면 null 검사 제거, MB-T147 정리 단정 위치) |
| 2026-12-20 | `git fetch origin`, `git merge --ff-only origin/main` | cccaf46 → 50fc38f(RF-10 PR #222). 바뀐 파일은 `frontend/**`·`docs/frontend/**` 10개이고 이 브랜치의 미커밋 파일과 겹치지 않음 | RF-W10 Merge 선행 충족. Backend 코드 변경 없음 |
| 2026-12-20 | `./gradlew :app:build`(Commit 직전, 50fc38f + 작업 트리) | 성공(20분 12초). App 111개 클래스 1232건, 실패·건너뜀 0 | 테스트 뒤 Testcontainers 컨테이너 남지 않음 |

`smoke-device.sh` 변경(방송 생성·닉네임 변경에 `expectedMemberId`, 로그인 직후 `/api/v1/members/me`로 회원 ID 확보)은 실기기 smoke를
실행하지 않았다. 실행한 범위: 셸 문법 검사뿐. 미검증: 8절(가입·로그인·OTP 뒤 CSRF 누락 403, 정상 PATCH 200, 다른 회원 방송 송출 거부)의
실제 응답. 같은 요청 계약은 App 통합 테스트(MB-T145·BC-T079)가 실제 Backend로 확인했다.

RF-10 쪽 확인(2026-12-20, GitHub Actions 공개 API 조회): RF-10 브랜치의 E2E CI는 pull_request 실행(569675a·af15dbb, `@slow` 제외 범위)만 성공했고 workflow_dispatch 실행은 없다. E2E-09는 `@slow`라 그 실행에 들어가지 않는다. 50fc38f의 main push E2E CI(FULL, run 50636672468)는 뒤에 성공으로 끝났다(사용자 직접 확인, 공개 API로 `Run Playwright (FULL)`·`Verify E2E result (count·scope)` 성공 조회). E2E-09는 그 커밋의 FULL 필수 목록에 있고 결과 검증 스크립트(`.github/ci/e2e_report.py`)가 필수 누락·건너뜀·실패를 실패로 판정하므로 실행·통과로 본다. 작업 로그 원문은 관리자 권한이 필요해 보지 못했다. Merge 뒤 검증이라는 한계와 예외 수용은 PROGRESS RF-W10 행에 적었다. 새 FE와 RF-03 Backend의 통합은 이 브랜치 Push 뒤 `e2e-ci` workflow_dispatch FULL로 확인한다(미실행. Merge 전 실행은 확인되지 않고, Merge 뒤 `main` 28233a7의 FULL 50641967194는 성공, [8.5절](#85-잔여-항목과-완료-판정)). RF-05(#221)는 main에 없고 main에 OpenAPI 스냅샷·생성 타입이 없으므로 이 브랜치에서 갱신하지 않는다([RF-D019](decisions.md#1-확정-결정) (3)).

RF-05(#221, Worktree `-rf05`, 브랜치 `feature/221-refactoring-fe-common-openapi`, 기준 `origin/main` cccaf46). TDD 순서대로 적는다.
시각은 KST이고, 23:00 이전 행은 시각을 따로 남기지 않았다. Commit 직전 `:app:build`는 아래에 따로 적는다.

| 시각 | 명령 | 결과 | 비고 |
| --- | --- | --- | --- |
| 2026-12-20(23:00 이전) | `npx vitest run` 대상 테스트(`responseGuards`·`requestOptions`·`authErrorCodes`·`RetryableError`) | RED(모듈·함수 없음, 값 undefined) → 구현 뒤 통과 | 1단계 |
| 2026-12-20(23:00 이전) | `npx vitest run` 전체(1단계 뒤) | 성공. 115 파일, 2,411건 | 1단계 회귀 |
| 2026-12-20(23:00 이전) | `eslintBoundaries`(위반 7건 추가)·`featureCycles` | RED(위반 7건 통과, 순환 검사 골격 2건 실패) → 통과(38건, 3건) | 2단계, FE-D201 |
| 2026-12-20(23:00 이전) | `:app:test --tests "*OpenApiSnapshotTest"` | RED(스냅샷 없음) → `:app:openApiSnapshot` 두 번 결과 바이트 동일 → 통과, 다시 실행하면 UP-TO-DATE. 스냅샷 제목만 바꾸면 다시 실행돼 첫 차이 줄과 함께 실패하고 파일은 바뀌지 않음 → 되돌리면 통과 | 3단계, RF-D020 |
| 2026-12-20(23:00 이전) | `npm install --save-dev --save-exact openapi-typescript@7.13.0`(overrides 적용), `npm ci`(플래그 없음), `npm ls --all`, `npm audit` | 성공. lockfile 기존 패키지 버전 변경 0, 추가 25. audit 10건(moderate 9, critical 1)으로 전과 같음. critical은 `cross-spawn` 7.0.6(eslint 개발 의존성, 번들 미포함) | FE-D202 |
| 2026-12-20(23:00 이전) | `npx vitest run scripts/generateApiTypes.test.ts` | RED(생성 파일 없음) → `npm run api:generate` 뒤 4건 통과. 두 번 생성 결과 바이트 동일. 생성 파일을 바꾸면 실패하고 검사는 파일을 바꾸지 않음 | 3단계 |
| 2026-12-20 23:00 | `:app:test --tests "*OpenApiEnabledIntegrationTest" --tests "*BroadcastOpenApiIntegrationTest" --tests "*BroadcastApiIntegrationTest.anonymousCanReadDetail"` | RED 2건: 응답 스키마 required 누락(22개 record 전부), `BroadcastResponse.required` 없음. 실제 응답 null 키 검사는 통과(기존 동작) | RF-D021 |
| 2026-12-20(23:05경) | 응답 record 22개 어노테이션 뒤 `:app:openApiSnapshot`, `:app:test --tests "*OpenApi*" --tests "*BroadcastApiIntegrationTest"` | 1건 실패: `OpenApiSnapshotTest`가 다른 OpenAPI 테스트와 같은 JVM에서 돌면 키 순서가 달라짐(단독 실행은 통과) | 의도하지 않은 실패, S4 |
| 2026-12-20(23:10경) | `:app:test --tests "*OpenApiSnapshotTest" --tests "*MemberOpenApiIntegrationTest"` | 재현(키 순서만 다름). 원인: springdoc 3.1.1이 swagger-core JVM 공용 매퍼를 써서 출력 정렬 설정이 문맥끼리 섞임. 테스트 쪽 키 정렬 정규화 회귀 테스트 RED(컴파일 실패) → 구현 | S4 |
| 2026-12-20 23:12~23:16 | `:app:openApiSnapshot` → 위 두 클래스 → `:app:test --tests "*OpenApi*" --tests "*BroadcastApiIntegrationTest"` → `:app:openApiSnapshot` 다시 | 성공. 11개 클래스 65건 통과(실패 0). 두 번 만든 스냅샷 바이트 동일 | |
| 2026-12-20(23:17경) | `npx tsc -b --noEmit`(응답 모델 적합성 테스트 `src/test/restContract.test.ts`) | RED(`shared/api/contract` 없음) → 통과. 보정 전 생성 타입으로 바꾸면 12건 오류(필드가 선택으로 나와 같지 않음) → 되돌리면 0건 | 4단계 |
| 2026-12-20(23:19경) | `npx eslint .`, `npx vitest run` 전체 | 성공. 118 파일, 2,434건 | 4단계 뒤 |
| 2026-12-20 23:20~23:23 | `npm run build` 3회(명령 전체 시간은 2회 측정), `npm test` 1회(Node v24.19.0, 측정 시간) | 빌드 성공. 명령 전체 12.0~13.0초(기준선 10.4초), Vite 번들 386ms. JS 595.82kB(gzip 186.06kB, 기준선 597.09kB), CSS 14.73kB, `dist` 601KB. 테스트 118 파일 2,434건, Vitest Duration 70.6초(기준선 68.0초, 112 파일) | 2.3절 기준선과 비교. 빌드 시간 차이는 아래 23:40 행에서 같은 PC·같은 시각 비교로 확인했다 |
| 2026-12-20 23:40~23:45 | `npm run build`를 HEAD(cccaf46) 사본과 RF-05 작업본에서 번갈아 3회씩(같은 `node_modules`, Node v24.19.0) | HEAD 17.2·14.9·13.9초(Vite 331·728·356ms), RF-05 16.1·15.0·13.9초(Vite 419·375·333ms). 평균 HEAD 15.3초, RF-05 15.0초로 차이 없음 | 기준선(10.4초)보다 길어진 것은 측정 시각의 PC 부하(다른 세션의 Testcontainers 실행) 때문이고 RF-05 변경 때문이 아니다. 생성 타입 파일 단독 타입 검사는 0.04초다 |
| 2026-12-20 23:45 | 명세 정합 대조(RF-D009 (3)) | required: 응답 record 22개 전부 누락 → RF-D021로 보정. nullable: 방송 상세·내 방송·공개 목록의 상태별 시각·설명 13개 필드 누락 → 보정(이미 표시된 6개는 그대로). Enum: 생성 타입과 FE 모델의 열거값이 같다(`restContract.test.ts` 동일·대입 검사). FE가 좁힌 것은 공개 목록 상태(LIVE·INTERRUPTED), 종료 응답(ENDED), 가입 응답(PENDING), 프로필 계정 상태(WITHDRAWN 제외)이고, 프로필 role만 FE가 넓다(string, 기존 Parser 동작 유지). 오류 응답: 공통 `ProblemDetail` 스키마와 엔드포인트별 오류 응답 참조는 기존 모듈 OpenAPI 테스트가 보고, FE 오류 처리는 생성 타입을 쓰지 않는다(`ApiFailure` 정규화 유지). API 동작·계약 변경 필요 항목 없음 | 4단계 |
| 2026-12-20 23:45 | 타입 이전 작업량(RF-D009 (7)) | 생성 타입 별칭 7개(방송 상세, 댓글·댓글 페이지, 송출 준비·재생·상태, 시청자 수), 대입 검사 5개 + 프로필 1개, 요청 본문 `satisfies` 12곳(API 파일 7개). 손으로 쓴 타입으로 남긴 것: `ChatMessage`·`ChatHistoryPage`(STOMP 공유, RF-F42), 시각을 epoch ms로 바꾸는 `OtpRequired`·`WithdrawalOtpIssued`, 좁힌 모델 6개. BE는 응답 record 22개 어노테이션 | |
| 2026-12-21 00:11~00:16 | RF-03(#223)·RF-10(#222) Merge 뒤 main(28233a7) 반영: 작업 트리 백업 → 태그 stash → `git merge --ff-only origin/main` → `git stash apply --index` | 충돌 5개(PROGRESS·decisions·regression-log는 양쪽 내용 유지, `memberProfileApi.ts`는 RF-10 본문 `{ nickname, expectedMemberId }` + `satisfies`·`withSignal`, `NicknameEditor.tsx`는 RF-10 import를 공개 진입점 경로로) | RF-D020 (6) |
| 2026-12-21 00:17 | `:app:openApiSnapshot`, `npm run api:generate`, `npx tsc -b --noEmit`, `npx eslint .` | 성공. 스냅샷에 `NicknameUpdateRequest`·`BroadcastCreateRequest`의 `expectedMemberId`(required)가 들어감. 닉네임 요청 본문 `satisfies` 통과(임시 확장 타입·`satisfies` 제거 없음) | RF-D019 (3) |
| 2026-12-21 00:18~00:20 | `npx vitest run`, `npm run build` | 성공. 118 파일, 2,442건(RF-10 테스트 포함). 빌드 성공 | |
| 2026-12-21 00:20~00:27 | `:app:test --tests "*OpenApi*" --tests "*Broadcast*" --tests "*Nickname*" --tests "*ModuleBoundaryTest"` | 성공. 48개 클래스 376건, 실패·오류 0(RF-03 예상 memberId 검증 테스트 포함) | |
| 2026-12-21 00:40 | (red) `:app:compileTestJava --rerun`, `:app:dependencies --configuration testCompileClasspath` | 경고 `unknown enum constant RequiredMode.REQUIRED` 24건(이유 `class file for io.swagger.v3.oas.annotations.media.Schema$RequiredMode not found`). testCompileClasspath에 swagger·springdoc 0건. `:app:compileJava`는 0건(앞 측정) | RF-D021 (7) |
| 2026-12-21 00:42 | app `testCompileOnly(libs.springdoc.openapi.starter.webmvc.ui)` 추가 뒤 `:app:compileTestJava --rerun` | 성공, 경고 0건(enum 경고 0, 전체 warning 0). testCompileClasspath에 `swagger-annotations-jakarta:2.2.55`(springdoc 3.1.1 전이) | 경고 억제 옵션 없음 |
| 2026-12-21 00:44 | 추가 전후 `:app:dependencies` 비교(`runtimeClasspath`, `testRuntimeClasspath`, `compileClasspath`) | 세 구성 출력이 바이트 단위로 같음. 모듈 `build.gradle.kts`·`libs.versions.toml` diff 0 | 운영·런타임·공개 범위 무변경 |
| 2026-12-21 00:50~00:58 | S5 재검증(S6 반영·main 반영·의존성 추가 뒤): `npm run lint`, `npm run typecheck`, `npm run api:generate`(전후 sha256), `npx vitest run`, `npm run build` | 성공. lint·typecheck rc 0, 생성 파일 해시 같음(02236b43…), 118 파일 2,442건 통과, build rc 0 | |
| 2026-12-21 00:46~01:05 | Commit 직전 `:app:build` | 성공(18분 46초). app 테스트 112개 클래스 1,236건, 실패·오류·건너뜀 0. `unknown enum constant` 경고 0 | |
| (Merge 전 기록) | 최종 FE E2E: `e2e-ci` workflow_dispatch FULL(최종 커밋 기준, 사용자 실행) | **Merge 전 미실행**(수동 실행 이력 없음, 2026-12-23 공개 API 조회). Merge 뒤 `main` 8a5387a push의 E2E FULL은 성공(실행 50681401429). 원래 조건과의 차이는 [8.5절](#85-잔여-항목과-완료-판정) | FE-D044 (3). RF-10의 Merge 전 FULL 기록 누락을 반복하지 않는다 |

RF-04(#224, 브랜치 `feature/224-refactoring-be-performance`, 기준 `origin/main` 28233a7). 시각은 KST, 시각이 없는 행은 행 순서가 실행 순서다.
측정 결과와 판정은 5장이다. 측정 보고서·집계 원본은 `backend/app/build/perf/`(Git 밖)에 있다. 측정 소스 digest는 HEAD와 backend 아래
바뀐 파일(측정 도구 포함)의 blob 해시로 만든 SHA-256 앞 16자리이고, 보고서마다 파일별 해시가 함께 있다.

| 시각 | 명령 | 결과 | 비고 |
| --- | --- | --- | --- |
| 2026-12-21 | `./gradlew :app:test --tests "perfload.*" --tests "chatload.*"`(PerfStats·PlanLog·RedisMonitor·PerfRf04Main 인자 테스트 추가 뒤) | RED 확인 뒤 구현, 통과 | 측정 도구 확장. `ScheduledTaskTracker`·`LoadEnvironment` auto_explain·`PerfServerMain` 변경(cleanup·sched·main)은 테스트보다 먼저 구현했다(TDD 위반, 뒤에 테스트로 누락 검증) |
| 2026-12-21 | `./gradlew :app:test --tests "chatload.LoadEnvironmentPlanLoggingTest"` | 실패(의도하지 않은 실패): 설정 다시 읽기 직후 이미 열린 연결에서 `auto_explain.log_min_duration`이 -1. 20회 중 5번째에서 재현 | 원인 두 가지: 명령줄 `-c auto_explain.log_min_duration`이 `ALTER SYSTEM`보다 우선, `pg_reload_conf()` 반영 시점 경합. 명령줄 값을 빼고 새 연결에서 값이 보일 때까지 기다리도록 고친 뒤 연결 재사용 없이 3회 × 50회 통과. 바인딩 값 설정 누락 변이로 테스트가 실패하는 것을 확인하고 되돌림(해시 일치) |
| 2026-12-21 06:51 | `./gradlew :app:test --tests "perfload.*" --tests "chatload.*" --rerun` | 성공. 183건(chatload 120, perfload 63) | |
| 2026-12-21 | `./gradlew :app:test --tests "perfload.PlanCaptureTest"` | RED 6건 → 구현 뒤 통과 | R2 Q1 조건(계획 수집 중 허용 묶음만, 인증 요청 차단, 보고서 상수 제거) |
| 2026-12-21 06:56~07:07 | `./gradlew :app:perfRf04 --args="… --quick"`(list E1·cleanup M1·f52·refresh·concurrency E1·scheduler-1) | 성공. 결과는 쓰지 않는다(`build/perf/rf04-preliminary/`로 옮김) | 예비 실행. 찾은 결함: 메일 대상 미설정, git 출력 첫 경로 잘림, 첫 변형 JIT 불리(변형 전 서버 예열 추가), 긴 문장 정규식 StackOverflow. 고친 것마다 테스트 추가 |
| 2026-12-21 07:10:42~08:42:14 | `./gradlew :app:perfRf04`(list E1·E2, cleanup M1~M3, f52, refresh, concurrency E2, scheduler-1·2) × 5회 | 성공. 50개 모두 exit 0. 집계 `rf04-aggregate-20261221-084228.md`, digest 976ad8855bc27fa4 | 본 측정. 첫 시도(07:09)는 PowerShell 5.1 BOM 문제로 측정 전에 실패. 측정 중 backend 소스 수정·테스트·빌드 없음 |
| 2026-12-21 10:00~12:26 | `./gradlew :app:perfRf04 --args="--suite=concurrency --dist=E2 …"`(baseline·pool-5·pool-20·pool-40) × 5회, 회차마다 순서 회전 | 성공. 20개 exit 0. 집계 `rf04-pool/rf04-aggregate-20261221-122654.md`, digest 976ad8855bc27fa4 | 본 측정 baseline과 섞지 않고 따로 집계 |
| 2026-12-21 | `./gradlew :app:test --tests "perfload.PerfRf04SupportTest" --tests "perfload.PlanCaptureTest"`(`--suite=trgm` 추가) | RED 3건 → 구현 뒤 통과 | R3 Q2 추가 측정 묶음 |
| 2026-12-21 12:30~12:40 | `./gradlew :app:perfRf04 --args="--suite=trgm --dist=E2 …"` × 5회 | 성공. 5개 exit 0. 집계 `rf04-trgm/rf04-aggregate-20261221-124243.md`, digest fdc86786df38bf8f | c2 마이그레이션을 만들기 전(c2 없는 상태). 예비 실행 1회(53초)는 `rf04-quick/`로 옮김 |
| 2026-12-21 | `./gradlew :modules:broadcast:test --tests "*BroadcastPublicListOrderIndexTest"` | RED 2건(첫 페이지는 custom 계획, 중간 페이지는 generic 계획이 선택됐고 둘 다 Sort가 있음) → 마이그레이션 `V20261221_1` 뒤 통과(두 페이지 custom·generic 모두 `Index Scan using ix_broadcasts_public_order`, Sort 없음) | BC-T081 |
| 2026-12-21 | `./gradlew :modules:broadcast:test` | 성공. 263건 | |
| 2026-12-21 | `./gradlew :app:test --tests "*SharedTaskSchedulerIntegrationTest"` | RED 1건("긴 작업이 끝나기 전에 다른 작업이 실행돼야 한다") → `spring.task.scheduling.pool.size: 2` 뒤 2건 통과 | GL-T029. 같은 fixed-delay 작업이 겹치지 않는다는 테스트는 기존 동작을 지키는 테스트라 처음부터 통과(RED 없음) |
| 2026-12-21 | `./gradlew :app:test --tests "*SharedTaskSchedulerIntegrationTest" --tests "*BroadcastMaintenanceIsolationIntegrationTest" --tests "*ChatPresenceOutageIntegrationTest" --tests "*ChatRetentionCleanupIsolationIntegrationTest"` | 성공. 2 + 1 + 2 + 1건 | 공용·전용 스케줄러를 쓰는 기존 통합 테스트 회귀 |
| 2026-12-21 | `./gradlew :app:test --tests "perfload.*" --tests "chatload.LoadEnvironmentPlanLoggingTest"` | 성공(exit 0) | |
| 2026-12-21 12:50 | `./gradlew :app:perfRf04 --args="--suite=concurrency --dist=E2 …"`(c2 적용 상태, 기본 Pool 10) × 1회 | 성공(exit 0). 보고서 `rf04-c2-concurrency/`, digest ac189d24420220fd | n=1 참고값([RF-D025](decisions.md#1-확정-결정) (5) 조건: 별도 장시간 Pool 재측정 없음) |
| 2026-12-21 13:12~13:15 | `./gradlew :modules:broadcast:test :modules:global:test :app:test --tests …`(스케줄러·격리 통합 테스트, `perfload.*`, 계획 로깅, `BroadcastPublicListApi*`, `ModuleBoundary*`) | 성공(exit 0). app 19개 클래스 108건 실행, 실패 0. broadcast·global은 앞 결과 재사용(UP-TO-DATE) | 완료 판단 전 검증. 다른 작업(RF-06)의 측정과 시간이 겹쳤다 |
| 2026-12-21 19:52~19:54 | `./gradlew :modules:broadcast:test --tests "*BroadcastPublicListOrderIndexTest" :app:compileLoadTestJava :app:test --tests "perfload.*" --tests "*SharedTaskSchedulerIntegrationTest" --tests "*LoadEnvironmentPlanLoggingTest"` | 성공(exit 0). broadcast 2건, app 14개 클래스 71건, 실패·오류 0 | 자체 리뷰 수정(주석·import·마이그레이션 주석) 뒤 재검증 |
| 2026-12-21 19:54~20:11 | `./gradlew :app:build` (Commit 직전) | 성공(BUILD SUCCESSFUL 17분 44초). app 테스트 120개 클래스 1,271건, 실패·오류 0. 남은 컨테이너 0 | clean·전체 build 미실행(메모리 빌드 정책) |
| 2026-12-21 20:17~20:37 | `./gradlew :app:build` (main 병합 커밋 6c74a07 뒤, Push 전) | 성공(BUILD SUCCESSFUL 20분 36초). app 테스트 121개 클래스 1,275건, 실패·오류 0. 남은 컨테이너 0 | RF-05(#225) 병합 반영 확인 |
| 2026-12-21(21:02~21:07 사이) | `./gradlew :app:test --tests "perfload.PerfRf04AggregateTest" --tests "perfload.ScheduledTaskTrackerTest"`(Bot 리뷰 대응 테스트 추가 뒤) | RED 4건: 같은 실행 반복 기록이 표본 4개로 셈(기대 2), 기준 중앙값 0일 때 비교 행 범위 겹침이 "-", 끝을 못 본 실행의 지연 -5000ms 생성, 독일 로캘에서 `1500,0` | PR #224 CodeRabbit 지적 |
| 2026-12-21(21:02~21:07 사이) | `./gradlew :app:compileLoadTestJava :app:test --tests "perfload.*"` | 성공(exit 0). perfload 72건, 실패 0 | 집계 실행별 요약·겹침 표시, 추적기 지연 건너뛰기·`Locale.ROOT`, 샘플러·MONITOR 실패 전달, 정리 완료 확인, 목록·pg_trgm 묶음의 채택 인덱스 제외(샘플러·MONITOR·정리·인덱스 변경은 단위 테스트 없이 컴파일로만 확인) |
| 2026-12-21 21:07 | `./gradlew :app:perfRf04 --args="--aggregate=…"`(본 측정·Pool·pg_trgm 원자료 재집계, 새 측정 없음) | 성공. 중앙값·사분위·범위·증감률 변화 없음. 바뀐 것은 기준 중앙값 0인 비교 행의 겹침 칸("-" → "겹침"), Refresh Redis 명령 n(25 → 5, 값 5·10 그대로), `-0.00` → `0.00` 표기뿐 | 판정 영향 없음 |
| 2026-12-21(21:07~21:14 사이) | `./gradlew :app:test --tests "perfload.PerfRf04FailurePathTest"`(실패 경로·인덱스 구성·전이 쓰기 인자 테스트 추가 뒤) | RED 6건: 샘플러 실패 미보관, MONITOR EOF·IOException 미전달, 정리 미완료(completed=false) 통과, 인덱스 구성 불일치 통과, `--suite=write` 거부 → 구현 뒤 `:app:compileLoadTestJava :app:test --tests "perfload.*"` 성공, perfload 80건, 실패 0 | PR #224 리뷰 대응. 기존 원자료에서 실패 징후는 없었지만(샘플러·MONITOR·정리) 기존 코드에서 실패 가능성이 없었다는 뜻은 아니다 |
| 2026-12-21 21:14~21:24 | `./gradlew :app:perfRf04 --args="--suite=list --dist=B0 --run=1"`과 `--suite=write --dist=E2 --run=1`, 각각 `--run`을 1~5로 바꿔 5회 | 성공. 10개 exit 0. 집계 `rf04-b0/rf04-aggregate-20261221-212410.md`(**대체됨**, 아래 결함), `rf04-write/rf04-aggregate-20261221-212415.md`, digest cafcd99f8a8aa4a7 | 승인 추가 측정(Q1·Q2). B0 목록은 측정 도구 결함(쓰기 비용 측정의 롤백 INSERT가 뒤 변형을 오염, none을 마지막에 잰 2·4회차 버퍼 21 → 414)이 드러나 21:34 재측정으로 대체했다. 전이 쓰기 묶음은 다른 변형의 롤백 INSERT가 없고 반복마다 표식 행을 지운 뒤 VACUUM한다. 다만 반복 사이 힙 상태가 같은지는 확인하지 않았다(측정 도구 결함 수정 전 코드로 실행) |
| 2026-12-21(21:24~21:34 사이) | `./gradlew :app:test --tests "perfload.PerfRf04FailurePathTest"`(힙 상태 확인 테스트 추가 뒤) | RED 1건 → 읽기·쓰기 측정 분리와 힙 상태 확인 구현 뒤 `:app:compileLoadTestJava :app:test --tests "perfload.*"` 성공, perfload 81건, 실패 0 | 결함 수정은 VACUUM 추가가 아니라 측정 순서 분리 |
| 2026-12-21 21:34~21:49 | `./gradlew :app:perfRf04 --args="--suite=list --dist=B0 --run=1"`과 `--dist=E1`, 각각 `--run`을 1~5로 바꿔 5회(재측정) | 성공. 10개 exit 0. 모든 변형의 힙 상태가 처음 VACUUM 직후와 같았다(B0 21/21, E1 1,106/1,106페이지). 집계 `rf04-rerun-B0/rf04-aggregate-20261221-214904.md`, `rf04-rerun-E1/rf04-aggregate-20261221-214910.md`, digest 74dbfd751a17a53f | 승인 재측정(B0·E1 목록만). B0 none 414 버퍼와 E1 COUNT 순서별 편차가 없어졌다 |
| 2026-12-21 21:53~21:55 | `./gradlew :modules:broadcast:test --tests "*BroadcastPublicListOrderIndexTest" :app:compileLoadTestJava :app:test --tests "perfload.*" --tests "*SharedTaskSchedulerIntegrationTest" --tests "*LoadEnvironmentPlanLoggingTest" --rerun` | 성공(exit 0). broadcast 2건, app 15개 클래스 84건, 실패 0 | Bot 리뷰 대응 S5 |
| 2026-12-21(21:55~21:59 사이) | `./gradlew :app:compileLoadTestJava :app:test --tests "perfload.*"`(S6 지적 반영 뒤: 정리 확인을 보고서 출력 앞으로, 반복 뒤 MONITOR 재확인, pg_trgm 변형 인덱스 구성 확인, 전이 목록 불변 record 목록, Javadoc 위치) | 성공(exit 0). perfload 81건, 실패 0 | 이 반영은 측정 뒤의 도구 변경이며 측정 조건(순서·ANALYZE·SQL)은 바꾸지 않았다. 반영 뒤 측정은 하지 않았다 |
| 2026-12-21 21:59~22:00 | 21:53 행과 같은 명령 | 성공(exit 0). broadcast 2건, app 15개 클래스 84건, 실패 0 | S6 반영 뒤 S5 |
| 2026-12-21 22:00~22:18 | `./gradlew :app:build` (Commit 직전) | 성공(BUILD SUCCESSFUL 17분 45초). app 테스트 122개 클래스 1,288건, 실패·오류 0. 남은 컨테이너 0 | clean·전체 build 미실행(메모리 빌드 정책) |

각 측정·테스트가 끝난 뒤 남은 컨테이너는 0이었다(Testcontainers Ryuk가 스스로 끝남).

RF-06(#226, Worktree `YHS_Live_Streaming_Platform-rf06`, 브랜치 `feature/226-refactoring-fe-query`, 기준 `origin/main` 8a5387a). 작업 트리(커밋 전) 기준, 시각은 KST.
명령은 `frontend/`에서 실행했다. BE 변경이 없어 `:app:build`는 실행하지 않는다(④ 승인 조건).

| 시각 | 명령 | 결과 | 비고 |
| --- | --- | --- | --- |
| 2026-12-21 07:0x | `npm ci`, `npm install --save-exact @tanstack/react-query@5.108.6` | 성공. lockfile에 `@tanstack/react-query`·`@tanstack/query-core` 5.108.6 두 개만 추가(제거·버전 변경 0). `npm ls`에서 react 19.3.1 하나(deduped) | 두 패키지 공개 2026-12-06, FE-D008 14일 규칙 충족. peer `react ^18 \|\| ^19` |
| 2026-12-21 07:1x | `npm run build`(의존성만 추가한 상태, 코드 변경 전) | 성공. JS 595.87kB(gzip 186.12kB), CSS 14.74kB | 번들 크기 비교 기준. 500kB 경고는 원래 있던 것 |
| 2026-12-21 07:1x | `npx vitest run src/shared/query/queryClient.test.ts` | RED(모듈 없음) → RED(라이브러리 기본값으로 4건 실패: 재시도, 포커스, 온라인 복구, 오프라인 실행) → 6건 통과 | FE-T120. Mutation 재시도 테스트는 기본값에서도 통과하는 회귀 방지 |
| 2026-12-21 07:1x | `npx vitest run src/app/AppProviders.test.tsx`, `src/features/broadcast/broadcastQueries.test.ts` | RED("No QueryClient set", 모듈 없음) → 2건·6건 통과 | FE-T120, FE-T121 |
| 2026-12-21 07:1x | `npx vitest run src/app/pages/BroadcastListPage.test.tsx` | RED 1건(다시 들어오면 캐시를 보이지 않음) → 전환 뒤 34건 통과(기존 FE-T080~FE-T085 포함) | FE-T122. 다른 조건 테스트는 처음부터 통과하는 회귀 방지 |
| 2026-12-21 07:1x | `npx vitest run src/features/broadcast/useBroadcastDetail.query.test.tsx` | RED 6건(요청 공유·부재 전파·polling 독립) → 12건 통과 | FE-T123 |
| 2026-12-21 07:1x | `npx vitest run src/app/pages/BroadcastDetailPage.test.tsx src/app/pages/BroadcastDetailPage.memberMismatch.test.tsx src/app/pages/StudioPage.test.tsx` | 성공. 3 파일 215건 | 상세·스튜디오 회귀 |
| 2026-12-21 07:2x | `npx vitest run src/features/comment` | RED 4건(캐시 미사용) → 205건 통과. 기존 `CommentSection.test.tsx` 1건은 기대값 수정: 이미 끝난 첫 요청의 signal이 abort되지 않음(이전 구현은 정리 때 끝난 요청에도 abort를 불렀다. 진행 중 요청의 취소 단언은 그대로) | FE-T124·FE-T125. 삭제 뒤 앞 페이지 이동 중 빈 목록 표시 회귀를 테스트로 찾아 고쳤다 |
| 2026-12-21 07:3x | `npm run typecheck`, `npm run lint` | 성공(테스트 파일 타입·lint 오류 3건 수정 뒤) | |
| 2026-12-21 07:3x | `npx vitest run` 전체 | 1건 실패: `PasswordResetPage.test.tsx`(또는 `MyInfoPage.logoutAll.test.tsx`)의 "204면 /login으로 replace 이동…" 737ms | 두 파일 단독 3회 36/36 통과. 이번 변경과 관계없는 부하성 간헐 실패 후보(ST-FE-04 인증 테스트 간헐 실패 후보와 같은 유형) |
| 2026-12-21 07:3x | `npx vitest run` 전체 다시 | 성공. 124 파일 2,482건 | |
| 2026-12-21 07:5x | S6 리뷰 반영 RED: `useCommentCache.test.tsx`(앞 페이지로 옮기는 중 수정), `useBroadcastDetail.query.test.tsx`(탭 복귀가 다른 소비자의 숨김 중 요청에 붙음), `queryClient.test.ts`(구독 시작 재조회) | 각 1건 실패(기대한 이유: 지난 페이지 key만 취소, 새 요청 없음, `refetchOnMount` 기본값으로 조회) | S6 Spec 지적 1·2·3 |
| 2026-12-21 08:0x | 수정 뒤 `npx vitest run src/features/comment src/features/broadcast src/shared/query src/app/AppProviders.test.tsx src/app/pages/BroadcastListPage.test.tsx src/app/pages/BroadcastDetailPage*.test.tsx src/app/pages/StudioPage.test.tsx` (나눠 실행), `npx tsc -p tsconfig.app.json --noEmit` | 성공. comment·broadcast 282건, 상세·스튜디오 포함 broadcast 291건, query·목록·Provider 43건 | RF-04 측정 중이라 FE 전체 실행은 측정 뒤 |
| 2026-12-21 08:0x | `npm audit --omit=dev`, `npm audit`, `npm view @tanstack/{react-query,query-core} time` | 운영 의존성 0건. 전체 10건(critical 1 `cross-spawn`, moderate 9 `minimatch` 계열)은 개발 도구의 기존 항목이고 lockfile 변경(TanStack 2개 추가)과 관계없음. `npm audit fix`는 하지 않음(FE-D008). 공개 2026-12-06T10:27Z(두 패키지) | FE-D008 기록(S6 Standards 지적). 보안 권고: 두 패키지 해당 없음 |
| 2026-12-21 08:2x | `npm audit --json`, `npm explain cross-spawn`, 의존성 추가 전 lockfile로 `npm audit --package-lock-only --json`, `npm view cross-spawn time`·`@7.1.2 dependencies`, 권고 원문(GitHub Advisory) | critical 1건: `cross-spawn` 7.0.6(dev, eslint 10.14.0의 `^7.0.6` 전이 의존성 한 경로). 권고 GHSA-ghv9-86vm-4v8m(CVE-2026-137199, critical, <7.1.0), GHSA-m6qr-m48x-3xhh(CVE-2026-137198, high, 7.0.4~<7.1.0), GHSA-w3gc-668g-rf8f(CVE-2026-137197, high, <7.1.1). 세 권고 모두 Windows에서 신뢰할 수 없는 인자를 `cmd.exe`·배치 파일로 넘기거나 단순 프로그램 이름이 아닌 명령일 때만 해당. CVE-2024-21538(ReDoS)은 <7.0.5라 7.0.6과 무관. 의존성 추가 전 lockfile도 같은 10건(RF-06 신규·악화 0) | 패키지 변경·`npm audit fix` 없음(사용자 지시). 판단은 아래 보고 |
| 2026-12-21 12:5x | 측정 서버 `./gradlew :app:perfBaseline --args="--serve=2400 --server-env=…(메일 호스트 이름 2개, 채팅 허용 출처 http://127.0.0.1:4174)"` | 실패(1분 47초). Redis 고정 포트 `127.0.0.1:26379`가 이미 쓰임(`port is already allocated`). 결과 없음, 남은 컨테이너 0 | 같은 측정 환경(`chatload/LoadEnvironment`)을 쓰는 RF-04 측정이 실행 중이었다 |
| 2026-12-21 13:00~13:43 | 같은 명령(Worktree의 측정용 Redis 포트를 26380으로 잠시 바꿈, 사용자 승인. 서버가 뜬 뒤 원래 값으로 되돌리고 `git diff` 차이 0 확인) | 성공. 2,400초 동안 서비스 | 측정 도구 변경은 커밋하지 않음. 서버 시작 뒤 RF-04 측정이 끝나 실제로 겹친 시간은 없음(사용자 알림) |
| 2026-12-21 13:0x~13:20 | 기준 사본(`git archive 8a5387a frontend` + `npm ci` + RF-06의 `e2e-perf/requestCount.spec.ts`)과 이 작업 트리에서 `npm run e2e:perf` 각 2회 | 모두 5건 통과. 시나리오 1·2·3·5는 두 쪽이 같은 값. 시나리오 4는 판정·횟수가 흔들려 결과로 쓰지 않음 | spec 보정 2건: 다시 들어온 목록 응답만 1.5초 늦춰 응답 전 표시를 기다려 판정(클릭 직후 한 번 확인하면 화면이 그려지기 전이라 '아니오'가 나옴), 상세에서 `networkidle` 뒤 떠남(제목만 보고 떠나면 상세·채팅 요청 수가 13·10으로 흔들림). 보정 뒤 시나리오 4만 두 쪽 각 2회: 13·13, 판정 기준 '아니오'·RF-06 '예' |
| 2026-12-21 14:43 | 같은 측정 2회 | 실패(5건 모두 `fetch failed`). 결과로 쓰지 않음 | 측정 서버가 2,400초 제한으로 13:43에 이미 끝난 뒤였다 |
| 2026-12-21 19:31~19:47 | 측정 서버 `--serve=900`(같은 인자, 포트 변경 없음) + 최종 spec으로 기준·RF-06 `npm run e2e:perf` 각 1회, 로그인 시나리오만 RF-06 2회·기준 1회 더 | 모두 통과. 결과는 아래 표. RF-06 첫 실행의 로그인 시나리오가 21(`members/me` 3)이었고, 같은 시나리오 반복 RF-06 2회·기준 1회와 오후 2회는 모두 20 | `members/me`는 이번 변경이 바꾸지 않은 인증 확인 요청이라 1회 흔들림으로 판정. 끝난 뒤 서버가 스스로 종료, 남은 컨테이너 0 |
| 2026-12-21 19:42 | `npm run build`(Commit 직전 기준) | 성공. JS 631.28kB(gzip 196.79kB), CSS 14.74kB. 07:1x 기준 대비 JS +35.41kB(gzip +10.67kB), CSS 같음 | TanStack Query 런타임과 Query 계층 코드. 500kB 경고는 원래 있던 것 |
| 2026-12-21 19:43·19:48 | `npm test`(FE 전체) 2회, `npm run lint`, `npm run typecheck`, `npx tsc -p tsconfig.e2e.json --noEmit` | 테스트 두 번 모두 124파일 2,485건 중 1건 실패(`src/test/eslintBoundaries.test.ts` "shared → features" `Test timed out in 5000ms`), 2,484건 통과. lint·typecheck·e2e 타입 검사 통과 | 첫 번째는 측정 서버 실행 중. 단독 실행 2회는 38건 통과(이 항목 약 1초). 기준 사본(8a5387a) 전체 실행에서도 같은 항목이 같은 이유로 실패(그 사본의 `generateApiTypes` 3건 실패는 사본에 `docs/api` 스냅샷이 없어서이고 비교에서 뺌) → 원래 있던 부하 의존 실패로 판정, 고치지 않음. 테스트와 eslint 설정은 이번 diff에 없음 |
| 2026-12-21 20:2x | S6 2차 반영 뒤 `npx vitest run src/features/broadcast src/app/pages/BroadcastListPage.test.tsx src/app/pages/BroadcastDetailPage* src/app/pages/StudioPage.test.tsx`, `npm run typecheck`, `npm run lint` | 성공. 11파일 325건 통과, 타입·lint 오류 0 | `fetchFreshDetail` 추출(동작 같음, FE-T123 탭 복귀 테스트가 덮음), 이름 정리, 문서 정정 |
| 2026-12-21 20:33~20:37 | S10 2차(후보 0건) 뒤 `npm test`(FE 전체), `npm run lint`, `npm run typecheck`, `npx tsc -p tsconfig.e2e.json --noEmit`, `git diff --check`, docs_lint | 테스트 124파일 2,485건 중 3건 실패, 2,482건 통과: `eslintBoundaries` "shared → features"(5초 시간 초과), `PasswordResetPage` FE-T064 204 이동(`/login` 기대에 `/app`), `SignupForm` 재리뷰 R3(5초 시간 초과). lint·typecheck·e2e 타입·diff 검사 통과, docs_lint 337(이전과 같음) | 다른 작업의 컨테이너 63개가 도는 중이라 실행 시간 142초(19:48 실행은 92초). 세 파일과 대상 코드는 이번 diff에 없다. 세 파일만 다시 2회: 1회차 `eslintBoundaries` 1건 실패(같은 시간 초과), 2회차 118건 모두 통과. 원래 있던 부하 의존 실패로 판정(19:48 기준 사본 비교와 같은 항목 포함), 고치지 않음 |
| 2026-12-21 20:52 | `npm run build`(S6 2차 반영 뒤, Commit 직전) | 성공. JS 631.31kB(gzip 196.81kB), CSS 14.74kB | 19:42 대비 JS +0.03kB(`fetchFreshDetail` 추출·이름 정리) |
| 2026-12-22 14:1x~14:2x | RF-06 커밋 0249208 뒤 `git merge --no-ff origin/main`(668817f, RF-04 #227) | 충돌 3건(`docs/broadcast/decisions.md` 변경 이력, `docs/refactoring/decisions.md` 확정·미결·이력, 이 파일 1장) 외 충돌 없음. 양쪽 행을 모두 남김(각 쪽과의 차이 줄 수가 상대편 자체 변경과 같음). 병합 뒤 `git diff origin/main --stat`: 34개 파일 +1,590/−131로 RF-06 자체 변경(8a5387a..0249208)과 같은 파일·줄 수, `backend/` 차이 0(main과 같음), `frontend/` 차이 0(RF-06 커밋과 같음), `git diff --check` 통과. docs_lint: main 사본 340건, 병합 결과 343건. 늘어난 3건은 `docs/broadcast/decisions.md`의 `FE-` 접두어 오검출(이미 수용한 3건, RF-04 행 추가로 줄 번호만 이동), main에만 있는 오류 0 | FE 트리가 바뀌지 않아 FE build·테스트는 다시 실행하지 않음(20:52 결과 유효). BE 변경 없음, `:app:build` 미실행(④ 승인 조건) |
| 2026-12-22 14:5x | PR CodeRabbit 대응(9c9ec9d 위 작업 트리). RED: `npx vitest run` 대상 `useBroadcastDetail.query.test.tsx`의 다른 소비자 ENDED 테스트, `useCommentCache.test.tsx`의 삭제 대기 중 페이지 이동 테스트 | 기대한 이유로 각 1건 실패(`checking`이 true로 남음, 옮긴 페이지 대신 삭제 시작 때 목록 `[20,19]` 표시) | 고친 뒤 `npx vitest run src/features/broadcast/useBroadcastDetail.query.test.tsx src/features/comment`: 9개 파일 221건 통과 |
| 2026-12-22 14:5x | RED: `useCommentCache.test.tsx` [RF-D027](decisions.md#1-확정-결정) 경합 7건(이탈 수정 기대값 변경 1, 응답 순서를 직접 정한 새 테스트 6) | 7건 모두 기대한 이유로 실패(이탈 수정 본문이 캐시에 남음, 다시 들어온 화면의 조회가 취소되지 않음·다시 조회 없음, 늦은 응답 본문이 최종으로 남음, 재조회 실패 확인 불가) | 구현 뒤 `npx vitest run src/features/comment`: 8개 파일 213건 통과. lint 1건(effect 안 setState)은 표지 구독을 `QueryObserver` + `useEffectEvent`로 바꿔 해소 |
| 2026-12-22 15:01~15:03 | `npm test`, `npm run lint`, `npm run typecheck`, `npx tsc -p tsconfig.e2e.json --noEmit`, `git diff --check`, docs_lint(main 668817f 대비) | 124개 파일 2,493건 통과, 나머지 exit 0. docs_lint 343건, main 대비 늘어난 것은 이미 수용한 `FE-` 접두어 오검출 3건 | S5 |
| 2026-12-22 15:0x~15:08 | S6 지적 반영 뒤 변이 검증(같은 화면 수정이 비활성 페이지까지 지우게 임시 변경) → 복원, `npx vitest run src/features/comment src/features/broadcast`, 이어서 위와 같은 전체 검증 | 변이 때 추가 확인 1건 실패(`expected undefined to be defined`), 복원 뒤 15개 파일 290건 통과. 전체 124개 파일 2,493건 통과, lint·typecheck·e2e tsc·diff 검사 exit 0, docs_lint 변화 없음(343건, 같은 3건) | S5 재검증. BE 변경 없음, `:app:build` 미실행(④ 승인 조건). Commit 직전 15:12 `npm run build` exit 0(500kB 청크 경고는 RF-06 커밋 때와 같은 기존 경고), `check-dist` 가안 표지 없음 |
| 2026-12-22 15:4x | CodeRabbit 추가 지적(ccbcf72 위 작업 트리). RED: `useCommentCache.test.tsx`에 재조회 실패 뒤 저장 중이던 같은 화면 수정 성공 경합 1건 | 기대한 이유로 실패(저장 성공 뒤 GET 4건이어야 하는데 3건) | 실패 결과에 실패를 확인한 때의 쓰기 표지를 기록하도록 고친 뒤 `npx vitest run src/features/comment src/features/broadcast` 15개 파일 291건 통과. 새 쓰기 없는 실패의 0건은 기존 테스트가 확인 |
| 2026-12-22 15:47~15:48 | `npm test`, `npm run lint`, `npm run typecheck`, `npx tsc -p tsconfig.e2e.json --noEmit`, `git diff --check`, docs_lint(main 668817f 대비) | 124개 파일 2,494건 통과, 나머지 exit 0. docs_lint 343건(수용한 3건 외 늘어난 것 없음) | S5 |
| 2026-12-22 16:0x~16:24 | S6 재리뷰 지적 확인: 실패 확정 직후 표지 변경 틈을 재현하는 테스트(실패 응답과 같은 동기 구간에서 `settleAwayWrite`) → 주석·FE-T125 문구 반영 뒤 위와 같은 전체 검증 | 재현 테스트는 수정 없이 통과(그 시점에 조회가 아직 진행 중이라 취소 경로로 1회 다시 조회) → 코드 변경 없이 테스트 되돌림. 전체 124개 파일 2,494건 통과, 나머지 exit 0, docs_lint 변화 없음 | S5 재검증. BE 변경 없음, `:app:build` 미실행. Commit 직전 `npm run build` exit 0, `check-dist` 가안 표지 없음 |
| (Merge 전 기록) | 최종 FE E2E: `e2e-ci` workflow_dispatch FULL(최종 커밋 기준, 사용자 실행) | **Merge 전 미실행**(수동 실행 이력 없음, 2026-12-23 공개 API 조회). Merge 뒤 `main` 1a6d093 push의 E2E FULL은 성공(실행 51001105924). 원래 조건과의 차이는 [8.5절](#85-잔여-항목과-완료-판정) | Issue #226 완료 조건 (3) |

RF-06 FE 요청 횟수 전후 비교(19:31~19:47 측정 서버, 조건은 [2.2절](#22-fe-요청-횟수)과 같음. 기준은 8a5387a 사본에 RF-06의 측정 spec만 넣은 것). 요청 수 감소는
완료 조건이 아니다([RF-D023](decisions.md#1-확정-결정) (7)). 같은 요청이 겹쳐 늘어난 곳이 없는지와 다시 들어올 때 캐시 표시를 본다.

| 시나리오 | 기준 8a5387a | RF-06 | 비고 |
| --- | --- | --- | --- |
| 공개 방송 목록: 첫 진입 → 다음 → 검색 → 10초 | 6 | 6 | 내역 같음 |
| 방송 상세(LIVE): 60초 체류 | 38 | 38 | 내역 같음(상세 polling 13, 시청자 수 12 등). 상세 조회를 Query로 옮겨도 겹친 요청 없음 |
| 방송 상세 댓글 다음 → 이전 → 10초 | 18 | 18 | 댓글 3(이전 페이지로 돌아와도 다시 조회, DQ1) |
| 공개 방송 목록 → 상세 → 목록 → 10초 (RF-06 추가) | 13 | 13 | 다시 들어온 목록 응답 전 표시: 기준 아니오, RF-06 예(받아 둔 목록을 busy로 보이고 1회 다시 조회). 목록 조회 2 |
| 로그인 상태 댓글 작성 → 수정 → 삭제 → 10초 | 20 | 20 | 댓글 조회 3(작성·삭제 뒤 재조회, 수정 뒤 재조회 없음). RF-06 1회 21은 위 실행 기록 |

RF-07(#229, 브랜치 `feature/229-refactoring-streaming-resource`, 기준 `origin/main` 668817f, 20:2x부터 1a6d093 반영). 작업 트리(커밋 전) 기준, 시각은
KST. 측정 수치·계산 방법은 [6장](#6-rf-07-측정-rf-d028), 판정은 [RF-D028](decisions.md#1-확정-결정)이다.

| 시각 | 명령 | 결과 | 비고 |
| --- | --- | --- | --- |
| 2026-12-22 14:49~14:50 | RED: `npx vitest run src/features/streaming/studioSession.test.ts`(리스너 해제·재사용 테스트 추가) → 구현 뒤 같은 명령 | RED 3건 실패(기대한 이유: 정리 뒤 리스너가 남음) → 46건 통과 | RF-F46·F47 PC 세션 |
| 14:51 | RED: `cameraStudioSession.test.ts`·`wakeLock.test.ts` 추가 테스트 → 구현 뒤 `npx vitest run src/features/streaming` | RED 5건 실패 → 13파일 316건 통과 | 카메라·Wake Lock |
| 14:52~14:53 | `studioStrictMode.test.tsx` 실행, 변이 검사(제품 코드를 임시로 바꿔 테스트가 실패하는지 확인) → 원복 뒤 `npx vitest run src/features/streaming`, `npx tsc -b --noEmit`, eslint | 첫 실행 2건 실패(테스트에 라우터 래퍼 누락, 테스트 쪽 수정) → 2건 통과. 변이 때 2건 실패(검출 확인) → 원복 뒤 14파일 318건 통과, tsc·lint 0 | 변이 흔적 grep 0건 |
| 15:00~15:08 | `./gradlew :app:test --tests "perfload.MediaMtxDoubleTest" --tests "perfload.PerfRf07SupportTest" …`(측정 도구 보조 테스트 RED → 구현) | RED 확인 뒤 컴파일 오류(`Thread.sleep` 인자)·대역 교착 위험을 고쳐 통과 | 측정 도구는 `loadTest` 소스셋 |
| 15:08~15:19 | `./gradlew :app:perfRf07 --args="--suite=stop --run=1 --quick"` 2회, `--suite=session --dist=D1 --run=1 --quick` | 예비 실행(표본 축소). 판정에 쓰지 않음 | 보고서 머리에 "예비 실행" |
| 15:14~15:1x | F48 본 측정 3회 루프 | **계획 이탈로 중단.** ④ 계획은 5회·셀당 예열 5건+측정 20건(시간 초과 사례 예열 1건+측정 5건)인데 반복 수와 표본 수가 달랐다. 1회차 중간에 멈췄고 보고서는 남지 않았다. 결과는 쓰지 않음 | 측정 도구를 계획 조건에 맞춘 뒤 처음부터 5회 |
| 15:25~16:39 | `./gradlew :app:perfRf07 --args="--suite=stop --run=1"`, 회차마다 `--run`을 1·2·3·4·5로 바꿔 5번 실행 | 5회 모두 종료 코드 0. 측정 소스 요약 3dedaa45eb7588df | 6.2절 |
| 16:49~17:46 | `PerfServerRepositoryTest` RED → 구현, D2 예비 실행 2회(`--quick`, 16:50 측정 소스 b9cd39b6584e5ed3, 17:43 be11c3ddf0aa4f17) | RED 1건 실패 → 통과. 예비 실행은 판정에 쓰지 않음 | |
| 17:46~18:35 | F49 순환 측정 D1·D2 각 5회(`--suite=session --dist=D1 --run=1`의 분포를 D1·D2로, `--run`을 1·2·3·4·5로 바꿔 10번 실행) | 10회 모두 종료 코드 0. 측정 소스 요약 be11c3ddf0aa4f17 | 6.3절 |
| 18:45~18:48 | ABBA·S1 지원 테스트 RED → 구현, S1 예비 실행 2회 | 통과, 예비 실행은 판정에 쓰지 않음 | |
| 18:50~19:29 | D2 none·conn 순서 통제 5회(`--pair=conn`) | 5회 종료 코드 0. 측정 소스 요약 827a0f864fc5aff8 | 6.4절 |
| 19:29~19:43 | S1 none·conn 순서 통제 5회 | 5회 종료 코드 0. 같은 측정 소스 | 6.4절 |
| 20:03~20:04 | RED: `./gradlew :modules:streaming:test --tests "*StreamSessionConnectionIdIndexTest"`(마이그레이션 없이) → `V20261222_1` 추가 뒤 인덱스·스키마·저장소 테스트 | RED 4건 실패(인덱스 없음, Seq Scan) → 통과 | ST-T062 |
| 20:05~20:12 | 측정 도구 연결 인덱스 확인·`--adopted` 테스트 | 연결 인덱스 확인은 **컴파일 RED만** 확인(동작 RED 없음). `--adopted`는 컴파일 RED → 빈 구현 뒤 동작 RED 3건(`알 수 없는 인자: --adopted`, 채택 인덱스 불일치 미검출, 정의 미확인) → 구현 뒤 `perfload.*` 전부 통과 | |
| 20:13~20:16 | S1 `--quick`(도구 재현성), D2 `--adopted` 1회 | S1: none 구간 연결 인덱스 없음, conn 구간 `rf07_conn`만. D2 adopted: 정의 일치, 연결 조회 3종 Index Scan. 측정 소스 요약 c1ba9b0c5f7c1f13 | 6.5절. 표본 아님 |
| 20:1x | main 반영(1a6d093, RF-06) | stash `rf07-229-main-sync-20261222`(3e7ea1e6…) apply, 충돌 `PROGRESS.md`·`decisions.md` 행 병합(양쪽 보존 확인). 대조: 같음 12, 줄바꿈만 다름 9, `studioSession.test.ts` 1건 다름 | 아래 해시 불일치 설명 |
| 20:22~20:24 | `npm ci`, `npx tsc -b --noEmit`, `npx eslint src/features/streaming src/test`, `npm test` | exit 0, 125파일 2,512건 통과 | RF-06 의존성 반영 |
| 20:24~20:29 | StudioPage 단독 10회(`npx vitest run <StudioPage 테스트>`) | 10회 모두 88건 통과 | [RF-D026](decisions.md#1-확정-결정) (2) 판정 아래 |
| 20:30 | `./gradlew :modules:streaming:test` | 25클래스 653건 통과 | |
| 20:37 | e2e-media·일반 E2E 실행 스크립트 1차 | MediaMTX 스택 기동 실패(호스트 포트 9997이 Windows 예약 범위 9970-10069). 테스트 미실행, 횟수에 넣지 않음 | |
| 20:41~20:43 | `npm run e2e:media`(Control API 호스트 포트만 `127.0.0.1:18997`로 바꾼 compose override, 대사 꺼짐) | **통과**(59.5초) | 6.6절 |
| 20:44~20:50 | `npm run e2e`(빌드·preview) | **실패: 18건 통과, 5건 실패**(E2E-06·07·08·14·15 `테스트 계정 가입 실패: 429`) | 원인: 실행 스크립트에 test-spec·e2e-ci의 E2E 전용 `MEMBER_LIMITS_SIGNUP_MAX=100` 누락. 가입 누적 20(e2e-media 1 포함)에서 21번째부터 거부. 제품 코드 회귀 근거 아님. 통과 표본으로 세지 않음 |
| 20:57~21:03 | 같은 명령(가입 제한 값을 이 Backend 프로세스에만 넣음, 다른 필수 조건은 test-spec·e2e-ci 대조로 누락 없음 확인) | **23건 통과**(5.7분), Backend 경고·ERROR 0 | Redis는 비우지 않음 |
| 21:04 | `./gradlew :app:test --tests "com.yhs.livestreaming.streaming.*"` | 12클래스 227건 통과 | RF-F50 회귀 |
| 21:2x | `npx vitest run src/features/streaming src/app/pages/StudioPage.test.tsx`, `npx tsc -b --noEmit`, `npx eslint src/features/streaming src/test`, `git diff --check` | 15파일 406건 통과, 나머지 0 | 문서 반영 뒤 S5(FE 부분) |
| 21:3x | main 반영 2: 74a1bd8(RF-11 #231) 빨리 감기, 작업 트리는 stash `rf07-229-main-sync-2-20261222`로 보존 뒤 apply | 충돌은 refactoring decisions 변경 이력 1곳(행 병합). 충돌 없는 30파일은 백업과 SHA-256 일치, `package.json`·`package-lock.json`은 main과 동일 | RF-11은 BE·운영 코드 변경 없음 → E2E·성능·StudioPage 반복 재실행 안 함 |
| 21:42~21:43 | `./gradlew :modules:streaming:test --tests '*StreamSessionConnectionIdIndexTest' :app:test --tests 'perfload.PerfRf07SupportTest'` | 4건·21건 통과(S6 보완: 대사 배치 크기·첫 커서를 운영 private 상수와 리플렉션으로 대조하는 테스트 추가) | |
| 21:43 | 변이 확인: `PerfServerMain.RECONCILE_BATCH`를 99로 바꾸고 새 테스트만 실행, 원복 | 1건 실패(`expected: 100 but was: 99`) → 원복(백업과 SHA-256 일치) | 새 테스트가 운영 값과의 어긋남을 잡음 |
| 21:44~22:02 | `./gradlew :app:build` | 성공. app 테스트 125클래스 1,314건 통과(perfload 포함), 실패·건너뜀 0 | streaming 모듈 테스트는 이 태스크 범위 밖이라 위 20:30 모듈 653건과 21:42 인덱스 테스트 실행으로 대신(그 뒤 streaming 모듈 운영 코드 변경 없음) |
| 22:03~22:06 | `npm ci` 뒤 `npm run lint`·`npm run typecheck`·`npm test`·`npm run build`(RF-11 반영, eslint 10.16.0·typescript-eslint 8.75.0) | 모두 exit 0, Vitest 125파일 2,512건 통과, build 성공(기존 chunk 크기 경고) | Commit 전 FE 확인 |
| 23:08 | PR 리뷰 대응 RED: `PerfRf07SupportTest`에 Access 갱신 창 테스트 5건을 먼저 넣고 `./gradlew :app:test --tests 'perfload.PerfRf07SupportTest'` | 컴파일 실패(`AccessWindow` 없음) | 6.7절 |
| 23:09 | 같은 명령(구현 뒤 GREEN) | 26건 통과 | |
| 23:10~23:11 | `./gradlew :app:build` | 리뷰(S6) 지적 반영을 위해 직접 중단. 결과 없음 | 아래 23:13 시작 실행으로 대신함 |
| 23:12 | 정합성 401 차단 테스트 1건 추가 뒤 같은 명령(RED) | 컴파일 실패(`requireAuthenticated` 없음) | |
| 23:13 | 같은 명령(GREEN) | 27건 통과 | |
| 23:13 | 변이 확인: 갱신 조건 `isBefore`를 `isAfter`로 바꾸고 같은 명령, 원복 | 3건 실패 → 원복(백업과 바이트 일치) | 갱신 판정 감지 |
| 23:13~23:32 | `./gradlew :app:build`(PR 리뷰 대응 최종본) | 성공. app 테스트 125클래스 1,320건 통과(perfload 포함), 실패·건너뜀 0 | FE 코드 변경 없음(문서만)이라 FE 검증은 다시 돌리지 않음 |
| 23:36 | (실행 아님) 2차 리뷰 반영: `PerfRf07SupportTest` 2건 수정(갱신 안 함 테스트에 경과 5분, 허용 상한 지연 1,999ms 경우 추가) | **로컬 미실행**. RF-08 측정과 겹치지 않게 Push 뒤 CI `backend-ci`의 `:app:build`로 확인한다(사용자 지시). CI 실행 여부는 확인하지 못했고, RF-09에서 최종 코드로 실행해 통과했다([8.1절](#81-실행-기록-2026-12-23)) | 측정 도구 `PerfRf07Main.java`는 23:13 빌드 때와 같음(f90b6dfe1c24bc53) |

**StudioPage 간헐 실패 판정**([RF-D026](decisions.md#1-확정-결정) (2)): RF-06 반영 상태에서 StudioPage 단독 10회와 전체 Vitest 1회(앞 표)에서
재현하지 못했다. 이 실행 범위에서 미재현일 뿐 해결됐다고 단정하지 않는다. 이력 구분: 최초 실패는 2026-12-13 ST-FE-05(Issue #126) CodeRabbit 반영 중
로컬 전체 실행·단독 실행이다. 이후 실패 3건은 2026-12-14 CH-FE-01 로컬, 2026-12-15 00:51 main CI(4bad567 push, run 49327194214), 2026-12-15 CH-FE-02
로컬(기준 4bad567, PR #160 d4d0444 Merge 15:10)로 모두 #166 Merge(33841d3, 2026-12-15 18:59) 전이다. #162(CH-FE-07)는 원인 확정·안정화를 목표로 한 Issue이고, 재현·진단 뒤 원인을 확정하지 못했다. #166은 그 PR로 제품 코드를
바꾸지 않은 테스트 예방적 수정이다(FE streaming PROGRESS FE-W25, [FE streaming regression-log](../frontend/streaming/regression-log.md) CH-FE-07 절).
#166 뒤 RF-07 시작까지 문서에 남은 재발 기록은 없다. CI 실행 이력(2026-12-22 21:3x~22:0x, GitHub Actions 공개 API 읽기 조회): #166 Merge 뒤(2026-12-15 18:59:08 KST
이후) Frontend CI 실행 99건(main push 33, PR 66)이 모두 success이고 재시도(run_attempt>1)는 0건이다. 실행 성공과 StudioPage 테스트 실행은 다르다: Frontend CI는
변경 감지 결과에 따라 `frontend-build` job을 건너뛸 수 있다. job 단위로 확인한 것은 main push 33건뿐이고, 33건 모두 `frontend-build`의 Test 단계(`npm test` =
`vitest run`, `src/**/*.test.{ts,tsx}` 포함이라 StudioPage.test.tsx도 포함)가 success였다. PR 66건은 job 단위로 확인하지 않아 StudioPage 테스트 실행 여부를 모른다(API
조회 한도). 로컬 실행의 실패는 기록된 것만 안다.
재검토 조건: StudioPage 테스트가 CI나 로컬에서 다시 실패할 때 [FE-D154](../frontend/streaming/decisions.md#1-확정-결정)로 원인 확정을 시도한다.

**`studioSession.test.ts` 해시 불일치**(main 반영 전후 대조): 확인한 사실은 원본 작업 파일 해시와 반영 뒤 해시가 달랐고, 줄바꿈을 맞추면
stash 객체의 내용과 같으며 main 대비 변경이 +105/−0으로 그대로라는 것이다. 원인 추정(미확인, 원본 파일은 덮여 확인 불가): 원본 작업
파일에 CRLF와 LF가 섞여 있었다.

**RF-F50 회귀 근거**: WHIP/WHEP 연결 닫기 멱등(`mediaConnection.test.ts` "여러 번 닫아도 한 번만 정리", FE 전체 Vitest에 포함), 대사 보정
(`StreamReconciliationCycleIntegrationTest`·`StreamingReconciliationIntegrationTest`, 모듈 `StreamReconciliationServiceTest`), 시청자 수 캐시(`ViewerCountCacheTest`·`ViewerCountServiceTest`, `StreamingViewerCountApiIntegrationTest`),
Hook↔방송 상태 보상(`MediaMtxSignalEndpointIntegrationTest`의 시작 쪽 보상 실패 사례 포함, `StreamReconciliationCycleIntegrationTest`,
`StreamingCompositeRaceIntegrationTest`), 멱등 종료(`StreamingStopApiIntegrationTest`, `StreamStopConcurrencyIntegrationTest`)가 모두 통과했다.

## 2. 기준선

### 2.1 BE 주요 경로

조건: 측정 도구 `./gradlew :app:perfBaseline`(`backend/app/src/loadTest/java/perfload/`). 실행 방식: Gradle `JavaExec`가 측정 도구를 띄우고,
도구가 loadTest 클래스패스로 Spring Boot 서버를 별도 JVM으로 띄운다(WAR·`bootRun` 아님, 앱 포트는 127.0.0.1 임의 포트, 빈 임시 작업 폴더). PostgreSQL·Redis·Mailpit은
Testcontainers(Docker)다. 측정 실행 2026-12-20 19:17(보고서 `baseline-20261220-191715.md`). JDK 17.0.16(OpenJDK 64-Bit), Windows 10, 논리 CPU
12, 서버 힙 1g. Testcontainers postgres:17-alpine, redis:7.4-alpine, axllent/mailpit:v1.21.0. 서버는 perf 프로파일(관리 포트 분리, Hibernate
Statistics 켬), Hikari 기본값(최대 10), 끈 주기 작업은 broadcast 자동 종료·대사, streaming 대사, chat 접속 갱신·보존 삭제, member 정리다.
데이터는 방송 1,000(LIVE 900, INTERRUPTED 50, ENDED 50), 방송당 댓글 200(5% 삭제), 채팅 2,000(LIVE 방송 1개), 회원 100과 로그인용 31이다.
한 클라이언트가 요청을 하나씩 보낸다(공개 조회 워밍업 50 + 측정 300, 로그인 3 + 25, Refresh 10 + 100). 이 PC의 JavaMail 역방향 DNS 지연을
피하려고 서버 환경에 메일 호스트 이름 2개를 실행 인자로만 줬다(저장소 설정에는 넣지 않음).

측정 소스([RF-D018](decisions.md#1-확정-결정) (4)): HEAD `bff8c0ec7915c23a24d2aca5a76e465bbec999b1`에 커밋하지 않은 Backend 변경 5개 파일(RF-D018 도구 변경)을 더한 작업 트리다(보고서 머리말 "작업 트리 변경 있음"). `git status --porcelain -- backend`에 나온 파일은 아래 5개뿐이고, 측정 직전과 직후의 `git hash-object` 값이 같았다. 이 5개 파일은 이 기록과 같은 커밋에 들어가므로, 그 커밋의 같은 경로 blob 해시로 측정 소스를 대조할 수 있다.

| 파일 | blob 해시 | 상태 |
| --- | --- | --- |
| `backend/app/src/loadTest/java/perfload/PerfBaselineMain.java` | `73f881b83bdb75e1de1c2d71fc74d1139bcd406b` | 수정 |
| `backend/app/src/loadTest/java/perfload/PerfServer.java` | `b9af3ecb450a60a075022baf6f65c6947b469259` | 수정 |
| `backend/app/src/loadTest/java/perfload/PerfServerMain.java` | `67559def9e724f57365f1a773d4562f5b3e00934` | 수정 |
| `backend/app/src/test/java/perfload/PerfHttpTimeoutTest.java` | `2da4583780b66d484f7ecc7752f5eb083cfb8626` | 새 파일(테스트, 측정에 쓰지 않음) |
| `backend/app/src/test/java/perfload/PerfServerIsolationTest.java` | `c8e8308e3316616549d365eed97e38b2b7a94790` | 새 파일(테스트, 측정에 쓰지 않음) |

| 경로 | 성공 표본 | 추가 상태 코드 | p50 ms | p95 ms | p99 ms | 최대 ms | 요청당 SQL(문장 / 엔티티 적재) |
| --- | --- | --- | --- | --- | --- | --- | --- |
| `GET /broadcasts` 첫 페이지 | 300 | — | 9.1 | 12.9 | 15.0 | 18.5 | 3 / 40 |
| `GET /broadcasts` 깊은 페이지(45) | 300 | — | 8.1 | 15.5 | 18.3 | 35.1 | 3 / 40 |
| `GET /broadcasts` 제목 검색 | 300 | — | 7.2 | 10.3 | 11.6 | 16.3 | 3 / 30 |
| `GET /broadcasts/{id}` 상세 | 300 | — | 4.0 | 7.0 | 8.3 | 11.7 | 2 / 2 |
| `GET /comments` 첫 페이지 | 300 | — | 6.5 | 8.5 | 9.7 | 11.2 | 4 / 41 |
| `GET /comments` 마지막 페이지(9) | 300 | — | 5.6 | 11.2 | 14.0 | 17.6 | 3 / 21 |
| `GET /chats` 최신 | 300 | — | 5.2 | 7.0 | 7.5 | 10.1 | 3 / 33 |
| `GET /chats` before 커서 | 300 | — | 4.6 | 5.9 | 6.9 | 9.2 | 3 / 33 |
| `POST /auth/login`(비밀번호 확인·OTP 메일) | 25 | 200×1, 401×1, 429×1 | 1,539.5 | 1,619.7 | 1,635.8 | 1,635.7 | 1 / 1 |
| `POST /auth/otp/verify` | 25 | — | 20.4 | 24.6 | 27.7 | 27.7 | 2 / 2 |
| `POST /auth/refresh` | 100 | 200×5, 401×5, 429×2 | 11.9 | 14.9 | 15.5 | 16.4 | 1 / 1 |
- SQL 수: 공개 조회는 측정 뒤 요청을 하나씩 5번 보내 Statistics 차이를 쟀고 5번 모두 같았다. 요청이 없는 3초 동안의 변화는 0이었다(다른
  SQL이 섞이지 않음). 로그인·OTP 확인·refresh는 요청 제한 창 안에서 재야 하므로 측정 표본의 마지막 5회(정상 응답)를 하나씩 쟀고 5번 모두
  같았다. 응답 직후와 1초 뒤 값이 같아 응답 뒤 비동기 SQL은 없었다. 통계를 비우고 읽는 명령 자체의 SQL은 0이었다(비운 뒤 두 번 읽어 모두 0,
  [RF-D015](decisions.md#1-확정-결정) (4)). Hibernate가 실행한 문장만 센다(JdbcTemplate 등 Hibernate 밖 SQL은 들어가지 않는다). 표의 "문장"은
  준비된 문장 수, 상세·OTP 확인·refresh에서 쿼리 수보다 큰 것은 ID 조회(`find`)가 쿼리로 세이지 않기 때문이다.
- 인증: CSRF·OTP 메일·IP 요청 제한을 그대로 거쳤다. 추가 상태 코드는 측정 표본 밖에서 보낸 것이다. 로그인은 제한(30/10분) 끝에서 틀린
  비밀번호(401)·정상(200)·초과(429), Refresh는 없는 토큰 5건(401)과 제한(120/10분) 끝의 정상(200)·초과(429)다. 로그인 지연의 대부분은
  비밀번호 해시 확인과 OTP 메일 발송으로 보이나, 이 측정은 구간별로 나누지 않았다.
- HikariCP(측정 구간): 모든 경로에서 대기 0, 최대 풀 10. 연결 획득 평균은 공개 조회 0.01ms 이하, Refresh 0.04ms. 연결 사용 평균은 목록 첫
  6.0, 깊은 5.9, 검색 5.2, 상세 2.2, 댓글 첫 4.5, 댓글 마지막 4.1, 채팅 최신 3.2, 채팅 커서 2.7, Refresh 1.3(ms).
- Redis(Refresh 110회, 서버 `INFO commandstats`, 도구 자신의 명령 제외): 요청당 15.02회. HMGET 550(요청당 5), EVALSHA 220(2), HSET 220(2),
  TYPE 220(2), INCR·PTTL·PEXPIREAT·EXISTS 각 110(1), PEXPIRE 1, EVAL 1(스크립트 최초 적재). 명령별 출처(요청 제한·세션 확인·회전)는 이
  측정에서 나누지 않았다.
- 한 번 실행한 값이다. 실행마다 p95가 크게 흔들린다: 깊은 페이지·검색 p95가 00:07 실행은 49.6·50.3ms, 00:49 실행은 9.4·9.2ms, 이번은 15.5·10.3ms다.
  SQL 수는 세 실행이, Redis 명령 수(요청당 15.02회)는 00:49와 이번 실행이 같았다. 후속 Issue는 같은 명령을 여러 번 실행해 분포로 비교한다.

#### 대체된 측정: 2026-12-20 00:49 (실행 이력)

처음 기준선으로 적었던 측정이다(보고서 `baseline-20261220-005057.md`, 조건은 위와 같고 RF-D018 이전 도구). 측정 도구 버전: 실행 당시 작업 트리에 커밋하지 않은 변경이 있었다(보고서 머리말 "ff19ecc (작업 트리 변경 있음)"). 그래서 HEAD로 판정하지 않고 작업 세션의 도구 사용 기록으로 판정했다. 이 측정(1장 "00:49" 행)은 00:50:54에 명령을 시작했고 보고서 이름은 `baseline-20261220-005057.md`다(1장 행의 시각은 명령을 준비한 시각). 마지막 Backend 파일 수정은 그 전인 00:49:42이고, 그때부터 커밋 cfbdc7f(01:44)까지 Backend 파일을 바꾼 기록이 없다(그 사이 바뀐 것은 문서·FE뿐, Backend에는 읽기 명령만). 따라서 이 측정의 Backend(도구·측정용 프로파일·운영 코드)는 cfbdc7f의 `backend/`와 같다. 식별할 수 있어 재측정하지 않았다. 한계: 작업 세션 밖에서 손으로 바꾼 것은 이 기록으로 확인할 수 없다. 뒤의 도구 변경(bff8c0e의 [RF-D017](decisions.md#1-확정-결정), 그 뒤 [RF-D018](decisions.md#1-확정-결정))은 실패 처리·제한 시간·격리만 바꿨고, 같은 명령의 확인 실행(02:41·02:58은 bff8c0e와 같은 작업 트리, 15:23은 RF-D018 작업 트리)에서 요청당 SQL 수가 모두 같았다. 이 근거가 저장소 밖 작업 기록뿐이라 최종 기준선에서 빼고 위 측정으로 바꿨다([RF-D018](decisions.md#1-확정-결정) (4)).

| 경로 | 성공 표본 | 추가 상태 코드 | p50 ms | p95 ms | p99 ms | 최대 ms | 요청당 SQL(문장 / 엔티티 적재) |
| --- | --- | --- | --- | --- | --- | --- | --- |
| `GET /broadcasts` 첫 페이지 | 300 | — | 8.4 | 10.3 | 11.7 | 15.2 | 3 / 40 |
| `GET /broadcasts` 깊은 페이지(45) | 300 | — | 7.0 | 9.4 | 11.8 | 14.2 | 3 / 40 |
| `GET /broadcasts` 제목 검색 | 300 | — | 6.7 | 9.2 | 10.5 | 14.7 | 3 / 30 |
| `GET /broadcasts/{id}` 상세 | 300 | — | 3.9 | 6.8 | 8.8 | 9.8 | 2 / 2 |
| `GET /comments` 첫 페이지 | 300 | — | 6.3 | 9.2 | 11.4 | 28.9 | 4 / 41 |
| `GET /comments` 마지막 페이지(9) | 300 | — | 5.1 | 7.1 | 8.2 | 9.0 | 3 / 21 |
| `GET /chats` 최신 | 300 | — | 5.0 | 6.5 | 7.6 | 8.6 | 3 / 33 |
| `GET /chats` before 커서 | 300 | — | 4.4 | 5.9 | 6.6 | 8.5 | 3 / 33 |
| `POST /auth/login`(비밀번호 확인·OTP 메일) | 25 | 200×1, 401×1, 429×1 | 1,572.1 | 1,625.7 | 1,638.7 | 1,638.6 | 1 / 1 |
| `POST /auth/otp/verify` | 25 | — | 21.7 | 43.9 | 49.2 | 49.2 | 2 / 2 |
| `POST /auth/refresh` | 100 | 200×5, 401×5, 429×2 | 12.6 | 15.8 | 42.1 | 42.9 | 1 / 1 |

### 2.2 FE 요청 횟수

조건: `npm run e2e:perf`(`frontend/playwright.perf.config.ts`, `frontend/e2e-perf/`). Production Build(`npm run build`)를 `vite preview`로
띄운다. Node v24.19.0, Playwright 1.65.0, Chromium(Desktop Chrome). 테스트마다 새 브라우저 컨텍스트(빈 캐시), 탭 활성(visible 확인), 실제
시간. 측정 실행 2026-12-20 01:39. 이 측정은 CI에 들어가지 않는다.

- 네 시나리오 모두 대역 응답 없이 2.1절과 같은 측정 서버(`perfBaseline --serve`, 시드 데이터 같음. 도구는 01:39 실행 당시의 것으로 RF-D018 이전)에 `vite preview` 프록시로 붙는다
  ([RF-D016](decisions.md#1-확정-결정)). 서버 실행 인자: 메일 호스트 이름 2개, 채팅 허용 출처 `http://127.0.0.1:4174`. 대상 방송은 시드의 LIVE 방송이다.
- 비로그인 시나리오 3개(`requestCount.spec.ts`): 환경변수 `FRONTEND_API_PROXY_TARGET`·`PERF_BROADCAST_ID`. 서버가 `members/me`·`auth/refresh`에
  401로 답한다. 값은 00:56의 대역 응답 측정과 같다.
- 로그인 시나리오 1개(`requestCountAuthenticated.spec.ts`, [RF-D015](decisions.md#1-확정-결정) (1)): 화면에서 시드 계정으로 일반 로그인 → 이메일 OTP(Mailpit)를
  마친 뒤, 같은 컨텍스트에서 LIVE 방송 상세에 새로 들어가는 순간부터 센다. 환경변수 `FRONTEND_API_PROXY_TARGET`·`PERF_MAILPIT_URL`·
  `PERF_BROADCAST_ID`·`PERF_LOGIN_USERNAME`·`PERF_LOGIN_PASSWORD`(기본값 없음, 없으면 건너뜀)와 서버의 채팅 허용 출처
  `http://127.0.0.1:4174`를 실행 인자로 줬다. 채팅 연결은 STOMP `CONNECTED` 수신으로 실제 성립을 확인했다. 재생 미디어 서버는 없다.

| 시나리오(사용자 행동·시간) | 전체 | 내역 |
| --- | --- | --- |
| 공개 방송 목록: 첫 진입 → 다음 페이지 → 제목 검색 "게임" → 10초 대기 | 6 | 목록 3, `members/me` 1, `auth/csrf` 1, `auth/refresh` 1 |
| 방송 상세(LIVE): 첫 진입 후 60초 입력 없음 | 38 | 상세 13, 시청자 수 12, 채팅 접속자 수 6, 채팅 기록 1, 댓글 1, 재생 정보 1, 채팅 연결 1, `members/me` 1, `auth/csrf` 1, `auth/refresh` 1 |
| 방송 상세: 첫 진입 → 댓글 다음 → 이전 → 10초 대기 | 18 | 상세 4, 시청자 수 3, 채팅 접속자 수 2, 댓글 3, 채팅 기록 1, 재생 정보 1, 채팅 연결 1, `members/me` 1, `auth/csrf` 1, `auth/refresh` 1 |
| 로그인 상태 방송 상세(LIVE, 실제 Backend): 첫 진입 → 댓글 작성 → 수정 → 삭제 → 10초 대기 | 20 | 상세 4, 시청자 수 3, 채팅 접속자 수 2, 댓글 목록 3, 댓글 작성 1, 댓글 수정 1, 댓글 삭제 1, 채팅 기록 1, 재생 정보 1, 채팅 연결 1, `members/me` 2(`auth/csrf`·`auth/refresh` 없음) |

- 재생(WHEP) 요청은 네 시나리오 모두 0건이었다(미디어 서버가 없어 플레이어가 WHEP 요청까지 가지 않았다). 재생 경로의 요청 수는 이
  기준선에 들어 있지 않다.
- 숨김 탭은 이 기준선에 없다. RF-W06에서 필요하면 같은 설정에 시나리오를 더한다.

### 2.3 FE 빌드·테스트

각 1회 측정이다(워밍업 없음, 직전에 `npm ci`). 반복 비교는 후속 Issue가 같은 명령으로 한다.

| 항목 | 값 | 조건 |
| --- | --- | --- |
| Production Build | 10.4초(명령 전체), Vite 번들 271ms | `npm run build`(`tsc -b` + `vite build` + `checkDist`). Node v24.19.0 |
| 번들 크기 | JS 597.09kB(gzip 186.24kB), CSS 14.74kB(gzip 2.81kB), HTML 0.47kB. `dist` 합계 598KB | 같은 빌드. Vite 500kB 경고가 JS 한 덩어리에 나온다 |
| 단위 테스트 | 112 파일, 2,396건, Vitest Duration 68.0초 | `npm test`(Vitest, jsdom) |

### 2.4 Chat SEND (기존 기록 재사용)

[chat regression-log](../chat/regression-log.md)의 CH-BE-15(#205, 커밋 1641d17) 최종 측정을 같은 조건의 기준선으로 쓴다. 1641d17 이후
`origin/main`(ff19ecc)까지 chat·global·member·broadcast 운영 코드, `backend/app/src/main`·`src/loadTest`, Gradle 설정은 바뀌지 않았다
(`git diff --stat 1641d17 origin/main -- …` 결과 없음). 기준 부하(1,000 연결 × 20건/s, 조회 캐시 한도 0) p95 17.9·17.1ms, p99 22.5·21.4ms,
서버 CPU 0.55~0.57코어, 과부하 2,000×80 p95/p99 626/817ms다. SEND당 SQL 수는 이 기록에 없으므로 RF-W08에서 잰다.

## 3. 측정용 Metrics 노출 검증 (RF-D012)

| 확인 | 방법 | 결과 |
| --- | --- | --- |
| 필요한 Metrics 정상 조회 | `PerfProfileIntegrationTest`, 실측 도구 | 관리 포트에서 인증된 요청은 `hikaricp.*` 200. 익명은 401(관리 포트에도 같은 보안 체인). 실측 도구는 Access Token으로 조회했다 |
| 비루프백 주소로 관리 포트 직접 접근 차단 | 테스트(비루프백 IPv4마다 연결), 실측 `curl http://<호스트 LAN IP>:<관리 포트>` | 거부(연결 실패) |
| 앱 포트 우회 차단 | 테스트, 실측 | 앱 포트 `/actuator/metrics`: 익명 401, 인증 회원·관리자 404. 이 프로파일에서는 앱 포트 `/actuator/health`도 404(health는 관리 포트로 옮겨진다) |
| Caddy 경유 우회 차단 | 실측(`Caddyfile.device`) | `/actuator/health`·`/actuator/metrics`·`/api/../actuator/metrics` 모두 404. `/api/v1/broadcasts`는 200(정상 전달 확인) |
| 같은 PC 컨테이너 → 관리 포트 | 실측(Caddy 컨테이너에서 `host.docker.internal:<관리 포트>`) | **연결됨.** Docker Desktop(Windows)은 `host.docker.internal` 연결을 호스트 루프백으로 넘겨 127.0.0.1 바인딩으로 막지 못한다. 닿는 범위: 익명은 health 200(`status`·`groups`만), metrics·env 401. 유효한 Access Token(정상 로그인·OTP로 받음)은 `/actuator` 목록·health·metrics 200(목록 링크는 health·metrics뿐, health 본문은 익명과 같음), env·env 항목·configprops·beans·heapdump·threaddump·loggers·mappings·info·prometheus·shutdown은 모두 404. 같은 경로의 앱 포트 metrics·env는 토큰이 있어도 404. Caddy 설정은 관리 포트로 넘기지 않는다. 신뢰할 수 있는 로컬 측정 환경을 전제로 받아들인 한계다([RF-D014](decisions.md#1-확정-결정)) |
| 기본 프로파일 G-D011 유지 | 기존 `SecurityChainIntegrationTest`·`LiveStreamingApplicationTests` | 통과(00:24, 00:37 각 15·3건, 1장) |
| 측정용 프로파일이 운영에서 켜지지 않음 | `jar tf` | WAR에 `application-perf.yml` 없음 |
| 기존 health·Docker·CI 헬스체크 영향 | 설정 검토, 이 PR의 CI([RF-D015](decisions.md#1-확정-결정) (2)) | 설정: 기본 프로파일 설정(`application.yml`)과 보안 체인을 바꾸지 않았다. CI(`e2e-ci.yml`)는 perf 프로파일을 쓰지 않는다. 실행 확인(2026-12-20): 이 PR의 E2E CI(run 50512919222, cfbdc7f, `pull_request`)에서 앱 포트 `/actuator/health`가 200을 줄 때까지 기다리는 `Start Backend` 단계(150초 마감, 초과·프로세스 종료면 실패)가 실행돼 성공했다(16:48:08~16:48:23Z, 15초). 이어서 `Run Playwright (PR, @slow 제외)`·`Verify E2E result (count·scope)`와 Gate `e2e-ci`도 성공. 단계 결과는 GitHub Actions API의 작업 목록으로 확인했다(로그 본문은 보지 않음). 병합 직전 마지막 헤드(ef7b815, PR #216)의 E2E CI(run 50612747875, `pull_request`)에서도 `Start Backend`가 실행돼 성공했다(10:24:10~10:24:23Z, 13초). 같은 헤드의 Backend CI·Frontend CI도 성공(2026-12-20 RF-02 Phase 2-5에서 같은 방법으로 확인). 병합 커밋 dcc162a의 main CI는 확인 시점에 Frontend CI만 성공, Backend CI·E2E CI는 실행 중이라 결과 미확인 |
| 실제 실행 구조에서 측정 도구 접근 | 실측 | 호스트 127.0.0.1에서 관리 포트 health 200, 인증 metrics 200 |
| 측정 도구의 Access Token이 남지 않음 | 코드 검토, 실행 뒤 검색 | 도구는 토큰을 메모리에만 두고 metrics 요청의 Cookie 헤더로만 보낸다(출력·보고서에 쓰지 않음). 실측 뒤 받은 토큰 값으로 `backend/app/build/perf/`(보고서·서버 로그)와 실행 로그를 검색해 일치 0건, 토큰 형태(`eyJ….eyJ`)·쿠키 이름(`yhs_at=`) 검색도 0건. FE 측정 결과 폴더도 0건. 확인용 토큰 파일은 확인 뒤 지웠다 |

## 4. PROGRESS 정리 판정 (RF-D013)

2026-12-20에 모듈 PROGRESS의 "진행 중" 행을 `origin/main` 병합 커밋과 각 행의 완료 기준으로 판정했다. 병합은 `git log origin/main`에서
PR 번호로 확인했다. 병합 뒤 main CI 결과는 이번에 확인하지 않았다(미확인, 상태 칸에 적지 않음).

| 행 | 병합 | 완료 조건 판정 | 바꾼 상태 |
| --- | --- | --- | --- |
| broadcast BC-W11 | PR #96 d4124b3 | 충족(상태 칸이 이미 "구현·검증 완료, Merge 전") | 완료(PR #96) |
| member MB-W23 | PR #143 96abcab | 충족(MB-U06 확정·적용, 실기기 IP 보존은 ST-T058~T060 통과로 기록됨) | 완료(PR #143) |
| chat CH-FE-05, FE chat FE-W34 | PR #211 3388b4e | 충족([CH-D068](../chat/decisions.md#1-확정-결정)의 실측 판정 기록이 PR에 있음) | 완료(PR #211). Chat 독립 완료 조건([CH-D061](../chat/decisions.md#1-확정-결정)) 4개 모두 완료 |
| comment CM-FE-03, FE comment FE-W35 | PR #212 40b77bc | 예외로 충족([FE-D199](../frontend/comment/decisions.md#1-확정-결정), 2026-12-20 Bot 리뷰 뒤 정정): [FE-D195](../frontend/comment/decisions.md#1-확정-결정) (5)가 요구한 병합 전 그 브랜치의 수동 실행(`workflow_dispatch`) FULL 기록이 GitHub Actions에 없다(그 브랜치 실행은 `pull_request` 6건). 병합 뒤 main push E2E CI(run 50492810417, 40b77bc)의 `Run Playwright (FULL)`·`Verify E2E result (count·scope)` 단계는 성공 | 완료(PR #212). 병합 뒤 main FULL 성공으로 충족을 인정하는 예외([FE-D199](../frontend/comment/decisions.md#1-확정-결정), FE-U15 Q1=a). Comment 독립 완료 조건([CM-D025](../comment/decisions.md#1-확정-결정)) 4개 모두 완료 |
| donation DN-W00 | PR #214 ff19ecc | 충족(문서 작업) | 완료(PR #214) |
| streaming ST-W18 | PR #137 692723d | 미충족: 외부망 ST-T057 판정이 남았다(#134 열림) | 진행 중 유지, 남은 조건을 상태 칸·2장 차단 요소에 적음 |
| streaming ST-FE-07, FE streaming FE-W22 | PR #147 3a19276 | 미충족: FE-T100(LAN 송출 측 실제 Wi-Fi 단절)·FE-T103(기기 쪽 ICE 후보 쌍) 미검증 | 진행 중 유지, 남은 조건을 상태 칸·2장 차단 요소에 적음 |

## 5. RF-04 성능 측정 종합 비교 (RF-D022 (9))

판정과 그 근거·한계의 원본은 [RF-D025](decisions.md#1-확정-결정)다. 이 장은 실행 조건과 수치만 둔다. 실행 기록은 1장 RF-04 표.

### 5.1 측정 조건

- 기준 커밋 28233a7 + 작업 트리(측정 도구·후보 변경). 측정 소스 digest: 본 측정·Pool 976ad8855bc27fa4, pg_trgm 추가 fdc86786df38bf8f,
  c2 적용 뒤 동시 부하 ac189d24420220fd(c2 마이그레이션 포함), 전이 쓰기 cafcd99f8a8aa4a7, B0·E1 재측정 74dbfd751a17a53f(측정 도구 수정 포함).
- 환경: 한 PC(12코어)에서 앱(`perf` 프로파일, 측정 서버)·PostgreSQL 17(Testcontainers `postgres:17-alpine`)·Redis·부하 발생기를 함께 돌렸다.
  운영 배포와 다르다.
- 데이터: 방송 E1(5만, LIVE 1,000·INTERRUPTED 100·READY 1,000, 공개 1,100), E2(5만, LIVE 10,000·INTERRUPTED 1,000·READY 1,000, 공개
  11,000), B0(1,000, LIVE 900·INTERRUPTED 50·READY 0, 공개 950, RF-01 기준선 규모). 논리 삭제 5%는 READY·ENDED에만. 소유자 100명, 페이지 크기 20. 대기 회원 M1(1만·만료 20%), M2(5만·2%), M3(5만·20%).
- 반복: 조건마다 독립 실행 5회(c2 뒤 동시 부하만 1회), 중앙값·사분위 범위·최소~최대. 인덱스 후보는 같은 실행 안에서 만들고 지우며 교차하고
  홀수·짝수 회차에서 순서를 뒤집는다. 변형마다 서버를 예열한다. B0·E1 재측정부터는 모든 변형의 읽기 측정을 끝낸 뒤 쓰기 비용을 재고, 변형마다 힙 상태(relpages·relallvisible)가 처음과 같은지 확인한다(5.6절). 범위 겹침은 보조 지표이고 통계적 유의성을 뜻하지 않는다.
- 실행 계획: 측정용 Postgres의 auto_explain(analyze·buffers)을 계획 수집 구간에서만 켰고, API 응답 시간 구간과 나눴다. 보고서에는 상수를 지운
  문장과 지표만 남겼다([RF-D025](decisions.md#1-확정-결정) (1)).
- 단축·확대 조건: 대기 회원 정리 주기를 측정에서 10초로 줄였고(운영 1시간), 데이터는 운영 예상보다 크다.

### 5.2 종합 비교표

증감률은 개선 전 중앙값 대비(음수가 감소)다. 범위는 5회 최소~최대가 겹치는지다.

| 최적화 대상 | 주요 지표(E2 중심) | 개선 전 | 개선 후 | 증감률 | 범위 | 최종 판정 |
| --- | --- | --- | --- | --- | --- | --- |
| 공개 목록 정렬(RF-F24) — c2 인덱스 | 목록 API p50 첫·중간·깊은 | 13.3·14.4·14.2ms | 5.4·6.7·7.8ms | -59·-53·-45% | 겹침(2회차 c2 한 번이 15~19ms) | 채택 |
| | 목록 API p95 첫·중간·깊은 | 15.7·20.3·17.2ms | 7.2·10.0·11.7ms | -54·-51·-32% | 겹침(같은 회차) | |
| | 목록 쿼리 실행 첫·중간·깊은 | 6.39·10.06·8.58ms | 0.06·1.59·3.12ms | -99·-84·-64% | 안 겹침 | |
| | 목록 쿼리 버퍼 첫·중간·깊은 | 286·286·286 | 3·146·293 | -99·-49·+2% | | |
| | 일반 목록 COUNT 실행 첫·중간·깊은 | 1.99·2.41·1.98ms | 1.53·1.42·1.55ms | -23·-41·-22% | 겹침 | |
| | E1 목록 API p50 첫·중간·깊은(재측정) | 7.1·6.4·5.9ms | 4.7·4.4·4.6ms | -34·-31·-22% | 겹침 | |
| | B0 목록 API p50 첫·중간·깊은 | 7.0·6.4·5.1ms | 4.5·4.5·3.4ms | -36·-30·-33% | 겹침 | |
| | B0 목록 API p95 첫·중간·깊은 | 8.3·7.8·6.3ms | 6.2·5.7·4.3ms | -25·-27·-32% | 겹침 | |
| | B0 목록 쿼리 실행·버퍼 깊은 페이지 | 0.82ms·21 | 0.31ms·26 | -62·+24% | 안 겹침 | 버퍼는 접근 횟수(RF-D025 (3)) |
| | 오류·연결 획득 시간 초과(모든 묶음) | 0건 | 0건 | | | |
| | E1 일반 목록 COUNT 첫·중간·깊은(재측정) | 0.27·0.22·0.24ms | 0.18·0.24·0.19ms | -33·+9·-22% | 겹침 | |
| | B0 일반 목록 COUNT 첫 페이지 | 0.219ms | 0.243ms | +10.96%(절대 +0.024ms, 같은 회차 차이 중앙값 +0.008ms) | 겹침 | 이 경우에 한한 예외 수용(RF-D025 (3)) |
| | 검색 API p50 결과 없음·희귀·게임 | 10.0·10.3·17.7ms | 9.6·9.9·10.7ms | -4·-4·-40% | 겹침 | |
| | 검색 "게임" 목록 쿼리·COUNT 실행 | 7.04·5.76ms | 0.17·6.28ms | -98·+9% | 안 겹침·겹침 | |
| | 인덱스 크기·쓰기(READY 2,000행 INSERT, 부분 인덱스 밖) | — | 456KiB·26.46 → 28.15ms | +6% | | 쓰기 측정은 c2 유지 비용이 아님 |
| | 전이 쓰기 READY→LIVE·LIVE→INTERRUPTED·LIVE→ENDED(E2, 2,000행) | 43.07·45.98·44.66ms | 47.96·49.70·43.42ms | +11.4·+8.1·-2.8% | 모두 겹침 | 직접 쓰기 비용만, 수용(RF-D025 (3)) |
| 공개 목록 COUNT·OFFSET(RF-F25) | 위 COUNT·깊은 페이지 | 위와 같음 | 위와 같음 | | | 유지(계약 [RF-D022](decisions.md#1-확정-결정) (5)), 비용은 c2로 줄었다 |
| 목록 인덱스 후보 c1 | 목록 API·쿼리 | | | -2~-12% | | 기각 |
| 제목 검색 pg_trgm(RF-F26, RF-U03) | 5.3절 | | | | | 지금 도입하지 않음 |
| Hikari Pool(RF-F27) | 동시 부하 처리량·연결 대기·DB CPU | 5.4절 | | | | 기본값 10 유지 |
| 공용 스케줄러(RF-F28) — 스레드 2개 | 방송 자동 종료 예정 대비 시작 지연 최댓값(M3) | 1,391ms(1,244~1,488) | 7.2ms(0.3~12.8) | -99% | 안 겹침 | 채택 |
| | 대기 회원 정리 실행 최댓값 | 2,099ms | 2,237ms | +7% | 겹침 | |
| Refresh Redis 왕복(RF-F29) | Refresh p50·p95, 클라이언트 명령·Lua 내부 명령 | 14.7·18.5ms, 5·10회 | — | 왕복 1회 줄이면 2% 이하(추정) | | 기각(코드 변경 없음) |
| 대기 회원 정리 인덱스 m1(RF-F31) | 정리 1회 실행 시간 M1·M2·M3 | 418·268·1,862ms | 399·225·1,928ms | -5·-16·+4% | 모두 겹침 | 기각 |
| | 인덱스 크기·쓰기(2,000행) M3 | — | 968KiB·22.68 → 25.42ms | +12% | | |
| 인증 세션 확인(RF-F30)·목록 닉네임 IN(RF-F33) | 운영 코드 변경 여부, 요청당 세션 확인·SQL | 1회, 3문장(RF-01 기준선) | 운영 코드 변경 없음, Refresh 측정의 인증 필터 HMGET 1회 | — | | 유지(근거 그대로) |
| 관리자 접두 검색(RF-F32) | 재측정 필요 변경 여부 | — | — | — | | 유지([MB-D043](../member/decisions.md#1-확정-결정) ②, 변경 없음 확인) |
| 방송 상태 확인 projection(RF-F52) | GET /chats 최신·/comments 첫 페이지 p50·p95, 방송 조회 열 수 | 9.2·13.0ms, 8.9·14.2ms, 15열 | — | — | | 측정만. 구현 판단은 RF-W08 |

### 5.3 pg_trgm 추가 측정 (E2, c2 없는 상태, 5회)

공개 11,000건 중 일치 건수와 API p50/p95(ms), 인덱스 없음 → pg_trgm GIN. 첫 페이지 결과가 20건보다 적으면 COUNT를 생략한다(Spring Data).

| 검색어 | 일치 | p50 | p95 | 비고 |
| --- | --- | --- | --- | --- |
| 없는검색어 | 0 | 10.5 → 3.3 | 12.5 → 5.4 | |
| 희귀(2자) | 11 | 10.8 → 10.9 | 14.3 → 12.7 | 계획 그대로(버퍼 286) |
| 게임(2자) | 1,100 | 17.8 → 18.2 | 23.2 → 22.7 | 계획 그대로 |
| 희귀 게임(공백 포함) | 11 | 10.6 → 4.4 | 13.1 → 5.4 | 목록 쿼리 -96% |
| 0 게임(공백 포함) | 1,089 | 17.7 → 15.4 | 22.9 → 19.1 | 쿼리 -21%, 버퍼 286 → 1,106 |
| 123(숫자 3자) | 21 | 17.1 → 5.2 | 22.0 → 6.7 | 목록·COUNT 쿼리 -95% |
| 100(숫자 3자) | 122 | 16.6 → 4.9 | 21.3 → 5.8 | 목록·COUNT 쿼리 -95% |

- 인덱스 2,352KiB. 쓰기(2,000행 일괄 INSERT 3회 중앙값의 5회 중앙값): 본 측정 27.93 → 33.92ms(+21%, 범위 25.83~77.74 / 32.91~106.49),
  추가 측정 25.17 → 35.04ms(+39%). 같은 코드·데이터 규모이고, 본 측정은 c1·c2 교차 뒤 같은 테이블, 추가 측정은 새 시드라 실행 묶음이 다르다.
- 한계: 시드의 한글 단어가 모두 2글자라 공백 없는 한글 3글자 이상과 공백 없는 3글자 이상의 높은 일치율 사례가 없다. c2와 함께 둔 조합은
  재지 않았다.

### 5.4 동시 부하 (E2, 목록 첫 페이지·검색 "게임", 5회 중앙값)

| 변형 | 목록 처리량 @10·@20·@40(/s) | 목록 p95 @40 | 목록 pending·획득 평균 @20 / @40 | DB CPU 목록 @40 | 검색 p95 @20·@40 |
| --- | --- | --- | --- | --- | --- |
| Pool 10(기준) | 472·479·481 | 103.4ms | 10·19.8ms / 30·61.3ms | 7.8코어 | 84.9·165.8ms |
| Pool 5 | 369·368·372(-22~-23%) | 136.8ms | 15·39.9ms / 35·93.1ms | 4.2코어 | 110.9·215.7ms |
| Pool 20 | 481·511·509(+2~+7%, 겹침) | 106.6ms | 0·0 / 20·38.1ms | 9.4코어 | 109.2·193.8ms |
| Pool 40 | 476·506·513(+1~+7%) | 123.3ms(+19%) | 0·0 / 0·0 | 9.9코어 | 108.5·216.3ms |
| c2 적용 뒤 Pool 10(n=1) | 1,100·1,022·1,328 | 41.7ms | 10·8.3ms / 30·21.5ms | 4.5코어 | 53.0·96.3ms |

Pool 변형(위 4행)은 c2 적용 전이다. c2 적용 뒤 행은 1회 실행이라 참고값이다.

### 5.5 B0·전이 쓰기 측정 조건 (PR #224 리뷰 대응)

- B0 목록: none·c1·c2 교차, 5회. 변형마다 `pg_indexes`로 broadcasts 인덱스 구성을 확인했다(none은 후보·채택 인덱스 없음, c1·c2는 자기 후보만).
- 전이 쓰기: E2, none 대 c2(채택 인덱스는 먼저 지움). 반복마다 같은 시드에 표식 READY 2,000행을 넣고 READY→LIVE, LIVE→INTERRUPTED,
  (INTERRUPTED→LIVE 복귀는 시간 밖) LIVE→ENDED를 문장마다 한 트랜잭션(커밋 포함)으로 잰다. 바뀐 행 수가 2,000이 아니거나 최종 ENDED가 2,000이
  아니면 실패한다. 반복 뒤 표식 행을 지우고 VACUUM한다(반복 사이 힙 상태 동일성은 확인하지 않았다). 표식 행의 id·stream_path_id는 반복마다 다르다.
  잰 시간에는 인덱스 갱신뿐 아니라 대상 행을 찾는 비용(title에 인덱스 없음, none·c2의 탐색 계획이 같은지 미확인)과 커밋이 함께 들어 있다. 실행 안
  3회는 중앙값 하나로 줄여 실행당 표본 1개, 5회.

### 5.6 측정 도구 결함과 수정 이력 (PR #224 리뷰 대응)

결함: 목록·pg_trgm 묶음이 후보 변형마다 쓰기 비용을 2,000행 롤백 INSERT(6회)로 잰 뒤 VACUUM 없이 다음 변형을 측정했다. 롤백한 행도 dead
tuple로 힙에 남고 visibility map을 지워, 뒤에 잰 변형의 Seq Scan 버퍼와 COUNT(Index Only Scan)의 버퍼·시간이 바뀌었다. 대기 회원 묶음은
변형마다 다시 시드하고 VACUUM해 영향이 없다. 수정: 모든 읽기 측정을 끝낸 뒤 쓰기 비용을 재고, 변형마다 힙 상태를 확인해 다르면 멈춘다.

대체된 수치(5.2절에서 바꾼 값):

| 항목 | 이전 기록(측정 시각) | 현재 기록 | 이유 |
| --- | --- | --- | --- |
| E1 목록 API p50 첫·중간·깊은 | 7.4·6.8·6.2 → 4.9·5.0·4.3ms, -34·-26·-31%(07:10~08:42) | 7.1·6.4·5.9 → 4.7·4.4·4.6ms, -34·-31·-22% | 재측정 |
| E1 일반 목록 COUNT 첫·중간·깊은 | 0.23·0.27·0.33 → 0.27·0.29·0.24ms, +16·+9·-28%(07:10~08:42) | 0.27·0.22·0.24 → 0.18·0.24·0.19ms, -33·+9·-22% | c2를 다른 후보 뒤에 잰 2·3·4회차가 오염(c2 COUNT 버퍼 8 → 28, 실행 0.16 → 0.27~0.31ms) |
| B0 목록(첫 측정) | none 2·4회차 버퍼 414, c1 일부 218(21:14~21:24) | 5회 모두 21 | 재측정(첫 측정 B0 목록 수치는 쓰지 않는다) |

E2 기존 결과(재측정 없음): 오염된 회차는 none을 마지막에 잰 2·4회차, c2를 마지막에 잰 5회차, c1을 c2 뒤에 잰 1~4회차다. 큰 테이블에서 none의
목록 쿼리는 힙 전체를 읽지 않아 버퍼가 그대로였고(286), c2 COUNT 버퍼만 5회차에 57 → 102로 바뀌었다. 오염 없는 회차만의 중앙값(유효 표본 none 3,
c2 4, c1 1):

| 지표 | none 전체 → 오염 없음 | c2 전체 → 오염 없음 | 오염 없음 기준 증감 |
| --- | --- | --- | --- |
| 목록 API p50 첫·중간·깊은 | 13.3·14.4·14.2 → 13.6·15.1·14.2ms | 5.4·6.7·7.8 → 6.25·7.15·8.15ms | -54·-53·-43% |
| 목록 쿼리 실행 첫·중간·깊은 | 6.39·10.06·8.58 → 같음 | 0.057·1.587·3.124 → 0.045·1.547·3.100ms | -99·-85·-64% |
| 일반 목록 COUNT 첫·중간·깊은 | 1.991·2.405·1.981 → 1.991·2.005·1.981ms | 1.531·1.421·1.553 → 1.477·1.409·1.524ms | -26·-30·-23% |

쓰기 비용 수치(c2 READY 2,000행 INSERT 26.46 → 28.15ms, pg_trgm 27.93 → 33.92ms·25.17 → 35.04ms)는 앞선 롤백 INSERT가 남은 힙에서
쟀고, 이 둘과 m1(변형마다 다시 시드해 다른 변형의 영향은 없음)은 "인덱스 있음 → 없음" 순서가 고정돼 있어 그 영향을 받았을 수 있다. 재측정하지 않았고, 이 수치는 판단(c2 쓰기 측정은 유지 비용이 아님, pg_trgm
미도입, m1 기각)을 바꾸는 근거로 쓰지 않았다. 수정 뒤 도구도 쓰기 비용 측정끼리의 순서는 그대로다.

pg_trgm 묶음(c2 없는 상태)의 인덱스 없음 값은 trgm을 먼저 잰 2·4회차가 오염 대상이며, 이를 빼도(n=3) 검색어별 p50·p95 중앙값이 0.6ms 안에서만
바뀐다. E2 목록 묶음 안의 pg_trgm 추정은 5회 모두 오염 대상이지만 판단 근거로 쓰지 않았다([RF-D025](decisions.md#1-확정-결정) (8)은 별도 묶음 자료).

## 6. RF-07 측정 (RF-D028)

판정과 그 근거·한계의 원본은 [RF-D028](decisions.md#1-확정-결정)이다. 이 장은 실행 조건·수치·계산 방법만 둔다. 실행 기록은 1장 RF-07 표.

### 6.1 측정 조건과 원자료

- 기준 커밋 668817f + 작업 트리(측정 도구 `backend/app/src/loadTest/java/perfload/PerfRf07Main.java`·`MediaMtxDouble.java`, 서버 시나리오
  `PerfServerMain` rf07-media). 측정 소스 요약: F48 3dedaa45eb7588df, F49 순환 be11c3ddf0aa4f17, F49 순서 통제 827a0f864fc5aff8, 제한 검증
  c1ba9b0c5f7c1f13. 실행: `./gradlew :app:perfRf07 --args="--suite=stop|session …"`.
- 환경: 한 PC(논리 CPU 12)에서 측정 서버(JDK 17, 힙 1g)·PostgreSQL 17(Testcontainers `postgres:17-alpine`, `shared_buffers` 128MB)·Redis·측정
  도구를 함께 돌렸다. 운영 배포와 다르다. 서버 백그라운드 작업(대사·자동 종료·정리)은 껐다.
- MediaMTX는 측정 도구 안 HTTP 대역이다(지연 1,500ms, 시간 초과 사례 응답 보류 3,000ms, 서버 읽기 제한 2,000ms·연결 제한 1,000ms 운영
  기본값). **대역 수치는 실제 MediaMTX 수치가 아니다.** 실제 Client(`MediaMtxSessionClient`)의 kick 분류 규칙([ST-D038](../streaming/decisions.md#1-확정-결정) 적용)은 200·세션 없음 JSON 404가 STOPPED,
  연결 실패·시간 초과·5xx가 RETRYABLE, 그 밖(다른 404 포함)이 FAILED다. `MediaMtxDoubleTest`는 대역이 내는 응답 6종(200, 세션 없음 JSON 404,
  400 JSON, 503, 지연 뒤 200, 읽기 제한을 넘긴 응답 보류)이 실제 Client에서 각각 STOPPED·STOPPED·FAILED·RETRYABLE·STOPPED·RETRYABLE로 분류되는지만
  확인한다. 대역의 kick 응답 종류(`Reply`)에는 일반 404가 없어 이 테스트는 그 분류를 확인하지 않는다. 다른 404·그 밖의 상태·5xx 분류는 streaming 모듈
  `MediaMtxSessionClientTest`가 검증한다.
- 원자료: `backend/app/build/perf/rf07-stop-run{1..5}-*`, `rf07-session-{D1,D2,S1}-run{1..5}-*`, `rf07-session-D2-adopted-run1-*`의 `.md`(보고서)·
  `.tsv`(지표 행: 묶음·사례·지표·값)다. 빌드 폴더라 보존되지 않는다. 같은 측정 소스와 명령으로 다시 만들 수 있고, 아래 계산 방법으로 다시
  집계한다. 보고서에는 상수를 지운 SQL과 지표만 남기고, 송출 자격증명·토큰은 쓰지 않았다(grep 0건).

### 6.2 RF-F48 종료 응답 시간(대역, 본 측정 5회)

사례마다 회차당 표본 20건(예열 5건 별도), 시간 초과가 든 4사례는 5건(예열 1건). 짝수 회차는 사례 순서를 뒤집었다. kick 대상 = 재연결 수 + 1,
호출 수는 재시도를 더한 수이고 요청마다 예상과 같은지 확인했다(다르면 실패). 값은 회차별 값의 범위(최소~최대)다.

| 사례 | 재연결 | kick 대상 | 요청당 호출 | mediaStopped | p50 ms | p95 ms | 최대 ms | 남은 STOPPING |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| normal-r0 | 0 | 1 | 1 | true | 14.0~23.5 | 15.3~27.2 | 31.4 | 0 |
| normal-r1 | 1 | 2 | 2 | true | 15.9~24.7 | 18.0~35.6 | 35.8 | 0 |
| normal-r3 | 3 | 4 | 4 | true | 17.2~27.7 | 18.0~33.4 | 34.3 | 0 |
| normal-r5 | 5 | 6 | 6 | true | 19.3~25.5 | 21.9~36.8 | 49.1 | 0 |
| retry-r1 | 1 | 2 | 4 | true | 18.4~22.8 | 21.5~25.1 | 26.8 | 0 |
| delay-r0 | 0 | 1 | 1 | true | 1,527.9~1,537.6 | 1,532.9~1,550.7 | 1,552.5 | 0 |
| delay-r3 | 3 | 4 | 4 | true | 6,054.4~6,066.5 | 6,067.4~6,100.7 | 6,112.4 | 0 |
| delay-r5 | 5 | 6 | 6 | true | 9,077.2~9,084.3 | 9,086.1~9,101.5 | 9,106.4 | 0 |
| fail-first-r3 | 3 | 4 | 1 | false | 12.6~33.6 | 13.9~49.0 | 51.2 | 1 |
| fail-last-r3 | 3 | 4 | 4 | false | 17.8~48.4 | 20.4~69.1 | 75.6 | 0 |
| timeout-first-r0 (n=5) | 0 | 1 | 2 | false | 4,033.4~4,063.4 | 4,035.4~4,076.9 | 4,079.2 | 1 |
| timeout-last-r3 (n=5) | 3 | 4 | 5 | false | 4,031.0~4,064.8 | 4,043.5~4,078.5 | 4,081.5 | 0 |
| delay-timeout-last-r3 (n=5) | 3 | 4 | 5 | false | 8,557.0~8,584.8 | 8,558.4~8,593.0 | 8,593.8 | 0 |
| delay-timeout-last-r5 (n=5) | 5 | 6 | 7 | false | 11,574.5~11,594.0 | 11,596.9~11,611.0 | 11,614.7 | 0 |
| delay-retry-last-r5 | 5 | 6 | 7 | true | 7,566.0~7,586.5 | 7,577.8~7,599.0 | 7,621.1 | 0 |

- 시간 초과 사례 개별 값(5회 합계 25건씩): timeout-first-r0 4,023.3~4,079.2ms, timeout-last-r3 4,022.8~4,081.5ms. 소표본이라 분위수를
  일반화하지 않는다. 모든 방송은 사례 뒤 ENDED였다. 남은 STOPPING 1은 첫 대상에서 멈춘 사례의 방송당 값이다(대사가 정리하는 것이 코드상 기대 동작).
- kick 동안 DB 점유(방송 10건 × 대상 2, 지연마다 3회 표본): 5회 모두 kick 대기 중 표본 60건에서 트랜잭션 안 앱 연결 0, 앱 연결이 잡은 잠금 0,
  Hikari 사용 중 0. 기준 구간(요청 없음) 20건도 0. 양성 대조(다른 연결의 열린 트랜잭션·행 잠금)는 셌다. 측정 도구 연결은 뺐다. Hikari
  pending은 기록하지 않았다.
- FE 10초 정합성(사례마다 방송 1건, 5회): timeout-last-r3·delay-timeout-last-r3은 FE가 약 4.04초·8.55초에 200 `mediaStopped=false`를 받았다.
  delay-timeout-last-r5는 FE가 10.00~10.02초에 시간 초과(결과 불명)였고, 서버는 끊은 시점까지 7번째 호출을 이미 시작해 마지막 호출 시작이
  약 9.58초였다. 세 사례 모두 서버 방송 ENDED, 세션 모두 CLOSED, 상태 재조회 200 ENDED, 같은 방송 종료 재요청 200 `mediaStopped=true`
  (재요청 호출 4·4·6 = 대상 수). 재요청 응답은 대역이 앞서 끊긴 대상에 세션 없음(404), 실패한 대상에 끊김(200)을 돌려주도록 둔 가정 아래의 값이다.
- 계획 셀 생략: ④에서 승인한 16셀 중 delay-r1, fail-r0·r1·r5, timeout-r1·r5는 재지 않았다(대표 사례로 대신, 사용자 지시로 추가 측정 없음).

### 6.3 RF-F49 순환 측정(D1·D2 각 5회, 후보 선정용)

한 실행 안에서 변형 none·conn(`connection_id`)·bcast(`broadcast_id, created_at DESC`)·connected(부분 id)를 차례로 만들고 지우며 쟀다.
분포: D1 ACTIVE 200·CLOSED 35,749·CONNECTING 20·FAILED 1,050·PREPARING 50, D2 ACTIVE 1,000·CLOSED 176,949·CONNECTING 100·FAILED 5,050·PREPARING 250
(D2 종료 방송 10만 건). 값은 회차 5개의 중앙값[범위], 변화율은 회차 안에서 none 대비.

| 지표 | D1 none | D1 conn | D2 none | D2 conn |
| --- | --- | --- | --- | --- |
| 대사 연결 조회 누적(conn-cycle) p50 ms | 949.9 | 97.4 (−90%) | 14,648.3 | 425.5 (−97%) |
| Hook hit p50 ms | 9.43 | 4.50 (−57%) | 18.44 | 3.34 (−82%) |
| Hook miss p50 ms | 7.20 | 2.26 (−69%) | 15.97 | 2.25 (−86%) |
| 연결 조회 hit(ACTIVE) 버퍼 | 1,002 | 4 | 4,955 | 4 |

bcast는 방송별 조회(종료 때 1회)만 줄였고 connected는 연결 조회·정렬에 효과가 없었다(RF-D028 (3)). 순서가 고정이라 위치 효과를 통제하지 못해
채택 판단은 6.4절로 했다. 인덱스 크기(VACUUM FULL 상태): conn D1 2,104KiB, D2 10,328KiB.

### 6.4 RF-F49 순서 통제 측정(D2·S1, none·conn, 각 5회)

- 순서: 홀수 회차 ABBA(none@1·conn@2·conn@3·none@4), 짝수 회차 BAAB. 측정 전 버리는 예열 1바퀴. 변형마다 ANALYZE, 읽기 측정 뒤 쓰기
  측정(2,000행, 단계마다 한 트랜잭션, 3회, 반복마다 정리·VACUUM). S1 분포: ACTIVE 20·CLOSED 3,030·CONNECTING 5·PREPARING 10(계 3,065. 요청한
  3,035보다 30건 많은 것은 LIVE 방송의 이전 CLOSED 세션이다, `PerfRf07Main` 시드 규칙).
- **방법 A(기본 집계)**: 위치 4개 모두 사용. 회차 r의 변형 v 대표값 = 그 회차에서 v가 놓인 두 위치 값의 평균. 회차별 변화율 =
  conn 대표값 ÷ none 대표값 − 1(같은 회차 안의 짝 비교). 5개 회차 변화율의 중앙값[최소~최대].
- **방법 B(사후 보정, 보조 분석)**: 결과를 본 뒤 위치 4의 쓰기 편차 때문에 정했다. 위치 4를 뺀다. ABBA 회차 변화율 = conn@2·conn@3 평균 ÷
  none@1 − 1, BAAB 회차 변화율 = conn@1 ÷ none@2·none@3 평균 − 1(둘 다 같은 회차 안의 짝 비교). 순서 균형 = (ABBA 회차 평균 + BAAB 회차 평균) ÷ 2.
  "방법 B 중앙"은 5개 회차 변화율의 중앙값이다.

| 지표(D2) | none 중앙 | conn 중앙 | 방법 A 변화율 중앙[범위] | 방법 B 순서 균형 |
| --- | --- | --- | --- | --- |
| conn-cycle p50 ms | 14,386.2 | 423.5 | −97.0% [−97.1~−96.7] | −96.7% |
| Hook hit p50 ms | 17.50 | 3.83 | −78.5% [−78.8~−75.3] | −73.6% |
| Hook miss p50 ms | 15.75 | 2.32 | −85.1% [−86.0~−84.3] | −82.4% |
| connected-later p95 ms(대상 밖) | 2.45 | 2.44 | +9.5% [−24.1~+30.8] | +15.3%(중앙 +19.4%) |
| connected-pass p95 ms(대상 밖) | 24.38 | 26.18 | +5.3% [−28.3~+56.9] | +18.1% |
| 쓰기 INSERT ms | 93.2 | 90.6 | −5.9% [−15.4~+53.0] | +14.6% |
| 쓰기 CONNECTING→ACTIVE ms | 70.9 | 55.9 | −23.1% [−24.3~+77.6] | +17.4% |
| 쓰기 ACTIVE→CLOSED ms | 94.9 | 117.9 | +28.3% [−14.5~+43.9] | +9.8% |

- D2 대상 밖 조회(connected-·expired-·broadcast-)의 실행 계획·버퍼는 none·conn이 같았다(connected 43, broadcast 4,955).
- S1(방법 A): conn-cycle p50 19.1→11.5ms(−38.8% [−40.5~−9.1]), Hook hit p50 4.69→4.27ms(−12.3%), miss 2.95→2.50ms(−15.2%). 쓰기 INSERT
  +21.1% [−45.7~+48.1], CONNECTING→ACTIVE +1.1% [−57.3~+20.1], ACTIVE→CLOSED +11.1% [−47.1~+40.1]로 회차별 부호가 섞이고 한 회차가
  크게 벗어나 판정하지 않았다. 방법 B 순서 균형 쓰기 +10.5%·−6.3%·+2.4%.
- 위치 효과(방법 A 원자료): D2에서 위치 4의 쓰기가 변형과 관계없이 달랐다(ACTIVE→CLOSED 약 −50%, CONNECTING→ACTIVE 약 +90%, INSERT 약 +70%,
  위치 1 대비). S1에는 같은 편차가 없었다. 위치 1의 읽기가 느린 경향도 있었다(BAAB 회차의 conn은 위치 4가 위치 1보다 Hook·연결 조회 p50이 25~54% 빨랐다).
  원인은 분석하지 않았다(범위 밖).
- 다음 대사 시작 간격 추정: 고정 지연 10초 + conn-cycle p50 중앙값 → none 약 24.4초, conn 약 10.4초. 추정이며 보장된 하한이 아니다.

### 6.5 제한 검증(실제 Flyway 상태, 표본 아님)

- S1 `--quick`(도구 재현성): none 구간에서 `connection_id` 앞 열 인덱스 없음, conn 구간에서 `rf07_conn`만 있음. 측정 도구가 시드 뒤 채택
  인덱스를 지우므로 none 변형에 남지 않는다.
- D2 `--adopted` 1회: Flyway가 만든 `ix_stream_sessions_connection_id`를 바꾸지 않고 정의를 확인했다(일치). 연결 조회 3종(hit ACTIVE·hit
  CLOSED·miss) 모두 이 인덱스로 Index Scan, 버퍼 4·4·3. conn-cycle p50 607ms, Hook hit p50 6.17ms·miss 3.71ms, hit ACTIVE 0.86ms. 6.4절 5회
  범위보다 높지만 같은 "예열 직후 첫 구간"인 BAAB conn@1(conn-cycle 542~550ms, Hook hit 5.56~5.76ms)과 비슷하다(n=1).
- 인덱스 크기: 실제 Flyway 적용 상태(행을 넣으며 채워짐) D2 13,352KiB. VACUUM FULL 비교 환경 10,328KiB와 물리 상태가 다르다. 실행 중 캐시
  read 0. 보고서의 자격증명·토큰 노출 0건, 예외 0건.

### 6.6 실제 MediaMTX 확인(e2e-media 1회)

- 조건: RF-06 반영(1a6d093) 작업 트리, 대사 꺼짐(`STREAMING_RECONCILIATION_ENABLED=false`, test-spec 조건). 이 PC는 호스트 포트 9997이
  Windows 예약 범위라, 저장소 밖 compose override로 Control API 호스트 포트만 `127.0.0.1:18997`로 바꿨다(미디어 8189/udp·8443/tcp·바인딩
  주소는 그대로. `docker port`로 127.0.0.1만 공개, Caddy 경유 `/v3/paths/list` 404 확인).
- 결과: M-1~M-4 통과. MediaMTX 경로·WebRTC 세션(publish·read)이 실행 전, 직후, 35초 뒤 모두 0. 재연결(M-3) 뒤 시청 쪽이 새 PeerConnection으로
  영상·음성을 받았다. 이전·새 송출 연결이 잠깐 함께 있었는지는 이 E2E 범위 밖이다.
- F48 종료 확인: 실제 MediaMTX의 종료 응답 시간과 `mediaStopped` 값은 **미측정**(기존 E2E·로그에 남지 않음). 간접 근거는 Backend 경고
  "송출 연결 종료를 확인하지 못함" 0건과 종료 뒤 MediaMTX 경로·세션 0이다. 간접 근거는 측정값이 아니다.

### 6.7 PR 리뷰(CodeRabbit) 대응: 측정 도구 Access 갱신과 기존 결과 영향

- 지적: 회차마다 로그인은 한 번뿐이라, 측정이 길어지면 Access Token이 만료될 수 있다. 근거: 운영 Access 유효 시간은 15분이다([MB-D012](../member/decisions.md#1-확정-결정),
  `JwtAccessTokenService.ACCESS_TOKEN_TTL`, 세션 만료가 더 이르면 그때까지). F48 한 회차는 종료 사례 예상 합계가 약 776초이고, 서버 기동을
  포함하면 실제로 약 14.5분이 걸렸다. 기본 지연에서 한 사례로 가장 긴 것은 delay-r5(약 225초)다. 허용 범위 안에서 지연을 늘리면 회차가
  15분을 넘는다.
- 기존 결과 영향: 없음. 근거는 두 가지다. (1) 종료 사례는 200이 아닌 응답이면 실행을 멈추므로, 401은 표본이 되지 않고 자동 재시도도 없다. 예외: 점유 표본의 지표 조회는
  401이면 Refresh 뒤 한 번 다시 읽는다(원래 있던 동작, 종료 요청 시간과 무관).
  (2) F48 본 측정 보고서 5개(`rf07-stop-run1-20261222-152702`·`run2-…-154140`·`run3-…-155621`·`run4-…-161058`·`run5-…-162537`.
  예비 실행 `run1-…-150923`·`-151944`는 제외)는 모두 사례 행 19개(종료 15·점유 1·정합성 3)가 빠짐없이 있고, 정합성 행의 응답은 모두 200 또는 "시간 초과"다. 보고서에 401·
  `Refresh 실패`는 0건이다(`.tsv`의 "401" 일치 2건은 `4079.2401` 같은 측정값 숫자다). 따라서 재측정하지 않는다.
- 도구 변경(측정 뒤, 측정 수치와 무관): `PerfRf07Main.AccessWindow`.
  - 측정 구간(종료 사례 하나, 점유 사례, 정합성 사례 하나)을 시작하기 전, 즉 타이머 밖에서 남은 유효 시간을 확인한다. 남은 시간이
    "그 구간 예상 소요 + 60초"보다 짧으면 기존 `POST /api/v1/auth/refresh`로 한 번 갱신한다. 다시 로그인하지 않는다(OTP·로그인 제한).
  - Refresh가 실패하면 재시도하지 않고 측정을 끝낸다. 한 구간이 유효 시간 안에 끝날 수 없으면 시작 전에 실패한다.
  - 정합성 점검은 응답 코드를 그대로 표에 적으므로, 401이면 적지 않고 측정을 끝낸다(`requireAuthenticated`).
  - 허용 지연 상한(1,999ms, 읽기 제한 2초 미만)에서도 가장 긴 종료 사례 + 여유가 유효 시간 안이다(테스트로 확인, 측정은 하지 않음).
  - 운영 인증 정책·유효 시간·[FE-D007](../frontend/decisions.md#1-확정-결정)은 바꾸지 않았다.
- 소스 구분: 6.1의 측정 소스 요약(F48 3dedaa45eb7588df 등)은 측정 당시 소스다. 대응 뒤 파일 SHA-256 앞 16자는 `PerfRf07Main.java`
  3c8d308bfde7c122(커밋 1472cd8) → f90b6dfe1c24bc53, `PerfRf07SupportTest.java` fe323232125025de → e5138745fa654c67이다. 대응 뒤 소스로는
  다시 측정하지 않았다.

## 7. RF-08 측정과 검증 (RF-D029·RF-D030)

2026-12-22 22:08~23:59 KST, Issue #232. 운영 코드는 `origin/main` 74a1bd8과 같다(측정 도구·테스트만 추가, 미커밋). 이 PC(Windows 10,
메모리 16GB)의 Testcontainers(PostgreSQL 17, Redis 7.4)에서 쟀다. 채택 여부는 여기 적지 않는다([RF-D029](decisions.md#1-확정-결정) (6)).
표의 값은 회차별 결과의 중앙값이고 괄호는 최소~최대다. 원자료는 `backend/app/build/chatload`·`backend/app/build/perf`(Git 밖)다.

### 7.1 실행

| 측정 | 명령(`./gradlew …`) | 결과 |
| --- | --- | --- |
| SEND 집중·분산·중복·구독·접속자 수 | `:app:chatRf08 --args="--plan=focus,focus-off,spread,duplicate,subscribe,presence --run=1 --seconds=20/60/5"`. 회차마다 `--run`을 바꿔 5번 실행했다. 1~3회차는 묶음 순서만 바꿨고 4·5회차는 `focus`·`spread`만 쟀다 | 5회차 모두 끝남. 전체 재연결 3회 중 2회 `SYSTEM_FAILURE`(7.3절, 표본에서 빼지 않음) |
| 기준 부하(CH-D057) | `:app:chatLoadTest --args="--runs=1000x20@0,1000x20@0,1000x20@0"` | 3회 PASS |
| 목록 17개 사례 | `:app:perfRf08 --args="--runs=1"`, 회차 1~5(여러 회차는 `--runs=2-5`처럼 붙임표로 적는다) | 5회차 끝남. 1회차 뒤 2회차 도중 PC 메모리 부족으로 실행이 중지됐다. 그 2회차는 표본에서 빼고 2~5회차를 다시 쟀다 |
| 끝난 방송 채팅 기록(별도 집계) | `:app:perfRf08 --args="--ended --runs=1"`, 회차 1~5 | 5회차 끝남 |

예비 실행의 수치는 쓰지 않는다. 예비 실행에서 도구 결함 2건을 고쳤다: 중복 전송의 전달 건수를 0으로 셈(전파 메시지에 clientMessageId가 없어
본문 표식으로 바꿈), 논리 삭제 시간에 지울 행을 고르는 시간이 섞임.

### 7.2 SEND

방송 20개, 연결 100개(방송마다 5개), 발신 회원 100명, 80건/s, 워밍업 20초·측정 60초. 회차마다 4,800건을 보내 24,000건을 받았고 누락·중복은 없다.
회원별 최다 전송은 1초 1건·10초 9건으로 전송 제한에 걸리지 않았다.

| 지표 | 집중(방송 1개, 5회) | 분산(방송 20개, 5회) | 계측 끔·집중(3회) |
| --- | --- | --- | --- |
| 구독자 수신 p50 / p95 ms | 8.6 (8.4~10.3) / 11.3 (11.1~31.7) | 8.7 (8.5~9.7) / 11.2 (11.0~18.7) | 9.1 (8.5~9.4) / 16.8 (11.4~18.1) |
| 서버 처리 p50 / p95 ms | 6.9 (6.8~8.4) / 9.3 (9.1~25.9) | 7.0 (6.8~7.9) / 9.2 (9.0~15.0) | — |
| 트랜잭션 p50 / p95 ms | 4.48 (4.42~5.35) / 6.0 (5.9~17.7) | 4.50 (4.42~5.05) / 5.9 (5.8~9.6) | — |
| 잠금 대기 추정 p50 / p95 ms | 0.06 (0.03~0.06) / 0.22 (0.21~4.48) | 0.06 (0.04~0.06) / 0.22 (0.21~0.38) | — |
| 두 번째 잠금 호출 p50 ms | 0.42 (0.41~0.49) | 0.42 (0.41~0.47) | — |
| 방송 상태 / 닉네임 조회 p50 ms | 0.51 / 0.46 | 0.51 / 0.46 | — |
| 메시지당 SQL 수 / 연결 풀 대기 | 8 / 0 | 8 / 0 | — |

- 집중과 분산의 차이는 보내는 방송뿐이지만 다음도 함께 달라진다: 집중에서는 받는 연결이 5개뿐이라 연결당 수신량이 20배이고, 발신자 95명은 대상 방송을
  구독하지 않는다.
- 잠금 대기는 DB가 직접 알려 주지 않아 "첫 잠금 호출 − 같은 실행의 재획득 호출 중앙값"으로 추정했다. SQL 시간에는 DB 왕복이 들어 있다.
- 집중 3회차는 잠금 대기 추정 p95 4.48ms·p99 56.7ms, 트랜잭션 p99 72.8ms, 수신 p99 86.3ms로 튀었다. 원인은 확인하지 않았다. 고정 부하(80건/s)라 최대 처리량은 알 수 없다.
- 계측 끔은 1~3회차에만 쟀다. 같은 회차의 집중 p95(14.7·11.2·31.7ms)와 계측 끔 p95(18.1·11.4·16.8ms)에서 계측 때문에 느려지는 경향은 보이지 않았다.
- 순차 중복(3회, 회차마다 50건): 신규 SQL 8개·서버 처리 p50 12.3ms, 재전송 SQL 3개·5.8ms.
- 같은 메시지 동시 전송(3회, 회차마다 100쌍, 서로 다른 연결): 모든 쌍의 처리 구간이 겹쳤고 저장 1건·연결마다 전달 1건·요청 결과(SENT 1, DUPLICATE 1)가 모두 맞았다.

기준 부하 1,000연결·20건/s: 3회 모두 3,600건 전송·3,600,000건 수신, 누락·중복 0, 수신 p95 18.1·18.7·18.3ms, p99 22.9·24.4·22.8ms
([CH-D058](../chat/decisions.md#1-확정-결정) 기준 안).

### 7.3 구독·접속자 수 (가벼운 측정, 3회)

구독 성공은 서버가 브로커 등록을 확인하고 보낸 RECEIPT를 받은 시점이다. 그 뒤 브로커 등록 수와 확인용 메시지 수신으로 다시 확인했다.

| 항목 | 결과 |
| --- | --- |
| 1,000연결 동시 구독 | 모두 성공. p95 810ms (787~824), 연결 풀 대기 최대 190건, 대기 최장 지속 0.84초, 획득 시간 초과 0 |
| 전체 끊김 뒤 동시 재연결 | 1회차 416건·3회차 78건이 TCP 연결 거부(`ConnectException`), 2회차 모두 성공. 연결 시작부터 RECEIPT까지 p95 1,120ms (679~2,089, 성공한 연결만) |
| 접속자 수 전체 갱신, 방송 10 / 100 / 1,000개 | p50 27 / 196 / 1,638ms, p95 51 / 326 / 1,934ms(1,000개: 1,870~2,260). SQL은 방송 수와 같다. 1,000개에서 SQL 합 427ms, Redis 합 711ms(p50) |

- 연결 거부 때 서버 로그에 경고·오류가 없었다. 앱이 없는 Java 소켓 서버에 1,000개를 동시에 연결해도 이 PC에서 297~898건이 거부됐다. OS 접속 대기열이
  원인으로 보이지만 추정이고, Linux에서는 확인하지 않았다. 화면은 0.5~1초로 흩어 다시 연결하고 실패하면 재시도하므로 이 조건은 화면보다 가혹하다.
- 접속자 수는 회차당 9~10회라 p95가 사실상 최댓값이다. 병목을 찾는 용도로만 쓴다.

### 7.4 목록과 부분 인덱스 후보 (5회, ABBA·BAAB)

후보: 채팅 `(broadcast_id, id)`, 댓글 `(broadcast_id, created_at DESC, id DESC)`에 `WHERE deleted_at IS NULL`. 측정 컨테이너에서만 만들고 지웠다.
변형마다 응답 본문(내용·정렬·커서·전체 수)과 커서 20쪽 순회가 같음을 확인했다. 변화율은 회차별 변화율의 중앙값이다.

| 댓글(5만 건 방송) | API p50 ms | API p95 ms | COUNT 실행 ms | COUNT 버퍼 |
| --- | --- | --- | --- | --- |
| 삭제 5% 첫 쪽 | 14.6 → 8.8, -40% | 23.3 → 12.1, -42% | 11.4 → 6.7, -41% | 2,083 → 237 |
| 삭제 5% 중간 쪽 | 18.7 → 12.3, -35% | 24.2 → 15.2, -37% | 11.3 → 6.6, -39% | 2,083 → 237 |
| 삭제 5% 마지막 쪽 | 23.6 → 15.8, -32% | 33.3 → 19.0, -41% | 12.0 → 6.5, -45% | 2,083 → 237 |
| 삭제 50% 첫 쪽 | 14.0 → 6.9, -53% | 20.3 → 9.3, -54% | 10.0 → 3.3, -68% | 2,083 → 128 |
| 삭제 50% 중간 쪽 | 17.5 → 9.4, -48% | 26.2 → 13.1, -48% | 10.8 → 3.5, -64% | 2,083 → 128 |
| 삭제 50% 마지막 쪽 | 21.4 → 11.2, -46% | 28.8 → 13.4, -51% | 10.0 → 4.1, -65% | 2,083 → 128 |
| 50건 방송 첫 쪽 | 4.0 → 3.9, 0% | 5.7 → 5.7, +1% | 0.11 → 0.04, -66% | 53 → 4 |

5만 건 방송의 6개 사례는 5회 모두 API p50·p95가 줄었다. COUNT는 Bitmap Heap Scan에서 Index Only Scan으로 바뀌었다. 측정 전에 VACUUM을 했으므로
힙 가시성 정보가 오래된 운영 테이블에서는 COUNT 이득이 줄 수 있다.

채팅 9개 사례(10만 건 방송 3개·만료 경계)는 후보가 있어도 실행 계획이 기본 키 역방향·정방향 스캔 그대로였고 버퍼도 같았다. API p50 변화율은 회차마다
부호가 바뀌어(예: 삭제 5% 최신 -17·+31·-11·+20·-18%) 개선으로 보지 않는다. 100건 방송만 후보 인덱스를 썼고 API p50은 3.7ms로 같다.

| 쓰기(2,000행 묶음, 행당) | 채팅 | 댓글 |
| --- | --- | --- |
| INSERT µs | 13.2 → 15.8, +20% | 5.7 → 7.9, +33% |
| 논리 삭제 µs | 36.0 → 41.8, +11% | 16.1 → 17.7, +6% |
| 후보 인덱스 크기 / 전체 인덱스 증가 | 9.2MB / +20% | 3.8MB / +35% |

쓰기는 묶음 SQL의 행당 비용이다. 한 건씩 쓰는 API의 응답 시간은 재지 않았다.

### 7.5 끝난 큰 방송의 최신 채팅 기록 (별도 데이터, 5회)

방송 1은 이틀 전에 끝난 10만 건(삭제 5%), 그 뒤 다른 방송 500개에 27만 건. 모두 보관기간 안이다. 끝난 방송도 기록을 조회하지만
([CH-D011](../chat/decisions.md#1-확정-결정)) 공개 목록에는 나오지 않아([BC-D031](../broadcast/decisions.md#1-확정-결정)) 주소로 직접 열거나 보던 중에
끝난 경우에만 생긴다. 운영에서 얼마나 자주 생기는지는 모른다.

| 지표(최신 쪽) | 운영 인덱스 | 부분 인덱스 추가 |
| --- | --- | --- |
| API p50 / p95 ms | 41.4 (41.1~41.6) / 54.6 (53.2~57.4) | 41.6 (41.0~42.9) / 53.9 (52.6~56.8) |
| DB 실행 ms | 36.3 (34.2~41.5) | 33.6 (32.4~55.8) |
| 버퍼 / 걸러 낸 행 | 5,335 / 270,002 | 5,335 / 270,002 |
| 읽는 노드의 예상 행 / 실제로 찾은 행 | 약 95,300 / 31 | 약 95,400 / 31 |
| 고른 계획과 예상 비용 | 기본 키 역방향, 5.87 | 기본 키 역방향, 5.87 |

- 둘째 쪽(`before` 커서)은 버퍼 5, API p50 6.0ms다. 느린 것은 커서가 없는 최신 쪽이다.
- 확인한 사실: 통계는 방송 1의 비율을 약 27%로 맞게 잡았고(실제 27%), 그 방송의 최신 메시지 뒤에 다른 메시지 270,001건이 있다. 기본 키를 못 쓰게 한
  대조군은 방송별 인덱스를 골랐고 예상 비용이 7.08~7.29로 기본 키보다 높았다(실행 0.05~0.13ms, 버퍼 4).
- 추정: LIMIT 비용 계산이 맞는 행이 고르게 퍼져 있다고 보고 기본 키 스캔이 일찍 끝날 것으로 판단했다.
- 대조군은 원인 분석용이다. 개선 효과의 근거로 쓰지 않는다.

### 7.6 간헐 실패 판정과 검사 (2026-12-23 00:05~00:12)

- `ChatMessageSendIntegrationTest`의 `anonymousConnectionCannotSubscribePersonalErrorQueue`(CI에서 10초 안에 ERROR 프레임을 받지 못한 적이 있음)는
  SEND가 아니라 구독 거부 경로다. 1641d17 뒤 이 경로와 테스트는 바뀌지 않았다. 클래스를 7회 더 실행해 모두 통과했다(회차마다 30건, 대상 테스트 0.02~0.04초).
  기존 3회와 합쳐 변경 전 상한 10회다. **이 PC·이 범위에서 재현되지 않았고 원인은 미확정이다.** CI에서 다시 실패하면 재검토한다.
- 화면(`frontend`): 아래 대응표. lint·typecheck 통과, 전체 Vitest 124개 파일 2,498건 통과, build 성공. 채팅 사건과 댓글 쓰기의 정합 테스트 4건을 더했고 결함은 나오지 않았다.
- 측정 도구 테스트 `chatload.*`·`perfload.*` 225건 통과(2026-12-22 21:42, 끝난 방송 사례를 더하기 전). 그 뒤에는 바꾼 도구의 단위 테스트만 다시 실행해 통과했다.
- Commit 전 `:app:build`(2026-12-23 17:30~17:49, `main` 병합 전 코드): 성공. App 테스트 1,325건, 실패 0·건너뜀 0. 실행 5개·UP-TO-DATE 36개.

| 화면 정합 항목 | 확인한 테스트(기존 테스트로 충분하면 새로 만들지 않음) |
| --- | --- |
| 방송 ID 변경 | `BroadcastDetailPage.test` "방송 ID가 바뀌면 이전 방송의 요청을 취소…"·"다른 방송으로 바뀌면 이전 연결을 닫고…", `useChatConnection.test` "방송이 바뀌면 이전 연결을 정리…", `useCommentCache.test` "다른 방송으로 들어오면…" |
| 인증 세대 변경 | `ChatComposer.test` "회원이나 인증 세대가 바뀌면…", `CommentSection.write.test` "인증 세대·화면 이탈" 묶음, `useChatConnection.test` "로그아웃하면 바로 보낼 수 없고…" |
| 화면 이탈·재진입 | `ChatComposer.test` "화면이 사라지면…", `CommentSection.write.test` "등록을 기다리는 동안 화면을 떠나도…", `BroadcastDetailPage.test` "첫 확인은 이번 진입의 것만 쓴다…" |
| 늦은 이벤트·응답 | 위 방송 변경 테스트, 추가한 "댓글을 등록하는 중에 방송 삭제 알림이 오면…" |
| 중복 구독·정리 | `BroadcastDetailPage.test` "StrictMode의 이중 실행에도 열린 연결은 하나다", 추가한 "StrictMode의 이중 실행에도 살아 있는 채팅 구독은 하나다" |
| 채팅 사건과 댓글 쓰기 | 추가한 3건: ENDED 전환, 방송 삭제, 재연결 |

### 7.7 추가 측정 (2026-12-23 00:47~01:46, 결정 라운드 뒤)

운영 코드는 7.1절과 같다. 5회차, 회차마다 새 컨테이너와 서버. 목록은 ABBA·BAAB, 변화율은 회차별 변화율의 중앙값이다. 명령은 `:app:chatRf08
--args="--plan=reconnect --run=1"`과 `:app:perfRf08 --args="--history --runs=1"`이고, 회차 번호를 1~5로 바꿨다. 목록은 `--history` 자리에 `--history-regress`와 `--replace`도 넣어 따로 실행했다. 모든 응답 본문이 변형 사이에 같았다.
예비 실행에서 고친 도구 결함: 교체 측정의 통계 갱신 누락, 댓글 작성 요청의 `expectedMemberId` 누락, 두 구성의 인덱스 생성 방식이 달라 크기 비교가 불공정함.

**댓글 인덱스 교체**(기존 인덱스를 지우고 부분 인덱스만 둠). "정리 전"은 댓글의 5%를 지우고 5%를 고치고 5%를 더한 뒤 VACUUM하지 않은 상태다.

| 사례 | API p50 ms, VACUUM 뒤 | API p50 ms, 정리 전 |
| --- | --- | --- |
| 5만 건·삭제 5%, 첫 / 중간 / 마지막 쪽 | 14.4→8.7 (-40%) / 18.4→12.3 (-34%) / 21.7→16.0 (-28%) | 13.9→11.2 (-21%) / 19.5→14.7 (-25%) / 23.9→17.3 (-27%) |
| 5만 건·삭제 50%, 첫 / 중간 / 마지막 쪽 | 13.5→6.4 (-53%) / 16.9→9.1 (-47%) / 20.3→11.3 (-45%) | 12.9→9.3 (-27%) / 16.1→11.1 (-31%) / 19.7→13.6 (-32%) |
| 1,000건 방송, 첫 / 마지막 쪽 | 4.26→4.19 (+2%) / 3.27→3.45 (0%) | 3.33→3.28 (-3%) / 2.58→2.41 (-13%) |
| 50건 방송, 첫 쪽 | 4.30→3.99 (+2%) | 3.23→3.38 (-2%) |

- 5만 건 방송은 두 상태 모두 5회 전부 p50·p95가 줄었다. 작은 방송은 회차마다 부호가 바뀌어 차이로 보지 않는다.
- COUNT: VACUUM 뒤에는 Index Only Scan(Heap Fetches 0, 버퍼 1,887→237·128), 정리 전에는 두 구성 모두 Bitmap Heap Scan(버퍼 2,090→1,988, 2,009→1,834)이다.
  정리 전의 이득은 삭제된 행을 읽지 않아 생긴다. Index Only Scan이 힙을 많이 읽는 중간 상태(Heap Fetches > 0)는 나오지 않아 재지 못했다.
- 쓰기(행당): INSERT 5.17→5.38µs(+2%), 논리 삭제 18.6→15.6µs(-16%), 본문 수정 20.1→20.3µs(0%). 전체 인덱스 8.0→6.7MB(-17%).
- 댓글 작성 API: p50 7.25→6.89ms(-5%, 회차별 -14~+15%), p95 9.3→9.2ms(+4%, 회차별 -18~+34%). 차이로 보지 않는다.

**채팅 기록 쿼리 후보**: `broadcast_id between :b and :b … order by broadcast_id, id`. 조건과 순서는 원래 쿼리와 같다. 측정 서버에서만 SQL을 바꿨다.
임시 DB에서 "방송의 최소·최대 ID로 범위 제한" 후보도 비교했다. 빨랐지만 버퍼가 12~42로 더 많아 정식 측정에서 뺐다.

| 사례 | API p50 ms | DB 실행 ms | 버퍼 |
| --- | --- | --- | --- |
| 조용한 10만 건 방송 최신 쪽 | 64.9 → 3.8 (-94%) | 60.8 → 0.03 | 9,287 → 4 |
| 조용한 10만 건 방송 재연결 복구(`after`) | 66.4 → 3.6 (-95%) | 60.5 → 0.04 | 8,003 → 4 |
| 조용한 10만 건 방송 가장 오래된 쪽(`before`) | 17.5 → 3.8 (-78%) | 12.2 → 0.02 | 1,979 → 5 |
| 진행 중 20만 건 방송 가장 오래된 쪽 | 29.6 → 3.5 (-88%) | 25.3 → 0.03 | 3,954 → 6 |
| 최신 1만 건이 연속 삭제된 방송 최신 쪽 | 9.2 → 6.1 (-33%) | 4.3 → 1.4 | 717 → 591 |

- 쿼리에 방송 상태가 없어, 끝난 방송뿐 아니라 오래 조용한 LIVE·INTERRUPTED 방송도 같다. 진행 중인 방송도 가장 오래된 쪽은 느렸다.
- 나머지 18개 사례의 p50 변화율 중앙값은 -10~+8%이고 회차마다 부호가 바뀐다. 짝수 회차(후보 먼저)에서 후보가 느린 쪽으로 몰려 순서 영향이 보인다.
  p95가 10%를 넘게 늘어난 사례 3개(진행 중 20만 건 복구 5.25→5.51ms, 740건 최신 4.31→4.48ms, 삭제 50% 중간 `after` 4.92→5.42ms)도 부호가 섞이고
  버퍼가 늘지 않았다. 버퍼가 늘어난 사례는 조용한 방송 둘째 쪽 4→6, 만료 경계 425→455다.
- 진행 중 20만 건 방송의 복구 조회에서는 플래너가 후보에서도 기본 키를 골라 정렬했다(버퍼 5). 후보가 특정 인덱스를 강제하지 않는다.

**화면 조건의 전체 재연결**: 1,000연결(로그인 501)을 동시에 끊고 화면 정책([FE-D164](../frontend/chat/decisions.md#1-확정-결정)·FE-D165·FE-D167)대로 복구했다.

| 회차 | 첫 시도 성공 | WebSocket 연결 최종 복구 | 시도 합계 / 최대 | RECEIPT p95 | 놓친 기록까지 모두 복구 | 회원 확인 실패(시도마다 셈) | 기록 조회 실패 | DB 연결 대기 최장 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | 69.4% | 100% | 1,306 / 2 | 5.13초 | 4건 미완료 | 199 | 4 | 2.6초 |
| 2 | 92.5% | 100% | 1,075 / 2 | 5.04초 | 5.25초 | 56 | 0 | 4.1초 |
| 3 | 96.6% | 100% | 1,034 / 2 | 5.14초 | 5.49초 | 36 | 0 | 2.9초 |
| 4 | 91.0% | 100% | 1,090 / 2 | 4.13초 | 11건 미완료 | 106 | 11 | 3.0초 |
| 5 | 82.0% | 100% | 1,180 / 2 | 5.36초 | 5.71초 | 106 | 0 | 2.4초 |

- 연결 실패는 모두 WebSocket이 열리기 전(TCP·업그레이드) 단계의 `ClosedChannelException`이다. STOMP CONNECT·SUBSCRIBE·수신 단계의 실패는 0이다.
  회원 확인·기록 조회 실패도 같은 예외였다. 원인은 확정하지 않았다. Windows 접속 대기열은 추정이다.
- 확인할 수 있는 연결에서 누락 0, 중복 수신 0. Topic 구독·세션·서버 연결·접속자 수 API가 모두 1,001로 실제 연결 수와 같아 이전 연결이 남지 않았다.
  기록 조회에 실패한 15개 연결은 누락을 확인하지 못했다(화면은 "다시 시도"를 보인다).
- 다섯 번 모두 PC CPU가 100%였다. 클라이언트 1,000개와 서버·DB가 한 PC에 있으므로 복구 시간은 서버의 성능으로 보지 않는다. 클라이언트는 브라우저가 아니라 Java다.
- DB 연결 획득 시간 초과 0. 대기 최장 4.1초로 정밀 측정 기준(5초)에 닿지 않았다.

**정정(2026-12-23)**: 위 표의 "회원 확인 실패"는 회원 수가 아니라 시도마다 센 횟수다. 다시 시도한 회원은 회원 확인도 다시 하므로 마지막에 읽기 전용으로 남은
회원 수는 이 원자료로 정확히 알 수 없다. 측정 도구가 마지막 상태를 남기지 않은 검증 누락이며, 7.9절에서 도구를 고쳐 다시 쟀다.

원자료(`metrics.tsv`)를 다시 집계하면 범위는 정해진다. 회원 확인에 실패한 시도는 연결 실패로 끝나 다시 시도했거나 읽기 전용으로 연결됐다. 연결된 뒤 끊긴 것은 0건이라
"읽기 전용 회원 = 회원 확인 실패 - 둘 다 실패한 시도"이고, 둘 다 실패한 시도는 연결 실패 수를 넘지 못한다. 7.9절의 값(23 - 0 = 23명, 56 - 51 = 5명)도 이 식과 맞는다.

| 회차 | 회원 확인 실패 | 연결 실패 | 읽기 전용 회원의 범위(501명 중) | 전송 가능 상태 복구의 범위 | 이력 복구(1,000) |
| --- | --- | --- | --- | --- | --- |
| 1 | 199 | 306 | 0~199명 | 60.3~100% | 99.6% |
| 2 | 56 | 75 | 0~56명 | 88.8~100% | 100% |
| 3 | 36 | 34 | 2~36명 | 92.8~99.6% | 100% |
| 4 | 106 | 90 | 16~106명 | 78.8~96.8% | 98.9% |
| 5 | 106 | 180 | 0~106명 | 78.8~100% | 100% |

**p95가 10%를 넘게 늘어난 3개 사례**(ms, 회차별 "변경 전 두 구간 / 변경 후 두 구간". 홀수 회차는 전·후·후·전, 짝수 회차는 후·전·전·후 순서)

| 사례(변화율 중앙값) | 1회 | 2회 | 3회 | 4회 | 5회 |
| --- | --- | --- | --- | --- | --- |
| 진행 중 20만 건 복구 `after` (+18.1%) | 6.07·4.86 / 5.25·4.04 | 5.26·4.07 / 6.05·4.97 | 6.52·3.99 / 4.86·4.96 | 4.42·4.65 / 6.30·7.10 | 6.09·5.43 / 8.71·4.91 |
| 진행 중 740건 최신 (+12.1%) | 5.50·3.13 / 3.71·3.22 | 3.66·3.84 / 5.24·3.72 | 5.16·3.46 / 5.98·3.68 | 4.17·3.61 / 9.55·3.55 | 4.89·5.92 / 4.14·3.70 |
| 삭제 50% 방송 중간 `after` (+11.7%) | 5.36·3.97 / 5.07·4.81 | 5.30·4.85 / 7.41·4.06 | 5.64·6.03 / 5.87·4.83 | 5.63·4.08 / 7.10·3.75 | 5.49·4.35 / 6.89·4.13 |

- 같은 변형을 한 회차 안에서 두 번 잰 p95도 중앙값 26%(75% 지점 48%) 달랐고, 205쌍 중 79%가 10%를 넘게 달랐다(8ms 미만 구간). 이 측정은 이 크기의 p95 차이를
  가려내지 못한다. 회차의 첫 구간이 대체로 느려, 새 쿼리가 먼저인 짝수 회차에서 새 쿼리가 느리게 나온다. 다만 순서만으로 설명되지는 않는다: 삭제 50% 사례는
  순서가 반대인 1·5회차도 +5.9·+12.0%로 5회 중 4회 늘었다.
- 버퍼는 5→5, 34→34, 15→13으로 늘지 않았다. DB 실행 시간은 0.034→0.045ms, 0.058→0.055ms, 0.150→0.045ms다. 첫 사례의 +0.011ms는 다섯 번 모두 늘어난
  실제 증가다(기본 키로 읽은 뒤 정렬 1회 추가). 다만 p95 차이 0.25ms의 일부만 설명한다. 나머지 두 사례는 DB 쪽 증가가 없다.
- 따라서 "회귀가 없다"가 아니라 "순서 영향과 반복 편차 때문에 판정하지 못했고, DB 작업량은 거의 늘지 않았다"로 적는다. 수용 판단은 [RF-D030](decisions.md#1-확정-결정) (2)다.

### 7.8 구현 뒤 제한 검증 (2026-12-23 14:32~14:37, 1회, 표본 아님)

`:app:perfRf08 --args="--applied --runs=1"`. Flyway가 만든 상태와 운영 쿼리를 그대로 쟀고, 도구가 변경 전 상태(옛 댓글 인덱스, 변경 전 채팅 SQL)를 되살려 비교했다.
순서는 후·전·전·후이고 첫 구간과 변경 후 실행 계획은 Flyway 상태 그대로다. 채팅 67만 건, 댓글 12.5만 건이다. 모든 응답 본문과 커서 순회가 변경 전과 같았다.

| 사례 | API p50 ms(전 두 구간 / 후 두 구간) | 버퍼(전 → 후) | 측정 후보와 비교 |
| --- | --- | --- | --- |
| 조용한 10만 건 최신 | 62.3·63.3 / 5.0·3.0 | 9,287 → 4 | 계획·버퍼 같음 |
| 조용한 10만 건 복구 `after` | 64.7·64.9 / 4.2·3.3 | 8,003 → 4 | 계획·버퍼 같음 |
| 조용한 10만 건 가장 오래된 쪽 | 16.6·16.1 / 4.4·2.5 | 1,979 → 5 | 계획·버퍼 같음 |
| 진행 중 20만 건 가장 오래된 쪽 | 29.0·28.9 / 3.6·2.7 | 3,954 → 6 | 계획·버퍼 같음 |
| 나머지 채팅 10개 사례 | 2.6~5.1 / 2.4~5.2 | 조용한 방송 둘째 쪽 4 → 6, 나머지 같음 | 계획·버퍼 같음 |
| 댓글 5만 건·삭제 5%, 첫 / 중간 / 마지막 쪽 | 12.8·13.0 / 8.8·7.7, 17.1·16.8 / 12.6·11.4, 20.8·20.7 / 16.0·14.8 | COUNT 1,887 → 423 | 계획 같음, 버퍼 다름 |
| 댓글 5만 건·삭제 50%, 첫 / 중간 / 마지막 쪽 | 12.8·12.7 / 6.7·5.5, 16.5·16.0 / 9.4·8.4, 19.4·19.5 / 11.2·10.8 | COUNT 1,887 → 225 | 계획 같음, 버퍼 다름 |
| 댓글 50건 방송 첫 쪽 | 3.4·3.0 / 3.6·3.3 | COUNT 54 → 4 | 계획·버퍼 같음 |

- 댓글 인덱스 정의는 측정 후보와 같다: `(broadcast_id, created_at DESC, id DESC) WHERE (deleted_at IS NULL)`. COUNT 버퍼가 후보(237·128)보다 큰 것은 후보는 데이터를
  넣은 뒤 만들었고 Flyway 인덱스는 빈 테이블에 만든 뒤 행을 넣으며 채워져 덜 빽빽하기 때문으로 본다(추정). 목록 버퍼도 같은 이유로 최대 9% 늘었지만 API 시간은 줄었다.
- (`after`는 이 뒤에 행 비교로 바꿨다. 그 확인은 7.11절이다.) 구현한 채팅 SQL의 조건·정렬은 측정 후보와 같은 모양이다. 도구는 실제 SQL이 그 모양일 때만 변경 전 SQL을 되살리고 아니면 멈추는데, 이 실행은 멈추지 않았다.
- SEND 운영 코드는 바꾸지 않아 SEND 전후 측정은 하지 않았다.

**통계가 낡았을 때의 `after` 계획 확인**(코드 리뷰 지적으로 추가, 1회, 임시 PostgreSQL 17, SQL 직접 실행). 채팅 50만 건을 ANALYZE한 뒤 4.9만 건(자동 ANALYZE 기준 10% 미만)을
더 넣고, 대상 방송의 비중이 20%인 진행 중 방송을 101건 조회했다.

| 커서 뒤 전체 방송의 행 | 통계 최신: 등호 → between, 실행 ms(버퍼) | 통계 낡음: 등호 → between, 실행 ms(버퍼) |
| --- | --- | --- |
| 150 | 0.27(9) → 0.19(12) | 0.25(9) → 0.34(12) |
| 1,000 | 0.25(14) → 0.53(24) | 0.47(13) → 0.50(23) |
| 5,000 | 0.44(13) → **2.24(80)** | 0.23(14) → **4.83(80)** |
| 20,000 | 0.23(14) → 0.39(14) | 0.35(14) → **6.06(291)** |
| 45,000 | 0.41(14) → 0.20(14) | 0.28(13) → **10.15(643)** |

- 새 쿼리가 기본 키로 읽은 뒤 정렬하는 계획을 고르면, 정렬 때문에 101건에서 멈추지 못하고 커서 뒤 모든 방송의 행을 읽는다. 등호 쿼리는 진행 중 방송이면 약 500행에서 멈춘다.
- 이 계획은 플래너가 커서 뒤 행이 적다고 볼 때 고른다. 통계가 최신이면 2만 행부터 복합 인덱스로 바뀌었다. 통계가 낡으면 마지막 ANALYZE 뒤에 쌓인 행 수까지 비용이 커질 수 있다.
- 비중이 1%로 줄거나 60%로 늘어난 경우도 4.5만 행에서 새 쿼리는 11~12ms였다(등호 2.9·12.5ms). 최신·`before` 조회는 이 확인에 넣지 않았다.

### 7.9 재연결 재측정과 연결 거부 확인 (2026-12-23)

**원인 구분**: JDK HttpClient(Java 17)에서 실패 모양을 재현했다. Windows와 Linux가 같다.

| 상황 | 예외 |
| --- | --- |
| 듣지 않는 포트(연결 거부) | `ConnectException` ← `ClosedChannelException` |
| 연결된 뒤 응답 없이 정상 종료 / RST | `IOException` ← `EOFException` / `SocketException` |
| 연결된 뒤 응답 없음 | `HttpTimeoutException` |

7.7절의 실패는 가장 안쪽 예외(`ClosedChannelException`)만 남아 있어, 재현한 네 모양 가운데 연결 거부와 일치한다는 것까지만 말할 수 있다. 도구가 예외 전체를 확인해 "연결 거부"로 따로 적게 고친 뒤의 재측정에서는 실패가 모두
연결 거부로 확인됐다. HTTP 요청을 보내기 전이라 응답 코드가 없고, 4xx·5xx·시간 초과는 0건이다. 서버 로그의 WARN·ERROR도 0건이다.

**재측정**(14:37~14:42, `:app:chatRf08 --args="--plan=reconnect --run=1"`을 `--run`만 1·2·3·4·5로 바꿔 5번 실행, 조건은 7.7절과 같음). 세 복구율은 분모와 뜻이 다르므로 합치지 않는다.

| 회차 | 첫 시도 성공 | WebSocket 연결 복구(RECEIPT까지, 1,000) | 이력 복구(1,000) | 회원의 전송 가능 상태 복구(501) | 연결 거부: 연결 / 회원 확인 / 이력(시도마다 셈) | 판정 |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | 100% | 100% | 100% | 100% | 0 / 0 / 0 | 정상 |
| 2 | 97.2% | 100% | 95.6%(956) | 95.4%(478) | 28 / 23 / 44 | SYSTEM_FAILURE: 44개는 누락을 확인하지 못함 |
| 3 | 89.9% | 100% | 100% | 99.0%(496) | 101 / 56 / 0 | 읽기 전용 회원 5명 |
| 4 | 100% | 100% | 100% | 100% | 0 / 0 / 0 | 정상 |
| 5 | 100% | 100% | 100% | 100% | 0 / 0 / 0 | 정상 |

- "전송 가능"은 마지막 연결의 회원 확인이 성공했다는 뜻이다(화면의 판정 기준). 실제로 SEND를 보내 확인하지는 않았다.
- 분모와 판정 시점: 이력은 재연결한 1,000연결, 전송 가능은 그중 로그인 501명이다(메시지를 보내는 연결 1개는 뺀다). 다시 시도한 결과를 반영한 마지막 연결의 상태로 판정한다.
  이력 조회와 회원 확인만 따로 다시 시도하지는 않는다(화면도 사용자가 눌러야 한다).
- 전송 가능 복구율 95.4~100%는 이 재측정 5회의 값이다. 7.7절에서는 더 낮았을 수 있다(범위의 하한 60.3%). 최악값으로 읽지 않는다.
- 7.7절보다 실패가 적은 이유는 확인하지 않았다. 7.7절은 다른 측정 사이에, 이번에는 이어서 돌렸다. 두 측정을 합쳐 평균 내지 않는다.
- 모든 회차에서 PC CPU 100%, DB 연결 대기 최장 2.3~3.3초, DB 연결 획득 시간 초과 0, 확인한 연결의 누락·중복 0, 구독·세션·연결·접속자 수 1,001로 일치했다.

**연결 거부만 떼어 본 확인**: 앱 없이 연결만 받는 Java 서버에 1,000개를 동시에 열었다(조건마다 5회, 저장소에 넣지 않은 프로그램).

| 대기열(backlog) 요청 값 / accept 시작 지연 | Windows 10: 성공 | Linux 컨테이너: 성공, 완료 p50·최대 |
| --- | --- | --- |
| 100 / 0ms | 189~1,000 | 1,000(5회 모두), 1.1~1.3초·1.2~2.1초 |
| 100 / 100ms | 102~115 | 1,000, 1.2~2.1초·1.9~2.3초 |
| 1,000 / 0ms | 296~401 | 1,000, 0.07~0.11초·0.08~0.12초 |
| 1,000 / 100ms | 200~205 | 1,000, 0.14~0.16초·0.15~0.17초 |

- Windows의 실패는 모두 연결 거부였다. Linux에서는 거부가 한 번도 없었고 대기열 100에서 1~2초 늦게 연결됐다(SYN 재전송으로 추정).
- 첫 실행은 확인용 서버가 재사용된 연결의 두 번째 요청에 답하지 않아 시간 초과가 섞였다. `Connection: close`로 고쳐 다시 쟀고 첫 결과는 쓰지 않는다.
- 비교 조건: 같은 PC(논리 CPU 12개), 같은 프로그램과 클라이언트(HttpClient 8개), 루프백. 다른 점: Java 17.0.16 / 17.0.21.1, Windows 10 / Docker Desktop의 WSL2 커널
  6.18(`somaxconn` 4,096, `tcp_abort_on_overflow` 0). 실제 앱(Tomcat, 기본 `accept-count` 100)·브라우저·TLS·프록시·실제 네트워크는 포함하지 않는다.
- 이 결과로 Windows가 앱 측정 실패의 원인이라고 확정하지 않는다. 같은 형태의 실패가 Windows의 단순 서버에서도 나고 Linux의 단순 서버에서는 나지 않았다는 것까지만 확인했다.
  Linux에서도 대기열이 넘치면 거부 대신 지연이 생긴다.

### 7.10 구현 테스트 (2026-12-23)

| 명령·대상 | 결과 |
| --- | --- |
| 구현 전 `ChatMessageHistoryCostTest` | 기대한 실패 3건: 조회가 읽은 행 40,030·40,030·20,010(한도 1,000). 첫 실행에서 최신 쪽이 통과한 것은 준비용 조회 비용을 잘못 뺀 테스트 결함이라 고친 뒤 다시 실패를 확인했다 |
| 구현 전 `CommentListPlanTest`·`CommentSchemaTest` | 기대한 실패 4건(새 인덱스 없음, 지운 댓글까지 읽음) |
| 구현 전 `ChatMessageHistoryQueryTest` | 11건 통과. 추가한 동일성 테스트 2건은 변경 전 쿼리로도 통과해 변경 전후 결과가 같음을 확인한다 |
| 구현 뒤 위 네 클래스 | 통과 |
| 전체 회귀 16:21 종료(`:modules:chat:test`, `:modules:comment:test`, `:app:test`의 Chat·Comment 통합·측정 도구·모듈 경계·OpenAPI, 모두 `--rerun`) | 550·139·663건, 실패 0·건너뜀 0. 거부된 구독이 메시지를 받지 않는 보안 회귀(`rejectedSubscriptionReceivesNoMessageUntilItsIdIsReleased` 등) 포함. 행 비교 채택 전의 코드다 |
| `after` 변경 전 `ChatMessageHistoryCostTest`(낡은 통계·먼 커서) | 기대한 실패: 101건을 찾느라 20,003행을 읽음(한도 1,000). 첫 판은 대상 방송이 통계에 없어 통과했고, 통계에 있는 방송으로 고친 뒤 실패를 확인했다 |
| `after` 변경 전 `ChatMessageHistoryQueryTest`(커서 앞뒤에 다른 방송이 섞임) | 통과. 변경 전후 결과가 같음을 확인하는 테스트다 |
| `after` 행 비교 채택 뒤 회귀 16:57 종료(`:modules:chat:test`, `:app:test`의 Chat 통합·측정 도구·모듈 경계·OpenAPI, `--rerun`) | 552·499건, 실패 0·건너뜀 0. 위 두 테스트와 거부된 구독 보안 회귀 포함. Comment는 바뀐 코드가 없어 다시 실행하지 않았다 |

### 7.11 재연결 복구(`after`) 쿼리 후보 비교 (2026-12-23 16:24~16:37, 3회)

`./gradlew :app:perfRf08 --args="--after --runs=1-3"`. 회차마다 새 컨테이너·서버에서 세 쿼리의 순서를 돌리고, 뒤집은 순서로 한 번 더 쟀다. 채팅 67만 건을 ANALYZE한 뒤 6만 건을 더했다(자동 ANALYZE 기준 10% 미만.
재는 동안 ANALYZE가 돌지 않은 것을 확인했다). 모든 응답 본문이 세 쿼리에서 같았다. 후보는 하나다: 인덱스 추가 없이 `broadcast_id <= :b and (broadcast_id, id) > (:b, :after)`(행 비교), 정렬은 지금과 같다.

`between`은 이 측정 때의 운영 쿼리였다. 값은 3회의 중앙값이다. API는 응답 시간, DB는 실행 계획의 실행 시간(다른 구간에서 잼), 찾은 행은 읽는 노드가 돌려준 행, 거른 행은 읽고 버린 행이다.

| 통계 | 상황 | 쿼리 | API p50 / p95 ms | DB ms | 버퍼 | 찾은 행 / 거른 행 | 계획(인덱스) · 정렬 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 낡음 | 조용한 방송 | 등호 | 72.8 / 93.2 | 67.6 | 9,024 | 30 / 530,002 | 기본 키 · 없음 |
| 낡음 | 조용한 방송 | `between` | 4.3 / 5.5 | 0.03 | 4 | 30 / 2 | 복합 · 없음 |
| 낡음 | 조용한 방송 | 행 비교 | 4.3 / 6.2 | 0.03 | 4 | 30 / 2 | 복합 · 없음 |
| 낡음 | 진행 중, 짧은 끊김 | 등호 | 4.0 / 6.4 | 0.04 | 6 | 30 / 116 | 기본 키 · 없음 |
| 낡음 | 진행 중, 짧은 끊김 | `between` | 4.3 / 5.5 | 0.05 | 6 | 30 / 116 | 기본 키 · quicksort |
| 낡음 | 진행 중, 짧은 끊김 | 행 비교 | 4.0 / 5.3 | 0.03 | 6 | 30 / 0 | 복합 · 없음 |
| 낡음 | 진행 중, 먼 커서 | 등호 | 4.7 / 6.1 | 0.11 | 13 | 101 / 404 | 기본 키 · 없음 |
| 낡음 | 진행 중, 먼 커서 | `between` | **15.4 / 21.4** | **10.8** | **1,017** | **11,900 / 47,600** | 기본 키 · top-N heapsort |
| 낡음 | 진행 중, 먼 커서 | 행 비교 | 4.5 / 6.3 | 0.06 | 11 | 101 / 0 | 복합 · 없음 |
| 낡음 | 먼 커서 10쪽 이어서 | 등호 | 44.1 / 56.2 | 1.21 | 126 | 1,010 / 4,040 | 기본 키 · 없음 |
| 낡음 | 먼 커서 10쪽 이어서 | `between` | **152.4 / 177.6** | **103.9** | **9,786** | **114,500 / 458,000** | 기본 키 · top-N heapsort |
| 낡음 | 먼 커서 10쪽 이어서 | 행 비교 | 44.2 / 60.0 | 0.63 | 115 | 1,010 / 0 | 복합 · 없음 |
| 갱신 | 조용한 방송 | 등호 | 74.1 / 93.9 | 71.0 | 9,024 | 30 / 530,002 | 기본 키 · 없음 |
| 갱신 | 조용한 방송 | `between` | 3.4 / 4.9 | 0.03 | 4 | 30 / 2 | 복합 · 없음 |
| 갱신 | 조용한 방송 | 행 비교 | 3.3 / 4.4 | 0.03 | 4 | 30 / 2 | 복합 · 없음 |
| 갱신 | 진행 중, 짧은 끊김 | 등호 | 3.5 / 5.0 | 0.04 | 6 | 30 / 116 | 기본 키 · 없음 |
| 갱신 | 진행 중, 짧은 끊김 | `between` | 3.6 / 5.0 | 0.06 | 6 | 30 / 116 | 기본 키 · quicksort |
| 갱신 | 진행 중, 짧은 끊김 | 행 비교 | 3.2 / 4.7 | 0.03 | 6 | 30 / 0 | 복합 · 없음 |
| 갱신 | 진행 중, 먼 커서 | 등호 | 3.8 / 5.1 | 0.11 | 13 | 101 / 404 | 기본 키 · 없음 |
| 갱신 | 진행 중, 먼 커서 | `between` | 3.6 / 5.2 | 0.07 | 11 | 101 / 0 | 복합 · 없음 |
| 갱신 | 진행 중, 먼 커서 | 행 비교 | 3.5 / 4.6 | 0.06 | 11 | 101 / 0 | 복합 · 없음 |
| 갱신 | 먼 커서 10쪽 이어서 | 등호 | 36.6 / 59.1 | 1.15 | 126 | 1,010 / 4,040 | 기본 키 · 없음 |
| 갱신 | 먼 커서 10쪽 이어서 | `between` | 34.3 / 43.3 | 0.64 | 115 | 1,010 / 0 | 복합 · 없음 |
| 갱신 | 먼 커서 10쪽 이어서 | 행 비교 | 35.5 / 47.6 | 0.68 | 115 | 1,010 / 0 | 복합 · 없음 |

- 화면은 100건씩 최대 10쪽·15초까지 이어서 복구한다(`chatRecovery.ts`). "10쪽 이어서"가 그 상한이며, 쪽 수 한도로 끝나는 가장 비싼 경우다.
- 740건 방송의 먼 커서도 쟀다. 세 쿼리 모두 복합 인덱스·버퍼 99로 같았다.
- 행 비교에서는 커서를 기본 키 인덱스의 시작점으로 쓸 수 없어, 기본 키로 읽고 정렬하는 계획이 비싸진다. 측정한 분포에서 매번 복합 인덱스를 골랐다는 뜻이며, 모든 분포에서 보장되지는 않는다. 동시 부하는 재지 않았다.
- 결과 동일성: 같은 Entity로 JPQL 후보를 실행해 그때의 운영 쿼리(`between`)와 비교했다. 방송 5개, 삭제·만료 경계(±1µs)·앞뒤 방송이 섞인 120건, 모든 커서와 0·1·최댓값, 크기 1·7·101의 1,860개 조합이 모두 같았다(빈 결과 849개 포함). 임시 테스트라 저장소에 남기지 않았다.
- **채택 뒤 확인(16:43, 1회, 예비 실행 규모라 시간은 쓰지 않음):** 운영 서버가 보낸 SQL 문장이 측정한 후보와 글자까지 같았다. 모든 상황의 계획·찾은 행·거른 행·버퍼도 후보와 같았고, 되살린 `between` 쿼리도 본 측정의 `between`과 같았다.
  도구는 이제 운영 쿼리(행 비교)를 기준으로 등호와 `between`을 되살린다. 전체 측정은 반복하지 않았다.
- 본 측정 앞의 SQL 직접 실험(1회)에서도 유효한 조건의 계획이 같았다. 그 실험의 "740건 방송" 줄은 데이터가 없어 버렸다.

### 7.12 측정 당시의 소스 해시와 도구 변경의 영향

해시는 파일마다 LF로 맞춰 구한 sha256을 `<backend 기준 경로> <sha256>` 한 줄로 적고, 경로순으로 줄바꿈(끝 줄은 없음)으로 이어 다시 sha256한 값의 앞 12자리다. 도구는 `app/src/loadTest`와 `app/build.gradle.kts`, 운영 소스는 모든 `src/main`이다.

**실행 당시 직접 확보**

| 측정 | 도구 | 운영 소스 | 확보 시점 |
| --- | --- | --- | --- |
| 7.11절 본 측정(12-23 16:24~16:37) | `4b259648e560` | `b588d048d7c3` | 실행 직전과 직후. 두 값이 같다 |
| 7.11절 채택 뒤 확인(12-23 16:43) | `fbac3c2f959c` | `13f9fab9c27e` | 실행 직전 |

**작업 기록으로 사후 복원**(실행 당시에는 남기지 않았다)

| 측정 | 도구 | 운영 소스 |
| --- | --- | --- |
| 7.2~7.5절(12-22 22:12~23:58) | `f2c95b582c54` | `4b9c147af944`(74a1bd8) |
| 7.7절(12-23 00:47~01:46) | `f57349416fa1` | `4b9c147af944`(74a1bd8) |
| 7.8·7.9절(12-23 14:32~14:42) | `7da7497cee57` | `b588d048d7c3`(16:24에 계산한 값. 바뀐 운영 파일 3개의 수정 시각이 14:15라 같은 소스로 본다) |

복원은 작업 기록에 남은 수정 명령을 74a1bd8에 순서대로 다시 적용한 것이다. 끝까지 적용한 결과가 16:18의 작업 트리와 같았고, 다른 것은 기록 재생에서 뺀 마지막 주석 수정 7개 파일뿐이었다. 기록에 남지 않은 일시적 수정이 있었다면
알 수 없으므로 직접 확보한 해시만큼 확실하지는 않다. 컨테이너 이미지 digest도 남기지 않았다.

**측정 도구 변경이 기존 결과에 주는 영향**(복원한 시점별 소스를 비교해 확인)

| 변경 | 영향 | 판단 |
| --- | --- | --- |
| 재연결 판정(7.7절 → 7.9절): 마지막 시도의 회원 확인 결과를 남기고, 복구율을 셋으로 나누고, 연결 거부를 따로 표시 | 연결·재시도·복구 절차와 시간 측정은 같다. 바뀐 것은 기록이다. 7.7절의 첫 시도 성공·연결 복구·이력 복구·RECEIPT 시간은 유효하다. 7.7절의 "회원 확인 실패"는 시도 횟수라 읽기 전용 회원 수로 쓸 수 없고, 연결 거부 여부도 7.9절만큼 확실하지 않다 | 전송 가능 상태 복구율은 7.9절만 쓴다 |
| 7.3절의 "전체 끊김 뒤 동시 재연결"은 화면 정책 없이 한 번만 연결하는 다른 시나리오 | 도구가 바뀐 것이 아니라 조건이 다르다 | 7.7·7.9절과 비교하지 않는다 |
| 연결 시간 한도(7.5절 뒤): 단계마다 적용하던 것을 연결부터 CONNECTED까지 합쳐 적용 | 성공한 연결의 시간을 재는 방법은 같고 포기하는 시점만 다르다. 7.2절은 연결을 모두 연 뒤에 측정을 시작해 영향이 없다. 7.3절의 실패는 시간 초과가 아니라 연결 거부다 | 유효 |
| 목록 측정의 시작 상태(7.7절 → 7.8절): 옛 댓글 인덱스와 변경 전 채팅 쿼리를 되살리고 시작 | 7.4·7.5·7.7절은 운영 코드를 바꾸기 전에 끝나 원래 상태가 곧 변경 전 상태였다. 복원 단계는 그 뒤의 실행에만 있다 | 7.4·7.5·7.7절 유효 |
| 7.8절의 "변경 전" 댓글 인덱스는 데이터를 넣은 뒤 다시 만든 것 | 빈 테이블부터 채운 실제 옛 인덱스보다 빽빽해 변경 전에 유리하다. COUNT 버퍼는 7.7절의 변경 전과 같은 1,887이다 | 개선이 부풀려지지 않는다. 유효 |
| 데이터소스 프록시: 7.7절까지는 채팅 기록 측정에만, 7.8절부터는 모든 목록 측정에 씀 | 한 측정 안의 전후는 같은 조건이다. 댓글 API의 절대 시간을 7.7절과 7.8절 사이에 비교하면 조건이 다르다 | 각 절 안의 비교만 유효 |
| 계획 기록에 Heap Fetches 추가(7.5절 뒤) | 읽는 항목만 늘었다. 7.4·7.5절에는 Heap Fetches 값이 없다 | 유효 |

측정 결과를 다시 재야 할 문제는 찾지 못했다. SEND의 발신·집계 방법은 바꾸지 않았다.

### 7.13 `main`(RF-07) 병합 뒤 검증 (2026-12-23 17:54~18:14)

검증 대상은 병합 커밋 `04b71a9ac086092243ec169712304993bf0e9590`(부모 `0db142e` RF-08, `ae28945` RF-07)이다. 이 기록 커밋은 문서만 바꾼다.

| 검증 | 결과 |
| --- | --- |
| `npm run lint`, `npm run typecheck`, `npx tsc -p tsconfig.e2e.json --noEmit` | 통과 |
| `npm test` | 125개 파일 2,516건 통과 |
| `npm run build` | 성공 |
| `./gradlew :app:build` | 성공(17분 35초, 실행 6개·UP-TO-DATE 35개). App 테스트 1,357건, 실패 0·건너뜀 0. 측정 도구 테스트 `chatload` 144건·`perfload` 126건 포함 |
| Flyway | 새 DB에 13개를 모두 적용. RF-07 `V20261222_1` 다음 RF-08 `V20261223_1` 순서 |
| 측정 태스크 | `perfRf07`·`perfRf08`·`chatRf08`과 기존 태스크 등록 확인(측정은 다시 실행하지 않음) |
| 병합 보존 | 충돌 5개 파일에서 양쪽이 더한 줄이 모두 남음(서버 시나리오 목록 한 줄은 하나로 합침). 충돌 표시 0건 |
| docs_lint(main `ae28945` 대비) | 오류 350→358건. 새 8건은 개별 확인 결과 검사기의 오검출이다: `RF-D030` 참조 6건(`RF-` 접두어를 모름), `CM-D009`·`CM-D021` 2건(변경 표시가 붙은 ID를 정의로 읽지 못함). 검사기 개선 검토는 RF-W09로 이월 |

- RF-07은 Chat·Comment 코드와 RF-08 측정 조건을 바꾸지 않아 7장의 측정은 그대로 유효하다.
- 병합 뒤 실행하지 않음: 모듈 단독 테스트(Chat 552건·Comment 139건은 병합 전에 통과했고, 병합으로 두 모듈의 코드는 바뀌지 않았다. Streaming은 RF-07에서 검증한 코드와 같다),
  로컬 E2E, 로컬 clean·전체 build.

### 7.14 CodeRabbit 대응: 측정 도구 수정과 기존 결과의 영향 (2026-12-23 18:33~)

측정 도구·테스트·문서만 바꿨다. 운영 소스는 그대로다. 다시 측정하지 않았고, 아래 판단은 기존 원자료를 다시 집계한 것이다.

| 시점 | 도구 해시 | 운영 소스 해시 | 적용 범위 |
| --- | --- | --- | --- |
| 기존 측정 | 7.12절의 표 | 7.12절의 표 | 7.2~7.11절의 수치 |
| 수정 전(d8491b7) | `165b15fa1e01` | `ff2a9119014a` | 측정에 쓰지 않음 |
| 수정 뒤(6e42dc2) | `19490c371248` | `ff2a9119014a` | 측정에 쓰지 않음(동작 확인만). 그 뒤 도구는 7.15절에서 다시 바뀌었다 |

**지적별 영향.** "배제"는 원자료가 영향이 없었음을 보인다는 뜻이고, 원자료로 알 수 없는 것은 확인 불가로 적는다.

| 도구 결함과 수정 | 기존 측정에 영향을 줄 수 있었나 | 원자료 확인 | 판단 |
| --- | --- | --- | --- |
| 이력 복구에 전체 15초·10쪽 제한이 없음(`ReconnectRun`). 요청마다 남은 시간만 주고, 마감 뒤 응답은 실패로 셈 | 가능(7.7·7.9절) | 복구를 모두 마친 7회(첫 측정 2·3·5회차, 재측정 1·3·4·5회차)는 가장 늦은 연결이 끊긴 때부터 4.8~5.7초다. 이력을 받지 못한 연결이 있는 3회(첫 측정 1·4회차, 재측정 2회차)는 최댓값이 없고 p99가 4.4~5.3초다. 이 3회도 복구 중 1.5초마다 보낸 메시지가 3~4건뿐이고, 연결을 열 때부터 끝까지 서버 표본이 9개(약 9초) 이하다. 이어 받을 기록은 많아야 37건이라 1쪽이다. 이력 실패는 시간 초과가 아니라 연결 단계의 실패로 남았다(첫 측정은 `ClosedChannelException`, 재측정은 연결 거부) | 7회는 배제. 3회는 연결마다의 시간을 남기지 않아 간접 근거로만 배제한다(보낸 메시지가 거부됐다면 저장 건수에 나타나지 않는다). 복구율·시간은 그대로 쓴다 |
| 재연결 스레드가 끝나지 않고 남음. 모든 경로에서 중단하고 10초까지 기다리며, 남으면 측정 실패 | 같은 프로세스의 다음 묶음에 가능 | 재연결 측정 11회(예비 포함)는 모두 그 묶음 하나만 실행한 별도 프로세스이고 예외로 끝난 회차가 없다 | 배제 |
| 실패한 접속자 수 갱신도 완료로 셈(`SendProbe`). 쓰기·SQL의 실패를 따로 세고, 실패·누락이 있으면 그 측정을 멈추고 분위수를 내지 않음 | 가능(7.3절 접속자 수) | 3회 모두 SQL 수가 방송 수와 같다. 서버는 쓰기나 방송 확인이 실패하면 WARN을 남기는데 세 로그에 없다(종료 중에 생긴 실패가 로그에 남는 것은 이번 동작 확인에서 봤다) | 배제 |
| 수신 집계의 끝이 고정되지 않음(`SendRun`). 마감 시각 뒤에 받은 것은 세지 않고, 처리 중인 콜백을 기다린 뒤 판정 | 가능(7.2절) | 13회 모두 24,000건이고 누락·중복·다른 방송 전달이 0이다. 건수와 분위수의 표본은 같다. 개별 수신 시각은 남기지 않았다 | 누락·중복·건수와 분위수 표본의 불일치는 배제. 5초 마감 뒤에 온 건이 섞였는지와 판정 뒤에 온 중복이 있었는지는 **확인 불가** |
| 워밍업 완료를 확인하지 않고 2초만 기다림(`SendRun`). 전달과 서버 처리 기록이 모두 찼을 때만 본 측정을 시작 | 가능(7.2절) | 계측한 10회의 서버 기록은 모두 고유한 4,800건·`SENT`라 워밍업이 섞이지 않았다. 워밍업 중 오류·끊김도 없다. 수신 집계는 본문 표식으로 나눈다. 계측을 끈 3회는 서버 기록이 없다 | 계측한 회차의 단계별 시간과 모든 회차의 수신 집계는 배제. 워밍업 메시지의 전달 누락 여부와, 계측을 끈 3회의 잠금 호출·CPU 값에 워밍업이 섞였는지는 **확인 불가**(7.2절 표에는 쓰지 않은 값이다) |
| 실패한 잠금 호출도 획득으로 적음(`SendTrace`). 실패는 `failedLockUs`에 따로 적음 | 가능(7.2절) | 단계별 기록이 있는 모든 회차가 `SENT`·`DUPLICATE`뿐이다. 잠금을 얻지 못한 전송은 이 결과가 될 수 없다 | 배제 |
| 확인용 메시지를 연결 번호로만 셈(`SubscribeRun`). 확인마다 다른 표식과 현재 연결 객체를 함께 봄 | 가능(7.3절 재연결) | 3회 모두 첫 확인에서 1,000연결이 한 번씩 받은 뒤에 연결을 끊었다. 재연결 뒤 수신은 584·1,000·922건으로 브로커 등록 수와 같고 중복이 없다. 구독 성공은 RECEIPT로 판정해 이 집계와 무관하다. 어느 연결 객체가 받았는지는 남기지 않았다 | 오집계 흔적 없음. 이전 연결의 늦은 프레임이 섞이려면 서버가 첫 메시지를 두 번 보냈어야 한다. 그 경우까지는 **확인 불가** |

- 채팅 이력 쿼리(7.7·7.8·7.11절)와 댓글 인덱스(7.4·7.7·7.8절)는 다른 도구(`perfload`)로 쟀다. 이번에 바꾼 파일을 쓰지 않으므로 측정과 채택 결정을 그대로 둔다.
- 기존 판정이 바뀐 항목은 없고, 다시 측정할 필요도 찾지 못했다. 확인 불가 항목은 채택 결정의 근거로 쓰이지 않았다.
- 원자료 형식: `trace.csv`에 `failedLockUs` 열이 생겼다. 그 전의 파일에는 없다.
- 실행할 수 없는 명령 표기(`--run=1~5`, `1..5`, `N`)를 이 문서의 RF-04·RF-07·RF-08 절에서 실제 형식으로 고쳤다. `chatRf08`·`perfRf04`·`perfRf07`의 `--run`은 정수 하나, `perfRf08`의 `--runs`는 `1` 또는 `1-5`다.

| 검증 | 결과 |
| --- | --- |
| 수정 전 새 테스트 | 기대한 이유로 20건 실패. 코드 리뷰 지적(실패한 SQL, 끝나지 않은 갱신)의 테스트 6건도 수정 전에 실패 |
| 수정 뒤 측정 도구 테스트(최종 코드의 `:app:build`에서 실행) | `chatload` 170건·`perfload` 126건 통과, 실패 0·건너뜀 0 |
| 도구 동작 확인(측정이 아니며 수치는 쓰지 않음): 최종 도구로 `:app:chatRf08 --args="--plan=focus,spread-off,subscribe,presence,reconnect --run=2 --seconds=2/3/2"` | 5개 묶음이 끝까지 돌았다. 앞의 4개는 `OK`, `reconnect`는 `SYSTEM_FAILURE`(이력을 받지 못한 연결 8개. 모두 7.9절과 같은 연결 거부이고, 15초·10쪽 제한으로 실패한 연결은 0개다. 연결 복구 100%. 이력을 받은 992개에서 누락 0, 전체 연결에서 중복 0이고, 받지 못한 8개의 누락 여부는 **확인 불가**). 코드 리뷰 반영 전의 도구로 돌린 1회는 5개 모두 `OK` |
| `./gradlew :app:build` | 성공(17분 58초). App 테스트 1,383건, 실패 0·건너뜀 0. clean·모듈 단독 테스트·로컬 E2E는 실행하지 않음 |

### 7.15 CodeRabbit 2차 대응: 재연결 집계 시점 (2026-12-23 20:08~)

측정 도구(`ReconnectRun`)와 테스트(`ReconnectRunTest`, `SendProbeTest`), 이 문서만 바꿨다. 다시 측정하지 않았다. 해시 계산법은 7.12절과 같다.

| 시점 | 도구 해시 | 운영 소스 해시 | 적용 범위 |
| --- | --- | --- | --- |
| 기존 측정 | 7.12절의 표 | 7.12절의 표 | 7.2~7.11절의 수치 |
| 2차 수정 전(6e42dc2) | `19490c371248` | `ff2a9119014a` | 측정에 쓰지 않음 |
| 2차 수정 뒤 | `220318561196` | `ff2a9119014a` | 앞으로의 측정. 기존 수치는 이 도구로 잰 것이 아니다 |

**결함.** 재연결 작업자가 살아 있는 채로 집계(`summarize`)와 검증(`verify`)을 했다. 그 사이 연결이 끊기면 작업자가 결과를 지우고 다시 연결하므로, 집계와
검증이 서로 다른 상태를 볼 수 있었다. 집계 뒤에 끊긴 것은 기록에도 남지 않았다. 이제 작업자를 모두 멈춘 뒤에만 집계하고, 끝나지 않은 작업자가 있으면 집계하지
않고 실패로 적는다. 연결은 검증이 끝날 때까지 열어 두며, 그동안 끊긴 연결이 있으면 실패다.

**기존 재연결 측정 11회(예비 1, 첫 측정 5, 재측정 5)에 미친 영향**

| 구간 | 원자료 확인 | 판단 |
| --- | --- | --- |
| 복구를 마친 때부터 집계까지(복구율·시간·시도 횟수) | 모든 회차에서 `attempts_total` = 1,000 + 연결 단계 실패 수이고 `unrecovered`가 0이다. 연결마다 성공이 한 번뿐이었다는 뜻이다. 복구 뒤 다시 끊겼다면 `연결된 뒤 끊김` 실패가 남거나 시도 횟수가 더 많아야 하는데 둘 다 없다 | 배제. 7.7·7.9절의 복구율·시간은 그대로 쓴다 |
| 집계 뒤 검증이 끝날 때까지 약 8초(누락·중복·연결 수) | 연결 수 4종은 모두 1,001로 맞아 세는 시점에 끊겨 있던 연결은 없었다. 이 구간에 끊겼다가 다시 연결된 것은 도구도 서버 로그도 남기지 않았다 | 끊겼다 다시 연결된 것이 있었는지는 **확인 불가**. 누락·중복 0은 검증한 시점의 연결을 기준으로 한 값이다 |

- `SendProbeTest`의 결함은 테스트의 검출력 문제이고 측정 도구의 동작과 무관하다. 고친 테스트에서 기존 계측 코드가 그대로 통과했다.
- 기존 판정이 바뀐 항목은 없고, 다시 측정할 필요도 찾지 못했다.

| 검증 | 결과 |
| --- | --- |
| 수정 전 순서에서 새 테스트 | 3건 실패: 작업자가 끝나기 전에 집계함, 끝나지 않은 작업자가 있어도 집계함, 집계 도중 끊기자 결과가 지워짐 |
| 변이 | 집계 전에 연결을 닫으면 `recoveredConnectionsKeepReceivingDuringAggregation`이 실패. `SendProbeTest` 작업 스레드의 단언을 깨면 수정 전에는 통과, 수정 뒤에는 실패 |
| 도구 동작 확인(측정이 아니며 수치는 쓰지 않음): `:app:chatRf08 --args="--plan=reconnect --run=4 --seconds=2/3/2"` | `OK`. 작업자를 멈춘 뒤에도 재연결한 1,000개가 검증 메시지를 받았고 누락·중복 0, 서버의 연결 수는 보내는 연결을 더해 1,001 |
| `./gradlew :app:build` | 성공(19분 12초). App 테스트 1,387건(`chatload` 174건·`perfload` 126건 포함), 실패 0·건너뜀 0. clean·모듈 단독 테스트·로컬 E2E는 실행하지 않음 |

## 8. RF-09 통합 회귀·비교표·완료 판정 (RF-D031)

Issue #235, 브랜치 `feature/235-refactoring-integration-regression`, 기준 6d46910 + 작업 트리(커밋 전). 운영 코드는 6d46910과 같다. 시각은 KST.

### 8.1 실행 기록 (2026-12-23)

| 시각 | 명령 | 결과 | 비고 |
| --- | --- | --- | --- |
| 21:17~21:23 | `./gradlew :modules:<모듈>:test --continue`(6개 모듈) | 성공. 실제 실행: member 63클래스 638건, broadcast 25·263, streaming 25·653, chat 51·552, comment 10·139. 실패·건너뜀 0 | global 14클래스 136건은 **UP-TO-DATE라 이번에 실행되지 않았다**(결과 파일은 2026-12-20 것) |
| 21:25~21:28 | `npm run lint`, `npm test`, `npm run build` | lint 0, 125파일 2,516건 통과, 빌드 성공 | |
| 21:3x | `npm run typecheck`, `npm run api:generate` | 성공. 다시 만든 생성 타입은 커밋된 파일과 내용이 같다(Git blob 해시 일치) | 스냅샷과 실제 명세의 비교는 `OpenApiSnapshotTest`(`:app:build`) |
| 21:3x | `npx playwright test --list` | 23건, `e2e-media` 0건 | 일반 E2E와 CI가 실미디어 테스트를 수집하지 않는다 |
| 21:30 | `./gradlew :app:test --tests 'perfload.PerfRf07SupportTest'` | 27건 통과, 건너뜀 0 | RF-07에서 23:36에 고친 뒤 로컬에서 실행하지 않은 2건을 최종 코드로 실행한 결과다. 당시 CI에서 이 2건이 실행됐는지는 로그를 보지 못해 확인하지 못했다 |
| 21:26~21:36 | `npm run e2e:media` | 통과(1건, 83초). 환경과 변이 검증은 8.2절 | |
| 21:57~22:00 | 코드 리뷰 반영 뒤 `npm run e2e:media`, `npx eslint e2e-media`, `npm run typecheck` | 모두 통과(E2E 1건, 69초) | 중단 중 Enter 전송 시도와 종료 뒤 기존 화면의 채팅 기록 확인을 더하고 중복 코드를 묶었다 |
| 21:36~21:56 | `./gradlew :app:build`(Commit 직전) | 성공(19분 54초). App 테스트 142클래스 1,387건 실제 실행, 실패·건너뜀 0. 작업 41개 중 4개 실행, 37개 UP-TO-DATE | 8.3절의 `:app:build` 테스트가 모두 들어 있다. 이 뒤 바뀐 것은 실미디어 E2E와 문서뿐이고 Backend는 바뀌지 않았다 |
| — | 일반 로컬 E2E(`npm run e2e`) | **미실행**. 이 작업에 한해 Merge 전 `e2e-ci` FULL로 대신한다(사용자 승인) | |
| (Merge 전) | `e2e-ci` workflow_dispatch FULL | **실행하지 않고 병합했다**(공개 API의 수동 실행 목록에 없음, 2026-12-24 조회). PR 실행 51344993579(2a034c8)는 성공했지만 `@slow`를 뺀 범위다 | PR 최종 커밋 2a034c8과 Squash 커밋 631c026의 Git 트리가 같다(8f2f2a60). Merge 뒤 631c026의 FULL이 성공해 RF-09에 한해 예외로 인정했다([RF-D033](decisions.md#1-확정-결정)) |

`main` push CI(공개 API로 조회, 모두 첫 시도). 6d46910까지는 앞 작업들이 확인하지 않고 넘긴 결과이고, 그 뒤 3행은 2026-12-24 완료 판정 때 더했다.

| 커밋 | 작업 | Backend | Frontend | E2E(FULL) |
| --- | --- | --- | --- | --- |
| dcc162a | RF-01 | 성공 50614427104 | 성공 50614427077 | 성공 50614427051 |
| cccaf46 | RF-02 | 성공 50627957292 | 성공 50627957305 | 성공 50627957261 |
| 50fc38f | RF-10 | 성공 50636672431 | 성공 50636672440 | 성공 50636672468 |
| 28233a7 | RF-03 | 성공 50641967097 | 성공 50641967253 | 성공 50641967194 |
| 8a5387a | RF-05 | 성공 50681401446 | 성공 50681401481 | 성공 50681401429 |
| 668817f | RF-04 | 성공 50976713929 | 성공 50976713854 | 성공 50976713935 |
| 1a6d093 | RF-06 | 성공 51001105915 | 성공 51001106061 | 성공 51001105924 |
| 74a1bd8 | RF-11 | 성공 51045116502 | 성공 51045116544 | 성공 51045116618 |
| ae28945 | RF-07 | 성공 51090099439 | 성공 51090099643 | 성공 51090099306 |
| 6d46910 | RF-08 | **실패** 51326616004(8.7절) | 성공 51326616242 | 성공 51326616024 |
| 631c026 | RF-09 | **실패** 51346151120(HTTP 429). 같은 커밋의 수동 실행 51472986129는 성공 | 성공 51346151183 | 성공 51346151109 |
| a225eb7 | #142 옛 캐시 키 제거 | 성공 51485626558 | 성공 51485626580 | 성공 51485626478 |
| c67b775 | #238 ERROR 유실 수정 | 성공 51530450641 | 성공 51530450571 | 성공 51530450905 |

### 8.2 실미디어 통합 시나리오 (FE-T126)

환경: 실제 MediaMTX·Caddy·Backend·Vite·Chrome(가짜 카메라). DB·Redis는 새 Compose 프로젝트 `yhs-rf09-e2e`로 띄워 기존 `yhs-e2e` 볼륨을 지우지 않았다.
포트가 Windows 예약 범위에 없는지 먼저 확인했고, Control API는 예약 범위(9970~10069)에 걸린 9997 대신 18997을 썼다. 가입 제한은 E2E 값(`MEMBER_LIMITS_SIGNUP_MAX=100`), 대사는 껐다.

검증하는 기능은 이미 있어 첫 실행부터 통과했다. 구현 전 RED는 없다. 대신 시나리오의 한 단계를 일부러 빼거나 더해 해당 단언이 실패하는지 확인했다(변이 검증, 실행마다 원래 파일로 되돌리고 해시를 확인).

| 변이 | 기대 | 결과 |
| --- | --- | --- |
| LIVE에서 회원의 채팅 전송을 뺌 | 시청 A 화면에 채팅이 없음 | 실패(기대 1, 실제 0) |
| 시청 A의 `댓글 새로고침`을 뺌 | 시청 A 화면에 댓글이 없음 | 실패(기대 1, 실제 0). 댓글이 실시간으로 퍼지지 않는 것도 함께 확인 |
| INTERRUPTED에서 댓글 작성을 뺌 | 새로 들어온 화면에 댓글이 없음 | 실패(기대 1, 실제 0) |
| LIVE 복귀 뒤 전송을 뺌 | 시청 A 화면에 채팅이 없음 | 실패(기대 1, 실제 0) |
| LIVE 복귀 뒤 회원 화면을 새로고침 | 새 채팅 소켓이 생김 | 실패(회원 소켓 기대 1, 실제 2) |
| ENDED에서 댓글 작성을 뺌(리뷰 반영 뒤 코드) | 새로 들어온 화면에 댓글이 없음 | 실패(기대 1, 실제 0) |

앞의 5건은 리뷰 반영 전 코드에서 실행했고 해당 단언은 그 뒤 바뀌지 않았다. 중단 중 전송 차단은 앱을 바꿔야 해서 변이로 확인하지 않았다.

회원 화면이 하나 늘어 시청 수는 중단 전과 복귀 뒤 모두 2(회원·시청 A)로 확인한다. 종료 뒤에는 회원 화면도 새 WHEP 요청이 없고 경로 세션이 0이다.
댓글은 자동으로 퍼지지 않으므로 다른 화면에서는 `댓글 새로고침`이나 새로 들어온 화면으로 확인한다. STOMP 단절·복구는 판정하지 않는다(E2E-23).

### 8.3 동시성·장애 복구 회귀 대응

| 위험 | 테스트 | 실행 |
| --- | --- | --- |
| 방송 상태 전이 경합(중복·늦은 신호, 종료·재연결·자동 종료) | `BroadcastLifecycleConcurrencyIntegrationTest`, `StreamingCompositeRaceIntegrationTest` | `:app:build` |
| 회원 정지·탈퇴와 방송 생성·댓글·로그인 경합 | `BroadcastMemberStatusRaceIntegrationTest`, `CommentMemberStatusRaceIntegrationTest` / `LoginCompletionAdminRacePersistenceTest`, `WithdrawalConcurrencyPersistenceTest` | `:app:build` / 모듈 |
| 송출 종료와 새 연결·신호 경합 | `StreamStopConcurrencyIntegrationTest` | 모듈 |
| 신호 유실·MediaMTX 재시작과 장애 뒤 대사, 앱 기동 때의 방송 대사 | `StreamReconciliationCycleIntegrationTest`, `StreamingReconciliationIntegrationTest`, `BroadcastReconciliationIntegrationTest` | `:app:build` |
| 채팅 전송과 방송 상태 변경, 같은 메시지 동시 전송 | `ChatSendStateRaceIntegrationTest` / `ChatMessageConcurrentConflictIntegrationTest` | `:app:build` / 모듈 |
| 채팅 끊김·서버 강제 종료 뒤 누락·중복 | `ChatReconnectRecoveryIntegrationTest`, `ChatServerRestartRecoveryTest` | `:app:build` |
| 구독 등록·해제 경합 | `SubscriptionRegistrationRaceTest` | 모듈 |
| Redis 장애(접속자 수, 세션 확인, 로그인·갱신·로그아웃) | `ChatPresenceOutageIntegrationTest`, `ChatWebSocketSessionStoreFailureIntegrationTest`, `AuthStoreFailureIntegrationTest` | `:app:build` |
| 로그인 토큰 회전과 계정 정지 경합, 같은 OTP의 동시 사용 | `RedisMemberAuthStateRevokerTest`(MB-T146), `RedisOtpChallengeStoreTest`(MB-T147) | 모듈 |
| 댓글 동시 수정·삭제, 방송 삭제와 경합 | `CommentConcurrentChangeIntegrationTest`, `CommentBroadcastDeleteRaceIntegrationTest` | `:app:build` |
| 모듈 경계, 공개 REST 계약 | `ModuleBoundaryTest`, `OpenApiSnapshotTest` | `:app:build` |

핵심 위험마다 테스트가 있어 새 Backend 테스트를 제안하지 않는다. 여러 서버를 띄운 환경과 배포 환경(Linux)의 장애는 이 표가 다루지 않는다.

### 8.4 성능 전후 비교표

측정마다 데이터·부하·반복 방법이 달라 서로 더하거나 전체 서비스 개선율로 바꾸지 않는다. RF-01 기준선은 조건이 달라 쓰지 않았다. 모두 같은 PC에서 잰 값이고 운영 성능이 아니다. 측정별 환경은 원본 칸의 절을 따른다.
RF-06은 Backend를 호스트의 별도 JVM으로, 화면을 호스트의 Vite preview로 띄웠고 PostgreSQL·Redis·Mailpit만 Testcontainers 컨테이너를 썼다(측정 서버 구성은 [2.1절](#21-be-주요-경로), 화면은 [2.2절](#22-fe-요청-횟수)).

| 작업 | 대상·조건 | 전 → 후 | 반복 | 비용·한계 | 원본 |
| --- | --- | --- | --- | --- | --- |
| RF-04 | 공개 목록 API p50, 첫·중간·깊은 쪽(E2) | 13.3·14.4·14.2 → 5.4·6.7·7.8ms(-59·-53·-45%) | 5회 중앙값 | 범위 겹침(한 회차가 15~19ms). 인덱스 456KiB, 전이 쓰기 +11.4·+8.1·-2.8%(범위 겹침), B0 COUNT +10.96% 예외 수용 | 5.2절 |
| RF-04 | 공개 목록 쿼리 실행, 같은 쪽 | 6.39·10.06·8.58 → 0.06·1.59·3.12ms(-99·-84·-64%) | 5회 중앙값 | 범위 안 겹침 | 5.2절 |
| RF-04 | 방송 자동 종료의 예정 대비 시작 지연 최댓값(스케줄러 스레드 1 → 2) | 1,391 → 7.2ms(-99%) | 5회 중앙값 | 정리 주기를 10초로 줄인 조건. 운영 주기(1시간)에서는 겹침이 시간당 최대 한 번 | 5.2절 |
| RF-06 | 화면 5개 시나리오의 요청 수 | 6·38·18·13·20 → 같음 | 최종 각 1회, 로그인 시나리오만 기준 2회·RF-06 3회. RF-06 한 번은 21(인증 확인 요청 1건 많음, 일시적 흔들림으로 판정) | 요청 수는 줄지 않았다. 바뀐 것은 구조(캐시·취소·무효화 공통화)와 다시 들어온 목록을 바로 보여 주는 것이다. JS +35.4kB(gzip +10.7kB) | 1장 RF-06 표 |
| RF-07 | 대사 1주기의 연결 조회 누적 p50(D2) | 14,386 → 423ms(-97.0%) | 5회, 방법 A | **대사 전체 시간이 아니다**(재지 않음). 쓰기 -5.9·-23.1·+28.3%(회차별 편차 큼), 사후 보정한 방법 B로는 +14.6·+17.4·+9.8% | 6.4절 |
| RF-07 | Hook 세션 조회 p50, 있음·없음(D2) | 17.5·15.8 → 3.8·2.3ms(-78.5·-85.1%) | 5회, 방법 A | 대상 밖 조회 p95의 회귀는 판정 불가로 수용 | 6.4절 |
| RF-08 | 조용한 10만 건 방송의 채팅 최신 쪽 API p50 | 64.9 → 3.8ms(-94%) | 5회 중앙값 | 이력 조회 한 건의 값이다. 재연결 전체의 복구 시간이나 성공률이 아니다. 다른 3개 사례의 p95 +18.1·+12.1·+11.7%는 판정 불가로 수용했다(`after` 2건은 행 비교를 채택하기 전 후보의 값) | 7.7절 |
| RF-08 | 조용한 방송의 재연결 복구(`after`) API p50, 등호 → 채택한 행 비교 | 통계가 낡았을 때 72.8 → 4.3ms, 갱신 뒤 74.1 → 3.3ms | 3회 중앙값 | 위와 같음. 방송 크기는 위 행과 다르다. 처음 후보(`between`)는 먼 커서에서 느려 버렸다 | 7.11절 |
| RF-08 | 댓글 목록 API p50, 인덱스 교체(5만 건 방송, 6개 사례) | VACUUM 뒤 -28~-53%, 정리 전 -21~-32% | 5회 중앙값 | 작은 방송은 차이 없음. INSERT +2%·논리 삭제 -16%(행당), 전체 인덱스 -17% | 7.7절 |

바꾸지 않은 것:

| 후보 | 측정 근거 | 유지·미채택 이유 | 다시 볼 조건 |
| --- | --- | --- | --- |
| Hikari Pool 5·20·40(RF-F27) | 5는 처리량 -22%, 20·40은 0~+7%에 DB CPU·p95 증가(5.4절) | 10이 이 환경에서 가장 균형이 맞는다 | DB를 별도 서버로 배포, 운영 부하 관측 |
| 제목 검색 pg_trgm(RF-F26) | 5.3절 | 지금은 도입하지 않는다([RF-D025](decisions.md#1-확정-결정)) | [RF-U03](decisions.md#2-미결) |
| 목록 인덱스 c1, 대기 회원 인덱스 m1(RF-F31) | c1 -2~-12%, m1 -5·-16·+4%(5.2절) | c2보다 효과가 작음 / 범위가 겹치고 플래너가 거의 쓰지 않음 | 결정에 따로 정하지 않았다 |
| Refresh Redis 왕복(RF-F29) | 줄여도 p50의 2% 이하(추정) | 효과가 작고 재확인 조회는 필요하다 | 결정에 따로 정하지 않았다 |
| 종료 API의 동기 연결 종료(RF-F48) | 정상 사례 p95 최대 36.8ms, 시간 초과 약 4초, 지연이 겹치면 최대 11.6초(6.2절, MediaMTX 대역) | 정상일 때 짧고, 늦어도 방송은 ENDED로 끝난다. 다만 10초를 넘으면 화면이 응답을 못 받아 "송출 연결 차단 미확인" 안내가 나오지 않는다 | 종료 요청 시간 초과, 종료 뒤 송출 연결 잔존, 대사의 연결 종료 반복 실패가 관측될 때([RF-D028](decisions.md#1-확정-결정) (1)) |
| 채팅 SEND의 이중 잠금·상태·닉네임 projection(RF-F51~F53) | 두 번째 잠금 0.42ms, 조회 0.51·0.46ms, 수신 p95 11.3ms(7.2절) | 예상 이득이 작다. projection은 직접 비교하지 않았으므로 효과가 없다는 뜻은 아니다 | SEND 병목이 이 조회로 확인될 때 |
| 채팅 부분 인덱스 | 9개 사례의 계획·버퍼가 같음(7.4절) | 효과를 확인하지 못했다 | 결정에 따로 정하지 않았다 |
| 구독 상태 조회·접속자 수 갱신(RF-F56·F57) | 1,000개 동시 구독 p95 0.81초, 1,000방송 갱신 p95 1.93초(1.87~2.26, 기준 2초를 넘은 회차 있음, 7.3절) | 지금 규모에서 받아들인다 | 동시 방송 수 증가, 갱신 지연 |

### 8.5 잔여 항목과 완료 판정

RF 차단은 Refactoring 완료를, DN 차단은 Donation 구현 착수를 막는지다.

| 항목 | 담당·ID | 현재 상태 | 남은 일·재검토 조건 | RF 차단 | DN 차단 |
| --- | --- | --- | --- | --- | --- |
| `main` 6d46910의 Backend CI 실패(실행 51326616004) | RF-08 RF-W08, chat CH-W17 | 처리 끝. 같은 증상의 서버 결함을 재현해 #238에서 고쳤다. 이 CI 실패와의 **직접 인과는 미확정**이다(8.7절) | 같은 증상이 다시 나오면 chat에서 조사한다 | 아니오(해소) | 아니오(해소) |
| RF-09의 PR·CI·E2E FULL·Merge | RF-09 RF-W09 | 병합(PR #236). Merge 전 FULL은 실행하지 않아 예외로 인정했다([RF-D033](decisions.md#1-확정-결정)) | 없음 | 아니오(해소) | 아니오(해소) |
| ERROR를 받은 뒤 종료 코드가 1006인 현상 | chat | **원인 미확인, 고치지 않음**(8.7절) | CI나 테스트에서 다시 나오면 chat의 새 Issue로 다룬다 | 아니오: ERROR는 전달됐고 화면은 종료 코드로 동작을 나누지 않는다 | 아니오: 같은 이유 |
| 의존성 다운로드 HTTP 429(`main` 631c026 Backend CI) | [CI-142](../testing/ci-gradle-cache.md) Q7 | 옛 basic 캐시 복원으로 새 의존성을 다시 받다가 실패했다. 옛 키는 제거했다(PR #237). 재시도 설정의 재검토 조건(429 재발)은 이미 충족했고, 이번에는 도입하지 않기로 했다 | 재시도 설정 재검토. 검토 시점은 미결이고 판단 근거는 Q7이 원본이다 | 아니오: 코드 결함이 아니고, 이후 `main` CI가 성공했다 | 아니오: 재발하면 그 PR의 CI가 막힐 수 있지만 착수 조건은 아니다 |
| Gradle 캐시의 실제 접두어 복원 | #142(열린 상태 유지) | 미확인. 함께 남아 있던 새 키 정확 적중은 `main` a225eb7의 Backend CI(51485626558)에서 확인했고, CI-142 문서 기록은 #142에서 한다 | 빌드 파일을 처음 바꾸는 기능 PR에서 확인한다 | 아니오: 캐시는 빌드 결과가 아니라 다운로드 양에 영향을 준다 | 아니오: 기능 PR이 있어야 확인할 수 있다 |
| 댓글 문서의 ID 표기 오류 10건 | comment | 고치지 않음(8.6절) | comment 문서를 다음에 바꾸는 작업, 늦어도 CM-U12를 정할 때 고친다 | 아니오: 표의 열 순서 문제이고 내용은 맞다 | 아니오: 같은 이유 |
| 외부망 HTTPS 판정 | streaming ST-W18(ST-T057, #134) | 진행 중 유지 | ST-T057 판정 | 아니오: 실기기·외부망 실측은 분리([RF-D031](decisions.md#1-확정-결정) (6)) | 아니오: 후원은 미디어 전송 경로를 쓰지 않는다 |
| LAN 송출 측 Wi-Fi 단절, 기기 쪽 ICE 후보 | FE streaming FE-W22(FE-T100·FE-T103) | 진행 중 유지, 미검증 | 미검증을 받아들일지 다시 잴지 결정 | 아니오: 위와 같음 | 아니오: 위와 같음 |
| 인덱스 배포 전제: 목록, 송출 세션 | broadcast·streaming, [RF-D025](decisions.md#1-확정-결정)·[RF-D028](decisions.md#1-확정-결정) | 확정, 배포 전 | 기존 서버의 요청이 끝난 뒤 새 앱 기동. 만드는 동안 쓰기가 기다린다. 기동 지연은 재지 않았다 | 아니오: 배포할 때 지킬 조건 | 아니오: 개발 착수와 무관 |
| 댓글 부분 인덱스 교체 | comment, [RF-D030](decisions.md#1-확정-결정) (3) | 확정, 배포 전 | 위와 같고, 옛 인덱스를 지우는 순간부터 커밋까지 읽기도 기다린다 | 아니오: 위와 같음 | 아니오: 위와 같음 |
| 전체 재연결 때 연결 거부 | chat, [RF-D030](decisions.md#1-확정-결정) (6) | 원인 미확정. 이력 복구 95.6~100%, 전송 가능 95.4~100%(재측정 5회). 첫 측정은 전송 가능 상태를 정확히 남기지 않아 하한이 60.3%까지라 95.4%를 최악값으로 보지 않는다 | 배포 환경(Linux)에서 거부·실패율, `accept-count`·`somaxconn`·프록시 한도 확인 | 아니오: 화면이 실패를 알리고 다시 시도할 수 있다 | 아니오: 같은 이유 |
| 후원 알림 세부 | chat CH-U14(CH-W13) | 미결 유지 | CH-BE-12에서 결정 | 아니오: 후속 모듈의 정책 | 아니오: DN-W06이 CH-W13보다 먼저다 |
| 이벤트 유실 허용 범위 중 Donation·Recording 몫 | broadcast BC-U06 | 일부 확정, 나머지 미결 유지 | 그 소비자를 구현할 때 결정 | 아니오: 위와 같음 | 아니오: 후원 전달 방식은 [DN-D012](../donation/decisions.md#1-확정-결정)가 정했다 |
| 다시보기의 댓글 노출 | comment CM-U12 | 미결 유지 | Recording 착수 때 결정 | 아니오: 위와 같음 | 아니오: 후원과 무관 |
| streaming 공개 API | streaming, [module 3장](../streaming/module.md#3-공개-api) | 다른 모듈에 주는 것은 대사 포트 구현뿐이다 | Recording이 필요한 계약은 그 착수 때 정한다 | 아니오 | 아니오: 후원은 broadcast의 상태 조회를 쓴다 |

완료 조건과의 차이: RF-03·RF-05·RF-06은 `e2e-ci` FULL을 **Merge 전에** 통과하기로 했지만 확인되는 실행이 없다. RF-03은 당시 성공했다고 전달받았으나, 공개 API의 수동 실행 목록(2026-12-23 조회)에는
Refactoring 기간의 실행이 하나도 없다. Merge 뒤 `main` push의 FULL은 셋 다 성공했다(8.1절).
Merge를 막는 역할은 하지 못했으므로 원래 조건을 충족했다고 적지 않고, 이 3건에 한한 예외로 완료를 인정했다([RF-D032](decisions.md#1-확정-결정)).
RF-09도 Merge 전 FULL을 실행하지 않아 따로 예외로 인정했고, Merge 직전 확인 절차를 정했다([RF-D033](decisions.md#1-확정-결정)).

**판정(2026-12-24): Refactoring 완료.** RF 차단 항목이 남지 않았고 `main` c67b775의 Backend·Frontend·E2E FULL이 모두 성공했다(8.1절). Donation 구현 착수를 막는 항목도 없다.
이 판정은 코드 정비와 회귀 확인의 완료다. 외부망·실기기 검증(ST-W18·FE-W22)과 위 표의 배포 전 확인 항목은 남아 있으며, 전체 서비스의 운영 준비가 끝났다는 뜻이 아니다.

### 8.6 문서 검사기 개선 전후

저장소 밖 개인 도구 `docs_lint.py`를 같은 문서(2026-12-23 작업 트리)에 돌려 비교했다. 검사 대상은 63개 파일에서 frontend 49·global 7·refactoring 5개가 늘었다. 검사기 테스트는 57건 통과했고, 기능이 없던 때에는 새 테스트가 실패했다.

| 오류 유형 | 전 | 후 | 판단 |
| --- | --- | --- | --- |
| 알 수 없는 접두어(`RF-` 등) | 299 | 0 | 검사기 결함 |
| 참조만 있고 정의 없음 | 43 | 0 | 검사기 결함(변경 표시가 붙은 ID, 범위 표기를 읽지 못함) |
| 중복 정의 | 9 | 5 | 4건은 검사기 결함(한 행을 두 번 셈), 5건은 아래의 실제 오류 |
| 모듈·종류 불일치 | 5 | 5 | 아래의 실제 오류 |
| migration | 2 | 0 | 검사기 결함 |
| 합계 | 358 | 10 | |

남은 10건은 모두 [comment regression-log](../comment/regression-log.md) 65~69행이 CM-T002·CM-T021·CM-T023·CM-T029·CM-T030을 표 첫 열에 다시 적어 생긴 기존 문서의 오류다. RF 범위의 오류는 0건이다. 이 작업에서는 고치지 않는다.

### 8.7 `main` 6d46910 Backend CI 실패 조사 (2026-12-24)

실패한 테스트는 1,387건 중 `ChatConnectionLimitIntegrationTest.connectionIsClosedAfterTheSubscriptionLimitAndItsSubscriptionsAreRemoved` 1건이다(CI 테스트 보고서). 재현은 저장소 밖의 6d46910 복사본에서 했다.

| 구분 | 내용 |
| --- | --- |
| CI에서 확인한 사실 | 서버는 구독 상한 초과로 거부했지만 클라이언트가 ERROR 프레임을 받지 못했다. RF-08은 WebSocket 연결·종료 코드를 바꾸지 않았다 |
| 재현한 서버 결함 | 다른 스레드가 앞 프레임(RECEIPT)을 보내는 중이면 ERROR가 버퍼에만 들어가고, 바로 이어진 종료가 버퍼를 버린다. 앞 전송을 100ms 늦추면 5회 중 5회 실패하고, 늦추지 않으면 5회 모두 통과했다. 지연 없이 300회 반복했을 때는 한 번도 나오지 않았다 |
| 미확정 | 그 CI 실행에서 같은 순서가 일어났다는 로그가 없다. 증상은 같지만 직접 원인으로 확정하지 않는다 |
| 처리 | 서버 결함은 chat [CH-D070](../chat/decisions.md#1-확정-결정)으로 정하고 #238(PR #239)에서 고쳤다. 앞 전송을 무작위로 늦춘 300회 반복은 모두 통과했지만, 병합 전 마지막 수정(쓰기 `Error` 처리, 종료 코드 판정)이 들어가기 전 코드에서 했고 최종 코드로는 다시 하지 않았다. 최종 코드는 chat 테스트와 `main` CI(8.1절)를 통과했다. 실행 기록은 [chat regression-log](../chat/regression-log.md)가 원본이다 |
| 별개의 현상(1006) | 수정 전 코드를 CPU 2개로 제한해 3,000회 반복했을 때 1회, ERROR는 받았지만 종료 코드가 1002가 아닌 1006이었다. ERROR 유실과 증상이 다르고 원인을 확인하지 못해 #238에서 제외했다. 수정 뒤에는 같은 조건으로 다시 재지 않았으므로 해결됐다고 보지 않는다. 1002를 기대하는 서버 테스트가 드물게 실패할 수 있다 |
