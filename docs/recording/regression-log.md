# recording — regression-log

실제로 실행한 테스트 결과만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 실행 기록

제품 기능 테스트 기록은 아직 없다. 아래는 POC와 문서 검증이다.

| 날짜 | 범위 | 결과 | 비고 |
| --- | --- | --- | --- |
| 2026-12-26~27 | (#270 RC-BE-01) RC-T001 녹화 기술 POC. 로컬 Docker(MediaMTX 1.21.4, SeaweedFS 4.59), R2, PC Chrome, Android Chrome(Galaxy S10 5G) | 모든 측정 항목 실행. 수치와 제약은 [POC 기록](../testing/poc-recording.md). PC·Android 송출·시청 회귀 정상(사용자 확인) | 측정 도구 단위 테스트 24건 통과. 리뷰에서 음성 오차 측정의 결함을 찾아 고치고 다시 쟀다. 제품 코드 변경이 없어 `:app:build`와 Gradle·Frontend 테스트는 미실행(승인) |
| 2026-12-26 | (#266 RC-DOC-01) 바뀐 문서의 링크·앵커·표 열 수, 원문 1의 수신본 일치와 원문 2의 줄 일치, 원문 요구사항 추적, 작업 선행의 순환, 비밀 값·내부 주소 검색, 개인 도구 docs_lint | 통과. docs_lint는 이번 변경과 무관한 기존 오류 1건(comment decisions의 FE-D176 참조) | 문서만 바꿔 Gradle·Frontend 테스트와 빌드는 미실행 |
