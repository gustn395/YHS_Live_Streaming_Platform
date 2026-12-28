import { expect, type BrowserContext, type Page } from '@playwright/test';

/**
 * Streaming 실미디어 E2E 도구(FE-D138). 세 가지만 둔다.
 * 1. 수신 확인: 페이지가 만든 RTCPeerConnection을 기록해 두고 `getStats`의 inbound-rtp 지표가 실제로 늘어나는지 본다(FE-D138 (4)).
 * 2. 송출 끊기: 로컬 MediaMTX Control API로 대상 방송 경로의 송출 세션 하나만 끊는다(설계 세부 2, ST-FE-05 실측과 같은 방법).
 * 3. 송출 코덱 확인: 실제로 보내는 영상의 코덱을 `getStats`의 outbound-rtp에서 읽는다. 앱의 판정·안내는 쓰지 않는다(FE-D246).
 * 비밀·세션 주소(`Location`)·자격증명은 출력하지 않는다. 실패 메시지에는 숫자 지표와 경로 개수만 넣는다.
 */

/** 앱이 만든 PeerConnection을 순서대로 모은다. 앱 코드는 바꾸지 않고 테스트 브라우저에서만 생성자를 감싼다. */
export async function recordPeerConnections(context: BrowserContext): Promise<void> {
  await context.addInitScript(() => {
    const Original = window.RTCPeerConnection;
    const peers: RTCPeerConnection[] = [];
    (window as unknown as { __e2ePeers: RTCPeerConnection[] }).__e2ePeers = peers;
    class Recorded extends Original {
      constructor(config?: RTCConfiguration) {
        super(config);
        peers.push(this);
      }
    }
    window.RTCPeerConnection = Recorded;
  });
}

/** 한 PeerConnection의 수신 누적 지표. `peer`는 몇 번째로 만든 연결인지다(다른 연결의 누적값끼리는 비교하지 않는다). */
export interface Inbound {
  peer: number;
  framesDecoded: number;
  audioPackets: number;
  audioEnergy: number;
}

/** 가장 최근에 만든, 닫히지 않은 PeerConnection의 수신 지표. 없으면 null. */
export async function inbound(page: Page): Promise<Inbound | null> {
  return page.evaluate(async () => {
    const peers = (window as unknown as { __e2ePeers?: RTCPeerConnection[] }).__e2ePeers ?? [];
    for (let i = peers.length - 1; i >= 0; i -= 1) {
      const pc = peers[i];
      if (pc === undefined || pc.connectionState === 'closed') continue;
      const result = { peer: i, framesDecoded: 0, audioPackets: 0, audioEnergy: 0 };
      const report = await pc.getStats();
      report.forEach((stat: { type: string; kind?: string; framesDecoded?: number; packetsReceived?: number; totalAudioEnergy?: number }) => {
        if (stat.type !== 'inbound-rtp') return;
        if (stat.kind === 'video') result.framesDecoded += stat.framesDecoded ?? 0;
        if (stat.kind === 'audio') {
          result.audioPackets += stat.packetsReceived ?? 0;
          result.audioEnergy += stat.totalAudioEnergy ?? 0;
        }
      });
      return result;
    }
    return null;
  });
}

/**
 * 실제 영상·음성을 받고 있는지: 같은 PeerConnection에서 영상 프레임 디코딩 수, 음성 패킷 수, 음성 에너지 누적이 모두 늘어나야 한다.
 * 기준을 잡은 뒤 연결이 바뀌면(재연결) 새 연결에서 기준을 다시 잡는다. 실패하면 마지막 측정값만 보인다.
 */
export async function expectReceivingMedia(page: Page, label: string, timeout = 20_000): Promise<void> {
  let base: Inbound | null = null;
  let last: Inbound | null = null;
  await expect
    .poll(
      async () => {
        last = await inbound(page);
        if (last === null) return '수신 연결 없음';
        if (base === null || base.peer !== last.peer) {
          base = last;
          return '기준 측정';
        }
        const grew = last.framesDecoded > base.framesDecoded && last.audioPackets > base.audioPackets && last.audioEnergy > base.audioEnergy;
        return grew ? 'ok' : '증가 없음';
      },
      { message: `${label}: 영상·음성 수신 지표가 늘어나야 한다`, timeout, intervals: [1_000] },
    )
    .toBe('ok');
}

