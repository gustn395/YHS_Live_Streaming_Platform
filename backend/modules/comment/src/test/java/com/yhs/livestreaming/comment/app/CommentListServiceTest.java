package com.yhs.livestreaming.comment.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.comment.domain.Comment;
import com.yhs.livestreaming.comment.domain.CommentContent;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

/**
 * 공개 목록 유스케이스(CM-D014~CM-D016, CM-T010·T012·T013·T024의 서비스 수준). 다른 모듈 계약과 저장소는 대역이고, 호출 순서를 목록에
 * 남긴다. 확인 뒤의 방송 삭제는 조회 대역이 값을 돌려준 직후 현재 상태를 바꿔 순서를 고정한다. 실제 트랜잭션 경쟁은 CM-BE-05다.
 */
class CommentListServiceTest {

    private static final long BROADCAST = 7L;

    private final List<String> calls = new ArrayList<>();
    private final CommentRepository comments = mock(CommentRepository.class);
    private final MemberQueryApi members = mock(MemberQueryApi.class);
    private final BroadcastQueryApi broadcasts = mock(BroadcastQueryApi.class);
    private final CommentListService service = new CommentListService(comments, members, broadcasts);

    /** 회원 일괄 조회에 실제로 넘어온 ID(중복이 있으면 그대로 보인다). */
    private final List<Long> askedMemberIds = new ArrayList<>();
    private List<Comment> foundComments = List.of();
    private List<MemberSummary> foundMembers = List.of();
    private boolean broadcastExists = true;
    private boolean deleteBroadcastAfterCheck;

    @BeforeEach
    void setUp() {
        given(broadcasts.findStatus(BROADCAST)).willAnswer(call -> {
            calls.add("broadcast");
            Optional<BroadcastStatusView> seen = broadcastExists
                    ? Optional.of(new BroadcastStatusView(BROADCAST, 1L, BroadcastState.ENDED, null, "a".repeat(32)))
                    : Optional.empty();
            if (deleteBroadcastAfterCheck) {
                broadcastExists = false;
            }
            return seen;
        });
        given(members.findAllByIds(any())).willAnswer(call -> {
            calls.add("members");
            askedMemberIds.addAll(call.<Collection<Long>>getArgument(0));
            return foundMembers;
        });
        given(comments.findVisibleByBroadcast(anyLong(), anyInt(), anyInt())).willAnswer(call -> {
            calls.add("comments");
            return new PageImpl<>(foundComments, PageRequest.of(call.getArgument(1), call.getArgument(2)), 250);
        });
    }

    /** 저장소가 작성자 ID 순서대로 댓글 한 페이지를 돌려준다. 부르지 않으면 빈 페이지다. */
    private void givenComments(long... authorIds) {
        foundComments = Arrays.stream(authorIds)
                .mapToObj(id -> Comment.create(BROADCAST, id, CommentContent.of("본문 " + id))).toList();
    }

    private static MemberSummary member(long id, String nickname, MemberAccountStatus status) {
        return new MemberSummary(id, nickname, "USER", status);
    }

    @Test
    void checksTheBroadcastBeforeReadingCommentsAndKeepsPageInformation() {
        givenComments(1);
        foundMembers = List.of(member(1, "하나", MemberAccountStatus.ACTIVE));

        Page<CommentDetail> page = service.list(BROADCAST, 0, 50);

        assertThat(calls).containsExactly("broadcast", "comments", "members");
        verify(comments).findVisibleByBroadcast(BROADCAST, 0, 50);
        assertThat(page.getNumber()).isZero();
        assertThat(page.getSize()).isEqualTo(50);
        assertThat(page.getContent()).hasSize(1);
    }

    @Test
    void missingArgumentsUseTheDefaults() { // CM-T010
        service.list(BROADCAST, null, null);

        verify(comments).findVisibleByBroadcast(BROADCAST, 0, 20);
    }

