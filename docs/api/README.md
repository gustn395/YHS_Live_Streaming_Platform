# docs/api — OpenAPI 스냅샷과 FE 생성 타입

REST 계약의 기계 판독 사본을 둔다. 결정은 [RF-D020](../refactoring/decisions.md#1-확정-결정)(형식·원본 관계·검증 방식)과
[RF-D009](../refactoring/decisions.md#1-확정-결정)(타입 생성 범위), 의존성 예외는 [FE-D202](../frontend/decisions.md#1-확정-결정)다.

## 1. 파일

| 파일 | 만드는 곳 | 손으로 고치기 |
| --- | --- | --- |
| `docs/api/openapi.json` | BE `./gradlew :app:openApiSnapshot`(springdoc 명세를 객체 키 정렬·들여쓰기·LF로 정규화) | 금지 |
| `frontend/src/shared/api/generated/openapi.ts` | FE `npm run api:generate`(openapi-typescript, 위 스냅샷 입력) | 금지 |

계약의 원본은 BE Controller·Spec 인터페이스다. 이 폴더의 파일은 그 사본이고, 정책·설계 원본은 각 모듈 문서다.

## 2. 갱신 순서

REST 요청·응답 계약(경로, 필드, required·nullable, Enum, 오류 응답)을 바꾸는 변경에서 함께 한다.

1. `backend`: `./gradlew :app:openApiSnapshot` — `docs/api/openapi.json`을 다시 쓴다(Docker 필요, Testcontainers).
2. `frontend`: `npm run api:generate` — 생성 타입을 다시 쓴다.
3. 두 파일을 같은 커밋에 넣는다.

함께 진행 중인 Issue끼리는 나중에 Merge하는 쪽이 main을 반영한 뒤 1·2를 다시 한다(RF-D020 (6)).

## 3. 검증

- BE `:app:test`의 `OpenApiSnapshotTest`: 실제 명세와 스냅샷이 다르면 실패한다. 스냅샷은 test 태스크 입력이라 스냅샷만 바뀌어도 다시 실행된다.
- FE `npm test`의 `scripts/generateApiTypes.test.ts`: 스냅샷에서 다시 생성한 결과와 커밋된 생성 타입이 다르면 실패한다.
- 두 검사는 파일을 읽기만 한다. BE는 객체 키 순서·들여쓰기·줄바꿈, FE는 줄바꿈 표기(CRLF·LF)만 맞춘다. 배열 순서와 값은 그대로 비교한다.
- 응답 DTO의 required·nullable 표시 기준은 [RF-D021](../refactoring/decisions.md#1-확정-결정)이다.

## 4. 생성 타입 쓰는 법

- REST 요청 본문과 Parser가 검증한 응답의 정적 계약 확인에만 쓴다. 응답의 런타임 검증 경계는 `unknown`을 받는 feature Parser이고,
  생성 타입 단언으로 Parser를 건너뛰지 않는다.
- feature 내부 모델은 각 feature가 소유한다. 생성 타입과 내부 모델 사이에 변환 계층을 만들지 않는다.
- STOMP·WebRTC 계약과 FE 전용 타입은 생성 대상이 아니다(RF-D009 (5)).
