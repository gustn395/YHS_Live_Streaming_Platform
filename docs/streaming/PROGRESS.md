# streaming — PROGRESS

작업 상태(`ST-W##`)와 차단 요소만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 작업 상태

구성 근거는 [ST-D004](decisions.md#1-확정-결정)다. "선행"은 그 Issue를 Merge하기 전에 main에 있어야 하는 작업이다. API 계약(Spec)이 정해지면
Mock으로 먼저 개발을 시작할 수 있다. 합격 기준은 [test-spec.md](test-spec.md)의 ST-T(FE 화면은 [FE streaming test-spec](../frontend/streaming/test-spec.md)의 FE-T)다.
"원안"은 [source-plan.md](source-plan.md) 12장 표의 별칭이다. 각 작업의 미결은 [decisions.md](decisions.md) 2장의 결정 시점을 따른다.

### Backend·문서

| ID | 별칭 | 원안 | 작업 | 선행 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| ST-W00 | ST-DOC-01 | — | 초기 문서 구성·요구사항 추적·BE·FE 구현 계획 | — | 원문 보관·정정표([ST-D001](decisions.md#1-확정-결정)), ST-D001~D004·ST-U01~U13, S-01~12·STR-01~20 전부 ST-T·FE-T 추적, FE 문서 구성, 정합성 검증 | #97 | 완료(#98) |
| ST-W06 | ST-BE-01 | ST-BE-01 + ST-FE-01 | MediaMTX 인프라·남은 기술 POC | ST-W00, Phase 0 [POC](../testing/poc-mediamtx-webrtc.md)(완료 기록) | `infrastructure/`에 버전 고정 Compose·Caddy HTTPS·MediaMTX 설정(ICE 주소·UDP 포트·Control API 내부 전용), 기존 POC 페이지로 모바일 카메라·마이크 송출, 같은 LAN의 PC↔모바일 다른 기기 시청, Control API 허용 접근 성공·LAN 차단 실측, 옛 송출 세션 경로 점유 시간 측정(정상 종료·브라우저 강제 종료·네트워크 단절), TURN 필요 판단 기준 기록(외부망 실측은 ST-FE-07, [ST-D005](decisions.md#1-확정-결정)), [media-protocol.md](media-protocol.md) 작성. 결정: [ST-D005](decisions.md#1-확정-결정)~[ST-D010](decisions.md#1-확정-결정) | #99 | 완료(#101) |
| ST-W07 | ST-BE-02 | ST-BE-02 | 송출 세션 도메인·영속성 | ST-W00 | Entity·상태 Enum·상태 전이, Flyway(`V<yyyymmdd>_<순번>`), JPA Repository, 방송당 유효 세션 1개 DB 제약과 동시 생성 검증(실제 PostgreSQL), 자격증명 해시 저장 구조·해시 기반 조회(생성·해시 변환은 ST-W09). 결정: [ST-D011](decisions.md#1-확정-결정)~[ST-D014](decisions.md#1-확정-결정) | #100 | 완료(#102) |
| ST-W08 | ST-BE-03 | ST-BE-03 | MediaMTX Client·broadcast 계약 연동·대사 포트 구현 | ST-W06, ST-W07 | Control API WebRTC 세션 조회 Client(Timeout·재시도 없음, [ST-D016](decisions.md#1-확정-결정)), 장애·Timeout을 결과로 구분, broadcast 공개 계약(`broadcast.app.api`)만 사용, `ActiveStreamLookup` 구현(세션 단위 판정, [ST-D015](decisions.md#1-확정-결정))으로 broadcast 기동 LIVE 대사([BC-D063](../broadcast/decisions.md#1-확정-결정))가 실제로 동작, 필수 어댑터 누락 방지([ST-D017](decisions.md#1-확정-결정)). 연결 종료(kick) Client는 ST-W13, `streamPathId` 계약 필드는 ST-W09로 이관([ST-D018](decisions.md#1-확정-결정)). 결정: [ST-D015](decisions.md#1-확정-결정)~[ST-D018](decisions.md#1-확정-결정) | #103 | 완료(#104) |
| ST-W09 | ST-BE-04 | ST-BE-04 | 송출 준비·Publish 인증 | ST-W07, ST-W08 | `POST /api/v1/broadcasts/{id}/start`·Spec, 송출 허용 조회([BC-D055](../broadcast/decisions.md#1-확정-결정))·상태 조회 재사용(READY만 진행, [module.md](module.md) 1.2), 송출 세션 생성, 자격증명 발급·검증·만료·폐기, 새 Publish마다 송출 허용 재확인(MediaMTX 외부 HTTP 인증, [BC-D011](../broadcast/decisions.md#1-확정-결정)), 타인·중복 Publish 거부, 비밀값 로그 금지, broadcast 조회 계약 `streamPathId` 필드·경로 조회 추가([BC-D073](../broadcast/decisions.md#1-확정-결정)), MediaMTX http 인증 전환·인증 경로(publish·read·api)·smoke 전환. 결정: [ST-D019](decisions.md#1-확정-결정)~[ST-D024](decisions.md#1-확정-결정) | #105 | 완료(#106) |
| ST-W10 | ST-BE-05 | ST-BE-05 + ST-BE-07 | 송출 신호 처리: 송출 확인→LIVE, 비정상 중단→INTERRUPTED | ST-W08, ST-W09 | 신호 출처 검증, 세션 식별, 송출 확인 명령·비정상 중단 명령([BC-D054](../broadcast/decisions.md#1-확정-결정)) 호출(호출자 트랜잭션 밖, [BC-D053](../broadcast/decisions.md#1-확정-결정)), 결과 enum별 처리, 중복·위조·오래된·순서 역전 신호 방어, 정상 종료와 비정상 단절 구분. 결정: [ST-D025](decisions.md#1-확정-결정)~[ST-D028](decisions.md#1-확정-결정) | #107 | 완료(#110) |
| ST-W11 | ST-BE-06 | ST-BE-06 | 공개 시청 정보·송출 상태 조회·시청 인증 | ST-W09 | `GET /api/v1/broadcasts/{id}/stream`·`/stream/status`·Spec, 비로그인 조회(공개 경로 등록), 방송 상태별 응답, WHEP read 허용 조건 적용. 결정: [ST-D031](decisions.md#1-확정-결정)·[ST-D032](decisions.md#1-확정-결정) | #108 | 완료(#109) |
| ST-W12 | ST-BE-07 | ST-BE-08 | 180초 재연결 | ST-W10 | `POST /api/v1/broadcasts/{id}/reconnect`·Spec, 마감·소유자·회원 판정은 송출 허용 조회 결과 사용(180초를 따로 정의하지 않음, [BC-D010](../broadcast/decisions.md#1-확정-결정)), INTERRUPTED가 아닌 방송 거부([module.md](module.md) 1.2), 새 세션·새 자격증명, 실제 송출 확인 뒤 재연결(사용 세션 거부 [BC-D059](../broadcast/decisions.md#1-확정-결정)), 마감 경과 거부, 옛 세션 대체, 실제 MediaMTX 재연결 실측 1회. 결정: [ST-D033](decisions.md#1-확정-결정)~[ST-D035](decisions.md#1-확정-결정) | #111 | 완료(#114) |
| ST-W13 | ST-BE-08 | ST-BE-09 | 명시적 종료·미디어 차단 | ST-W10 | `POST /api/v1/broadcasts/{id}/stop`·Spec, 종료 명령([BC-D060](../broadcast/decisions.md#1-확정-결정))으로 ENDED 먼저 커밋 뒤 자격증명 폐기·실제 연결 종료([BC-D008](../broadcast/decisions.md#1-확정-결정), Control API 연결 종료(kick) Client와 결과 해석 포함, [ST-D018](decisions.md#1-확정-결정)), 멱등 재시도에서도 차단 확인, 차단 실패 재시도, ENDED 방송의 신규 송출 거부. 실제 MediaMTX 종료 실측 1회. 결정: [ST-D036](decisions.md#1-확정-결정)~[ST-D038](decisions.md#1-확정-결정) | #116 | 완료(#118) |
| ST-W14 | ST-BE-09 | ST-BE-10 | Streaming 대사·장애 복구 | ST-W10, ST-W12, ST-W13 | 세션 DB↔MediaMTX 비교, 신호 누락 보정(끊김 신호 유실로 방송 INTERRUPTED·세션 ACTIVE로 남은 불일치 포함, [ST-D026](decisions.md#1-확정-결정) (5)), 시작 신호 유실로 송출 중인데 INTERRUPTED로 남은 방송의 복구([ST-D035](decisions.md#1-확정-결정) (3)), 마감 뒤 송출 확인이 거부된 잔존 연결 정리([ST-D034](decisions.md#1-확정-결정) (3)), 서버·MediaMTX 재시작 뒤 정합성, ENDED·논리 삭제 방송의 남은 송출 차단, 끝난 세션 자격증명 무효화, MediaMTX 장애 응답, 종료에서 방어하지 못하는 구간과 종료 뒤 남은 PREPARING의 보완([ST-D036](decisions.md#1-확정-결정)~[ST-D038](decisions.md#1-확정-결정)), INTERRUPTED 방송에서 송출 확인이 거부된 잔존 송출의 read 위험 검증([ST-D042](decisions.md#1-확정-결정)). broadcast 자동 종료·LIVE 대사는 재구현하지 않음([BC-D062](../broadcast/decisions.md#1-확정-결정)~[BC-D067](../broadcast/decisions.md#1-확정-결정)). 결정: [ST-D039](decisions.md#1-확정-결정)~[ST-D044](decisions.md#1-확정-결정) | #120 | 완료(#123) |
| ST-W15 | ST-BE-10 | ST-BE-11 | 시청자 수 집계 | ST-W08, ST-W11 | MediaMTX Reader 조회, 중복 연결·연결 종료 반영, 채팅 접속자 수와 분리, 계약·Spec. 결정: [ST-D045](decisions.md#1-확정-결정)~[ST-D048](decisions.md#1-확정-결정) | #125 | 완료(#127) |
| ST-W16 | ST-BE-11 | ST-BE-12 | 통합·동시성 검증 | ST-W06~ST-W15, ST-W17 | 중복 Publish, 중복·지연 신호, 재연결·종료·자동 종료 복합 경쟁, 장애 복구, Swagger 응답·오류와 Spec 일치(STR-20), 모듈 경계, 실제 MediaMTX로 BRD-08~15(POC-10 실제 단절은 #107 근거, 최신 통합 환경은 ST-FE-07), 원문 완료 기준 확인, module As-Is·test-spec 집계 마무리, 시청자 수·정지 회원 차단 대표 실측, Caddy Access·Error Log 민감 정보 실제 노출 확인(정상·실패 요청), 이월 문서(policy 머리 문장·병합 뒤 build 기록) | #132 | 완료(#135) |
| ST-W17 | ST-BE-12 | — | 정지·탈퇴 회원의 진행 중 송출 차단 | ST-W13, ST-W14 | 대사의 남은 송출 차단에서 송출 허용 재조회로 회원 비ACTIVE 송출을 끊고, 종료 확인 뒤에만 기존 끊김 처리(기존 전이 기준), 확인 못 하면 다음 주기, 조회 실패·ACTIVE 회원 송출은 끊지 않음, 차단 시각 비보장, 정지 해제 경쟁 한계 기록, Hook과 겹쳐도 마감·새 세션 불변(실제 PostgreSQL), 실제 MediaMTX 실측 1회. ST-W16보다 먼저([ST-D049](decisions.md#1-확정-결정)). 결정: [ST-D050](decisions.md#1-확정-결정)([BC-U05](../broadcast/decisions.md#2-미결) 부분 확정) | #129 | 완료(#131) |
| ST-W18 | ST-BE-13 | — | 실기기 HTTPS 실행 환경 | ST-W06 | 기존 `yhs-streaming` 구성은 유지하고 실기기용 Caddyfile·Compose override 신설, React dist 읽기 전용 제공·SPA fallback(직접 URL·새로고침), 허용 목록 경로(`/api`·`/manage`·OAuth·WHIP/WHEP)·차단 경로(fallback 미처리)·기존 로그 마스킹, Spring 설정 무변경·출처별 `STREAMING_MEDIA_PUBLIC_BASE_URL`, LAN HTTPS 접근·LAN WebRTC smoke, 외부망 HTTPS 접근과 임시 설정 원복(ST-T054~ST-T057). 외부망 WebRTC·TURN 판단은 ST-FE-07. ST-T057은 ST-FE-07 후반의 외부망 공개 창에서 함께 실측하고 따로 판정한다([ST-D057](decisions.md#1-확정-결정)). 2026-12-14 실측·원복 끝(`/manage` 리다이렉트는 설정 근거만, [regression-log](regression-log.md)), 완료 표시는 #134 조건 확인 뒤. ST-W16과 병렬. 결정: [ST-D051](decisions.md#1-확정-결정)~[ST-D054](decisions.md#1-확정-결정) | #134 | 진행 중(병합: PR #137. 남은 조건: 외부망 ST-T057 판정, 아래 2장) |

기존 작업(broadcast 계획에서 넘어온 행, [ST-D003](decisions.md#1-확정-결정)):

| ID | 작업 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- |
| ST-W01 | 송출 자격증명·WHIP 인증 | 발급과 새 Publish마다 broadcast "송출 허용 여부" 확인, 정지·탈퇴 회원과 ENDED 방송의 신규 연결·재연결 거부([ST-U01](decisions.md#2-미결)) | — | 대체(→ST-W09) |
| ST-W02 | 시작·재연결·종료 API와 MediaMTX Hook 연동 | 인증된 요청자 memberId·송출 세션 ID를 broadcast 계약으로 전달, 실제 Publish 확인 뒤에만 시작·재연결 요청, ENDED 커밋 뒤 실제 송출 종료([ST-U02](decisions.md#2-미결)) | — | 대체(→ST-W09·ST-W10·ST-W12·ST-W13) |
| ST-W03 | broadcast 대사 포트 구현과 종료 실패 복구 | 3가지 결과 구분, 필수 어댑터 누락 방지, ENDED 방송의 활성 송출 차단·종료 실패 재시도([ST-U03](decisions.md#2-미결)·[ST-U04](decisions.md#2-미결)) | — | 대체(→ST-W08·ST-W13·ST-W14) |
| ST-W04 | 실제 미디어 통합 검증·E2E | broadcast 원문 완료 기준 2(상태와 실제 미디어 일관), BRD-08~BRD-15를 실제 MediaMTX로 확인, [POC](../testing/poc-mediamtx-webrtc.md)-10 실제 단절, 실제 미디어 E2E([BC-D014](../broadcast/decisions.md#1-확정-결정)) | — | 대체(→ST-W16·ST-FE-07) |
| ST-W05 | 방송 상세의 시청 영역 연결 | React 상세에 시청(WHEP) 영역 연결([BC-D013](../broadcast/decisions.md#1-확정-결정)) | — | 대체(→ST-FE-04) |

### Frontend (React)

React 작업은 착수 때 frontend [PROGRESS](../frontend/PROGRESS.md)에 `FE-W##`을 받는다([FE-D091](../frontend/decisions.md#1-확정-결정) (2)). 상태 원본은
[FE streaming PROGRESS](../frontend/streaming/PROGRESS.md)이고, 이 표는 계획(선행·완료 기준)과 FE-W 링크만 둔다. FE 문서 위치는 [FE-D109](../frontend/decisions.md#1-확정-결정).

| 별칭 | 원안 | 작업 | 선행 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- | --- | --- |
| ST-FE-01 | ST-FE-02 | Streaming API·WebRTC 공통 기반 | ST-W09~ST-W11 Spec(Mock 가능) | 공통 API Client·인증 기반 재사용, Streaming API 타입·호출, WHIP/WHEP 연결·PeerConnection 생명주기(캡처 정리는 후속 화면, [FE-D112](../frontend/streaming/decisions.md#1-확정-결정)), 공통 오류 처리 | #112 | 완료(#113, [FE-W16](../frontend/streaming/PROGRESS.md#1-작업-상태)) |
| ST-FE-02 | ST-FE-03 + ST-FE-04 | PC 방송 스튜디오·화면 오디오 믹싱 | ST-FE-01 | 화면(모니터·창·탭)·마이크 캡처, 음소거·입력 장치 변경, 권한 거부·화면 공유 종료 처리, Web Audio 단일 오디오 트랙, 미지원 안내(초기 검증 Windows Chrome) | #115 | 완료(#117, [FE-W17](../frontend/streaming/PROGRESS.md#1-작업-상태)) |
| ST-FE-03 | ST-FE-05 | 모바일 방송 스튜디오 | ST-FE-01 | 카메라·마이크 캡처, 전면·후면 선택, 화면 회전, 권한 거부 처리 | #119 | 완료(#121, [FE-W18](../frontend/streaming/PROGRESS.md#1-작업-상태)) |
| ST-FE-04 | ST-FE-06 | 실시간 시청 플레이어 | ST-FE-01, ST-W11 | 방송 상세 시청 영역([BC-D013](../broadcast/decisions.md#1-확정-결정)), 비로그인 WHEP 재생, 자동재생 정책, 연결 오류, 미디어 연결 상태와 방송 상태 구분([FE-D127](../frontend/streaming/decisions.md#1-확정-결정)). 기본 상태 표시·재생 생명주기: 상태 문구는 목록·상세 배지 재사용([FE-D095](../frontend/broadcast/decisions.md#1-확정-결정)·[FE-D101](../frontend/broadcast/decisions.md#1-확정-결정)), INTERRUPTED는 미디어 오류가 아니라 재연결 대기로 표시(read 허용과 실제 재생 가능 구분, [ST-D021](decisions.md#1-확정-결정)), ENDED에서 재생·WHEP 재연결 시도 중단 | #122 | 완료(#124, [FE-W19](../frontend/streaming/PROGRESS.md#1-작업-상태)) |
| ST-FE-05 | ST-FE-07 + ST-FE-08 | 재연결·종료 UI | ST-FE-02~ST-FE-04, ST-W12, ST-W13 | 비정상 단절 감지, INTERRUPTED 안내·서버 마감 기준 남은 시간([FE-D103](../frontend/broadcast/decisions.md#1-확정-결정) 재사용, 0초에 ENDED로 단정하지 않음), 새 WHIP 연결·LIVE 복구, 시청자 재연결 대기 화면과 송출 재개 시 재생 자동 복구, ENDED 시 재연결 중단, 종료 API·트랙 종료, 방송자·시청자 종료 표시 | #126 | 완료(#128, [FE-W20](../frontend/streaming/PROGRESS.md#1-작업-상태)) |
| ST-FE-06 | ST-FE-09 | 시청자 수 표시 | ST-FE-04, ST-W15 | 확정된 집계 계약에 따른 조회·갱신 | #130 | 완료(#133, [FE-W21](../frontend/streaming/PROGRESS.md#1-작업-상태)) |
| ST-FE-07 | ST-FE-10 | 통합·실기기 E2E | ST-FE-01~ST-FE-06, ST-W16, ST-W18의 LAN 실행 환경(ST-T054~ST-T056·ST-T058~ST-T060. ST-T057은 이 작업 후반에 함께 수행, [ST-D057](decisions.md#1-확정-결정)) | PC→모바일, 모바일→PC, 비로그인 시청, 오디오 믹싱, 권한 거부, 비정상 단절, 재연결, 정상 종료, 시청자 쪽 INTERRUPTED 대기·카운트다운·LIVE 복귀 시 자동 재생 복구·ENDED 시 재연결 중단 통합 E2E(기준은 ST-FE-04·05, [FE-T100](../frontend/streaming/test-spec.md#1-요구사항과-합격-기준)·[FE-T101](../frontend/streaming/test-spec.md#1-요구사항과-합격-기준)), 외부망 실기기 검증(외부망 송출·시청 실측과 TURN 재검토 포함, [ST-D005](decisions.md#1-확정-결정). 일반 PR CI와 분리, 필요 시 실행), FE CI 통과. 실행 환경은 ST-W18, iOS Safari 실기기 검증은 필수에서 제외하고 미검증으로 적는다([ST-D054](decisions.md#1-확정-결정)). 외부망 실측 선결 조건 MB-U06은 해소([ST-D055](decisions.md#1-확정-결정) 후속). Issue 구성·외부망 실측 순서는 [ST-D057](decisions.md#1-확정-결정), 실미디어 E2E는 [FE-D138](../frontend/streaming/decisions.md#1-확정-결정) | #144 | 진행 중(병합: PR #147. 남은 조건: [FE-W22](../frontend/streaming/PROGRESS.md#1-작업-상태)의 미검증 2건, 아래 2장) |

Recording 계획에 있지만 Streaming FE가 소유하는 작업은 RC-FE-01(H264 우선 송출)이다. 계획은 [recording PROGRESS](../recording/PROGRESS.md) "Frontend" 표, 결정은 [FE-D235](../frontend/streaming/decisions.md#1-확정-결정)다. 녹화 Hook과 MediaMTX 녹화 설정은 RC-BE-03이 맡고 기존 송출 설정과 맞춘다([RC-D015](../recording/decisions.md#1-확정-결정)).

## 2. 차단 요소

- ST-W18: 병합(PR #137)됐지만 외부망 HTTPS 접근·원복 ST-T057의 판정이 남았다(#134 열림). ST-FE-07 외부망 창의 기록은 [FE streaming regression-log](../frontend/streaming/regression-log.md)에 있다. 판정 전에는 완료로 바꾸지 않는다([RF-D013](../refactoring/decisions.md#1-확정-결정)).
- ST-FE-07: 병합(PR #147)됐지만 FE-T100(LAN 송출 측 실제 Wi-Fi 단절)·FE-T103(기기 쪽 ICE 후보 쌍)이 미검증이다(2026-12-14 재실측 안 함으로 기록). 미검증을 받아들여 완료로 볼지, 다시 실측할지 정하기 전에는 완료로 바꾸지 않는다([RF-D013](../refactoring/decisions.md#1-확정-결정)).
- ~~외부망 실측(ST-W18의 ST-T057, ST-FE-07의 FE-T103): [MB-U06](../member/decisions.md#2-미결) 결정·적용 전까지 진행하지 않는다~~ — 해소([ST-D055](decisions.md#1-확정-결정) 후속, #140 PR #143, ST-T058~ST-T060 통과). 외부 공개는 [ST-D053](decisions.md#1-확정-결정) (4)의 별도 승인 뒤에만 하고, 순서는 [ST-D057](decisions.md#1-확정-결정)
