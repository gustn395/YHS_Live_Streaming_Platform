# streaming — regression-log

실제로 실행한 테스트 결과만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 실행 기록

| 일시 (KST) | 명령 | 결과 | 비고 |
| --- | --- | --- | --- |
| 2026-12-07 14:31 | (#99 ST-W06) `bash infrastructure/docker/streaming/smoke.sh` (RED, 구성 파일 없음) | PASS 4 / FAIL 36(의도) | 컨테이너 없음. 서버 없이 통과한 `/ca/root.key` 판정을 404 기대로 고침 |
| 2026-12-07 14:33 | 같은 명령 (Compose·mediamtx.yml·Caddyfile 작성 뒤) | PASS 51 / FAIL 3 | ① PATCH에 `application/sdp`를 보내 MediaMTX 400(전달은 됨) ② Location DELETE에 Control API 세션 id를 써 404: Location의 마지막 값은 id와 다른 세션 secret이다. 스크립트를 고침 |
| 2026-12-07 14:37 | 같은 명령 (smoke 수정 뒤) | 성공(exit 0). PASS 55 / FAIL 0 | ST-T012(Control API 호스트 localhost·컨테이너 서브넷 허용, LAN IP 차단, Caddy `/internal/**`·`/v3/*` 미전달), ST-T005 인프라 몫(ffmpeg 두 번째 WHIP 송출 거부, 기존 세션 유지), Location DELETE 200·세션 id DELETE 404. 테스트 송출은 같은 PC의 Docker 컨테이너(ffmpeg 8.1.3 WHIP)라 ICE 후보가 `127.0.0.1`/`prflx`다. 다른 기기 경로 검증이 아니다 |
| 2026-12-07 14:44 | 방화벽 설정(관리자 PowerShell, UAC) | 성공. Wi-Fi 프로필 Private, 허용 규칙 2개(TCP 8443·UDP 8189, Profile Private, RemoteAddress LocalSubnet), 9997 허용 규칙 0개 | 방화벽 전체 비활성화·포트 포워딩 없음. 실측 뒤 처리는 15:12 행 |
| 2026-12-07 14:46 | 이번 Caddy 루트 인증서를 PC 현재 사용자 저장소에 등록(`certutil -user -addstore Root`) | 성공. SHA-256 `D6FDA0D0A557F148D8E51356E674290FB19BAC24FB02673983EB8A8BDF4C18DB`, SHA-1 `E308B9754CBC3B7FCFAD56D19684535C70C47795`(smoke 출력·컨테이너 파일과 일치). POC 루트(`C6797A8F…1181`) 유지 | `curl.exe --ssl-no-revoke` 200(기본 curl은 사설 CA 폐기 확인 불가로 실패), Chrome 경고 없음·`isSecureContext` true |
| 2026-12-07 14:49 | PC Chrome(임시 프로필, CDP 자동화) `publish-pc.html` 화면 송출 | **실패**: 화면 비디오 트랙은 live지만 프레임이 0이고 MediaMTX에는 Opus만 도착. 화면 오디오는 자동 선택 플래그 때문에 가짜 오디오(Fake audio)였다 | 자동화 환경에서는 화면 캡처 결과를 실제 검증으로 쓰지 않는다. PC 화면 송출은 POC PC-02~04(사용자 수동) 기록이 남아 있다 |
| 2026-12-07 14:51 | PC Chrome(CDP) `publish-mobile.html`로 **실제 웹캠(Logi C270)·마이크** 송출 | 성공. 1280x720 30fps H264 + Opus, MediaMTX tracks `H264,Opus` | 가상 미디어 장치 미사용(`--use-fake-ui-for-media-stream`은 권한 창 자동 수락만 함) |
| 2026-12-07 14:51 | 점유 시간: PC 정상 종료(페이지 송출 종료 → DELETE) | 점유 0.25초(끊는 명령 시작 기준 0.57초). 오차: 폴링 간격 0.25초 + 명령 소요 0.32초. 새 송출 성공 확인 | MediaMTX `closed: terminated` |
| 2026-12-07 14:53 | 점유 시간: PC 브라우저 강제 종료(Chrome 프로세스 강제 종료) | 점유 **30.34초**(명령 시작 기준 31.02초). 오차: 폴링 간격 0.40초 + 명령 소요 0.67초. not-ready 뒤 새 송출 성공 | MediaMTX `closed: peer connection closed`(ICE 응답 끊김 감지). 그동안 같은 경로의 새 송출은 거부된다(ST-D008) |
| 2026-12-07 15:00 | 휴대폰(Galaxy SM-S942N, Android 17, Chrome 158, USB ADB) → PC 네트워크 경로 | `nc` PC 8443 열림(POC 10장 문제 7 해결: 원인은 PC Wi-Fi 프로필 Public·방화벽), PC 9997 **연결 안 됨(Timeout)** | ST-T012 LAN 차단(다른 기기). 9997은 방화벽 허용 규칙이 없고 호스트 포트도 `127.0.0.1`에만 열려 이중으로 막힌다. 이 행은 두 장치를 합친 결과이고, 바인딩만의 근거는 smoke 3절(같은 PC의 LAN IP:9997 연결 불가)이다. ICMP ping도 방화벽에서 막힘 |
| 2026-12-07 15:01 | 이번 Caddy 루트 인증서를 휴대폰에 설치(사용자 직접) | 성공. 휴대폰 파일 SHA-256 `8249ca82…1176`이 PC 원본과 같음, 인증서 SHA-256 지문은 위와 같음. Chrome이 경고 없이 열림 | 처음 열 때 `ERR_LOCAL_NETWORK_PERMISSION_MISSING`, 다시 열자 정상(Chrome 로컬 네트워크 접근 권한) |
| 2026-12-07 15:03 | 모바일→PC(휴대폰 Chrome `publish-mobile.html` 실제 전면 카메라·마이크, PC Chrome `play.html`, CDP 자동화·권한은 사용자 직접 허용) | 성공. 송출 720x1280 30fps H264 + Opus, MediaMTX 송출 세션 원격 후보 `host/udp/172.30.1.1`(휴대폰 Wi-Fi), PC 디코딩 720x1280 29~30fps. 소리를 켠 PC 수신 음량 0.009~0.058(조용한 환경) | ST-T033(실기기 가능성)·ST-T034, POC-06·07·08 |
| 2026-12-07 15:04 | 점유 시간: 모바일 정상 종료(페이지 송출 종료 → DELETE) | 점유 0.28초(명령 시작 기준 0.68초). 오차: 폴링 간격 0.28초 + 명령 소요 0.40초. 새 송출 성공 | `closed: terminated` |
| 2026-12-07 15:05 | 점유 시간: 모바일 네트워크 단절(`adb shell cmd connectivity airplane-mode enable`) | 점유 **30.61초**(명령 시작 기준 30.86초). 오차: 폴링 간격 0.47초 + 명령 소요 0.25초. 새 송출 성공 | `closed: peer connection closed`. 비행기 모드 해제 뒤 Wi-Fi 5초 안에 복구, PC 8443 다시 열림 |
| 2026-12-07 15:06 | 점유 시간: 모바일 브라우저 강제 종료(`adb shell am force-stop com.android.chrome`) | 점유 **31.43초**(명령 시작 기준 31.71초). 오차: 폴링 간격 0.43초 + 명령 소요 0.28초. 새 송출 성공 | `closed: peer connection closed` |
| 2026-12-07 15:09 | PC→모바일(PC Chrome 실제 웹캠 C270·마이크, 휴대폰 Chrome `play.html`) | 성공. 휴대폰 디코딩 1280x720 29fps, MediaMTX 시청 세션 원격 후보 `host/udp/172.30.1.1`. 소리를 켠 휴대폰 수신 음량 0.355~0.602 | ST-T034, POC-05(PC 송출 소스는 화면이 아니라 웹캠) |
| 2026-12-07 15:11 | PC 화면 송출 재검증(사용자가 "① 화면 선택"을 직접 눌러 실제 선택창에서 전체 화면 + 시스템 오디오 선택) → 휴대폰 시청 | 성공. 실제 화면 1920x1080 30fps(프레임 진행 확인) + System Audio + 마이크 믹싱, MediaMTX tracks `H264,Opus`, 휴대폰 디코딩 1920x1080 29~30fps, 소리를 켠 수신 음량 최대 0.163 | 14:49 자동화 실패 행의 재검증. POC-02·04·05 |
| 2026-12-07 15:11 | Location 기반 세션 종료 실기기 확인(Caddy 접근 로그·MediaMTX 로그) | 성공. 휴대폰 Chrome 시청 종료 `DELETE /live/<hex32>/whep/<secret>` → 200(`Server: mediamtx`, MediaMTX `closed: terminated`), PC Chrome 송출 종료 `DELETE /live/<hex32>/whip/<secret>` → 200 | smoke는 WHIP 실제 세션 DELETE만 자동 확인하므로 WHEP 실제 세션 종료는 이 행이 근거다. PC 네트워크 단절은 측정하지 않음: PC 송출은 MediaMTX와 같은 호스트(Docker 내부 경로)라 Wi-Fi를 끊어도 송출 경로가 끊기지 않는다 |
| 2026-12-07 15:12 | 실측 뒤 정리 | 송출·시청 종료(경로 0개), ADB 포워딩 0개, 휴대폰 비행기 모드 해제·Wi-Fi `172.30.1.1`, 휴대폰 `Download`의 임시 인증서 파일 삭제, 임시 Chrome 종료·CDP 포트 닫힘 | 유지: 방화벽 규칙 2개(Private·LocalSubnet), PC·휴대폰의 이번 루트 인증서, ADB 설치. 삭제 여부는 사용자 결정 |
| 2026-12-07 15:14 | `bash infrastructure/docker/streaming/smoke.sh` (S5) | 성공(exit 0). PASS 55 / FAIL 0 | |
| 2026-12-07 15:14 | 문서 상대 링크 검사(셸 스크립트), `git diff --name-only`, `git check-ignore -v infrastructure/docker/streaming/.env` (S5) | 깨진 링크 0, 변경 범위 `docs/`·`infrastructure/`만, `.env`는 `.gitignore:51`로 제외 | |
| 2026-12-07 15:32 | `bash infrastructure/docker/streaming/smoke.sh` (S6 반영 뒤 S5 재검증) | 성공(exit 0). PASS 55 / FAIL 0 | 3절 보강: LAN IP:9997 차단 판정에 대조군(LAN IP:8443 → 200) 추가, Caddy `/v3` 404에 `Server: mediamtx` 없음 확인. 7절 세션 id 추출 함수로 정리 |
| 2026-12-07 15:45 | `bash infrastructure/docker/streaming/smoke.sh` (S6 재리뷰 반영 뒤 S5 재검증) | 성공(exit 0). PASS 55 / FAIL 0 | MediaMTX 기대 버전을 변수 하나로 정리. 문서 상대 링크 검사 깨진 링크 0 |
| 2026-12-07 17:52 | `bash infrastructure/docker/streaming/smoke.sh` (S5, 재리뷰 반영 뒤) | 성공(exit 0). PASS 55 / FAIL 0 | 문서 상대 링크 깨진 링크 0, 변경 범위 `docs/`·`infrastructure/`만, 비밀값 패턴 없음 |
| 2026-12-07 17:53 | `.\gradlew.bat :app:build` (Commit 직전, backend) | 성공(exit 0). BUILD SUCCESSFUL, 36 tasks(1 executed, 35 up-to-date) | 이번 변경에 Java 코드 없음(인프라·문서만) |
| 2026-12-07 18:20 | 대조군(smoke 함수 추출 실행, `.env` 임시 변경 뒤 원복·해시 확인) | Control API 연결 거부·엉뚱한 응답 → `error`(종료로 판정 안 함), 없는 경로 404 → `gone`, `docker run` 실패 → 정리 대상 0개. `.env` 값 `"…"`·`'…'`·따옴표 없음 → 새 파서 모두 `172.30.1.51`(옛 파서는 따옴표 포함) | PR CodeRabbit R2~R4·Architecture 반영 확인 |
| 2026-12-07 18:22 | `bash infrastructure/docker/streaming/smoke.sh` 단독 1회 + 동시 2회 | 성공. 세 실행 모두 PASS 55 / FAIL 0(exit 0), 실행마다 다른 송출 경로·컨테이너, 끝난 뒤 smoke 컨테이너 0개 | 송출 경로는 실행마다 난수 hex 32자, 정리·로그 조회는 이번 실행이 만든 컨테이너 ID만 |
| 2026-12-07 18:35 | 대조군(smoke 임시 사본, 스크래치패드) | ① Caddy 기대 이미지를 틀리게 → 1절 FAIL 뒤 송출 전 중단(exit 1), 송출 컨테이너 0개 ② 송출 직후 ID 기록을 비우고 TERM → 라벨로 정리(exit 130), 남은 컨테이너 0개 ③ 정리 명령을 무력화 → `[FAIL] 정리 실패` 보고와 exit 1(남은 컨테이너는 라벨로 수동 정리) | PR CodeRabbit 재리뷰 Architecture 2건 반영 확인 |
| 2026-12-07 18:37 | `bash infrastructure/docker/streaming/smoke.sh` | 성공(exit 0). PASS 55 / FAIL 0, 끝난 뒤 smoke 라벨 컨테이너 0개 | SIGKILL 때는 정리가 돌지 않는 한계(120초 자동 종료·라벨로 수동 정리)를 media-protocol.md 2.2에 기록 |
| 2026-12-07 18:50 | Caddy 로그 마스킹 확인(`caddy validate` 뒤 재시작, smoke·curl로 요청, MediaMTX를 잠시 멈춰 502 유발 뒤 재기동) | `Valid configuration`. 접근 로그 URI `…/whip\|whep/<redacted>`(쿼리 포함 경로도 가림), 응답 `Location` 헤더 없음, 오류 로그(`http.log.error`, 502) URI도 `<redacted>`, 원본 secret 0줄, 로그 중복 없음. 실제 Location PATCH 400·DELETE 200(MediaMTX 전달) 정상, 응답 Location은 클라이언트에 그대로 전달 | PR CodeRabbit 3차 Architecture. MediaMTX 로그에는 실기기 세션 secret 0건 |
| 2026-12-07 18:52 | 대조군: smoke 임시 사본에서 `docker ps`를 실패시키고 송출 직후 종료 | `[FAIL] 정리 대상 조회 실패`·`[FAIL] 정리 확인 실패`, exit 1. 기록된 ID로는 정리돼 남은 컨테이너 0개 | PR CodeRabbit 3차 R1 |
| 2026-12-07 18:53 | `bash infrastructure/docker/streaming/smoke.sh` | 성공(exit 0). PASS 55 / FAIL 0, 출력의 Location은 `<redacted>`, 원본 secret 0건 | |
| 2026-12-07 | (#100 ST-W07) `./gradlew :modules:streaming:test --tests '*StreamSessionTest'` (RED) | 컴파일 실패(의도). 13 오류 | `StreamSessionStatus`·`StreamSession` 등 구현 클래스 없음 |
| 2026-12-07 | 같은 명령 (GREEN) | 성공(exit 0). 43건 통과 | ST-T035, ST-T036 만료 경계 |
| 2026-12-07 | `./gradlew :modules:streaming:test --tests '*.out.*'` (영속성 RED, 마이그레이션 없음) | 31건 중 31 실패(의도) | 컨텍스트 실패 `Schema validation: missing table [stream_sessions]` |
| 2026-12-07 | 같은 명령 (마이그레이션 추가 뒤) | 31건 중 31 실패 | `wrong column type ... credential_hash; found bpchar, expecting varchar(64)` → 열을 `VARCHAR(64)`로 수정(길이는 형식 CHECK가 강제) |
| 2026-12-07 | 같은 명령 (수정 뒤) | 성공(exit 0). 31건 통과(스키마 27, Adapter 4) | ST-T003·ST-T005 ST-W07 몫, ST-T035 DB 불변식. Testcontainers `postgres:17-alpine` |
| 2026-12-07 | `./gradlew :modules:streaming:test --tests '*StreamSessionServiceIntegrationTest'` (RED) | 컴파일 실패(의도) | `StreamSessionService`·`StreamSessionOpenResult` 없음 |
| 2026-12-07 | 같은 명령 (GREEN) | 성공(exit 0). 12건 통과 | ST-T036(대체 CLOSED·FAILED, UPDATE→INSERT 순서, IN_USE, INSERT 실패 롤백, 트랜잭션 안 호출 거부, 동시 생성 CONFLICT, CONNECTING 커밋 먼저일 때 대체 CONFLICT(행 잠금 대기), 대체 커밋 뒤 낡은 사본의 CONNECTING 저장 낙관적 잠금 실패(순차)), ST-T005. 한계: `open()`끼리의 직접 경쟁은 재현하지 않았다(판정 경로인 부분 UNIQUE 위반·version 충돌은 각각 검증, 고른 순서만 증명) |
| 2026-12-07 | 같은 명령, 임시 변이 2종(원본 복원·`cmp` 일치 확인) | ① 닫기 즉시 flush 제거: 12건 중 3 실패 ② 모든 제약 위반을 CONFLICT로 변환: 12건 중 1 실패 | 테스트가 UPDATE→INSERT 순서와 예상된 경쟁만 변환함을 잡는지 확인 |
| 2026-12-07 | `./gradlew :modules:streaming:test :app:test --tests '*ModuleBoundaryTest' --tests '*LiveStreamingApplicationTests'` | 성공(exit 0). streaming 86건(단위 43, 스키마 27, Adapter 4, 서비스 12), app 16건(모듈 경계 13, 기동 3) | App 기동 Flyway에 `V20261207_1` 포함. 경고는 기존 member deprecation·swagger enum(이번 변경 무관) |
| 2026-12-07 | `./gradlew :modules:streaming:test --tests '*StreamSessionServiceIntegrationTest'` (S6 지적 1 반영: 롤백 테스트에 UPDATE→INSERT 실행 순서 단언 추가) | 성공(exit 0). 12건 통과 | |
| 2026-12-07 | 같은 명령, 임시 변이 ① 닫기 즉시 flush 제거(원본 복원·`cmp` 일치 확인) | 12건 중 4 실패(반영 전 3) | 롤백 테스트도 이제 이 회귀를 잡는다 |
| 2026-12-07 | `./gradlew :modules:streaming:test :app:test --tests '*ModuleBoundaryTest' --tests '*LiveStreamingApplicationTests' --rerun` (S6 반영 뒤 S5 재검증) | 성공(exit 0). streaming 86건, app 16건 통과(실패·오류 0) | S10 보안 리뷰 지적 0건 |
| 2026-12-07 | `./gradlew :app:build` (Commit 직전) | 성공(exit 0). app 테스트 447건 통과(44클래스, 실패·오류·건너뜀 0) | |
| 2026-12-07 | `./gradlew :modules:streaming:test --tests '*StreamSessionRepositoryAdapterTest'` (경쟁 판정 out 이동, RED) | 컴파일 실패(의도) | `StreamSessionConflictException` 없음 |
| 2026-12-07 | `./gradlew :modules:streaming:test --tests '*StreamSessionRepositoryAdapterTest' --tests '*StreamSessionServiceIntegrationTest'` (GREEN) | 성공(exit 0). Adapter 7건, 서비스 12건 통과 | ST-T036 경쟁 판정: 낙관적 잠금·유효 세션 중복은 포트 충돌, 해시 중복은 `DataIntegrityViolationException` 유지 |
| 2026-12-07 | 같은 명령, 임시 변이 3종(원본 복원·`cmp` 일치 확인) | ① Adapter가 모든 제약 위반을 포트 충돌로 변환: 19건 중 2 실패 ② 낙관적 잠금 미변환: 19건 중 2 실패 ③ 닫기 즉시 flush 제거: 19건 중 4 실패 | |
| 2026-12-07 | `./gradlew :modules:streaming:test :app:test --tests '*ModuleBoundaryTest' --tests '*LiveStreamingApplicationTests' --rerun` | 성공(exit 0). streaming 89건, app 16건 통과(실패·오류 0) | app·domain 계층에 `org.hibernate` import 0 |
| 2026-12-07 | `./gradlew :app:build` (Commit 직전, 경쟁 판정 이동 뒤) | 성공(exit 0). app 테스트 447건 통과(44클래스, 실패·오류·건너뜀 0) | |
| 2026-12-07 | `./gradlew :modules:streaming:test --rerun` (CodeRabbit R1: close 시작 시각 경계 테스트 2건 추가) | 성공(exit 0). 91건 통과(실패·오류 0, `StreamSessionTest` 45건) | ST-T035 종료 시각 경계(시작 −1µs 거부·필드 불변, 같은 시각 허용). 운영 코드 변경 없음 |
| 2026-12-07 19:20 | (#99) `origin/main`(#100 Merge `ffa50f7`) 병합 뒤 문서 정합성 검사(스크래치패드 스크립트, S5) | 충돌 표지 0, ST-D001~D014·ST-U01~U13 정의 각 1회, ST-T 36개(중복·누락 0), 표 열 수 일치, 상대 링크 깨짐 0, 양쪽이 더한 행 보존(합친 행 2곳 제외), `git diff --check` 통과, backend·`docs/policy.md`·CONTEXT는 `origin/main`과 같음 | 충돌은 문서 5개뿐. `:app:build`·smoke·S6·S10·S7은 사용자 승인으로 생략 |
