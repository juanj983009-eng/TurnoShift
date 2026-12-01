package com.turnoshift.schedule.application.template;

import com.turnoshift.schedule.domain.ports.PlanningTemplateRepository;
import com.turnoshift.schedule.domain.ports.TemplateNotFoundException;
import com.turnoshift.schedule.domain.template.PlanningTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class GetPlanningTemplatesUseCase {

    private final PlanningTemplateRepository templateRepository;

    public GetPlanningTemplatesUseCase(PlanningTemplateRepository templateRepository) {
        this.templateRepository = Objects.requireNonNull(templateRepository, "templateRepository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public List<PlanningTemplate> listBySite(UUID organizationId, UUID siteId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        return templateRepository.findAllBySite(organizationId, siteId);
    }

    @Transactional(readOnly = true)
    public PlanningTemplate getById(UUID organizationId, UUID templateId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(templateId, "templateId no puede ser nulo");
        return templateRepository.findById(organizationId, templateId)
                .orElseThrow(() -> new TemplateNotFoundException("Plantilla no encontrada: " + templateId));
    }

    @Transactional
    public boolean deleteTemplate(UUID organizationId, UUID templateId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(templateId, "templateId no puede ser nulo");
        return templateRepository.deleteTemplate(organizationId, templateId);
    }
}
