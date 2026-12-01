package com.turnoshift.schedule.application;

import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.DraftStatus;
import com.turnoshift.schedule.domain.PlannedBreak;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDomainException;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.SchedulePublicationChangedException;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.domain.ports.DraftAlreadyExistsException;
import com.turnoshift.schedule.domain.ports.InvalidScheduleWeekStartException;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.PlanningTemplateRepository;
import com.turnoshift.schedule.domain.ports.PreviousWeekNotPublishedException;
import com.turnoshift.schedule.domain.ports.ScheduleAlreadyPublishedException;
import com.turnoshift.schedule.domain.ports.ScheduleDraftRepository;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.domain.ports.TemplateNotFoundException;
import com.turnoshift.schedule.domain.ports.TimezoneTransitionConflictException;
import com.turnoshift.schedule.domain.template.PlanningTemplate;
import com.turnoshift.schedule.domain.template.PlanningTemplateShift;
import com.turnoshift.schedule.domain.template.PlanningTemplateShiftBreak;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Caso de uso para la creación de un nuevo borrador de planificación semanal.
 * Permite iniciar un borrador vacío, clonar la publicación de la misma semana (revisión),
 * o copiar los turnos de la publicación vigente de la semana anterior preservando día y hora local.
 */
@Service
public class CreateScheduleDraftUseCase {

    private final ScheduleRepository scheduleRepository;
    private final ScheduleDraftRepository draftRepository;
    private final SchedulePublicationRepository publicationRepository;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final PlanningOperationalLockPort operationalLockPort;
    private final Clock clock;
    private final PlanningTemplateRepository templateRepository;

