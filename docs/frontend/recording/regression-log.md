# frontend/recording — regression-log

FE recording 모듈에서 실제로 실행한 테스트 결과만 적는다. 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 실행 기록

### 2026-12-31 RC-FE-03(Issue #301) CodeRabbit 지적 2건 반영(FE-T131) — 기준 69865ad + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED | `npx vitest run src/features/recording/ReplayLink.test.tsx` | 새 테스트 10건 중 9건 실패를 확인한 뒤 수정. 방송 A를 삭제하는 중이거나 결과를 모를 때 본인·타인의 다른 방송에 다녀오면 기록이 사라짐. 방송 간 표시·삭제 격리 1건은 수정 전에도 통과한다 |
| 변이 검사 | 정리 기준, 방송 식별, 보관 시간, 인증 변경 때의 정리 등 8곳을 하나씩 바꿈 | 8곳 모두 실패한다. 이 중 방송을 옮길 때 거부 기록을 지우는 조건은 자체 리뷰에서 테스트가 없음을 찾아 1건을 더했다 |
| 전체 | `npx vitest run` / `npx tsc -b --noEmit` / `npx eslint .` / `npm run build` | 149파일 3419건 통과 / 0 / 0 / 0. 앞선 실행에서는 `SignupForm.test.tsx` 1건이 5초 시간 초과로 실패했다. 같은 PC에서 다른 작업의 부하 시험이 돌던 때이며, 단독 3회(약 1.5초)와 부하 시험이 끝난 뒤의 전체 실행은 통과했다 |
| E2E-25 | `npx playwright test recording --repeat-each 3`(로컬, 실제 Backend) | 3회 통과. 재생 API의 404 대역을 풀고, 삭제된 녹화의 실제 상세 API가 404 `RECORDING_NOT_FOUND`를 주는 것과 화면의 안내를 확인한다 |

- 미실행: E2E Full(바뀐 화면이 종료된 방송의 다시보기 영역뿐이라 E2E-25만 실행), `:app:build`(Backend 변경 없음).

### 2026-12-31 RC-FE-03(Issue #301) 방송자용 녹화 상태와 다시보기 삭제(FE-T131) — 브랜치 `feature/301-frontend-recording-owner`, 기준 be684b9a + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED | `npx vitest run <대상 파일>` | 상태 조회·삭제·실패 분류 함수와 방송자 화면이 없어 새 테스트 88건 실패를 확인한 뒤 구현 |
| 테스트 도우미 수정 | `npx vitest run src/features/recording/ReplayLink.test.tsx` | 구현 뒤 40건이 실패했다. TanStack Query가 구독자에게 `setTimeout(0)`으로 알리는데 테스트가 그 전에 화면을 확인했다. 제품 코드는 고치지 않고, 화면의 확인 중 표시와 비활성 버튼이 풀릴 때까지 기다리게 했다. 5회 반복 통과 |
| 변이 검사 | 구현 15곳(조회 취소, 캐시 정리, 이중 실행 잠금, 인증 세대, 오류 코드 확인 등)을 하나씩 바꿈 | 처음에 2곳(이중 실행 잠금, 캐시 키의 세대)을 놓쳐 테스트를 보강했다. 이후 15곳 모두 실패한다 |
| 구현 뒤 전체 | `npx vitest run` / `npx tsc -b --noEmit` / `npx eslint .` / `npm run build` | 149파일 3404건 통과(main 3312건에 92건 추가) / 0 / 0 / 0 |
| E2E Full | `npx playwright test`(로컬, 실제 Backend. 조건은 RC-FE-04 표와 같음) | **25건 모두 통과**(6.6분). E2E-25는 재생과 Chat Replay 검증 뒤에 방송자의 상태 확인, 삭제, 새로고침 뒤의 `DELETED`, 비로그인 사용자의 목록·상세·방송 상세를 확인한다 |
| 자체 리뷰 반영 RED | `npx vitest run src/features/recording/ReplayLink.test.tsx` | 5건 실패를 확인한 뒤 수정. 삭제하는 동안 나갔다 돌아온 화면 3건(상태가 비어 버림, 두 번째 삭제를 막지 못함, 삭제 전에 시작한 조회로 판정함), 공개가 아닌 상태에서 링크 조회 실패를 알리지 않음, 삭제 버튼이 확인을 접지 않음 |
| 반영 뒤 변이 검사 | 구현 21곳을 하나씩 바꿈 | 21곳 모두 실패한다. 자동 반복 조회를 넣은 경우는 가짜 시계로 10분을 흘려 잡는다 |
| 반영 뒤 전체 | `npx vitest run` / `npx tsc -b --noEmit` / `npx eslint .` / `npm run build` | 149파일 3408건 통과(main 3312건에 96건 추가) / 0 / 0 / 0 |
| 반영 뒤 E2E Full | `npx playwright test`(로컬, 실제 Backend) | **25건 모두 통과**(6.3분). 목록에서 사라졌는지는 목록 응답을 받은 뒤에 확인한다 |
| Commit 전 App build | `./gradlew :app:build`(clean 없음) | 성공(21분 52초). app 1787건 통과, 실패·오류 0, 건너뜀 0(결과 XML 167개). JSP 녹화 관리 링크 포함 |

