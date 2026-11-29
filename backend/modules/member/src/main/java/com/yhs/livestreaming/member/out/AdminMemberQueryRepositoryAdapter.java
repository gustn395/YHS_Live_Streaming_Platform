package com.yhs.livestreaming.member.out;

import com.yhs.livestreaming.member.app.admin.AdminMemberCriteria;
import com.yhs.livestreaming.member.app.admin.AdminMemberQueryRepository;
import com.yhs.livestreaming.member.domain.Member;
import jakarta.persistence.criteria.Predicate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Repository;

/**
 * 관리자 회원 조회(MB-D036 ③). JPA Specification으로 조건을 AND로 묶고, memberId 내림차순 고정 offset 페이지를 쓴다. 접두
 * 검색은 {@code like '<이스케이프한 값>%' escape '\'}이다(값 안의 {@code \ % _}를 이스케이프). 검색 인덱스는 실행 계획을 확인한
 * 뒤에만 더한다.
 */
@Repository
public class AdminMemberQueryRepositoryAdapter implements AdminMemberQueryRepository {

    private static final char ESCAPE = '\\';

    private final MemberJpaRepository members;

    AdminMemberQueryRepositoryAdapter(MemberJpaRepository members) {
        this.members = members;
    }

    @Override
    public Optional<Member> findById(long id) {
        return members.findById(id);
    }

    @Override
    public Result search(AdminMemberCriteria criteria) {
        Page<Member> page = members.findAll(specification(criteria),
                PageRequest.of(criteria.page(), criteria.size(), Sort.by(Sort.Direction.DESC, "id")));
        return new Result(page.getContent(), page.getTotalElements());
    }

    private static Specification<Member> specification(AdminMemberCriteria criteria) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (criteria.status() != null) {
                predicates.add(cb.equal(root.get("accountStatus"), criteria.status()));
            }
            if (criteria.role() != null) {
                predicates.add(cb.equal(root.get("role"), criteria.role()));
            }
            if (criteria.accountType() != null) {
                predicates.add(cb.equal(root.get("accountType"), criteria.accountType()));
            }
            if (criteria.usernamePrefix() != null) {
                predicates.add(cb.like(root.get("username"), escapeLike(criteria.usernamePrefix()) + "%", ESCAPE));
            }
            if (criteria.emailPrefix() != null) {
                predicates.add(cb.like(root.get("email"), escapeLike(criteria.emailPrefix()) + "%", ESCAPE));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    static String escapeLike(String value) {
        StringBuilder escaped = new StringBuilder(value.length());
        for (char c : value.toCharArray()) {
            if (c == ESCAPE || c == '%' || c == '_') {
                escaped.append(ESCAPE);
            }
            escaped.append(c);
        }
        return escaped.toString();
    }
}
