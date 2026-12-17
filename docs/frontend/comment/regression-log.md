# frontend/comment — regression-log

FE comment 모듈에서 실제로 실행한 테스트 결과만 적는다. 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 실행 기록

### 2026-12-17 CM-FE-01(Issue #191) 공개 댓글 목록, 댓글·채팅 공존 확인 — 브랜치 `feature/191-frontend-comment-list`, 기준 커밋 5bf2ee6 + 작업 트리(커밋 전)

| 단계 | 명령·대상 | 결과 |
| --- | --- | --- |
| RED·GREEN 응답 검사 | `npx vitest run src/features/comment` | 검사 없는 구현으로 14건 중 13건 실패 → 구현 뒤 14건 통과 |
| RED·GREEN 댓글 영역 | `npx vitest run src/features/comment/CommentSection.test.tsx` | 빈 화면으로 18건 모두 실패(조회 없음) → 구현 뒤 18건 통과. 이어서 "다시 시도" 뒤 포커스를 잃는 결함을 테스트로 재현(4건 실패)하고 고쳐 18건 통과 |
| RED·GREEN 상세 화면 연결 | `npx vitest run src/app/pages/BroadcastDetailPage.test.tsx` | 연결 전 새 8건 실패, 기존 113건 통과 → 연결 뒤 121건 통과 |
| 변이 확인(Vitest) | `useCommentList.ts`를 잠시 바꾸고 실행 뒤 되돌림 | 3개 모두 실패로 드러남: 성공 응답의 취소 확인 제거, 실패 응답의 취소 확인 제거, 다른 404·오류도 방송 없음으로 알림 |
| 로컬 E2E(④ 승인 범위) | CH-FE-08과 같은 실행 조건(`vite preview` 4173, HIBP·OIDC 스텁), `npx playwright test --grep "E2E-21"` | 1건 통과(11.0s). 이전 `yhs-e2e` 컨테이너의 Volume을 유지해 이전 테스트 데이터가 남은 상태였다. 끝난 뒤 컨테이너는 중지 |
| 변이 확인(E2E) | CSS를 잠시 바꾸고 실행 뒤 되돌림 | 2개 모두 실패로 드러남: `overflow-wrap` 제거(본문 가로 넘침 4323px), `white-space: pre-wrap` 제거(줄바꿈 유지) |
| 화면 확인 | 320px·1280px 스크린샷(비로그인, LIVE) | 가로 넘침 없음, 채팅·방송 정보 다음에 댓글 |
| 정적 검사·빌드 | `npx eslint .`, `npx tsc -b --noEmit`, `npm run build` | 0 / 0 / 0(500kB 초과 청크 경고) |
| 전체 Vitest | `npx vitest run`(기본 worker), `npx vitest run --maxWorkers=4` | 107파일 2212건. 기본 worker 6회 중 4회 전부 통과, 2회는 아래 기존 테스트 1건만 실패. `--maxWorkers=4` 1회 전부 통과 |
| 간헐 실패 원인 분석 | `AuthProvider.test.tsx`의 "오류 상태에서 retry를 연달아 두 번 불러도…"를 임시 파일로 옮겨 3000회씩 4회 반복 | 12000회 중 115회 실패. 115회 모두 테스트가 이전 렌더의 `retry`를 불러 재시도가 시작되지 않았다. 테스트의 `Capture`가 `useEffect`에서 `retry`를 저장해, DOM 커밋 뒤 effect 전에 깨어난 `waitFor`가 오래된 함수를 읽는다. 저장을 `useLayoutEffect`로 바꾸면 12000회 중 0회. 제품 코드와 이번 변경의 결함이 아니다(이 작업은 인증 파일을 바꾸지 않음). 임시 파일은 삭제 |
| 자체 리뷰 반영 뒤 최종 코드 | 정적 검사, `npx vitest run --maxWorkers=4`, 빌드, 로컬 E2E-21(위와 같은 조건) | 0 / 0 / 107파일 2214건 통과 / 0 / 1건 통과(12.6s). 동작 변경은 하나다: 전체 수가 목록보다 적을 때 "1 / 0 페이지"로 보이던 것(1건 실패로 재현한 뒤 수정). 그 밖에 중복 상태·시각 형식 상수 정리, 로그인 사용자 조회·`none` 범위·조회 중 페이지 표시 확인 추가. E2E에 방향 문자와 `unicode-bidi: isolate` 적용 확인 추가 |
| 문서 검사 | `docs_lint.py`(개인 하네스) | 종료 코드 1, 오류 244건. 모두 `docs/comment` 등이 `FE-` ID를 참조할 때 나는 기존 검사기 한계다(검사기는 고치지 않음). 링크 오류 0. 새로 참조한 ID는 정의가 있는지 따로 확인 |
| CodeRabbit 1차 반영(E2E-21) | 첫 댓글 조회가 끝나기 전에 댓글을 쓰면 첫 조회가 새 댓글을 읽어 빈 목록 확인이 실패할 수 있다는 지적. 첫 댓글 조회를 7초 늦추는 임시 코드로 수정 전후 비교 | 수정 전 1건 실패로 재현 → 빈 목록을 확인한 뒤 댓글을 쓰도록 고쳐 1건 통과. 임시 코드 제거 뒤 정적 검사 0 / 0, E2E-21 1건 통과. 제품 코드 변경 없음(Vitest·빌드 대상 코드는 앞 행과 같음) |
| 미실행 | — | 로컬 Full E2E 23건(④ 승인 범위는 E2E-21), GitHub CI(PR 이후) |