- 삭제의 401 뒤 자동 재전송이 없음은 실제 공통 API Client와 MSW로 확인했다. 결과 불명과 늦은 응답의 순서는 가짜 Client로 재현했다.
- 미실행: R2 객체의 실제 정리, 실기기와 Firefox·Safari, 좁은 화면의 육안 확인.

### 2026-12-31 RC-FE-04(Issue #298) CodeRabbit 지적 2건 반영(FE-T132) — 기준 5966ce14 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED | `npx vitest run src/features/chat/chatReplay.test.ts src/features/recording/replayTimeline.test.ts` | 7건 실패를 확인한 뒤 수정. 서버 시각이 역전된 채 뒤쪽을 내려놓으면 보이던 채팅이 사라짐, 방송 시작 전에 저장된 채팅이 0초 조회에서 빠짐, 자리가 거의 없을 때 겹치는 채팅을 1건씩 요청(끝까지 250회) |
| 변이 검사 | 이번에 더한 조건 7개를 하나씩 되돌림 | 6개가 실패한다. 남은 1개는 받은 채팅을 messageId로 정렬하는 줄이며, 없어도 시나리오 결과가 같다 |
| Commit 전 최종 | `npx vitest run` / `npx tsc -b --noEmit` / `npx eslint .` / `npm run build` | 148파일 3312건 통과 / 0 / 0 / 0 |
| E2E-25 | `npx playwright test recording --repeat-each 3`(로컬, 실제 Backend) | 3회 통과. 방송 시작 5초 전에 저장된 채팅이 처음 조회에 들어와 0:00에 보인다. 그 뒤에는 주석과 문서만 고쳤다 |

- 미실행: E2E Full(바뀐 화면이 다시보기뿐이라 E2E-25만 실행). RC-BE-08이 병합된 main과 합친 상태의 로컬 실행(CI가 확인).

### 2026-12-30 RC-FE-04(Issue #298) 영상 위치에 맞춘 Chat Replay(FE-T132) — 브랜치 `feature/298-frontend-chat-replay`, 기준 0e270549 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED | `npx vitest run <대상 파일>` | 타임라인 변환과 상세 응답, 재생 위치 알림 8건, 시각 기준 조회 1건, 채팅 제어기 45건, 화면과 조합, E2E Fixture 11건이 구현이 없어 실패한 뒤 통과 |
| 변이 검사 | 제어기 2개(`chatReplay`·`replayPlayback`)의 조건을 하나씩 바꿈 | 처음에는 20개 중 5개를 놓쳤다. 1개는 중복 코드라 지우고 4개는 테스트를 더했다. 리뷰 반영 뒤 22개 중 21개가 실패한다. 남은 1개는 0.25초 허용 오차를 0으로 바꾼 것이며 시나리오 결과가 같다 |
| 리뷰 반영 RED | 위와 같음 | 자체 리뷰에서 찾은 결함 3건의 테스트 4건이 실패한 뒤 통과: `seeking` 없이 옮긴 탐색이 URL 교체 때 사라짐(2건), 방송 없음 뒤의 탐색이 이전 채팅을 비우지 않음, 대기가 끝나면 다시 시도 버튼이 바뀌어 포커스를 잃음 |
| Commit 전 최종 | `npx vitest run` / `npx tsc -b --noEmit` / `npx eslint .` / `npm run build` | 148파일 3308건 통과 / 0 / 0 / 0. 직전 전체 실행에서는 바꾸지 않은 `SignupForm.test.tsx` 1건이 5초 제한을 넘겨 실패했다. 단독 3회(약 1.7초)와 전체 재실행은 통과했다. 이전에도 기록된 간헐 실패이며 원인은 확정하지 못했다 |
| E2E-25 반복 | `npx playwright test recording --repeat-each 4`와 화면 캡처용 임시 사본 4회 | 8건 통과. 리뷰 반영을 끝내기 전 빌드다. 1280px과 320px에서 가로로 넘치지 않는다 |
| E2E Full | `npx playwright test`(로컬, 실제 Backend. 조건은 RC-FE-02 표와 같음. Redis는 IP 제한 키가 없는 번호를 썼다) | 최종 코드로 **25건 모두 통과** |

