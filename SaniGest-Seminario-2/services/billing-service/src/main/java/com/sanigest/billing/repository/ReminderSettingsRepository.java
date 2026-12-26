package com.sanigest.billing.repository;

import com.sanigest.billing.entity.ReminderSettings;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReminderSettingsRepository extends JpaRepository<ReminderSettings, Long> {

    /** Empresas con recordatorios automáticos que aún no se procesaron ese día. */
    @Query("SELECT s.companyId FROM ReminderSettings s WHERE s.days <> '' AND s.checkedOn < :today ORDER BY s.companyId")
    List<Long> findPending(@Param("today") LocalDate today);
}
