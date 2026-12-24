import { readdirSync, readFileSync } from 'node:fs';
import { join, relative } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { TOSS_SECRET_KEY } from './tossClientKey.ts';

/** 테스트 가안 어댑터(src/test/provisionalAuthAdapter.ts)의 표지·경로. 운영 빌드 결과에 있으면 안 된다(FE-D005). */
export const DIST_FORBIDDEN_STRINGS = ['PROVISIONAL-AUTH-MOCK', '/v1/provisional/me'] as const;

function listFiles(dir: string): string[] {
  return readdirSync(dir, { withFileTypes: true }).flatMap((entry) => {
    const full = join(dir, entry.name);
    return entry.isDirectory() ? listFiles(full) : [full];
  });
}

/** dist 안에서 금지 문자열을 찾아 "상대경로: 문자열" 목록으로 돌려준다(FE-T015). */
export function findForbiddenStrings(distDir: string): string[] {
  const found: string[] = [];
  for (const file of listFiles(distDir)) {
    const content = readFileSync(file, 'utf8');
    for (const s of DIST_FORBIDDEN_STRINGS) {
      if (content.includes(s)) found.push(`${relative(distDir, file).replaceAll('\\', '/')}: ${s}`);
    }
  }
  return found;
}

/** Toss 시크릿 키 형식의 값이 든 파일의 상대경로 목록(FE-D212 (4)). 찾은 값은 돌려주지 않는다. */
export function findSecretKeys(distDir: string): string[] {
  return listFiles(distDir)
    .filter((file) => TOSS_SECRET_KEY.test(readFileSync(file, 'utf8')))
    .map((file) => relative(distDir, file).replaceAll('\\', '/'));
}

if (process.argv[1] !== undefined && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const distDir = fileURLToPath(new URL('../dist', import.meta.url));
  const found = findForbiddenStrings(distDir);
  if (found.length > 0) {
    console.error(`빌드 결과에 테스트 가안 표지가 있다(FE-T015):\n${found.join('\n')}`);
    process.exit(1);
  }
  const leaked = findSecretKeys(distDir);
  if (leaked.length > 0) {
    console.error(`빌드 결과에 Toss 시크릿 키 형식의 값이 있다(FE-D212). 값은 표시하지 않는다:\n${leaked.join('\n')}`);
    process.exit(1);
  }
  console.log('check-dist: 가안 표지·Toss 시크릿 키 없음');
}
