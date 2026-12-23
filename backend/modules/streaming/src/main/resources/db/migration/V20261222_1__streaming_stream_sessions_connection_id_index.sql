-- 연결 식별자 조회 인덱스(RF-07 RF-F49). 근거 수치·채택 판단의 원본은 docs/refactoring/decisions.md RF-D028이다.
-- Publish·종료 Hook(PublishSignalService)과 대사의 남은 송출 정리(StreamReconciliationService)가 MediaMTX 연결 식별자로
-- 세션을 찾는다(StreamSessionJpaRepository.findByConnectionId). 대사는 송출 중 연결마다 한 번씩 조회한다.
-- 일반 CREATE INDEX라 만드는 동안 stream_sessions 쓰기는 기다린다. 기존 인스턴스의 요청·쓰기가 끝난 뒤 새 앱을 기동하는 배포 전제는
-- RF-D028에 있다(회귀 검증: StreamSessionConnectionIdIndexTest).
CREATE INDEX ix_stream_sessions_connection_id ON stream_sessions (connection_id);
