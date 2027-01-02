import { spawn } from 'node:child_process';
import { randomBytes, randomUUID } from 'node:crypto';

/**
 * Broadcast 독립 E2E의 SQL Fixture(BC-D014, FE-D105, 실행 대상 고정 FE-D108). Streaming 없이 LIVE·INTERRUPTED·ENDED를 만들 방법이 없으므로, 그 테스트가 앱으로
 * 만든 READY 방송 한 건을 E2E 전용 PostgreSQL(compose 프로젝트 yhs-e2e)에서 직접 바꾼다. 운영 코드에는 테스트 전용 API가 없다.
 *
 * - 대상: compose 프로젝트·서비스 라벨이 맞고 실행 중인 postgres 컨테이너가 정확히 하나일 때만 진행하고, 확인한 그 컨테이너 ID로
 *   `docker exec -i`를 부른다(확인과 실행 사이의 대상 바뀜 방지, 사라졌으면 실패).
 * - 호출: 셸 없이 인자 배열로 docker를 부르고, SQL은 상수 본문을 stdin으로 보낸다. 값은 psql 변수로 넘기고 SQL은 `:'변수'`(리터럴 인용)로만 읽는다.
 * - 원자성: `-1`(한 트랜잭션)·`ON_ERROR_STOP=1`. 대상 행 수가 1이 아니거나 사후 확인이 틀리면 예외로 상태 UPDATE·세션 이력 INSERT를 함께 롤백한다.
 *   롤백을 확인할 수 있는 것은 psql 스크립트 오류(종료 코드 3)뿐이고, 그 밖의 실패는 결과 불명으로 보고하고 E2E 스택 초기화를 안내한다.
 * - 불변식: DB CHECK(BC-D022)에 더해 활성 세션이 사용한 세션 이력에 있는지(BC-D059)와 시각을 확인한다. 시각 생성은 DB `now()`(트랜잭션 시작 시각), 마감 경과 확인은 `clock_timestamp()`(실제 현재 시각) 기준이고,
 *   INTERRUPTED 마감은 중단 시각 + 180초(BC-D010 도메인 상수와 같은 값)다. 유예를 늘리지 않고 Scheduler도 끄지 않는다.
 * 이 Fixture로 확인하는 것은 상태별 화면·응답 직렬화이고, 실제 Streaming 상태 전이 검증이 아니다(FE-D106 (4)).
 * 같은 실행 도구·안전장치로 채팅 기록(E2E-21, FE-D153)과 댓글(Comment 독립 E2E 페이지 넘김, FE-D196)도 넣는다. SQL은 용도마다 따로 둔다.
 */
export type FixtureState = 'LIVE' | 'INTERRUPTED' | 'ENDED';

export interface DockerResult {
  code: number;
  stdout: string;
  stderr: string;
}

/** docker CLI 실행(테스트에서 바꿔 끼운다). args는 셸을 거치지 않고 그대로 프로세스 인자가 된다. signal이 취소되면 프로세스를 끝낸다. */
export type DockerRunner = (args: readonly string[], input?: string, signal?: AbortSignal) => Promise<DockerResult>;

const COMPOSE_PROJECT = 'yhs-e2e';
const DB_SERVICE = 'postgres';
const STATES: readonly FixtureState[] = ['LIVE', 'INTERRUPTED', 'ENDED'];
/** psql 종료 코드 3: ON_ERROR_STOP으로 스크립트 오류에서 멈춤(이 Fixture는 -1이라 롤백 확정). */
const PSQL_SCRIPT_ERROR = 3;
/** `docker ps --no-trunc`의 전체 컨테이너 ID. */
const CONTAINER_ID_PATTERN = /^[0-9a-f]{64}$/;
/** docker·psql 오류를 그대로 오래 늘어놓지 않는다(실패 출력은 CI 로그에 남는다). */
const MAX_ERROR_TEXT = 500;

/**
 * 상수 SQL. 값은 set_config로 트랜잭션 지역 설정에 옮긴 뒤 DO 블록에서 읽는다(DO 본문 안에서는 psql 변수를 쓸 수 없다).
 * 세션 ID는 DB가 만든다(gen_random_uuid, PostgreSQL 13+ 내장).
 */
