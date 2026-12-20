import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import openapiTS, { astToString } from 'openapi-typescript';

/**
 * REST 계약 타입 생성(RF-D009 (1), RF-D020). 커밋된 OpenAPI 스냅샷에서 openapi-typescript로 타입만 만든다.
 * 갱신 순서와 규칙은 docs/api/README.md. 비교 테스트(generateApiTypes.test.ts)는 이 함수로 메모리에서만 생성하고 파일을 쓰지 않는다.
 */
export const SNAPSHOT_FILE = fileURLToPath(new URL('../../docs/api/openapi.json', import.meta.url));
export const GENERATED_FILE = fileURLToPath(new URL('../src/shared/api/generated/openapi.ts', import.meta.url));

const HEADER = [
  '// 자동 생성 파일. 손으로 고치지 않는다.',
  '// 원본: docs/api/openapi.json(OpenAPI 스냅샷). 재생성: npm run api:generate (규칙: docs/api/README.md, RF-D020)',
  '',
].join('\n');

/** 명세 JSON 문자열 → 생성 타입 원문(LF, 끝 줄바꿈 1개). 같은 입력이면 같은 결과다. */
export async function generateApiTypes(specJson: string): Promise<string> {
  const ast = await openapiTS(specJson);
  const body = astToString(ast).replaceAll('\r\n', '\n').trimEnd();
  return `${HEADER}${body}\n`;
}

if (process.argv[1] !== undefined && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const out = await generateApiTypes(readFileSync(SNAPSHOT_FILE, 'utf8'));
  mkdirSync(dirname(GENERATED_FILE), { recursive: true });
  writeFileSync(GENERATED_FILE, out, 'utf8');
  console.log(`api:generate: ${GENERATED_FILE}`);
}
