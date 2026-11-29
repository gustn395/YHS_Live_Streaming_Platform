-- OAuth 연결 행의 member_id 인덱스(MB-D043, Issue #46).
-- PostgreSQL은 FK 자식 열에 인덱스를 자동으로 만들지 않는다. 회원 행을 지울 때마다(정리 배치 MB-D030, LOCAL·GOOGLE 모두)
-- fk_member_oauth_accounts_member 확인이 이 테이블을 훑고, deleteLinksOf·updateEmail도 member_id로 찾는다.
-- 관리자 username·email 접두 검색 인덱스는 두지 않는다(MB-D043, 재검토 조건은 PROGRESS).
CREATE INDEX ix_member_oauth_accounts_member_id ON member_oauth_accounts (member_id);
