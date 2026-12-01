package com.turnoshift.rotation.application;

import com.turnoshift.organization.application.SiteSecurityService;
import com.turnoshift.rotation.domain.PreviewFingerprintCalculator;
import com.turnoshift.rotation.domain.RotationProposal;
import com.turnoshift.rotation.infrastructure.web.dto.PreviewRotationProjectionResponse;
import com.turnoshift.rotation.infrastructure.web.dto.RotationPreservedShiftDto;
import com.turnoshift.rotation.infrastructure.web.dto.RotationProjectedShiftDto;
import com.turnoshift.schedule.domain.DraftStatus;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDomainException;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.ports.DraftNotFoundException;
import com.turnoshift.schedule.domain.ports.ScheduleDraftRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.infrastructure.web.dto.ValidationBlockingErrorResponse;
import com.turnoshift.schedule.infrastructure.web.dto.ValidationWarningResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class PreviewRotationProjectionUseCase {

    private final ScheduleDraftRepository draftRepository;
    private final ScheduleRepository scheduleRepository;
    private final RotationPlanningSupportService supportService;
    private final SiteSecurityService siteSecurityService;

    public PreviewRotationProjectionUseCase(
            ScheduleDraftRepository draftRepository,
            ScheduleRepository scheduleRepository,
            RotationPlanningSupportService supportService,
            SiteSecurityService siteSecurityService
    ) {
        this.draftRepository = Objects.requireNonNull(draftRepository, "draftRepository no puede ser nulo");
        this.scheduleRepository = Objects.requireNonNull(scheduleRepository, "scheduleRepository no puede ser nulo");
        this.supportService = Objects.requireNonNull(supportService, "supportService no puede ser nulo");
        this.siteSecurityService = Objects.requireNonNull(siteSecurityService, "siteSecurityService no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public PreviewRotationProjectionResponse execute(
            UUID organizationId,
            UUID draftIdParam,
            UUID siteIdParam,
            LocalDate weekStartParam,
            UUID userId,
            String role
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(userId, "userId no puede ser nulo");
        Objects.requireNonNull(role, "role no puede ser nulo");

        ScheduleDraft draft;
        Schedule schedule;

        if (draftIdParam != null) {
            draft = draftRepository.findById(organizationId, draftIdParam)
                    .orElseThrow(() -> new DraftNotFoundException("Borrador no encontrado: " + draftIdParam));
            schedule = scheduleRepository.findById(organizationId, draft.scheduleId())
                    .orElseThrow(() -> new ScheduleDomainException("Horario no encontrado para el borrador: " + draft.scheduleId()));
        } else if (siteIdParam != null && weekStartParam != null) {
            schedule = scheduleRepository.findBySiteAndWeek(organizationId, siteIdParam, weekStartParam)
                    .orElseThrow(() -> new DraftNotFoundException("No existe horario para la sede y semana indicadas"));
            draft = draftRepository.findOpenDraftBySchedule(organizationId, schedule.id())
                    .orElseThrow(() -> new DraftNotFoundException("No existe borrador abierto para la semana: " + weekStartParam));
        } else {
            throw new IllegalArgumentException("Debe indicarse draftId o el par (siteId, weekStart).");
        }

        // Autorizar acceso a la sede de planificación
        siteSecurityService.authorizeSitePlanningAccess(organizationId, schedule.siteId(), userId, role);

        boolean isGlobal = "ADMINISTRADOR".equalsIgnoreCase(role);
        Set<UUID> authorizedSiteIds = isGlobal ? Set.of() : siteSecurityService.getSupervisorAuthorizedSiteIds(organizationId, userId);

        RotationProposal proposal = supportService.computeProposal(
                organizationId,
                draft,
                schedule,
                authorizedSiteIds,
                isGlobal
        );

        String fingerprintHex = PreviewFingerprintCalculator.calculateHex(
                organizationId,
                schedule.siteId(),
                schedule.weekStart(),
                draft.lockVersion(),
                proposal.combinedAssignments(),
                proposal.preservedExistingCount(),
                proposal.newlyProjectedCount()
        );

        List<RotationProjectedShiftDto> proposedShifts = proposal.projectedAssignments().stream()
                .map(RotationProjectedShiftDto::from)
                .toList();

        List<RotationPreservedShiftDto> preservedShifts = draft.assignments().stream()
                .map(RotationPreservedShiftDto::from)
                .toList();

        List<ValidationWarningResponse> warnings = proposal.validationResult().warnings().stream()
                .map(ValidationWarningResponse::from)
                .toList();

        List<ValidationBlockingErrorResponse> errors = proposal.validationResult().blockingErrors().stream()
                .map(ValidationBlockingErrorResponse::from)
                .toList();

        return new PreviewRotationProjectionResponse(
                draft.id(),
                schedule.siteId(),
                schedule.weekStart(),
                draft.lockVersion(),
                fingerprintHex,
                proposal.preservedExistingCount(),
                proposal.newlyProjectedCount(),
                proposedShifts,
                preservedShifts,
                warnings,
                errors,
                proposal.validationResult().canPublish()
        );
    }
}