const STATE_SQL = `
SELECT set_config('e2e.broadcast_id', :'broadcast_id', true),
       set_config('e2e.owner_id', :'owner_id', true),
       set_config('e2e.target_state', :'target_state', true);
DO $fixture$
DECLARE
  b_id      bigint      := current_setting('e2e.broadcast_id')::bigint;
  o_id      bigint      := current_setting('e2e.owner_id')::bigint;
  target    text        := current_setting('e2e.target_state');
  t         timestamptz := now();
  sid       uuid        := gen_random_uuid();
  v_started timestamptz;
  n         integer;
BEGIN
  IF current_database() <> 'yhs' THEN
    RAISE EXCEPTION 'Fixture 대상이 E2E DB(yhs)가 아님: %', current_database();
  END IF;
  IF target NOT IN ('LIVE', 'INTERRUPTED', 'ENDED') THEN
    RAISE EXCEPTION 'Fixture 상태 값 오류: %', target;
  END IF;
  v_started := CASE target WHEN 'ENDED' THEN t - interval '10 minutes' ELSE t - interval '60 seconds' END;

  UPDATE broadcasts
     SET status = target,
         active_stream_session_id = sid,
         started_at = v_started,
         interrupted_at = CASE WHEN target = 'INTERRUPTED' THEN t END,
         reconnect_deadline_at = CASE WHEN target = 'INTERRUPTED' THEN t + interval '180 seconds' END,
         ended_at = CASE WHEN target = 'ENDED' THEN t - interval '5 minutes' END,
         version = version + 1,
         updated_at = t
   WHERE id = b_id AND owner_id = o_id AND status = 'READY' AND deleted_at IS NULL;
  GET DIAGNOSTICS n = ROW_COUNT;
  IF n <> 1 THEN
    RAISE EXCEPTION 'Fixture 대상 행 수 % (READY·미삭제·소유자 일치 방송 1건이어야 함)', n;
  END IF;

  INSERT INTO broadcast_stream_sessions (broadcast_id, stream_session_id, used_at) VALUES (b_id, sid, v_started);

  -- 사후 확인: 활성 세션이 사용한 세션 이력의 유일한 기록이고(BC-D059, 새로 시작한 방송), 상태·시각이 기대와 같다
  PERFORM 1
     FROM broadcasts b
    WHERE b.id = b_id
      AND b.status = target
      AND b.active_stream_session_id = sid
      AND (SELECT count(*) FROM broadcast_stream_sessions s WHERE s.broadcast_id = b_id) = 1
      AND EXISTS (SELECT 1 FROM broadcast_stream_sessions s
                   WHERE s.broadcast_id = b_id AND s.stream_session_id = b.active_stream_session_id AND s.used_at = b.started_at)
      AND (target <> 'INTERRUPTED' OR b.reconnect_deadline_at = b.interrupted_at + interval '180 seconds')
      -- 마감 경과는 트랜잭션 시작 시각(now())이 아니라 실제 현재 시각으로 본다. 시각 생성은 위의 now() 기준 그대로다
      AND (target <> 'INTERRUPTED' OR b.reconnect_deadline_at > clock_timestamp());
  IF NOT FOUND THEN
    RAISE EXCEPTION 'Fixture 사후 확인 실패(방송 %)', b_id;
  END IF;
END
$fixture$;
`;

/** 종료된 방송의 공개된 다시보기. 녹화·결과 테이블의 CHECK를 모두 지키는 최소 행이고 종료 시각은 방송과 같다(RC-D080). */
const RECORDING_SQL = `
SELECT set_config('e2e.broadcast_id', :'broadcast_id', true),
       set_config('e2e.owner_id', :'owner_id', true),
       set_config('e2e.duration_ms', :'duration_ms', true),
       set_config('e2e.size_bytes', :'size_bytes', true),
       set_config('e2e.stream_path_id', :'stream_path_id', true),
       set_config('e2e.process_token', :'process_token', true),
       set_config('e2e.timeline', :'timeline', true);
DO $fixture$
DECLARE
  v_path   text        := current_setting('e2e.stream_path_id');
  v_token  text        := current_setting('e2e.process_token');
  v_ms     bigint      := current_setting('e2e.duration_ms')::bigint;
  v_bytes  bigint      := current_setting('e2e.size_bytes')::bigint;
  t        timestamptz := now();
  r_id     bigint;
BEGIN
  IF current_database() <> 'yhs' THEN
    RAISE EXCEPTION 'Fixture 대상이 E2E DB(yhs)가 아님: %', current_database();
  END IF;

  INSERT INTO recordings (broadcast_id, owner_id, stream_path_id, status, admitted, boundary_state, ingest_finished_at,
                          process_token, process_started_at, published_at, broadcast_ended_at, created_at, updated_at)
  SELECT b.id, b.owner_id, v_path, 'PUBLISHED', true, 'NOT_REQUESTED', t, v_token, t, t, b.ended_at, t, t
    FROM broadcasts b
   WHERE b.id = current_setting('e2e.broadcast_id')::bigint
     AND b.owner_id = current_setting('e2e.owner_id')::bigint
     AND b.status = 'ENDED' AND b.ended_at IS NOT NULL AND b.deleted_at IS NULL
  RETURNING id INTO r_id;
  IF r_id IS NULL THEN
    RAISE EXCEPTION 'Fixture 대상 방송이 없음(종료·미삭제·소유자 일치 방송 1건이어야 함)';
  END IF;

  INSERT INTO recording_results (recording_id, process_token, input_duration_ms, input_bytes, has_audio, audio_observed,
                                 video_interval_ms, short_audio_loss_ms, over_estimated, over_ms, over_bytes, over_cause,
                                 relative_path, size_bytes, duration_ms, sha256, file_modified_at, object_key, object_etag,
                                 local_cleaned_at, created_at, updated_at)
  VALUES (r_id, v_token, v_ms, v_bytes, true, true, 100, 0, false, 0, 0, 'NONE',
          'processed/' || v_path || '/' || v_token || '.mp4', v_bytes, v_ms, md5(v_token) || md5(v_path), t,
          'recordings/' || v_path || '/' || v_token || '.mp4', 'e2e', t, t, t);

  -- 구간마다 마감된 원본 파일 하나. 파일 이름의 시각은 형식만 맞춘다
  WITH sections AS (
    SELECT s.*, (s.n - 1)::integer AS sequence, b.started_at + make_interval(secs => s."startedAfterMs" / 1000.0) AS section_started_at
      FROM ROWS FROM (jsonb_to_recordset(current_setting('e2e.timeline')::jsonb)
                      AS ("videoStartMs" bigint, "videoEndMs" bigint, "startedAfterMs" bigint)) WITH ORDINALITY AS s("videoStartMs", "videoEndMs", "startedAfterMs", n)
      JOIN broadcasts b ON b.id = current_setting('e2e.broadcast_id')::bigint
  ), segments AS (
    INSERT INTO recording_segments (recording_id, relative_path, start_order, started_at, registered_after_stop, closed_at, close_evidence,
                                    duration_ms, duration_source, size_bytes, modified_at, created_at, updated_at)
    SELECT r_id, 'live/' || v_path || '/' || to_char(section_started_at AT TIME ZONE 'UTC', 'YYYY-MM-DD_HH24-MI-SS-US') || '_Z.mp4', n, section_started_at,
           false, t, 'HOOK', "videoEndMs" - "videoStartMs", 'HOOK', v_bytes, t, t, t
      FROM sections
    RETURNING id, start_order
  )
  INSERT INTO recording_timeline (recording_id, sequence, segment_id, video_start_ms, video_end_ms, started_at)
  SELECT r_id, s.sequence, g.id, s."videoStartMs", s."videoEndMs", s.section_started_at
    FROM sections s
    JOIN segments g ON g.start_order = s.n;
END
$fixture$;
`;

