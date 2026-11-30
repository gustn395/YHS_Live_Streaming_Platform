# broadcast 모듈 AGENTS

broadcast 모듈 전용 규칙만 둔다. 공통 규칙은 [루트 AGENTS.md](../../../AGENTS.md)를 따르고 여기서 반복하지 않는다.

## 1. 역할과 책임

- 방송: 방송 생성·수정·조회, 방송 상태 관리([build.gradle.kts](build.gradle.kts) 주석,
  [backend/README.md 5장](../../README.md#5-모듈과-패키지-규칙)).

## 2. 코드 작업 범위

- 이 폴더(`backend/modules/broadcast/`)와 기본 패키지 `com.yhs.livestreaming.broadcast`.
- Spring 컨텍스트가 필요한 통합 테스트의 위치는 [backend/README.md 5장](../../README.md#5-모듈과-패키지-규칙) "도메인 구현을 시작할 때"를 따른다.

## 3. 문서 진입점

- [docs/broadcast/INDEX.md](../../../docs/broadcast/INDEX.md)

## 4. 문서 위치

| 문서 | 위치 |
| --- | --- |
| 결정·미결 | [docs/broadcast/decisions.md](../../../docs/broadcast/decisions.md) |
| 설계·As-Is | [docs/broadcast/module.md](../../../docs/broadcast/module.md) |
| 합격 기준 | [docs/broadcast/test-spec.md](../../../docs/broadcast/test-spec.md) |
| 실행 결과 | [docs/broadcast/regression-log.md](../../../docs/broadcast/regression-log.md) |
| 진행 상태 | [docs/broadcast/PROGRESS.md](../../../docs/broadcast/PROGRESS.md) |

## 5. 모듈 경계와 개발 규칙

- 모듈 경계·패키지 규칙은 [루트 AGENTS.md](../../../AGENTS.md)와 [backend/README.md 5장](../../README.md#5-모듈과-패키지-규칙)이
  원본이다. broadcast 전용 규칙은 [policy.md 2장 broadcast 절](../../../docs/policy.md#broadcast)과 결정
  [BC-D007](../../../docs/broadcast/decisions.md#1-확정-결정)(의존 방향·대사 포트)·[BC-D008](../../../docs/broadcast/decisions.md#1-확정-결정)
  (MediaMTX 직접 호출 금지)이 원본이다.
- 기획안 원문 [source-plan.md](../../../docs/broadcast/source-plan.md)은 수정하지 않는다([BC-D001](../../../docs/broadcast/decisions.md#1-확정-결정)).

## 6. 미정 규칙 상태

- 미결 목록과 결정 시점은 [decisions.md 2장](../../../docs/broadcast/decisions.md#2-미결)(BC-U01~BC-U08)이 원본이다.
