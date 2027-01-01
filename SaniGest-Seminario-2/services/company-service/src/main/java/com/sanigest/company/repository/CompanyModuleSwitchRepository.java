package com.sanigest.company.repository;

import com.sanigest.company.entity.CompanyModuleSwitch;
import com.sanigest.company.entity.embeddable.CompanyModuleKey;
import com.sanigest.company.enums.type.CompanyModule;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CompanyModuleSwitchRepository extends JpaRepository<CompanyModuleSwitch, CompanyModuleKey> {

    @Query("SELECT s FROM CompanyModuleSwitch s WHERE s.key.companyId = :companyId")
    List<CompanyModuleSwitch> findByCompanyId(@Param("companyId") Long companyId);

    /** What the company switched; a module that is not there has its default. */
    default Map<CompanyModule, Boolean> findChoices(Long companyId) {
        return findByCompanyId(companyId).stream()
            .collect(Collectors.toMap(CompanyModuleSwitch::getModule, CompanyModuleSwitch::isEnabled));
    }
}
