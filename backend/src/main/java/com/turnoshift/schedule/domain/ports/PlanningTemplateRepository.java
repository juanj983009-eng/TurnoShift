package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.template.PlanningTemplate;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Puerto de persistencia para plantillas de planificación semanal.
 */
public interface PlanningTemplateRepository {

    PlanningTemplate createTemplate(PlanningTemplate template);

    Optional<PlanningTemplate> findById(UUID organizationId, UUID templateId);

    List<PlanningTemplate> findAllBySite(UUID organizationId, UUID siteId);

    Optional<PlanningTemplate> findByName(UUID organizationId, UUID siteId, String name);

    boolean deleteTemplate(UUID organizationId, UUID templateId);
}
