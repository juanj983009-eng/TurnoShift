package com.turnoshift.openshift.application;

import com.turnoshift.openshift.domain.OpenShift;
import com.turnoshift.openshift.domain.OpenShiftNotFoundException;
import com.turnoshift.openshift.domain.OpenShiftValidationException;
import com.turnoshift.openshift.domain.ports.OpenShiftRepository;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.team.domain.Position;
import com.turnoshift.team.domain.PositionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;

@Service
public class CreateOpenShiftUseCase {

    private final OpenShiftRepository openShiftRepository;
    private final ScheduleRepository scheduleRepository;
    private final PositionRepository positionRepository;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final Clock clock;

    public CreateOpenShiftUseCase(
            OpenShiftRepository openShiftRepository,
            ScheduleRepository scheduleRepository,
            PositionRepository positionRepository,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            Clock clock
    ) {
        this.openShiftRepository = Objects.requireNonNull(openShiftRepository, "openShiftRepository no puede ser nulo");
        this.scheduleRepository = Objects.requireNonNull(scheduleRepository, "scheduleRepository no puede ser nulo");
        this.positionRepository = Objects.requireNonNull(positionRepository, "positionRepository no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    @Transactional
    public OpenShiftView execute(CreateOpenShiftCommand command) {
        Objects.requireNonNull(command, "command no puede ser nulo");

        // 1. Permisos: solo ADMINISTRADOR y SUPERVISOR pueden ofertar turnos abiertos
        boolean isAuthorized = "ADMINISTRADOR".equalsIgnoreCase(command.userRole()) || "SUPERVISOR".equalsIgnoreCase(command.userRole());
        if (!isAuthorized) {
            throw new OpenShiftValidationException("Solo supervisores y administradores tienen permisos para crear ofertas de turnos abiertos.");
        }

        // 2. Horario debe existir en la organización y tener publicación vigente
        Schedule schedule = scheduleRepository.findById(command.organizationId(), command.scheduleId())
                .orElseThrow(() -> new OpenShiftValidationException("El horario semanal especificado no existe en la organización."));

        if (!schedule.isPublished()) {
            throw new OpenShiftValidationException("Solo se pueden ofrecer turnos abiertos sobre semanas con publicación vigente.");
        }

        if (!schedule.siteId().equals(command.siteId())) {
            throw new OpenShiftValidationException("La sede especificada no coincide con la sede del horario de planificación.");
        }

        // 3. Puesto de trabajo debe existir y estar activo
        Position position = positionRepository.findById(command.organizationId(), command.positionId())
                .orElseThrow(() -> new OpenShiftValidationException("El puesto especificado no existe en la organización."));

        if (!position.isActive()) {
            throw new OpenShiftValidationException("No se pueden ofrecer turnos abiertos para un puesto inactivo.");
        }

        // 4. Verificación temporal usando el reloj inyectado
        Instant now = Instant.now(clock);
        if (!command.startsAt().isAfter(now)) {
            throw new OpenShiftValidationException("No se puede ofrecer un turno abierto cuyo inicio ya transcurrió o es inmediato.");
        }

        // 5. Semántica de planificación: el inicio del turno debe pertenecer a la semana (Lunes a Domingo)
        // en la zona horaria institucional. Esto permite turnos nocturnos de Domingo que terminan en Lunes.
        ZoneId orgZone = ZoneId.of(organizationConfigurationRepository.findOrganizationById(command.organizationId())
                .map(OrganizationView::timezoneId)
                .orElse("UTC"));

        LocalDate weekStart = schedule.weekStart();
        Instant weekStartInstant = weekStart.atStartOfDay(orgZone).toInstant();
        Instant weekEndInstant = weekStart.plusDays(7).atStartOfDay(orgZone).toInstant();

        if (command.startsAt().isBefore(weekStartInstant) || !command.startsAt().isBefore(weekEndInstant)) {
            throw new OpenShiftValidationException("El horario de inicio debe pertenecer a la semana de planificación del horario ("
                    + weekStart + " a " + weekStart.plusDays(6) + ").");
        }

        // 6. Construir entidad de dominio y persistir
        OpenShift openShift = OpenShift.create(
                command.organizationId(),
                command.scheduleId(),
                command.siteId(),
                command.positionId(),
                command.startsAt(),
                command.endsAt(),
                command.note() != null && !command.note().isBlank() ? command.note().trim() : null,
                command.userId(),
                now
        );

        openShiftRepository.insert(openShift);

        return openShiftRepository.findViewById(command.organizationId(), openShift.id())
                .orElseThrow(() -> new OpenShiftNotFoundException(openShift.id()));
    }
}