    @Autowired
    public CreateScheduleDraftUseCase(
            ScheduleRepository scheduleRepository,
            ScheduleDraftRepository draftRepository,
            SchedulePublicationRepository publicationRepository,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock,
            PlanningTemplateRepository templateRepository
    ) {
        this.scheduleRepository = Objects.requireNonNull(scheduleRepository, "scheduleRepository no puede ser nulo");
        this.draftRepository = Objects.requireNonNull(draftRepository, "draftRepository no puede ser nulo");
        this.publicationRepository = Objects.requireNonNull(publicationRepository, "publicationRepository no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.operationalLockPort = Objects.requireNonNull(operationalLockPort, "operationalLockPort no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
        this.templateRepository = templateRepository;
    }

    public CreateScheduleDraftUseCase(
            ScheduleRepository scheduleRepository,
            ScheduleDraftRepository draftRepository,
            SchedulePublicationRepository publicationRepository,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock
    ) {
        this(scheduleRepository, draftRepository, publicationRepository, organizationConfigurationRepository, operationalLockPort, clock, null);
    }

    @Transactional
    public ScheduleDraftView execute(
            UUID organizationId,
            UUID siteId,
            UUID actorUserId,
            LocalDate weekStart,
            boolean initializeFromCurrentPublication
    ) {
        return execute(
                organizationId,
                siteId,
                actorUserId,
                weekStart,
                initializeFromCurrentPublication,
                false,
                null
        );
    }

    @Transactional
    public ScheduleDraftView execute(
            UUID organizationId,
            UUID siteId,
            UUID actorUserId,
            LocalDate weekStart,
            boolean initializeFromCurrentPublication,
            boolean copyFromPreviousWeek,
            UUID expectedSourcePublicationId
    ) {
        return execute(
                organizationId,
                siteId,
                actorUserId,
                weekStart,
                initializeFromCurrentPublication,
                copyFromPreviousWeek,
                expectedSourcePublicationId,
                null
        );
    }

    @Transactional
    public ScheduleDraftView execute(
            UUID organizationId,
            UUID siteId,
            UUID actorUserId,
            LocalDate weekStart,
            boolean initializeFromCurrentPublication,
            boolean copyFromPreviousWeek,
            UUID expectedSourcePublicationId,
            UUID templateId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");
        if (weekStart == null || weekStart.getDayOfWeek() != DayOfWeek.MONDAY) {
            throw new InvalidScheduleWeekStartException(
                    "La semana de planificación debe iniciar obligatoriamente en lunes. Fecha recibida: " + weekStart
            );
        }

        // Candado operativo exclusivo a nivel de organización (Lock 2: sp_getapplock)
        // Respeta el orden de adquisición existente con idempotencia: Lock 1 (Idempotency) -> Lock 2 (Planning Lock)
        operationalLockPort.acquirePlanningLock(organizationId);

        Schedule schedule = scheduleRepository.findBySiteAndWeek(organizationId, siteId, weekStart)
                .orElseGet(() -> scheduleRepository.createSchedule(Schedule.initial(organizationId, siteId, weekStart)));

        Optional<ScheduleDraft> existingDraftOpt = draftRepository.findOpenDraftBySchedule(organizationId, schedule.id());
        if (existingDraftOpt.isPresent()) {
            throw new DraftAlreadyExistsException("Ya existe un borrador abierto para la semana " + weekStart);
        }

        if (templateId != null && schedule.isPublished()) {
            throw new ScheduleAlreadyPublishedException(
                    "No se puede aplicar una plantilla a una semana que ya cuenta con una publicación vigente. Para modificar un horario publicado, crea un borrador de revisión."
            );
        }

        UUID draftId = UUID.randomUUID();
        UUID basePublicationId = schedule.isPublished() ? schedule.currentPublicationId() : null;
        List<DraftAssignment> assignments = new ArrayList<>();
        Instant now = clock.instant();

        if (templateId != null) {
            if (templateRepository == null) {
                throw new IllegalStateException("templateRepository no está configurado para aplicar plantillas");
            }
            PlanningTemplate template = templateRepository.findById(organizationId, templateId)
                    .orElseThrow(() -> new TemplateNotFoundException("Plantilla no encontrada: " + templateId));

            if (!template.siteId().equals(siteId)) {
                throw new TemplateNotFoundException("La plantilla no pertenece a la sede activa: " + templateId);
            }

            OrganizationView org = organizationConfigurationRepository.findOrganizationById(organizationId)
                    .orElseThrow(() -> new ScheduleDomainException("Organización no encontrada: " + organizationId));
            ZoneId zoneId = ZoneId.of(org.timezoneId());
            ZoneRules rules = zoneId.getRules();

            for (PlanningTemplateShift s : template.shifts()) {
                LocalDate targetDateStart = weekStart.plusDays(s.startDayOffset());
                LocalDateTime targetLdtStart = LocalDateTime.of(targetDateStart, s.startTime());

                LocalDate targetDateEnd = weekStart.plusDays(s.endDayOffset());
                LocalDateTime targetLdtEnd = LocalDateTime.of(targetDateEnd, s.endTime());

                // Comprobación de transiciones de horario de verano (DST)
                List<ZoneOffset> startOffsets = rules.getValidOffsets(targetLdtStart);
                if (startOffsets.isEmpty()) {
                    throw new TimezoneTransitionConflictException(
                            "La hora local de inicio " + targetLdtStart + " no existe en la zona horaria " +
                            zoneId + " debido a un cambio de horario de verano (adelanto de hora)."
                    );
                }
                if (startOffsets.size() > 1) {
                    throw new TimezoneTransitionConflictException(
                            "La hora local de inicio " + targetLdtStart + " es ambigua en la zona horaria " +
                            zoneId + " debido a un cambio de horario de verano (retraso de hora)."
                    );
                }

                List<ZoneOffset> endOffsets = rules.getValidOffsets(targetLdtEnd);
                if (endOffsets.isEmpty()) {
                    throw new TimezoneTransitionConflictException(
                            "La hora local de fin " + targetLdtEnd + " no existe en la zona horaria " +
                            zoneId + " debido a un cambio de horario de verano (adelanto de hora)."
                    );
                }
                if (endOffsets.size() > 1) {
                    throw new TimezoneTransitionConflictException(
                            "La hora local de fin " + targetLdtEnd + " es ambigua en la zona horaria " +
                            zoneId + " debido a un cambio de horario de verano (retraso de hora)."
                    );
                }

                Instant newStartsAt = targetLdtStart.toInstant(startOffsets.get(0));
                Instant newEndsAt = targetLdtEnd.toInstant(endOffsets.get(0));
                ShiftInterval newInterval = ShiftInterval.of(newStartsAt, newEndsAt);

                List<PlannedBreak> projectedBreaks = new ArrayList<>();
                if (s.breaks() != null && !s.breaks().isEmpty()) {
                    for (PlanningTemplateShiftBreak tb : s.breaks()) {
                        if (tb.startOffsetMinutes() < 0 || tb.durationMinutes() <= 0) {
                            throw new ScheduleDomainException(
                                    "Los valores de posición relativa o duración de la pausa en la plantilla son inválidos."
                            );
                        }

                        Instant breakStart = newStartsAt.plus(Duration.ofMinutes(tb.startOffsetMinutes()));
                        Instant breakEnd = breakStart.plus(Duration.ofMinutes(tb.durationMinutes()));

                        // Validación estricta: la pausa debe permanecer íntegramente dentro del turno destino
                        // Considera transiciones DST que acortan la duración física real del turno destino
                        if (breakStart.isBefore(newStartsAt) || breakEnd.isAfter(newEndsAt)) {
                            throw new TimezoneTransitionConflictException(
                                    "La pausa planificada '" + tb.breakType() + "' (inicio +" + tb.startOffsetMinutes() +
                                    "m, duración " + tb.durationMinutes() + "m) queda fuera del intervalo del turno destino [" +
                                    newStartsAt + " - " + newEndsAt + "] debido a la duración física del turno en la zona horaria."
                            );
                        }

                        projectedBreaks.add(new PlannedBreak(
                                UUID.randomUUID(),
                                tb.breakType(),
                                breakStart,
                                breakEnd,
                                tb.isComputable(),
                                tb.reducesCoverage()
                        ));
                    }

                    // Validación de no solapamiento entre pausas del mismo turno reconstruido
                    for (int i = 0; i < projectedBreaks.size(); i++) {
                        PlannedBreak b1 = projectedBreaks.get(i);
                        for (int j = i + 1; j < projectedBreaks.size(); j++) {
                            PlannedBreak b2 = projectedBreaks.get(j);
                            if (b1.overlaps(b2)) {
                                throw new ScheduleDomainException(
                                        "Las pausas planificadas reconstruidas de la plantilla para el turno destino se solapan entre sí."
                                );
                            }
                        }
                    }
                }

                assignments.add(new DraftAssignment(
                        UUID.randomUUID(),
                        organizationId,
                        schedule.id(),
                        draftId,
                        null,
                        null,
                        s.employeeId(),
                        s.positionId(),
                        newInterval,
                        now,
                        now,
                        projectedBreaks
                ));
            }
        } else if (copyFromPreviousWeek) {
            OrganizationView org = organizationConfigurationRepository.findOrganizationById(organizationId)
                    .orElseThrow(() -> new ScheduleDomainException("Organización no encontrada: " + organizationId));
            ZoneId zoneId = ZoneId.of(org.timezoneId());

            LocalDate prevWeekStart = weekStart.minusWeeks(1);
            Schedule prevSchedule = scheduleRepository.findBySiteAndWeek(organizationId, siteId, prevWeekStart)
                    .orElse(null);

            if (prevSchedule == null || !prevSchedule.isPublished() || prevSchedule.currentPublicationId() == null) {
                throw new PreviousWeekNotPublishedException(
                        "La semana anterior (" + prevWeekStart + ") no cuenta con una publicación oficial para copiar."
                );
            }

            if (expectedSourcePublicationId != null && !Objects.equals(prevSchedule.currentPublicationId(), expectedSourcePublicationId)) {
                throw new SchedulePublicationChangedException(
                        "La publicación de la semana anterior ha cambiado. Por favor, actualiza la pantalla antes de copiar."
                );
            }

            List<PublishedShiftRecord> published = publicationRepository.findPublishedShiftsByPublicationId(
                    organizationId,
                    prevSchedule.currentPublicationId()
            );

            ZoneRules rules = zoneId.getRules();
            long daysDiff = ChronoUnit.DAYS.between(prevWeekStart, weekStart);

            for (PublishedShiftRecord p : published) {
                ZonedDateTime prevZdtStart = p.interval().startsAt().atZone(zoneId);
                LocalDate prevDateStart = prevZdtStart.toLocalDate();
                LocalTime localTimeStart = prevZdtStart.toLocalTime();
                long daysOffsetStart = ChronoUnit.DAYS.between(prevWeekStart, prevDateStart);

                LocalDate targetDateStart = weekStart.plusDays(daysOffsetStart);
                LocalDateTime targetLdtStart = LocalDateTime.of(targetDateStart, localTimeStart);

                ZonedDateTime prevZdtEnd = p.interval().endsAt().atZone(zoneId);
                LocalDate prevDateEnd = prevZdtEnd.toLocalDate();
                LocalTime localTimeEnd = prevZdtEnd.toLocalTime();
                long daysOffsetEnd = ChronoUnit.DAYS.between(prevWeekStart, prevDateEnd);

                LocalDate targetDateEnd = weekStart.plusDays(daysOffsetEnd);
                LocalDateTime targetLdtEnd = LocalDateTime.of(targetDateEnd, localTimeEnd);

                // Comprobación de transiciones de horario de verano (DST)
                List<ZoneOffset> startOffsets = rules.getValidOffsets(targetLdtStart);
                if (startOffsets.isEmpty()) {
                    throw new TimezoneTransitionConflictException(
                            "La hora local de inicio " + targetLdtStart + " no existe en la zona horaria " +
                            zoneId + " debido a un cambio de horario de verano (adelanto de hora)."
                    );
                }
                if (startOffsets.size() > 1) {
                    throw new TimezoneTransitionConflictException(
                            "La hora local de inicio " + targetLdtStart + " es ambigua en la zona horaria " +
                            zoneId + " debido a un cambio de horario de verano (retraso de hora)."
                    );
                }

                List<ZoneOffset> endOffsets = rules.getValidOffsets(targetLdtEnd);
                if (endOffsets.isEmpty()) {
                    throw new TimezoneTransitionConflictException(
                            "La hora local de fin " + targetLdtEnd + " no existe en la zona horaria " +
                            zoneId + " debido a un cambio de horario de verano (adelanto de hora)."
                    );
                }
                if (endOffsets.size() > 1) {
                    throw new TimezoneTransitionConflictException(
                            "La hora local de fin " + targetLdtEnd + " es ambigua en la zona horaria " +
                            zoneId + " debido a un cambio de horario de verano (retraso de hora)."
                    );
                }

                Instant newStartsAt = targetLdtStart.toInstant(startOffsets.get(0));
                Instant newEndsAt = targetLdtEnd.toInstant(endOffsets.get(0));
                ShiftInterval newInterval = ShiftInterval.of(newStartsAt, newEndsAt);

                List<com.turnoshift.schedule.domain.PlannedBreak> projectedBreaks = new ArrayList<>();
                if (p.plannedBreaks() != null && !p.plannedBreaks().isEmpty()) {
                    for (com.turnoshift.schedule.domain.PlannedBreak b : p.plannedBreaks()) {
                        ZonedDateTime bZdtStart = b.breakStart().atZone(zoneId);
                        ZonedDateTime bZdtEnd = b.breakEnd().atZone(zoneId);
                        LocalDateTime bLdtStart = bZdtStart.toLocalDateTime().plusDays(daysDiff);
                        LocalDateTime bLdtEnd = bZdtEnd.toLocalDateTime().plusDays(daysDiff);
                        Instant newBreakStart = bLdtStart.atZone(zoneId).toInstant();
                        Instant newBreakEnd = bLdtEnd.atZone(zoneId).toInstant();

                        if (newBreakStart.isBefore(newStartsAt) || newBreakEnd.isAfter(newEndsAt)) {
                            throw new TimezoneTransitionConflictException(
                                    "La pausa planificada '" + b.breakType() + "' queda fuera del intervalo del turno destino [" +
                                    newStartsAt + " - " + newEndsAt + "] debido a un cambio de horario de verano en la zona horaria."
                            );
                        }

                        projectedBreaks.add(new com.turnoshift.schedule.domain.PlannedBreak(
                                UUID.randomUUID(),
                                b.breakType(),
                                newBreakStart,
                                newBreakEnd,
                                b.isComputable(),
                                b.reducesCoverage()
                        ));
                    }

                    for (int i = 0; i < projectedBreaks.size(); i++) {
                        com.turnoshift.schedule.domain.PlannedBreak b1 = projectedBreaks.get(i);
                        for (int j = i + 1; j < projectedBreaks.size(); j++) {
                            com.turnoshift.schedule.domain.PlannedBreak b2 = projectedBreaks.get(j);
                            if (b1.overlaps(b2)) {
                                throw new ScheduleDomainException(
                                        "Las pausas planificadas copiadas de la semana anterior se solapan entre sí en el turno destino."
                                );
                            }
                        }
                    }
                }

                assignments.add(new DraftAssignment(
                        UUID.randomUUID(),
                        organizationId,
                        schedule.id(),
                        draftId,
                        null,
                        null,
                        p.employeeId(),
                        p.positionId(),
                        newInterval,
                        now,
                        now,
                        projectedBreaks
                ));
            }
        } else if (initializeFromCurrentPublication && schedule.isPublished()) {
            List<PublishedShiftRecord> published = publicationRepository.findPublishedShiftsByPublicationId(
                    organizationId,
                    basePublicationId
            );

            for (PublishedShiftRecord p : published) {
                assignments.add(new DraftAssignment(
                        UUID.randomUUID(),
                        organizationId,
                        schedule.id(),
                        draftId,
                        p.assignmentId(),
                        p.assignmentRevisionId(),
                        p.employeeId(),
                        p.positionId(),
                        p.interval(),
                        now,
                        now,
                        p.plannedBreaks()
                ));
            }
        }

        ScheduleDraft newDraft = new ScheduleDraft(
                draftId,
                organizationId,
                schedule.id(),
                basePublicationId,
                DraftStatus.BORRADOR,
                null,
                null,
                actorUserId,
                0L,
                now,
                now,
                assignments
        );

        draftRepository.createDraft(newDraft);
        return ScheduleDraftView.from(newDraft, false);
    }
}
