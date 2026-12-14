import { mkdtemp, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { build } from 'vite';

/** 만든 테스트 번들. dispose는 임시 폴더를 지운다(여러 번 불러도 된다). */
export interface ChatClientBundle {
  file: string;
  dispose(): Promise<void>;
}

const ENTRY = fileURLToPath(new URL('./chatClientEntry.ts', import.meta.url));
const FILE_NAME = 'chat-client.js';

/**
 * E2E-20 테스트 번들을 OS 임시 폴더에 만든다(FE-D146 (3)). 프로젝트 Vite 설정(dev 서버·플러그인)은 읽지 않고 진입 파일 하나를
 * IIFE로 묶는다. 빌드가 실패해도 임시 폴더를 남기지 않는다. 한 실행에 한 번만 부르는 것은 호출하는 spec이 책임진다.
 */
export async function buildChatClientBundle(): Promise<ChatClientBundle> {
  const dir = await mkdtemp(path.join(os.tmpdir(), 'yhs-e2e-chat-'));
  const dispose = () => rm(dir, { recursive: true, force: true });
  try {
    await build({
      configFile: false,
      logLevel: 'silent',
      build: {
        outDir: dir,
        emptyOutDir: true,
        minify: false,
        lib: { entry: ENTRY, formats: ['iife'], name: 'ChatE2eBundle', fileName: () => FILE_NAME },
      },
    });
  } catch (error) {
    await dispose();
    throw error;
  }
  return { file: path.join(dir, FILE_NAME), dispose };
}
