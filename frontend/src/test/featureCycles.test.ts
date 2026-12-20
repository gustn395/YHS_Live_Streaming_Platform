// @vitest-environment node
import { readdirSync, readFileSync } from 'node:fs';
import { dirname, join, relative, resolve, sep } from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';

// FE-D201 (3)·(4): feature 사이 순환 의존 금지. 직접(A→B→A)과 간접(A→B→C→A)을 모두 잡는다.
// 운영 코드(테스트 제외)의 정적 import·export from·동적 import()를 feature 단위 그래프로 모은다. 경로는 파일 기준으로 풀어
// 표기 차이(./../x, ../../features/x, ../x/index)에 상관없이 같은 feature로 센다.
const featuresDir = fileURLToPath(new URL('../features', import.meta.url));
const SPECIFIER = /(?:\bfrom\s*|\bimport\s*\(\s*|^\s*import\s+)['"]([^'"]+)['"]/gm;

function featureOf(file: string): string | null {
  const rel = relative(featuresDir, file);
  if (rel.startsWith('..')) return null;
  return rel.split(sep)[0] ?? null;
}

function sourceFiles(dir: string): string[] {
  return readdirSync(dir, { withFileTypes: true }).flatMap((e) => {
    const path = join(dir, e.name);
    if (e.isDirectory()) return sourceFiles(path);
    return /\.tsx?$/.test(e.name) && !/\.test\.tsx?$/.test(e.name) ? [path] : [];
  });
}

/** feature → 그 feature가 import하는 다른 feature 집합. */
export function featureGraph(files: Array<{ path: string; code: string }>): Map<string, Set<string>> {
  const graph = new Map<string, Set<string>>();
  for (const { path, code } of files) {
    const from = featureOf(path);
    if (from === null) continue;
    const edges = graph.get(from) ?? new Set<string>();
    graph.set(from, edges);
    for (const [, spec] of code.matchAll(SPECIFIER)) {
      if (spec === undefined || !spec.startsWith('.')) continue;
      const to = featureOf(resolve(dirname(path), spec));
      if (to !== null && to !== from) edges.add(to);
    }
  }
  return graph;
}

/** 순환 하나를 [A, B, …, A]로 돌려준다. 없으면 null. */
export function findCycle(graph: Map<string, Set<string>>): string[] | null {
  const state = new Map<string, 'visiting' | 'done'>();
  const stack: string[] = [];
  const visit = (node: string): string[] | null => {
    if (state.get(node) === 'done') return null;
    if (state.get(node) === 'visiting') return [...stack.slice(stack.indexOf(node)), node];
    state.set(node, 'visiting');
    stack.push(node);
    for (const next of graph.get(node) ?? []) {
      const cycle = visit(next);
      if (cycle !== null) return cycle;
    }
    stack.pop();
    state.set(node, 'done');
    return null;
  };
  for (const node of graph.keys()) {
    const cycle = visit(node);
    if (cycle !== null) return cycle;
  }
  return null;
}

const f = (path: string, code: string) => ({ path: join(featuresDir, ...path.split('/')), code });

describe('feature 순환 검사기', () => {
  it('간접 순환 A→B→C→A를 경로 표기와 상관없이 찾는다', () => {
    const graph = featureGraph([
      f('a/x.ts', "import { b } from '../b';"),
      f('b/y.ts', "export { c } from './../c/index';"),
      f('c/z.ts', "const a = await import('../../features/a/x');"),
    ]);
    expect(findCycle(graph)).toEqual(['a', 'b', 'c', 'a']);
  });

  it('직접 순환과 순환 없음을 구분하고, 같은 feature 안·shared 참조는 간선이 아니다', () => {
    expect(findCycle(featureGraph([f('a/x.ts', "import '../b';"), f('b/y.ts', "import { a } from '../a';")]))).toEqual(['a', 'b', 'a']);
    const acyclic = featureGraph([
      f('a/x.ts', "import { b } from '../b';\nimport { y } from './y';\nimport { s } from '../../shared/api/s';"),
      f('b/y.ts', "import { s } from '../../shared/api/s';"),
    ]);
    expect([...(acyclic.get('a') ?? [])]).toEqual(['b']);
    expect(findCycle(acyclic)).toBeNull();
  });
});

describe('운영 코드 feature 그래프', () => {
  it('feature 사이에 순환 의존이 없다', () => {
    const files = sourceFiles(featuresDir).map((path) => ({ path, code: readFileSync(path, 'utf-8') }));
    expect(files.length).toBeGreaterThan(0);
    expect(findCycle(featureGraph(files))).toBeNull();
  });
});
