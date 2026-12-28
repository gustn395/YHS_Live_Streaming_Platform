import { deleteMediaSession, isMediaError, MediaError, postOffer, type MediaFailure } from './mediaFetch';
import { isMediaUrl, type MediaKind } from './mediaUrl';

/** 연결 상태 알림. failed·closed는 끝난 상태이고 둘 중 하나만 한 번 온다. disconnected는 저절로 복구될 수 있다. */
export type MediaConnectionState =
  | { kind: 'connected' }
  | { kind: 'disconnected' }
  | { kind: 'failed'; failure: MediaFailure }
  | { kind: 'closed' };

/**
 * 서버 세션 정리 결과. 로컬 연결은 이 결과와 관계없이 이미 닫혔다.
 * - deleted: 서버 세션을 지웠거나 이미 없었다
 * - delete-failed: DELETE가 실패했다. 서버 세션이 남아 있을 수 있다
 * - not-acquired: Location을 확보하지 못해 DELETE를 보내지 않았다. 서버 세션이 있는지 모를 수 있고 서버 정리 정책에 맡긴다
 */
export type SessionCleanup = 'deleted' | 'delete-failed' | 'not-acquired';

export interface MediaConnection {
  /**
   * 로컬 연결을 바로 닫고 서버 세션 정리 결과를 돌려준다. 던지지 않는다. 여러 번 불러도 정리는 한 번이고 결과가 같으며,
   * 실패로 이미 정리된 뒤에는 그때의 결과를 준다. 캡처(MediaStream 트랙)는 멈추지 않는다(FE-D112).
   */
  close(): Promise<SessionCleanup>;
}

export interface PublishConnection extends MediaConnection {
  /** 같은 연결에서 보내는 영상만 바꾼다(FE-D115). 재협상하지 않는다. 연결이 없거나 바꾸지 못하면 거부하고 연결은 그대로 둔다. */
  replaceVideoTrack(track: MediaStreamTrack): Promise<void>;
}

export interface PlaybackConnection extends MediaConnection {
  /** 받은 트랙이 들어오는 스트림. */
  readonly stream: MediaStream;
}

interface ConnectionOptions {
  /** 동기로 부른다. 던지면 close()를 부른 쪽이나 처리되지 않은 오류로 전달되므로 던지지 않아야 한다. */
  onStateChange: (state: MediaConnectionState) => void;
}

const GATHERING_TIMEOUT_MS = 3_000;
const CONNECT_TIMEOUT_MS = 15_000;
const CODEC_CHECK_INTERVAL_MS = 1_000;
const CODEC_CHECK_LIMIT = 10;

export function isH264(mimeType: string): boolean {
  return mimeType.toLowerCase() === 'video/h264';
}

/** 브라우저가 보낼 수 있는 영상 코덱. 알 수 없으면 빈 배열이다. */
function videoSendCodecs(): RTCRtpCodec[] {
  try {
    return RTCRtpSender.getCapabilities('video')?.codecs ?? [];
  } catch {
    return [];
  }
}

/** 브라우저가 H264를 보낼 수 있는가. 확인할 수 없으면 null이다(FE-D245 (2)). */
export function supportsH264(): boolean | null {
  const codecs = videoSendCodecs();
  return codecs.length === 0 ? null : codecs.some(({ mimeType }) => isH264(mimeType));
}

/** H264를 맨 앞에 두고 나머지 코덱도 유지한다. 지정하지 못하면 브라우저 기본 순서로 송출한다(FE-D243). */
function preferH264(transceiver: RTCRtpTransceiver): void {
  const codecs = videoSendCodecs();
  const h264 = codecs.filter(({ mimeType }) => isH264(mimeType));
  if (h264.length === 0) return;
  try {
    transceiver.setCodecPreferences([...h264, ...codecs.filter(({ mimeType }) => !isH264(mimeType))]);
  } catch {
    // 라이브가 먼저다. 실제로 무엇을 보내는지는 통계로 따로 확인한다(FE-D244)
  }
}

