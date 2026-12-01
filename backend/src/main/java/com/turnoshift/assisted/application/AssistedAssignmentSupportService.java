package com.turnoshift.assisted.application;

import com.turnoshift.assisted.domain.AssistedAssignmentProposal;
import com.turnoshift.assisted.domain.AssistedScheduleAssignmentEngine;
import com.turnoshift.availability.domain.WeeklyAvailabilityRepository;
import com.turnoshift.availability.domain.WeeklyAvailabilitySlot;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDomainException;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.coverage.StaffingRequirementWithPosition;
import com.turnoshift.schedule.domain.ports.PlanningContextSnapshotPort;
import com.turnoshift.schedule.domain.ports.PolicyNotConfiguredException;
import com.turnoshift.schedule.domain.ports.StaffingRequirementRepository;
import com.turnoshift.schedule.domain.validation.BasePublicationSnapshot;
import com.turnoshift.schedule.domain.validation.EmployeeCertificationSnapshot;
import com.turnoshift.schedule.domain.validation.EmployeeSnapshot;
import com.turnoshift.schedule.domain.validation.FrontierShiftsSnapshot;
import com.turnoshift.schedule.domain.validation.PolicyVersionSnapshot;
import com.turnoshift.schedule.domain.validation.PositionSnapshot;
import com.turnoshift.schedule.domain.validation.UnavailabilitySnapshot;
import com.turnoshift.schedule.domain.validation.ValidationContext;
import com.turnoshift.team.domain.Employee;
import com.turnoshift.team.domain.EmployeeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Servicio de soporte para la preparación y recálculo determinista de la asignación asistida (Bloque 7).
 * Carga el contexto operativo integral y construye el ValidationContext con simetría matemática
 * estricta entre la previsualización y la aplicación.
 */
@Service
public class AssistedAssignmentSupportService {

    private final StaffingRequirementRepository requirementRepository;
    private final PlanningContextSnapshotPort snapshotPort;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final WeeklyAvailabilityRepository availabilityRepository;
    private final EmployeeRepository employeeRepository;
    private final Clock clock;

