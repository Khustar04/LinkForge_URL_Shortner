package com.linkforge.repository;

import java.util.Optional;

import com.linkforge.entity.Url;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

public interface UrlRepository extends JpaRepository<Url, Long> {

    @Transactional(readOnly = true)
    Optional<Url> findByShortCode(String shortCode);

    @Transactional(readOnly = true)
    Optional<Url> findByShortCodeAndOwner_Id(String shortCode, long ownerId);

    @Transactional(readOnly = true)
    Page<Url> findAllByOwner_IdOrderByCreatedAtDescIdDesc(long ownerId, Pageable pageable);

    boolean existsByShortCode(String shortCode);
}
