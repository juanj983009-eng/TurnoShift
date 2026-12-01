package com.turnoshift.rotation.application;

import com.turnoshift.organization.application.SiteSecurityService;
import com.turnoshift.rotation.domain.PreviewFingerprintCalculator;
import com.turnoshift.rotation.domain.ProposalFingerprintMismatchException;
import com.turnoshift.rotation.domain.RotationProjectionBlockedException;
import com.turnoshift.rotation.domain.RotationProposal;
import com.turnoshift.schedule.application.GetScheduleDraftUseCase;
import com.turnoshift.schedule.application.ScheduleDraftView;
import com.turnoshift.schedule.domain.DraftStatus;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDomainException;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.ports.DraftNotEditableException;
import com.turnoshift.schedule.domain.ports.DraftNotFoundException;
import com.turnoshift.schedule.domain.ports.DraftOutdatedException;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.ScheduleDraftRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.infrastructure.web.dto.ScheduleDraftDetailResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class ApplyRotationProjectionUseCase {

    private final ScheduleDraftRepository draftRepository;
    private final ScheduleRepository scheduleRepository;
    private final GetScheduleDraftUseCase getScheduleDraftUseCase;
    private final RotationPlanningSupportService supportService;
    private final PlanningOperationalLockPort operationalLockPort;
    private final SiteSecurityService siteSecurityService;

    public ApplyRotationProjectionUseCase(
            ScheduleDraftRepository draftRepository,
            ScheduleRepository scheduleRepository,
            GetScheduleDraftUseCase getScheduleDraftUseCase,
            RotationPlanningSupportService supportService,
            PlanningOperationalLockPort operationalLockPort,
            SiteSecurityService siteSecurityService
    ) {
        this.draftRepository = Objects.requireNonNull(draftRepository, "draftRepository no puede ser nulo");
        this.scheduleRepository = Objects.requireNonNull(scheduleRepository, "scheduleRepository no puede ser nulo");
        this.getScheduleDraftUseCase = Objects.requireNonNull(getScheduleDraftUseCase, "getScheduleDraftUseCase no puede ser nulo");
        this.supportService = Objects.requireNonNull(supportService, "supportService no puede ser nulo");
        this.operationalLockPort = Objects.requireNonNull(operationalLockPort, "operationalLockPort no puede ser nulo");
        this.siteSecurityService = Objects.requireNonNull(siteSecurityService, "siteSecurityService no puede ser nulo");
    }

    @Transactional
    public ScheduleDraftDetailResponse execute(
            UUID organizationId,
            UUID draftIdParam,
            UUID siteIdParam,
            LocalDate weekStartParam,
            long expectedDraftLockVersion,
            String previewFingerprintHex,
            UUID userId,
            String role
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(previewFingerprintHex, "previewFingerprintHex no puede ser nulo");
        Objects.requireNonNull(userId, "userId no puede ser nulo");
        Objects.requireNonNull(role, "role no puede ser nulo");

        // 1. Adquirir candado operativo exclusivo de planificación a nivel de organización
        operationalLockPort.acquirePlanningLock(organizationId);

        // 2. Resolver borrador y horario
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

        // 3. Autorizar acceso a la sede
        siteSecurityService.authorizeSitePlanningAccess(organizationId, schedule.siteId(), userId, role);

        // 4. Validar estado y versión del borrador
        if (draft.status() != DraftStatus.BORRADOR) {
            throw new DraftNotEditableException("Solo se pueden aplicar proyecciones rotativas a borradores en estado BORRADOR.");
        }

        if (draft.lockVersion() != expectedDraftLockVersion) {
            throw new DraftOutdatedException(
                    "El borrador ha sido modificado por otro proceso (versión esperada: " +
                    expectedDraftLockVersion + ", versión actual: " + draft.lockVersion() + ")."
            );
        }

        boolean isGlobal = "ADMINISTRADOR".equalsIgnoreCase(role);
        Set<UUID> authorizedSiteIds = isGlobal ? Set.of() : siteSecurityService.getSupervisorAuthorizedSiteIds(organizationId, userId);

        // 5. Re-cálculo determinista en caliente de la propuesta
        RotationProposal currentProposal = supportService.computeProposal(
                organizationId,
                draft,
                schedule,
                authorizedSiteIds,
                isGlobal
        );

        // 6. Validar correspondencia exacta con la huella de previsualización
        String currentFingerprintHex = PreviewFingerprintCalculator.calculateHex(
                organizationId,
                schedule.siteId(),
                schedule.weekStart(),
                draft.lockVersion(),
                currentProposal.combinedAssignments(),
                currentProposal.preservedExistingCount(),
                currentProposal.newlyProjectedCount()
        );

        if (!currentFingerprintHex.equalsIgnoreCase(previewFingerprintHex.trim())) {
            throw new ProposalFingerprintMismatchException(
                    "La propuesta de proyección rotativa ha cambiado o quedó obsoleta respecto a la previsualización.",
                    previewFingerprintHex,
                    currentFingerprintHex
            );
        }

        // 6.1 Comprobar resultado recalculado bajo el candado: rechazar si hay errores bloqueantes
        if (!currentProposal.validationResult().canPublish() || !currentProposal.validationResult().blockingErrors().isEmpty()) {
            throw new RotationProjectionBlockedException(
                    "La proyección de rotación está bloqueada por errores operativos de validación.",
                    currentProposal.validationResult().blockingErrors()
            );
        }

        // 7. Aplicar PRESERVE_EXISTING: insertar nuevas asignaciones con origin = 'ROTATION'
        draftRepository.insertRotationAssignments(
                organizationId,
                draft.id(),
                currentProposal.projectedAssignments(),
                expectedDraftLockVersion
        );

        // 8. Cargar y retornar borrador actualizado
        ScheduleDraftView updatedView = getScheduleDraftUseCase.execute(organizationId, draft.id());
        return ScheduleDraftDetailResponse.from(updatedView);
    }
}
