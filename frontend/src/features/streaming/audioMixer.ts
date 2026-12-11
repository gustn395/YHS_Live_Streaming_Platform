export interface AudioMixer {
  /** 송출하는 오디오 트랙. 입력이 없거나 바뀌어도 닫을 때까지 같다(FE-D116). */
  readonly outputTrack: MediaStreamTrack;
  setScreenAudio(track: MediaStreamTrack | null): void;
  setMicrophone(track: MediaStreamTrack | null): void;
  /** 마이크 송출만 막는다. 미리보기 소리와는 관계없다. */
  setMicrophoneMuted(muted: boolean): void;
  /** 브라우저가 멈춰 둔 AudioContext를 사용자 동작 안에서 깨운다. */
  resume(): void;
  /** 노드·출력 트랙·AudioContext를 정리한다. 입력 트랙은 얻은 쪽이 멈춘다. */
  close(): void;
}

/** 화면 소리와 마이크를 출력 트랙 하나로 합친다(FE-D116). 입력이 없으면 무음을 내보낸다. */
export function createAudioMixer(): AudioMixer {
  const context = new AudioContext();
  const destination = context.createMediaStreamDestination();
  const [outputTrack] = destination.stream.getAudioTracks();
  if (outputTrack === undefined) throw new Error('오디오 출력 트랙 없음');
  const microphoneGain = context.createGain();
  microphoneGain.connect(destination);

  const createInput = (target: AudioNode) => {
    let source: MediaStreamAudioSourceNode | null = null;
    return (track: MediaStreamTrack | null) => {
      const next = track === null ? null : context.createMediaStreamSource(new MediaStream([track]));
      source?.disconnect();
      next?.connect(target);
      source = next;
    };
  };
  const setScreenAudio = createInput(destination);
  const setMicrophone = createInput(microphoneGain);
  const ignore = () => undefined;

  return {
    outputTrack,
    setScreenAudio,
    setMicrophone,
    setMicrophoneMuted(muted) {
      microphoneGain.gain.value = muted ? 0 : 1;
    },
    resume() {
      context.resume().catch(ignore);
    },
    close() {
      setScreenAudio(null);
      setMicrophone(null);
      microphoneGain.disconnect();
      outputTrack.stop();
      context.close().catch(ignore);
    },
  };
}
