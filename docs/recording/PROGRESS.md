# recording — PROGRESS

작업 상태(`RC-W##`)와 차단 요소만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 작업 상태

Issue 구성은 [RC-D001](decisions.md#1-확정-결정)(문서 1·BE 10·FE 5, 합계 16개, 아래 기존 작업 RC-W01 제외)다. "선행"은 그 Issue를 Merge하기 전에 main에 있어야 하는 작업이다.
"원안"은 [source-plan.md](source-plan.md) 원문 1의 11장 순서 번호다(2장의 R-xx와 다른 목록). 합격 기준은 [test-spec.md](test-spec.md)의 RC-T와 FE-T이고,
각 작업의 미결은 [decisions.md](decisions.md) 2장을 따른다. "담당"이 굵은 작업은 다른 모듈이 소유한다. 그 결정과 합격 기준은 소유 모듈 문서에 적고, 계획은 이 문서에만 둔다. 문서·BE 작업의 상태도 여기가 원본이고, FE 작업의 상태 원본은 아래 Frontend 절에 있다.

### Backend·문서

| ID | 별칭 | 원안 | 담당 | 작업 | 선행 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| RC-W00 | RC-DOC-01 | — | recording | 초기 기획·결정 문서화 | 없음 | 원문 보관·정정표·대조표, RC-D001~RC-D020·RC-U01~RC-U15 기록, R-01~R-12·REC-01~REC-19·10장 완료 기준 추적, 16개 계획, 연관 모듈 문서 연결, FE 최소 문서. 코드·설정 변경 없음 | #266 | 완료(PR #268) |
| RC-W02 | RC-BE-01 | R-01 | recording(streaming 연계) | 녹화 기술 POC: H264 협상과 녹화, 재연결 파일 병합, 타임라인, R2·SeaweedFS 호환, FFmpeg 실행 위치 | RC-W00 | 실제 협상 코덱과 파일의 영상·음성 트랙, 기존 PC·모바일 송출·시청 회귀, 타임라인 오차(누적 포함)와 정밀도, Range 탐색과 URL 만료 뒤 복구, 진행 중 녹화의 안전한 마감 가능 여부, 녹화 한도의 근거(비트레이트·파일 크기·처리 시간·디스크 사용량)를 재고 기록. 결정: [RC-D021](decisions.md#1-확정-결정)~[RC-D025](decisions.md#1-확정-결정). 결과: [POC 기록](../testing/poc-recording.md) | #270 | 완료(PR #277) |
| RC-W03 | RC-BE-02 | — | **broadcast** | 공개 조회 계약 확장: 제목·시작·종료 시각의 단건·일괄 조회, 대사 대상 방송 조회 | RC-W00 | 일괄 조회에 N+1 없음. 대사 조회 범위를 호출자가 정하고 고정된 최근 기간으로 제한하지 않음. 삭제된 방송은 공개 대상에서 제외. 기존 계약 회귀와 모듈 경계 검사 통과. 결정: [BC-D080](../broadcast/decisions.md#1-확정-결정)~[BC-D083](../broadcast/decisions.md#1-확정-결정) | #276 | 완료(PR #278) |
| RC-W04 | RC-BE-03 | R-02~R-06 | recording(MediaMTX 설정은 streaming과 확인) | 녹화 스키마·상태, MediaMTX 녹화 설정과 볼륨, 전용 Hook, 구간 등록, 방송 매핑, 녹화 불가 이유, 방송당 한도, 로컬 디스크 보호 | RC-W02 | 중복 이벤트·Hook에도 녹화 하나(DB 차원의 중복 생성 방지 포함), 재연결 구간 연결. Hook 실패·한도 초과·디스크 부족에도 라이브 유지. Hook 호출 주체·외부 노출·허용 디렉터리와 실제 경로·방송과 파일 매핑·FFmpeg에 넘길 파일 이름과 경로의 보안 검증([RC-D015](decisions.md#1-확정-결정)). 한도 누적과 재시작 유지([RC-D024](decisions.md#1-확정-결정)). 진행 중 녹화 중지의 의도·결과 구분, 멱등 복구, 재시작 뒤 재적용, 초과 파일 정리, Streaming 설정에 영향 없음([RC-D025](decisions.md#1-확정-결정)). 매핑에 새 broadcast 계약이 필요해지면 선행에 RC-W03을 더한다. 분할 경계 실측([RC-D029](decisions.md#1-확정-결정)). 결정: [RC-D026](decisions.md#1-확정-결정)~[RC-D039](decisions.md#1-확정-결정) | #280 | 완료(PR #284) |
| RC-W05 | RC-BE-04 | R-07, R-09 | recording | 파일 마감 확인, MP4 병합(재인코딩 없음, [RC-D021](decisions.md#1-확정-결정)), 재생 검증, 유실·손상 판정, 타임라인 저장 | RC-W04 | 쓰는 중인 파일을 처리하지 않음. 무송출과 손상을 구분하고 불완전 영상은 공개 대상에서 제외. 타임라인이 정한 오차 안. FFmpeg 실패·시간 초과 뒤 재처리 가능. 영상 패킷까지 확인하는 필수 트랙 검증(근거: [POC 4장](../testing/poc-recording.md#4-코덱과-녹화-트랙)). FFmpeg 동시 실행 제한, 시간 초과·취소·Backend 종료 때 프로세스 정리, 불완전한 결과 처리([RC-D022](decisions.md#1-확정-결정)). FFmpeg를 실행할 때 인자를 안전하게 전달(파일 이름·경로 검증은 RC-W04, [RC-D015](decisions.md#1-확정-결정) (4)). 수집에서 넘겨받는 기준은 [module.md 2.4절](module.md#24-후처리rc-be-04가-지킬-기준). 후처리 직전 파일 마감 재확인([RC-D033](decisions.md#1-확정-결정)), 경계 미확정 파일은 병합하지 않음([RC-D034](decisions.md#1-확정-결정)), 병합 전 디스크 여유 확인과 동시 실행 수의 관계([RC-D030](decisions.md#1-확정-결정)), 한도를 크게 넘긴 영상의 처리([RC-D031](decisions.md#1-확정-결정)), 실제 파일 길이로 누적 시간을 다시 계산하고 넘친 영상을 처리([RC-D036](decisions.md#1-확정-결정) (7)). 결정: [RC-D040](decisions.md#1-확정-결정)~[RC-D050](decisions.md#1-확정-결정) | #285 | 완료(PR #286) |
| RC-W06 | RC-BE-05 | R-08 | recording | S3 호환 Storage 클라이언트, 분할 업로드, 업로드 확인, 공개 전환, 로컬 파일 정리, 전체 용량 보호 | RC-W05 | 업로드 성공 직후 DB 반영 실패에도 재실행 결과가 같음. 서버 장애·작업 취소 뒤 복구, 끝나지 않은 분할 업로드 정리. 이어 올리기는 실측으로 결정. Storage 호출 중 DB 트랜잭션 없음. SeaweedFS 자동 테스트, R2 수동 결과 기록(POC에서 넘긴 [R2 재확인 항목](../testing/poc-recording.md#12-제약과-미검증) 포함). 업로드한 원본을 지우기 직전 파일 마감 재확인([RC-D033](decisions.md#1-확정-결정)). 4GB를 크게 넘는 파일의 업로드와 전체 용량 영향([RC-D044](decisions.md#1-확정-결정)). 결정: [RC-D051](decisions.md#1-확정-결정)~[RC-D057](decisions.md#1-확정-결정) | #287 | 완료(PR #288) |
| RC-W07 | RC-BE-06 | R-13 | recording | 주기 대사, 재시도, 작업 선점, 고착 작업 회수, 녹화 행이 없는 방송 복구 | RC-W03, RC-W06 | 이벤트 유실과 단계별 강제 종료 뒤 복구. 대사 주기보다 긴 중단 뒤 재시작해도 누락 없음. 이벤트와 대사가 동시에 실행돼도 한 번만 처리. 방송 조회의 회차 안에서 상한을 고정하고, 겹쳐 읽는 범위를 넘어 늦게 커밋된 방송도 보완 대사 등으로 복구([BC-D082](../broadcast/decisions.md#1-확정-결정)). Backend 비정상 종료 뒤 남은 FFmpeg의 종료 확인과 결과 파일 회수(강제 종료 없음, [RC-D022](decisions.md#1-확정-결정), [RC-D065](decisions.md#1-확정-결정)). 녹화 중지의 재적용과 중지 설정 제거 실패 복구([RC-D025](decisions.md#1-확정-결정)). 복구할 수 없으면 이유 기록. 경계 미확정의 재판정과 장기 미해결 복구([RC-D034](decisions.md#1-확정-결정)), 방송을 찾을 수 없는 파일의 기록과 경고(자동 삭제 없음, [RC-D033](decisions.md#1-확정-결정), [RC-D063](decisions.md#1-확정-결정)), 처리 실패의 자동 재시도와 보류한 녹화의 재판정([RC-D042](decisions.md#1-확정-결정), [RC-D045](decisions.md#1-확정-결정)), 후처리를 시작한 뒤 발견된 초과 파일을 재시작 뒤에도 찾아 정리([RC-D050](decisions.md#1-확정-결정), RC-T061). 업로드 단계에서 실패한 녹화의 재처리([RC-D053](decisions.md#1-확정-결정)), 공개 뒤 늦은 파일의 재판정과 정리([RC-D054](decisions.md#1-확정-결정)), DB와 객체 목록을 비교한 고아 객체 정리([RC-D056](decisions.md#1-확정-결정)). 결정: [RC-D058](decisions.md#1-확정-결정)~[RC-D068](decisions.md#1-확정-결정) | #291 | 완료(PR #294) |
| RC-W08 | RC-BE-07 | R-10, R-14 | recording | 공개 목록·방송별 조회·상세, 서명 URL 발급, 타임라인 제공, 소유자용 상태·이유 조회, OpenAPI 스냅샷 갱신 | RC-W03, RC-W06 | 공개 조회에는 공개 상태만, 소유자 조회는 비로그인·타인 거부. 삭제·만료된 방송은 이벤트와 관계없이 차단. URL이 녹화 만료를 넘지 않음. 실제 파일이 없으면 정해진 오류로 응답. 내부 경로와 상세 오류 비노출. 명세와 응답 일치. RC-BE-06과 병합 순서에 맞춰 마이그레이션 번호를 정하고, RC-BE-06이 더하는 보류 사유 `BOUNDARY_UNKNOWN`와 소유자 응답의 이유 코드, 결정·테스트 번호의 중복을 병합 전에 확인. 결정: [RC-D080](decisions.md#1-확정-결정)~[RC-D084](decisions.md#1-확정-결정) | #292 | 완료(PR #293) |
| RC-W09 | RC-BE-08 | R-12 | recording | 소유자 삭제, 방송 삭제 연계, 30일 만료, 객체 삭제 재시도, 늦게 생긴 객체 정리, 탈퇴한 방송자의 남은 객체를 만료 뒤 물리 삭제([RC-D067](decisions.md#1-확정-결정) (5)) | RC-W07, RC-W08 | 후처리·업로드·재처리와 겹쳐도 재공개·재생성 없음. 삭제 이벤트 유실과 Storage 장애 뒤에도 최종 정리. 만료 시각부터 즉시 차단. 단독 삭제 때 방송·채팅·댓글 유지. 삭제한 방송의 녹화가 다시 생기지 않음([RC-D027](decisions.md#1-확정-결정)), 삭제 직전 파일 마감 재확인과 삭제된 방송의 남은 파일 정리([RC-D033](decisions.md#1-확정-결정)). 복구 실패로 남은 탈퇴 회원의 객체가 만료 뒤 Storage에서 실제로 지워짐(RC-T084). 이전 Backend로 되돌려도 삭제한 녹화가 다시 공개되지 않음(RC-T091). 결정: [RC-D069](decisions.md#1-확정-결정)~[RC-D076](decisions.md#1-확정-결정) | #297 | 완료(PR #299) |
| RC-W10 | RC-BE-09 | — | **chat** | 특정 시각부터 채팅을 조회하는 기능, 페이지 커서, 인덱스 검토, OpenAPI 스냅샷 갱신 | RC-W00 | 같은 시각의 메시지가 페이지 사이에서 누락·중복되지 않음. 기존 정렬·조회 계약 회귀 통과. 삭제·만료 메시지 제외. 실행 계획으로 인덱스 확인. Recording 의존 없음. 결정: [CH-D080](../chat/decisions.md#1-확정-결정)~[CH-D083](../chat/decisions.md#1-확정-결정) | #279 | 완료(PR #281) |
| RC-W11 | RC-BE-10 | R-14 | recording(broadcast·chat 연계) | 정상·재연결·이벤트 유실·재시작·삭제·만료의 BE 통합 검증 | RC-W07, RC-W08, RC-W09, RC-W10 | 단계별 장애, 경합, 재시도 뒤에도 유효한 결과와 공개 상태가 중복 반영되지 않음(작업의 재실행은 허용). 강제 종료 뒤 DB 상태, 로컬 파일, Storage 객체가 정책대로 복구. 공개 조회와 새 재생 URL의 차단, 소유자 상태를 각각 확인. 처리 시간과 디스크 사용량 기록(60분을 넘는 녹화와 동시 녹화 포함, [POC 12장](../testing/poc-recording.md#12-제약과-미검증)). 실제 50개 동시 송출의 중지 지연과, MediaMTX 재시작 뒤 여러 방송에 중지를 다시 거는 지연을 잰다(RC-T054). 기본 3시간 한도에 닿은 녹화와 자원 사용량을 잰다(RC-T093). 배포 회선 실측(RC-T068)은 넣지 않는다([RC-D086](decisions.md#1-확정-결정)). 소유자 상태 API의 `DELETED` 설명 누락 수정. 모듈 경계 검사 통과. 결정: [RC-D086](decisions.md#1-확정-결정), [RC-D087](decisions.md#1-확정-결정) | #302 | 완료(PR #304) |
| RC-W12 | RC-BE-11 | — | recording | 디코딩 손상의 판정 기준과 손상 구간 제거([RC-U17](decisions.md#2-미결)) | RC-W11 | 손상 위치와 관계없이 같은 기준으로 판정. 손상 구간을 재인코딩 없이 빼고 나머지의 내용과 시각 유지. 분석 실패를 정상으로 보지 않음. 3시간 녹화가 후처리 30분 안(RC-T094~RC-T097). RC-BE-10에서 나온 후속 작업이라 위의 16개에는 들지 않는다. 결정: [RC-D088](decisions.md#1-확정-결정)~[RC-D090](decisions.md#1-확정-결정) | #306 | 완료(PR #309) |

기존 작업(broadcast 계획에서 넘어온 행, [broadcast PROGRESS](../broadcast/PROGRESS.md)):

| ID | 작업 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- |
| RC-W01 | 방송 연계: 녹화 시작·중단·재개·마감, 방송 상세의 다시보기 영역 | broadcast 상태 이벤트 소비([broadcast 원문](../broadcast/source-plan.md) 7장), 이벤트 유실 허용 범위 재검토([BC-U06](../broadcast/decisions.md#2-미결)), 상세 다시보기 영역 연결([BC-D013](../broadcast/decisions.md#1-확정-결정)) | — | 대체(→RC-W04, RC-W05, RC-W07, RC-W09, RC-FE-02. 이벤트 유실 범위는 [RC-D009](decisions.md#1-확정-결정)) |

### Frontend (React)

React 작업은 착수 때 frontend [PROGRESS](../frontend/PROGRESS.md)에 `FE-W##`을 받는다([FE-D091](../frontend/decisions.md#1-확정-결정) (2)). 상태 원본은 [FE recording PROGRESS](../frontend/recording/PROGRESS.md)이고
(RC-FE-01만 [FE streaming PROGRESS](../frontend/streaming/PROGRESS.md)), 이 표는 계획(선행·완료 기준)과 FE-W 링크만 둔다. FE 문서 위치는 [FE-D236](../frontend/decisions.md#1-확정-결정).

| 별칭 | 원안 | 담당 | 작업 | 선행 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| RC-FE-01 | — | **Streaming FE** | H264 우선 송출, 쓸 수 없을 때 기존 코덱으로 송출, 녹화 불가 안내(자동 녹화·공개 안내는 RC-FE-02) | RC-W02 | 지원 기기의 실제 협상 코덱이 H264. 미지원 기기도 라이브가 되고 안내 표시. PC·모바일 송출·시청, 화면 전환, 재연결 회귀 통과. 결정: [FE-D243](../frontend/streaming/decisions.md#1-확정-결정)~[FE-D246](../frontend/streaming/decisions.md#1-확정-결정) | #282 | 완료([FE-W41](../frontend/streaming/PROGRESS.md#1-작업-상태)) |
| RC-FE-02 | R-11 | Recording FE | 다시보기 목록·상세·MP4 플레이어, 방송 상세의 다시보기 연결([BC-D013](../broadcast/decisions.md#1-확정-결정)), 서명 URL 재발급, 송출 화면의 자동 녹화·공개 안내([FE-D235](../frontend/streaming/decisions.md#1-확정-결정)) | RC-W08 | 재생·일시정지·탐색·배속. 공개하는 동안 URL 만료 뒤 같은 위치에서 재생·탐색 복구, 공개 자격을 잃으면 복구하지 않음. 만료 전 재발급 검토([POC 10장](../testing/poc-recording.md#10-storage)). 녹화와 공개 전환이 준비된 상태에서 자동 녹화·공개 안내 표시. 없음·만료·삭제는 공개 계약이 구분하는 범위에서만 표시. 일부 녹화 표시. 댓글 미표시. 결정: [FE-D247](../frontend/recording/decisions.md#1-확정-결정)~[FE-D251](../frontend/recording/decisions.md#1-확정-결정), [FE-D252](../frontend/streaming/decisions.md#1-확정-결정)(자동 녹화·공개 안내) | #295 | 완료([FE-W42](../frontend/recording/PROGRESS.md#1-작업-상태)) |
| RC-FE-03 | R-12 | Recording FE | 방송자용 처리 상태, 녹화 불가·공개 보류 이유, 만료일 표시, 다시보기 삭제 | RC-W09, RC-FE-02 | 소유자에게만 상태와 삭제 기능 표시. 내부 오류 대신 정해진 이유만 안내. 삭제 전에 복구할 수 없음을 알리고 삭제 뒤 목록·상세가 일관됨. 결정: [FE-D258](../frontend/recording/decisions.md#1-확정-결정)~[FE-D263](../frontend/recording/decisions.md#1-확정-결정), [BC-D086](../broadcast/decisions.md#1-확정-결정)(JSP 진입 링크) | #301 | 완료([FE-W44](../frontend/recording/PROGRESS.md#1-작업-상태)) |
| RC-FE-04 | — | Recording FE(Chat 화면 재사용) | 타임라인 기반 Chat Replay, 시각 기준 조회, 탐색·일시정지·배속 대응, 중단 구간·후원 메시지 표시, 만료 가능성 안내 | RC-W10, RC-FE-02 | 구간 경계에서 메시지 중복·누락 없음. 뒤따르는 영상이 없는 구간의 채팅 제외. 빠른 탐색 때 늦은 응답이 섞이지 않음. 채팅 없음·조회 실패·만료 가능성 구분. 채팅 조회 실패에도 영상 재생. 채팅 조회가 503 `CHAT_HISTORY_BUSY`([CH-D083](../chat/decisions.md#1-확정-결정))여도 영상은 계속 재생하고 과도한 자동 재시도를 하지 않음. 결정: [FE-D253](../frontend/recording/decisions.md#1-확정-결정)~[FE-D257](../frontend/recording/decisions.md#1-확정-결정) | #298 | 완료([FE-W43](../frontend/recording/PROGRESS.md#1-작업-상태)) |
| RC-FE-05 | R-14 | Recording FE(전체 통합) | 방송 → 재연결 → 종료 → 다시보기 → Chat Replay → 삭제 E2E, PC·Android 실기기와 R2 수동 회귀, 완료 판정 | RC-W11, RC-FE-01, RC-FE-02, RC-FE-03, RC-FE-04, [ST-W20](../streaming/PROGRESS.md). 여기까지가 착수 선행이고, RC-BE-11(#306)은 최종 검증과 완료 판정의 선행이다([FE-D264](../frontend/recording/decisions.md#1-확정-결정) (1)) | 자동 E2E 통과. PC 송출 녹화와 모바일 송출 녹화를 각각 재생 확인. 실기기에서 영상·음성·채팅 동기화 확인. R2 재생·탐색 확인. 미검증 항목(iOS Safari 등)을 기록하고 모듈 완료 판정([RC-D020](decisions.md#1-확정-결정)). 결정: [FE-D264](../frontend/recording/decisions.md#1-확정-결정)~[FE-D268](../frontend/recording/decisions.md#1-확정-결정) | #308 | 완료([FE-W45](../frontend/recording/PROGRESS.md#1-작업-상태)) |

완료 판정([RC-D020](decisions.md#1-확정-결정), [FE-D264](../frontend/recording/decisions.md#1-확정-결정)): 2027-01-02에 자동 E2E, R2, PC·Android 실기기 검증이 통과해([실행 기록](../frontend/recording/regression-log.md)) Recording의 기능 구현과 통합 검증을 마쳤고, PR #310 병합으로 **Recording 모듈을 완료로 표시한다**. iOS Safari는 미검증이고, 운영 배포 전에 확인할 것은 [3.11](#311-첫-aws-배포-때)에 남는다.

## 2. 차단 요소

없음. RC-W06의 R2 확인(사용자가 만든 R2 계정과 버킷 필요)은 해소됐다. 2026-12-29에 실제 R2로 확인했다([regression-log](regression-log.md)의 RC-BE-05 기록, RC-T018·RC-T020·RC-T067). R2 인증정보는 계속 환경변수로만 받는다([RC-D020](decisions.md#1-확정-결정)).

## 3. 배포 전 확인

녹화(`V20261227_5`)를 처음 넣거나, 녹화가 없던 버전(이전 버전, `bbb5934`까지)으로 되돌리거나, Backend가 오래 멈췄을 때 지킨다. 근거는 [RC-D039](decisions.md#1-확정-결정), 실제로 확인한 범위는 [regression-log](regression-log.md) 2026-12-28이다.

**이전 Backend와 새 MediaMTX를 함께 띄우지 않는다.** 라이브는 정상이고 파일도 쌓이지만 한도와 디스크 보호가 없다. 이전 Backend는 새 DB에서도 기동하므로(Flyway WARN만 남는다) DB가 막아 주지 않는다.

명령은 저장소 루트의 Git Bash 기준이다. `DC`는 `docker compose -p yhs-streaming -f infrastructure/docker/streaming/compose.yml`이고, 이전 버전의 Compose는 그 커밋을 푼 다른 폴더에서 실행한다. 이 절차는 기본 구성(`yhs-streaming`)만 다룬다. 실기기 구성은 녹화 연결을 확인하는 검사가 없고, Caddy를 멈추면 `/api`와 시청 접속까지 막혀 그대로 쓸 수 없다(절차 없음, 미검증).

### 3.1 처음 배포

0. **준비한다.** 녹화 폴더를 만들고, Backend 환경과 새 Compose의 `.env`에 `RECORDING_ROOT`와 `RECORDING_MEDIAMTX_HOOK_SECRET`을 넣는다. 새 Compose는 이 값이 없으면 `stop`도 실패해 입구를 닫지 못한다. 롤백에 쓸 이전 버전의 Backend 실행 파일과 Compose 폴더도 준비하고, 그 폴더에 기존 `.env`를 복사한다(`.env`는 Git에 없다). 이전 Compose의 `config -q`가 성공하는지 본다.
1. **입구를 닫는다.** `$DC stop caddy`. WHIP(8889)는 호스트에 열려 있지 않아 새 송출이 모두 막힌다. 이 PC에서만 확인했고, 다른 기기로는 확인하지 않았다. 이미 연결된 송출은 끊기지 않는다. 방화벽의 8443 규칙에는 기대지 않는다.
2. **진행 중인 방송이 끝나기를 기다린다.** `SELECT id FROM broadcasts WHERE status IN ('LIVE','INTERRUPTED');`가 0행이어야 한다. 기다리지 못하면 나온 ID를 적어 둔다. 이 방송은 배포 앞뒤로 녹화가 비고, 비었다는 표시가 남지 않는다(3.4).
3. 이전 Backend를 종료하고 새 Backend를 기동한다. MediaMTX는 아직 바꾸지 않는다.
4. **Backend를 확인한다.**
   - 기동 로그에 `녹화 디스크 판정 변경: 신규 제한=null, 진행 중 중지=null, 여유 바이트=…`가 있다. 디스크 검사기가 돌았고 여유가 충분하다는 뜻이다. 값이 `DISK_LOW`면 공간부터 확보한다. 이 줄이 없으면 검사기가 꺼졌거나(`RECORDING_INSPECTION_ENABLED`) 폴더를 읽지 못한 것이다.
   - 로그에 `RECORDING_ROOT가 없다`와 `녹화 검사 실행 실패`가 없다.
   - Backend에 준 `RECORDING_ROOT`와 Compose `.env`의 값이 같은 폴더다.
5. **검사를 통과할 때만 적용한다.** `bash infrastructure/docker/streaming/smoke.sh --preflight && STREAMING_LAN_IP=mediamtx $DC up -d mediamtx`
   - `STREAMING_LAN_IP=mediamtx`는 6번까지만 쓰는 값이다. 테스트 송출이 Compose 네트워크 안에서 MediaMTX로 바로 연결되게 해, 컨테이너에서 이 PC의 LAN IP로 연결되지 않아도 확인할 수 있다. 명령 앞에만 붙이고 `.env`는 바꾸지 않는다.
6. **입구를 닫은 채 확인한다.** 테스트 계정으로 송출 준비를 호출해 받은 자격증명을 환경변수 `SMOKE_PUBLISH_CREDENTIAL`·`SMOKE_PUBLISH_PATH_ID`로 넘기고 `STREAMING_LAN_IP=mediamtx bash infrastructure/docker/streaming/smoke.sh --closed`를 실행한다. 자격증명이 없거나 이미 녹화가 있는 방송이면 녹화 폴더 일치를 확인하지 못하므로 실패한다. 실패하면 입구를 닫아 둔 채 3.2로 가고, 다시 할 때는 새 방송을 쓴다.
7. **입구를 열고 자동 검사를 한다.** 6번이 통과한 뒤에만 `$DC up -d`를 한다. `.env`의 실제 LAN IP로 MediaMTX가 다시 만들어지고 Caddy가 켜진다. 이때부터 사용자도 송출할 수 있으므로 바로 검사한다. 6번에 쓴 방송은 끝내고 새 방송의 자격증명을 넘겨 `smoke.sh`를 실행한다.
   - FAIL 0, SKIP 0이면 배포를 마친다.
   - FAIL이 있으면 **먼저 입구를 닫는다**(`$DC stop caddy`). FAIL이 "정상 자격증명 WHIP 송출 실패" 하나뿐이면 컨테이너가 LAN IP로 연결하지 못한 것일 수 있어 8번으로 간다. FAIL이 "이미 녹화가 있는 방송이거나…" 하나뿐이면 `$DC up -d`로 다시 열고 새 방송으로 7번을 다시 한다. 그 밖의 FAIL은 3.2로 간다.
   - 자격증명을 넘기지 않아 SKIP이 있으면 입구를 연 채 8번으로 간다.
8. **입구가 열린 상태에서 브라우저로 확인한다.** 7번에서 Caddy를 거친 송출을 확인하지 못했을 때만 한다. Caddy가 멈춰 있으면 브라우저는 접속할 수 없다.
   - 닫았으면 `$DC up -d`로 다시 열고, 자격증명 없이 `smoke.sh`를 실행해 FAIL 0인지 본다. FAIL이면 닫고 3.2로 간다.
   - 화면은 이 Caddy로 미디어를 보내는 서비스 화면을 쓴다([실미디어 E2E 환경](../frontend/streaming/test-spec.md#3-실미디어-e2e와-실기기-확인)의 Vite 프록시 구성). `https://localhost:8443`의 테스트 페이지는 자격증명을 보내지 않아 송출이 거부된다.
   - 새 방송을 브라우저로 송출하고 시청한 뒤 끝낸다. `$DC logs mediamtx`에 그 방송의 `record-signal: event=complete path=live/<송출 경로 식별자> … result=ok`가 있어야 한다.
   - 송출, 시청, 녹화 완료 가운데 하나라도 확인하지 못하면 바로 `$DC stop caddy`로 닫고 3.2로 간다.

입구를 닫으면 새 송출만 막힌다. 열려 있던 동안 연결된 송출은 이어지고, 롤백에서 MediaMTX를 중지할 때 끊긴다.

| 확인 | 보장하는 것 | 보장하지 않는 것 |
| --- | --- | --- |
| `--preflight` | 그 시점의 Backend가 녹화 Hook을 받고, 비밀이 맞고, 틀린 비밀을 거부하고, 경로로 방송을 찾는 DB 조회까지 응답한다 | 디스크 검사기 실행, 녹화 폴더 일치, 녹화 저장, 통과한 뒤의 Backend 중단이나 롤백 |
| 기동 로그 | 첫 디스크 검사를 했고 그때 여유가 기준 이상이었다 | 그 뒤로도 검사가 계속된다는 것 |
| `--closed` | 테스트 송출한 방송의 녹화 완료 Hook을 Backend가 받았다(다른 방송의 완료는 세지 않는다). 완료 Hook은 Backend가 자기 폴더에서 파일을 찾아야 받으므로 두 폴더가 같다 | Caddy(HTTPS)를 거친 송출, 실제 LAN IP로 오가는 미디어, 다른 기기의 접속, 한도와 디스크 중지의 실제 동작 |
| 전체 `smoke.sh`(자격증명 있음) | 이 PC의 컨테이너가 Caddy와 LAN IP를 거쳐 송출하고, 그 녹화의 완료 Hook을 Backend가 받았다 | 다른 기기의 접속과 방화벽, 브라우저 송출 |
| 브라우저 확인(8번) | 그 브라우저가 Caddy를 거쳐 송출·시청하고 녹화가 완료됐다 | 확인하지 않은 기기와 브라우저 |

### 3.2 단계별 실패와 롤백

| 실패한 곳 | 송출 입구 | 되돌리는 순서 |
| --- | --- | --- |
| 3.1의 3~5, 새 MediaMTX를 아직 한 번도 적용하지 않았을 때 | 닫혀 있다. 이전 Backend로 되돌린 뒤 연다 | 새 MediaMTX를 적용하지 않는다. 새 Backend 종료 → 이전 Backend 기동 → 입구 열기(`$DC start caddy`). MediaMTX는 이전 그대로다 |
| 3.1의 3~5, 새 MediaMTX가 이미 적용됐을 때(다시 하는 중) | 닫아 둔다. 위 행처럼 이전 Backend를 켜고 열면 안 된다 | 원인을 고쳐 다시 하거나 아래 롤백을 한다 |
| 3.1의 5(적용 명령 실패) | 닫아 둔다 | 원인(폴더 없음, `.env` 누락)을 고쳐 다시 적용하거나 아래 롤백을 한다 |
| 3.1의 6 | 닫아 둔다 | 원인을 고쳐 5번부터(Backend 설정을 고쳤으면 3번부터) 새 방송으로 다시 하거나 아래 롤백을 한다. `.env`만 고치고 5번을 건너뛰면 컨테이너는 이전 폴더를 그대로 쓴다 |
| 3.1의 7~8 | 열려 있으므로 먼저 `$DC stop caddy`로 닫는다 | 원인을 고쳐 5번부터 다시 하거나 아래 롤백을 한다. 둘 다 MediaMTX가 다시 만들어지거나 멈춰 연결된 송출이 끊긴다 |

**롤백**은 MediaMTX부터 한다.

1. 이전 Compose 폴더에 `.env`가 있는지 확인한다. 입구를 닫고 3.1의 2번처럼 진행 중인 방송을 확인한다. Backend가 멈춰 있으면 방송 상태가 바뀌지 않으므로 기다리지 않고 ID만 적는다.
2. 새 MediaMTX를 중지한다(`$DC stop mediamtx`). 연결된 송출이 모두 끊긴다.
3. 새 Backend를 종료하고 이전 Backend를 기동한다.
4. 이전 Compose로 MediaMTX만 띄우고(`up -d mediamtx`), Control API의 `/v3/config/pathdefaults/get`이 `"record":false`인지 본다. `true`면 입구를 열지 않는다.
5. 이전 Compose의 `up -d`로 입구를 연다.

녹화 폴더, `recordings`·`recording_segments`, Flyway 이력은 지우지 않는다. 다시 올릴 때는 3.1을 처음부터 한다.

### 3.3 Backend 장기 중단

Backend가 없으면 새 송출은 거부되지만 **이미 연결된 송출은 보호 없이 계속 녹화된다.**

1. 새 Backend를 복구한다. 복귀하면 진행 중인 녹화를 이어서 보고, 행이 없던 LIVE 방송도 찾는다. 파일이 끊기지 않으므로 녹화에 공백이 없다.
2. 새 Backend를 곧 고칠 수 없으면 3.2의 롤백을 한다. 송출이 한 번 끊기고, 그 뒤의 라이브는 녹화 없이 유지된다. 이전 Backend만 먼저 켜지 않는다.
3. **최후의 비상 조치:** 1과 2를 할 수 없고, 연결된 송출이 계속 녹화 중이고, 공유 디스크의 여유가 진행 중 녹화의 중지 기준([RC-D030](decisions.md#1-확정-결정)) 미만이면서 계속 줄 때만 `$DC stop mediamtx`를 한다. 모든 라이브가 끊긴다. 디스크가 가득 차면 DB와 OS까지 멈춰 라이브도 함께 잃기 때문에 두는 예외이고, 녹화 용량이 부족하다는 이유만으로는 하지 않는다. 앱이 자동으로 하지도 않는다. 복구는 입구를 닫은 채 디스크 여유를 확보한 뒤 3.1의 3~8로 한다.

공통 녹화 설정(`pathdefaults`의 `record`)을 Control API로 껐다가 켜지 않는다. 라이브는 유지되지만 송출 중이던 방송이 중간을 비운 채 같은 녹화로 이어지고, 비었다는 표시 없이 수집이 끝난다.

### 3.4 녹화가 비는 방송

배포나 롤백을 하는 동안 끝나지 않은 방송은 녹화의 앞, 중간, 뒤가 빌 수 있다. 수집은 이를 알아채지 못한다. 후처리(RC-BE-04)가 송출 관찰로 판정하지만, 관찰이 없던 시간은 모름이라 5초나 누적 30초를 넘어야 보류된다. 적어 둔 방송 ID는 보류 사유와 `recording_gaps`를 확인한 뒤에만 정상 녹화로 본다([module.md 2.3](module.md#23-한계)).

### 3.5 녹화 폴더를 다른 디스크로 옮길 때

DB에는 녹화 루트 아래의 상대 경로만 있고 루트는 하나다. 그래서 **폴더 전체만** 옮긴다. 일부만 옮기면 수집 중인 녹화는 등록된 파일이 없어 끝나지 않는다. 수집을 끝낸 녹화는 주기 검사가 보지 않아 병합할 때에야 드러난다. 정리를 기다리던 초과 파일은 삭제된 것으로 기록되고, 등록되지 않은 파일은 RC-BE-06의 대사가 찾지 못한다.

1. 입구를 닫고 3.1의 2번처럼 진행 중인 방송이 끝나기를 기다린 뒤 MediaMTX와 Backend를 중지한다. 기다리지 않으면 라이브가 끊긴다.
2. 구조와 수정 시각을 유지해 복사한다(`cp -a`). 파일의 이름, 크기, 수정 시각이 모두 같은지 대조한다. 수정 시각은 마이크로초까지 같아야 한다. 앱이 마이크로초로 비교해, 다르면 수집 중인 녹화는 바뀐 파일로 보고 다시 확인하고, 수집을 끝낸 녹화는 병합 전 확인에서 어긋난다. 마이크로초를 저장하지 못하는 파일 시스템으로는 옮기지 않는다.
3. Backend와 Compose의 `RECORDING_ROOT`를 함께 바꾼다. 안쪽 폴더를 링크로 대신하지 않는다. 링크는 거부된다.
4. 3.1의 3~8을 한다.
5. 원본은 새 위치에서 확인이 끝난 뒤 따로 정리한다.

### 3.6 후처리(`V20261229_1`)를 넣고 되돌릴 때

DB는 열과 테이블을 더하기만 한다. 되돌릴 때 DB·원본 파일·`processed` 폴더를 고치거나 지우지 않는다. 실제로 확인한 범위는 [regression-log](regression-log.md) 2026-12-29다.

**넣기**: Backend에 `RECORDING_FFMPEG_PATH`·`RECORDING_FFPROBE_PATH`(8.1.x)를 정하고 Backend만 바꾼다. MediaMTX 설정은 그대로다. 로그의 "FFmpeg 8.1.x를 확인했다"를 본다. 경로가 틀리면 라이브와 수집은 그대로 돌고 후처리만 멈춘다. 배포 전에 수집을 끝낸 녹화도 오래된 것부터 처리한다.

**후처리만 멈추기**: `RECORDING_POSTPROCESS_ENABLED=false`로 재기동한다. 되돌리기보다 먼저 쓴다.

**되돌리기(RC-BE-03 버전, `90a5c9b`)**

1. 새 Backend를 정상 종료한다. 처리 중이던 녹화는 `RECORDING`으로 돌아가고 임시 파일이 지워진다. 강제로 죽었으면 `PROCESSING`과 임시 파일이 남는데, 그대로 둔다.
2. 이전 Backend를 기동한다. Flyway WARN 1줄이 남는 것이 정상이다. 새 녹화의 수집·한도·디스크 보호는 그대로 동작한다.
3. 이전 Backend는 새 상태(`PROCESSING`·`PROCESSED`·`WITHHELD`·`FAILED`)를 읽지 못한다. 주기 검사 대상에는 이 상태가 들어가지 않아 다른 녹화에 영향이 없지만, 그 녹화에 늦게 온 Hook은 500을 받고 최대 10회 재전송 뒤 끝난다.
4. 다시 올리면 그동안 모인 녹화를 이어서 처리한다. 되돌린 동안은 송출 관찰이 없어 그 시간은 모름이다.

더 이전(녹화가 없던 버전)으로 되돌릴 때는 이 절의 1을 한 뒤 3.2를 따른다.

### 3.7 업로드와 공개(`V20261229_2`)를 넣고 되돌릴 때

실제로 확인한 범위는 [regression-log](regression-log.md)의 RC-BE-05 기록이다.

**넣기**: 버킷을 만들고 Backend에 `RECORDING_STORAGE_ENDPOINT`·`_BUCKET`·`_ACCESS_KEY`·`_SECRET_KEY`를 넣은 뒤 Backend만 바꾼다. 네 값이 모두 비면 업로드와 로컬 정리를 하지 않는다. 일부만 있거나 형식이 틀리면 기동할 때 "Storage 설정이 없거나 잘못돼 업로드하지 않는다"는 오류를 한 번 남기고, 이때는 30분마다 확인하지 않는다. 형식은 맞지만 키, 권한, 버킷, 호스트 이름, 인증서가 틀리면 "Storage 설정을 확인해야 한다"는 오류를 남기고 30분마다 한 번 확인한다. 연결이 거부되는 주소(포트가 틀린 경우 등)는 일시 장애로 보고 "업로드를 N분 뒤에 다시 한다"를 남긴다. 어느 경우든 환경변수를 고쳤으면 재기동한다.

- **환경마다 다른 버킷을 쓴다.** 기동할 때와 하루 한 번, 그 버킷에서 끝나지 않은 다시보기 업로드를 모두 취소한다. 두 Backend가 한 버킷을 쓰면 서로의 업로드를 끊는다.
- 이 버전 전에 후처리를 마친 `PROCESSED`는 해시가 없어 올리지 않는다. `FAILED`(단계 `UPLOAD`)로 남기고 파일을 지우지 않는다. RC-BE-06부터는 바로 한 번, 그 뒤 정해진 간격으로 다시 처리한다([RC-D059](decisions.md#1-확정-결정)).

**업로드만 멈추기**: 네 값을 비우고 재기동한다. 되돌리기보다 먼저 쓴다. 이미 공개한 다시보기와 용량 판정은 그대로다. **로컬 정리도 함께 멈춘다.** 설정을 되돌려 재기동할 때까지, 올리기를 기다리는 녹화와 공개했지만 정리를 마치지 못한 녹화의 원본과 병합 결과가 디스크에 남으므로 여유를 확인한다.

**되돌리기(RC-BE-04 버전, `89cf96c3`)**

이전 Backend는 중지 이유 `STORAGE_LIMIT`을 읽지 못한다. 수집이 끝나지 않은 녹화에 하나라도 있으면 **주기 검사와 송출 관찰이 매번 실패해 모든 녹화의 한도와 디스크 보호가 멈춘다.** 라이브는 정상이고 새 녹화의 행도 생기므로 겉으로 드러나지 않는다. 그래서 순서를 지키고 아래 확인을 통과한 뒤에만 켠다([RC-D057](decisions.md#1-확정-결정)).

1. 새 Backend를 정상 종료하고 **완전히 끝난 것을 확인한다.** 살아 있으면 SQL을 실행한 뒤에 `STORAGE_LIMIT`을 다시 넣을 수 있다. 프로세스가 없고, 자동 재시작이 꺼져 있고, 아래 결과가 `0`이어야 한다. DB 도구를 열어 두었으면 닫고 센다. 올리던 업로드는 취소되고 녹화는 `PROCESSED`로 남는다.

   ```bash
   # 접속 정보는 PGHOST·PGPORT·PGDATABASE·PGUSER·PGPASSWORD로 준다. 2번과 3번도 같은 셸에서 한다
   ask() { psql -X -v ON_ERROR_STOP=1 -qAt -c "$1"; }
   ask "SELECT count(*) FROM pg_stat_activity
     WHERE datname = current_database() AND usename IS NOT NULL AND pid <> pg_backend_pid()"
   ```

2. 이유를 바꾼다. 원래 이유는 사라지므로 출력된 `id`를 적어 둔다. 종료 코드가 0이 아니면 바뀐 것이 없다. 원인을 고쳐 다시 한다.

   ```bash
   ask "UPDATE recordings SET stop_reason = 'DISK_LOW'
     WHERE stop_reason = 'STORAGE_LIMIT' AND (ingest_finished_at IS NULL OR stop_config_removed_at IS NULL)
     RETURNING id"; echo "종료 코드 $?"
   ```

3. 남은 행을 센다. 접속 실패나 SQL 오류는 0건이 아니다. **"0건 확인"이 나올 때만 이전 Backend를 켠다.**

   ```bash
   if ! left=$(ask "SELECT count(*) FROM recordings
     WHERE stop_reason = 'STORAGE_LIMIT' AND (ingest_finished_at IS NULL OR stop_config_removed_at IS NULL)")
   then echo "조회 실패: 켜지 않는다"
   elif [ "$left" = 0 ]; then echo "0건 확인: 이전 Backend를 켠다"
   else echo "남은 행 $left: 켜지 않는다"; fi
   ```

4. 이전 Backend를 기동한다. Flyway WARN 1줄이 남는 것이 정상이다. 전체 용량 제한과 업로드는 없다.
5. 녹화 검사가 실제로 도는지 본다. 녹화 행이 생긴 것은 증거가 아니다.
   - 기동 뒤 1분 동안 로그에 "녹화 검사 실행 실패"와 "송출 관찰 실행 실패"가 없다.
   - 송출 중인 녹화의 마지막 관찰 시각이 약 10초마다 늘어난다. 20초 간격으로 두 번 본다. 송출이 없으면 테스트 방송을 하나 송출한다.

     ```bash
     ask "SELECT r.broadcast_id, max(o.ended_at) FROM recordings r LEFT JOIN recording_observations o ON o.recording_id = r.id
       WHERE r.ingest_finished_at IS NULL GROUP BY 1"
     ```

   - 그 방송이 끝나면 "녹화 수집 완료: broadcastId=…" 로그가 남고 `ingest_finished_at`이 채워진다. 앞의 둘은 고장을 빨리 찾는 확인이고, 주기 검사가 끝까지 돈 증거는 이것이다.

   하나라도 어긋나면 2번과 3번을 다시 한다. 이전 Backend가 켜진 채로 해도 되고, 재기동 없이 다음 검사부터 돌아온다. 그래도 어긋나면 새 Backend로 되돌린다.
6. 이전 Backend는 상태 `PUBLISHED`와 실패 단계 `UPLOAD`(`FAILED`로 남은 녹화)도 읽지 못한다. 주기 검사 대상이 아니라 다른 녹화에는 영향이 없고, 그 녹화에 늦게 온 Hook만 500을 받는다. 최대 10회 재전송이 끝나면 되돌린 동안에는 그 파일을 처리할 수 없다. `PROCESSED`는 읽을 수 있어, 늦은 파일이 나타나면 결과가 무효가 된다.
7. 다시 올리면 기다리던 `PROCESSED`를 이어서 올린다. **되돌린 기간에 이전 Backend가 후처리한 결과는 해시가 없어** 위의 "넣기"와 같이 `FAILED`(단계 `UPLOAD`)가 된다.

공개하면서 지운 로컬 원본과 병합 결과는 되돌려도 돌아오지 않는다. 공개한 영상은 Storage에만 있으므로 되돌릴 때 버킷을 지우지 않는다.

### 3.8 다시보기 조회(`V20261230_2`)를 넣고 되돌릴 때

**넣기**: Backend만 바꾼다. 새 환경변수는 없다. 업로드에 쓰는 Storage 설정을 그대로 쓰고, 비어 있으면 목록과 상세는 되고 재생 URL만 503이다. 이전 버전이 공개한 녹화에는 방송 종료 시각이 없어, 기동 뒤 채워질 때까지 목록에 나오지 않는다. 채우기는 기동을 기다리게 하거나 실패시키지 않는다([RC-D081](decisions.md#1-확정-결정)).

**채워졌는지 확인하기**

1. 로그에 "공개 녹화의 방송 종료 시각을 채웠다: filled=…, remaining=…, failedBatches=…"가 있다. 채울 것이 없었으면 남지 않는다.
2. 남은 대상을 본다.

   ```sql
   SELECT id, broadcast_id FROM recordings WHERE status = 'PUBLISHED' AND broadcast_ended_at IS NULL ORDER BY id;
   ```

3. `failedBatches`가 0인데 남은 행은 삭제된 방송이거나 종료 시각을 받지 못한 방송이다. 삭제된 방송은 공개하지 않는 것이 맞으므로 그대로 둔다. 방송 화면이 열리는데 남아 있으면 비정상이므로 원인을 찾는다. 값을 SQL로 직접 넣지 않는다.
4. `failedBatches`가 0이 아니거나 "방송 종료 시각 채우기 실패"가 있으면 1분부터 30분까지 간격을 늘려 스스로 다시 한다. DB 상태를 고친 뒤 바로 다시 하려면 재기동한다. 이미 채운 값은 바뀌지 않는다.

**되돌리기(RC-BE-05 버전)**: `V20261230_3`까지 넣었다면 3.9의 되돌리기를 먼저 한다. 건너뛰면 이전 Backend가 보존한 파일을 지울 수 있다. 더한 열은 비워 둘 수 있어 이전 Backend가 그대로 쓴다. 조회 API는 없어진다. 그동안 공개한 녹화에는 종료 시각이 없고, 다시 올리면 기동 뒤 채워진다. 이미 발급한 재생 URL은 최대 1시간 유효하다. 이전 버전의 실제 기동은 확인하지 않았다.

### 3.9 대사와 재시도(`V20261230_3`·`V20261230_4`)를 넣고 되돌릴 때

실제로 확인한 범위는 [regression-log](regression-log.md)의 RC-BE-06 기록이다.

**넣기**: Backend만 바꾼다. 새 환경변수는 없다. 기동하면 지난 30일의 끝난 방송과 녹화 폴더 전체를 한 번 맞춰 보고, 실패로 남아 있던 녹화를 바로 한 번 다시 처리한다. 밀린 병합이 많으면 그동안 디스크와 CPU를 쓴다. Storage의 객체 목록은 업로드를 마친 뒤에 읽는다.

- 기동 뒤 `SELECT * FROM recording_reconciliations WHERE resolved_at IS NULL`에 `NO_FILE`이 많으면 `RECORDING_ROOT`를 잘못 지정한 것일 수 있다.
- **환경마다 DB와 버킷을 짝지어 쓴다.** 객체 장부는 DB에 있다. DB를 복제해 같은 버킷에 연결하면 다른 환경의 객체를 지울 수 있다([RC-D064](decisions.md#1-확정-결정) (7)).

**대사만 멈추기**: `recording.reconcile.enabled=false`(환경변수 `RECORDING_RECONCILE_ENABLED=false`)로 재기동한다. 방송·폴더 대사와 그 안에서 하는 초과 파일 삭제, 이벤트 없이 삭제된 방송의 확인, 종료 시각 채우기, 늦은 파일의 정리([RC-D070](decisions.md#1-확정-결정)~[RC-D074](decisions.md#1-확정-결정))가 멈춘다. 재시도, 남은 임시 파일의 정리, 객체 대사는 계속한다. 객체 대사까지 멈추려면 Storage 값 네 개를 비운다(3.7, 업로드도 멈춘다).

**되돌리기(RC-BE-05 버전 `c2a8199`, RC-BE-07 버전 `abb2004d`)**

실제 되돌리기는 `V20261230_4`를 넣기 전에 RC-BE-05 버전으로만 확인했다. RC-BE-07 버전도 강제로 정한 경계와 새 보류 사유를 모르므로 절차가 같다. `V20261230_4`의 정리 권한은 비워 둘 수 있는 열이라 되돌릴 것이 없다. 권한을 얻은 뒤 보류된 녹화의 남은 파일은 이전 Backend가 지우지 않고, 다시 올리면 이어서 지운다.

이전 Backend는 강제로 정한 경계(`boundary_forced`)를 모른다. 증명할 수 없어 남긴 파일을 초과 파일로 보고, 그 방송에 늦은 파일이 하나라도 오면 **남긴 파일까지 지운다.** 기동과 다른 기능은 정상이라 겉으로 드러나지 않는다. 그래서 켜기 전에 그 녹화를 이전 버전이 아는 "경계 미확정"으로 되돌린다.

1. 새 Backend를 끝내고 DB 연결이 0인지 확인한다(3.7의 1번과 같다. `ask`도 거기서 정의한 것이다). 병합 중이던 ffmpeg가 남아 있으면 끝날 때까지 기다린다. 이전 Backend는 남은 ffmpeg의 쓰기량을 디스크 여유에서 빼지 않는다.
2. 되돌린다. 출력된 `id`를 적어 둔다. 종료 코드가 0이 아니면 바뀐 것이 없다. 원인을 고쳐 다시 한다.

   ```bash
   ask "BEGIN;
     UPDATE recordings SET status = 'RECORDING', boundary_state = 'UNDETERMINED', boundary_order = NULL,
       boundary_forced = false, ingest_finished_at = NULL, stop_config_removed_at = NULL, ingest_hold = NULL,
       hold_reason = NULL, failed_stage = NULL, failed_elapsed_ms = NULL, next_retry_at = NULL,
       process_token = NULL, process_started_at = NULL
     WHERE boundary_forced AND published_at IS NULL RETURNING id;
     UPDATE recordings SET failed_stage = 'INSPECT' WHERE failed_stage = 'INTERRUPTED' RETURNING id;
     COMMIT"; echo "종료 코드 $?"
   ```

3. 남은 행을 센다. **"0건 확인"이 나올 때만 이전 Backend를 켠다.**

   ```bash
   if ! left=$(ask "SELECT count(*) FROM recordings WHERE (boundary_forced AND published_at IS NULL)
     OR failed_stage = 'INTERRUPTED' OR hold_reason = 'BOUNDARY_UNKNOWN'")
   then echo "조회 실패: 켜지 않는다"
   elif [ "$left" = 0 ]; then echo "0건 확인: 이전 Backend를 켠다"
   else echo "남은 행 $left: 켜지 않는다"; fi
   ```

4. 이전 Backend를 켜고 3.7의 5번처럼 검사가 도는지 본다. 되돌린 녹화는 수집이 끝나지 않은 채 기다리고 파일은 남는다.
5. 이전 Backend에는 재시도, 고착 회수, 남은 파일·객체의 정리가 없다. 그동안의 실패와 남은 파일은 다시 올렸을 때 처리한다. 되돌린 녹화의 경계도 그때 다시 정한다.
6. 공개를 내린 녹화(`withdrawn_at`이 있는 `WITHHELD`)에 늦은 파일이 오면 이전 Backend가 `RECORDING`으로 되돌린다. 파일과 객체는 지우지 않는다. 새 Backend는 공개한 적이 있는 녹화를 다시 처리하지 않으므로 다시 올려도 공개되지 않는다(코드로 확인, 실제 기동으로는 미검증).

### 3.10 삭제와 물리 정리(`V20261230_5`)를 넣고 되돌릴 때

실제로 확인한 범위는 [regression-log](regression-log.md)의 RC-BE-08 기록이다.

**넣기**: Backend만 바꾼다. 새 환경변수는 없다. 기동하면 이미 30일이 지난 녹화의 로컬 파일과 객체를 지우기 시작한다. **되돌릴 수 없는 삭제이므로** 처음 기동하기 전에 DB와 버킷, `RECORDING_ROOT`가 서로 맞는지 확인한다. 이벤트 없이 찾는 방송 삭제도 두 번의 확인만으로 지운다([RC-D070](decisions.md#1-확정-결정) (4)).

- 지울 대상을 미리 본다: `SELECT id, broadcast_id, status, broadcast_ended_at FROM recordings WHERE broadcast_ended_at <= now() - interval '30 days'`. 종료 시각이 비어 있는 녹화는 첫 대사가 채운 뒤에 대상이 된다.
- 정리가 밀리는지 본다: `SELECT id, local_purge_failure_count, local_purge_next_at, object_purge_failure_count, object_purge_next_at FROM recordings WHERE local_purge_failure_count + object_purge_failure_count > 0`.

**되돌리기(RC-BE-06 버전 `89a80cc1`)**

지운 녹화는 다시 공개되지 않는다([RC-D076](decisions.md#1-확정-결정)). 이전 Backend가 처리하지 않는 `WITHHELD`이고, DB 제약이 처리·공개 상태로 바꾸는 것을 거부한다. 삭제 시각과 공개 이력도 남는다. DB는 되돌리지 않는다. 더 오래된 버전으로는 확인하지 않았다.

1. 새 Backend를 끄기 전에 수집이 덜 끝난 삭제 녹화가 없는지 본다.

   ```bash
   ask "SELECT count(*) FROM recordings WHERE deleted_at IS NOT NULL AND status = 'RECORDING'"
   ```

   0이 아니면 송출이 끝나고 다음 검사가 돌 때까지 기다린다. 남긴 채 되돌려도 공개되지 않고 다른 녹화의 처리도 계속되지만, 그 녹화마다 약 10초에 한 번 `후처리를 시작하지 못했다` ERROR가 남는다.
2. 3.7의 1번처럼 새 Backend를 끝내고 이전 Backend를 켠다. Flyway는 모르는 버전이 있다는 WARN만 남긴다.
3. 이전 Backend는 삭제 API와 물리 정리가 없다. 지운 녹화의 남은 파일과 객체, 그동안 만료된 녹화는 다시 올렸을 때 지운다. 이전 Backend에서 방송을 삭제한 녹화도 다시 올린 뒤 대사가 찾는다.

### 3.11 첫 AWS 배포 때

아직 하지 않았다. 배포 환경이 생기면 아래를 확인하고 결과를 [regression-log](regression-log.md)에 적는다.

- 배포 회선의 업로드 영향([RC-T068](test-spec.md#1-요구사항과-합격-기준), [RC-D086](decisions.md#1-확정-결정)).
- 프로세스 메모리와 디스크 I/O의 재확인. RC-BE-10의 자원 측정([RC-T093](test-spec.md#1-요구사항과-합격-기준))은 Windows PC의 값이고, 운영 Heap은 정하지 않았다([RC-D087](decisions.md#1-확정-결정) (2)·(3)).
- 독립 디스크 보호([RC-U16](decisions.md#2-미결)). 아직 미결이며, 실제 운영을 시작하기 전에 둘지 정한다.
- 3시간 녹화의 후처리 시간(검사, 병합, 결과 검증, 타임라인 생성)이 30분 안인지([RC-T097](test-spec.md#1-요구사항과-합격-기준), [RC-D045](decisions.md#1-확정-결정) (2)). RC-BE-11의 값은 Windows PC에서 쟀다([regression-log 3장](regression-log.md#3-후처리-비용2027-01-01-rc-t097)).