- E2E-25가 확인한 것: 첫 구간과 끊긴 동안의 채팅, 다음 구간의 후원이 각각 0:10·0:20·0:22에 나온다. 재생 중 URL이 바뀌어도 채팅이 비거나 겹치지 않고, 사용자가 탐색하면 비워지며, 받아 둔 범위를 다시 조회하지 않는다.
- 미실행: R2와 실기기의 영상·채팅 동기화(RC-FE-05), Firefox·Safari. `seeking` 없이 옮긴 탐색은 가짜 영상으로만 재현했다.

### 2026-12-30 RC-FE-02(Issue #295) 다시보기 목록·상세·플레이어(FE-T130), 자동 녹화·공개 안내(FE-T129 (5)) — 브랜치 `feature/295-frontend-recording-replay`, 기준 abb2004 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED | `npx vitest run src/features/recording`, `npx vitest run src/app/pages` | API·주소 30건, 제어기 30건, 화면 33건이 구현이 없어 실패. 기존 화면 테스트 534건은 통과 |
| 변이 검사 | 제어기의 방어 코드 5개를 하나씩 제거 | 5개 모두 해당 테스트가 실패 |
| Vitest 전체 | `npx vitest run` | 145파일 3174건 통과 |
| 정적 검사 | `npx tsc -b --noEmit`, `npx eslint .` | 오류 0 |
| E2E Full | `npx playwright test`(로컬, 실제 Backend. 기존 `yhs-e2e` 볼륨을 두고 DB 비밀번호와 Redis 번호만 새로 씀, HIBP·OIDC·Toss 스텁, 메일 `localhost` 조건은 [FE-08 표](../regression-log.md)와 같음) | 1차: 25건 중 23건 통과, E2E-17·E2E-18 실패(재실행에서도 재현). Backend의 JSP 수정 화면이 `ClassNotFoundException: ...edit_jsp`로 500이었고, OS Temp의 Tomcat 작업 폴더에서 먼저 컴파일된 `new`·`list` 결과가 사라져 있었다. **원인 미확정**: 실행 중 임시 파일이 소실된 것으로 추정하지만 확인하지 못했다. 앱 코드는 바꾸지 않고 `java.io.tmpdir`를 따로 두어 재기동하자 두 건이 통과했다(폴더 분리와 재기동의 효과는 구분하지 못함). 2차(같은 조건, 빈 Redis DB): **25건 모두 통과**(7.3분, E2E-25 포함) |
| 리뷰 반영 RED | `npx vitest run src/features/recording/...` | 자체 리뷰에서 찾은 결함 3건의 새 테스트 7건이 실패: 실패·만료된 URL의 재생을 복구 성공으로 셈, 녹화 만료에 맞춘 URL(최대 3초 이름)을 늘릴 수 있다고 봄, 코드 없는 404를 볼 수 없음으로 확정 |
| 리뷰 반영 뒤 | `npx vitest run` / `npx tsc -b --noEmit` / `npx eslint .` | 145파일 3183건 통과 / 0 / 0. 제어기의 고친 조건 4개를 하나씩 되돌리면 모두 실패 |
| 리뷰 반영 뒤 E2E | `npx playwright test recording broadcast` | E2E-16~19·25 5건 통과. 앞선 시도 1회는 로컬 환경 스크립트가 만든 키 형식 문제로 Backend가 뜨지 않아 실행되지 않았다. Full은 반영 전 결과이며 다시 하지 않았다 |
| 일시정지 판정 보완 | `npx vitest run src/features/recording/replayPlayback.test.ts` | 실패 직후 0.5초 안이라도 다시 재생한 뒤의 일시정지를 무시하는 결함을 새 테스트로 재현(1건 실패)하고 고쳤다. 43건 통과 |
| Commit 전 최종 | `npx vitest run` / `npx tsc -b --noEmit` / `npx eslint .` / `npm run build` / `npx playwright test recording` | 145파일 3185건 통과 / 0 / 0 / 0 / E2E-25 통과. Vitest 첫 실행은 바꾸지 않은 `SignupForm.test.tsx` 1건이 5초 제한을 넘겨 실패했고(다른 작업의 Testcontainers가 함께 실행 중), 단독과 전체 재실행은 통과했다 |
| CodeRabbit 리뷰 반영(6c25cc29 뒤 작업 트리) | `npx playwright test recording`, `--repeat-each 10` | E2E-25에 교체 직전 위치 기준의 되감김·건너뜀 검증과 404 뒤 영상 숨김을 더했다. CSS를 고치기 전에는 `hidden`인 영상이 보여 실패했다. 자체 리뷰에서 첫 재생이 6초보다 늦으면 거짓 실패하는 순서를 찾아, 재생이 진행된 뒤 두 번째 URL을 돌려주게 고쳤다. 재생 전 8초 지연과 첫 URL 3초 지연을 넣으면 고치기 전은 모두 실패, 고친 뒤는 모두 통과한다. 교체 위치를 1초 되감거나 2초 건너뛰게 바꾼 변이도 각각 실패한다. 최종 코드 10회 반복 통과 |
| CodeRabbit 리뷰 반영 뒤 | `npx vitest run` / `npx tsc -b --noEmit` / `npx eslint .` / `npm run build` / `npx playwright test`(Full) | 145파일 3185건 통과 / 0 / 0 / 0 / 25건 통과(6.7분). #294를 병합하기 전 결과다 |

