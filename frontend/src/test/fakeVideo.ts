/**
 * 재생 제어기 테스트용 `<video>`. HTML 표준의 media element load algorithm 중 제어기가 기대는 부분만 흉내 낸다:
 * src를 바꾸면 곧바로 readyState 0·오류 없음·일시정지가 되고 위치는 0, 배속은 defaultPlaybackRate로 돌아간다.
 * 메타데이터 전에 넣은 currentTime은 시작 위치로 보관했다가 메타데이터를 읽은 뒤 그 위치로 탐색한다.
 */
export class FakeVideo extends EventTarget {
  readyState = 0;
  error: { code: number } | null = null;
  paused = true;
  seeking = false;
  duration = Number.NaN;
  playbackRate = 1;
  defaultPlaybackRate = 1;
  /** src를 바꾼 기록. */
  readonly sources: string[] = [];
  private position = 0;

  get src() {
    return this.sources.at(-1) ?? '';
  }
  set src(url: string) {
    this.sources.push(url);
    this.reset();
  }
  get currentTime() {
    return this.position;
  }
  set currentTime(value: number) {
    this.position = value;
    if (this.readyState > 0) this.seeking = true;
  }
  removeAttribute(name: string) {
    if (name === 'src') this.sources.push('');
  }
  load() {
    this.reset();
  }
  play() {
    this.paused = false;
    this.emit('play');
    return Promise.resolve();
  }
  /** 표준의 pause 단계는 timeupdate를 먼저 알린다. */
  pause() {
    this.paused = true;
    this.emit('timeupdate');
    this.emit('pause');
  }
  emit(type: string) {
    this.dispatchEvent(new Event(type));
  }

  /** 새 주소의 메타데이터를 읽었다. 보관한 시작 위치로 탐색까지 끝낸다. */
  loaded(duration = 600) {
    this.readyState = 4;
    this.duration = duration;
    const start = this.position;
    this.position = 0;
    this.emit('loadedmetadata');
    if (start > 0) this.seekTo(start);
    this.emit('loadeddata');
  }
  /** 사용자의 탐색. */
  seekTo(seconds: number) {
    this.currentTime = seconds;
    this.emit('seeking');
    this.seeking = false;
    this.emit('timeupdate');
    this.emit('seeked');
  }
  /** 0.25초씩 이어서 재생한다. 끝에 닿으면 ended까지 보낸다. */
  playFor(seconds: number) {
    for (let step = 0; step < seconds * 4; step += 1) {
      this.position = Math.min(this.position + 0.25, this.duration);
      this.emit('timeupdate');
      if (this.position < this.duration) continue;
      this.paused = true;
      this.emit('pause');
      this.emit('ended');
      return;
    }
  }
  /** timeupdate가 아직 오지 않은 채 재생이 나아갔다. */
  advanceSilently(seconds: number) {
    this.position += seconds;
  }
  /** 재생 실패. Chromium은 error를 알린 직후 스스로 일시정지한다(2026-12-30 Chromium 158 실측). 표준에는 없는 동작이라 끌 수 있다. */
  fail({ autoPause = true } = {}) {
    this.error = { code: 2 };
    this.emit('error');
    if (autoPause && !this.paused) this.pause();
  }
  private reset() {
    this.readyState = 0;
    this.error = null;
    this.paused = true;
    this.seeking = false;
    this.position = 0;
    this.duration = Number.NaN;
    this.playbackRate = this.defaultPlaybackRate;
  }
}