/**
 * 다시보기의 채팅(E2E-25, FE-D257). 방송 시작부터의 시각을 정해 넣는다. ID는 DB가 배열 순서대로 발급한다(CH-D008). amount가 있으면 후원이고,
 * donation_id는 DONATION_MESSAGE_SQL과 같은 범위에서 이어서 쓴다.
 */
const REPLAY_CHATS_SQL = `
SELECT set_config('e2e.broadcast_id', :'broadcast_id', true),
       set_config('e2e.messages', :'messages', true);
DO $fixture$
DECLARE
  b_id     bigint := current_setting('e2e.broadcast_id')::bigint;
  first_id bigint := 9000000000000000000;
  v_start  timestamptz;
  m        jsonb;
  won      bigint;
BEGIN
  IF current_database() <> 'yhs' THEN
    RAISE EXCEPTION 'Fixture 대상이 E2E DB(yhs)가 아님: %', current_database();
  END IF;
  SELECT started_at INTO v_start FROM broadcasts WHERE id = b_id AND status = 'ENDED' AND deleted_at IS NULL;
  IF v_start IS NULL THEN
    RAISE EXCEPTION 'Fixture 대상 방송 없음(종료·미삭제 방송이어야 함)';
  END IF;
  FOR m IN SELECT value FROM jsonb_array_elements(current_setting('e2e.messages')::jsonb) LOOP
    won := (m ->> 'amount')::bigint;
    INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, content, donation_id, donation_amount, created_at)
    VALUES (b_id, (m ->> 'senderId')::bigint, CASE WHEN won IS NULL THEN gen_random_uuid() END,
            CASE WHEN won IS NULL THEN 'TEXT' ELSE 'DONATION' END, m ->> 'content',
            CASE WHEN won IS NOT NULL THEN (SELECT COALESCE(MAX(donation_id) + 1, first_id) FROM chat_messages WHERE donation_id >= first_id) END,
            won, v_start + make_interval(secs => (m ->> 'afterMs')::bigint / 1000.0));
  END LOOP;
END
$fixture$;
`;

/**
 * 이미 시작한 방송의 상태 전이(E2E-23, FE-D193). Broadcast 도메인 전이와 같은 열 규칙만 쓴다:
 * - INTERRUPTED(Broadcast.interrupt): LIVE에서만. 활성 세션·시작 시각 유지, 중단 시각 = 지금, 마감 = 중단 시각 + 180초(BC-D010).
 * - ENDED(Broadcast.end): INTERRUPTED에서만(E2E-23의 순서. 도메인의 LIVE→ENDED는 쓰지 않아 열지 않는다). 활성 세션·시작·중단 시각·마감 유지, 종료 시각 = 지금.
 * 새 세션을 만들지 않으므로 세션 이력을 건드리지 않는다. 시각은 마지막 LIVE 전이(사용한 세션 이력의 최대 시각) 이후여야 한다.
 */
