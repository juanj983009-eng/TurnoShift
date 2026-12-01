package com.turnoshift.schedule.application;

import com.turnoshift.notification.application.SchedulePublicationNotificationService;
import com.turnoshift.notification.domain.NotificationType;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.Assignment;
import com.turnoshift.schedule.domain.AssignmentRevision;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.DraftStatus;
import com.turnoshift.schedule.domain.PlanningChangeSet;
import com.turnoshift.schedule.domain.PlanningChangeType;
import com.turnoshift.schedule.domain.PlanningWarningAcknowledgement;
import com.turnoshift.schedule.domain.PublicationOrigin;
import com.turnoshift.schedule.domain.PublishedAssignmentRef;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleConcurrentModificationException;
import com.turnoshift.schedule.domain.ScheduleDomainException;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.SchedulePublication;
import com.turnoshift.schedule.domain.ports.DraftNotFoundException;
import com.turnoshift.schedule.domain.ports.DraftNotEditableException;
import com.turnoshift.schedule.domain.ports.DraftOutdatedException;
import com.turnoshift.schedule.domain.ports.EmptyScheduleConfirmationRequiredException;
import com.turnoshift.schedule.domain.ports.PlanningContextSnapshotPort;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.PolicyNotConfiguredException;
import com.turnoshift.schedule.domain.ports.PublicationBlockedByErrorsException;
import com.turnoshift.schedule.domain.ports.ScheduleDraftRepository;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.domain.ports.UnacknowledgedWarningsException;
import com.turnoshift.schedule.domain.ports.ValidationFingerprintMismatchException;
import com.turnoshift.schedule.domain.validation.BasePublicationSnapshot;
import com.turnoshift.schedule.domain.validation.EmployeeCertificationSnapshot;
import com.turnoshift.schedule.domain.validation.EmployeeSnapshot;
import com.turnoshift.schedule.domain.validation.FrontierShiftsSnapshot;
import com.turnoshift.schedule.domain.validation.PolicyVersionSnapshot;
import com.turnoshift.schedule.domain.validation.PositionSnapshot;
import com.turnoshift.schedule.domain.validation.ScheduleValidationEngine;
import com.turnoshift.schedule.domain.validation.ScheduleValidationResult;
import com.turnoshift.schedule.domain.validation.UnavailabilitySnapshot;
import com.turnoshift.schedule.domain.validation.ValidationContext;
import com.turnoshift.schedule.domain.validation.ValidationWarning;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Caso de uso principal de publicación atómica de cuadrante semanal.
 * Adquiere el candado operativo exclusivo de organización (sp_getapplock),
 * verifica versiones optimistas, evalúa en caliente todas las reglas de negocio,
 * exige confirmaciones de horario vacío y advertencias, y persiste atómicamente la publicación.
 */
@Service
public class PublishScheduleDraftUseCase {

    private final PlanningOperationalLockPort operationalLockPort;
    private final ScheduleDraftRepository draftRepository;
    private final ScheduleRepository scheduleRepository;
    private final SchedulePublicationRepository publicationRepository;
    private final PlanningContextSnapshotPort snapshotPort;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final Clock clock;
    private final SchedulePublicationNotificationService notificationService;

