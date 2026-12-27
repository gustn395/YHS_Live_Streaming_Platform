# recording — regression-log

실제로 실행한 테스트 결과만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 실행 기록

제품 기능 테스트 기록은 아직 없다. 아래는 POC와 문서 검증이다.

| 날짜 | 범위 | 결과 | 비고 |
| --- | --- | --- | --- |
| 2026-12-27 | (#270 RC-BE-01) CodeRabbit 2차 리뷰로 고친 설정 읽기, 테스트 경로, 중지 대상, 동시 실행 거부. 단위 테스트, 로컬 Docker | 단위 테스트 74건 통과. 라벨 기준 중지와 동시 실행 거부, SeaweedFS 유출 점검 통과. 내용은 [POC 기록](../testing/poc-recording.md) 3장 | 종료 코드 92는 단위 테스트로만 확인. R2 재실행, 60분 녹화, 실기기, `:app:build`는 미실행 |
| 2026-12-27 | (#270 RC-BE-01) CodeRabbit 리뷰로 고친 측정 도구. 단위 테스트, 같은 원자료의 수정 전후 비교, 로컬 Docker(MediaMTX 1.21.4, SeaweedFS 4.59) | 단위 테스트 63건 통과. RC-D023의 수치와 판정 불변. 디스크 감시(모의 조건), SeaweedFS 전체 검사, 유출 점검, 강제 종료 뒤 정리 통과. 내용은 [POC 기록](../testing/poc-recording.md) 3·6·10장 | R2 재실행, 60분 녹화, 실기기는 미실행(범위 제외). 제품 코드 변경이 없어 `:app:build`도 미실행(승인) |
| 2026-12-26~27 | (#270 RC-BE-01) RC-T001 녹화 기술 POC. 로컬 Docker(MediaMTX 1.21.4, SeaweedFS 4.59), R2, PC Chrome, Android Chrome(Galaxy S10 5G) | 모든 측정 항목 실행. 수치와 제약은 [POC 기록](../testing/poc-recording.md). PC·Android 송출·시청 회귀 정상(사용자 확인) | 측정 도구 단위 테스트 24건 통과. 리뷰에서 음성 오차 측정의 결함을 찾아 고치고 다시 쟀다. 제품 코드 변경이 없어 `:app:build`와 Gradle·Frontend 테스트는 미실행(승인) |
| 2026-12-26 | (#266 RC-DOC-01) 바뀐 문서의 링크·앵커·표 열 수, 원문 1의 수신본 일치와 원문 2의 줄 일치, 원문 요구사항 추적, 작업 선행의 순환, 비밀 값·내부 주소 검색, 개인 도구 docs_lint | 통과. docs_lint는 이번 변경과 무관한 기존 오류 1건(comment decisions의 FE-D176 참조) | 문서만 바꿔 Gradle·Frontend 테스트와 빌드는 미실행 |