    /** 뒤의 셋은 page×size가 한도를 넘는다. 앞의 둘은 int로 곱하면 -2와 4가 돼 한도 안의 값으로 보인다(CM-D014 (2)). */
    @ParameterizedTest
    @CsvSource({"-1,20", "0,0", "0,-1", "0,101", "2147483647,2", "42949673,100", "21474837,100"})
    void outOfRangePagingIsRejectedBeforeAnyLookup(int page, int size) { // CM-T010
        assertThatThrownBy(() -> service.list(BROADCAST, page, size)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.INVALID_INPUT));

        assertThat(calls).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"0,1", "0,100", "21474836,100", "2147483647,1"})
    void pagingLimitsAreInclusive(int page, int size) { // CM-T010
        service.list(BROADCAST, page, size);

        verify(comments).findVisibleByBroadcast(BROADCAST, page, size);
    }

    @Test
    void nicknamesAreLookedUpOnceWithDistinctIdsAndMatchedByAuthorNotByOrder() { // CM-T013
        givenComments(1, 2, 1, 3);
        foundMembers = List.of(member(3, "탈퇴한 회원", MemberAccountStatus.WITHDRAWN),
                member(1, "하나", MemberAccountStatus.ACTIVE), member(2, "정지 회원", MemberAccountStatus.DISABLED));

        Page<CommentDetail> page = service.list(BROADCAST, 0, 20);

        assertThat(page.getContent()).extracting(d -> d.comment().getAuthorId()).containsExactly(1L, 2L, 1L, 3L);
        assertThat(page.getContent()).extracting(CommentDetail::authorNickname)
                .containsExactly("하나", "정지 회원", "하나", "탈퇴한 회원");
        assertThat(askedMemberIds).containsExactlyInAnyOrder(1L, 2L, 3L);
        assertThat(calls).containsOnlyOnce("members");
    }

    @Test
    void emptyPageDoesNotLookUpMembersAndKeepsTheTotal() { // CM-T013
        Page<CommentDetail> page = service.list(BROADCAST, 9, 100);

        assertThat(page.getContent()).isEmpty();
        assertThat(page.getNumber()).isEqualTo(9);
        assertThat(page.getTotalElements()).isEqualTo(250);
        assertThat(calls).containsExactly("broadcast", "comments");
    }

    @Test
    void missingAuthorIsReportedWithIds() { // CM-T013, CM-D015 (4)
        givenComments(1, 2);
        foundMembers = List.of(member(1, "하나", MemberAccountStatus.ACTIVE));

        assertThatThrownBy(() -> service.list(BROADCAST, 0, 20)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("comment author not found").hasMessageContaining("broadcastId=7")
                .hasMessageContaining("authorId=2");
    }

    @Test
    void memberLookupFailureIsNotTreatedAsAMissingAuthor() { // CM-T013, CM-D015 (5)
        givenComments(1);
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("db down");
        willThrow(failure).given(members).findAllByIds(any());

        assertThatThrownBy(() -> service.list(BROADCAST, 0, 20)).isSameAs(failure);
    }

    @Test
    void broadcastDeletedBeforeTheCheckIsNotFoundWithoutReadingComments() { // CM-T012, CM-T024
        broadcastExists = false;

        assertThatThrownBy(() -> service.list(BROADCAST, 0, 20)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.errorCode()).isEqualTo(CommentErrorCode.BROADCAST_NOT_FOUND));

        assertThat(calls).containsExactly("broadcast");
    }

    @Test
    void broadcastDeletedAfterTheCheckStillReturnsThePage() { // CM-T024, CM-D016 (2)
        deleteBroadcastAfterCheck = true;
        givenComments(1);
        foundMembers = List.of(member(1, "하나", MemberAccountStatus.ACTIVE));

        assertThat(service.list(BROADCAST, 0, 20).getContent()).hasSize(1);

        assertThat(broadcastExists).isFalse();
        assertThat(calls).containsExactly("broadcast", "comments", "members"); // 다시 확인하지 않는다
    }
}
