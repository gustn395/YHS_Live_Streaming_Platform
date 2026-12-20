// @vitest-environment node
import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { GENERATED_FILE, SNAPSHOT_FILE, generateApiTypes } from './generateApiTypes';

// RF-D020 (1)·(3): 커밋된 OpenAPI 스냅샷에서 다시 생성한 타입이 커밋된 생성 타입과 같아야 한다. 이 검사는 파일을 쓰지 않는다.
const lf = (s: string) => s.replaceAll('\r\n', '\n');

describe('OpenAPI 생성 타입', () => {
  it('같은 명세에서 두 번 생성하면 같은 결과가 나온다(재현성)', async () => {
    const spec = readFileSync(SNAPSHOT_FILE, 'utf8');
    expect(await generateApiTypes(spec)).toBe(await generateApiTypes(spec));
  });

  it('커밋된 생성 타입이 스냅샷에서 다시 생성한 결과와 같다(다르면 npm run api:generate)', async () => {
    const regenerated = await generateApiTypes(readFileSync(SNAPSHOT_FILE, 'utf8'));
    expect(lf(readFileSync(GENERATED_FILE, 'utf8'))).toBe(regenerated);
  });

  it('생성 파일 머리에 손으로 고치지 말라는 안내와 재생성 명령이 있다', async () => {
    const out = await generateApiTypes(readFileSync(SNAPSHOT_FILE, 'utf8'));
    expect(out.startsWith('// 자동 생성 파일. 손으로 고치지 않는다.')).toBe(true);
    expect(out).toContain('npm run api:generate');
  });

  // TypeScript 6 조합(공식 지원 범위 밖, FE-D202)에서 계약 표현이 맞게 나오는지 본다: required·nullable·Enum·배열·중첩 객체
  it('required·nullable·Enum·배열·중첩 객체를 계약대로 표현한다', async () => {
    const spec = JSON.stringify({
      openapi: '3.1.0',
      info: { title: 't', version: 'v' },
      paths: {},
      components: {
        schemas: {
          Item: {
            type: 'object',
            required: ['id', 'status', 'tags', 'owner', 'endedAt'],
            properties: {
              id: { type: 'integer', format: 'int64' },
              status: { type: 'string', enum: ['LIVE', 'ENDED'] },
              tags: { type: 'array', items: { type: 'string' } },
              owner: { $ref: '#/components/schemas/Owner' },
              endedAt: { type: ['string', 'null'], format: 'date-time' },
              memo: { type: 'string' },
            },
          },
          Owner: { type: 'object', required: ['nickname'], properties: { nickname: { type: 'string' } } },
        },
      },
    });
    const out = (await generateApiTypes(spec)).replace(/\s+/g, ' ');
    expect(out).toContain('id: number;');
    expect(out).toContain('status: "LIVE" | "ENDED";');
    expect(out).toContain('tags: string[];');
    expect(out).toContain('owner: components["schemas"]["Owner"];');
    expect(out).toContain('endedAt: string | null;');
    expect(out).toContain('memo?: string;');
    expect(out).toContain('Owner: { nickname: string; };');
  });
});
