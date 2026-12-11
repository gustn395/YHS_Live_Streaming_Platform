/** WHIP은 송출, WHEP은 시청이다. */
export type MediaKind = 'whip' | 'whep';

const MEDIA_PATH = /^\/live\/[a-f0-9]{32}\/(whip|whep)$/;
/** MediaMTX 세션 값(UUID, 36자). Caddy가 전달하는 형식과 같다. */
const SESSION_ID = /^[0-9a-f-]{36}$/;

/** 화면과 같은 출처의 WHIP·WHEP 주소인지(FE-D110, 경로는 ST-D007). 정규화하면 달라지는 주소도 거부한다. */
export function isMediaUrl(value: string, kind: MediaKind): boolean {
  const { origin } = window.location;
  if (!value.startsWith(`${origin}/`)) return false;
  return MEDIA_PATH.exec(value.slice(origin.length))?.[1] === kind;
}

/**
 * WHIP·WHEP 응답의 Location을 세션 URL로 바꾼다. 요청한 미디어 URL 바로 아래의 세션만 받고 그 밖은 null이다(FE-D110).
 * 세션 URL은 그 세션을 끝낼 수 있는 값이므로 로그에 남기지 않는다.
 */
export function toSessionUrl(location: string | null, mediaUrl: string): string | null {
  if (!location || !URL.canParse(location, mediaUrl)) return null;
  const { href } = new URL(location, mediaUrl);
  const prefix = `${mediaUrl}/`;
  return href.startsWith(prefix) && SESSION_ID.test(href.slice(prefix.length)) ? href : null;
}
