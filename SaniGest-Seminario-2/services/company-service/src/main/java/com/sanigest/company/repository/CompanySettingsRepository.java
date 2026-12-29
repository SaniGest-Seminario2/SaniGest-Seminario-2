package com.sanigest.company.repository;

import com.sanigest.company.dtos.CompanySettingsValues;
import com.sanigest.company.entity.CompanySettings;

import jakarta.persistence.LockModeType;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CompanySettingsRepository extends JpaRepository<CompanySettings, Long> {

    /** {@code FOR UPDATE}: dos guardados simultáneos se serializan y el segundo ve la versión nueva (409). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM CompanySettings s WHERE s.companyId = :companyId")
    Optional<CompanySettings> findByCompanyIdForUpdate(@Param("companyId") Long companyId);

    /** Idioma de los correos de la empresa; el predeterminado si nunca guardó su configuración. */
    default String languageOf(Long companyId) {
        return findById(companyId).map(CompanySettings::getLanguage).orElse(CompanySettingsValues.DEFAULT_LANGUAGE);
    }
}