const ADVANCE_SQL = `
SELECT set_config('e2e.broadcast_id', :'broadcast_id', true),
       set_config('e2e.owner_id', :'owner_id', true),
       set_config('e2e.target_state', :'target_state', true);
DO $fixture$
DECLARE
  b_id        bigint      := current_setting('e2e.broadcast_id')::bigint;
  o_id        bigint      := current_setting('e2e.owner_id')::bigint;
  target      text        := current_setting('e2e.target_state');
  t           timestamptz := now();
  sources     text[];
  v_status    text;
  v_sid       uuid;
  v_started   timestamptz;
  v_interrupt timestamptz;
  v_deadline  timestamptz;
  v_sessions  bigint;
  v_last_live timestamptz;
  n           integer;
BEGIN
  IF current_database() <> 'yhs' THEN
    RAISE EXCEPTION 'Fixture 대상이 E2E DB(yhs)가 아님: %', current_database();
  END IF;
  sources := CASE target WHEN 'INTERRUPTED' THEN ARRAY['LIVE'] WHEN 'ENDED' THEN ARRAY['INTERRUPTED'] END;
  IF sources IS NULL THEN
    RAISE EXCEPTION 'Fixture 상태 값 오류: %', target;
  END IF;

  SELECT status, active_stream_session_id, started_at, interrupted_at, reconnect_deadline_at
    INTO v_status, v_sid, v_started, v_interrupt, v_deadline
    FROM broadcasts
   WHERE id = b_id AND owner_id = o_id AND deleted_at IS NULL AND status = ANY (sources)
     FOR UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'Fixture 대상 행 수 0 (%·미삭제·소유자 일치 방송 1건이어야 함)', array_to_string(sources, '·');
  END IF;
  SELECT count(*), max(used_at) INTO v_sessions, v_last_live FROM broadcast_stream_sessions WHERE broadcast_id = b_id;
  IF v_last_live IS NULL OR t < v_last_live OR t < v_started OR (v_interrupt IS NOT NULL AND t < v_interrupt) THEN
    RAISE EXCEPTION 'Fixture 시각 오류: 전이 시각이 마지막 LIVE 전이·시작·중단 시각보다 이르다(방송 %)', b_id;
  END IF;

  UPDATE broadcasts
     SET status = target,
         interrupted_at = CASE WHEN target = 'INTERRUPTED' THEN t ELSE interrupted_at END,
         reconnect_deadline_at = CASE WHEN target = 'INTERRUPTED' THEN t + interval '180 seconds' ELSE reconnect_deadline_at END,
         ended_at = CASE WHEN target = 'ENDED' THEN t ELSE ended_at END,
         version = version + 1,
         updated_at = t
   WHERE id = b_id AND status = v_status AND active_stream_session_id = v_sid;
  GET DIAGNOSTICS n = ROW_COUNT;
  IF n <> 1 THEN
    RAISE EXCEPTION 'Fixture 대상 행 수 % (전이 직전 상태·세션과 같은 방송 1건이어야 함)', n;
  END IF;

  -- 사후 확인: 활성 세션·시작 시각·세션 이력이 그대로이고, 상태별 시각이 도메인 전이와 같다
  PERFORM 1
     FROM broadcasts b
    WHERE b.id = b_id
      AND b.status = target
      AND b.active_stream_session_id = v_sid
      AND b.started_at = v_started
      AND (SELECT count(*) FROM broadcast_stream_sessions s WHERE s.broadcast_id = b_id) = v_sessions
      AND EXISTS (SELECT 1 FROM broadcast_stream_sessions s WHERE s.broadcast_id = b_id AND s.stream_session_id = v_sid)
      AND (target <> 'INTERRUPTED' OR (b.interrupted_at = t AND b.reconnect_deadline_at = b.interrupted_at + interval '180 seconds'
                                       AND b.reconnect_deadline_at > clock_timestamp() AND b.ended_at IS NULL))
      AND (target <> 'ENDED' OR (b.ended_at = t AND b.interrupted_at IS NOT DISTINCT FROM v_interrupt
                                 AND b.reconnect_deadline_at IS NOT DISTINCT FROM v_deadline));
  IF NOT FOUND THEN
    RAISE EXCEPTION 'Fixture 사후 확인 실패(방송 %)', b_id;
  END IF;
END
$fixture$;
`;

/** 채팅 기록 준비(E2E-21, FE-D153 (2)). ID는 DB가 순서대로 발급한다(CH-D008: 직접 넣지 않음). 실시간 전파는 일어나지 않는다. */
const CHAT_HISTORY_SQL = `
SELECT set_config('e2e.broadcast_id', :'broadcast_id', true),
       set_config('e2e.sender_id', :'sender_id', true),
       set_config('e2e.message_count', :'message_count', true);
DO $fixture$
DECLARE
  b_id  bigint  := current_setting('e2e.broadcast_id')::bigint;
  s_id  bigint  := current_setting('e2e.sender_id')::bigint;
  total integer := current_setting('e2e.message_count')::integer;
BEGIN
  IF current_database() <> 'yhs' THEN
    RAISE EXCEPTION 'Fixture 대상이 E2E DB(yhs)가 아님: %', current_database();
  END IF;
  PERFORM 1 FROM broadcasts WHERE id = b_id AND owner_id = s_id AND deleted_at IS NULL;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'Fixture 대상 방송 없음(미삭제·소유자 일치 방송이어야 함)';
  END IF;
  FOR n IN 1..total LOOP
    INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, content, created_at)
    VALUES (b_id, s_id, gen_random_uuid(), 'TEXT', '기록 ' || n, now() - make_interval(secs => total - n));
  END LOOP;
END
$fixture$;
`;

