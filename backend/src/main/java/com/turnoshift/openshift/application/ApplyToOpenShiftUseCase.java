package com.turnoshift.openshift.application;

import com.turnoshift.certification.domain.CertificationValidityCalculator;
import com.turnoshift.notification.application.SupervisorReviewNotificationService;
import com.turnoshift.notification.domain.NotificationType;
import com.turnoshift.openshift.domain.OpenShift;
import com.turnoshift.openshift.domain.OpenShiftClaim;
import com.turnoshift.openshift.domain.OpenShiftClaimConflictException;
import com.turnoshift.openshift.domain.OpenShiftNotFoundException;
import com.turnoshift.openshift.domain.OpenShiftStatus;
import com.turnoshift.openshift.domain.OpenShiftValidationException;
import com.turnoshift.openshift.domain.ports.OpenShiftClaimRepository;
import com.turnoshift.openshift.domain.ports.OpenShiftRepository;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.ports.EmployeeLinkRequiredException;
import com.turnoshift.schedule.domain.ports.PlanningContextSnapshotPort;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.validation.EmployeeCertificationSnapshot;
import com.turnoshift.team.domain.Employee;
import com.turnoshift.team.domain.EmployeeRepository;
import com.turnoshift.team.domain.Position;
import com.turnoshift.team.domain.PositionRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class ApplyToOpenShiftUseCase {

    private final OpenShiftRepository openShiftRepository;
    private final OpenShiftClaimRepository openShiftClaimRepository;
    private final EmployeeRepository employeeRepository;
    private final PositionRepository positionRepository;
    private final PlanningOperationalLockPort operationalLockPort;
    private final Clock clock;
    private final SupervisorReviewNotificationService notificationService;
    private final PlanningContextSnapshotPort snapshotPort;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;

    @Autowired
    public ApplyToOpenShiftUseCase(
            OpenShiftRepository openShiftRepository,
            OpenShiftClaimRepository openShiftClaimRepository,
            EmployeeRepository employeeRepository,
            PositionRepository positionRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock,
            SupervisorReviewNotificationService notificationService,
            PlanningContextSnapshotPort snapshotPort,
            OrganizationConfigurationRepository organizationConfigurationRepository
    ) {
        this.openShiftRepository = Objects.requireNonNull(openShiftRepository, "openShiftRepository no puede ser nulo");
        this.openShiftClaimRepository = Objects.requireNonNull(openShiftClaimRepository, "openShiftClaimRepository no puede ser nulo");
        this.employeeRepository = Objects.requireNonNull(employeeRepository, "employeeRepository no puede ser nulo");
        this.positionRepository = Objects.requireNonNull(positionRepository, "positionRepository no puede ser nulo");
        this.operationalLockPort = Objects.requireNonNull(operationalLockPort, "operationalLockPort no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
        this.notificationService = notificationService;
        this.snapshotPort = snapshotPort;
        this.organizationConfigurationRepository = organizationConfigurationRepository;
    }

    public ApplyToOpenShiftUseCase(
            OpenShiftRepository openShiftRepository,
            OpenShiftClaimRepository openShiftClaimRepository,
            EmployeeRepository employeeRepository,
            PositionRepository positionRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock,
            SupervisorReviewNotificationService notificationService
    ) {
        this(openShiftRepository, openShiftClaimRepository, employeeRepository, positionRepository, operationalLockPort, clock, notificationService, null, null);
    }

    public ApplyToOpenShiftUseCase(
            OpenShiftRepository openShiftRepository,
            OpenShiftClaimRepository openShiftClaimRepository,
            EmployeeRepository employeeRepository,
            PositionRepository positionRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock
    ) {
        this(openShiftRepository, openShiftClaimRepository, employeeRepository, positionRepository, operationalLockPort, clock, null, null, null);
    }

    @Transactional
    public OpenShiftClaimView execute(
            UUID organizationId,
            UUID userId,
            String userRole,
            UUID employeeId,
            UUID openShiftId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(openShiftId, "openShiftId no puede ser nulo");

        // 0. Candado operativo exclusivo por organización
        operationalLockPort.acquirePlanningLock(organizationId);

        // 1. Autorización de rol
        if (!"COLABORADOR".equalsIgnoreCase(userRole)) {
            throw new AccessDeniedException("Solo los colaboradores pueden postularse a ofertas de turnos abiertos.");
        }

        // 2. Validación de empleado activo vinculado y puesto principal activo
        if (employeeId == null) {
            throw new EmployeeLinkRequiredException("Se requiere un colaborador vinculado a la cuenta para postularse a turnos abiertos.");
        }
        Employee employee = employeeRepository.findById(organizationId, employeeId)
                .orElseThrow(() -> new OpenShiftValidationException("El colaborador no tiene un empleado activo vinculado a su cuenta."));
        if (!employee.isActive()) {
            throw new OpenShiftValidationException("El colaborador no tiene un empleado activo vinculado a su cuenta.");
        }

        Position position = positionRepository.findById(organizationId, employee.positionId())
                .orElseThrow(() -> new OpenShiftValidationException("El puesto principal del colaborador no existe o está inactivo."));
        if (!position.isActive()) {
            throw new OpenShiftValidationException("El puesto principal del colaborador se encuentra inactivo.");
        }

        // 3. Consulta y validación del turno abierto
        OpenShift shift = openShiftRepository.findById(organizationId, openShiftId)
                .orElseThrow(() -> new OpenShiftNotFoundException(openShiftId));

        if (!shift.organizationId().equals(organizationId)) {
            throw new OpenShiftNotFoundException(openShiftId);
        }

        if (shift.status() != OpenShiftStatus.DISPONIBLE) {
            throw new OpenShiftClaimConflictException("El turno abierto no se encuentra disponible para postulación (estado actual: " + shift.status() + ").");
        }

        Instant now = Instant.now(clock);
        if (!shift.startsAt().isAfter(now)) {
            throw new OpenShiftValidationException("No se aceptan postulaciones desde el inicio del turno inclusive (inicio: " + shift.startsAt() + ", hora actual: " + now + ").");
        }

        // 4. Correspondencia estricta con el puesto principal del colaborador
        if (!shift.positionId().equals(employee.positionId())) {
            throw new OpenShiftValidationException("El puesto del turno abierto no coincide con el puesto principal del colaborador.");
        }

        // 4.1. Verificación de certificaciones obligatorias del puesto (Bloque 2 - Entrega 2.4)
        if (snapshotPort != null && organizationConfigurationRepository != null) {
            Map<UUID, Set<UUID>> reqMap = snapshotPort.findPositionRequiredCertifications(organizationId, Set.of(shift.positionId()));
            Set<UUID> requiredCertIds = reqMap.getOrDefault(shift.positionId(), Set.of());
            if (!requiredCertIds.isEmpty()) {
                OrganizationView org = organizationConfigurationRepository.findOrganizationById(organizationId)
                        .orElseThrow(() -> new OpenShiftValidationException("Organización no encontrada: " + organizationId));
                ZoneId zoneId = ZoneId.of(org.timezoneId());

                Map<UUID, List<EmployeeCertificationSnapshot>> certMap =
                        snapshotPort.findEmployeeCertificationSnapshots(organizationId, Set.of(employeeId), zoneId);
                List<EmployeeCertificationSnapshot> empSnapshots = certMap.getOrDefault(employeeId, List.of());

                for (UUID reqCertId : requiredCertIds) {
                    List<EmployeeCertificationSnapshot> matching = empSnapshots.stream()
                            .filter(s -> s.certificationId().equals(reqCertId) && s.isActive())
                            .toList();
                    if (matching.isEmpty()) {
                        throw new OpenShiftValidationException("El colaborador no cuenta con las certificaciones obligatorias vigentes para cubrir el turno vacante.");
                    }
                    List<CertificationValidityCalculator.UtcInterval> intervals = matching.stream()
                            .map(s -> new CertificationValidityCalculator.UtcInterval(s.validFromUtc(), s.validUntilUtcExclusive()))
                            .sorted(Comparator.comparing(CertificationValidityCalculator.UtcInterval::start))
                            .toList();
                    List<CertificationValidityCalculator.UtcInterval> merged = CertificationValidityCalculator.mergeIntervals(intervals);
                    boolean covered = false;
                    for (CertificationValidityCalculator.UtcInterval interval : merged) {
                        if (interval.containsInterval(shift.startsAt(), shift.endsAt())) {
                            covered = true;
                            break;
                        }
                    }
                    if (!covered) {
                        throw new OpenShiftValidationException("El colaborador no cuenta con las certificaciones obligatorias vigentes para cubrir el turno vacante.");
                    }
                }
            }
        }

        // 5. Historial previo de postulaciones para este turno:
        //    a) Si el supervisor ya rechazó una postulación previa: definitivo, no puede volver a postularse
        if (openShiftClaimRepository.hasRejectedClaim(organizationId, employeeId, openShiftId)) {
            throw new OpenShiftValidationException("El supervisor ha rechazado una postulación previa para este turno. No es posible volver a postularse.");
        }

        //    b) No puede tener dos postulaciones pendientes concurrentes
        if (openShiftClaimRepository.findPendingByEmployeeAndShift(organizationId, employeeId, openShiftId).isPresent()) {
            throw new OpenShiftClaimConflictException("Ya existe una postulación pendiente para este turno.");
        }

        // 6. Registro de la nueva postulación en estado PENDIENTE
        OpenShiftClaim claim = OpenShiftClaim.create(organizationId, openShiftId, employeeId, now);
        try {
            openShiftClaimRepository.insert(claim);
        } catch (DataIntegrityViolationException e) {
            throw new OpenShiftClaimConflictException("Ya existe una postulación pendiente para este turno.");
        }

        if (notificationService != null) {
            notificationService.notifyReviewers(
                    organizationId,
                    NotificationType.POSTULACION_TURNO_ABIERTO_CREADA,
                    claim.id(),
                    "Nueva postulación a turno abierto",
                    "Un colaborador se ha postulado a una oferta de turno abierto disponible para revisión.",
                    Set.of(),
                    shift.scheduleId(),
                    null,
                    null,
                    null,
                    now
            );
        }

        return openShiftClaimRepository.findViewById(organizationId, claim.id())
                .orElseThrow(() -> new IllegalStateException("Error al recuperar la postulación recién creada"));
    }
}
