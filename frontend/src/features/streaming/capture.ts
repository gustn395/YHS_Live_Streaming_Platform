/** 캡처 실패. denied는 권한 거부와 선택 취소다(브라우저가 둘을 구분해 주지 않는다). */
export type CaptureFailure = 'unsupported' | 'denied' | 'not-found' | 'failed';

export function captureFailureOf(error: unknown): CaptureFailure {
  switch (error instanceof DOMException ? error.name : null) {
    case 'NotSupportedError':
      return 'unsupported';
    case 'NotAllowedError':
      return 'denied';
    case 'NotFoundError':
    case 'OverconstrainedError':
      return 'not-found';
    default:
      return 'failed';
  }
}

/** 미디어 API를 꺼낸다. 없으면(미지원 브라우저, HTTPS·localhost가 아닌 주소) NotSupportedError를 던진다. */
export function requireMediaDevices(method: 'getDisplayMedia' | 'getUserMedia'): MediaDevices {
  const devices = navigator.mediaDevices as MediaDevices | undefined;
  if (typeof devices?.[method] !== 'function') throw new DOMException('미디어 캡처 미지원', 'NotSupportedError');
  return devices;
}

/**
 * 트랙 이벤트 리스너를 붙이고, 그것만 떼는 함수를 돌려준다(RF-F46). 붙인 쪽이 그 트랙을 놓을 때(교체·정리·끝남) 부른다.
 * 리스너만 떼고 트랙은 멈추지 않는다. 멈추는 것은 {@link stopStream}이다.
 */
export function listenTracks(tracks: readonly MediaStreamTrack[], types: readonly string[], listener: () => void): () => void {
  const scope = new AbortController();
  for (const track of tracks) for (const type of types) track.addEventListener(type, listener, { signal: scope.signal });
  return () => scope.abort();
}

export function stopStream(stream: MediaStream | null): void {
  stream?.getTracks().forEach((track) => track.stop());
}
