# recording — CONTEXT

작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 모듈 역할

- 역할 원문: [backend/README.md 5장](../../backend/README.md#5-모듈과-패키지-규칙)의 `recording/` 항목과
  [modules/recording/build.gradle.kts](../../backend/modules/recording/build.gradle.kts) 주석(녹화: 방송 녹화, 녹화 파일 저장(S3)·조회).
- 소유: 녹화 메타데이터, 파일 처리, Storage 객체, 타임라인, 다시보기의 삭제·만료([RC-D002](decisions.md#1-확정-결정)).
- 소유하지 않음: 방송 상태와 재연결 유예(broadcast), 송출 인증·연결(streaming), 채팅 메시지(chat), 댓글(comment), 회원 인증(member·global).

## 2. 액터

| 액터 | 설명 |
| --- | --- |
| 시청자 | 비로그인 포함. 공개된 다시보기를 보고 당시 채팅을 함께 본다 |
| 방송자 | 방송 소유자. 처리 상태와 녹화 불가·공개 보류 이유를 보고 다시보기를 삭제한다 |
| MediaMTX | 송출을 녹화 파일로 남기고 Hook으로 파일 생성·마감을 알린다 |
| Storage | S3 호환 객체 저장소. Cloudflare R2, 로컬·CI는 SeaweedFS([RC-D007](decisions.md#1-확정-결정)) |
| 대사 작업 | 방송·파일·DB·Storage를 비교해 빠진 작업을 복구하는 서버 작업([RC-D009](decisions.md#1-확정-결정)) |

## 3. 유스케이스

| 유스케이스 | 액터 | 결정 | 작업 |
| --- | --- | --- | --- |
| 자동 녹화와 구간 등록 | MediaMTX | [RC-D003](decisions.md#1-확정-결정), [RC-D004](decisions.md#1-확정-결정), [RC-D014](decisions.md#1-확정-결정), [RC-D015](decisions.md#1-확정-결정) | RC-BE-03 |
| 병합·검증·타임라인 저장 | 서버 작업 | [RC-D005](decisions.md#1-확정-결정), [RC-D006](decisions.md#1-확정-결정) | RC-BE-04 |
| 업로드와 자동 공개 | 서버 작업 | [RC-D007](decisions.md#1-확정-결정), [RC-D010](decisions.md#1-확정-결정), [RC-D011](decisions.md#1-확정-결정) | RC-BE-05 |
| 유실·중단 복구 | 대사 작업 | [RC-D009](decisions.md#1-확정-결정), [RC-D010](decisions.md#1-확정-결정) | RC-BE-06 |
| 다시보기 목록·상세·재생 | 시청자 | [RC-D005](decisions.md#1-확정-결정), [RC-D008](decisions.md#1-확정-결정) | RC-BE-07, RC-FE-02 |
| 처리 상태·이유 확인 | 방송자 | [RC-D006](decisions.md#1-확정-결정), [RC-D008](decisions.md#1-확정-결정) | RC-BE-07, RC-FE-03 |
| 다시보기 삭제, 방송 삭제 연계, 만료 | 방송자, 서버 작업 | [RC-D012](decisions.md#1-확정-결정), [RC-D013](decisions.md#1-확정-결정) | RC-BE-08, RC-FE-03 |
| Chat Replay | 시청자 | [RC-D016](decisions.md#1-확정-결정)~[RC-D019](decisions.md#1-확정-결정) | RC-BE-09(chat), RC-FE-04 |

## 4. 모듈 용어

다시보기·녹화 타임라인·Chat Replay는 두 모듈 이상이 써서 [GLOSSARY.md](../GLOSSARY.md)에 있다.

| 용어 | 뜻 |
| --- | --- |
| 녹화(recording) | 방송 하나의 녹화 작업과 결과. 방송당 최대 하나다. 공개되면 다시보기가 된다 |
| 녹화 구간(segment) | MediaMTX가 만든 녹화 파일 하나. 재연결하면 새 구간이 생기고 같은 녹화에 속한다 |
| 무송출 구간 | 중단부터 재연결까지 영상·음성이 없는 시간. 정상이며 최종 영상에서 건너뛴다 |
| 파일 마감 | 녹화 파일에 더 쓰지 않는 것이 확인된 상태. 방송 종료와 다른 시점이다 |
| 불완전 영상 | 파일 유실이나 손상이 확인된 영상. 무송출 구간이 있는 영상과 다르다 |
| 공개 보류 | 불완전 영상을 공개하지 않고 방송자에게 이유만 보이는 것 |
| 일부 녹화 | 방송당 녹화 한도나 디스크 보호로 중간에 멈춘 때까지만 담긴 정상 영상. 공개된다 |
| 초과 파일 | 녹화를 멈춘 뒤에 생긴 녹화 파일. 병합에 넣지 않고 마감을 확인한 뒤 지운다([RC-D025](decisions.md#1-확정-결정)) |
| 녹화 만료 | 방송 종료 시각부터 30일이 지나 볼 수 없게 되는 것. 물리 삭제와 다른 시점이다 |