/**
 * 후원 메시지 한 건 준비(E2E-22, FE-D234 (4)). chat_messages에만 넣고 Donation 거래·Outbox는 읽지도 바꾸지도 않는다.
 * 유형별 필수 값(CH-D071): client_message_id는 비우고, 금액은 양수, 메시지가 없으면 content는 NULL이다. 작성자는 방송 소유자가 아닌 실제 회원이다(DN-D004).
 * donation_id는 BIGINT UNIQUE다. Donation이 1부터 발급하는 값과 겹치지 않게 9×10^18부터 쓰고, 이미 넣은 값이 있으면 그 다음 값을 쓴다.
 * 실시간 전파는 일어나지 않는다. 화면이 연결되기 전에 불러야 CH-D008의 저장 순서와 어긋나지 않는다.
 */
const DONATION_MESSAGE_SQL = `
SELECT set_config('e2e.broadcast_id', :'broadcast_id', true),
       set_config('e2e.donor_id', :'donor_id', true),
       set_config('e2e.amount', :'amount', true),
       set_config('e2e.content', :'content', true);
DO $fixture$
DECLARE
  b_id     bigint := current_setting('e2e.broadcast_id')::bigint;
  d_id     bigint := current_setting('e2e.donor_id')::bigint;
  won      bigint := current_setting('e2e.amount')::bigint;
  first_id bigint := 9000000000000000000;
BEGIN
  IF current_database() <> 'yhs' THEN
    RAISE EXCEPTION 'Fixture 대상이 E2E DB(yhs)가 아님: %', current_database();
  END IF;
  PERFORM 1 FROM broadcasts WHERE id = b_id AND owner_id <> d_id AND deleted_at IS NULL;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'Fixture 대상 방송 없음(미삭제이고 후원자가 소유자가 아닌 방송이어야 함)';
  END IF;
  PERFORM 1 FROM members WHERE id = d_id;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'Fixture 후원자 회원 없음';
  END IF;
  INSERT INTO chat_messages (broadcast_id, sender_id, message_type, content, donation_id, donation_amount, created_at)
  SELECT b_id, d_id, 'DONATION', NULLIF(current_setting('e2e.content'), ''), COALESCE(MAX(donation_id) + 1, first_id), won, now()
    FROM chat_messages
   WHERE donation_id >= first_id;
END
$fixture$;
`;

/** 댓글 Fixture 한 번에 넣을 수 있는 최대 건수. 목록 size 상한(CM-D014)과 같고, 페이지 넘김 확인(21건)에 충분하다. */
export const MAX_FIXTURE_COMMENTS = 100;

/**
 * 댓글 준비(Comment 독립 E2E 페이지 넘김, FE-D196). 그 테스트가 만든 방송(미삭제·소유자 일치)에 댓글이 없을 때만, 소유자가 쓴
 * `댓글 1`~`댓글 N`을 넣는다. 작성 시각은 1시간 전부터 1초 간격(번호가 클수록 최신)이라 최신순 결과가 정해지고, 이 뒤에 화면에서 쓴 댓글은
 * 항상 더 최신이다. ID는 DB가 발급하고 version은 새 Entity와 같은 0이다. Chat Fixture의 SQL·함수는 쓰지 않는다.
 */
const COMMENT_SQL = `
SELECT set_config('e2e.broadcast_id', :'broadcast_id', true),
       set_config('e2e.author_id', :'author_id', true),
       set_config('e2e.comment_count', :'comment_count', true);
DO $fixture$
DECLARE
  b_id  bigint      := current_setting('e2e.broadcast_id')::bigint;
  a_id  bigint      := current_setting('e2e.author_id')::bigint;
  total integer     := current_setting('e2e.comment_count')::integer;
  base  timestamptz := now() - interval '1 hour';
  n     integer;
BEGIN
  IF current_database() <> 'yhs' THEN
    RAISE EXCEPTION 'Fixture 대상이 E2E DB(yhs)가 아님: %', current_database();
  END IF;
  PERFORM 1 FROM broadcasts WHERE id = b_id AND owner_id = a_id AND deleted_at IS NULL;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'Fixture 대상 방송 없음(미삭제·소유자 일치 방송이어야 함)';
  END IF;
  PERFORM 1 FROM comments WHERE broadcast_id = b_id;
  IF FOUND THEN
    RAISE EXCEPTION 'Fixture 대상 방송에 이미 댓글이 있음(예상 건수·정렬을 정할 수 없음)';
  END IF;
  FOR i IN 1..total LOOP
    INSERT INTO comments (broadcast_id, author_id, content, version, created_at, updated_at)
    VALUES (b_id, a_id, '댓글 ' || i, 0, base + make_interval(secs => i), base + make_interval(secs => i));
  END LOOP;
  SELECT count(*) INTO n FROM comments WHERE broadcast_id = b_id AND deleted_at IS NULL;
  IF n <> total THEN
    RAISE EXCEPTION 'Fixture 사후 확인 실패: 댓글 % 건(기대 %)', n, total;
  END IF;
END
$fixture$;
`;

