package com.ispf.server.persistence;

import com.ispf.server.persistence.entity.ReportTemplateEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface ReportTemplateRepository extends JpaRepository<ReportTemplateEntity, String> {
    @Query("select t.strictMode from ReportTemplateEntity t where t.reportPath = ?1")
    Optional<Integer> findStrictMode(String reportPath);
}
