# streaming — decisions

streaming 모듈 결정 이력·이유·미결의 원본이다. 현재 유효한 업무 규칙은 [policy.md](../policy.md)에 둔다.
작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 확정 결정

| ID | 결정 | 이유 | 출처 |
| --- | --- | --- | --- |
| ST-D001 | Notion Streaming 기획 명세(2026-12-06 수신본)는 [source-plan.md](source-plan.md)에 수정 없이 보관한다. 원문 오류는 본문을 고치지 않고 머리말 정정표(10건)로 바로잡는다. 정정표의 기술 사실 정정(MediaMTX Hook 이름·Control API 경로, 송출 경로 식별자)은 사실만 적고 그 기능을 쓰는 구현 방식의 채택이 아니다. 세션 상태도는 누락 사실만 적고 전이 규칙은 [ST-U08](#2-미결)에서 정한다. 원문과 다른 기존 확정 정책(BC-D·G-D)은 머리말 표와 [module.md](module.md) 1장에서 결정 ID로 적는다. | broadcast와 같은 입력 기록 방식([BC-D001](../broadcast/decisions.md#1-확정-결정))이면 요구사항 누락을 원문과 대조할 수 있다. 원본 하나 원칙([docs/INDEX.md](../INDEX.md) 2장)에 따라 정정과 결정을 원문에 섞지 않는다. | ST-DOC-01 1라운드 Q1=a, 사용자 주의 사항(상태도·기술 사실 정정), Issue #97, 2026-12-07 |
| ST-D002 | 정책 결정 시점: 여러 Issue에 걸치는 문서 구조·Issue 구성만 ST-DOC-01에서 정하고, 구현 정책은 해당 구현 Issue의 Phase 1에서 정한다. 앞선 Issue의 설계(스키마·인프라 구성 등)에 영향을 주는 정책은 그중 가장 이른 Issue에서 정한다. 미결마다 결정할 Issue를 2장 "결정 시점"에 적는다. 미결의 후보안은 module·ERD·API·상태 머신에 확정 설계로 적지 않는다. | 구현 전에 정한 세부는 MediaMTX 실제 동작 확인 뒤 바뀔 수 있다. 결정 시점을 미리 적어 두면 선행 Issue가 뒤 Issue의 결정을 기다리지 않는다. | ST-DOC-01 1라운드 Q2=a, 2라운드 Q6~Q10 이관 지시, ② 승인 조건, Issue #97, 2026-12-07 |
| ST-D003 | 기존 ID 재편: broadcast에서 넘어온 ST-U01~ST-U04는 번호와 본문을 유지하고 결정 시점만 확정 Issue로 고친다. 기존 작업 ST-W01~ST-W05는 지우지 않고 상태를 "대체(→새 ST-W)"로 바꾼다. 새 작업은 ST-W00(문서)·ST-W06부터 받는다. | broadcast 문서가 ST-U01~U04를 여러 곳에서 링크한다. 같은 ID에 다른 뜻을 붙이면 기존 링크가 틀린 곳을 가리킨다. | ST-DOC-01 1라운드 Q3=a, Issue #97, 2026-12-07 |
| ST-D004 | Issue 구성: 문서 1(ST-DOC-01), BE 11(ST-BE-01~11), FE 7(ST-FE-01~07), 합계 19개다. 상한은 문서 포함 20개다. 원안(문서 없음, BE 12·FE 10) 대비 통합: (1) 인프라와 남은 기술 POC(모바일·다른 기기·외부망) → ST-BE-01(원안 ST-FE-01 흡수, 순환 선행 제거), (2) Ready·NotReady Hook 처리 → ST-BE-05(원안 BE-05·07), (3) PC 스튜디오와 오디오 믹싱 → ST-FE-02(원안 FE-03·04), (4) 재연결·종료 UI → ST-FE-05(원안 FE-07·08). 대사 포트(`ActiveStreamLookup`) 구현은 ST-BE-03에 둔다. 기능 요구사항 S-01~S-12와 검증 STR-01~STR-20은 줄이지 않는다. broadcast가 이미 구현한 판정(송출 허용, 송출 확인·중단·종료 전이, 180초 마감, 사용 세션 판정, 자동 종료, 기동 LIVE 대사)은 다시 만들지 않고 공개 계약으로 쓴다. 동시성·멱등성은 각 Issue에서 처음부터 적용하고 ST-BE-11은 복합 경쟁과 모듈 전체 정합성만 본다. 선행·완료 기준은 [PROGRESS.md](PROGRESS.md) 1장이다. | 같은 흐름(Hook, 스튜디오, 상태 UI)을 둘로 나누면 같은 코드를 두 PR이 고친다. POC 결과가 인프라 설정을 바꾸므로 함께 둔다. broadcast의 같은 판정을 다시 만들면 책임이 겹친다([BC-D005](../broadcast/decisions.md#1-확정-결정)와 같은 원칙). | ST-DOC-01 2라운드 Q5=a, 1라운드 추가 조건, Issue #97, 2026-12-07 |

## 2. 미결

broadcast가 정한 계약(BC-D)은 다시 정하지 않고 Streaming 쪽 구현 방식만 정한다. "결정 시점"은 그 미결을 정할 Issue이고 확정 별칭(ST-BE-xx, [PROGRESS.md](PROGRESS.md) 별칭 열)으로 적는다([ST-D002](#1-확정-결정)). 원문 12장의 원안 번호가 아니다.

| ID | 미결 | 상태 | 출처·결정 시점 |
| --- | --- | --- | --- |
| ST-U01 | 송출 자격증명 발급·검증 방식(POC Q4: WHIP 인증, 후보 `authHTTPAddress`). 발급과 기존 자격증명을 쓴 새 Publish 시도마다 broadcast "송출 허용 여부"(소유자·회원 ACTIVE·방송 상태)를 확인해야 한다 | 미결 | [BC-D011](../broadcast/decisions.md#1-확정-결정). 결정 시점: 저장 형태는 ST-BE-02([ST-U09](#2-미결)), 발급·검증·TTL(원문 예시 300초)·폐기는 ST-BE-04 |
| ST-U02 | MediaMTX Hook 수신 방식과 broadcast 계약 호출(송출 세션 ID 포함, Hook 순서 경쟁). LIVE 중 송출 불허(broadcast 송출 허용 조회)로 거부된 새 세션의 재시도와, 방송이 INTERRUPTED인데 다른 세션의 활성 송출이 있을 때 그 세션의 송출 확인 재요청으로 복구([broadcast module.md](../broadcast/module.md) 1장 송출 세션 판정). READY에서 중단은 전이 거부이고 INTERRUPTED에서 재연결 전 새 세션의 중단은 현재 세션이 아니라 오래된 Hook 무시이며, 둘 다 아무것도 기록하지 않으므로([BC-D054](../broadcast/decisions.md#1-확정-결정) (2)), 송출 확인보다 중단 Hook이 먼저 처리되면 늦은 송출 확인(최초 시작·재연결, [BC-D059](../broadcast/decisions.md#1-확정-결정))이 이미 끊긴 세션으로 LIVE를 만들 수 있는 순서 역전. 협의 대상: (1) 송출 확인 전이나 처리 중에 도착한 중단 신호의 유실 방지, (2) 송출 확인 전 실제 세션 활성 확인만으로는 확인과 전이 사이 경쟁이 남으므로 그 경쟁의 처리, (3) 송출 확인 응답 유실 뒤 재요청 결과(최신 상태에 따라 멱등 성공·전이 거부·방송 없음 등)별 후속 처리, (4) INTERRUPTED 송출 허용 조회가 허용이어도 재연결 송출 확인은 이 방송에서 쓴 세션이거나 마감이 지나면 전이 거부이므로([BC-D054](../broadcast/decisions.md#1-확정-결정) (1)·[BC-D055](../broadcast/decisions.md#1-확정-결정)·[BC-D059](../broadcast/decisions.md#1-확정-결정)), 송출 확인이 거부된 뒤 이미 활성화된 실제 송출의 정리 책임과 그 정리 대상 세션의 식별(거부된 송출 확인의 송출 세션 ID)·정리 전 검증 조건(broadcast 현재 세션 등 유효한 송출을 끊지 않음). (5) 전이 명령이 결과 값이 아닌 시스템 예외(예: 시계 역행으로 앞선 전이 시각보다 이른 입력 오류, [BC-D050](../broadcast/decisions.md#1-확정-결정))를 던졌을 때 신호를 버리지 않는 처리. 모든 시스템 예외가 미커밋을 뜻한다고 단정하지 않고, 커밋 여부가 불명확하면 최신 상태를 다시 확인한다. 영구 오류를 무조건 반복 재시도하지 않으며, 실패 분류·재시도 방식은 정하지 않았다. 해법은 Streaming 설계에서 정하며, BC-W10 대사([BC-D057](../broadcast/decisions.md#1-확정-결정))는 보완 복구 수단이고 이를 대체하지 않는다 | 미결 | [BC-D008](../broadcast/decisions.md#1-확정-결정), [POC](../testing/poc-mediamtx-webrtc.md) 11장 8. 결정 시점: ST-BE-05(Hook 수신 경로 자체는 [ST-U05](#2-미결)) |
| ST-U03 | broadcast 대사 포트 구현(활성·비활성·조회 불가 구분, 장애·Timeout을 비활성으로 보지 않음)과, Streaming이 켜진 환경에서 필수 어댑터가 빠지는 문제의 방지(기동 검사 등). 포트는 방송 ID·송출 세션 ID로 그 세션의 활성 여부를 돌려주는 계약이다([BC-D063](../broadcast/decisions.md#1-확정-결정)). 비활성 판정의 정확성과 조회 Timeout 세부를 함께 정한다([BC-D066](../broadcast/decisions.md#1-확정-결정) (5)) | 미결 | [BC-D007](../broadcast/decisions.md#1-확정-결정). 결정 시점: ST-BE-03 |
| ST-U04 | ENDED 커밋 뒤 처리: ENDED 방송의 신규 송출 거부, 실제 연결 종료 실패의 재시도·대사, ENDED 커밋 뒤 서버 장애에서의 복구, 재시작 대사에서 ENDED 방송의 활성 송출을 발견했을 때의 차단, 종료 응답 유실 뒤 재시도가 멱등 성공(이벤트 없음, [BC-D060](../broadcast/decisions.md#1-확정-결정))이면 그 결과만으로는 송출 차단 완료를 알 수 없으므로 그때도 차단을 확인·수행, ENDED 방송이 논리 삭제돼 broadcast 조회가 없음이 된 뒤에도 정리 대상 식별·복구가 가능해야 함(저장 방식은 Streaming 설계) | 미결 | [BC-D008](../broadcast/decisions.md#1-확정-결정). 결정 시점: ST-BE-08(종료·차단·재시도), 재시작·대사 쪽은 ST-BE-09 |
| ST-U05 | MediaMTX 송출 시작·끊김 신호의 수신 방식. MediaMTX v1.21.4의 `runOnAvailable`·`runOnUnavailable`은 셸 없이 실행되는 외부 명령이고 기본 이미지에는 셸·HTTP 도구가 없다. crash·강제 종료 때 Hook은 실행되지 않는다(원문 4.2 내부 Hook API, [source-plan.md](source-plan.md) 정정표 6). ST-BE-01은 수신 방식과 그에 필요한 이미지·구성을 정하고, Hook 유실을 보완하는 대사는 [ST-U11](#2-미결)(ST-BE-09)에서 정한다 | 미결 | 원문 S-10·4.2, ST-DOC-01 2라운드 Q6 이관. 결정 시점: ST-BE-01(MediaMTX 이미지·구성) |
| ST-U06 | MediaMTX 송출·시청 경로 이름(broadcast 송출 경로 식별자 사용 여부와 방식, [BC-D006](../broadcast/decisions.md#1-확정-결정)·[BC-D018](../broadcast/decisions.md#1-확정-결정))과, 송출 중인 경로에 새 송출이 왔을 때의 처리(MediaMTX `overridePublisher` 기본값 true는 기존 송출을 교체하므로 원문 STR-10 "중복 Publish 거부"와 다르다). 경로 이름에 broadcast 조회 계약의 필드 추가가 필요하면 그 추가([BC-D056](../broadcast/decisions.md#1-확정-결정) 절차)는 ST-BE-03에서 한다 | 미결 | 원문 4.3·4.4·STR-10, 정정표 8, ST-DOC-01 2라운드 Q10 이관. 결정 시점: ST-BE-01(MediaMTX 경로·설정), 계약 필드는 ST-BE-03 |
| ST-U07 | 내부 API(원문 4.2: 인증·Hook) 보호 방식. 현재 global 체인은 비공개 경로에 Access 인증, 모든 POST에 CSRF를 요구하고 무시 경로가 없다([G-D004](../policy.md#3-공통-결정-이력)·[G-D014](../policy.md#3-공통-결정-이력)). 출처 검증·위조 방지·외부 차단(원문 5.4)과 global 변경 여부를 정한다. global 책임 확대가 필요하면 대안과 비교해 G-D로 기록한다 | 미결 | 원문 4.2·5.4, ST-DOC-01 2라운드 Q7 이관. 결정 시점: ST-BE-01(네트워크·외부 차단), ST-BE-04(요청 검증·보안 체인) |
| ST-U08 | 송출 세션 상태 머신: 원문 6상태의 유지 여부, 누락 전이(정정표 9: 준비·연결 중 만료·실패, CONNECTING→CLOSED, STOPPING 확인 실패, PREPARING→CONNECTING 시점), 원문 11.2 "준비·연결 중 만료 및 실패 세션 정리 기준", 방송당 활성 세션 1개 제약에 포함할 상태, 같은 방송에 송출 준비 요청이 다시 왔을 때의 처리 | 미결 | 원문 3장·11.2, ST-DOC-01 2라운드 Q9 이관. 결정 시점: ST-BE-02 |
| ST-U09 | 송출 자격증명의 형태와 저장 위치(원문 11.3 "자격증명 생성·저장·검증·폐기의 구체적인 구현 방식" 중 저장). MediaMTX는 WHIP `Authorization: Bearer` 값에 콜론이 하나 있으면 user·pass로 나눠 해석한다. 발급·검증·TTL·폐기는 [ST-U01](#2-미결) | 미결 | 원문 5.1·11.3, ST-DOC-01 2라운드 Q8 이관. 결정 시점: ST-BE-02(스키마에 영향) |
| ST-U10 | 시청(WHEP) 인증: MediaMTX 외부 HTTP 인증은 read 요청에도 호출된다. 시청을 허용할 방송 상태, Publish·Read 권한 분리 방식(원문 5.1·5.4), 재생 정보 API의 상태별 응답 | 미결 | 원문 S-06·5.1·5.4. 결정 시점: ST-BE-04(인증 경로가 read 요청을 받으므로 허용 조건), 재생 정보 API의 상태별 응답은 ST-BE-06 |
| ST-U11 | Streaming 상태 대사: 실행 시점·주기·재시도, MediaMTX 조회 장애 때 처리와 송출 제어 API의 503 응답 기준(원문 11.5 "상태 대사 주기", STR-19). broadcast 자동 종료·기동 LIVE 대사([BC-D062](../broadcast/decisions.md#1-확정-결정)~[BC-D067](../broadcast/decisions.md#1-확정-결정))와 책임이 겹치지 않게 한다 | 미결 | 원문 S-11·11.5. 결정 시점: ST-BE-09 |
| ST-U12 | 시청자 수 집계 기준: MediaMTX Reader와 브라우저 세션 구분, 일시적 중복 연결, 갱신 방식, 제공 계약(원문 S-12·11.5) | 미결 | 원문 S-12. 결정 시점: ST-BE-10 |
| ST-U13 | WHIP/WHEP 미디어 프로토콜 기술 문서의 위치(원문 4.5 "별도 기술 문서"). 모듈 문서 7종 고정([docs/INDEX.md](../INDEX.md) 4장)과의 관계, TURN 필요 판단 기록 위치 | 미결 | 원문 4.5·5.2. 결정 시점: ST-BE-01 |

## 3. 변경 이력

| 날짜 | 변경 | 근거 |
| --- | --- | --- |
| 2026-12-01 | ST-U01~ST-U04 기록 | broadcast 구현 계획 검토(BC-D007·D008·D011) |
| 2026-12-01 | ST-U02에 순서 역전 재시도·복구 범위 추가 | PR #52 CodeRabbit 리뷰 |
| 2026-12-05 | ST-U02에 READY 순서 역전(중단 먼저·늦은 송출 확인), 중단 신호 유실 방지, 확인과 전이 사이 경쟁, 응답 유실 뒤 재요청 결과별 후속 처리를 협의 대상으로 추가(해법 미정) | BC-BE-08(Issue #79) PR #81 CodeRabbit 리뷰 R2, S8 Q2=a |
| 2026-12-05 | ST-U02에 BC-W09 전 재연결 송출 수용 금지와 송출 확인 거부 뒤 활성 송출 정리 책임을 협의 대상으로 추가(해법 미정) | BC-BE-08(Issue #79) PR #81 CodeRabbit 4차 리뷰 R2, S8 Q2=a |
| 2026-12-05 | ST-U02 순서 역전에 INTERRUPTED 재연결 전 새 세션 중단(오래된 Hook 무시) 추가, (4)를 BC-W09 반영 뒤 기준(사용한 세션·마감 경과 거부)으로 수정. ST-U04에 종료 응답 유실 뒤 멱등 재시도의 송출 차단, 논리 삭제 뒤 정리 대상 식별·복구 요구 추가(해법·저장 방식 미정) | BC-BE-09(Issue #82) PR #82 CodeRabbit R3·R4 |
| 2026-12-05 | ST-U02에 (5) 전이 명령 시스템 예외 뒤 처리(미커밋 단정 금지·커밋 불명확 시 최신 상태 재확인·영구 오류 무조건 반복 금지, 실패 분류·재시도 방식 미정) 추가 | BC-BE-09(Issue #82) PR #82 CodeRabbit 2차 R2 |
| 2026-12-05 | ST-U03에 세션 단위 포트 계약(BC-D063)과 비활성 판정 정확성·조회 Timeout 세부 협의 추가(해법 미정) | BC-BE-10(Issue #86) Phase 2-5 승인 |
| 2026-12-07 | ST-D001~ST-D004 기록, ST-U05~ST-U13 신설, ST-U01~ST-U04 결정 시점을 확정 Issue로 변경(본문 유지) | ST-DOC-01(Issue #97) 1·2라운드, Phase 2-5 승인 |
