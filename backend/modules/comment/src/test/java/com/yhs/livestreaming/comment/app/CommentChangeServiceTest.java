package com.yhs.livestreaming.comment.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;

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
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;

/**
 * 댓글 수정·삭제 유스케이스(CM-D017~CM-D020, CM-T014~T016·T018~T022·T024·T036의 서비스 수준). 다른 모듈 계약과 저장소는 대역이고 호출
 * 순서를 목록에 남긴다. 확인 뒤의 방송 삭제·탈퇴·정지는 조회 대역이 값을 돌려준 직후 현재 상태를 바꿔 순서를 고정한다. 실제 트랜잭션 경쟁은
 * CM-BE-05다.
 */
class CommentChangeServiceTest {

    private static final long BROADCAST = 7L;
    private static final long BROADCAST_OWNER = 1L;
    private static final long AUTHOR = 42L;
    private static final long COMMENT = 100L;
    private static final Instant NOW = Instant.parse("2026-12-17T01:00:00.123456789Z");
    private static final Instant FIRST_DELETION = Instant.parse("2026-12-16T01:00:00Z");

    private final List<String> calls = new ArrayList<>();
    private final CommentRepository comments = mock(CommentRepository.class);
    private final MemberQueryApi members = mock(MemberQueryApi.class);
    private final BroadcastQueryApi broadcasts = mock(BroadcastQueryApi.class);
    private final CommentChangeService service =
            new CommentChangeService(comments, members, broadcasts, Clock.fixed(NOW, ZoneOffset.UTC));

    private final Comment comment = Comment.create(BROADCAST, AUTHOR, CommentContent.of("처음"));
    /** 저장소가 돌려주는 댓글. 바꾼 객체와 달라서 서비스가 저장된 값을 쓰는지 구분된다. */
    private final Comment stored = Comment.create(BROADCAST, AUTHOR, CommentContent.of("저장된 값"));

    private MemberAccountStatus currentMemberStatus = MemberAccountStatus.ACTIVE;
    private MemberAccountStatus memberStatusAfterCheck;
    private boolean memberExists = true;
    private boolean broadcastExists = true;
    private boolean deleteBroadcastAfterCheck;

    @BeforeEach
    void setUp() {
        given(members.findById(anyLong())).willAnswer(call -> {
            calls.add("member");
            if (!memberExists) {
                return Optional.empty();
            }
            MemberSummary seen = new MemberSummary(call.getArgument(0), "시청자", "USER", currentMemberStatus);
            if (memberStatusAfterCheck != null) {
                currentMemberStatus = memberStatusAfterCheck;
            }
            return Optional.of(seen);
        });
        given(broadcasts.findStatus(anyLong())).willAnswer(call -> {
            calls.add("broadcast");
            Optional<BroadcastStatusView> seen = broadcastExists
                    ? Optional.of(new BroadcastStatusView(call.getArgument(0), BROADCAST_OWNER, BroadcastState.READY, null,
                            "a".repeat(32)))
                    : Optional.empty();
            if (deleteBroadcastAfterCheck) {
                broadcastExists = false;
            }
            return seen;
        });
        given(comments.findById(anyLong())).willAnswer(call -> {
            calls.add("comment");
            return call.getArgument(0).equals(COMMENT) ? Optional.of(comment) : Optional.empty();
        });
        given(comments.update(any())).willAnswer(call -> {
            calls.add("update");
            assertThat((Object) call.getArgument(0)).isSameAs(comment);
            return stored;
        });
    }

    /** 수정과 삭제가 같은 판정을 쓴다(CM-D018 (1)). */
    private enum Change {
        EDIT, DELETE
    }

    private void change(Change change, long broadcastId, long commentId, long memberId) {
        if (change == Change.EDIT) {
            service.edit(broadcastId, commentId, memberId, "수정");
        } else {
            service.delete(broadcastId, commentId, memberId);
        }
    }

    private void assertRejected(Change change, long broadcastId, long commentId, long memberId, ErrorCode expected) {
        boolean deletedBefore = comment.isDeleted();

        assertThatThrownBy(() -> change(change, broadcastId, commentId, memberId))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(expected));

