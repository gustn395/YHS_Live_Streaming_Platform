import { mkdirSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { OUT_FILE } from './requestCounting';

/** 실행 한 번마다 보고서를 새로 만든다. 어느 spec만 골라 실행해도 이전 결과가 섞이지 않고 실행 시각이 남는다. */
export default function globalSetup() {
  mkdirSync(path.dirname(OUT_FILE), { recursive: true });
  writeFileSync(OUT_FILE, `# RF-01 FE 요청 횟수 기준선\n\n- 실행 시각: ${new Date().toISOString()}\n\n`);
}
