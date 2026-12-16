# chat — PROGRESS

작업 상태(`CH-W##`)와 차단 요소만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 작업 상태

작업 ID 구성은 [CH-D003](decisions.md#1-확정-결정), Issue 구성은 [CH-D004](decisions.md#1-확정-결정)·[CH-D033](decisions.md#1-확정-결정)·[CH-D056](decisions.md#1-확정-결정)·[CH-D061](decisions.md#1-확정-결정)(문서 1·BE 15·FE 8, 합계 24개, 아래 기존 작업 CH-W01 제외),
경계 보정은 [CH-D005](decisions.md#1-확정-결정)다. "선행"은 그 Issue를 Merge하기 전에 main에 있어야 하는 작업이다. "원안"은
[source-plan.md](source-plan.md) "구현 우선순위 및 순서" 표의 별칭이고, 완료 기준의 "원안 기준"은 그 표의 같은 별칭 행 완료 기준이다. 합격 기준은
[test-spec.md](test-spec.md)의 CH-T(FE 화면은 [FE chat test-spec](../frontend/chat/test-spec.md)의 FE-T)이고, 각 작업의 미결은 [decisions.md](decisions.md) 2장의
결정 시점을 따른다. Chat 독립 완료는 CH-W12·CH-W15·CH-W16과 CH-FE-05가 모두 끝난 시점이다([CH-D061](decisions.md#1-확정-결정)).

### Backend·문서

| ID | 별칭 | 원안 | 작업 | 선행 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| CH-W00 | — | CH-W00 | 초기 기획·설계 문서 구성 | Member·Broadcast·Streaming 계약 확인 | 원문 보관·정정표·대조표([CH-D001](decisions.md#1-확정-결정)), CH-D001~D005·CH-U01~U19, C-01~C-12·CHAT-01~22·10장 완료 기준 전부 CH-T·FE-T 추적, 19개 계획, FE 최소 문서([FE-D137](../frontend/decisions.md#1-확정-결정)), 정합성 검증 | #136 | 완료(PR #138) |
| CH-W02 | CH-BE-01 | CH-BE-01 | 도메인·DB 기반 | CH-W00 | 원안 기준. 확정 규칙 [CH-D006](decisions.md#1-확정-결정)~[CH-D010](decisions.md#1-확정-결정)(입력·멱등·저장 순서·닉네임·스키마 범위), 합격 기준 CH-T001·CH-T037·CH-T046, CH-T016의 저장소 몫 | #139 | 완료(PR #141) |
| CH-W03 | CH-BE-02 | CH-BE-02 | 기록 조회 REST·커서 페이지네이션 | CH-W02 | 원안 기준. 커서는 messageId 기준([CH-D008](decisions.md#1-확정-결정))이고 누락 복구 조회(CH-W09)로 넓힐 수 있게 둔다. 확정 규칙 [CH-D011](decisions.md#1-확정-결정)~[CH-D014](decisions.md#1-확정-결정)(상태별 응답·커서·만료 기준·닉네임), 합격 기준 CH-T002·CH-T003·CH-T005·CH-T047·CH-T048, CH-T004·CH-T035의 조회 몫 | #146 | 완료(PR #148) |
| CH-W04 | CH-BE-03 | CH-BE-03 | WebSocket/STOMP 기반·인증·인가 | CH-W00, Member(구현됨) | 원안 기준. "CONNECT 인증"은 핸드셰이크 쿠키 인증으로 바꿔 읽는다([CH-D015](decisions.md#1-확정-결정), [source-plan.md](source-plan.md) 정정표 1). 연결 중 재검증 [CH-D016](decisions.md#1-확정-결정), Destination 인가는 인가 계층까지(SEND 처리기는 CH-W05) [CH-D017](decisions.md#1-확정-결정), Topic 봉투 형식은 계약만 [CH-D018](decisions.md#1-확정-결정). 실제 Access 쿠키 연결로 인증·구독·전송 확인(STOMP 연결 POC 몫, [CH-D005](decisions.md#1-확정-결정) (2)), 실기기 Caddy의 기존 접속 경로에 `/ws/chat`만 라우팅 추가(Chat 전용 인프라 없음, [CH-D005](decisions.md#1-확정-결정) (3)·[CH-D019](decisions.md#1-확정-결정)), [stomp-protocol.md](stomp-protocol.md) 1장·2.2·3.1·4·5장 작성. 결정: CH-U03·CH-U16·CH-U17(Caddy)·CH-U02(구독) 확정 | #149 | 완료(PR #152) |
| CH-W05 | CH-BE-04 | CH-BE-04 | 메시지 작성·저장·실시간 전파 | CH-W02, CH-W04, Broadcast(구현됨) | 원안 기준 + READY·INTERRUPTED·ENDED 전송 차단(CHAT-09~11, [CH-D005](decisions.md#1-확정-결정) (1)). 방송별 저장 잠금의 대기 시간 한도(`lock_timeout`)와 초과 때 처리를 정한다(CH-BE-01 ④ 설계 세부, [module.md](module.md) 2장). 저장 유스케이스는 "잠금 → 멱등 조회 → 판정 → 저장" 순서를 따르고, 다른 방송 같은 멱등 키의 UNIQUE 위반을 충돌 오류·롤백으로 처리한다(CH-T016). CH-BE-03(#149) 보안 리뷰 이월: SEND 인가는 방송 ID 형식만 보므로 SEND 처리기에서 방송 존재와 회원의 채팅 권한을 검증하고, Simple Broker의 `selector` 헤더 지원은 켜지 않는다. 확정 규칙 [CH-D020](decisions.md#1-확정-결정)~[CH-D024](decisions.md#1-확정-결정)(상태 판정·잠금 대기 한도·개인 오류·전송 요청 처리·전파 실패), 합격 기준 CH-T013~CH-T017·CH-T019·CH-T022·CH-T032·CH-T049, CH-T004·CH-T007~CH-T009·CH-T012·CH-T018·CH-T036의 CH-W05 몫. 결정: CH-U04 확정 | #153 | 완료(PR #155) |
| CH-W06 | CH-BE-05 | CH-BE-05 | Redis 전송 제한·도배 방지 | CH-W05 | 원안 기준. 확정 규칙 [CH-D025](decisions.md#1-확정-결정)~[CH-D027](decisions.md#1-확정-결정)(방식·키·설정, 검사 위치·차감, 초과·확인 불가 응답), 합격 기준 CH-T020의 CH-W06 몫(최종 CH-W12). 결정: CH-U08 확정 | #157 | 완료(PR #159) |
| CH-W07 | CH-BE-06 | CH-BE-06 | 방송 상태 이벤트 연동 | CH-W04, CH-W05 | 원안 기준 중 이벤트 소비·상태 알림 전파·이벤트 지연·누락·상태 전환 경쟁 검증(상태별 전송 차단 구현은 CH-W05, [CH-D005](decisions.md#1-확정-결정) (1)). CH-W01의 방송 연계 몫([BC-D015](../broadcast/decisions.md#1-확정-결정)·[BC-U06](../broadcast/decisions.md#2-미결)) 포함. 확정 규칙 [CH-D028](decisions.md#1-확정-결정)~[CH-D032](decisions.md#1-확정-결정)(알림 형식·순서·삭제 알림·메시지 정리·유실), 합격 기준 CH-T021, CH-T018·CH-T022의 CH-W07 몫. 결정: CH-U19·CH-U02 확정, CH-U18 Backend 몫 확정 | #161 | 완료(PR #163) |
| CH-W08 | CH-BE-07 | CH-BE-07 | 메시지 삭제·관리 권한 | CH-W03, CH-W04, CH-W05 | 원안 기준. 확정 규칙 [CH-D034](decisions.md#1-확정-결정)~[CH-D039](decisions.md#1-확정-결정)(반복·동시 삭제, 대상·판정 순서, 유형 범위, 알림 발행·실패, 순서 역전·재표시 방지, 삭제자 미기록), 합격 기준 CH-T023·CH-T024, CH-T003·CH-T004·CH-T035의 이 작업 몫. 결정: CH-U10 확정 | #164 | 완료(PR #165) |
| CH-W09 | CH-BE-08 | CH-BE-08 | 재연결·누락 복구 계약 | CH-W03, CH-W04, CH-W05, CH-W07, CH-W08 | 원안 기준. 저장 순서 결정([CH-D008](decisions.md#1-확정-결정), DB 커밋 순서만 보장)을 복구 계약에 반영하고 전파 역전·실패의 누락을 다룬다([CH-D002](decisions.md#1-확정-결정) (2)). 확정 규칙 [CH-D040](decisions.md#1-확정-결정)~[CH-D043](decisions.md#1-확정-결정)(`after` 조회, 구독 등록 확인, 복구·삭제 보정, 범위와 한계), 합격 기준 CH-T025, CH-T026·CH-T035·CH-T036의 이 작업 몫. 결정: CH-U09 확정 | #167 | 완료(PR #169) |
| CH-W10 | CH-BE-09 | CH-BE-09 | Redis 채팅 접속 상태·접속자 수 | CH-W04, CH-W07 | 원안 기준. 확정 규칙 [CH-D044](decisions.md#1-확정-결정)~[CH-D049](decisions.md#1-확정-결정)(집계 단위, 접속 기록과 만료, 갱신 실행과 heartbeat, 조회 계약과 방송 삭제, 장애 격리, 조회 캐시), 합격 기준 CH-T027, CH-T035·CH-T036의 이 작업 몫. 결정: CH-U11 확정 | #171 | 완료(PR #173) |
| CH-W11 | CH-BE-10 | CH-BE-10 | 30일 보관·만료 삭제 작업 | CH-W02, CH-W03, CH-W08 | 원안 기준. 만료 판정은 기록 조회와 같은 기준·설정이다: `chat.retention.period`, 기준 시각 = 현재 시각 − 보관기간을 뺀 뒤 마이크로초로 자른 값, `created_at`이 기준 시각 이하이면 만료([CH-D013](decisions.md#1-확정-결정), CH-BE-02 ④ 설계 세부, [module.md](module.md) 2장). 확정 규칙 [CH-D050](decisions.md#1-확정-결정)~[CH-D053](decisions.md#1-확정-결정)(실행 시각·중복 방지, 처리 단위·기준 시각, 재시도, 논리 삭제와의 경쟁), 합격 기준 CH-T028·CH-T029, CH-T003의 이 작업 몫. 결정: CH-U13 확정 | #176 | 완료(PR #179) |
| CH-W12 | CH-BE-11 | CH-BE-11 | 통합·동시성·보안·부하 검증 | CH-W02~CH-W11, CH-W14 | 원안 기준. 조회 캐시 한도 재검토(발행 처리량·지연 시간과 집계·메시지 전달 정합성, [CH-D049](decisions.md#1-확정-결정) (6), CH-T034). 확정 규칙 [CH-D057](decisions.md#1-확정-결정)~[CH-D059](decisions.md#1-확정-결정)(부하 크기, 판정 기준, 도구·환경), 조회 캐시 재검토 결과 [CH-D060](decisions.md#1-확정-결정), 합격 기준 CH-T033·CH-T034·CH-T037·CH-T038과 CH-T004·CH-T011·CH-T016·CH-T020·CH-T022·CH-T035·CH-T036·CH-T046·CH-T050·CH-T051의 최종 몫. 결정: CH-U15 확정 | #186 | 진행 중(검증·기록 완료, Merge 전) |
| CH-W13 | CH-BE-12 | CH-BE-12 | Donation 완료 이벤트·후원 알림(후속 연동) | CH-W05, CH-W11, Donation `DonationCompletedEvent` 계약 | 원안 기준. 후원 전용 스키마는 Flyway로 추가([CH-D002](decisions.md#1-확정-결정) (4)). 결정: CH-U14 | — | 대기(차단) |
| CH-W14 | CH-BE-13 | — | WebSocket 구독·연결 제한([CH-D056](decisions.md#1-확정-결정)) | CH-W04, CH-W09, CH-W10, Member(IP 판정 구현됨) | 연결당 누적 구독 제한 [CH-D054](decisions.md#1-확정-결정), IP별 동시 연결 제한 [CH-D055](decisions.md#1-확정-결정), member 공개 계약 [MB-D053](../member/decisions.md#1-확정-결정). 합격 기준 CH-T050·CH-T051·MB-T144, 기존 연결·구독·전송·집계 회귀 없음, 보안 리뷰. 결정: CH-U20 확정 | #180 | 완료(PR #183) |
| CH-W15 | CH-BE-14 | — | outbound 과부하 보호와 복구 검증([CH-D061](decisions.md#1-확정-결정)) | CH-W12 | 처리가 밀려도 outbound 대기열이 정한 상한 안에 머물고 힙 고갈로 이어지지 않는다. 넘쳤을 때의 처리와 과부하가 끝난 뒤의 복구(연결·전송·저장된 메시지의 누락 조회)를 검증한다. 변경 영향에 따른 부하 재측정: 기준 부하와 과부하(캐시 비교 제외, 부하 크기와 반복 횟수는 ④에서 정함). 합격 기준 CH-T052. 결정: CH-U21 | — | 대기(우선) |
| CH-W16 | CH-BE-15 | — | 접속자 수 집계 정합성과 최종 부하 회귀 검증([CH-D061](decisions.md#1-확정-결정)) | CH-W12, CH-W15 | 구독 등록·해제가 경쟁한 뒤에도 집계가 실제 등록과 같고, 메시지 전달 대상에 회귀가 없다. 변경 영향에 따른 부하 재측정: 최종 코드로 기준 부하 회귀와 CH-W15 과부하 보호 유지 확인(캐시 비교 제외). 합격 기준 CH-T053. 결정: CH-U22 | — | 대기 |

기존 작업(broadcast 계획에서 넘어온 행, [broadcast PROGRESS](../broadcast/PROGRESS.md), [CH-D003](decisions.md#1-확정-결정)):

| ID | 작업 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- |
| CH-W01 | 방송 연계: 중단 중 채팅 일시 정지·종료, 방송 상세의 채팅 영역 | broadcast 이벤트 소비만으로 충분한지 검토하고 필요하면 공개 상태 조회를 씀([BC-D015](../broadcast/decisions.md#1-확정-결정)), 이벤트 유실 허용 범위 재검토([BC-U06](../broadcast/decisions.md#2-미결)), 상세 채팅 영역 연결([BC-D013](../broadcast/decisions.md#1-확정-결정)) | — | 대체(→CH-W07·CH-FE-02·CH-FE-04) |

### Frontend (React)

React 작업은 착수 때 frontend [PROGRESS](../frontend/PROGRESS.md)에 `FE-W##`을 받는다([FE-D091](../frontend/decisions.md#1-확정-결정) (2)). 상태 원본은
[FE chat PROGRESS](../frontend/chat/PROGRESS.md)이고(CH-FE-07만 [FE streaming PROGRESS](../frontend/streaming/PROGRESS.md), [CH-D033](decisions.md#1-확정-결정)), 이 표는 계획(선행·완료 기준)과 FE-W 링크만 둔다. FE 문서 위치는 [FE-D137](../frontend/decisions.md#1-확정-결정).

| 별칭 | 원안 | 작업 | 선행 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- | --- | --- |
| CH-FE-01 | CH-FE-01 | 채팅 REST·WebSocket/STOMP 기반 | CH-W03, CH-W04 | 원안 기준 + Vite 개발 프록시 WebSocket 연결([CH-D005](decisions.md#1-확정-결정) (3)). 메시지 타입은 Topic 봉투 형식([CH-D018](decisions.md#1-확정-결정))과 [stomp-protocol.md](stomp-protocol.md) 3.1절. 확정 규칙: CSRF 토큰 획득 [FE-D140](../frontend/decisions.md#1-확정-결정), 라이브러리·연결 수명·재연결·형식 오류·Vite 프록시·검증 [FE-D141](../frontend/chat/decisions.md#1-확정-결정)~[FE-D146](../frontend/chat/decisions.md#1-확정-결정), 합격 기준 FE-T104(CH-T039). CH-BE-03에서 넘어온 호스트 Caddy 방식·다른 기기 실측은 CH-FE-05로 다시 넘김([CH-D019](decisions.md#1-확정-결정) (2)). 결정: CH-U17(Vite) 확정 | #154 | 완료(PR #156, [FE-W23](../frontend/chat/PROGRESS.md#1-작업-상태)) |
| CH-FE-02 | CH-FE-02 | 실시간 채팅 UI·이전 기록 | CH-FE-01, CH-W05 | 원안 기준. 방송 상세 채팅 영역 연결([BC-D013](../broadcast/decisions.md#1-확정-결정), CH-W01 대체 몫). 확정 규칙 [FE-D147](../frontend/chat/decisions.md#1-확정-결정)~[FE-D153](../frontend/chat/decisions.md#1-확정-결정), 합격 기준 FE-T105(CH-T040) | #158 | 완료(PR #160, [FE-W24](../frontend/chat/PROGRESS.md#1-작업-상태)) |
| CH-FE-03 | CH-FE-03 | 메시지 작성·삭제·오류 처리 | CH-FE-02, CH-W06, CH-W08 | 원안 기준 + 삭제된 메시지 재표시 방지와 삭제 ID 보관·초기화 세부 결정([CH-D038](decisions.md#1-확정-결정)). 확정 규칙 [FE-D155](../frontend/chat/decisions.md#1-확정-결정)~[FE-D161](../frontend/chat/decisions.md#1-확정-결정), 합격 기준 FE-T106(CH-T041) | #168 | 완료(PR #170, [FE-W26](../frontend/chat/PROGRESS.md#1-작업-상태)) |
| CH-FE-04 | CH-FE-04 | 방송 상태 연동·자동 재연결·누락 복구 | CH-FE-01~CH-FE-03, CH-W07, CH-W09 | 원안 기준. CH-W01 대체 몫(중단 중 채팅 정지). 복구는 [CH-D041](decisions.md#1-확정-결정)~[CH-D043](decisions.md#1-확정-결정) 계약을 따른다. 확정 규칙 [FE-D162](../frontend/chat/decisions.md#1-확정-결정)~[FE-D169](../frontend/chat/decisions.md#1-확정-결정)(CH-U18 FE 몫 포함), 합격 기준 FE-T107(CH-T042). 실제 heartbeat 협상·단절 감지 확인은 CH-FE-08이 맡는다([FE-D175](../frontend/chat/decisions.md#1-확정-결정)) | #172 | 완료(PR #174, [FE-W27](../frontend/chat/PROGRESS.md#1-작업-상태)) |
| CH-FE-05 | CH-FE-05 | Chat 통합 E2E | CH-FE-01~CH-FE-04, CH-FE-08, CH-W10~CH-W12, CH-W15, CH-W16 | 원안 기준에서 접속자 수 표시 구현을 뺀 것(→ CH-FE-08, [CH-D056](decisions.md#1-확정-결정) (2)). 호스트 Caddy 방식과 다른 기기에서 `/ws/chat` Upgrade·STOMP CONNECT 실측(CH-BE-03 → CH-FE-01 → 이 작업, [CH-D019](decisions.md#1-확정-결정) (2), CH-T012). CH-W12·CH-W15·CH-W16과 함께 끝나면 Chat 독립 완료([CH-D061](decisions.md#1-확정-결정)) | — | 대기 |
| CH-FE-06 | CH-FE-06 | 후원 메시지 UI(후속 연동) | CH-FE-02, CH-W13 | 원안 기준 | — | 대기(차단) |
| CH-FE-07 | — | StudioPage 종료 테스트 간헐 실패의 원인 확정·안정화([CH-D033](decisions.md#1-확정-결정)) | 없음 | 실패를 재현해 원인 확정(재현하지 못하면 원인 미확정으로 기록하고 [FE-D154](../frontend/streaming/decisions.md#1-확정-결정) (5)의 예방적 수정), 같은 파일 재연결 테스트의 날짜 의존 결함(`/2999/`) 수정, 같은 패턴 테스트별 수정·제외 판정, `StudioPage.test.tsx` 단독 20회 연속·전체 Vitest 3회 연속·lint·typecheck 통과, 원인과 실행 결과를 [FE streaming regression-log](../frontend/streaming/regression-log.md)에 기록, Merge 뒤 main Frontend CI 통과. 판정·수정 원칙 [FE-D154](../frontend/streaming/decisions.md#1-확정-결정), 합격 기준 FE-T101 | #162 | 완료(PR #166, [FE-W25](../frontend/streaming/PROGRESS.md#1-작업-상태)) |
| CH-FE-08 | — | 채팅 접속자 수 표시, 연결 제한·heartbeat 대응([CH-D056](decisions.md#1-확정-결정)) | CH-FE-04, CH-W10, 연결 제한 대응은 CH-W14 | 원안 CH-FE-05의 접속자 수 표시와 시청자 수 구분(FE-T108, CH-T043), 제한 초과 때의 재연결·안내([CH-D054](decisions.md#1-확정-결정)·[CH-D055](decisions.md#1-확정-결정)), 실제 heartbeat 협상·단절 감지 확인([FE-D168](../frontend/chat/decisions.md#1-확정-결정)의 미실행 후속). 확정 규칙 [FE-D170](../frontend/chat/decisions.md#1-확정-결정)~[FE-D175](../frontend/chat/decisions.md#1-확정-결정), 합격 기준 FE-T108(CH-T043) | #184 | 진행 중([FE-W28](../frontend/chat/PROGRESS.md#1-작업-상태)) |

## 2. 차단 요소

- CH-W13(CH-BE-12)·CH-FE-06: Donation의 `DonationCompletedEvent` 공개 계약이 없다(Donation 미구현, [CH-D004](decisions.md#1-확정-결정)).