/** 녹화의 내부 처리 단계(진단용, 읽기 전용). 송출 경로와 처리 토큰은 객체 키가 되므로 읽지 않는다. docker를 끝내도 남는 조회는 서버가 멈춘다(상한은 recordingWait.ts의 진단 상한과 같다). */
const RECORDING_STAGE_SQL = `
\\pset format unaligned
\\pset tuples_only on
SET TRANSACTION READ ONLY;
SET LOCAL statement_timeout = '5s';
SELECT json_build_object(
         'status', r.status, 'stopReason', r.stop_reason, 'boundary', r.boundary_state, 'holdReason', r.hold_reason,
         'failedStage', r.failed_stage, 'failureCount', r.failure_count, 'nextRetryAt', r.next_retry_at,
         'ingestFinishedAt', r.ingest_finished_at, 'processStartedAt', r.process_started_at, 'publishedAt', r.published_at,
         'deletedAt', r.deleted_at, 'purgedAt', r.purged_at,
         'segments', (SELECT count(*) FROM recording_segments s WHERE s.recording_id = r.id),
         'closedSegments', (SELECT count(*) FROM recording_segments s WHERE s.recording_id = r.id AND s.closed_at IS NOT NULL))
  FROM recordings r
 WHERE r.broadcast_id = :'broadcast_id'::bigint;
`;

function assertSafeId(name: string, value: number): void {
  if (!Number.isSafeInteger(value) || value <= 0) {
    throw new Error(`Fixture 입력 오류: ${name}는 양의 안전 정수여야 합니다`);
  }
}

function clip(text: string): string {
  const trimmed = text.trim();
  return trimmed.length > MAX_ERROR_TEXT ? `${trimmed.slice(0, MAX_ERROR_TEXT)}…` : trimmed;
}

/**
 * 기본 실행기: 셸 없이 docker를 부르고 stdin에 input을 쓴다. stdin 쓰기 오류(EPIPE 등)는 저장해 두고, docker가 0으로 끝나도
 * 성공으로 보지 않는다(SQL이 다 전달됐는지 알 수 없다). docker가 비정상 종료하면 그 종료 코드와 stderr를 그대로 돌려준다.
 */
const runDocker: DockerRunner = (args, input, signal) =>
  new Promise((resolve, reject) => {
    signal?.throwIfAborted();
    const child = spawn('docker', [...args], { shell: false, windowsHide: true, ...(signal && { signal }) });
    let stdout = '';
    let stderr = '';
    let stdinError: Error | undefined;
    child.stdout.setEncoding('utf8').on('data', (chunk: string) => (stdout += chunk));
    child.stderr.setEncoding('utf8').on('data', (chunk: string) => (stderr += chunk));
    child.stdin.on('error', (error: Error) => (stdinError = error));
    child.on('error', reject);
    child.on('close', (code) => {
      const exit = code ?? -1;
      if (exit === 0 && stdinError !== undefined) reject(new Error(`docker stdin 전달 실패: ${stdinError.message}`));
      else resolve({ code: exit, stdout, stderr });
    });
    child.stdin.end(input ?? '');
  });

/**
 * 대상 컨테이너를 확인하고 그 전체 ID를 돌려준다. 실행은 이 ID에 묶는다: 확인과 실행 사이에 스택이 바뀌어도 확인하지 않은 컨테이너에
 * 쓰지 않고, 그 컨테이너가 사라지거나 멈췄으면 `docker exec`가 실패한다(다른 대상을 다시 찾지 않는다).
 */
async function verifiedE2eDatabaseContainerId(run: DockerRunner): Promise<string> {
  const result = await run([
    'ps',
    '--filter',
    `label=com.docker.compose.project=${COMPOSE_PROJECT}`,
    '--filter',
    `label=com.docker.compose.service=${DB_SERVICE}`,
    '--filter',
    'status=running',
    '--no-trunc',
    '--format',
    '{{.ID}}',
  ]);
  const ids = result.stdout.split(/\r?\n/).map((line) => line.trim()).filter((line) => line !== '');
  if (result.code !== 0 || ids.length !== 1) {
    throw new Error(
      `Fixture 대상 확인 실패: compose 프로젝트 ${COMPOSE_PROJECT}의 실행 중인 ${DB_SERVICE} 컨테이너가 정확히 하나여야 합니다` +
        ` (발견 ${ids.length}개, 종료 코드 ${result.code}). test-spec 3장의 E2E 기동 절차를 확인하세요.`,
    );
  }
  const id = ids[0] as string;
  // docker 출력이라도 다음 명령의 인자가 되므로 전체 ID 형식만 받는다(옵션처럼 해석될 값 차단)
  if (!CONTAINER_ID_PATTERN.test(id)) {
    throw new Error('Fixture 대상 확인 실패: docker가 돌려준 컨테이너 ID 형식이 아닙니다');
  }
  return id;
}

