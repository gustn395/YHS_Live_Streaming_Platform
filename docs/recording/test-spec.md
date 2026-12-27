# recording — test-spec

요구사항·합격 기준(`RC-T###`)의 원본이다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 요구사항과 합격 기준

"원문" 열은 [source-plan.md](source-plan.md) 원문 1의 기능 요구사항(R-xx, 2장)·테스트 명세(REC-xx, 8장)·절 번호와 10장 완료 기준(10장-n은 n번째 문장)이다.
"11장 R-xx"는 구현 순서 번호로, 2장의 R-xx와 다르다. "담당"은 구현·검증 책임 작업([PROGRESS.md](PROGRESS.md))이고 둘 이상이면 마지막이 최종 검증 책임이다.
합격 기준은 요구 수준으로 적고, 미결([decisions.md](decisions.md) 2장)에 달린 값(상태 이름·오류 코드·수치)은 결정한 Issue가 이 표에 더한다.
FE 화면 합격 기준의 원본은 FE-T이고 이 표는 원문 추적과 링크만 둔다([FE-D091](../frontend/decisions.md#1-확정-결정) (3)).

이 표는 추적이다. 아직 구현하지 않아 모든 행이 **미실행**이고, 실행 결과는 [regression-log.md](regression-log.md)에만 적는다.

| ID | 요구사항 | 합격 기준 | 원문 | 근거 | 담당 |
| --- | --- | --- | --- | --- | --- |
| RC-T001 | 녹화 기술 POC | 실제 협상 코덱과 녹화 파일의 영상·음성 트랙, 재연결 파일 병합, 최종 영상 기준 타임라인 오차(누적 포함), Range 탐색과 URL 만료 뒤 복구, 진행 중 녹화의 안전한 마감 가능 여부, 녹화 한도의 근거(비트레이트·파일 크기·처리 시간·디스크 사용량), R2·SeaweedFS 호환을 재고 기록한다. 기존 PC·모바일 송출·시청 회귀가 통과한다 | 11장 R-01 | [RC-D004](decisions.md#1-확정-결정), [RC-D005](decisions.md#1-확정-결정), [RC-D018](decisions.md#1-확정-결정), [RC-U01](decisions.md#2-미결), [RC-U02](decisions.md#2-미결), [RC-U03](decisions.md#2-미결), [RC-U04](decisions.md#2-미결) | RC-W02 |
| RC-T002 | 자동 녹화 시작 | LIVE가 확인된 방송의 실제 녹화 파일이 생긴 것을 확인하고 녹화를 만든다. 이벤트 수신만으로 녹화 중이라고 보지 않는다 | R-01, REC-01, 7장 | [RC-D003](decisions.md#1-확정-결정), [RC-D009](decisions.md#1-확정-결정) | RC-W04 |
| RC-T003 | 방송당 녹화 하나 | 이벤트·Hook이 중복되거나 동시에 와도 방송의 녹화는 하나다. DB 차원에서도 두 번째 녹화의 생성을 막는다 | R-01, R-04, REC-13, 7장 | [RC-D003](decisions.md#1-확정-결정), [RC-D010](decisions.md#1-확정-결정) | RC-W04, RC-W07 |
| RC-T004 | 구간 등록 | 구간의 순서·시작·종료 시각·길이·크기를 저장하고, 같은 파일을 두 번 등록하지 않으며, 빠진 구간을 찾을 수 있다 | R-02, REC-02, 3.2 | [RC-D003](decisions.md#1-확정-결정) | RC-W04 |
| RC-T005 | 중단 때 보존 | 방송이 중단돼도 기존 구간 파일을 지우거나 덮어쓰지 않고 녹화를 끝내지 않는다 | R-03, REC-03, 5.3, 10장-2 | [RC-D003](decisions.md#1-확정-결정) | RC-W04 |
| RC-T006 | 재연결 연결 | 마감 전에 다시 송출하면 새 구간이 같은 녹화에 순서대로 이어진다 | R-04, REC-04, 10장-2 | [RC-D002](decisions.md#1-확정-결정), [RC-D003](decisions.md#1-확정-결정) | RC-W04 |
| RC-T007 | 종료와 파일 마감 | 명시적 종료와 재연결 마감 만료 모두에서 후처리가 시작된다. 쓰는 중인 파일은 처리하지 않는다. 처리가 끝나면 완료 시각을 기록한다 | R-05, REC-05, REC-06 | [RC-D009](decisions.md#1-확정-결정) | RC-W05, RC-W06 |
| RC-T008 | Hook·파일 보안 | 호출 주체가 확인되지 않은 요청, 외부에서 온 요청, 허용 디렉터리 밖 경로(심볼릭 링크 포함), 방송과 맞지 않는 파일을 거부한다. 파일 이름이 FFmpeg 옵션으로 해석되지 않는다 | — | [RC-D015](decisions.md#1-확정-결정) | RC-W04, RC-W05(FFmpeg 실행 인자) |
| RC-T009 | 라이브 보호 | H264 미지원, Hook 실패, 한도 초과, 디스크 부족에서도 라이브 송출과 시청이 이어진다 | — | [RC-D004](decisions.md#1-확정-결정), [RC-D014](decisions.md#1-확정-결정) | RC-W04 |
| RC-T010 | 녹화 불가 이유 | 녹화하지 못한 방송의 이유를 기록하고 소유자가 조회할 수 있다 | R-11, 5.5 | [RC-D004](decisions.md#1-확정-결정), [RC-D008](decisions.md#1-확정-결정) | RC-W04, RC-W08 |
| RC-T011 | 일부 녹화 | 방송당 한도를 넘으면 한도까지의 영상이 "일부 녹화"로 표시돼 공개되고 손상 영상과 구분된다 | — | [RC-D014](decisions.md#1-확정-결정), [RC-U03](decisions.md#2-미결) | RC-W04, RC-W06 |
| RC-T012 | 로컬 디스크와 원본 보호 | 디스크가 위험하면 신규 녹화를 제한하고(진행 중 녹화는 [RC-U04](decisions.md#2-미결)의 결정을 따른다), 업로드가 끝나지 않은 원본은 자동 삭제되지 않는다 | R-06 | [RC-D014](decisions.md#1-확정-결정), [RC-U04](decisions.md#2-미결), [RC-U06](decisions.md#2-미결) | RC-W04 |
| RC-T013 | MP4 병합 | 여러 구간이 순서대로 재생되는 MP4 하나가 되고 무송출 구간은 건너뛴다. 필요한 트랙만 변환한다 | R-07 | [RC-D005](decisions.md#1-확정-결정), [RC-U01](decisions.md#2-미결) | RC-W05 |
| RC-T014 | 재생 검증 | 최종 파일의 영상·음성 트랙과 길이를 확인한 뒤에만 다음 단계로 간다 | R-07, REC-09, 5.2 | [RC-D005](decisions.md#1-확정-결정), [RC-U07](decisions.md#2-미결) | RC-W05 |
| RC-T015 | 무송출과 손상 구분 | 재연결 구간은 정상으로, 파일 유실·손상은 불완전으로 판정한다. 불완전 영상은 공개되지 않고 이유가 남는다 | R-02, R-11, REC-11 | [RC-D006](decisions.md#1-확정-결정), [RC-U07](decisions.md#2-미결) | RC-W05 |
| RC-T016 | 타임라인 | 영상 위치를 실제 시각으로, 실제 시각을 영상 위치로 바꿀 수 있고 오차가 RC-U02에서 정한 값 안이다 | — | [RC-D016](decisions.md#1-확정-결정), [RC-D018](decisions.md#1-확정-결정), [RC-U02](decisions.md#2-미결) | RC-W05 |
| RC-T017 | 파일 처리 실패 복구 | FFmpeg 실패·시간 초과·강제 종료 뒤 다시 처리할 수 있고 중간 파일이 남지 않는다 | R-11 | [RC-D009](decisions.md#1-확정-결정), [RC-D010](decisions.md#1-확정-결정) | RC-W05, RC-W07 |
| RC-T018 | 업로드와 확인 | 업로드한 객체의 크기와 무결성을 확인하고 기록한 뒤 로컬 파일을 정리한다 | R-06, 5.4, 10장-3 | [RC-D007](decisions.md#1-확정-결정), [RC-D010](decisions.md#1-확정-결정) | RC-W06 |
| RC-T019 | 업로드 재시도 | 업로드 실패나 Storage 장애 뒤 다시 시도한다. 업로드 성공 직후 DB 반영이 실패해도 객체와 공개 결과는 하나다 | R-06, R-11, REC-10, 5.5, 10장-4 | [RC-D010](decisions.md#1-확정-결정) | RC-W06, RC-W07 |
| RC-T020 | 분할 업로드 정리 | 서버 장애·작업 취소로 끝나지 않은 분할 업로드가 남지 않는다 | — | [RC-D011](decisions.md#1-확정-결정), [RC-U08](decisions.md#2-미결) | RC-W06 |
| RC-T021 | 공개 전환 | 파일 마감·병합·재생 검증·업로드 확인·메타데이터 저장이 모두 끝나야 공개된다 | R-07, REC-07, 5.2 | [RC-D003](decisions.md#1-확정-결정), [RC-D006](decisions.md#1-확정-결정) | RC-W06 |
| RC-T022 | 전체 용량 보호 | 전체 용량 기준에 닿으면 신규 녹화를 제한하고 라이브와 기존 다시보기는 유지한다 | — | [RC-D014](decisions.md#1-확정-결정), [RC-U08](decisions.md#2-미결) | RC-W06 |
| RC-T023 | 트랜잭션 분리 | FFmpeg 실행과 Storage 호출 중에 DB 트랜잭션이 열려 있지 않다 | — | [RC-D010](decisions.md#1-확정-결정) | RC-W05, RC-W06 |
| RC-T024 | 이벤트 유실 복구 | 시작·종료 이벤트가 유실돼도 대사가 복구한다. 녹화 행이 없는 방송도 포함한다. 복구할 수 없으면 이유와 시도 횟수가 남는다 | R-11, 5.5, 7장 | [RC-D009](decisions.md#1-확정-결정), [RC-U09](decisions.md#2-미결) | RC-W07 |
| RC-T025 | 재시작 복구 | 처리 단계마다 강제 종료한 뒤 다시 시작해도 작업이 끝까지 진행된다 | R-11, REC-12, 5.5, 10장-4 | [RC-D009](decisions.md#1-확정-결정), [RC-D010](decisions.md#1-확정-결정) | RC-W07, RC-W11 |
| RC-T026 | 긴 중단 뒤 복구 | 대사 주기나 고정된 최근 기간보다 오래 멈췄다 다시 시작해도 복구 대상이 빠지지 않는다 | — | [RC-D009](decisions.md#1-확정-결정), [BC-D082](../broadcast/decisions.md#1-확정-결정), [RC-U09](decisions.md#2-미결) | RC-W03, RC-W07 |
| RC-T027 | 동시 처리 | 이벤트와 대사가 동시에 같은 녹화를 잡아도 한 번만 처리하고, 멈춘 작업은 회수된다 | R-04, REC-13 | [RC-D010](decisions.md#1-확정-결정), [RC-U09](decisions.md#2-미결) | RC-W07 |
| RC-T028 | Broadcast 조회 계약(추적) | 제목·시작·종료 시각의 단건·일괄 조회(N+1 없음)와 시작한 방송 조회. 합격 기준 원본은 broadcast [BC-T082~BC-T084](../broadcast/test-spec.md#1-요구사항과-합격-기준) | R-08 | [RC-D002](decisions.md#1-확정-결정), [BC-D080](../broadcast/decisions.md#1-확정-결정)~[BC-D083](../broadcast/decisions.md#1-확정-결정) | RC-W03 |
| RC-T029 | 공개 목록 | 비로그인 사용자가 공개된 다시보기만 제목·방송자·시각·길이와 함께 페이지로 본다. 방송별 조회도 같다 | R-08, REC-08, 4.1, 10장-3 | [RC-D008](decisions.md#1-확정-결정), [RC-U10](decisions.md#2-미결) | RC-W08 |
| RC-T030 | 상세와 재생 정보 | 공개된 다시보기의 상세와 재생 URL을 비로그인으로 받는다. 공개 전 영상은 받을 수 없다 | R-09, REC-09, 4.4, 10장-3 | [RC-D008](decisions.md#1-확정-결정), [RC-U10](decisions.md#2-미결) | RC-W08 |
| RC-T031 | 권한과 비노출 | 소유자용 상태·이유는 비로그인과 타인에게 거부된다. 응답에 내부 경로, Storage·FFmpeg 상세 오류가 없다 | 5.4, 4.4 | [RC-D008](decisions.md#1-확정-결정) | RC-W08 |
| RC-T032 | 서명 URL | 객체에 서명 없이 접근할 수 없다. URL 유효 시간은 녹화 만료 시각을 넘지 않고, 삭제·만료 뒤 새로 발급되지 않는다 | R-09, 5.4 | [RC-D008](decisions.md#1-확정-결정), [RC-U10](decisions.md#2-미결) | RC-W08 |
| RC-T033 | 실제 파일 누락 | 객체가 없으면 내부 정보 없이 정해진 오류로 응답하고 대사 대상이 된다 | R-09, R-11, REC-11 | [RC-D008](decisions.md#1-확정-결정), [RC-D009](decisions.md#1-확정-결정) | RC-W07(대사), RC-W08(API 최종) |
| RC-T034 | 소유자 삭제 | 소유자만 다시보기를 지운다. 타인은 403이고, 방송·채팅·댓글은 남는다 | R-10, REC-14, REC-15 | [RC-D012](decisions.md#1-확정-결정) | RC-W09 |
| RC-T035 | 삭제된 영상 차단 | 다시보기나 원본 방송이 삭제되면 물리 삭제 전이어도 공개 조회와 새 URL 발급이 막힌다. 삭제 이벤트가 유실돼도 같다 | R-10, REC-16 | [RC-D012](decisions.md#1-확정-결정) | RC-W08, RC-W09 |
| RC-T036 | 삭제 경합 | 후처리·업로드·재처리와 삭제가 겹쳐도 다시 공개되거나 작업이 다시 생기지 않고, 늦게 생긴 객체가 정리된다 | — | [RC-D012](decisions.md#1-확정-결정) | RC-W09, RC-W11 |
| RC-T037 | 객체 삭제 재시도 | Storage 삭제가 실패하면 상태를 남기고 다시 시도해 결국 정리한다 | R-10, 5.4 | [RC-D012](decisions.md#1-확정-결정), [RC-D013](decisions.md#1-확정-결정), [RC-U11](decisions.md#2-미결) | RC-W09 |
| RC-T038 | 30일 만료 | `endedAt`부터 30일이 되는 시각부터 공개 조회와 새 URL 발급이 막힌다. 물리 삭제 성공 여부와 관계없다 | R-12 | [RC-D013](decisions.md#1-확정-결정) | RC-W08, RC-W09 |
| RC-T039 | OpenAPI 일치 | 공개 API와 소유자 API의 명세가 실제 요청·응답·오류와 일치하고 내부 Hook은 공개 문서에 없다 | 4.4, REC-19, 10장-5 | [RC-D008](decisions.md#1-확정-결정) | RC-W08, RC-W11 |
| RC-T040 | Chat 시각 기준 조회(추적) | 특정 시각부터의 채팅을 누락·중복 없이 이어서 읽는다. 합격 기준 원본은 chat [CH-T059~CH-T061](../chat/test-spec.md#1-요구사항과-합격-기준)이다 | — | [RC-D016](decisions.md#1-확정-결정), [RC-U12](decisions.md#2-미결) | RC-W10 |
| RC-T041 | 모듈 경계 | Recording은 다른 모듈의 내부 패키지를 참조하지 않고, Recording과 Chat 사이에 의존이 없다 | 6장 | [RC-D002](decisions.md#1-확정-결정) | RC-W11 |
| RC-T042 | BE 통합 흐름 | 정상·재연결·이벤트 유실·재시작·삭제·만료를 실제 PostgreSQL과 SeaweedFS로 이어서 확인하고 처리 시간과 디스크 사용량을 기록한다 | 10장-2, 10장-3, 10장-4 | [RC-D020](decisions.md#1-확정-결정) | RC-W11 |
| RC-T043 | H264 우선 송출(FE 추적) | [FE-T129](../frontend/streaming/test-spec.md#1-요구사항과-합격-기준) | REC-17, REC-18, 10장-1 | [RC-D004](decisions.md#1-확정-결정) | RC-FE-01, RC-FE-02 |
| RC-T044 | 다시보기 목록·상세·플레이어(FE 추적) | [FE-T130](../frontend/recording/test-spec.md#1-요구사항과-합격-기준) | R-08, R-09, REC-09, 10장-3 | [RC-D005](decisions.md#1-확정-결정), [RC-D008](decisions.md#1-확정-결정) | RC-FE-02 |
| RC-T045 | 방송자 녹화 관리(FE 추적) | [FE-T131](../frontend/recording/test-spec.md#1-요구사항과-합격-기준) | R-10 | [RC-D006](decisions.md#1-확정-결정), [RC-D012](decisions.md#1-확정-결정) | RC-FE-03 |
| RC-T046 | Chat Replay(FE 추적) | [FE-T132](../frontend/recording/test-spec.md#1-요구사항과-합격-기준) | — | [RC-D016](decisions.md#1-확정-결정), [RC-D017](decisions.md#1-확정-결정), [RC-D018](decisions.md#1-확정-결정), [RC-D019](decisions.md#1-확정-결정) | RC-FE-04 |
| RC-T047 | Recording 통합 E2E(FE 추적) | [FE-T133](../frontend/recording/test-spec.md#1-요구사항과-합격-기준) (REC-17은 PC 송출, REC-18은 모바일 송출) | REC-09, REC-17, REC-18, 10장-1, 10장-2, 10장-3 | [RC-D020](decisions.md#1-확정-결정) | RC-FE-05 |

### 제외하거나 바꾼 원문 요구

| 원문 | 처리 | 근거 |
| --- | --- | --- |
| R-01 "송출 세션 ID 연결", R-04 "새로운 송출 세션의 세그먼트 연결" | 구간은 방송 기준으로 잇고 세션 ID는 필수가 아니다 | [RC-D003](decisions.md#1-확정-결정) |
| R-03 "녹화 INTERRUPTED 상태" | 녹화 상태로 두지 않는다 | [RC-D003](decisions.md#1-확정-결정) |
| R-07·R-09의 HLS | 쓰지 않는다 | [RC-D005](decisions.md#1-확정-결정) |
| R-12 "초기에는 자동 만료 없음" | 30일 만료로 바꿨다 | [RC-D013](decisions.md#1-확정-결정) |
| 7장 발행 이벤트 2개 | 받는 모듈이 생길 때 추가한다 | [RC-D002](decisions.md#1-확정-결정) |

## 2. 집계

| 구분 | 수 |
| --- | --- |
| RC-T 전체 | 47 (BE 합격 기준 40, 다른 모듈 추적 2, FE 추적 5) |
| 실행 | 0(모두 미실행, 구현 전) |
| 원문 기능 요구사항 R-01~R-12 | 12/12 추적 |
| 원문 테스트 명세 REC-01~REC-19 | 19/19 추적 |
| 원문 10장 완료 기준 5문장 | 5/5 추적 |
| 연결한 FE-T | 5 (FE-T129~FE-T133) |
