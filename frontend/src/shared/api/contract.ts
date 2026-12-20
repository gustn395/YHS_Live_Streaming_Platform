import type { components } from './generated/openapi';

/**
 * REST 계약 스키마(OpenAPI 생성 타입, RF-D020 (4)). 요청 본문은 `satisfies ApiSchema<'…Request'>`로 확인하고, Parser가 검증한
 * 응답 모델은 계약과 같으면 이 타입을 그대로 쓴다. 응답의 런타임 검증 경계는 `unknown`을 받는 feature Parser이고, 이 타입으로
 * 단언해 Parser를 건너뛰지 않는다. 생성 파일은 손으로 고치지 않는다(docs/api/README.md).
 */
export type ApiSchema<K extends keyof components['schemas']> = components['schemas'][K];