/** 그 테스트가 만든 READY 방송 한 건(소유자 일치)을 주어진 상태로 바꾼다. */
export async function applyBroadcastState(
  target: { broadcastId: number; ownerId: number; state: FixtureState },
  run: DockerRunner = runDocker,
): Promise<void> {
  assertSafeId('방송 ID', target.broadcastId);
  assertSafeId('회원 ID', target.ownerId);
  if (!STATES.includes(target.state)) throw new Error('Fixture 입력 오류: 허용하지 않은 상태 값입니다');

  await runFixtureSql(
    STATE_SQL,
    { broadcast_id: String(target.broadcastId), owner_id: String(target.ownerId), target_state: target.state },
    run,
  );
}

/** 이미 시작한 방송이 E2E-23에서 거치는 전이(FE-D193). 기존 applyBroadcastState와 같은 대상 확인·실행 경로를 쓰고 그 계약은 바꾸지 않는다. */
export type AdvanceState = 'INTERRUPTED' | 'ENDED';
const ADVANCE_STATES: readonly AdvanceState[] = ['INTERRUPTED', 'ENDED'];

/** 그 테스트가 시작한 방송 한 건(소유자 일치, LIVE→INTERRUPTED 또는 INTERRUPTED→ENDED)을 도메인 전이 규칙대로 바꾼다. 조건이 틀리면 전체를 롤백한다. */
export async function advanceBroadcastState(
  target: { broadcastId: number; ownerId: number; state: AdvanceState },
  run: DockerRunner = runDocker,
): Promise<void> {
  assertSafeId('방송 ID', target.broadcastId);
  assertSafeId('회원 ID', target.ownerId);
  if (!ADVANCE_STATES.includes(target.state)) throw new Error('Fixture 입력 오류: 허용하지 않은 상태 값입니다');

  await runFixtureSql(
    ADVANCE_SQL,
    { broadcast_id: String(target.broadcastId), owner_id: String(target.ownerId), target_state: target.state },
    run,
  );
}

/** 그 테스트가 만든 방송에 소유자가 쓴 채팅 기록(`기록 1`~`기록 N`, 오래된 것부터)을 넣는다. */
export async function insertChatHistory(
  target: { broadcastId: number; senderId: number; count: number },
  run: DockerRunner = runDocker,
): Promise<void> {
  assertSafeId('방송 ID', target.broadcastId);
  assertSafeId('회원 ID', target.senderId);
  assertSafeId('메시지 수', target.count);
  await runFixtureSql(
    CHAT_HISTORY_SQL,
    { broadcast_id: String(target.broadcastId), sender_id: String(target.senderId), message_count: String(target.count) },
    run,
  );
}

/** 그 테스트가 만든 방송에 다른 회원이 후원한 메시지 한 건을 넣는다. content가 null이면 메시지 없는 후원이다. */
export async function insertDonationMessage(
  target: { broadcastId: number; donorId: number; amount: number; content: string | null },
  run: DockerRunner = runDocker,
): Promise<void> {
  assertSafeId('방송 ID', target.broadcastId);
  assertSafeId('회원 ID', target.donorId);
  assertSafeId('후원 금액', target.amount);
  const { content } = target;
  if (content !== null && (content === '' || content !== content.trim() || [...content].length > 300)) {
    throw new Error('Fixture 입력 오류: 후원 메시지는 앞뒤 공백 없는 1~300자여야 합니다');
  }
  await runFixtureSql(
    DONATION_MESSAGE_SQL,
    { broadcast_id: String(target.broadcastId), donor_id: String(target.donorId), amount: String(target.amount), content: content ?? '' },
    run,
  );
}

/** 그 테스트가 만든 방송(댓글 없음)에 소유자가 쓴 댓글(`댓글 1`~`댓글 N`, 번호가 클수록 최신)을 넣는다. N은 1~MAX_FIXTURE_COMMENTS. */
export async function insertComments(
  target: { broadcastId: number; authorId: number; count: number },
  run: DockerRunner = runDocker,
): Promise<void> {
  assertSafeId('방송 ID', target.broadcastId);
  assertSafeId('회원 ID', target.authorId);
  assertSafeId('댓글 수', target.count);
  if (target.count > MAX_FIXTURE_COMMENTS) {
    throw new Error(`Fixture 입력 오류: 댓글 수는 ${MAX_FIXTURE_COMMENTS}건 이하여야 합니다`);
  }
  await runFixtureSql(
    COMMENT_SQL,
    { broadcast_id: String(target.broadcastId), author_id: String(target.authorId), comment_count: String(target.count) },
    run,
  );
}

/** 영상의 한 구간. startedAfterMs는 방송 시작부터 그 구간을 송출하기 시작할 때까지다. */
export interface FixtureSection {
  videoStartMs: number;
  videoEndMs: number;
  startedAfterMs: number;
}

/**
 * 그 테스트가 끝낸 방송(ENDED)에 공개된 다시보기 하나를 넣는다(E2E-25, FE-D251). Storage에는 올리지 않고 객체 키만 돌려준다.
 * 로컬 파일은 이미 정리한 것으로 두어 정리 작업이 파일을 찾지 않는다.
 */
