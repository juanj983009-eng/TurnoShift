package com.turnoshift.shiftdrop.application;

import com.turnoshift.certification.domain.CertificationValidityCalculator;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.ports.PlanningContextSnapshotPort;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.validation.EmployeeCertificationSnapshot;
import com.turnoshift.schedule.domain.validation.EmployeeSnapshot;
import com.turnoshift.schedule.domain.validation.PolicyVersionSnapshot;
import com.turnoshift.schedule.domain.validation.UnavailabilitySnapshot;
import com.turnoshift.shiftdrop.domain.ShiftDropClaim;
import com.turnoshift.shiftdrop.domain.ShiftDropClaimConflictException;
import com.turnoshift.shiftdrop.domain.ShiftDropExpiredException;
import com.turnoshift.shiftdrop.domain.ShiftDropIneligibleException;
import com.turnoshift.shiftdrop.domain.ShiftDropNotFoundException;
import com.turnoshift.shiftdrop.domain.ShiftDropRequest;
import com.turnoshift.shiftdrop.domain.ShiftDropSelfClaimException;
import com.turnoshift.shiftdrop.domain.ShiftDropStatus;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropClaimRepository;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropRequestRepository;
import com.turnoshift.team.domain.Employee;
import com.turnoshift.team.domain.EmployeeRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Caso de uso: Postulación voluntaria de un colaborador a una cesión en bolsa de cobertura (Barrera 1).
 * Conforme a Documento 41 (§2.3, §3.2, §5.3, §5.4).
 */
@Service
public class ApplyToShiftDropUseCase {

    private final ShiftDropRequestRepository shiftDropRequestRepository;
    private final ShiftDropClaimRepository shiftDropClaimRepository;
    private final EmployeeRepository employeeRepository;
    private final PlanningContextSnapshotPort snapshotPort;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final PlanningOperationalLockPort operationalLockPort;
    private final Clock clock;
    private final SchedulePublicationRepository publicationRepository;

