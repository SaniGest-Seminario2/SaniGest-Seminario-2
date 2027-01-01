package com.sanigest.company.repository;

import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanySettings;
import com.sanigest.validation.utils.text.Languages;

import jakarta.persistence.LockModeType;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CompanySettingsRepository extends JpaRepository<CompanySettings, Long> {

    /** {@code FOR UPDATE}: two simultaneous saves are serialized and the second one sees the new version (409). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM CompanySettings s WHERE s.companyId = :companyId")
    Optional<CompanySettings> findByCompanyIdForUpdate(@Param("companyId") Long companyId);

    /** False if it never saved its settings. */
    @Query("SELECT COUNT(s) > 0 FROM CompanySettings s WHERE s.companyId = :companyId AND s.allowNegativeStock")
    boolean allowsNegativeStock(@Param("companyId") Long companyId);

    /** The company's language; that of its country if it never saved its settings. */
    default String languageOf(Company company) {
        return findById(company.getId()).map(CompanySettings::getLanguage)
            .orElseGet(() -> Languages.languageOf(company.getCountry()));
    }
}