/** 실제로 보내고 있는 영상 코덱의 MIME 타입. 아직 보낸 패킷이 없거나 통계에 없으면 null이다. */
async function sendingVideoCodec(pc: RTCPeerConnection): Promise<string | null> {
  const report = (await pc.getStats()) as ReadonlyMap<string, { type: string; kind?: string; codecId?: string; packetsSent?: number; mimeType?: string }>;
  for (const { type, kind, codecId, packetsSent = 0 } of report.values()) {
    if (type === 'outbound-rtp' && kind === 'video' && codecId !== undefined && packetsSent > 0) return report.get(codecId)?.mimeType ?? null;
  }
  return null;
}

/** ICE 후보를 다 모을 때까지, 최대 3초 기다린다. 넘으면 모은 것까지로 진행한다. */
function waitForCandidates(pc: RTCPeerConnection): Promise<void> {
  return new Promise((resolve) => {
    const check = () => {
      if (pc.iceGatheringState === 'complete') done();
    };
    const done = () => {
      clearTimeout(timer);
      pc.removeEventListener('icegatheringstatechange', check);
      resolve();
    };
    const timer = setTimeout(done, GATHERING_TIMEOUT_MS);
    pc.addEventListener('icegatheringstatechange', check);
    check();
  });
}

/**
 * WHIP·WHEP 연결 하나의 생명주기(FE-D112). 방송 상태 판단·자동 재시도·재연결 API 호출은 하지 않는다.
 *
 * 끝나면(cleanup !== null) 되돌아가지 않는다. 기다림 뒤와 이벤트마다 확인해 늦은 작업이 연결을 되살리지 못하게 한다.
 * POST 중에 끝나도 요청을 끊지 않고 응답을 기다린다. Location을 받아야 서버 세션을 지울 수 있기 때문이다.
 */
function openConnection(
  kind: MediaKind,
  url: string,
  credential: string | null,
  configure: (pc: RTCPeerConnection, isEnded: () => boolean) => void,
  onStateChange: (state: MediaConnectionState) => void,
): MediaConnection {
  let pc: RTCPeerConnection | null = null;
  let connectTimer: ReturnType<typeof setTimeout> | undefined;
  let sessionUrl: string | null = null;
  /** POST가 끝나는 시점. 결과와 관계없이 성공으로 끝난다. */
  let posted: Promise<unknown> = Promise.resolve();
  let cleanup: Promise<SessionCleanup> | null = null;

  const isEnded = () => cleanup !== null;

  const end = (state: MediaConnectionState): Promise<SessionCleanup> => {
    if (cleanup !== null) return cleanup;
    cleanup = posted.then(async () => {
      if (sessionUrl === null) return 'not-acquired';
      return (await deleteMediaSession(sessionUrl)) ? 'deleted' : 'delete-failed';
    });
    clearTimeout(connectTimer);
    pc?.close();
    const result = cleanup;
    onStateChange(state);
    return result;
  };
  const fail = (failure: MediaFailure) => void end({ kind: 'failed', failure });

  const handleConnectionState = (peer: RTCPeerConnection) => {
    if (isEnded()) return;
    switch (peer.connectionState) {
      case 'connected':
        clearTimeout(connectTimer);
        onStateChange({ kind: 'connected' });
        break;
      case 'disconnected':
        onStateChange({ kind: 'disconnected' });
        break;
      case 'failed':
        fail({ kind: 'connection-failed' });
        break;
    }
  };

  const connect = async () => {
    if (!isMediaUrl(url, kind)) throw new MediaError({ kind: 'invalid-url' });
    const peer = new RTCPeerConnection();
    pc = peer;
    peer.addEventListener('connectionstatechange', () => handleConnectionState(peer));
    configure(peer, isEnded);

    await peer.setLocalDescription(await peer.createOffer());
    await waitForCandidates(peer);
    if (isEnded()) return;

    const sdp = peer.localDescription?.sdp ?? '';
    const post = postOffer(url, sdp, credential, (created) => {
      sessionUrl = created;
    });
    posted = post.catch(() => undefined);
    const answer = await post;
    if (isEnded()) return;

    connectTimer = setTimeout(() => fail({ kind: 'timeout' }), CONNECT_TIMEOUT_MS);
    try {
      await peer.setRemoteDescription({ type: 'answer', sdp: answer });
    } catch {
      throw new MediaError({ kind: 'invalid-response' });
    }
  };
  connect().catch((error: unknown) => fail(isMediaError(error) ? error.failure : { kind: 'connection-failed' }));

  return { close: () => end({ kind: 'closed' }) };
}

