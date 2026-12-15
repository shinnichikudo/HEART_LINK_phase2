package com.example.heartlink.repository;

import com.example.heartlink.entity.Match;
import com.example.heartlink.entity.MatchStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface MatchRepository extends JpaRepository<Match, Long> {

    // Serializes message writes with cancellation of the same match.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Match m where m.id = :id")
    Optional<Match> findByIdForMessage(@Param("id") Long id);

    boolean existsByIdAndStatus(Long id, MatchStatus status);

    Optional<Match> findByUserAIdAndUserBId(Long userAId, Long userBId);

    // Read at most a page from each participant index before joining only the selected profiles.
    @Query(value = """
            select p.id, p.created_at as "createdAt", u.id as "otherUserId", u.name, u.bio
            from (
                (select id, created_at, user_b_id as other_user_id
                 from matches
                 where user_a_id = :userId and status = 'ACTIVE'
                   and (created_at, id) < (coalesce(cast(:beforeTime as timestamptz), 'infinity'), :beforeId)
                 order by created_at desc, id desc
                 limit :pageSize)
                union all
                (select id, created_at, user_a_id as other_user_id
                 from matches
                 where user_b_id = :userId and user_a_id <> :userId and status = 'ACTIVE'
                   and (created_at, id) < (coalesce(cast(:beforeTime as timestamptz), 'infinity'), :beforeId)
                 order by created_at desc, id desc
                 limit :pageSize)
                order by created_at desc, id desc
                limit :pageSize
            ) p
            join users u on u.id = p.other_user_id
            order by p.created_at desc, p.id desc
            """, nativeQuery = true)
    List<ActiveMatchRow> findActiveCursorPage(@Param("userId") Long userId,
                                              @Param("beforeTime") Instant beforeTime,
                                              @Param("beforeId") long beforeId,
                                              @Param("pageSize") int pageSize);

    interface ActiveMatchRow {
        Long getId();
        Instant getCreatedAt();
        Long getOtherUserId();
        String getName();
        String getBio();
    }

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update Match m
               set m.status = :status, m.cancelledAt = CURRENT_TIMESTAMP
             where m.id = :matchId
               and m.status = :activeStatus
               and (m.userA.id = :userId or m.userB.id = :userId)
            """)
    int cancelForUser(@Param("matchId") Long matchId,
                      @Param("userId") Long userId,
                      @Param("activeStatus") MatchStatus activeStatus,
                      @Param("status") MatchStatus status);
}
