package com.plzgraduate.myongjigraduatebe.auth.infrastructure.adapter.persistence.repository;

import com.plzgraduate.myongjigraduatebe.auth.infrastructure.adapter.persistence.entity.RefreshTokenJpaEntity;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefreshTokenRepository extends JpaRepository<RefreshTokenJpaEntity, Long> {

    Optional<RefreshTokenJpaEntity> findByTokenHash(String tokenHash);

    @Query("select r.id from RefreshTokenJpaEntity r where r.userId = :userId")
    List<Long> findIdsByUserId(@Param("userId") Long userId);

    @Query("select r.id from RefreshTokenJpaEntity r where r.userId = :userId and r.expiresAt <= :now")
    List<Long> findExpiredIdsByUserId(@Param("userId") Long userId, @Param("now") LocalDateTime now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from RefreshTokenJpaEntity r where r.id in :ids")
    void deleteAllByIdIn(@Param("ids") Collection<Long> ids);
}
