import { appendFileSync, mkdirSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import type { Page } from '@playwright/test';

/**
 * RF-01 FE 요청 횟수 기준선의 공용 집계(RF-D011 (3), RF-D015 (1), RF-D016). 모든 시나리오가 실제 Backend(측정 서버)에 붙는다.
 * - Backend: `./gradlew :app:perfBaseline --args="--serve=초 --server-env=CHAT_WEBSOCKET_ALLOWED_ORIGINS=http://127.0.0.1:4174"`가
 *   시드한 서버. 출력 `##perfload-serving`의 app·broadcast 값을 환경변수로 넘긴다. 기본값은 없다(어느 서버에 붙는지 모르면 건너뛴다).
 *   호스트 이름이 SMTP 인사에 맞지 않는 PC는 `--server-env=SPRING_MAIL_PROPERTIES_MAIL_SMTP_LOCALHOST=localhost`와
 *   `--server-env=SPRING_MAIL_PROPERTIES_MAIL_HOST=localhost`를 더한다. `--server-env`는 허용 목록의 키만 받는다(PerfBaselineMain.serverEnv).
 *   - FRONTEND_API_PROXY_TARGET=http://127.0.0.1:<app>: `vite preview`가 `/api`·`/ws/chat`을 넘길 곳(vite.config.ts 프록시)
 *   - PERF_BROADCAST_ID: 대상 LIVE 방송
 * 세는 단위는 화면이 보낸 요청(메서드 + 경로, 숫자 ID는 {id})이다. 재생(WHEP)은 미디어 서버가 없다.
 */
export const OUT_FILE = path.join(os.tmpdir(), 'yhs-e2e-perf', 'request-counts.md');

export function env(name: string): string {
  return (process.env[name] ?? '').trim().replace(/\/+$/, '');
}

/** 비어 있는 환경변수 이름. 하나라도 있으면 시나리오를 건너뛴다. */
export function missingEnv(names: readonly string[]): string[] {
  return names.filter((name) => env(name) === '');
}

export const CONNECTED_KEY = 'WS STOMP CONNECTED 수신(요청 아님)';

/** 화면이 보낸 API·재생 요청과 채팅 연결을 센다. */
export function countRequests(page: Page): Map<string, number> {
  const counts = new Map<string, number>();
  const count = (key: string) => counts.set(key, (counts.get(key) ?? 0) + 1);
  page.on('request', (request) => {
    const url = new URL(request.url());
    if (url.pathname.startsWith('/api/')) count(`${request.method()} ${url.pathname.replace(/\/\d+(?=\/|$)/g, '/{id}')}`);
    if (url.pathname.startsWith('/live/')) count(`${request.method()} /live/** (WHEP)`);
  });
  page.on('websocket', (ws) => {
    if (new URL(ws.url()).pathname !== '/ws/chat') return;
    count('WS /ws/chat (연결)');
    // 실제 Backend가 연결을 받아들였는지(허용 출처·인증 거부로 다시 연결하는 요청이 섞이지 않았는지) 확인한다
    ws.on('framereceived', ({ payload }) => {
      if (String(payload).startsWith('CONNECTED')) count(CONNECTED_KEY);
    });
  });
  return counts;
}

export function record(name: string, condition: string, counts: Map<string, number>) {
  mkdirSync(path.dirname(OUT_FILE), { recursive: true });
  const rows = [...counts.entries()].sort(([a], [b]) => a.localeCompare(b));
  const total = rows.filter(([key]) => !key.includes('(요청 아님)')).reduce((sum, [, n]) => sum + n, 0);
  const lines = [`## ${name}`, '', `- 조건: ${condition}`, `- 전체: ${total}`, '', '| 요청 | 횟수 |', '| --- | --- |'];
  for (const [key, n] of rows) lines.push(`| ${key} | ${n} |`);
  lines.push('');
  appendFileSync(OUT_FILE, `${lines.join('\n')}\n`);
  console.log(lines.join('\n'));
}
