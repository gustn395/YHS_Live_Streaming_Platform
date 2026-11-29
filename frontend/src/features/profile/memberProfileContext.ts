import { createContext } from 'react';
import type { MemberProfile } from './memberProfileApi';

/** 프로필이 속한 인증 주체(FE-D057 (1)). 시작 세대와 memberId다. */
export interface ProfileOwner {
  epoch: number;
  memberId: number;
}

/** 두 주체가 같은 세대·같은 회원인지. 어느 쪽이든 없으면 false. */
export const sameOwner = (a: ProfileOwner | null | undefined, b: ProfileOwner | null | undefined): boolean =>
  a != null && b != null && a.epoch === b.epoch && a.memberId === b.memberId;

export interface MemberProfileContextValue {
  /** loading은 조회 중이거나 아직 현재 주체의 프로필이 없음, error는 조회 실패(자동 재시도 없음, FE-D058 (3)). */
  status: 'loading' | 'ready' | 'error';
  /** 현재 인증 주체의 프로필일 때만 있다. 렌더링 시점에도 주체를 비교한다(FE-D057 (2)). */
  profile: MemberProfile | null;
  /** 현재 인증 주체. 미인증이면 null. 수정 요청이 시작 주체를 기록할 때 쓴다. */
  owner: ProfileOwner | null;
  /** 실패 뒤 사용자 재시도. 진행 중이면 다시 보내지 않는다. */
  retry: () => void;
  /** PATCH 성공 응답으로 바꾼다(FE-D056 (2)). owner가 현재 주체와 다르면 반영하지 않고 false. */
  replaceProfile: (owner: ProfileOwner, profile: MemberProfile) => boolean;
}

export const MemberProfileContext = createContext<MemberProfileContextValue | null>(null);
