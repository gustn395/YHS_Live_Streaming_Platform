/** blocked는 사용자가 직접 눌러야 하고, aborted는 영상이 치워져 결과가 의미 없다. */
export type AutoplayResult = 'sound' | 'muted' | 'blocked' | 'aborted';

const nameOf = (error: unknown) => (error instanceof DOMException ? error.name : '');

/** 소리를 켜고 재생하고, 브라우저가 막으면 음소거로 재생한다(FE-D125 (2)). 던지지 않는다. 미디어 연결 실패와는 관계없다. */
export async function playWithFallback(video: HTMLVideoElement, signal: AbortSignal): Promise<AutoplayResult> {
  const play = async (muted: boolean) => {
    video.muted = muted;
    try {
      await video.play();
      return signal.aborted ? 'AbortError' : null;
    } catch (error) {
      return signal.aborted ? 'AbortError' : nameOf(error);
    }
  };
  let failure = await play(false);
  if (failure === null) return 'sound';
  if (failure === 'NotAllowedError') {
    failure = await play(true);
    if (failure === null) return 'muted';
  }
  return failure === 'AbortError' ? 'aborted' : 'blocked';
}