export interface PublishOptions extends ConnectionOptions {
  publishUrl: string;
  /** 1회용 송출 자격증명(ST-D020). */
  credential: string;
  /** 보낼 캡처. 트랙의 시작과 정리는 호출한 화면이 맡는다(FE-D112). */
  stream: MediaStream;
  /**
   * 실제로 보내는 영상 코덱의 MIME 타입을 연결마다 최대 한 번 알린다(FE-D244). 끝내 확인하지 못하면 부르지 않는다.
   * 연결 중에 코덱이 바뀌어도 다시 알리지 않는다. onStateChange처럼 던지지 않아야 한다.
   */
  onVideoCodec: (mimeType: string) => void;
}

/** WHIP 송출을 시작한다. 실패도 onStateChange로 알린다. */
export function startPublish({ publishUrl, credential, stream, onStateChange, onVideoCodec }: PublishOptions): PublishConnection {
  let peer: RTCPeerConnection | null = null;
  let videoSender: RTCRtpSender | null = null;
  let codecChecks = 0;
  let codecTimer: ReturnType<typeof setTimeout> | undefined;
  let ended = false;

  const checkCodec = async (pc: RTCPeerConnection) => {
    codecChecks += 1;
    // 확인하지 못해도 송출 연결은 그대로 둔다
    const mimeType = await sendingVideoCodec(pc).catch(() => null);
    if (ended) return;
    if (mimeType !== null) onVideoCodec(mimeType);
    else if (codecChecks < CODEC_CHECK_LIMIT) codecTimer = setTimeout(() => void checkCodec(pc), CODEC_CHECK_INTERVAL_MS);
  };
  const configure = (pc: RTCPeerConnection) => {
    peer = pc;
    for (const track of stream.getTracks()) {
      const transceiver = pc.addTransceiver(track, { direction: 'sendonly', streams: [stream] });
      if (track.kind !== 'video') continue;
      videoSender = transceiver.sender;
      preferH264(transceiver);
    }
  };
  const handleState = (state: MediaConnectionState) => {
    if (state.kind === 'failed' || state.kind === 'closed') {
      ended = true;
      clearTimeout(codecTimer);
    } else if (state.kind === 'connected' && codecChecks === 0 && peer !== null) {
      void checkCodec(peer);
    }
    onStateChange(state);
  };
  const connection = openConnection('whip', publishUrl, credential, configure, handleState);
  return {
    ...connection,
    async replaceVideoTrack(track) {
      if (videoSender === null) throw new Error('송출 영상 없음');
      await videoSender.replaceTrack(track);
    },
  };
}

export interface PlaybackOptions extends ConnectionOptions {
  playbackUrl: string;
}

/** WHEP 시청을 시작한다. 실패도 onStateChange로 알린다. */
export function startPlayback({ playbackUrl, onStateChange }: PlaybackOptions): PlaybackConnection {
  const stream = new MediaStream();
  const configure = (pc: RTCPeerConnection, isEnded: () => boolean) => {
    pc.addTransceiver('video', { direction: 'recvonly' });
    pc.addTransceiver('audio', { direction: 'recvonly' });
    pc.addEventListener('track', ({ track }) => {
      if (!isEnded()) stream.addTrack(track);
    });
  };
  return { stream, ...openConnection('whep', playbackUrl, null, configure, onStateChange) };
}
