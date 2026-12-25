import { fireEvent, render, screen } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthContext, type AuthContextValue } from '../auth/authContext';
import type { AuthState } from '../auth/authState';
import { DonationEntryLink } from './DonationEntryLink';
import { DONATION_TEXT as T } from './donationText';

// FE-T115 (7): 후원 진입 링크와 창(FE-D206, FE-D207). 열린 창의 실제 window.opener는 실제 브라우저에서 확인한다.
const config = vi.hoisted(() => ({ TOSS_CLIENT_KEY: 'test_gck_fake' as string | null }));
vi.mock('./donationConfig', () => config);

const guest: AuthState<unknown> = { status: 'unauthenticated', epoch: 1, reason: 'initial' };
const member = (memberId: number): AuthState<unknown> => ({ status: 'authenticated', epoch: 1, principal: { memberId, role: 'USER' } });
const checking: AuthState<unknown> = { status: 'initializing', epoch: 0, initRequestId: 1, initError: null };
const open = vi.fn<typeof window.open>();

function show(state: AuthState<unknown>, status: 'READY' | 'LIVE' | 'INTERRUPTED' | 'ENDED' = 'LIVE') {
  render(
    <AuthContext value={{ state } as AuthContextValue}>
      <DonationEntryLink broadcastId={5} ownerId={100} status={status} />
    </AuthContext>,
  );
  return screen.queryByRole('link', { name: T.enter });
}

beforeEach(() => {
  config.TOSS_CLIENT_KEY = 'test_gck_fake';
  open.mockReset().mockReturnValue(null);
  vi.spyOn(window, 'open').mockImplementation(open);
});

describe('표시 조건', () => {
  it.each([
    ['비로그인', guest, 'LIVE', true],
    ['다른 회원', member(7), 'LIVE', true],
    ['방송자', member(100), 'LIVE', false],
    ['인증 확인 중', checking, 'LIVE', false],
    ['다른 회원', member(7), 'READY', false],
    ['다른 회원', member(7), 'INTERRUPTED', false],
    ['다른 회원', member(7), 'ENDED', false],
  ] as const)('%s, %s %s → %s', (_, state, status, shown) => {
    expect(show(state, status) !== null).toBe(shown);
  });

  it('클라이언트 키가 없으면 보이지 않는다', () => {
    config.TOSS_CLIENT_KEY = null;
    expect(show(guest)).toBeNull();
  });
});

describe('창 열기', () => {
  it('opener를 끊은 작은 창을 한 번만 열고, null이 돌아와도 새 탭을 더 열지 않고 수동 링크만 보인다', () => {
    const link = show(guest)!;
    // fireEvent.click은 기본 동작(새 탭 이동)이 막혔으면 false를 돌려준다
    expect(fireEvent.click(link)).toBe(false);
    expect(open).toHaveBeenCalledTimes(1);
    const [url, target, features] = open.mock.calls[0]!;
    expect(url).toBe('/app/broadcasts/5/donation');
    expect(target).toBe('_blank');
    expect(features?.split(',')).toEqual(expect.arrayContaining(['popup', 'noopener']));
    // Toss 결제 오버레이는 650×650이라 이보다 좁으면 닫기 화살표가 창 밖으로 잘린다(2026-12-24 실측)
    const size = (name: string) => Number(new RegExp(`${name}=(\\d+)`).exec(features ?? '')?.[1]);
    expect(size('width')).toBeGreaterThanOrEqual(700);
    expect(size('height')).toBeGreaterThanOrEqual(700);
    const manual = screen.getByRole('link', { name: T.openInTab });
    expect(manual).toHaveAttribute('target', '_blank');
    expect(manual).toHaveAttribute('rel', 'noopener');
    expect(manual).toHaveAttribute('href', '/app/broadcasts/5/donation');
  });

  it.each([{ ctrlKey: true }, { metaKey: true }, { shiftKey: true }])('%j 클릭은 브라우저 기본 동작에 맡긴다', (modifier) => {
    expect(fireEvent.click(show(guest)!, modifier)).toBe(true);
    expect(open).not.toHaveBeenCalled();
  });
});
