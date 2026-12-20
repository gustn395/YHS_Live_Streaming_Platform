# comment — PROGRESS

작업 상태(`CM-W##`)와 차단 요소만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 작업 상태

작업 ID 구성은 [CM-D004](decisions.md#1-확정-결정), Issue 구성은 [CM-D005](decisions.md#1-확정-결정)·[CM-D022](decisions.md#1-확정-결정)·[CM-D023](decisions.md#1-확정-결정)·[CM-D025](decisions.md#1-확정-결정)(문서 1·BE 6·FE 6, 합계 13개, 아래 기존 작업 CM-W01 제외)다.
"선행"은 그 Issue를 Merge하기 전에 main에 있어야 하는 작업이다. "원안"은 [source-plan.md](source-plan.md) 12장 표의 별칭이고, 완료 기준의 "원안 기준"은
그 표의 같은 별칭 행 완료 기준이다(둘을 합친 작업은 두 행 모두). 합격 기준은 [test-spec.md](test-spec.md)의 CM-T(FE 화면은
[FE comment test-spec](../frontend/comment/test-spec.md)의 FE-T)이고, 각 작업의 미결은 [decisions.md](decisions.md) 2장의 결정 시점을 따른다. Comment 독립
완료는 CM-W06·CM-W07·CM-FE-03·CM-FE-06이 끝난 시점이다([CM-D005](decisions.md#1-확정-결정), [CM-D025](decisions.md#1-확정-결정)).
네 작업이 모두 완료됐다(CM-FE-03은 병합 뒤 main FULL로 검증 충족 인정, [FE-D199](../frontend/comment/decisions.md#1-확정-결정). [RF-D013](../refactoring/decisions.md#1-확정-결정) 판정은 [refactoring regression-log](../refactoring/regression-log.md) 4장).

### Backend·문서

| ID | 별칭 | 원안 | 작업 | 선행 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| CM-W00 | CM-DOC-01 | — | 초기 기획·설계 문서 구성 | Member·Broadcast 계약 확인 | 원문 보관·정정표·대조표([CM-D001](decisions.md#1-확정-결정)), CM-D001~D007·CM-U01~U13, CM-01~CM-07·CMT-01~17·10장·12장 원안 완료 기준 전부 CM-T·FE-T 추적, 9개 계획, FE 최소 문서([FE-D139](../frontend/decisions.md#1-확정-결정)), 정합성 검증 | #150 | 완료(PR #151) |
| CM-W02 | CM-BE-01 | CM-BE-01 | 모듈 기반·도메인·DB | CM-W00 | 원안 기준 + Gradle 의존(comment → global·member·broadcast), Flyway 파일 이름(`V<yyyymmdd>_<순번>__comment_…`), 다른 모듈 FK·Entity 연관 없음([CM-D001](decisions.md#1-확정-결정)). 결정: [CM-D008](decisions.md#1-확정-결정)·[CM-D009](decisions.md#1-확정-결정) | #175 | 완료(PR #177) |
| CM-W03 | CM-BE-02 | CM-BE-02 | 댓글 작성 API | CM-W02 | 원안 기준 + OpenAPI 보안 요구사항 보정, 삭제된 방송 작성 차단은 상태 직접 확인([CM-D006](decisions.md#1-확정-결정)). 결정: [CM-D010](decisions.md#1-확정-결정)~[CM-D013](decisions.md#1-확정-결정) | #178 | 완료(PR #181) |
| CM-W04 | CM-BE-03 | CM-BE-03 | 공개 댓글 목록·페이지 | CM-W02 | 원안 기준 + 공개 경로 등록(목록 조회, 등록 범위는 이 Issue에서 정함), 삭제된 방송 공개 조회 차단([CM-D006](decisions.md#1-확정-결정)). 결정: [CM-D014](decisions.md#1-확정-결정)~[CM-D016](decisions.md#1-확정-결정) | #182 | 완료(PR #185) |
| CM-W05 | CM-BE-04 | CM-BE-04, CM-BE-05 | 댓글 수정·삭제 API | CM-W03 | 원안 CM-BE-04·CM-BE-05 두 행 기준 전부(작성자 권한, 방송·댓글 관계, 본문 검증, 수정 시각, 삭제 댓글 수정 차단, 낙관적 잠금 충돌, 논리 삭제, 중복 삭제, Swagger). 원안 CM-BE-05의 공개 목록 제외는 API 통합 검증을 CM-W06이 맡는다(CM-T011). 충돌은 응답 변환까지, 방송 삭제·회원 상태 변경과의 경쟁은 서비스 수준까지 맡는다(실제 경쟁은 CM-W06). 결정: [CM-D017](decisions.md#1-확정-결정)~[CM-D020](decisions.md#1-확정-결정) | #188 | 완료(PR #190) |
| CM-W06 | CM-BE-05 | CM-BE-06, CM-BE-07 | 통합·동시성·보안 검증 | CM-W02~CM-W05 | 원안 CM-BE-06·CM-BE-07 두 행 기준 전부 + 삭제된 댓글의 공개 목록 제외 API 통합 검증(원안 CM-BE-05 몫, CM-W04·CM-W05 뒤, CM-T011). 원안의 "이벤트 연계"는 이벤트를 소비하지 않는 상태의 차단·데이터 보존 검증으로 대신한다([CM-D006](decisions.md#1-확정-결정), CM-T023). 작성·목록 조회와 방송 삭제의 경쟁·이후 공개 조회 차단([CM-D010](decisions.md#1-확정-결정)·[CM-D016](decisions.md#1-확정-결정), CM-T024), 작성과 회원 탈퇴·정지의 경쟁([CM-D011](decisions.md#1-확정-결정), CM-T035), 수정·삭제와 방송 삭제·회원 탈퇴·정지의 경쟁([CM-D019](decisions.md#1-확정-결정)·[CM-D020](decisions.md#1-확정-결정), CM-T024·CM-T036), 같은 댓글의 수정·수정, 수정·삭제, 삭제·삭제 경쟁([CM-D017](decisions.md#1-확정-결정)·[CM-D018](decisions.md#1-확정-결정), CM-T017과 CM-T025의 공동 근거)을 실제 트랜잭션으로 검증한다. 공개 목록의 성능 검증 범위는 넓히지 않는다([CM-D021](decisions.md#1-확정-결정)). 실제 Access 쿠키로 작성에 성공하는 경로도 확인한다(CM-T026, CM-W03은 인증 객체를 주입해 검증). 검증 방식: [CM-D026](decisions.md#1-확정-결정) | #206 | 완료(PR #208) |
| CM-W07 | CM-BE-06 | — | 댓글 작성의 예상 회원 일치 검증 | CM-W03, CM-FE-06([CM-D025](decisions.md#1-확정-결정) (3)) | CM-T037·CM-T038, Swagger 반영, 수정·삭제 API의 기존 테스트 유지. 병합 전에 최신 main(CM-FE-06 포함)을 반영한 브랜치에서 CI와 댓글 작성 E2E(E2E-21) 통과. 결정: [CM-D024](decisions.md#1-확정-결정)·[CM-D025](decisions.md#1-확정-결정) | #200 | 완료(PR #203) |

기존 작업(broadcast 계획에서 넘어온 행, [broadcast PROGRESS](../broadcast/PROGRESS.md), [CM-D004](decisions.md#1-확정-결정)):

| ID | 작업 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- |
| CM-W01 | 방송 연계: 삭제 방송의 공개 접근 처리, 방송 상세의 댓글 영역 | BroadcastDeletedEvent·공개 상태 조회로 처리하고 댓글 데이터 보존은 comment 정책으로 정함([broadcast 원문](../broadcast/source-plan.md) B-05), 상세 댓글 영역 연결([BC-D013](../broadcast/decisions.md#1-확정-결정)) | — | 대체(→CM-W03·CM-W04·CM-W06·CM-FE-01) |

### Frontend (React)

React 작업은 착수 때 frontend [PROGRESS](../frontend/PROGRESS.md)에 `FE-W##`을 받는다([FE-D091](../frontend/decisions.md#1-확정-결정) (2)). 상태 원본은
[FE comment PROGRESS](../frontend/comment/PROGRESS.md)이고(CM-FE-04는 [FE 공통 PROGRESS](../frontend/PROGRESS.md#1-작업-상태)([CM-D022](decisions.md#1-확정-결정)), CM-FE-05는 [FE chat PROGRESS](../frontend/chat/PROGRESS.md#1-작업-상태)([CM-D023](decisions.md#1-확정-결정))), 이 표는 계획(선행·완료 기준)과 FE-W 링크만 둔다. FE 문서 위치는 [FE-D139](../frontend/decisions.md#1-확정-결정).

| 별칭 | 원안 | 작업 | 선행 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- | --- | --- |
| CM-FE-01 | CM-FE-01 | 댓글 API 연동·공개 목록 UI | CM-W04 | 원안 기준. 방송 상세 댓글 영역 연결([BC-D013](../broadcast/decisions.md#1-확정-결정), CM-W01 대체 몫), 댓글 표시 영역 격리([CM-D008](decisions.md#1-확정-결정) (7)). 댓글·채팅 공존 확인(한 화면에서 서로의 동작을 방해하지 않는지, Chat 통합 E2E인 CH-FE-05와 다르다). 결정: [FE-D176](../frontend/comment/decisions.md#1-확정-결정)~[FE-D180](../frontend/comment/decisions.md#1-확정-결정), [FE-D181](../frontend/decisions.md#1-확정-결정) | #191 | 완료(PR #192, [FE-W29](../frontend/comment/PROGRESS.md#1-작업-상태)) |
| CM-FE-02 | CM-FE-02 | 작성·수정·삭제 UI·권한 처리 | CM-FE-01, CM-W03, CM-W05 | 원안 기준 + 서버와 같은 본문 정규화·길이 계산([CM-D008](decisions.md#1-확정-결정) (6)), 댓글 표시 영역 격리([CM-D008](decisions.md#1-확정-결정) (7)). 결정: [FE-D182](../frontend/comment/decisions.md#1-확정-결정)~[FE-D187](../frontend/comment/decisions.md#1-확정-결정), [FE-D188](../frontend/decisions.md#1-확정-결정) | #195 | 완료(PR #196, [FE-W31](../frontend/comment/PROGRESS.md#1-작업-상태)) |
| CM-FE-03 | CM-FE-03 | Comment 독립 E2E·방송 상세 통합 검증 | CM-FE-01, CM-FE-02 | 원안 기준. 단 원안의 Chat UI 통합 검증 중 댓글·채팅 공존 확인은 두 화면이 모두 있는 첫 작업인 CM-FE-01이 맡는다([FE-D180](../frontend/comment/decisions.md#1-확정-결정)). 선행에서 BE 통합 검증(CM-W06)을 뺀다([CM-D005](decisions.md#1-확정-결정) (2)). 독립 완료 조건의 하나다([CM-D025](decisions.md#1-확정-결정) (2)). 결정: [FE-D195](../frontend/comment/decisions.md#1-확정-결정)·[FE-D196](../frontend/comment/decisions.md#1-확정-결정) | #210 | 완료(PR #212, 검증 예외 [FE-D199](../frontend/comment/decisions.md#1-확정-결정), [FE-W35](../frontend/comment/PROGRESS.md#1-작업-상태)) |
| CM-FE-04 | — | AuthProvider 재시도 테스트 간헐 실패 수정([CM-D022](decisions.md#1-확정-결정)) | 없음 | 수정 후 해당 테스트 3,000회씩 4회 반복에서 실패 0건, 중복 재시도 방지 검증 유지, 전체 Vitest·ESLint·타입 검사 통과, 제품 코드(`AuthProvider.tsx`) 변경 없음, 결과를 [FE 공통 regression-log](../frontend/regression-log.md)에 기록. Comment 독립 완료 조건이 아니다 | #193 | 완료(PR #194, [FE-W30](../frontend/PROGRESS.md#1-작업-상태)) |
| CM-FE-05 | — | 방송 상세 채팅 테스트 간헐 실패 수정([CM-D023](decisions.md#1-확정-결정)) | 없음 | 수정한 테스트 두 건을 각각 1,000회 반복해 실패 0건, 기존 검증(이전 방송의 늦은 확인 응답으로 연결하지 않음, 방송 없음이면 채팅·시청 연결과 조회를 끝냄) 유지, 전체 Vitest·ESLint·타입 검사 통과, 제품 코드 변경 없음, 결과를 [FE chat regression-log](../frontend/chat/regression-log.md)에 기록. Comment 독립 완료 조건이 아니다 | #198 | 완료(PR #202, [FE-W32](../frontend/chat/PROGRESS.md#1-작업-상태)) |
| CM-FE-06 | — | 댓글 작성의 예상 회원 전송과 불일치 처리 | CM-FE-02 | 계약은 CM-W07의 기록([CM-D024](decisions.md#1-확정-결정))을 따르고 CM-W07의 구현·병합은 기다리지 않음. 작성 요청에만 `expectedMemberId` 전송, 409 `MEMBER_EXPECTED_MEMBER_MISMATCH`를 결과 불명·`COMMENT_CHANGE_CONFLICT`와 구분, 자동 재요청 없음. 병합 전에 기존 Backend가 이 필드를 무시하고 정상 저장하는지 실제 Backend로 검증([CM-D025](decisions.md#1-확정-결정) (4)). 409 뒤의 화면 처리는 이 Issue에서 정함 | #201 | 완료(PR #204, [FE-W33](../frontend/comment/PROGRESS.md#1-작업-상태)) |

## 2. 차단 요소

- 없음.
