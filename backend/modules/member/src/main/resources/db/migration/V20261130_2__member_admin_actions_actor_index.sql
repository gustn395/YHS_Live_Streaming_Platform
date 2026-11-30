-- 감사 이력 행위자 인덱스(MB-D047, Issue #49).
-- PostgreSQL은 FK 자식 열에 인덱스를 자동으로 만들지 않는다. 회원 행을 지울 때마다(만료 PENDING 정리 배치, MB-D030)
-- fk_member_admin_actions_actor 확인이 이 테이블을 조회하고, 감사 이력은 지우지 않고 쌓인다(MB-D037 ⑤, MB-D045 ⑨).
-- 대상 쪽(target_member_id)은 ix_member_admin_actions_target이 이미 있다.
CREATE INDEX ix_member_admin_actions_actor ON member_admin_actions (actor_member_id);