    @Autowired
    public ApplyToShiftDropUseCase(
            ShiftDropRequestRepository shiftDropRequestRepository,
            ShiftDropClaimRepository shiftDropClaimRepository,
            EmployeeRepository employeeRepository,
            PlanningContextSnapshotPort snapshotPort,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock,
            @Autowired(required = false) SchedulePublicationRepository publicationRepository
    ) {
        this.shiftDropRequestRepository = Objects.requireNonNull(shiftDropRequestRepository, "shiftDropRequestRepository no puede ser nulo");
        this.shiftDropClaimRepository = Objects.requireNonNull(shiftDropClaimRepository, "shiftDropClaimRepository no puede ser nulo");
        this.employeeRepository = Objects.requireNonNull(employeeRepository, "employeeRepository no puede ser nulo");
        this.snapshotPort = snapshotPort;
        this.organizationConfigurationRepository = organizationConfigurationRepository;
        this.operationalLockPort = Objects.requireNonNull(operationalLockPort, "operationalLockPort no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
        this.publicationRepository = publicationRepository;
    }

    public ApplyToShiftDropUseCase(
            ShiftDropRequestRepository shiftDropRequestRepository,
            ShiftDropClaimRepository shiftDropClaimRepository,
            EmployeeRepository employeeRepository,
            PlanningContextSnapshotPort snapshotPort,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock
    ) {
        this(shiftDropRequestRepository, shiftDropClaimRepository, employeeRepository,
                snapshotPort, organizationConfigurationRepository, operationalLockPort, clock, null);
    }

    @Transactional
    public ShiftDropClaim execute(
            UUID organizationId,
            UUID userId,
            String userRole,
            UUID candidateEmployeeId,
            UUID shiftDropId,
            String candidateNote
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(candidateEmployeeId, "candidateEmployeeId no puede ser nulo");
        Objects.requireNonNull(shiftDropId, "shiftDropId no puede ser nulo");

        // 1. Candado operativo para serialización
        operationalLockPort.acquirePlanningLock(organizationId);

        Instant now = Instant.now(clock);

        // 2. Consulta y validación de la solicitud de cesión
        ShiftDropRequest drop = shiftDropRequestRepository.findById(organizationId, shiftDropId)
                .orElseThrow(() -> new ShiftDropNotFoundException(shiftDropId));

        if (drop.status() != ShiftDropStatus.DISPONIBLE_EN_BOLSA) {
            throw new ShiftDropClaimConflictException("La solicitud de cesión no se encuentra disponible en bolsa (estado: " + drop.status() + ")");
        }

        if (drop.isExpired(now)) {
            throw new ShiftDropExpiredException("La solicitud de cesión ha vencido porque el turno ha alcanzado la fecha límite");
        }

        // 3. Invariante: Candidato != Titular
        if (drop.isTitular(candidateEmployeeId)) {
            throw new ShiftDropSelfClaimException("El titular original no puede postularse a su propia cesión de turno");
        }

        // 4. Barrera 1 - Comprobación de estado activo en nómina
        Employee employee = employeeRepository.findById(organizationId, candidateEmployeeId)
                .orElseThrow(() -> new ShiftDropIneligibleException("El colaborador no existe en la organización"));
        if (!employee.isActive()) {
            throw new ShiftDropIneligibleException("El colaborador se encuentra inactivo en nómina");
        }

        // 5. Barrera 1 - Autorización de sede y puesto
        if (snapshotPort != null) {
            Map<UUID, EmployeeSnapshot> empSnapMap = snapshotPort.findEmployeeSnapshots(organizationId, Set.of(candidateEmployeeId));
            EmployeeSnapshot empSnapshot = empSnapMap.get(candidateEmployeeId);
            if (empSnapshot == null || !empSnapshot.isActive()) {
                throw new ShiftDropIneligibleException("El colaborador no está activo en el contexto de planificación");
            }

            if (!empSnapshot.authorizedSiteIds().contains(drop.siteId())) {
                throw new ShiftDropIneligibleException("El colaborador no se encuentra autorizado para la sede del turno");
            }

            if (!empSnapshot.currentPositionId().equals(drop.positionId())) {
                throw new ShiftDropIneligibleException("El colaborador no cuenta con habilitación para el puesto requerido del turno");
            }

            // 6. Barrera 1 - Certificaciones obligatorias vigentes para el puesto
            Map<UUID, Set<UUID>> reqCertMap = snapshotPort.findPositionRequiredCertifications(organizationId, Set.of(drop.positionId()));
            Set<UUID> requiredCertIds = reqCertMap.getOrDefault(drop.positionId(), Set.of());
            if (!requiredCertIds.isEmpty()) {
                ZoneId orgZone = organizationConfigurationRepository != null
                        ? ZoneId.of(organizationConfigurationRepository.findOrganizationById(organizationId).map(OrganizationView::timezoneId).orElse("UTC"))
                        : ZoneId.of("UTC");

                Map<UUID, List<EmployeeCertificationSnapshot>> certMap =
                        snapshotPort.findEmployeeCertificationSnapshots(organizationId, Set.of(candidateEmployeeId), orgZone);
                List<EmployeeCertificationSnapshot> empCerts = certMap.getOrDefault(candidateEmployeeId, List.of());

                for (UUID reqCertId : requiredCertIds) {
                    List<EmployeeCertificationSnapshot> matching = empCerts.stream()
                            .filter(c -> c.certificationId().equals(reqCertId) && c.isActive())
                            .toList();
                    if (matching.isEmpty()) {
                        throw new ShiftDropIneligibleException("El colaborador no cuenta con la certificación obligatoria requerida para el turno");
                    }

                    List<CertificationValidityCalculator.UtcInterval> intervals = matching.stream()
                            .map(c -> new CertificationValidityCalculator.UtcInterval(c.validFromUtc(), c.validUntilUtcExclusive()))
                            .sorted(Comparator.comparing(CertificationValidityCalculator.UtcInterval::start))
                            .toList();
                    List<CertificationValidityCalculator.UtcInterval> merged = CertificationValidityCalculator.mergeIntervals(intervals);

                    boolean covered = false;
                    for (CertificationValidityCalculator.UtcInterval interval : merged) {
                        if (interval.containsInterval(drop.startsAt(), drop.endsAt())) {
                            covered = true;
                            break;
                        }
                    }
                    if (!covered) {
                        throw new ShiftDropIneligibleException("La certificación obligatoria del colaborador no cubre la totalidad del turno");
                    }
                }
            }

            // 7. Barrera 1 - Ausencias, vacaciones e indisponibilidades
            List<UnavailabilitySnapshot> unavailabilities = snapshotPort.findActiveUnavailabilities(
                    organizationId, Set.of(candidateEmployeeId), drop.startsAt(), drop.endsAt()
            );
            boolean hasOverlap = unavailabilities.stream().anyMatch(u ->
                    u.startsAt().isBefore(drop.endsAt()) && u.endsAt().isAfter(drop.startsAt())
            );
            if (hasOverlap) {
                throw new ShiftDropIneligibleException("El colaborador presenta indisponibilidad o vacaciones en el horario del turno");
            }

            // 7b. Barrera 1 - Solapamiento con otros turnos publicados y descanso mínimo (incluso entre sedes)
            int minRestMinutes = 660; // 11 horas por defecto según política laboral
            PolicyVersionSnapshot policy = snapshotPort.findActivePolicySnapshot(organizationId).orElse(null);
            if (policy != null) {
                minRestMinutes = policy.minimumRestMinutes();
            }

            List<PublishedShiftRecord> candidatePublishedShifts = new ArrayList<>();

            // Turnos publicados del colaborador en el cuadrante actual
            if (publicationRepository != null && drop.sourcePublicationId() != null) {
                List<PublishedShiftRecord> sameScheduleShifts = publicationRepository.findPublishedShiftsByPublicationId(
                        organizationId, drop.sourcePublicationId()
                ).stream()
                        .filter(s -> s.employeeId().equals(candidateEmployeeId))
                        .toList();
                candidatePublishedShifts.addAll(sameScheduleShifts);
            }

            // Turnos publicados del colaborador en otras sedes / otros cuadrantes (cross-site y adyacentes)
            Instant restWindowStart = drop.startsAt().minus(Duration.ofMinutes(minRestMinutes));
            Instant restWindowEnd = drop.endsAt().plus(Duration.ofMinutes(minRestMinutes));
            List<PublishedShiftRecord> crossSiteShifts = snapshotPort.findCrossSiteCommitments(
                    organizationId,
                    drop.siteId(),
                    drop.scheduleId(),
                    Set.of(candidateEmployeeId),
                    restWindowStart,
                    restWindowEnd
            );
            if (crossSiteShifts != null) {
                candidatePublishedShifts.addAll(crossSiteShifts);
            }

            for (PublishedShiftRecord existing : candidatePublishedShifts) {
                // A. Solapamiento de horarios (RN-017)
                if (existing.startsAt().isBefore(drop.endsAt()) && existing.endsAt().isAfter(drop.startsAt())) {
                    throw new ShiftDropIneligibleException(
                            "El colaborador ya cuenta con un turno publicado que se solapa con el horario de la cesión (RN-017)"
                    );
                }

                // B. Incumplimiento de descanso mínimo obligatorio (RN-018)
                if (existing.endsAt().isBefore(drop.startsAt()) || existing.endsAt().equals(drop.startsAt())) {
                    long restMinutes = Duration.between(existing.endsAt(), drop.startsAt()).toMinutes();
                    if (restMinutes < minRestMinutes) {
                        throw new ShiftDropIneligibleException(
                                String.format("El descanso previo al turno (%d min) no alcanza el mínimo continuo obligatorio (%d min) (RN-018)",
                                        restMinutes, minRestMinutes)
                        );
                    }
                } else if (drop.endsAt().isBefore(existing.startsAt()) || drop.endsAt().equals(existing.startsAt())) {
                    long restMinutes = Duration.between(drop.endsAt(), existing.startsAt()).toMinutes();
                    if (restMinutes < minRestMinutes) {
                        throw new ShiftDropIneligibleException(
                                String.format("El descanso posterior al turno (%d min) no alcanza el mínimo continuo obligatorio (%d min) (RN-018)",
                                        restMinutes, minRestMinutes)
                        );
                    }
                }
            }
        }

        // 8. Barrera 1 - Verificación de no duplicidad de postulación pendiente
        if (shiftDropClaimRepository.findPendingByEmployeeAndDrop(organizationId, candidateEmployeeId, drop.id()).isPresent()) {
            throw new ShiftDropClaimConflictException("El colaborador ya tiene una postulación pendiente para esta cesión");
        }

        // 9. Registrar postulación PENDIENTE
        ShiftDropClaim claim = ShiftDropClaim.create(
                UUID.randomUUID(),
                organizationId,
                drop.id(),
                candidateEmployeeId,
                candidateNote,
                now
        );

        return shiftDropClaimRepository.insert(claim);
    }
}