로컬 실재생([FE-D251](decisions.md#1-확정-결정) (2)·(3)): SeaweedFS 4.59, H264+Opus 10분 시험 영상(약 191MB), 저장소에 없는 일회성 Playwright 스크립트. 서명 URL과 키는 기록하지 않았다.

| 상황 | Chromium 158 | 정식 Chrome |
| --- | --- | --- |
| (가) 실제 Backend가 발급한 URL(3600초)의 재생과 500초로 탐색 | 통과, 206 응답 | 통과, 206 응답 |
| (나) 직접 서명한 약 5분 30초 URL의 교체. 재생 중 1.5배, 이어서 일시정지 상태 | 통과. 위치 차이 0.1초·0초, 발급 간격 30초·30초(발급 직후 반복 없음) | 통과. 같음 |
| (다) 6초 만에 실제로 만료된 URL로 탐색 | 통과. 탐색부터 재생 가능까지 1.0초 | 통과. 0.4초 |
| (라) 화면은 유효하다고 알지만 Storage가 거부 | 처음에는 실패(아래). 고친 뒤 통과, 3.0초 | 통과, 33.5초(Chrome이 오류를 알리기까지 약 31초) |

리뷰 반영과 일시정지 판정 보완 뒤 정식 Chrome과 같은 SeaweedFS·영상으로 (가)~(라)를 다시 하고 세 상황을 더했다. 8건(준비 포함) 모두 통과했다.

| 상황 | 결과 |
| --- | --- |
| (가)~(라) | 통과. (나) 위치 차이 0.3초·0초, 발급 간격 30초·30초, (다) 0.4초, (라) 33.6초 |
| (마) 약 11초 재생한 뒤 실패하고, 새 URL도 바로 실패 | 통과. 발급은 2회에서 멈추고 "다시 시도" 버튼. 실패를 알린 뒤 브라우저의 일시정지까지 1.1ms |
| (바) 만료 뒤 받아 둔 영상이 12초 더 재생되는 동안 발급이 연속 503(응답은 대역) | 통과. 발급은 처음 1회와 만료 뒤 2회에서 멈추고 버튼 표시 |
| (사) 녹화 만료보다 2.2초 이른 URL(Backend와 같은 계산으로 직접 서명) | 통과. 남은 시간 5분을 지나도 선제 갱신 없음 |

- (라) 실패의 원인: Chromium이 `error` 1ms 뒤 스스로 일시정지하는데, 교체할 때 이를 사용자의 일시정지로 보고 재생을 잇지 않았다. 가짜 영상이 이 동작을 흉내 내지 않아 Vitest가 놓쳤다.
  가짜 영상을 실제 동작에 맞춰 9건 실패를 확인한 뒤 고쳤다.
- 화면 확인: 1000px과 320px에서 가로로 넘치지 않는다. 상세에서 방송자와 방송 시작이 붙어 보이던 것을 고쳤다.
- 미실행: R2, 실기기(Android·iOS), Firefox·Safari. RC-FE-05의 몫이거나([RC-D020](../../recording/decisions.md#1-확정-결정)) 검증 대상이 아니다.