export async function insertPublishedRecording(
  target: { broadcastId: number; ownerId: number; durationMs: number; sizeBytes: number; timeline: readonly FixtureSection[] },
  run: DockerRunner = runDocker,
): Promise<{ objectKey: string }> {
  assertSafeId('방송 ID', target.broadcastId);
  assertSafeId('회원 ID', target.ownerId);
  assertSafeId('영상 길이', target.durationMs);
  assertSafeId('파일 크기', target.sizeBytes);
  const { timeline } = target;
  if (timeline.length === 0 || timeline.some((section, i) => section.videoStartMs !== (timeline[i - 1]?.videoEndMs ?? 0)) || timeline.at(-1)!.videoEndMs !== target.durationMs) {
    throw new Error('Fixture 입력 오류: 타임라인은 0부터 영상 길이까지 이어져야 합니다');
  }
  const streamPathId = randomBytes(16).toString('hex');
  const token = randomUUID();
  await runFixtureSql(
    RECORDING_SQL,
    {
      broadcast_id: String(target.broadcastId),
      owner_id: String(target.ownerId),
      duration_ms: String(target.durationMs),
      size_bytes: String(target.sizeBytes),
      stream_path_id: streamPathId,
      process_token: token,
      timeline: JSON.stringify(timeline),
    },
    run,
  );
  return { objectKey: `recordings/${streamPathId}/${token}.mp4` };
}

/** 그 테스트가 끝낸 방송(ENDED)에 방송 시작부터 afterMs 뒤(음수면 시작 전)에 쓴 채팅을 넣는다. 배열 순서가 messageId 순서다. amount가 있으면 후원이다. */
export async function insertReplayChats(
  target: { broadcastId: number; messages: readonly { senderId: number; afterMs: number; content: string; amount?: number }[] },
  run: DockerRunner = runDocker,
): Promise<void> {
  assertSafeId('방송 ID', target.broadcastId);
  if (target.messages.length === 0) throw new Error('Fixture 입력 오류: 채팅이 없습니다');
  for (const { senderId, afterMs, content, amount } of target.messages) {
    assertSafeId('회원 ID', senderId);
    if (!Number.isSafeInteger(afterMs)) throw new Error('Fixture 입력 오류: 시각은 안전 정수여야 합니다');
    if (amount !== undefined) assertSafeId('후원 금액', amount);
    if (content === '') throw new Error('Fixture 입력 오류: 채팅 내용이 없습니다');
  }
  await runFixtureSql(REPLAY_CHATS_SQL, { broadcast_id: String(target.broadcastId), messages: JSON.stringify(target.messages) }, run);
}

/** 확인한 E2E DB에서 상수 SQL을 한 트랜잭션으로 실행한다. 값은 psql 변수로만 넘긴다. */
async function runFixtureSql(sql: string, variables: Record<string, string>, run: DockerRunner): Promise<string> {
  const containerId = await verifiedE2eDatabaseContainerId(run);
  let result: DockerResult;
  try {
    result = await run(
      [
        'exec', '-i', containerId,
        'psql', '-X', '-q', '-1', '-v', 'ON_ERROR_STOP=1', '-U', 'yhs', '-d', 'yhs',
        ...Object.entries(variables).flatMap(([name, value]) => ['-v', `${name}=${value}`]),
        '-f', '-',
      ],
      sql,
    );
  } catch (error) {
    throw unknownOutcome(`: ${error instanceof Error ? error.message : String(error)}`);
  }
  // 종료 코드 3만 psql 스크립트 오류다: ON_ERROR_STOP + 한 트랜잭션(-1)이라 롤백이 확정된다
  if (result.code === PSQL_SCRIPT_ERROR) {
    throw new Error(`Fixture 실패(psql 오류로 롤백됨, 종료 코드 ${result.code}): ${clip(result.stderr)}`);
  }
  if (result.code !== 0) throw unknownOutcome(`(종료 코드 ${result.code}): ${clip(result.stderr)}`);
  return result.stdout.trim();
}

/**
 * 롤백을 확인하지 못한 실패. 연결 끊김·docker 오류 등에서는 커밋 여부를 알 수 없으므로 롤백됐다고 말하지 않는다.
 * 자동 재시도·복구는 하지 않고 E2E 스택 초기화를 안내한다.
 */
function unknownOutcome(cause: string): Error {
  return new Error(
    `Fixture 결과 불명${cause}. Fixture 변경(방송 상태·세션 이력, 채팅 기록, 댓글 또는 다시보기)이 이미 커밋됐을 수 있습니다. ` +
      `E2E 스택을 초기화한 뒤(\`docker compose -p ${COMPOSE_PROJECT} -f infrastructure/docker/e2e/compose.yml down -v\`, test-spec 3장) 다시 실행하세요.`,
  );
}

/** 그 방송의 녹화가 지금 어느 내부 단계에 있는지 읽는다(FE-D265). 실패 원인을 알리는 데만 쓴다. 합격 판정은 API와 화면으로 한다. signal로 취소할 수 있다. */
export async function readRecordingStage(broadcastId: number, run: DockerRunner = runDocker, signal?: AbortSignal): Promise<string> {
  assertSafeId('방송 ID', broadcastId);
  return (await runFixtureSql(RECORDING_STAGE_SQL, { broadcast_id: String(broadcastId) }, (args, input) => run(args, input, signal))) || '녹화 행 없음';
}
