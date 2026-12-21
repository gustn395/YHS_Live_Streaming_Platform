import { describe, expectTypeOf, it } from 'vitest';
import type { ApiSchema } from '../shared/api/contract';
import type { AuthPrincipal } from '../features/auth/memberAuthApi';
import type { BroadcastDetail, PublicBroadcast, PublicBroadcastPage } from '../features/broadcast/broadcastApi';
import type { ChatHistoryPage, ChatMessage } from '../features/chat/chatApi';
import type { Comment, CommentPage } from '../features/comment/commentApi';
import type { MemberProfile } from '../features/profile/memberProfileApi';
import type { SignupResult } from '../features/signup/signupApi';
import type { PreparedStream, StoppedBroadcast, StreamPlayback, StreamStatus, ViewerCountResponse } from '../features/streaming/streamingApi';

/**
 * RF-D020 (4): Parser가 검증해 돌려주는 응답 모델이 OpenAPI 생성 타입(REST 계약)과 맞는지 타입 검사(`npm run typecheck`)로 본다.
 * 런타임 검증은 각 feature Parser 테스트가 한다. 계약과 같은 모델은 생성 타입 그대로이고, 계약보다 좁힌 모델(업무 규칙으로 값 범위를
 * 줄인 것)은 계약에 대입할 수 있어야 한다. 시각을 epoch ms로 바꾸는 모델(OtpRequired·WithdrawalOtpIssued)은 대상이 아니다.
 */
describe('REST 응답 모델과 생성 타입', () => {
  it('계약과 같은 모델은 생성 타입과 같다', () => {
    expectTypeOf<BroadcastDetail>().toEqualTypeOf<ApiSchema<'BroadcastResponse'>>();
    expectTypeOf<ChatMessage>().toEqualTypeOf<ApiSchema<'ChatMessageResponse'>>();
    expectTypeOf<ChatHistoryPage>().toEqualTypeOf<ApiSchema<'ChatHistoryResponse'>>();
    expectTypeOf<Comment>().toEqualTypeOf<ApiSchema<'CommentResponse'>>();
    expectTypeOf<CommentPage>().toEqualTypeOf<ApiSchema<'CommentPageResponse'>>();
    expectTypeOf<PreparedStream>().toEqualTypeOf<ApiSchema<'StreamStartResponse'>>();
    expectTypeOf<StreamPlayback>().toEqualTypeOf<ApiSchema<'StreamPlaybackResponse'>>();
    expectTypeOf<StreamStatus>().toEqualTypeOf<ApiSchema<'StreamStatusResponse'>>();
    expectTypeOf<ViewerCountResponse>().toEqualTypeOf<ApiSchema<'ViewerCountResponse'>>();
  });

  it('계약보다 좁힌 모델은 계약에 대입할 수 있다', () => {
    // 공개 목록은 LIVE·INTERRUPTED만, 시작 시각이 항상 있다(BC-D031)
    expectTypeOf<PublicBroadcast>().toExtend<ApiSchema<'PublicBroadcastResponse'>>();
    expectTypeOf<PublicBroadcastPage>().toExtend<ApiSchema<'PublicBroadcastPageResponse'>>();
    // 종료 응답 상태는 항상 ENDED(ST-D036), 가입 직후는 PENDING(MB-D003)
    expectTypeOf<StoppedBroadcast>().toExtend<ApiSchema<'StreamStopResponse'>>();
    expectTypeOf<SignupResult>().toExtend<ApiSchema<'SignupResponse'>>();
    // 인증 주체는 로그인 성공 응답의 일부(FE-D050)
    expectTypeOf<AuthPrincipal>().toExtend<Pick<ApiSchema<'LoginSuccessResponse'>, 'memberId' | 'role'>>();
  });

  it('프로필 모델은 role만 계약보다 넓다(알 수 없는 역할도 받는 기존 Parser 동작 유지)', () => {
    expectTypeOf<Omit<MemberProfile, 'role'>>().toExtend<Omit<ApiSchema<'MemberProfileResponse'>, 'role'>>();
    expectTypeOf<ApiSchema<'MemberProfileResponse'>['role']>().toExtend<MemberProfile['role']>();
  });
});
