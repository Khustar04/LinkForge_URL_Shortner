package com.linkforge.repository;

import java.time.Instant;
import java.util.Optional;

import com.linkforge.entity.Url;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface UrlRepository extends JpaRepository<Url, Long> {

    @Transactional(readOnly = true)
    Optional<Url> findByShortCode(String shortCode);

    @Transactional(readOnly = true)
    Optional<Url> findByShortCodeAndOwner_IdAndDeletedAtIsNull(String shortCode, long ownerId);

    @Transactional(readOnly = true)
    Page<Url> findAllByOwner_IdAndDeletedAtIsNullOrderByCreatedAtDescIdDesc(long ownerId, Pageable pageable);

    boolean existsByShortCodeAndOwner_Id(String shortCode, long ownerId);

    @Modifying
    @Query("""
            UPDATE Url link SET link.deletedAt = :deletedAt
            WHERE link.shortCode = :shortCode AND link.owner.id = :ownerId AND link.deletedAt IS NULL
            """)
    int markDeleted(@Param("shortCode") String shortCode, @Param("ownerId") long ownerId,
            @Param("deletedAt") Instant deletedAt);

    @Query("SELECT u.id FROM Url u WHERE u.shortCode = :code AND u.owner.id = :owner AND u.deletedAt IS NULL")
    Optional<Long> visibleId(@Param("code") String code, @Param("owner") long owner);

    boolean existsByShortCode(String shortCode);
}
