package com.example.omwomeok.reservation;

import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface HoldRepository extends JpaRepository<Hold, Long> {

    Optional<Hold> findByIdempotencyKey(String idempotencyKey);

    /** 확정할 때 hold 행을 잠가 만료 스케줄러와 겹치지 않게 함. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from Hold h where h.id = :id")
    Optional<Hold> findByIdForUpdate(@Param("id") Long id);

    /**
     * 만료된 hold 를 잠그고 가져옴. SKIP LOCKED 라서 여러 Pod 의 스케줄러가 동시에 돌아도
     * 같은 hold 를 두 번 처리하지 않음 (ADR-010).
     */
    @Query(value = """
            select * from hold
            where status = 'HELD' and expires_at < :now
            order by id
            limit :limit
            for update skip locked
            """, nativeQuery = true)
    List<Hold> lockExpired(@Param("now") LocalDateTime now, @Param("limit") int limit);
}