    @org.springframework.beans.factory.annotation.Autowired
    public PublishScheduleDraftUseCase(
            PlanningOperationalLockPort operationalLockPort,
            ScheduleDraftRepository draftRepository,
            ScheduleRepository scheduleRepository,
            SchedulePublicationRepository publicationRepository,
            PlanningContextSnapshotPort snapshotPort,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            Clock clock,
            SchedulePublicationNotificationService notificationService
    ) {
        this.operationalLockPort = Objects.requireNonNull(operationalLockPort, "operationalLockPort no puede ser nulo");
        this.draftRepository = Objects.requireNonNull(draftRepository, "draftRepository no puede ser nulo");
        this.scheduleRepository = Objects.requireNonNull(scheduleRepository, "scheduleRepository no puede ser nulo");
        this.publicationRepository = Objects.requireNonNull(publicationRepository, "publicationRepository no puede ser nulo");
        this.snapshotPort = Objects.requireNonNull(snapshotPort, "snapshotPort no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
        this.notificationService = notificationService;
    }

    public PublishScheduleDraftUseCase(
            PlanningOperationalLockPort operationalLockPort,
            ScheduleDraftRepository draftRepository,
            ScheduleRepository scheduleRepository,
            SchedulePublicationRepository publicationRepository,
            PlanningContextSnapshotPort snapshotPort,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            Clock clock
    ) {
        this(operationalLockPort, draftRepository, scheduleRepository, publicationRepository, snapshotPort, organizationConfigurationRepository, clock, null);
    }

    @Transactional
    public SchedulePublication execute(PublishScheduleCommand command) {
        Objects.requireNonNull(command, "command no puede ser nulo");

        // 1. Candado operativo exclusivo de organización (Lock 2: sp_getapplock)
        operationalLockPort.acquirePlanningLock(command.organizationId());

        // 2. Comprobación de estado y versión optimista del borrador
        ScheduleDraft draft = draftRepository.findById(command.organizationId(), command.draftId())
                .orElseThrow(() -> new DraftNotFoundException("Borrador no encontrado: " + command.draftId()));

        if (!draft.isEditable()) {
            throw new DraftNotEditableException("El borrador no está en estado editable: " + draft.status());
        }

        if (draft.lockVersion() != command.expectedDraftLockVersion()) {
            throw new ScheduleConcurrentModificationException(
                    "La versión del borrador (" + draft.lockVersion() + ") no coincide con la versión esperada (" + command.expectedDraftLockVersion() + ")"
            );
        }

        // 3. Comprobación de obsolescencia de borrador (RN-030)
        Schedule schedule = scheduleRepository.findById(command.organizationId(), draft.scheduleId())
                .orElseThrow(() -> new ScheduleDomainException("Horario asociado no encontrado: " + draft.scheduleId()));

        if (!Objects.equals(draft.basePublicationId(), schedule.currentPublicationId())) {
            throw new DraftOutdatedException("El borrador quedó obsoleto porque se publicó una nueva versión del cuadrante (RN-030)");
        }

        // 4. Recarga fresca de instantáneas operativas bajo el candado
        PolicyVersionSnapshot policy = snapshotPort.findActivePolicySnapshot(command.organizationId())
                .orElseThrow(() -> new PolicyNotConfiguredException("No hay una política operativa activa configurada para la organización"));

        Set<UUID> employeeIds = draft.assignments().stream()
                .map(DraftAssignment::employeeId)
                .collect(Collectors.toSet());
        Set<UUID> positionIds = draft.assignments().stream()
                .map(DraftAssignment::positionId)
                .collect(Collectors.toSet());

        Map<UUID, EmployeeSnapshot> employees = snapshotPort.findEmployeeSnapshots(command.organizationId(), employeeIds);
        Map<UUID, PositionSnapshot> positions = snapshotPort.findPositionSnapshots(command.organizationId(), positionIds);

        OrganizationView org = organizationConfigurationRepository.findOrganizationById(command.organizationId())
                .orElseThrow(() -> new ScheduleDomainException("Organización no encontrada: " + command.organizationId()));
        ZoneId zoneId = ZoneId.of(org.timezoneId());

        Instant windowStart = schedule.weekStart().atStartOfDay(zoneId).toInstant();
        Instant windowEnd = schedule.weekStart().plusDays(7).atStartOfDay(zoneId).toInstant();
        List<UnavailabilitySnapshot> unavailabilities = snapshotPort.findActiveUnavailabilities(command.organizationId(), employeeIds, windowStart, windowEnd);

        FrontierShiftsSnapshot frontiers = snapshotPort.findFrontierShifts(
                command.organizationId(),
                schedule.siteId(),
                schedule.weekStart(),
                zoneId,
                policy.minimumRestMinutes()
        );

        BasePublicationSnapshot basePublication = draft.basePublicationId() != null
                ? snapshotPort.findBasePublicationSnapshot(command.organizationId(), draft.basePublicationId()).orElse(null)
                : null;

        int restMinutes = policy.minimumRestMinutes();
        Instant crossSiteWindowStart = windowStart.minus(Duration.ofMinutes(restMinutes + 1440L));
        Instant crossSiteWindowEnd = windowEnd.plus(Duration.ofMinutes(restMinutes + 1440L));

        List<PublishedShiftRecord> externalCommitments = snapshotPort.findCrossSiteCommitments(
                command.organizationId(),
                schedule.siteId(),
                schedule.id(),
                employeeIds,
                crossSiteWindowStart,
                crossSiteWindowEnd
        );

        Map<UUID, Set<UUID>> positionRequiredCertifications = snapshotPort.findPositionRequiredCertifications(command.organizationId(), positionIds);
        Map<UUID, List<EmployeeCertificationSnapshot>> employeeCertifications = snapshotPort.findEmployeeCertificationSnapshots(command.organizationId(), employeeIds, zoneId);
        Set<UUID> allCertIds = positionRequiredCertifications.values().stream().flatMap(Set::stream).collect(Collectors.toSet());
        Map<UUID, String> certificationCodes = snapshotPort.findCertificationCodes(command.organizationId(), allCertIds);

        Instant now = clock.instant();
        ValidationContext ctx = new ValidationContext(
                command.organizationId(),
                schedule.siteId(),
                schedule.id(),
                schedule.weekStart(),
                zoneId,
                policy,
                basePublication,
                employees,
                positions,
                unavailabilities,
                frontiers,
                now,
                draft.lockVersion(),
                externalCommitments,
                command.actorAuthorizedSiteIds(),
                command.actorHasGlobalAccess(),
                positionRequiredCertifications,
                employeeCertifications,
                certificationCodes
        );

        // 5. Revalidación determinista en caliente
        ScheduleValidationResult result = ScheduleValidationEngine.validate(ctx, draft.assignments());

        // 6. Verificaciones de aptitud
        // A. Cero errores bloqueantes
        if (!result.canPublish()) {
            throw new PublicationBlockedByErrorsException(
                    "La publicación está bloqueada por errores operativos de validación",
                    result.blockingErrors()
            );
        }

        // B. Coincidencia exacta de huella global
        if (!result.validationFingerprintHex().equalsIgnoreCase(command.validationFingerprint())) {
            throw new ValidationFingerprintMismatchException(
                    "La huella de validación recalculada en caliente difiere de la huella esperada por el cliente",
                    command.validationFingerprint(),
                    result.validationFingerprintHex()
            );
        }

        // C. Confirmación de cuadrante vacío (DEC-03)
        if (result.emptySchedule()) {
            if (!command.confirmEmptySchedule() || command.reason() == null || command.reason().isBlank()) {
                throw new EmptyScheduleConfirmationRequiredException(
                        "Se requiere confirmación y motivo explícito para publicar un horario sin turnos (DEC-03)"
                );
            }
        }

        // D. Reconocimiento exhaustivo de advertencias (DEC-04)
        if (!result.warnings().isEmpty()) {
            Set<String> ackFingerprints = command.acknowledgedWarningFingerprints();
            List<ValidationWarning> unacknowledged = result.warnings().stream()
                    .filter(w -> !ackFingerprints.contains(w.warningFingerprintHex().toLowerCase())
                            && !ackFingerprints.contains(w.warningFingerprintHex().toUpperCase()))
                    .toList();
            if (!unacknowledged.isEmpty()) {
                throw new UnacknowledgedWarningsException(
                        "Existen advertencias operativas no reconocidas que requieren confirmación explícita (DEC-04)",
                        unacknowledged
                );
            }
            if (command.reason() == null || command.reason().isBlank()) {
                throw new UnacknowledgedWarningsException(
                        "Se requiere un motivo obligatorio para publicar con advertencias reconocidas (DEC-04)",
                        result.warnings()
                );
            }
        }

        // 7. Preparación y persistencia atómica
        int pubNumber = publicationRepository.findNextPublicationNumber(command.organizationId(), schedule.id());
        UUID publicationId = UUID.randomUUID();
        UUID changeSetId = UUID.randomUUID();
        PublicationOrigin origin = (pubNumber == 1) ? PublicationOrigin.INICIAL : PublicationOrigin.REVISION;
        PlanningChangeType changeType = (pubNumber == 1) ? PlanningChangeType.PUBLICACION_BORRADOR : PlanningChangeType.REVISION_PUBLICACION;

        PlanningChangeSet changeSet = new PlanningChangeSet(
                changeSetId,
                command.organizationId(),
                schedule.id(),
                changeType,
                command.actorUserId(),
                policy.policyVersionId(),
                draft.id(),
                command.reason(),
                result.emptySchedule(),
                result.validationFingerprint(),
                1,
                command.correlationId() != null ? command.correlationId() : UUID.randomUUID(),
                now
        );

        List<PlanningWarningAcknowledgement> acknowledgements = new ArrayList<>();
        for (ValidationWarning w : result.warnings()) {
            acknowledgements.add(new PlanningWarningAcknowledgement(
                    UUID.randomUUID(),
                    command.organizationId(),
                    changeSetId,
                    w.employeeId(),
                    w.code().name(),
                    schedule.weekStart(),
                    schedule.weekStart().plusDays(7),
                    zoneId,
                    w.plannedMinutes(),
                    w.thresholdMinutes(),
                    w.warningFingerprint(),
                    1,
                    null,
                    now
            ));
        }

        List<Assignment> newAssignments = new ArrayList<>();
        List<AssignmentRevision> newRevisions = new ArrayList<>();
        List<PublishedAssignmentRef> pubRefs = new ArrayList<>();

        Map<UUID, PublishedShiftRecord> baseShiftsByAssignId = (basePublication == null)
                ? Map.of()
                : basePublication.publishedShifts().stream()
                        .collect(Collectors.toMap(PublishedShiftRecord::assignmentId, s -> s));

        for (DraftAssignment da : draft.assignments()) {
            EmployeeSnapshot emp = employees.get(da.employeeId());
            PositionSnapshot pos = positions.get(da.positionId());
            String empName = emp != null ? emp.displayName() : "Empleado " + da.employeeId();
            String posName = pos != null ? pos.name() : "Puesto " + da.positionId();

            if (da.assignmentId() == null) {
                UUID assignId = UUID.randomUUID();
                UUID revId = UUID.randomUUID();
                newAssignments.add(new Assignment(assignId, command.organizationId(), schedule.id(), now));
                newRevisions.add(new AssignmentRevision(
                        revId,
                        command.organizationId(),
                        schedule.id(),
                        assignId,
                        1,
                        da.employeeId(),
                        da.positionId(),
                        da.interval(),
                        empName,
                        posName,
                        command.actorUserId(),
                        now,
                        da.plannedBreaks()
                ));
                pubRefs.add(new PublishedAssignmentRef(assignId, revId));
            } else {
                PublishedShiftRecord baseShift = baseShiftsByAssignId.get(da.assignmentId());
                boolean unchanged = baseShift != null
                        && baseShift.employeeId().equals(da.employeeId())
                        && baseShift.positionId().equals(da.positionId())
                        && baseShift.interval().equals(da.interval())
                        && arePlannedBreaksIdentical(baseShift.plannedBreaks(), da.plannedBreaks());

                if (unchanged) {
                    pubRefs.add(new PublishedAssignmentRef(da.assignmentId(), da.baseRevisionId()));
                } else {
                    int nextRev = publicationRepository.findNextAssignmentRevisionNumber(
                            command.organizationId(),
                            schedule.id(),
                            da.assignmentId()
                    );
                    UUID revId = UUID.randomUUID();
                    newRevisions.add(new AssignmentRevision(
                            revId,
                            command.organizationId(),
                            schedule.id(),
                            da.assignmentId(),
                            nextRev,
                            da.employeeId(),
                            da.positionId(),
                            da.interval(),
                            empName,
                            posName,
                            command.actorUserId(),
                            now,
                            da.plannedBreaks()
                    ));
                    pubRefs.add(new PublishedAssignmentRef(da.assignmentId(), revId));
                }
            }
        }

        SchedulePublication publication = new SchedulePublication(
                publicationId,
                command.organizationId(),
                schedule.id(),
                pubNumber,
                schedule.currentPublicationId(),
                policy.policyVersionId(),
                zoneId,
                origin,
                changeSetId,
                now,
                pubRefs
        );

        SchedulePublication createdPub = publicationRepository.createPublicationAtomic(
                publication,
                changeSet,
                acknowledgements,
                newAssignments,
                newRevisions,
                pubRefs,
                draft.lockVersion(),
                schedule.lockVersion()
        );

        if (notificationService != null) {
            java.util.Set<UUID> recipientEmployeeIds = new java.util.HashSet<>();
            if (pubNumber == 1) {
                for (DraftAssignment da : draft.assignments()) {
                    if (da.employeeId() != null) {
                        recipientEmployeeIds.add(da.employeeId());
                    }
                }
            } else {
                for (DraftAssignment da : draft.assignments()) {
                    if (da.assignmentId() == null) {
                        if (da.employeeId() != null) {
                            recipientEmployeeIds.add(da.employeeId());
                        }
                    } else {
                        PublishedShiftRecord baseShift = baseShiftsByAssignId.get(da.assignmentId());
                        boolean unchanged = baseShift != null
                                && baseShift.employeeId().equals(da.employeeId())
                                && baseShift.positionId().equals(da.positionId())
                                && baseShift.interval().equals(da.interval());
                        if (!unchanged) {
                            if (da.employeeId() != null) {
                                recipientEmployeeIds.add(da.employeeId());
                            }
                            if (baseShift != null && baseShift.employeeId() != null) {
                                recipientEmployeeIds.add(baseShift.employeeId());
                            }
                        }
                    }
                }
                if (basePublication != null) {
                    Set<UUID> currentAssignmentIds = draft.assignments().stream()
                            .map(DraftAssignment::assignmentId)
                            .filter(Objects::nonNull)
                            .collect(Collectors.toSet());
                    for (PublishedShiftRecord baseShift : basePublication.publishedShifts()) {
                        if (!currentAssignmentIds.contains(baseShift.assignmentId())) {
                            if (baseShift.employeeId() != null) {
                                recipientEmployeeIds.add(baseShift.employeeId());
                            }
                        }
                    }
                }
            }

            if (!recipientEmployeeIds.isEmpty()) {
                NotificationType type = (pubNumber == 1)
                        ? NotificationType.HORARIO_PUBLICADO
                        : NotificationType.HORARIO_MODIFICADO;
                String title = (pubNumber == 1)
                        ? "Nuevo horario publicado"
                        : "Modificación de horario (v" + pubNumber + ")";
                String message = (pubNumber == 1)
                        ? "Se ha publicado el horario para la semana del " + schedule.weekStart() + "."
                        : "Se han actualizado turnos en tu horario para la semana del " + schedule.weekStart() + ".";

                notificationService.notifyPublication(
                        command.organizationId(),
                        schedule.id(),
                        schedule.weekStart(),
                        createdPub.id(),
                        pubNumber,
                        type,
                        title,
                        message,
                        recipientEmployeeIds,
                        now
                );
            }
        }

        return createdPub;
    }

    private static boolean arePlannedBreaksIdentical(
            List<com.turnoshift.schedule.domain.PlannedBreak> list1,
            List<com.turnoshift.schedule.domain.PlannedBreak> list2
    ) {
        if (list1 == null && list2 == null) return true;
        List<com.turnoshift.schedule.domain.PlannedBreak> l1 = (list1 != null) ? list1 : List.of();
        List<com.turnoshift.schedule.domain.PlannedBreak> l2 = (list2 != null) ? list2 : List.of();
        if (l1.size() != l2.size()) return false;
        List<com.turnoshift.schedule.domain.PlannedBreak> sorted1 = new ArrayList<>(l1);
        sorted1.sort(java.util.Comparator.comparing(com.turnoshift.schedule.domain.PlannedBreak::breakStart)
                .thenComparing(com.turnoshift.schedule.domain.PlannedBreak::breakEnd));
        List<com.turnoshift.schedule.domain.PlannedBreak> sorted2 = new ArrayList<>(l2);
        sorted2.sort(java.util.Comparator.comparing(com.turnoshift.schedule.domain.PlannedBreak::breakStart)
                .thenComparing(com.turnoshift.schedule.domain.PlannedBreak::breakEnd));
        for (int i = 0; i < sorted1.size(); i++) {
            com.turnoshift.schedule.domain.PlannedBreak b1 = sorted1.get(i);
            com.turnoshift.schedule.domain.PlannedBreak b2 = sorted2.get(i);
            if (!b1.breakType().equals(b2.breakType())
                    || !b1.breakStart().equals(b2.breakStart())
                    || !b1.breakEnd().equals(b2.breakEnd())
                    || b1.isComputable() != b2.isComputable()
                    || b1.reducesCoverage() != b2.reducesCoverage()) {
                return false;
            }
        }
        return true;
    }
}
