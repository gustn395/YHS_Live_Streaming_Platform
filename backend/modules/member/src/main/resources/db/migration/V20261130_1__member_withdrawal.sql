-- 회원 탈퇴(MB-D045, Issue #49): 계정 상태 WITHDRAWN과 익명화(username·password_hash NULL)를 허용한다.
-- 제약을 넓히기만 하므로 기존 행은 모두 그대로 통과한다. 기존 행은 바꾸지 않는다(UPDATE·DELETE 없음, MB-D045 ⑦).

ALTER TABLE members DROP CONSTRAINT ck_members_account_status;
ALTER TABLE members ADD CONSTRAINT ck_members_account_status
    CHECK (account_status IN ('PENDING', 'ACTIVE', 'DISABLED', 'WITHDRAWN'));

-- 일반 계정은 username과 password_hash가 필수다(명세 3.1). 탈퇴로 익명화된 행만 예외다
ALTER TABLE members DROP CONSTRAINT ck_members_local_credentials;
ALTER TABLE members ADD CONSTRAINT ck_members_local_credentials CHECK (
    account_status = 'WITHDRAWN' OR account_type <> 'LOCAL'
        OR (username IS NOT NULL AND password_hash IS NOT NULL));
