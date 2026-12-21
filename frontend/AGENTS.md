# frontend AGENTS

frontend(React SPA) 전용 규칙만 둔다. 공통 규칙은 [루트 AGENTS.md](../AGENTS.md)를 따르고 여기서 반복하지 않는다.

## 1. 역할과 책임

- 사용자 화면을 제공하는 React SPA. 관리자 화면(JSP)은 범위가 아니다([FE-D002](../docs/frontend/decisions.md#1-확정-결정)).

## 2. 코드 작업 범위

- 이 폴더(`frontend/`). Backend 코드·인증 정책·API 계약·CSRF 설정은 frontend 작업에서 바꾸지 않고 Backend 협의 안건으로 보고한다.

## 3. 문서 진입점

- [docs/frontend/INDEX.md](../docs/frontend/INDEX.md)

## 4. 문서 위치

| 문서 | 위치 |
| --- | --- |
| 결정·미결 | [docs/frontend/decisions.md](../docs/frontend/decisions.md) |
| 설계·As-Is | [docs/frontend/module.md](../docs/frontend/module.md) |
| 합격 기준 | [docs/frontend/test-spec.md](../docs/frontend/test-spec.md) |
| 실행 결과 | [docs/frontend/regression-log.md](../docs/frontend/regression-log.md) |
| 진행 상태 | [docs/frontend/PROGRESS.md](../docs/frontend/PROGRESS.md) |

## 5. 모듈 경계와 개발 규칙

- Auth Guard는 화면 접근 제어일 뿐 보안 경계가 아니다. 인증·인가 판단을 프론트 코드에만 두지 않는다([FE-D012](../docs/frontend/decisions.md#1-확정-결정)).
- `axios`는 공통 API Client 안에서만 import하고, 원본 Axios 인스턴스를 밖에 노출하지 않는다. 요청은 공통 Client를 거친다
  ([FE-D007](../docs/frontend/decisions.md#1-확정-결정), [FE-D013](../docs/frontend/decisions.md#1-확정-결정)).
  WHIP·WHEP 미디어 요청만 `features/streaming`의 전용 `fetch`를 쓴다([FE-D110](../docs/frontend/streaming/decisions.md#1-확정-결정), [FE-D111](../docs/frontend/streaming/decisions.md#1-확정-결정)).
- 다른 feature의 코드는 그 feature의 공개 진입점(`index.ts`)으로만 import하고, feature 사이 순환 의존을 만들지 않는다
  ([FE-D201](../docs/frontend/decisions.md#1-확정-결정)).
- 모든 요청에 인증 영향 범위를 지정한다. 기본값을 두지 않는다([FE-D010](../docs/frontend/decisions.md#1-확정-결정)).
- 운영 코드는 `src/test`를 직접·간접으로 import하지 않는다. 가안 Mock은 테스트에서만 쓰고, 환경변수로 켜는 경로를 두지 않는다
  ([FE-D005](../docs/frontend/decisions.md#1-확정-결정)).
- `VITE_`로 시작하는 환경변수는 번들에 들어간다. 비밀 값과 서버 측 설정을 넣지 않는다([FE-D002](../docs/frontend/decisions.md#1-확정-결정)).
- 의존성은 정확한 버전과 lockfile로 관리하고 재현 설치는 `npm ci`로 한다. `npm audit fix`, `--force`, `--legacy-peer-deps`는 승인
  없이 쓰지 않는다([FE-D008](../docs/frontend/decisions.md#1-확정-결정)).
- 상태 변경 요청의 CSRF 헤더는 공통 API Client가 붙인다. 화면 코드는 `XSRF-TOKEN` 쿠키를 직접 읽지 않는다
  ([FE-D020](../docs/frontend/decisions.md#1-확정-결정)).
- 로컬 E2E는 `infrastructure/docker/e2e/compose.yml`의 `yhs-e2e` 프로젝트만 쓰고, 초기화·종료는 그 프로젝트의 `down -v`로 한다.
  다른 Docker 프로젝트·전체 볼륨은 건드리지 않고 비밀 값은 저장소에 두지 않는다([FE-D039](../docs/frontend/decisions.md#1-확정-결정)).
- 인증 쿠키를 바꿀 수 있는 요청은 공통 인증 잠금 정책과 Web Locks 미지원 환경의 예외를 따른다([FE-D046](../docs/frontend/decisions.md#1-확정-결정)).
  session 범위의 인증 오류 복구는 [FE-D047](../docs/frontend/decisions.md#1-확정-결정)을 따른다: 원래 요청의 자동 재요청은 같은 인증 주체·같은
  세대의 GET에 한해 최대 1회이고, 상태 변경 요청은 인증을 갱신한 뒤에도 다시 보내지 않고 다시 시도하도록 안내한다. 로그인·OTP 연동은
  [FE-D034](../docs/frontend/decisions.md#1-확정-결정)~[FE-D038](../docs/frontend/member/decisions.md#1-확정-결정)을 따른다.

## 6. 미정 규칙 상태

- E2E CI Gate의 필수 체크 전환 — [FE-U12](../docs/frontend/decisions.md#2-미결).
