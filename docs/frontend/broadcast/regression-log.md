# frontend/broadcast — regression-log

FE broadcast 모듈에서 실제 실행한 테스트 결과다. 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 실행 기록

2026-12-05 FE 문서 구조 개편([FE-D090](../decisions.md#1-확정-결정) (3)) 이전 실행 기록은 공통 [regression-log.md](../regression-log.md)에 원문 그대로 있다. 이 모듈 관련 절(제목 그대로):

- 2026-12-04 BC-FE-01(Issue #73) 공개 방송 목록 — 브랜치 `feature/73-broadcast-public-list-fe`, 기준 커밋 623a375 + 작업 트리(커밋 전)

이후 이 모듈의 실행 기록은 이 파일에 적는다.

### 2026-12-05 BC-FE-01(Issue #73) main 병합·FE 문서 구조 개편 — 브랜치 `feature/73-broadcast-public-list-fe`, 병합 커밋 dd822d1 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| main 병합(BC-BE-05 #74, 0a10421) | `git merge --no-ff --no-commit origin/main` | 충돌 3곳(docs) 양쪽 행 유지로 해결 |
| 병합 상태 Vitest 전체 | `npx vitest run` | 74파일 1241건 통과(BC-BE-05의 로그인·OTP 코드 반영 확인용 1회) |
| 병합 상태 정적 검사 | `npm run lint` / `npm run typecheck` / `git diff --check` | 0 / 0 / 0 |
| 문서 개편 ID 검증 | 스크래치패드 일회성 스크립트(저장소 도구 아님) | FE-D 98·FE-U 14·FE-T 85·FE-W 13·E2E 16·수동 4, 누락 0·중복 0. 공통 D47·U11·T41·W4·E2E6·M1, member D45·U3·T38·W8·E2E10·M2, broadcast D6·T6·W1·M1 |
| 문서 개편 링크 검증 | 같은 스크립트(`docs/**`·`frontend/AGENTS.md`의 상대 링크 파일·앵커·ID 대상 행) | docs/frontend 관련 오류 0. 공통 regression-log(원문 보존) 안 옮긴 ID 링크 23건은 고치지 않음(앵커는 유효, 이동 표로 추적) |
| regression-log 보존 | 개편 전후 정렬 비교 | 내용 동일. BC-FE-01 절이 FE-11 절 중간(9e75611에서 잘못 넣음)에 있던 것을 끝으로 옮김 |
| 공백·비밀 값 | `git diff --check` / grep | 0 / 0 |
| Vitest·build | 실행하지 않음 | 코드 변경 없는 문서 개편(사용자 지시) |
