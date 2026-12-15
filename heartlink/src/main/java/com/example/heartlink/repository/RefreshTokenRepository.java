package com.example.heartlink.repository;

import com.example.heartlink.entity.RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {

    @Query("select t.user.id from RefreshToken t where t.tokenHash = :tokenHash")
    Optional<Long> findUserIdByTokenHash(@Param("tokenHash") String tokenHash);

    /** Revokes the token only if it is still usable; returns 0 when it was already revoked or expired. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update RefreshToken t
               set t.revokedAt = :now
             where t.tokenHash = :tokenHash
               and t.revokedAt is null
               and t.expiresAt > :now
            """)
    int revokeIfActive(@Param("tokenHash") String tokenHash, @Param("now") Instant now);

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Modifying
    @Query(value = """
            with batch as (
                select id from refresh_tokens where expires_at <= :cutoff
                order by expires_at, id limit :batchSize for update skip locked
            )
            delete from refresh_tokens t using batch where t.id = batch.id
            """, nativeQuery = true)
    int deleteExpiredBatch(@Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Modifying
    @Query(value = """
            with batch as (
                select id from refresh_tokens where revoked_at <= :cutoff
                order by revoked_at, id limit :batchSize for update skip locked
            )
            delete from refresh_tokens t using batch where t.id = batch.id
            """, nativeQuery = true)
    int deleteRevokedBatch(@Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);
}
