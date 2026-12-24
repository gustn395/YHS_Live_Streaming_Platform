# CI-142: Gradle 의존성 캐시 restore-keys fallback (Backend·E2E CI)

- Issue: #142 · 브랜치: `feature/142-ci-gradle-cache-fallback` · 기준 커밋: `origin/main` `acc6aac`
- 작성일: 2026-12-13
- 상태: **Merge 후 확인 대기**(전환 PR #145 병합, 옛 basic 보조 키 제거는 후속 PR). Issue #142는 4장 마지막 두 행(새 키 정확 적중, 접두어 복원)을 확인할 때까지 열어 둔다
- 범위: Backend CI·E2E CI의 Gradle 사용자 홈 캐시(`caches`·`wrapper`)를 setup-gradle `basic`에서 `actions/cache` 기반
  restore-keys fallback으로 바꾼다. 애플리케이션 코드·테스트·의존성 버전, Ruleset, Frontend CI는 바꾸지 않는다. 기존 Backend·Frontend
  CI 공통 결정은 [fe02-ci-split.md](fe02-ci-split.md) 1장, E2E CI 결정은 [fe06-e2e-ci.md](fe06-e2e-ci.md) 1장이 원본이고, 이 문서는
  Gradle 캐시만 적는다.

## 1. 결정 사항

2026-12-13 사용자 결정(Issue 초안 합의·보완, CI-142 Phase 1). 이 문서의 ID는 이 문서 안에서 매긴 번호다.

| ID | 결정 | 출처 |
| --- | --- | --- |
| Q1 | 원인과 목표: setup-gradle `cache-provider: basic`은 빌드 파일 해시가 정확히 같을 때만 복원하고(restore-keys 없음), PR 실행은 캐시를 쓰지 못하며, 실패한 Job에서도 캐시를 저장한다. 빌드 파일을 바꾼 PR은 빈 캐시로 시작해 Maven Central에서 전체를 받다가 HTTP 429로 실패할 수 있다(2장 관찰). 같은 OS·아키텍처·Gradle 버전의 최근 캐시를 이어 쓰는 restore-keys fallback으로 바꾼다. 상용 라이브러리인 `enhanced`는 쓰지 않는다([Step 4](step4-ci-coderabbit.md) MIT 원칙 유지) | Issue 초안 합의 |
| Q2 | setup-gradle은 `cache-provider: external`로 둔다. `cache-disabled: true`와 복원·저장 동작은 같다(setup-gradle v6.4.1 문서 "Both settings stop setup-gradle from restoring or saving Gradle User Home"). 차이는 Job Summary 문구이며, 다른 수단이 캐시를 맡는다는 의도가 설정에 드러나서 `external`을 고른다. cache cleanup·데몬 중지 동작은 첫 실행 로그로 확인한다(4장) | Issue 보완 |
| Q3 | 캐시 키: `gradle-v1-<RUNNER_OS>-<RUNNER_ARCH>-g<Wrapper의 Gradle 버전>-<빌드 파일 해시>`. 해시 대상은 `backend/**/*.gradle.kts`(`build`·`.gradle` 폴더 제외), `backend/gradle/libs.versions.toml`, `backend/gradle/wrapper/gradle-wrapper.properties`다. restore-keys는 같은 접두어 `gradle-v1-<OS>-<ARCH>-g<버전>-`이라 OS·아키텍처·Gradle 버전이 다른 캐시는 복원하지 않는다. `v1`은 키 형식을 바꿀 때 올린다. 키 계산은 `.github/ci/gradle_cache.py` 한 곳에 둔다 | Issue 초안, 보완 |
| Q4 | 경로·민감정보: 저장 경로는 `$GRADLE_USER_HOME/caches`, `$GRADLE_USER_HOME/wrapper` 두 개뿐이다(`gradle.properties`·`init.d`·`daemon`은 대상이 아니다). 저장 직전 검사(`gradle_cache.py check`)가 두 경로 아래의 심볼릭 링크(따라가지 않으므로 두 경로 밖을 가리키는 항목도 여기서 막힌다)·일반 파일·디렉터리가 아닌 항목·검사 중 읽을 수 없는 항목, 허용 목록에 없는 최상위 이름, 로컬 build cache(`build-cache-*`)를 찾거나 데몬 중지에 실패하면 저장만 막는다. 하드 링크는 구별하지 않는다(저장은 Q5대로 main의 신뢰된 빌드만 한다). Job 로그에는 최상위 이름과 발견 항목을 `repr`로만, Step Summary에는 개수와 결과만 남기고, 파일 내용·환경변수는 출력하지 않는다. 검사 실패는 warning과 Step Summary에 남기고 빌드 결과(Job 성공·실패)와 구분한다. 빌드 스크립트가 환경변수·자격 증명을 읽게 되거나 build cache·configuration cache를 켜면 이 결정을 다시 검토한다 | Issue 보완, ④ 승인 조건 |
| Q5 | 저장 주체: Backend CI의 `backend-build` Job만, main의 `push`·`workflow_dispatch` 실행이 빌드에 성공하고 Q4 검사를 통과했으며 같은 키가 정확히 적중하지 않았을 때만 저장한다. E2E CI와 PR 실행은 복원만 한다. Backend `clean build`는 `assemble → bootWar`를 포함하므로(app은 `war`+Spring Boot 플러그인) Backend 캐시는 E2E `:app:bootWar`에 필요한 의존성의 상위 집합이다. 같은 키는 한 번만 저장되므로 E2E가 부분 캐시를 먼저 저장해 굳히는 경합을 피한다 | 1라운드 Q1(조건 확인 포함) |
| Q6 (보조 키 제거 완료, 2026-12-24) | 기존 basic 캐시: 최초 전환 때만 마지막 완전한 main basic 항목(`setup-java-Linux-x64-gradle-ed9237cc…`, 458MB, Gradle 9.9.2, Linux·X64)을 보조 restore-key로 둔다. 실행 환경이 Linux·X64이고 Wrapper가 9.9.2일 때만 넣는다. 호환(같은 cache version으로 복원되고 빌드 통과)을 Merge 전에 확인하고, 새 키 캐시가 main에 저장되면 같은 Issue 안에서 제거한다. 보조 항목이 만료·삭제됐거나 복원에 실패해도 복원 단계는 실패하지 않고 새로 내려받아 진행한다 | Issue 보완, ④ 승인 조건 |
| Q7 | Gradle 재시도 속성(`org.gradle.internal.repository.*`)·Wrapper `retries`는 바꾸지 않는다. fallback 효과를 먼저 관찰하고, 다시 429가 나면 따로 검토한다. 2026-12-24에 429가 재발했지만 이번에는 도입하지 않는다. 보조 키 제거(Q6) 이후의 429 재발 여부와 의존성 다운로드 상황을 근거로 재검토한다 | 1라운드 Q2, 2026-12-24 사용자 결정 |
| Q8 | 오래된 캐시 정리는 GitHub 기본 정책(7일 동안 접근하지 않으면 삭제, 저장소 10GB 초과 시 오래 쓰지 않은 것부터 삭제)에 맡긴다. 정리 Job·`actions: write` 권한을 두지 않는다 | 1라운드 Q3 |

## 2. 관찰 (결정 근거)

| 일시 | 관찰 | 근거 |
| --- | --- | --- |
| 2026-12-13 | chat #139 PR(build.gradle.kts 변경) E2E CI 2회 실패: `:app:bootWar`가 Gradle 배포판부터 다시 받고 `plugins.gradle.org`→`repo.maven.apache.org`에서 `Received status code 429 from server: Too Many Requests`. 같은 시각 Backend CI는 같은 캐시 미스에서 성공 | 사용자 로그, 공개 API(실행·캐시 목록) |
| 2026-12-13 | 캐시 목록에는 main 범위 basic 항목만 있고 PR 키는 없다. 성공한 실행의 bootWar 시간: main 캐시 적중 42초, PR 미스 72초 | 공개 API |
| 2026-12-13 | main push `acc6aac`의 Backend CI가 `Build and test` 26초 만에 실패했고(원인은 로그 확인 전이라 미확정), 같은 Job의 `Post Set up Gradle`이 129MB 부분 캐시(`…bd62b2c…`)를 저장했다. basic은 실패한 Job에서도 저장하며 같은 키는 다시 저장할 수 없다 | 공개 API(Job 단계 시각·캐시 생성 시각) |
| 2026-12-13 | basic 항목 6개의 cache version이 모두 `5015d68f…`로 같다(경로 2개 절대 경로) | 공개 API |
| 2026-12-24 | main `631c026`의 Backend CI(실행 51346151120)가 `:modules:chat:compileJava`에서 `spring-security-messaging`을 받다가 HTTP 429로 실패. 직전에 빌드 파일을 바꾼 `6d46910`은 테스트 실패로 캐시를 저장하지 못해 정확히 맞는 키가 없었다. 접두어가 맞는 `gradle-v1-…4e3737cd…`가 있었는데도 보조 키인 옛 basic 항목이 복원됐고(`Cache restored from key: setup-java-…ed9237cc…`), 이 항목은 채팅 의존성을 추가하기 전 것이라 새로 받아야 했다. 접두어보다 보조 키가 먼저 선택된 이유는 확인하지 못했다 | 사용자 로그, 공개 API(실행·캐시 목록) |
| 2026-12-24 | 같은 커밋의 수동 실행(51472986129)은 성공했고 `gradle-v1-…8b5caed9…`(481MB)를 저장했다 | 공개 API |

## 3. 구성

| 단계 | Backend CI `backend-build` | E2E CI `e2e-run` |
| --- | --- | --- |
| setup-gradle | `cache-provider: external` | 같음 |
| 키 계산 | `gradle_cache.py key` → `key`·`restore-keys`·`paths` 출력. `GRADLE_USER_HOME`이 없으면 Gradle 기본값 `$HOME/.gradle`. 실패해도 진행(복원·저장 건너뜀, error annotation) | 같음 |
| 복원 | `actions/cache/restore`(실패해도 진행) | 같음. Step 제한 6분 |
| 빌드 | `./gradlew clean build` | `./gradlew :app:bootWar` |
| 저장 직전 검사 | 빌드 성공이면 `./gradlew --stop`으로 데몬을 멈춘 뒤 항상 실행(PR은 보고만, 저장 안 함). 실패해도 Job은 계속(warning·Step Summary) | 없음 |
| 저장 | `actions/cache/save`: main `push`·`workflow_dispatch` + 빌드 성공 + 키 계산·검사 통과 + 정확 적중 아님. 저장 실패는 Job 결과를 바꾸지 않음 | 없음 |

- 키 계산과 검사는 `.github/ci/gradle_cache.py` 한 곳에 두고 두 Workflow가 같은 명령을 부른다(별도 composite action은 두지 않는다).
- 검사 허용 목록: `caches/` 바로 아래는 Gradle 버전 디렉터리, `modules-N`·`jars-N`·`transforms-N`·`journal-N`·`kotlin-dsl-N`·`file-hashes-N`·`generated-gradle-jars-N`과 `CACHEDIR.TAG`, `wrapper/` 바로 아래는 `dists`뿐이다. 실제 Gradle 9.9.2 이름과 다르면 PR 실행의 검사 보고로 확인해 고친다.
- `actions/cache` 버전: v6.1.0(2026-06-26 게시), 커밋 `55cc8345863c7cc4c66a329aec7e433d2d1c52a9`, `runs.using: node24`. `restore`·`save` 하위 Action을 쓴다.
- 저장소 Actions 허용 목록([Step 4 5.1](step4-ci-coderabbit.md))에 실제로 쓰는 `actions/cache/restore@*`, `actions/cache/save@*`만 더한다(첫 Push 전, 사용자). 하위 경로 표기로 허용되는지는 첫 실행으로 확인하고, 막히면 사유를 5장에 적는다.
- 권한은 그대로 `contents: read`다. 캐시 저장에는 추가 권한이 필요 없다. PR(포크 포함) 실행은 main 범위 캐시를 쓸 수 없다.

## 4. 검증 계획

| 시점 | 항목 | 확인 방법 |
| --- | --- | --- |
| Merge 전 | L1 `gradle_cache.py` unittest(키 형식·해시 대상·복원 후보가 접두어 하나뿐인지, 검사의 심볼릭 링크·특수 파일·경로 이탈·허용 목록·build cache) | `python -B -I .github/ci/run_tests.py` |
| Merge 전 | 전환 PR #145의 Backend·E2E CI에서 보조 키 복원 여부(`Cache restored from key: setup-java-…`)와 호환, 복원했다면 Gradle 배포판 재다운로드 없음. 복원하지 못했으면 그 사유를 기록하고 새로 받아 진행되는지 확인 | 사용자 로그 |
| Merge 전 | 키 계산 단계 성공과 `gradle cache key: gradle-v1-Linux-X64-g9.9.2-…` 출력(`GRADLE_USER_HOME` 값이 `/home/runner/.gradle`인지, 조용히 건너뛰지 않았는지) | 사용자 로그 |
| Merge 전 | 복원 소요 시간과 시간 초과 여부(E2E Step 제한 6분) | 사용자 로그 |
| Merge 전 | PR 실행은 저장하지 않는다(저장 단계 skipped), 검사는 보고만 한다(최상위 이름 `repr`, 허용 목록과 실제 Gradle 9.9.2 이름 비교) | 사용자 로그 |
| Merge 전 | setup-gradle `external`의 Job Summary·cleanup·데몬 동작 | 사용자 로그 |
| Merge 전 | Backend CI·E2E CI 통과 | 공개 API |
| Merge 후 | main push 실행이 새 키(`gradle-v1-…`)로 저장, 검사 통과 | 공개 API·사용자 로그 |
| Merge 후 | 보조 키 제거(같은 Issue의 두 번째 PR), 그 main 실행이 새 키에서 정확 적중 | 공개 API·사용자 로그 |
| Merge 후 | 이후 처음 빌드 파일을 바꾸는 기능 PR에서 접두어 복원 관찰(검증용 별도 PR은 만들지 않는다) | 사용자 로그 |

## 5. 실행 기록

| 일시 | 실행 | 결과 |
| --- | --- | --- |
| 2026-12-13 | L1 `python -B -I .github/ci/run_tests.py`(Windows, Python 3.12.4). 새 테스트 작성 직후 | `gradle_cache` 모듈이 없어 import 오류 1건(RED), 기존 219건 통과 |
| 2026-12-13 | L1 같은 명령, 구현 뒤 | 252건 통과, 5건 건너뜀(Windows에서 심볼릭 링크·FIFO 생성 불가) |
| 2026-12-13 | L1 `python3 -B -m unittest -v tests.test_gradle_cache`(Docker `python:3.12-slim`, Linux) | 33건 통과(심볼릭 링크 4건·FIFO 1건 포함). 같은 컨테이너의 전체 실행에서 `detect_changes` 임시 Git 테스트 16건은 이미지에 `git`이 없어 오류(이번 변경과 무관, CI 러너에는 git 있음) |
| 2026-12-13 | `actionlint`(Docker `rhysd/actionlint:latest`, shellcheck 끔) `backend-ci.yml`·`e2e-ci.yml`, PyYAML 구문 확인 | 지적 0건, exit 0 |
| 2026-12-13 | S6 반영 회귀 테스트 3건 추가 직후 L1(Windows) | 새 테스트·이름 변경(`inspect`→`scan`)으로 오류 9건(RED) |
| 2026-12-13 | S6 반영 뒤 L1(Windows) / Linux `tests.test_gradle_cache` / actionlint | 255건 통과·6건 건너뜀(링크·FIFO·개행 이름) / 36건 통과 / 지적 0건 |
| 2026-12-13 | `./gradlew :app:build`(Commit 직전, 증분) | BUILD SUCCESSFUL in 9m 14s(Backend 코드 변경 없음) |
| 2026-12-13 | main 96abcab로 fast-forward 뒤 `./gradlew :app:build`(증분) / L1 `run_tests.py`(Windows) | BUILD SUCCESSFUL in 9m 10s / OK(건너뜀 6) |
| 2026-12-24 | 보조 키 제거. L1(Windows): 테스트를 먼저 바꾼 직후 / 제거 뒤 | 255건 중 1건 실패(옛 키가 후보에 남음, RED) / 255건 실행, 실패 0건(건너뜀 6) |
| 2026-12-24 | S6 반영(Gradle 버전별 접두어 테스트 추가) 뒤 L1(Windows) / Linux `tests.test_gradle_cache`(Docker `python:3.12-slim`) / actionlint `backend-ci.yml`·`e2e-ci.yml` | 256건 실행, 실패 0건(건너뜀 6) / 37건 통과 / 지적 0건 |
| 2026-12-24 | `./gradlew :app:build`(Commit 직전, 증분) | BUILD SUCCESSFUL in 6s. Backend 코드 변경이 없어 `:app:test`는 UP-TO-DATE(다시 실행하지 않음) |

## 6. 변경 이력

| 일시 | 변경 |
| --- | --- |
| 2026-12-13 | 문서 작성(1장 Q1~Q8, 2~4장) |
| 2026-12-24 | Q6 보조 키 제거, Q7 재검토 기준 추가, 2장에 429 재발 관찰 추가, 상태·4장 L1 설명 갱신 |