    public AssistedAssignmentSupportService(
            StaffingRequirementRepository requirementRepository,
            PlanningContextSnapshotPort snapshotPort,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            WeeklyAvailabilityRepository availabilityRepository,
            EmployeeRepository employeeRepository,
            Clock clock
    ) {
        this.requirementRepository = Objects.requireNonNull(requirementRepository, "requirementRepository no puede ser nulo");
        this.snapshotPort = Objects.requireNonNull(snapshotPort, "snapshotPort no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.availabilityRepository = Objects.requireNonNull(availabilityRepository, "availabilityRepository no puede ser nulo");
        this.employeeRepository = Objects.requireNonNull(employeeRepository, "employeeRepository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public AssistedAssignmentProposal computeProposal(
            UUID organizationId,
            ScheduleDraft draft,
            Schedule schedule,
            Set<UUID> actorAuthorizedSiteIds,
            boolean actorHasGlobalAccess
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(draft, "draft no puede ser nulo");
        Objects.requireNonNull(schedule, "schedule no puede ser nulo");

        // 1. Obtener zona horaria de la organización
        OrganizationView org = organizationConfigurationRepository.findOrganizationById(organizationId)
                .orElseThrow(() -> new ScheduleDomainException("Organización no encontrada: " + organizationId));
        ZoneId zoneId = ZoneId.of(org.timezoneId());

        // 2. Consultar requisitos de dotación para la semana y sede
        List<StaffingRequirementWithPosition> requirements = requirementRepository.findByWeekAndSite(
                organizationId,
                schedule.siteId(),
                schedule.weekStart(),
                null,
                null
        );

        // 3. Recolectar colaboradores candidatos y puestos involucrados
        Set<UUID> employeeIds = new HashSet<>();
        Set<UUID> positionIds = new HashSet<>();

        // Todos los colaboradores activos en la organización
        List<Employee> activeEmployees = employeeRepository.findAll(organizationId, true);
        for (Employee e : activeEmployees) {
            employeeIds.add(e.id());
        }

        // Colaboradores con turnos ya presentes en el borrador
        for (DraftAssignment a : draft.assignments()) {
            employeeIds.add(a.employeeId());
            positionIds.add(a.positionId());
        }

        // Puestos de los requisitos de dotación
        for (StaffingRequirementWithPosition r : requirements) {
            positionIds.add(r.requirement().positionId());
        }

        // 4. Cargar instantáneas operativas
        PolicyVersionSnapshot policy = snapshotPort.findActivePolicySnapshot(organizationId)
                .orElseThrow(() -> new PolicyNotConfiguredException("No hay una política operativa activa configurada"));

        Map<UUID, EmployeeSnapshot> employees = snapshotPort.findEmployeeSnapshots(organizationId, employeeIds);

        // Incluir puestos principales de los colaboradores cargados
        Set<UUID> allPositionIds = new HashSet<>(positionIds);
        for (EmployeeSnapshot emp : employees.values()) {
            if (emp.currentPositionId() != null) {
                allPositionIds.add(emp.currentPositionId());
            }
        }
        Map<UUID, PositionSnapshot> positions = snapshotPort.findPositionSnapshots(organizationId, allPositionIds);

        Instant windowStart = schedule.weekStart().atStartOfDay(zoneId).toInstant();
        Instant windowEnd = schedule.weekStart().plusDays(7).atStartOfDay(zoneId).toInstant();
        List<UnavailabilitySnapshot> unavailabilities = snapshotPort.findActiveUnavailabilities(organizationId, employeeIds, windowStart, windowEnd);

        FrontierShiftsSnapshot frontiers = snapshotPort.findFrontierShifts(
                organizationId,
                schedule.siteId(),
                schedule.weekStart(),
                zoneId,
                policy.minimumRestMinutes()
        );

        int restMinutes = policy.minimumRestMinutes();
        Instant crossSiteWindowStart = windowStart.minus(Duration.ofMinutes(restMinutes + 1440L));
        Instant crossSiteWindowEnd = windowEnd.plus(Duration.ofMinutes(restMinutes + 1440L));

        List<PublishedShiftRecord> externalCommitments = snapshotPort.findCrossSiteCommitments(
                organizationId,
                schedule.siteId(),
                schedule.id(),
                employeeIds,
                crossSiteWindowStart,
                crossSiteWindowEnd
        );

        BasePublicationSnapshot basePublication = draft.basePublicationId() != null
                ? snapshotPort.findBasePublicationSnapshot(organizationId, draft.basePublicationId()).orElse(null)
                : null;

        Map<UUID, Set<UUID>> positionRequiredCertifications = snapshotPort.findPositionRequiredCertifications(organizationId, allPositionIds);
        Map<UUID, List<EmployeeCertificationSnapshot>> employeeCertifications = snapshotPort.findEmployeeCertificationSnapshots(organizationId, employeeIds, zoneId);
        Set<UUID> allCertIds = positionRequiredCertifications.values().stream().flatMap(Set::stream).collect(Collectors.toSet());
        Map<UUID, String> certificationCodes = snapshotPort.findCertificationCodes(organizationId, allCertIds);

        // 5. Cargar disponibilidades habituales recurrentes (V21/V22)
        Map<UUID, List<WeeklyAvailabilitySlot>> weeklyAvailabilities = new HashMap<>();
        for (UUID empId : employeeIds) {
            List<WeeklyAvailabilitySlot> slots = availabilityRepository.findByEmployee(organizationId, empId);
            if (slots != null && !slots.isEmpty()) {
                weeklyAvailabilities.put(empId, slots);
            }
        }

        // 6. Construir ValidationContext
        ValidationContext validationContext = new ValidationContext(
                organizationId,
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
                clock.instant(),
                draft.lockVersion(),
                externalCommitments,
                actorAuthorizedSiteIds != null ? actorAuthorizedSiteIds : Set.of(),
                actorHasGlobalAccess,
                positionRequiredCertifications,
                employeeCertifications,
                certificationCodes
        );

        // 7. Ejecutar motor puro determinista
        return AssistedScheduleAssignmentEngine.generateProposal(
                schedule.siteId(),
                schedule.id(),
                draft.id(),
                schedule.weekStart(),
                zoneId,
                requirements,
                draft.assignments(),
                validationContext,
                weeklyAvailabilities,
                clock.instant()
        );
    }
}
