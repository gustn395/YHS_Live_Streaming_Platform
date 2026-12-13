# chat — regression-log

실제로 실행한 테스트 결과만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 실행 기록

CH-W02(CH-BE-01)부터 기능 테스트를 실행한다. 실행하지 않은 CH-T는 [test-spec.md](test-spec.md) 2장 집계를 본다.

| 일시 (KST) | 명령 | 결과 | 비고 |
| --- | --- | --- | --- |
| 2026-12-13 17:31 | (#136 CH-W00) 문서 검증 스크립트(스크래치패드, 저장소에 넣지 않음): 변경 파일 상대 링크·앵커, docs 전체 CH·FE ID 정의 중복, C-01~C-12·CHAT-01~22 추적, source-plan 원문 본문과 받은 원문 일치, 비밀값·이메일 패턴, 표 열 수 | 성공(exit 0). 변경 20개 파일, 깨진 링크·앵커 0, ID 정의 중복 0, CH-D 5·CH-U 19·CH-T 44, 추적 누락 0(C 12/12·CHAT 22/22), 원문 일치, 패턴 0 | 문서 정합성 검사이며 기능 테스트가 아니다. source-plan은 원문 입력 기록이라 ID 정의 검사에서 뺐다 |
| 2026-12-13 17:53 | (#136 CH-W00, S6 리뷰 반영 뒤) 같은 검증 스크립트 재실행 + 원격 브랜치·Worktree의 FE-T104~FE-T110·FE-D137 정의 검색 | 성공(exit 0). 변경 22개 파일, 깨진 링크·앵커 0, ID 정의 중복 0, CH-T 45, 추적 누락 0, 원문 일치. 다른 브랜치·Worktree 정의 0(stbe13 최대 FE-T103·FE-D136). 패턴 1건은 main에 이미 있던 E2E 테스트 주소(`docs/frontend/test-spec.md`)라 해당 없음 | 기능 테스트 아님 |
| 2026-12-13 17:39 | (#136 CH-W00, Commit 직전) `.\gradlew.bat :app:build` | 성공(exit 0). BUILD SUCCESSFUL in 4s, 37 tasks(1 실행·36 up-to-date) | 코드 변경 없음. 문서 작업이라 추가 빌드·기능 테스트·실측은 하지 않았다 |
| 2026-12-13 18:52 | (#139 CH-W02) `.\gradlew.bat :modules:chat:test :app:test --tests "com.yhs.livestreaming.architecture.ModuleBoundaryTest"` (Testcontainers `postgres:17-alpine`) | 성공(exit 0). chat 56건 통과(MessageContentTest 28, ChatMessageTest 6, ChatMessageLockKeyTest 4, ChatMessageSchemaConstraintTest 9, ChatMessageRepositoryAdapterTest 4, ChatMessageAppendLockIntegrationTest 5), ModuleBoundaryTest 15건 통과. 실패·건너뜀 0 | CH-T001 전부, CH-T037·CH-T046의 CH-W02 몫. TDD로 테스트마다 먼저 실패(기능 없음)를 확인했다. 잠금 테스트는 대기마다 10초·클래스 120초 제한. 테스트 컨테이너는 Testcontainers가 정리(남은 것 없음 확인) |
| 2026-12-13 19:18 | (#139 CH-W02, S6 리뷰 반영 뒤) `.\gradlew.bat :modules:chat:test --rerun :app:test --rerun --tests "com.yhs.livestreaming.architecture.ModuleBoundaryTest"` | 성공(exit 0). chat 58건 통과(MessageContentTest 28, ChatMessageTest 6, ChatMessageLockKeyTest 4, ChatMessageSchemaConstraintTest 9, ChatMessageRepositoryAdapterTest 5, ChatMessageAppendLockIntegrationTest 6), ModuleBoundaryTest 15건 통과. 실패·건너뜀 0 | `lockBroadcast` 추가. 새 테스트 2건은 빈 구현으로 먼저 실패를 확인했다(같은 키 재전송은 `uk_chat_messages_sender_client_message` 위반, 트랜잭션 없이 호출해도 예외 없음). CH-T016의 CH-W02 저장소 몫 포함 |
| 2026-12-13 19:46 | (#139 CH-W02, Commit 직전) `.\gradlew.bat :app:build` | 성공(exit 0). BUILD SUCCESSFUL in 8m 59s, 38 actionable tasks(4 실행·34 up-to-date) | clean·전체 build는 실행하지 않았다 |
| 2026-12-13 20:09 | (#139 CH-W02, CodeRabbit 반영 뒤 S5) `.\gradlew.bat :modules:chat:test --rerun :app:test --rerun --tests "com.yhs.livestreaming.architecture.ModuleBoundaryTest"` | 성공(exit 0). chat 58건 통과(테스트 수 변동 없음), ModuleBoundaryTest 15건 통과. 실패·건너뜀 0 | `ChatMessageAppendLockIntegrationTest`에서 스레드 기록 순서를 재던 `commitOrder` 단언 제거(잠금 중 시퀀스 미발급·ID 비교는 유지). 모듈 `@DataJpaTest` 위치는 member·broadcast·streaming 선례에 따라 유지 |
| 2026-12-13 20:15 | (#139 CH-W02, Bot 반영분 S6 지적 반영 뒤 S5) 같은 명령 재실행 | 성공(exit 0). chat 58건·ModuleBoundaryTest 15건 통과, 실패·건너뜀 0 | 테스트 Javadoc(커밋 순서는 잠금 대기로 보장, 직접 측정 안 함)과 문서만 변경 |
| 2026-12-13 20:27 | (#139 CH-W02, Bot 반영 Commit 직전) `.\gradlew.bat :app:build` | 성공(exit 0). BUILD SUCCESSFUL in 9m 48s, 38 actionable tasks(2 실행·36 up-to-date) | README 5장 3항·global AGENTS 참조 정리 포함. clean·전체 build는 실행하지 않았다 |
