package com.yhs.livestreaming.comment.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.comment.domain.Comment;
import com.yhs.livestreaming.comment.domain.CommentContent;
import com.yhs.livestreaming.comment.domain.InvalidCommentContentException;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.global.error.ErrorCode;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;

/**
 * 댓글 작성 유스케이스(CM-D010·CM-D011·CM-D024, CM-T008·T024·T034·T035·T037의 서비스 수준). 다른 모듈 계약과 저장소는 대역이고, 호출 순서를 목록에
 * 남긴다. 확인 뒤의 방송 삭제·탈퇴·정지는 조회 대역이 값을 돌려준 직후 현재 상태를 바꿔 순서를 고정한다. 실제 트랜잭션 경쟁은 CM-BE-05다.
 */
class CommentCreateServiceTest {

    private static final long BROADCAST = 7L;
    private static final long AUTHOR = 42L;

    private final List<String> calls = new ArrayList<>();
    private final CommentRepository comments = mock(CommentRepository.class);
    private final MemberQueryApi members = mock(MemberQueryApi.class);
    private final BroadcastQueryApi broadcasts = mock(BroadcastQueryApi.class);
    private final CommentCreateService service = new CommentCreateService(comments, members, broadcasts);

    /** 저장소가 돌려주는 댓글. 넘긴 객체와 달라서 서비스가 저장된 값을 쓰는지 구분된다. */
    private final Comment stored = Comment.create(BROADCAST, AUTHOR, CommentContent.of("저장된 값"));

    private MemberAccountStatus currentMemberStatus = MemberAccountStatus.ACTIVE;
    private MemberAccountStatus memberStatusAfterCheck;
    private boolean broadcastExists = true;
    private boolean deleteBroadcastAfterCheck;

    @BeforeEach
    void setUp() {
        given(members.findById(AUTHOR)).willAnswer(call -> {
            calls.add("member");
            MemberSummary seen = new MemberSummary(AUTHOR, "시청자", "USER", currentMemberStatus);
            if (memberStatusAfterCheck != null) {
                currentMemberStatus = memberStatusAfterCheck;
            }
            return Optional.of(seen);
        });
        given(broadcasts.findStatus(BROADCAST)).willAnswer(call -> {
            calls.add("broadcast");
            Optional<BroadcastStatusView> seen = broadcastExists
                    ? Optional.of(new BroadcastStatusView(BROADCAST, 1L, BroadcastState.READY, null, "a".repeat(32)))
                    : Optional.empty();
            if (deleteBroadcastAfterCheck) {
                broadcastExists = false;
            }
            return seen;
        });
        given(comments.append(any())).willAnswer(call -> {
            calls.add("append");
            return stored;
        });
    }

    private void assertRejected(ErrorCode expected) {
        assertThatThrownBy(() -> service.create(BROADCAST, AUTHOR, AUTHOR, "본문"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(expected));
        verify(comments, never()).append(any());
    }

    @Test
    void checksMemberThenBroadcastThenSavesAndReturnsTheStoredComment() {
        CommentDetail created = service.create(BROADCAST, AUTHOR, AUTHOR, "  본문\r\n ");

        assertThat(calls).containsExactly("member", "broadcast", "append");
        assertThat(created.comment()).isSameAs(stored);
        assertThat(created.authorNickname()).isEqualTo("시청자");
        ArgumentCaptor<Comment> passed = ArgumentCaptor.forClass(Comment.class);
        verify(comments).append(passed.capture());
        assertThat(passed.getValue().getBroadcastId()).isEqualTo(BROADCAST);
        assertThat(passed.getValue().getAuthorId()).isEqualTo(AUTHOR);
        assertThat(passed.getValue().getContent()).isEqualTo("본문"); // CM-D008 정규화
    }

    @ParameterizedTest
    @ValueSource(strings = {"본문", "   "})
    void mismatchedExpectedMemberIsRejectedBeforeContentAndAnyLookup(String content) { // CM-T037, CM-D024 (4)
        assertThatThrownBy(() -> service.create(BROADCAST, AUTHOR, AUTHOR + 1, content))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(CommentErrorCode.EXPECTED_MEMBER_MISMATCH));

        verifyNoInteractions(members, broadcasts, comments);
    }

    @Test
    void invalidContentIsRejectedBeforeAnyLookup() {
        assertThatThrownBy(() -> service.create(BROADCAST, AUTHOR, AUTHOR, "   "))
                .isInstanceOf(InvalidCommentContentException.class);

        assertThat(calls).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = MemberAccountStatus.class, names = "ACTIVE", mode = EnumSource.Mode.EXCLUDE)
    void memberWhoIsNotActiveIsDenied(MemberAccountStatus status) { // CM-T034
        currentMemberStatus = status;

        assertRejected(CommonErrorCode.ACCESS_DENIED);
        assertThat(calls).containsExactly("member"); // 방송 존재를 알리지 않는다
    }

    @Test
    void missingMemberIsUnauthenticated() { // CM-T034
        given(members.findById(AUTHOR)).willReturn(Optional.empty());

        assertRejected(CommonErrorCode.UNAUTHENTICATED);
    }

    @Test
    void memberLookupFailureIsNotTreatedAsAMissingMember() { // CM-T034, CM-D011 (2)
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("db down");
        given(members.findById(AUTHOR)).willThrow(failure);

        assertThatThrownBy(() -> service.create(BROADCAST, AUTHOR, AUTHOR, "본문")).isSameAs(failure);
        verify(comments, never()).append(any());
    }

    @Test
    void missingOrDeletedBroadcastIsNotFound() { // CM-T008
        broadcastExists = false;

        assertRejected(CommentErrorCode.BROADCAST_NOT_FOUND);
    }

    @Test
    void broadcastDeletedAfterTheCheckStillAllowsTheComment() { // CM-T024, CM-D010 (2)
        deleteBroadcastAfterCheck = true;

        assertThat(service.create(BROADCAST, AUTHOR, AUTHOR, "본문").comment()).isSameAs(stored);

        assertThat(broadcastExists).isFalse();
        assertThat(calls).containsExactly("member", "broadcast", "append"); // 저장 직전에 다시 조회하지 않는다
    }

    @ParameterizedTest
    @EnumSource(value = MemberAccountStatus.class, names = {"DISABLED", "WITHDRAWN"})
    void memberChangedAfterTheCheckStillAllowsTheComment(MemberAccountStatus changed) { // CM-T035, CM-D011 (3)
        memberStatusAfterCheck = changed;

        assertThat(service.create(BROADCAST, AUTHOR, AUTHOR, "본문").comment()).isSameAs(stored);

        assertThat(currentMemberStatus).isEqualTo(changed);
        assertThat(calls).containsExactly("member", "broadcast", "append");
    }
}
