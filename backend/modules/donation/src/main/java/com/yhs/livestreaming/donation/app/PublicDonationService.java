package com.yhs.livestreaming.donation.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 방송별 공개 후원의 목록과 합계(DN-D048~DN-D053). 입력 검증(400) → 방송(404) → 후원 → 닉네임 순서로 처리하고 앞에서 거부되면 뒤를 조회하지 않는다.
 * 비로그인으로 부를 수 있다. 방송은 잠그지 않으며 확인 뒤 커밋된 방송 삭제와 겹친 조회는 허용한다(DN-D051).
 */
@Service
public class PublicDonationService {

    static final int DEFAULT_SIZE = 20;
    /** 회원 일괄 조회 한도({@link MemberQueryApi#MAX_BATCH_SIZE})와 같아 닉네임 조회가 한 번이다. */
    static final int MAX_SIZE = 100;
    static final String UNKNOWN_MEMBER = "알 수 없는 회원";

    private static final Logger log = LoggerFactory.getLogger(PublicDonationService.class);

    private final PublicDonationRepository donations;
    private final BroadcastQueryApi broadcasts;
    private final MemberQueryApi members;

    public PublicDonationService(PublicDonationRepository donations, BroadcastQueryApi broadcasts,
                                 MemberQueryApi members) {
        this.donations = donations;
        this.broadcasts = broadcasts;
        this.members = members;
    }

    /**
     * 확정 시각 내림차순(같으면 후원 ID 내림차순) 한 페이지. 페이지마다 따로 조회하므로 하나의 스냅샷이 아니다(DN-D048 (5)). 회원 조회 장애는
     * 누락으로 바꾸지 않고 그대로 올린다.
     *
     * @param cursor 앞 페이지의 {@code nextCursor}. null이면 첫 페이지이고 빈 문자열은 거부한다
     * @param size   1~100, null이면 20
     * @throws BusinessException 커서·크기가 잘못됨(400), 없거나 삭제된 방송(404)
     */
    @Transactional(readOnly = true)
    public PublicDonationPage list(long broadcastId, String cursor, Integer size) {
        int pageSize = validSize(size);
        DonationCursor after = cursor == null ? null : DonationCursor.parse(cursor);
        requireBroadcast(broadcastId);
        List<PublicDonation> found = donations.findPage(broadcastId, after, pageSize + 1);
        if (found.isEmpty()) {
            return new PublicDonationPage(List.of(), null, false);
        }
        boolean hasNext = found.size() > pageSize;
        List<PublicDonation> page = hasNext ? found.subList(0, pageSize) : found;
        PublicDonation last = page.get(page.size() - 1);
        String nextCursor = hasNext ? new DonationCursor(last.completedAt(), last.donationId()).encode() : null;
        return new PublicDonationPage(withNicknames(broadcastId, page), nextCursor, hasNext);
    }

    /**
     * 전체 금액과 건수. 회원을 조회하지 않는다(DN-D050 (3)).
     *
     * @throws BusinessException 없거나 삭제된 방송(404)
     */
    @Transactional(readOnly = true)
    public DonationSummary summarize(long broadcastId) {
        requireBroadcast(broadcastId);
        return donations.summarize(broadcastId);
    }

    private static int validSize(Integer size) {
        int pageSize = size == null ? DEFAULT_SIZE : size;
        if (pageSize < 1 || pageSize > MAX_SIZE) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT, "size는 1~" + MAX_SIZE + "이어야 합니다.");
        }
        return pageSize;
    }

    private void requireBroadcast(long broadcastId) {
        if (broadcasts.findStatus(broadcastId).isEmpty()) {
            throw DonationErrorCode.BROADCAST_NOT_FOUND.toException();
        }
    }

    private List<PublicDonationItem> withNicknames(long broadcastId, List<PublicDonation> page) {
        Set<Long> donorIds = page.stream().map(PublicDonation::donorId).collect(Collectors.toCollection(TreeSet::new));
        Map<Long, String> nicknames = members.findAllByIds(donorIds).stream()
                .collect(Collectors.toMap(MemberSummary::memberId, MemberSummary::nickname));
        donorIds.removeAll(nicknames.keySet());
        if (!donorIds.isEmpty()) {
            // 탈퇴 회원도 조회되므로 데이터 손상이다. 목록 전체를 막지 않고 요청마다 한 줄만 남긴다(DN-D052 (3))
            log.error("후원자를 회원에서 찾을 수 없다: broadcastId={}, memberIds={}", broadcastId, donorIds);
        }
        return page.stream().map(donation -> new PublicDonationItem(donation,
                nicknames.getOrDefault(donation.donorId(), UNKNOWN_MEMBER))).toList();
    }
}