/** 가장 최근에 만든, 닫히지 않은 PeerConnection이 실제로 보내는 영상. 브라우저 통계를 직접 읽으며 앱의 판정·안내를 쓰지 않는다(FE-D246). */
export async function outboundVideo(page: Page): Promise<{ peer: number; mimeType: string | null; framesEncoded: number } | null> {
  return page.evaluate(async () => {
    const peers = (window as unknown as { __e2ePeers?: RTCPeerConnection[] }).__e2ePeers ?? [];
    for (let i = peers.length - 1; i >= 0; i -= 1) {
      const pc = peers[i];
      if (pc === undefined || pc.connectionState === 'closed') continue;
      const report = (await pc.getStats()) as unknown as Map<string, { type: string; kind?: string; codecId?: string; framesEncoded?: number; mimeType?: string }>;
      for (const stat of report.values()) {
        if (stat.type !== 'outbound-rtp' || stat.kind !== 'video') continue;
        return { peer: i, mimeType: report.get(stat.codecId ?? '')?.mimeType ?? null, framesEncoded: stat.framesEncoded ?? 0 };
      }
      return { peer: i, mimeType: null, framesEncoded: 0 };
    }
    return null;
  });
}

/** 영상을 실제로 보내기 시작할 때까지(인코딩한 프레임이 늘어남) 기다려 그 코덱과 연결 번호를 돌려준다. */
export async function sendingVideo(page: Page, label: string, afterPeer = -1): Promise<{ peer: number; mimeType: string }> {
  let base: { peer: number; framesEncoded: number } | null = null;
  let found: { peer: number; mimeType: string } | null = null;
  await expect
    .poll(
      async () => {
        const now = await outboundVideo(page);
        if (now === null || now.peer <= afterPeer || now.mimeType === null) return '송출 영상 없음';
        if (base === null || base.peer !== now.peer) {
          base = now;
          return '기준 측정';
        }
        if (now.framesEncoded <= base.framesEncoded) return '증가 없음';
        found = { peer: now.peer, mimeType: now.mimeType };
        return 'ok';
      },
      { message: `${label}: 인코딩한 영상 프레임이 늘어나야 한다`, timeout: 30_000, intervals: [500] },
    )
    .toBe('ok');
  return found!;
}

/** 로컬 Control API 설정. 기본값이 없고, 루프백 주소가 아니면 테스트를 시작하지 않는다(로컬 테스트 환경 한정). */
function controlApi(): { base: string; authorization: string } {
  const base = process.env.E2E_MEDIAMTX_API_URL?.trim().replace(/\/+$/, '') ?? '';
  const secret = process.env.E2E_MEDIAMTX_API_SECRET ?? '';
  if (base === '' || secret === '') {
    throw new Error('E2E_MEDIAMTX_API_URL·E2E_MEDIAMTX_API_SECRET가 없습니다. docs/frontend/streaming/test-spec.md 3장의 실행 절차를 따르세요.');
  }
  const host = new URL(base).hostname;
  if (!['127.0.0.1', 'localhost', '[::1]'].includes(host)) {
    throw new Error('E2E_MEDIAMTX_API_URL은 이 PC의 루프백 주소만 쓸 수 있습니다.');
  }
  return { base, authorization: `Basic ${Buffer.from(`yhs-backend:${secret}`).toString('base64')}` };
}

interface Session {
  id: string;
  state: string;
  path: string | null;
}

/** 대상 방송 경로(`live/<32hex>`)의 WebRTC 세션만 돌려준다. */
export async function pathSessions(streamPath: string): Promise<Session[]> {
  if (!/^[a-f0-9]{32}$/.test(streamPath)) throw new Error('송출 경로 형식이 아닙니다');
  const { base, authorization } = controlApi();
  const found: Session[] = [];
  for (let page = 0; ; page += 1) {
    const response = await fetch(`${base}/v3/webrtc/sessions/list?itemsPerPage=100&page=${page}`, {
      headers: { authorization },
      signal: AbortSignal.timeout(5_000),
    });
    if (response.status !== 200) throw new Error(`Control API 세션 조회 실패: ${response.status}`);
    const body = (await response.json()) as { pageCount: number; items: Session[] };
    // 응답 객체에는 주소·ICE 후보 등이 더 있다. 실패 메시지에 나가지 않게 필요한 필드만 담는다.
    found.push(
      ...body.items.filter((s) => s.path === `live/${streamPath}`).map(({ id, state, path }) => ({ id, state, path })),
    );
    if (page + 1 >= body.pageCount) return found;
  }
}

/** 대상 방송의 송출 세션 하나만 끊는다(비정상 단절 흉내). 송출 세션이 정확히 하나가 아니면 아무것도 끊지 않고 실패한다. */
export async function kickPublisher(streamPath: string): Promise<void> {
  const publishers = (await pathSessions(streamPath)).filter((s) => s.state === 'publish');
  expect(publishers, '대상 방송의 송출 세션 수').toHaveLength(1);
  const { base, authorization } = controlApi();
  const response = await fetch(`${base}/v3/webrtc/sessions/kick/${encodeURIComponent(publishers[0]!.id)}`, {
    method: 'POST',
    headers: { authorization },
    signal: AbortSignal.timeout(5_000),
  });
  expect(response.status, '송출 세션 끊기 응답').toBe(200);
}
