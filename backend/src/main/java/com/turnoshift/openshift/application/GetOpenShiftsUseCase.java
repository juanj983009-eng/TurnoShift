package com.turnoshift.openshift.application;

import com.turnoshift.openshift.domain.OpenShiftNotFoundException;
import com.turnoshift.openshift.domain.OpenShiftStatus;
import com.turnoshift.openshift.domain.OpenShiftValidationException;
import com.turnoshift.openshift.domain.ports.OpenShiftRepository;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ports.EmployeeLinkRequiredException;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.team.domain.Employee;
import com.turnoshift.team.domain.EmployeeRepository;
import com.turnoshift.team.domain.Position;
import com.turnoshift.team.domain.PositionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class GetOpenShiftsUseCase {

    private final OpenShiftRepository openShiftRepository;
    private final ScheduleRepository scheduleRepository;
    private final EmployeeRepository employeeRepository;
    private final PositionRepository positionRepository;
    private final Clock clock;

    public GetOpenShiftsUseCase(
            OpenShiftRepository openShiftRepository,
            ScheduleRepository scheduleRepository,
            EmployeeRepository employeeRepository,
            PositionRepository positionRepository,
            Clock clock
    ) {
        this.openShiftRepository = Objects.requireNonNull(openShiftRepository, "openShiftRepository no puede ser nulo");
        this.scheduleRepository = Objects.requireNonNull(scheduleRepository, "scheduleRepository no puede ser nulo");
        this.employeeRepository = Objects.requireNonNull(employeeRepository, "employeeRepository no puede ser nulo");
        this.positionRepository = Objects.requireNonNull(positionRepository, "positionRepository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public List<OpenShiftView> getOpenShifts(
            UUID organizationId,
            UUID userId,
            String userRole,
            UUID employeeId,
            UUID scheduleId,
            OpenShiftStatus statusFilter
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");

        Instant now = Instant.now(clock);

        // Si es colaborador: valida vinculación y puesto principal activo
        if ("COLABORADOR".equalsIgnoreCase(userRole)) {
            Employee employee = getActiveEmployee(organizationId, employeeId);
            UUID positionId = employee.positionId();

            if (scheduleId != null) {
                Schedule schedule = scheduleRepository.findById(organizationId, scheduleId)
                        .orElseThrow(() -> new OpenShiftValidationException("El horario especificado no existe en la organización."));
                if (!schedule.isPublished()) {
                    return List.of();
                }
                return openShiftRepository.findAvailableFutureByScheduleAndPosition(organizationId, scheduleId, positionId, now);
            } else {
                return openShiftRepository.findAvailableFutureByOrganizationAndPosition(organizationId, positionId, now);
            }
        }

        // Supervisor o Administrador
        if (scheduleId != null) {
            scheduleRepository.findById(organizationId, scheduleId)
                    .orElseThrow(() -> new OpenShiftValidationException("El horario especificado no existe en la organización."));
            return openShiftRepository.findBySchedule(organizationId, scheduleId, statusFilter);
        } else {
            return openShiftRepository.findAllByOrganization(organizationId, statusFilter);
        }
    }

    @Transactional(readOnly = true)
    public OpenShiftView getById(
            UUID organizationId,
            UUID userId,
            String userRole,
            UUID employeeId,
            UUID openShiftId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(openShiftId, "openShiftId no puede ser nulo");

        // 1. Si es colaborador: valida vinculación y empleado activo como condición previa
        Employee employee = null;
        if ("COLABORADOR".equalsIgnoreCase(userRole)) {
            employee = getActiveEmployee(organizationId, employeeId);
        }

        // 2. Consulta de la oferta en el repositorio
        OpenShiftView view = openShiftRepository.findViewById(organizationId, openShiftId)
                .orElseThrow(() -> new OpenShiftNotFoundException(openShiftId));

        if (!view.organizationId().equals(organizationId)) {
            throw new OpenShiftNotFoundException(openShiftId);
        }

        // 3. Si es colaborador: aplica exactamente las mismas reglas que la lista
        if (employee != null) {
            UUID positionId = employee.positionId();
            Instant now = Instant.now(clock);

            boolean isAvailable = view.status() == OpenShiftStatus.DISPONIBLE;
            boolean isFuture = view.startsAt().isAfter(now);
            boolean isMatchingPosition = view.positionId().equals(positionId);

            if (!isAvailable || !isFuture || !isMatchingPosition) {
                throw new OpenShiftNotFoundException(openShiftId);
            }
        }

        return view;
    }

    private Employee getActiveEmployee(UUID organizationId, UUID employeeId) {
        if (employeeId == null) {
            throw new EmployeeLinkRequiredException("Se requiere un colaborador vinculado a la cuenta para consultar turnos abiertos.");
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
        return employee;
    }
}