        assertThat(comment.getContent()).isEqualTo("처음");
        assertThat(comment.isDeleted()).isEqualTo(deletedBefore);
        assertThat(calls).doesNotContain("update");
    }

    @Test
    void editChecksInOrderAndReturnsTheStoredCommentWithTheCheckedNickname() { // CM-T014
        CommentDetail edited = service.edit(BROADCAST, COMMENT, AUTHOR, "  수정\r\n ");

        assertThat(calls).containsExactly("member", "broadcast", "comment", "update"); // 닉네임을 다시 조회하지 않는다
        assertThat(comment.getContent()).isEqualTo("수정");
        assertThat(edited.comment()).isSameAs(stored);
        assertThat(edited.authorNickname()).isEqualTo("시청자");
    }

    @Test
    void editWithTheSameNormalizedContentSkipsTheUpdate() { // CM-T014, CM-D017 (3)
        CommentDetail edited = service.edit(BROADCAST, COMMENT, AUTHOR, " 처음\r\n");

        assertThat(calls).containsExactly("member", "broadcast", "comment");
        assertThat(edited.comment()).isSameAs(comment);
        assertThat(edited.authorNickname()).isEqualTo("시청자");
    }

    @Test
    void invalidContentIsRejectedBeforeAnyLookup() { // CM-T006
        assertThatThrownBy(() -> service.edit(BROADCAST, COMMENT, AUTHOR, "   "))
                .isInstanceOf(InvalidCommentContentException.class);

        assertThat(calls).isEmpty();
    }

    @Test
    void deleteChecksInOrderAndRecordsTheTime() { // CM-T018
        service.delete(BROADCAST, COMMENT, AUTHOR);

        assertThat(calls).containsExactly("member", "broadcast", "comment");
        assertThat(comment.getDeletedAt()).isEqualTo(Instant.parse("2026-12-17T01:00:00.123456Z"));
        assertThat(comment.getContent()).isEqualTo("처음");
    }

    @Test
    void repeatedDeletionByTheAuthorSucceedsAndKeepsTheFirstTime() { // CM-T020
        comment.softDelete(FIRST_DELETION);

        service.delete(BROADCAST, COMMENT, AUTHOR);

        assertThat(comment.getDeletedAt()).isEqualTo(FIRST_DELETION);
    }

    @Test
    void deletedCommentCannotBeEditedByTheAuthor() { // CM-T016
        comment.softDelete(FIRST_DELETION);

        assertRejected(Change.EDIT, BROADCAST, COMMENT, AUTHOR, CommentErrorCode.COMMENT_NOT_FOUND);
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void otherMembersIncludingTheBroadcastOwnerAreDeniedWhetherOrNotDeleted(Change change) { // CM-T015, CM-T019
        assertRejected(change, BROADCAST, COMMENT, 43L, CommonErrorCode.ACCESS_DENIED);
        assertRejected(change, BROADCAST, COMMENT, BROADCAST_OWNER, CommonErrorCode.ACCESS_DENIED);

        comment.softDelete(FIRST_DELETION);
        assertRejected(change, BROADCAST, COMMENT, 43L, CommonErrorCode.ACCESS_DENIED);
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void missingCommentAndCommentOfAnotherBroadcastAreTheSameNotFound(Change change) { // CM-T021
        assertRejected(change, BROADCAST, 999L, AUTHOR, CommentErrorCode.COMMENT_NOT_FOUND);
        assertRejected(change, 8L, COMMENT, AUTHOR, CommentErrorCode.COMMENT_NOT_FOUND);
        assertRejected(change, 8L, COMMENT, 43L, CommentErrorCode.COMMENT_NOT_FOUND); // 작성자보다 먼저 판정한다
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void missingOrDeletedBroadcastIsRejectedBeforeTheComment(Change change) { // CM-T022, CM-T024
        broadcastExists = false;

        assertRejected(change, BROADCAST, COMMENT, AUTHOR, CommentErrorCode.BROADCAST_NOT_FOUND);
        assertThat(calls).containsExactly("member", "broadcast");
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void missingMemberIsUnauthenticated(Change change) { // CM-T036
        memberExists = false;

        assertRejected(change, BROADCAST, COMMENT, AUTHOR, CommonErrorCode.UNAUTHENTICATED);
        assertThat(calls).containsExactly("member");
    }

    @ParameterizedTest
    @EnumSource(value = MemberAccountStatus.class, names = "ACTIVE", mode = EnumSource.Mode.EXCLUDE)
    void memberWhoIsNotActiveIsDenied(MemberAccountStatus status) { // CM-T036
        currentMemberStatus = status;

        for (Change change : Change.values()) {
            calls.clear();
            assertRejected(change, BROADCAST, COMMENT, AUTHOR, CommonErrorCode.ACCESS_DENIED);
            assertThat(calls).containsExactly("member");
        }
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void memberLookupFailureIsNotTreatedAsAMissingMember(Change change) { // CM-T036
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("db down");
        willThrow(failure).given(members).findById(AUTHOR);

        assertThatThrownBy(() -> change(change, BROADCAST, COMMENT, AUTHOR)).isSameAs(failure);
        assertThat(comment.getContent()).isEqualTo("처음");
        assertThat(comment.isDeleted()).isFalse();
    }

    @Test
    void broadcastDeletedAfterTheCheckStillAllowsTheChange() { // CM-T024, CM-D019 (3)
        deleteBroadcastAfterCheck = true;
        assertThat(service.edit(BROADCAST, COMMENT, AUTHOR, "수정").comment()).isSameAs(stored);
        assertThat(broadcastExists).isFalse();
        assertThat(calls).containsExactly("member", "broadcast", "comment", "update"); // 다시 확인하지 않는다

        broadcastExists = true;
        service.delete(BROADCAST, COMMENT, AUTHOR);
        assertThat(broadcastExists).isFalse();
        assertThat(comment.isDeleted()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"DISABLED", "WITHDRAWN"})
    void memberChangedAfterTheCheckStillAllowsTheChange(MemberAccountStatus changed) { // CM-T036, CM-D020 (2)
        memberStatusAfterCheck = changed;
        assertThat(service.edit(BROADCAST, COMMENT, AUTHOR, "수정").comment()).isSameAs(stored);
        assertThat(currentMemberStatus).isEqualTo(changed);

        currentMemberStatus = MemberAccountStatus.ACTIVE;
        service.delete(BROADCAST, COMMENT, AUTHOR);
        assertThat(currentMemberStatus).isEqualTo(changed);
        assertThat(comment.isDeleted()).isTrue();
    }
}
