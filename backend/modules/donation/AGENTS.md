# donation 모듈 AGENTS

donation 모듈 전용 규칙만 둔다. 공통 규칙은 [루트 AGENTS.md](../../../AGENTS.md)를 따르고 여기서 반복하지 않는다.

## 1. 역할과 책임

- 후원: 후원 요청·결제(TossPayments)·내역([build.gradle.kts](build.gradle.kts) 주석,
  [backend/README.md 5장](../../README.md#5-모듈과-패키지-규칙)).

## 2. 코드 작업 범위

- 이 폴더(`backend/modules/donation/`)와 기본 패키지 `com.yhs.livestreaming.donation`.
- Spring 컨텍스트가 필요한 통합 테스트의 위치는 [backend/README.md 5장](../../README.md#5-모듈과-패키지-규칙) "도메인 구현을 시작할 때"를 따른다.

## 3. 문서 진입점

- [docs/donation/INDEX.md](../../../docs/donation/INDEX.md)

## 4. 문서 위치

| 문서 | 위치 |
| --- | --- |
| 결정·미결 | [docs/donation/decisions.md](../../../docs/donation/decisions.md) |
| 설계·As-Is | [docs/donation/module.md](../../../docs/donation/module.md) |
| 합격 기준 | [docs/donation/test-spec.md](../../../docs/donation/test-spec.md) |
| 실행 결과 | [docs/donation/regression-log.md](../../../docs/donation/regression-log.md) |
| 진행 상태 | [docs/donation/PROGRESS.md](../../../docs/donation/PROGRESS.md) |
| 기획안 원문(요구사항 원문 대조할 때, 현재 규칙 아님) | [docs/donation/source-plan.md](../../../docs/donation/source-plan.md) |

## 5. 모듈 경계와 개발 규칙

- 모듈 경계·패키지 규칙은 [루트 AGENTS.md](../../../AGENTS.md)와 [backend/README.md 5장](../../README.md#5-모듈과-패키지-규칙)이
  원본이다. donation 전용 확정 규칙(주문 자격, 승인 트랜잭션, 대사, Webhook, Outbox 등)의 요지는
  [docs/policy.md 2장 donation 절](../../../docs/policy.md#donation), 결정 원문은 [decisions.md](../../../docs/donation/decisions.md) 1장이다.

## 6. 미정 규칙 상태

- 미결과 결정할 Issue는 [docs/donation/decisions.md](../../../docs/donation/decisions.md) 2장(DN-U01~DN-U09)이 원본이다. 작업 시작 전 그 Issue의 미결 행을 확인한다.
