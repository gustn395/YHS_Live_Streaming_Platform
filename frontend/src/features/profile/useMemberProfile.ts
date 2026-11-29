import { useContext } from 'react';
import { MemberProfileContext, type MemberProfileContextValue } from './memberProfileContext';

export function useMemberProfile(): MemberProfileContextValue {
  const value = useContext(MemberProfileContext);
  if (value === null) throw new Error('useMemberProfile은 MemberProfileProvider 안에서만 쓴다');
  return value;
}
