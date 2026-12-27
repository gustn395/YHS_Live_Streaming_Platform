# recording — module

작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. To-Be 설계

결정 원문은 [decisions.md](decisions.md)에 두고 여기에는 구조와 ID만 적는다. 미결의 후보안은 적지 않고 결정한 Issue가 이 절을 고친다([RC-D001](decisions.md#1-확정-결정) (4)).
기획안 원문은 [source-plan.md](source-plan.md)이고, 3~5장의 예정 내용도 이 절에 둔다.

### 1.1 책임과 경계

- 소유·비소유는 [CONTEXT.md](CONTEXT.md) 1장. 패키지는 [backend/README.md 5장](../../backend/README.md#5-모듈과-패키지-규칙)을 따른다.
- 다른 모듈의 Entity·Repository를 쓰지 않고 공개 계약과 ID만 쓴다. Recording과 Chat은 서로 의존하지 않는다([RC-D002](decisions.md#1-확정-결정)).

### 1.2 다른 모듈 계약

| 상대 | 쓰는 것 | 상태 |
| --- | --- | --- |
| broadcast | 상태 이벤트(시작·중단·재개·종료·삭제) 소비. 신호로만 쓴다([RC-D009](decisions.md#1-확정-결정)) | 계약 있음 |
| broadcast | `BroadcastQueryApi.findStatusByStreamPathId`로 파일 경로를 방송에 연결([BC-D073](../broadcast/decisions.md#1-확정-결정), [BC-D079](../broadcast/decisions.md#1-확정-결정)) | 계약 있음 |
| broadcast | `BroadcastInfoQueryApi`로 제목·시작·종료 시각의 단건·일괄 조회와 시작한 방송 조회([BC-D080](../broadcast/decisions.md#1-확정-결정)~[BC-D082](../broadcast/decisions.md#1-확정-결정)). 복구 대상 판정과 회차 관리는 Recording이 한다 | 계약 구현(RC-BE-02, PR #278). Recording의 사용은 구현 전 |
| streaming | Java 계약은 쓰지 않는다. MediaMTX 설정과 녹화 Hook은 기존 송출 설정과 맞추고([RC-D015](decisions.md#1-확정-결정)), 경로별 녹화 중지가 송출·시청·인증·신호 Hook 설정에 영향을 주지 않게 한다([RC-D025](decisions.md#1-확정-결정) (6)) | RC-BE-03에서 추가 |
| chat | 직접 쓰지 않는다. React가 시각 기준 채팅 조회와 타임라인을 조합한다([CH-D079](../chat/decisions.md#1-확정-결정)) | 시각 기준 조회 `from` 있음(RC-BE-09, [CH-D080](../chat/decisions.md#1-확정-결정)). 화면 조합은 없음(RC-FE-04) |

### 1.3 처리 흐름

```text
MediaMTX 녹화 파일 ─ Hook ─┐
방송 이벤트 ───────────────┼─→ DB 작업 상태 → 파일 마감 확인 → 병합·재생 검증·타임라인 → 업로드·확인 → 공개
주기 대사 ─────────────────┘                                  (단계마다 다시 실행해도 결과가 같다)
```

- 기준은 DB 작업 상태다. 이벤트·Hook·대사는 같은 처리를 시작하는 입구이고, 동시에 와도 한 번만 처리한다([RC-D009](decisions.md#1-확정-결정), [RC-D010](decisions.md#1-확정-결정)).
- 병합은 영상·음성 복사이고, Backend가 FFmpeg를 별도 프로세스로 실행한다. 동시 실행 수를 제한하고 중단 때 프로세스와 불완전한 결과를 정리한다([RC-D021](decisions.md#1-확정-결정), [RC-D022](decisions.md#1-확정-결정)).
- 완료 Hook과 파일의 존재는 정상 녹화의 증거가 아니다. 영상 패킷까지 확인한다([POC 4장](../testing/poc-recording.md#4-코덱과-녹화-트랙)).
- 한도 초과나 디스크 위험 때 DB의 중지 의도를 기준으로 녹화만 멈춘다([RC-D024](decisions.md#1-확정-결정), [RC-D025](decisions.md#1-확정-결정)).

```text
중지 의도(DB) → Control API로 녹화 중지 → 파일 마감 확인(마감 결과, 마지막 정상 파일 기록)
     ↑ MediaMTX 재시작·API 실패·응답 유실이면 다시 적용      └→ 뒤에 생긴 파일은 초과 파일: 마감 확인 뒤 삭제
실제 송출 종료 + 파일 마감 확인 → 중지 설정 제거(실패하면 대사)
```

- 파일 처리와 Storage 호출은 DB 트랜잭션 밖에서 한다([RC-D010](decisions.md#1-확정-결정)).
- 검증을 통과하지 못한 영상은 공개하지 않고 이유를 남긴다([RC-D006](decisions.md#1-확정-결정)).
- 삭제·만료의 공개 차단은 조회할 때 판정하고, 객체 삭제는 뒤에 재시도한다([RC-D012](decisions.md#1-확정-결정), [RC-D013](decisions.md#1-확정-결정)).

### 1.4 REST API(원안)

원문 4.1의 경로다. 응답·오류 코드·소유자용 조회 경로는 RC-BE-07([RC-U10](decisions.md#2-미결))과 RC-BE-08에서 정한다.

| Method | 경로 | 기능 | 권한 |
| --- | --- | --- | --- |
| GET | `/api/v1/recordings` | 다시보기 목록 | 공개 |
| GET | `/api/v1/recordings/{id}` | 다시보기 상세 | 공개 |
| GET | `/api/v1/broadcasts/{id}/recordings` | 방송별 다시보기 | 공개 |
| GET | `/api/v1/recordings/{id}/playback` | 서명 URL. 타임라인을 여기에 담을지는 RC-BE-07에서 정한다 | 공개 |
| DELETE | `/api/v1/recordings/{id}` | 다시보기 삭제 | 소유자 |

### 1.5 데이터 모델 요구

테이블·컬럼·상태 이름은 RC-BE-03([RC-U06](decisions.md#2-미결))에서 정한다. 원안은 원문 3장이다.

- 녹화: 방송마다 최대 하나이고 DB 차원에서도 중복 생성을 막는다. 제약조건은 RC-BE-03에서 정한다([RC-D003](decisions.md#1-확정-결정)), 소유자 ID, 작업 상태와 시도 횟수·이유, 최종 객체 위치·길이·크기, 방송 종료 시각 기준 만료 판정에 필요한 값, 누적 녹화 시간과 원본 크기([RC-D024](decisions.md#1-확정-결정)), 녹화 중지 의도와 마감 결과, 마지막 정상 파일([RC-D025](decisions.md#1-확정-결정)).
- 구간: 녹화 안에서 순서가 유일하고 같은 파일을 두 번 등록하지 않는다. 송출 세션 ID는 필수가 아니다([RC-D003](decisions.md#1-확정-결정)).
- 타임라인: 영상 위치와 실제 시각(UTC)의 대응. 구간 시작 시각은 파일 이름에서 읽어 ms로 저장한다([RC-D023](decisions.md#1-확정-결정)). 구간의 영상 위치는 완료 Hook의 길이가 아니라 병합에 쓰는 것과 같은 파일 길이로 누적한다. 부동소수점으로 더하면 경계의 첫 프레임이 앞 구간으로 넘어갈 수 있다(근거: [POC 6장](../testing/poc-recording.md#6-타임라인)).
- 다른 모듈 테이블로 가는 FK는 두지 않는다.

## 2. As-Is

2026-12-26 저장소 기준. 구현한 기능이 없다. 녹화 기술 POC([poc/recording](../../poc/recording/))는 실험 전용이라 제품 코드·설정과 이어지지 않는다.

- 빌드: [modules/recording/build.gradle.kts](../../backend/modules/recording/build.gradle.kts) — `yhs.domain-module-conventions`만 적용, 추가 의존성 없음.
- 코드: `com.yhs.livestreaming.recording` 기본 패키지의 `package-info.java`만 있다. 계층 패키지(`in`·`app`·`domain`·`out`)는 아직 없다.
- 테스트: 없음.
- MediaMTX: 재생 서버를 껐고 녹화 설정이 없어 기본값(녹화 안 함)이다([mediamtx.yml](../../infrastructure/mediamtx/mediamtx.yml)). 녹화 볼륨도 없다([compose.yml](../../infrastructure/docker/streaming/compose.yml)).

## 3. 공개 API

- 해당 없음 (구현 전)

## 4. 다른 모듈 의존

- 해당 없음 (구현 전)

## 5. 데이터 모델

- 해당 없음 (구현 전)
