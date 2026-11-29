package com.yhs.livestreaming.member.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import com.yhs.livestreaming.member.domain.Member;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * MB-T079: 자격 변경 직렬화(MB-D035). 회원 행 배타 잠금 트랜잭션과 조건부 해시 UPDATE가 서로 기다리고, 대기가 끝나면 이전 해시
 * 조건이 0행이 되며, 잠금 안의 실패는 해시 변경까지 롤백한다. 순서는 래치로 고정하고 Thread.sleep은 쓰지 않는다(대기 확인은
 * 상대 트랜잭션이 끝나기 전에 결과가 없음을 Future 시간 제한으로 본다).
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({MemberRepositoryAdapter.class, GlobalJpaConfig.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Testcontainers
class CredentialLockPersistenceTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    private MemberRepositoryAdapter members;

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM members");
    }

    private long member(String hash) {
        return members.save(Member.registerLocal("tester01", hash, "tester01@example.com", "닉네임")).getId();
    }

    private String hashOf(long id) {
        return jdbc.queryForObject("SELECT password_hash FROM members WHERE id = ?", String.class, id);
    }

    @Test
    void conditionalUpdateWaitsForTheLockAndThenMissesTheOldHash() throws Exception { // MB-T079
        long id = member("hash-old");
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> changer = pool.submit(() -> members.withLockedMember(id, found -> {
                int rows = members.updatePasswordHash(id, "hash-old", "hash-new", Instant.now());
                locked.countDown();
                await(release);
                return rows;
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

            // 잠금을 쥔 트랜잭션이 끝나기 전에는 같은 행의 다른 조건부 UPDATE(예: 로그인 재해시)가 끝나지 않는다
            Future<Integer> rehash = pool.submit(() ->
                    members.updatePasswordHash(id, "hash-old", "hash-rehashed", Instant.now()));
            assertThat(waitsAtLeastAMoment(rehash)).isTrue();

            release.countDown();
            assertThat(changer.get(10, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(rehash.get(10, TimeUnit.SECONDS)).isZero(); // 대기 뒤 이전 해시 조건은 맞지 않는다
            assertThat(hashOf(id)).isEqualTo("hash-new"); // 이전 해시가 되살아나지 않는다
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void lockedReadWaitsForTheChangeAndSeesTheCommittedHash() throws Exception { // MB-T079: 로그인 완료 쪽
        long id = member("hash-old");
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> changer = pool.submit(() -> members.withLockedMember(id, found -> {
                int rows = members.updatePasswordHash(id, "hash-old", "hash-new", Instant.now());
                locked.countDown();
                await(release);
                return rows;
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

            Future<String> completion = pool.submit(() ->
                    members.withLockedMember(id, found -> found.orElseThrow().getPasswordHash()));
            assertThat(waitsAtLeastAMoment(completion)).isTrue();

            release.countDown();
            assertThat(changer.get(10, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(completion.get(10, TimeUnit.SECONDS)).isEqualTo("hash-new");
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void failureInsideTheLockRollsBackTheHashChange() { // MB-T080: Redis 실패 → DB 롤백
        long id = member("hash-old");

        assertThatThrownBy(() -> members.withLockedMember(id, found -> {
            members.updatePasswordHash(id, "hash-old", "hash-new", Instant.now());
            throw new IllegalStateException("Redis 자격 처리 실패");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(hashOf(id)).isEqualTo("hash-old");
    }

    private static boolean waitsAtLeastAMoment(Future<?> future) throws Exception {
        try {
            future.get(500, TimeUnit.MILLISECONDS);
            return false;
        } catch (java.util.concurrent.TimeoutException expected) {
            return true;
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("래치 대기 시간 초과");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
