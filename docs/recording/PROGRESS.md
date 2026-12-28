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
| RC-W04 | RC-BE-03 | R-02~R-06 | recording(MediaMTX 설정은 streaming과 확인) | 녹화 스키마·상태, MediaMTX 녹화 설정과 볼륨, 전용 Hook, 구간 등록, 방송 매핑, 녹화 불가 이유, 방송당 한도, 로컬 디스크 보호 | RC-W02 | 중복 이벤트·Hook에도 녹화 하나(DB 차원의 중복 생성 방지 포함), 재연결 구간 연결. Hook 실패·한도 초과·디스크 부족에도 라이브 유지. Hook 호출 주체·외부 노출·허용 디렉터리와 실제 경로·방송과 파일 매핑·FFmpeg에 넘길 파일 이름과 경로의 보안 검증([RC-D015](decisions.md#1-확정-결정)). 한도 누적과 재시작 유지([RC-D024](decisions.md#1-확정-결정)). 진행 중 녹화 중지의 의도·결과 구분, 멱등 복구, 재시작 뒤 재적용, 초과 파일 정리, Streaming 설정에 영향 없음([RC-D025](decisions.md#1-확정-결정)). 매핑에 새 broadcast 계약이 필요해지면 선행에 RC-W03을 더한다. 분할 경계 실측([RC-D029](decisions.md#1-확정-결정)). 결정: [RC-D026](decisions.md#1-확정-결정)~[RC-D038](decisions.md#1-확정-결정) | #280 | 진행 중 |
| RC-W05 | RC-BE-04 | R-07, R-09 | recording | 파일 마감 확인, MP4 병합(재인코딩 없음, [RC-D021](decisions.md#1-확정-결정)), 재생 검증, 유실·손상 판정, 타임라인 저장 | RC-W04 | 쓰는 중인 파일을 처리하지 않음. 무송출과 손상을 구분하고 불완전 영상은 공개 대상에서 제외. 타임라인이 정한 오차 안. FFmpeg 실패·시간 초과 뒤 재처리 가능. 영상 패킷까지 확인하는 필수 트랙 검증(근거: [POC 4장](../testing/poc-recording.md#4-코덱과-녹화-트랙)). FFmpeg 동시 실행 제한, 시간 초과·취소·Backend 종료 때 프로세스 정리, 불완전한 결과 처리([RC-D022](decisions.md#1-확정-결정)). FFmpeg를 실행할 때 인자를 안전하게 전달(파일 이름·경로 검증은 RC-W04, [RC-D015](decisions.md#1-확정-결정) (4)). 수집에서 넘겨받는 기준은 [module.md 2.4절](module.md#24-후처리rc-be-04가-지킬-기준). 후처리 직전 파일 마감 재확인([RC-D033](decisions.md#1-확정-결정)), 경계 미확정 파일은 병합하지 않음([RC-D034](decisions.md#1-확정-결정)), 병합 전 디스크 여유 확인과 동시 실행 수의 관계([RC-D030](decisions.md#1-확정-결정)), 한도를 크게 넘긴 영상의 처리([RC-D031](decisions.md#1-확정-결정)), 실제 파일 길이로 누적 시간을 다시 계산하고 넘친 영상을 처리([RC-D036](decisions.md#1-확정-결정) (7)). 결정: [RC-U07](decisions.md#2-미결) | — | 대기 |
| RC-W06 | RC-BE-05 | R-08 | recording | S3 호환 Storage 클라이언트, 분할 업로드, 업로드 확인, 공개 전환, 로컬 파일 정리, 전체 용량 보호 | RC-W05 | 업로드 성공 직후 DB 반영 실패에도 재실행 결과가 같음. 서버 장애·작업 취소 뒤 복구, 끝나지 않은 분할 업로드 정리. 이어 올리기는 실측으로 결정. Storage 호출 중 DB 트랜잭션 없음. SeaweedFS 자동 테스트, R2 수동 결과 기록(POC에서 넘긴 [R2 재확인 항목](../testing/poc-recording.md#12-제약과-미검증) 포함). 업로드한 원본을 지우기 직전 파일 마감 재확인([RC-D033](decisions.md#1-확정-결정)). 결정: [RC-U08](decisions.md#2-미결) | — | 대기 |
| RC-W07 | RC-BE-06 | R-13 | recording | 주기 대사, 재시도, 작업 선점, 고착 작업 회수, 녹화 행이 없는 방송 복구 | RC-W03, RC-W06 | 이벤트 유실과 단계별 강제 종료 뒤 복구. 대사 주기보다 긴 중단 뒤 재시작해도 누락 없음. 이벤트와 대사가 동시에 실행돼도 한 번만 처리. 방송 조회의 회차 안에서 상한을 고정하고, 겹쳐 읽는 범위를 넘어 늦게 커밋된 방송도 보완 대사 등으로 복구([BC-D082](../broadcast/decisions.md#1-확정-결정)). Backend 비정상 종료 뒤 남은 FFmpeg 프로세스와 결과 파일 회수([RC-D022](decisions.md#1-확정-결정)). 녹화 중지의 재적용과 중지 설정 제거 실패 복구([RC-D025](decisions.md#1-확정-결정)). 복구할 수 없으면 이유 기록. 경계 미확정의 재판정과 장기 미해결 복구([RC-D034](decisions.md#1-확정-결정)), 방송을 찾을 수 없는 파일의 정리([RC-D033](decisions.md#1-확정-결정)). 결정: [RC-U09](decisions.md#2-미결) | — | 대기 |
| RC-W08 | RC-BE-07 | R-10, R-14 | recording | 공개 목록·방송별 조회·상세, 서명 URL 발급, 타임라인 제공, 소유자용 상태·이유 조회, OpenAPI 스냅샷 갱신 | RC-W03, RC-W06 | 공개 조회에는 공개 상태만, 소유자 조회는 비로그인·타인 거부. 삭제·만료된 방송은 이벤트와 관계없이 차단. URL이 녹화 만료를 넘지 않음. 실제 파일이 없으면 정해진 오류로 응답. 내부 경로와 상세 오류 비노출. 명세와 응답 일치. 결정: [RC-U10](decisions.md#2-미결) | — | 대기 |
| RC-W09 | RC-BE-08 | R-12 | recording | 소유자 삭제, 방송 삭제 연계, 30일 만료, 객체 삭제 재시도, 늦게 생긴 객체 정리 | RC-W07, RC-W08 | 후처리·업로드·재처리와 겹쳐도 재공개·재생성 없음. 삭제 이벤트 유실과 Storage 장애 뒤에도 최종 정리. 만료 시각부터 즉시 차단. 단독 삭제 때 방송·채팅·댓글 유지. 삭제한 방송의 녹화가 다시 생기지 않음([RC-D027](decisions.md#1-확정-결정)), 삭제 직전 파일 마감 재확인과 삭제된 방송의 남은 파일 정리([RC-D033](decisions.md#1-확정-결정)). 결정: [RC-U11](decisions.md#2-미결) | — | 대기 |
| RC-W10 | RC-BE-09 | — | **chat** | 특정 시각부터 채팅을 조회하는 기능, 페이지 커서, 인덱스 검토, OpenAPI 스냅샷 갱신 | RC-W00 | 같은 시각의 메시지가 페이지 사이에서 누락·중복되지 않음. 기존 정렬·조회 계약 회귀 통과. 삭제·만료 메시지 제외. 실행 계획으로 인덱스 확인. Recording 의존 없음. 결정: [CH-D080](../chat/decisions.md#1-확정-결정)~[CH-D083](../chat/decisions.md#1-확정-결정) | #279 | 진행 중(PR #281, 리뷰 대응) |
| RC-W11 | RC-BE-10 | R-14 | recording(broadcast·chat 연계) | 정상·재연결·이벤트 유실·재시작·삭제·만료의 BE 통합 검증 | RC-W07, RC-W08, RC-W09, RC-W10 | 단계별 장애와 경합 뒤 녹화·업로드·공개가 한 번만 반영. 삭제·만료·권한 차단 확인. 처리 시간과 디스크 사용량 기록(60분을 넘는 녹화와 동시 녹화 포함, [POC 12장](../testing/poc-recording.md#12-제약과-미검증)). 실제 50개 동시 송출의 중지 지연과, MediaMTX 재시작 뒤 여러 방송에 중지를 다시 거는 지연을 잰다(RC-T054). 모듈 경계 검사 통과 | — | 대기 |

기존 작업(broadcast 계획에서 넘어온 행, [broadcast PROGRESS](../broadcast/PROGRESS.md)):

| ID | 작업 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- |
| RC-W01 | 방송 연계: 녹화 시작·중단·재개·마감, 방송 상세의 다시보기 영역 | broadcast 상태 이벤트 소비([broadcast 원문](../broadcast/source-plan.md) 7장), 이벤트 유실 허용 범위 재검토([BC-U06](../broadcast/decisions.md#2-미결)), 상세 다시보기 영역 연결([BC-D013](../broadcast/decisions.md#1-확정-결정)) | — | 대체(→RC-W04, RC-W05, RC-W07, RC-W09, RC-FE-02. 이벤트 유실 범위는 [RC-D009](decisions.md#1-확정-결정)) |

### Frontend (React)

React 작업은 착수 때 frontend [PROGRESS](../frontend/PROGRESS.md)에 `FE-W##`을 받는다([FE-D091](../frontend/decisions.md#1-확정-결정) (2)). 상태 원본은 [FE recording PROGRESS](../frontend/recording/PROGRESS.md)이고
(RC-FE-01만 [FE streaming PROGRESS](../frontend/streaming/PROGRESS.md)), 이 표는 계획(선행·완료 기준)과 FE-W 링크만 둔다. FE 문서 위치는 [FE-D236](../frontend/decisions.md#1-확정-결정).

| 별칭 | 원안 | 담당 | 작업 | 선행 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| RC-FE-01 | — | **Streaming FE** | H264 우선 송출, 쓸 수 없을 때 기존 코덱으로 송출, 녹화 불가 안내(자동 녹화·공개 안내는 RC-FE-02) | RC-W02 | 지원 기기의 실제 협상 코덱이 H264. 미지원 기기도 라이브가 되고 안내 표시. PC·모바일 송출·시청, 화면 전환, 재연결 회귀 통과. 결정: [FE-D243](../frontend/streaming/decisions.md#1-확정-결정)~[FE-D246](../frontend/streaming/decisions.md#1-확정-결정) | #282 | 진행 중([FE-W41](../frontend/streaming/PROGRESS.md#1-작업-상태)) |
| RC-FE-02 | R-11 | Recording FE | 다시보기 목록·상세·MP4 플레이어, 방송 상세의 다시보기 연결([BC-D013](../broadcast/decisions.md#1-확정-결정)), 서명 URL 재발급, 송출 화면의 자동 녹화·공개 안내([FE-D235](../frontend/streaming/decisions.md#1-확정-결정)) | RC-W08 | 재생·일시정지·탐색·배속. 공개하는 동안 URL 만료 뒤 같은 위치에서 재생·탐색 복구, 공개 자격을 잃으면 복구하지 않음. 만료 전 재발급 검토([POC 10장](../testing/poc-recording.md#10-storage)). 녹화와 공개 전환이 준비된 상태에서 자동 녹화·공개 안내 표시. 없음·만료·삭제는 공개 계약이 구분하는 범위에서만 표시. 일부 녹화 표시. 댓글 미표시. 결정: [RC-U14](decisions.md#2-미결), [RC-U13](decisions.md#2-미결)(자동 녹화·공개 안내) | — | 대기 |
| RC-FE-03 | R-12 | Recording FE | 방송자용 처리 상태, 녹화 불가·공개 보류 이유, 만료일 표시, 다시보기 삭제 | RC-W09, RC-FE-02 | 소유자에게만 상태와 삭제 기능 표시. 내부 오류 대신 정해진 이유만 안내. 삭제 전에 복구할 수 없음을 알리고 삭제 뒤 목록·상세가 일관됨. 결정: [RC-U14](decisions.md#2-미결) | — | 대기 |
| RC-FE-04 | — | Recording FE(Chat 화면 재사용) | 타임라인 기반 Chat Replay, 시각 기준 조회, 탐색·일시정지·배속 대응, 중단 구간·후원 메시지 표시, 만료 가능성 안내 | RC-W10, RC-FE-02 | 구간 경계에서 메시지 중복·누락 없음. 뒤따르는 영상이 없는 구간의 채팅 제외. 빠른 탐색 때 늦은 응답이 섞이지 않음. 채팅 없음·조회 실패·만료 가능성 구분. 채팅 조회 실패에도 영상 재생. 채팅 조회가 503 `CHAT_HISTORY_BUSY`([CH-D083](../chat/decisions.md#1-확정-결정))여도 영상은 계속 재생하고 과도한 자동 재시도를 하지 않음(간격·횟수는 [RC-U15](decisions.md#2-미결)). 결정: [RC-U15](decisions.md#2-미결) | — | 대기 |
| RC-FE-05 | R-14 | Recording FE(전체 통합) | 방송 → 재연결 → 종료 → 다시보기 → Chat Replay → 삭제 E2E, PC·Android 실기기와 R2 수동 회귀, 완료 판정 | RC-W11, RC-FE-01, RC-FE-02, RC-FE-03, RC-FE-04 | 자동 E2E 통과. PC 송출 녹화와 모바일 송출 녹화를 각각 재생 확인. 실기기에서 영상·음성·채팅 동기화 확인. R2 재생·탐색 확인. 미검증 항목(iOS Safari 등)을 기록하고 모듈 완료 판정([RC-D020](decisions.md#1-확정-결정)) | — | 대기 |

## 2. 차단 요소

- RC-W05부터의 녹화 처리 작업은 RC-W04(RC-BE-03)가 main에 병합돼야 시작한다.
- RC-W06의 R2 확인에는 사용자가 만든 R2 계정과 버킷이 필요하다. 인증정보는 환경변수로만 받는다([RC-D020](decisions.md#1-확정-결정)).
