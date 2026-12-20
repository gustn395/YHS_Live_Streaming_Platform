# refactoring — PROGRESS

작업 상태(`RF-W##`)와 차단 요소만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 작업 상태

Issue 구성·권장 순서는 [RF-D002](decisions.md#1-확정-결정)(권장 순서와 필수 선행의 구분은 [RF-D017](decisions.md#1-확정-결정) (2)), ID 표기는 [RF-D004](decisions.md#1-확정-결정)(작업 ID와 Issue 코드를 한 행에 함께 쓴다)다.
"선행"은 그 Issue를 시작하기 전에 main에 있어야 하는 필수 선행 작업이다. 완료 기준이 이 영역의 합격 기준이고, 실행 결과는
[regression-log.md](regression-log.md)에 적는다. 모듈 정책·계약이 바뀌면 그 모듈 문서에 기록한다([RF-D001](decisions.md#1-확정-결정) (7)).

| ID | Issue 코드 | 작업 | 대상 | 선행 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| RF-W01 | RF-01 | 기준선·실사·PROGRESS 정리 | 전체(BE 측정 설정·스크립트·설정 검증 테스트, 문서) | CH-FE-05(#209)·CM-FE-03 | 문서 5종과 `docs/INDEX.md` RF 항목, 기획·RF-01 결정 기록(FE-U06 확정 포함). audit.md 발견 항목마다 근거·담당 Issue·분류([RF-D011](decisions.md#1-확정-결정)). 기준선과 커밋 SHA·실행 설정·측정 조건 기록([RF-D011](decisions.md#1-확정-결정)). 측정용 Metrics 노출과 검증([RF-D012](decisions.md#1-확정-결정)). 모든 모듈 PROGRESS 판정 갱신([RF-D013](decisions.md#1-확정-결정)). 후속 Issue 완료 기준 확정 | #215 | 완료(PR #216 dcc162a). 병합 전 마지막 헤드 ef7b815의 PR CI(Backend·Frontend·E2E, health 대기 단계 포함) 성공, main CI는 미확인([regression-log](regression-log.md) 3장) |
| RF-W02 | RF-02 | BE 모듈 경계 강제·Global 공통화 | global, member, broadcast, streaming, chat, comment | RF-W01 | 모든 모듈에 ArchUnit 공개 API·계층 규칙 적용. 공통화 후보(PageArgs·페이지 응답, ProblemDetail 팩토리, 낙관적 잠금 409, Lua 로더, 시작 실행기·Clock, SecurityFilterChain 순서 상수)마다 공통화 또는 유지 근거 기록([RF-D005](decisions.md#1-확정-결정)). MB-D053 ④ 결정과 그에 따른 IP 판정 처리. global `module.md` 공개 API 갱신. 영향 범위 테스트와 `:app:build` 통과 | #217 | 진행 중 |
| RF-W03 | RF-03 | Member·Broadcast 정합성·보안 정렬 | member, broadcast(+comment·chat 판정부) | RF-W02 | G-U03 결정과 적용(ExpectedMemberCheck 처리 포함). 회원 ACTIVE 재확인과 소유권 판정 기준 정리, 차이의 유지·변경 판정. 중복 READY 잔여 위험 판정. 결정의 원본 기록과 회귀 테스트 통과 | — | 대기 |
| RF-W04 | RF-04 | BE 성능·리소스 최적화 | broadcast, member, global 설정 | RF-W01, RF-W02 | 공개 방송 목록 정렬·인덱스·COUNT·OFFSET, 제목 검색, Hikari·Scheduler Pool, Redis refresh 왕복, 관리자 접두 검색, 대기 회원 정리 쿼리를 같은 조건에서 전후 측정. 정합성 정책 유지 회귀와 Scheduler Pool 동시 실행 안전성 검증([RF-D006](decisions.md#1-확정-결정)). 개선 또는 유지 결정과 근거를 regression-log에 기록 | — | 대기 |
| RF-W05 | RF-05 | FE 공통 계층·OpenAPI 타입 생성 | FE shared, 전체 feature, BE OpenAPI 스냅샷, CI | RF-W01(스냅샷 확정은 RF-W02 병합 뒤) | 응답 검증 helper·오류 코드 상수 통합. 공통 Loading·Error·Empty UI. feature 간 import 규칙과 테스트. 남은 polling hook(시청자 수, 채팅 접속자 수) 공통화 또는 유지 판정([RF-D008](decisions.md#1-확정-결정)). OpenAPI 계약 정합성 확인, REST 타입 생성과 CI 불일치 검증, 기존 장치 유지, 작업량·빌드 시간 기록([RF-D009](decisions.md#1-확정-결정)). 결정: RF-U01 | — | 대기 |
| RF-W06 | RF-06 | TanStack Query 도입·표준화 | FE broadcast, comment(+shared QueryClient) | RF-W05 | [FE-D198](../frontend/decisions.md#1-확정-결정) 대상 이전과 QueryClient 기본값(Retry 끔, FE-D007·FE-D011 준수). Query Key 소유권과 Mutation 뒤 캐시 무효화. 인증이 바뀌면 캐시 정리. 기존 stale 응답 폐기 동작 회귀. 중복 요청 수 전후 비교. REST 계약이 바뀌면 스냅샷·생성 타입 갱신. 결정: RF-U02 | — | 대기 |
| RF-W07 | RF-07 | Streaming 연결·리소스·장애 복구 | streaming BE·FE | RF-W02, RF-W05 | StudioPage 간헐 실패 원인 확정 또는 판정 기록. 트랙 리스너 해제와 StrictMode 재사용 정리. WHIP/WHEP 멱등 종료, MediaMTX Hook·대사 회귀 통과. e2e-media 통과. REST 계약이 바뀌면 스냅샷·생성 타입 갱신 | — | 대기 |
| RF-W08 | RF-08 | Chat·Comment 성능·상태 관리 | chat, comment BE·FE | RF-W04, RF-W06 | 채팅 SEND 경로(projection, 닉네임 조회) 개선 전후를 기존 부하 도구로 측정. 채팅 이력·댓글 목록 인덱스·페이징 측정 판정. 정합성 정책 유지 회귀([RF-D006](decisions.md#1-확정-결정)). 댓글 화면과 STOMP 실시간 상태 정합 검증. 중복 메시지 표시·리소스 누수 회귀 통과. REST 계약이 바뀌면 스냅샷·생성 타입 갱신 | — | 대기 |
| RF-W09 | RF-09 | 통합 회귀·문서 동기화·완료 판정 | 전체 | RF-W03, RF-W07, RF-W08 | 로그인 → 방송 생성 → 송출 → 시청 → 채팅·댓글 → 종료 통합 시나리오 통과. 핵심 동시성·장애 복구 회귀. 성능 전후 비교표. 정책·API·test-spec·PROGRESS·OpenAPI 스냅샷·생성 타입 정합. Donation·Recording 착수 차단 목록(CH-U14, BC-U06, CM-U12, streaming 공개 API) 확인과 RF 완료 판정 | — | 대기 |

## 2. 차단 요소

- RF-W05의 OpenAPI 스냅샷 확정은 RF-W02 병합 뒤에 한다(RF-W02의 오류 응답 공통화가 명세를 바꿈, [RF-D002](decisions.md#1-확정-결정)).
- Donation 구현 Issue는 RF-W09 뒤에 시작한다([DN-D001](../donation/decisions.md#1-확정-결정)).
