package com.linkforge.repository;

import java.util.Optional;

import com.linkforge.entity.Url;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

public interface UrlRepository extends JpaRepository<Url, Long> {

    @Transactional(readOnly = true)
    Optional<Url> findByShortCode(String shortCode);

    boolean existsByShortCode(String shortCode);
}
