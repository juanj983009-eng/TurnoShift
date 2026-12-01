package com.turnoshift.schedule.application.template;

import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDomainException;
import com.turnoshift.schedule.domain.ports.PlanningTemplateRepository;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.domain.ports.SourceWeekNotPublishedException;
import com.turnoshift.schedule.domain.ports.TemplateNameAlreadyExistsException;
import com.turnoshift.schedule.domain.template.PlanningTemplate;
import com.turnoshift.schedule.domain.template.PlanningTemplateShift;
import com.turnoshift.schedule.domain.template.PlanningTemplateShiftBreak;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class CreatePlanningTemplateUseCase {

    private final PlanningTemplateRepository templateRepository;
    private final ScheduleRepository scheduleRepository;
    private final SchedulePublicationRepository publicationRepository;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final Clock clock;

    public CreatePlanningTemplateUseCase(
            PlanningTemplateRepository templateRepository,
            ScheduleRepository scheduleRepository,
            SchedulePublicationRepository publicationRepository,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            Clock clock
    ) {
        this.templateRepository = Objects.requireNonNull(templateRepository, "templateRepository no puede ser nulo");
        this.scheduleRepository = Objects.requireNonNull(scheduleRepository, "scheduleRepository no puede ser nulo");
        this.publicationRepository = Objects.requireNonNull(publicationRepository, "publicationRepository no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    @Transactional
    public PlanningTemplate execute(
            UUID organizationId,
            UUID siteId,
            UUID actorUserId,
            String name,
            String description,
            LocalDate sourceWeekStart
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("El nombre de la plantilla es obligatorio");
        }
        if (sourceWeekStart == null || sourceWeekStart.getDayOfWeek() != DayOfWeek.MONDAY) {
            throw new IllegalArgumentException("La semana de origen debe iniciar obligatoriamente en lunes");
        }

        // 1. Validar nombre único en la sede
        if (templateRepository.findByName(organizationId, siteId, name).isPresent()) {
            throw new TemplateNameAlreadyExistsException("Ya existe una plantilla con el nombre '" + name.trim() + "' en esta sede.");
        }

        // 2. Obtener el horario y validar que esté publicado
        Schedule schedule = scheduleRepository.findBySiteAndWeek(organizationId, siteId, sourceWeekStart)
                .orElse(null);

        if (schedule == null || !schedule.isPublished() || schedule.currentPublicationId() == null) {
            throw new SourceWeekNotPublishedException(
                    "La semana seleccionada (" + sourceWeekStart + ") no cuenta con una publicación oficial para guardar como plantilla."
            );
        }

        // 3. Consultar turnos publicados de la publicación vigente
        List<PublishedShiftRecord> publishedShifts = publicationRepository.findPublishedShiftsByPublicationId(
                organizationId,
                schedule.currentPublicationId()
        );

        OrganizationView org = organizationConfigurationRepository.findOrganizationById(organizationId)
                .orElseThrow(() -> new ScheduleDomainException("Organización no encontrada: " + organizationId));
        ZoneId zoneId = ZoneId.of(org.timezoneId());
        Instant now = clock.instant();

        // 4. Convertir cada turno publicado a definición de plantilla preservando día local y horas
        List<PlanningTemplateShift> templateShifts = new ArrayList<>();
        for (PublishedShiftRecord shift : publishedShifts) {
            ZonedDateTime zdtStart = shift.interval().startsAt().atZone(zoneId);
            LocalDate dateStart = zdtStart.toLocalDate();
            LocalTime timeStart = zdtStart.toLocalTime().truncatedTo(ChronoUnit.MINUTES);
            int startDayOffset = (int) ChronoUnit.DAYS.between(sourceWeekStart, dateStart);

            ZonedDateTime zdtEnd = shift.interval().endsAt().atZone(zoneId);
            LocalDate dateEnd = zdtEnd.toLocalDate();
            LocalTime timeEnd = zdtEnd.toLocalTime().truncatedTo(ChronoUnit.MINUTES);
            int endDayOffset = (int) ChronoUnit.DAYS.between(sourceWeekStart, dateEnd);

            if (startDayOffset < 0 || startDayOffset > 6 || endDayOffset < startDayOffset || endDayOffset > startDayOffset + 1) {
                throw new ScheduleDomainException(
                        "El turno con inicio " + zdtStart + " y fin " + zdtEnd +
                        " no se encuentra dentro del rango semanal esperado para la plantilla."
                );
            }

            List<PlanningTemplateShiftBreak> templateBreaks = new ArrayList<>();
            if (shift.plannedBreaks() != null && !shift.plannedBreaks().isEmpty()) {
                for (com.turnoshift.schedule.domain.PlannedBreak pb : shift.plannedBreaks()) {
                    int startOffsetMinutes = (int) Duration.between(shift.interval().startsAt(), pb.breakStart()).toMinutes();
                    int breakDuration = pb.durationMinutes();
                    templateBreaks.add(new PlanningTemplateShiftBreak(
                            UUID.randomUUID(),
                            pb.breakType(),
                            startOffsetMinutes,
                            breakDuration,
                            pb.isComputable(),
                            pb.reducesCoverage()
                    ));
                }
            }

            int durationMinutes = shift.interval().durationMinutes();
            templateShifts.add(new PlanningTemplateShift(
                    UUID.randomUUID(),
                    organizationId,
                    UUID.randomUUID(), // se asignará al crear la plantilla
                    startDayOffset,
                    timeStart,
                    endDayOffset,
                    timeEnd,
                    durationMinutes,
                    shift.employeeId(),
                    shift.positionId(),
                    now,
                    templateBreaks
            ));
        }

        // 5. Crear y persistir la plantilla
        PlanningTemplate template = PlanningTemplate.create(
                organizationId,
                siteId,
                name,
                description,
                schedule.currentPublicationId(),
                actorUserId,
                now,
                templateShifts
        );

        return templateRepository.createTemplate(template);
    }
}
