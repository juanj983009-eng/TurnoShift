package com.turnoshift.schedule.application.template;

import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.application.CreateScheduleDraftUseCase;
import com.turnoshift.schedule.application.ScheduleDraftView;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.DraftStatus;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.domain.ports.DraftAlreadyExistsException;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.PlanningTemplateRepository;
import com.turnoshift.schedule.domain.ports.ScheduleAlreadyPublishedException;
import com.turnoshift.schedule.domain.ports.ScheduleDraftRepository;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.domain.ports.TemplateNotFoundException;
import com.turnoshift.schedule.domain.template.PlanningTemplate;
import com.turnoshift.schedule.domain.template.PlanningTemplateShift;
import com.turnoshift.schedule.domain.validation.BlockingErrorCode;
import com.turnoshift.schedule.domain.validation.EmployeeSnapshot;
import com.turnoshift.schedule.domain.validation.PolicyVersionSnapshot;
import com.turnoshift.schedule.domain.validation.PositionSnapshot;
import com.turnoshift.schedule.domain.validation.ScheduleValidationEngine;
import com.turnoshift.schedule.domain.validation.ScheduleValidationResult;
import com.turnoshift.schedule.domain.validation.UnavailabilitySnapshot;
import com.turnoshift.schedule.domain.validation.ValidationContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit/Lifecycle: Recorrido Completo de Plantillas — Guardar, Proyectar Horas Locales, Cruce de Medianoche y Validación")
class PlanningTemplateLifecycleAndValidationTest {

    @Mock
    private PlanningTemplateRepository templateRepository;
    @Mock
    private ScheduleRepository scheduleRepository;
    @Mock
    private SchedulePublicationRepository publicationRepository;
    @Mock
    private ScheduleDraftRepository draftRepository;
    @Mock
    private OrganizationConfigurationRepository organizationConfigurationRepository;
    @Mock
    private PlanningOperationalLockPort operationalLockPort;

    private CreatePlanningTemplateUseCase createTemplateUseCase;
    private CreateScheduleDraftUseCase createDraftUseCase;

    // Datos aislados
    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID otherSiteId = UUID.randomUUID();
    private final UUID actorUserId = UUID.randomUUID();
    private final UUID emp1 = UUID.randomUUID();
    private final UUID emp2 = UUID.randomUUID();
    private final UUID pos1 = UUID.randomUUID();
    private final UUID pos2 = UUID.randomUUID();
    private final ZoneId zoneId = ZoneId.of("America/Bogota");
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-06T15:00:00Z"), ZoneId.of("UTC"));

    private final LocalDate sourceWeekStart = LocalDate.of(2026, 11, 9);  // Lunes fuente
    private final LocalDate futureWeekStart = LocalDate.of(2026, 12, 14); // Lunes futuro

    @BeforeEach
    void setUp() {
        createTemplateUseCase = new CreatePlanningTemplateUseCase(
                templateRepository,
                scheduleRepository,
                publicationRepository,
                organizationConfigurationRepository,
                clock
        );

        createDraftUseCase = new CreateScheduleDraftUseCase(
                scheduleRepository,
                draftRepository,
                publicationRepository,
                organizationConfigurationRepository,
                operationalLockPort,
                clock,
                templateRepository
        );

        OrganizationView orgView = new OrganizationView(
                orgId, "TurnoCorp", zoneId.getId(), 1L
        );
        org.mockito.Mockito.lenient().when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(orgView));
    }

    @Test
    @DisplayName("Recorrido esencial: guardar semana con turno nocturno, proyectar a semana futura conservando horas locales y validar sin conflictos")
    void essentialLifecycle_saveProjectAndValidateClean() {
        UUID sourcePubId = UUID.randomUUID();
        UUID sourceSchedId = UUID.randomUUID();

        // 1. Semana fuente publicada existente
        Schedule sourceSchedule = new Schedule(
                sourceSchedId, orgId, siteId, sourceWeekStart, sourcePubId, 1L,
                clock.instant(), clock.instant()
        );
        when(templateRepository.findByName(orgId, siteId, "Plantilla Mixta")).thenReturn(Optional.empty());
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, sourceWeekStart)).thenReturn(Optional.of(sourceSchedule));

        // Turno 1 (Diurno): Lunes 08:00 a 16:00 local (2026-11-09)
        Instant t1Start = ZonedDateTime.of(sourceWeekStart.atTime(8, 0), zoneId).toInstant();
        Instant t1End = ZonedDateTime.of(sourceWeekStart.atTime(16, 0), zoneId).toInstant();
        PublishedShiftRecord shift1 = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), sourceSchedId, sourceWeekStart, emp1, pos1,
                ShiftInterval.of(t1Start, t1End), "Ana López", "Cajera"
        );

        // Turno 2 (Nocturno cruzando medianoche): Sábado 22:00 a Domingo 06:00 local (2026-11-14 a 2026-11-15)
        LocalDate saturday = sourceWeekStart.plusDays(5);
        LocalDate sunday = sourceWeekStart.plusDays(6);
        Instant t2Start = ZonedDateTime.of(saturday.atTime(22, 0), zoneId).toInstant();
        Instant t2End = ZonedDateTime.of(sunday.atTime(6, 0), zoneId).toInstant();
        PublishedShiftRecord shift2 = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), sourceSchedId, sourceWeekStart, emp2, pos2,
                ShiftInterval.of(t2Start, t2End), "Carlos Ruiz", "Vigilante"
        );

        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, sourcePubId))
                .thenReturn(List.of(shift1, shift2));
        when(templateRepository.createTemplate(any(PlanningTemplate.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        // 2. Guardar como plantilla
        PlanningTemplate createdTemplate = createTemplateUseCase.execute(
                orgId, siteId, actorUserId, "Plantilla Mixta", "Incluye turno nocturno", sourceWeekStart
        );

        assertThat(createdTemplate.shiftCount()).isEqualTo(2);
        PlanningTemplateShift s1 = createdTemplate.shifts().stream().filter(s -> s.employeeId().equals(emp1)).findFirst().orElseThrow();
        assertThat(s1.startDayOffset()).isEqualTo(0);
        assertThat(s1.startTime()).isEqualTo(LocalTime.of(8, 0));
        assertThat(s1.endDayOffset()).isEqualTo(0);
        assertThat(s1.endTime()).isEqualTo(LocalTime.of(16, 0));

        PlanningTemplateShift s2 = createdTemplate.shifts().stream().filter(s -> s.employeeId().equals(emp2)).findFirst().orElseThrow();
        assertThat(s2.startDayOffset()).isEqualTo(5); // Sábado
        assertThat(s2.startTime()).isEqualTo(LocalTime.of(22, 0));
        assertThat(s2.endDayOffset()).isEqualTo(6);   // Domingo (cruce medianoche)
        assertThat(s2.endTime()).isEqualTo(LocalTime.of(6, 0));

        // 3. Proyectar en semana futura (2026-12-14)
        Schedule futureSchedule = Schedule.initial(orgId, siteId, futureWeekStart);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, futureWeekStart)).thenReturn(Optional.of(futureSchedule));
        when(draftRepository.findOpenDraftBySchedule(orgId, futureSchedule.id())).thenReturn(Optional.empty());
        when(templateRepository.findById(orgId, createdTemplate.id())).thenReturn(Optional.of(createdTemplate));
        when(draftRepository.createDraft(any(ScheduleDraft.class))).thenAnswer(inv -> inv.getArgument(0));

        ScheduleDraftView draftView = createDraftUseCase.execute(
                orgId, siteId, actorUserId, futureWeekStart, false, false, null, createdTemplate.id()
        );

        ArgumentCaptor<ScheduleDraft> captor = ArgumentCaptor.forClass(ScheduleDraft.class);
        verify(draftRepository).createDraft(captor.capture());
        ScheduleDraft savedDraft = captor.getValue();

        assertThat(savedDraft.assignments()).hasSize(2);

        // Confirmar conservación exacta de horas locales en la semana futura
        DraftAssignment futureDay = savedDraft.assignments().stream().filter(a -> a.employeeId().equals(emp1)).findFirst().orElseThrow();
        LocalDateTime localDayStart = LocalDateTime.ofInstant(futureDay.interval().startsAt(), zoneId);
        LocalDateTime localDayEnd = LocalDateTime.ofInstant(futureDay.interval().endsAt(), zoneId);
        assertThat(localDayStart).isEqualTo(LocalDateTime.of(2026, 12, 14, 8, 0));
        assertThat(localDayEnd).isEqualTo(LocalDateTime.of(2026, 12, 14, 16, 0));

        DraftAssignment futureNight = savedDraft.assignments().stream().filter(a -> a.employeeId().equals(emp2)).findFirst().orElseThrow();
        LocalDateTime localNightStart = LocalDateTime.ofInstant(futureNight.interval().startsAt(), zoneId);
        LocalDateTime localNightEnd = LocalDateTime.ofInstant(futureNight.interval().endsAt(), zoneId);
        assertThat(localNightStart).isEqualTo(LocalDateTime.of(2026, 12, 19, 22, 0)); // Sábado 19 dic 22:00
        assertThat(localNightEnd).isEqualTo(LocalDateTime.of(2026, 12, 20, 6, 0));   // Domingo 20 dic 06:00

        // 4. Validación determinista: Estado limpio sin conflictos
        PolicyVersionSnapshot policy = new PolicyVersionSnapshot(UUID.randomUUID(), 1, 660, 2880);
        ValidationContext cleanCtx = new ValidationContext(
                orgId, siteId, futureSchedule.id(), futureWeekStart, zoneId,
                policy, null,
                Map.of(
                        emp1, new EmployeeSnapshot(emp1, "Ana López", pos1, true),
                        emp2, new EmployeeSnapshot(emp2, "Carlos Ruiz", pos2, true)
                ),
                Map.of(
                        pos1, new PositionSnapshot(pos1, "Cajera", true),
                        pos2, new PositionSnapshot(pos2, "Vigilante", true)
                ),
                List.of(), null,
                ZonedDateTime.of(futureWeekStart.minusDays(1).atTime(12, 0), zoneId).toInstant(),
                0L
        );

        ScheduleValidationResult cleanResult = ScheduleValidationEngine.validate(cleanCtx, savedDraft.assignments());
        assertThat(cleanResult.canPublish()).isTrue();
        assertThat(cleanResult.blockingErrors()).isEmpty();
    }

    @Test
    @DisplayName("Validación del borrador creado por plantilla detecta colaborador inactivo (EMPLOYEE_INACTIVE)")
    void validateDraft_detectsInactiveEmployee() {
        PolicyVersionSnapshot policy = new PolicyVersionSnapshot(UUID.randomUUID(), 1, 660, 2880);
        DraftAssignment assignment = new DraftAssignment(
                UUID.randomUUID(), orgId, UUID.randomUUID(), UUID.randomUUID(), null, null,
                emp1, pos1,
                ShiftInterval.of(
                        ZonedDateTime.of(futureWeekStart.atTime(8, 0), zoneId).toInstant(),
                        ZonedDateTime.of(futureWeekStart.atTime(16, 0), zoneId).toInstant()
                ),
                clock.instant(), clock.instant()
        );

        // emp1 está inactivo
        ValidationContext ctx = new ValidationContext(
                orgId, siteId, UUID.randomUUID(), futureWeekStart, zoneId,
                policy, null,
                Map.of(emp1, new EmployeeSnapshot(emp1, "Ana López", pos1, false)),
                Map.of(pos1, new PositionSnapshot(pos1, "Cajera", true)),
                List.of(), null,
                ZonedDateTime.of(futureWeekStart.minusDays(1).atTime(12, 0), zoneId).toInstant(),
                0L
        );

        ScheduleValidationResult result = ScheduleValidationEngine.validate(ctx, List.of(assignment));
        assertThat(result.canPublish()).isFalse();
        assertThat(result.blockingErrors()).anyMatch(e ->
                e.code() == BlockingErrorCode.EMPLOYEE_INACTIVE && emp1.equals(e.employeeId())
        );
    }

    @Test
    @DisplayName("Validación del borrador creado por plantilla detecta puesto inactivo (POSITION_INACTIVE)")
    void validateDraft_detectsInactivePosition() {
        PolicyVersionSnapshot policy = new PolicyVersionSnapshot(UUID.randomUUID(), 1, 660, 2880);
        DraftAssignment assignment = new DraftAssignment(
                UUID.randomUUID(), orgId, UUID.randomUUID(), UUID.randomUUID(), null, null,
                emp1, pos1,
                ShiftInterval.of(
                        ZonedDateTime.of(futureWeekStart.atTime(8, 0), zoneId).toInstant(),
                        ZonedDateTime.of(futureWeekStart.atTime(16, 0), zoneId).toInstant()
                ),
                clock.instant(), clock.instant()
        );

        // pos1 está inactivo
        ValidationContext ctx = new ValidationContext(
                orgId, siteId, UUID.randomUUID(), futureWeekStart, zoneId,
                policy, null,
                Map.of(emp1, new EmployeeSnapshot(emp1, "Ana López", pos1, true)),
                Map.of(pos1, new PositionSnapshot(pos1, "Cajera", false)),
                List.of(), null,
                ZonedDateTime.of(futureWeekStart.minusDays(1).atTime(12, 0), zoneId).toInstant(),
                0L
        );

        ScheduleValidationResult result = ScheduleValidationEngine.validate(ctx, List.of(assignment));
        assertThat(result.canPublish()).isFalse();
        assertThat(result.blockingErrors()).anyMatch(e ->
                e.code() == BlockingErrorCode.POSITION_INACTIVE
        );
    }

    @Test
    @DisplayName("Validación del borrador detecta indisponibilidad activa sobre turno nocturno (EMPLOYEE_UNAVAILABLE)")
    void validateDraft_detectsUnavailabilityOnNightShift() {
        PolicyVersionSnapshot policy = new PolicyVersionSnapshot(UUID.randomUUID(), 1, 660, 2880);

        // Turno nocturno: Sábado 19 dic 22:00 a Domingo 20 dic 06:00
        Instant nightStart = ZonedDateTime.of(futureWeekStart.plusDays(5).atTime(22, 0), zoneId).toInstant();
        Instant nightEnd = ZonedDateTime.of(futureWeekStart.plusDays(6).atTime(6, 0), zoneId).toInstant();

        DraftAssignment nightAssignment = new DraftAssignment(
                UUID.randomUUID(), orgId, UUID.randomUUID(), UUID.randomUUID(), null, null,
                emp2, pos2,
                ShiftInterval.of(nightStart, nightEnd),
                clock.instant(), clock.instant()
        );

        // Indisponibilidad activa de Carlos que solapa la madrugada del domingo (00:00 a 08:00)
        Instant unavailStart = ZonedDateTime.of(futureWeekStart.plusDays(6).atTime(0, 0), zoneId).toInstant();
        Instant unavailEnd = ZonedDateTime.of(futureWeekStart.plusDays(6).atTime(8, 0), zoneId).toInstant();
        UnavailabilitySnapshot unavail = new UnavailabilitySnapshot(
                UUID.randomUUID(), emp2, unavailStart, unavailEnd, false
        );

        ValidationContext ctx = new ValidationContext(
                orgId, siteId, UUID.randomUUID(), futureWeekStart, zoneId,
                policy, null,
                Map.of(emp2, new EmployeeSnapshot(emp2, "Carlos Ruiz", pos2, true)),
                Map.of(pos2, new PositionSnapshot(pos2, "Vigilante", true)),
                List.of(unavail), null,
                ZonedDateTime.of(futureWeekStart.minusDays(1).atTime(12, 0), zoneId).toInstant(),
                0L
        );

        ScheduleValidationResult result = ScheduleValidationEngine.validate(ctx, List.of(nightAssignment));
        assertThat(result.canPublish()).isFalse();
        assertThat(result.blockingErrors()).anyMatch(e ->
                e.code() == BlockingErrorCode.EMPLOYEE_UNAVAILABLE && emp2.equals(e.employeeId())
        );
    }

    @Test
    @DisplayName("Rechaza aplicar plantilla si pertenece a otra sede (site isolation)")
    void rejectsTemplateFromDifferentSite() {
        UUID tplId = UUID.randomUUID();
        PlanningTemplate otherSiteTemplate = new PlanningTemplate(
                tplId, orgId, otherSiteId, "Plantilla Otra Sede", null,
                null, 0, actorUserId, clock.instant(), clock.instant(), List.of()
        );
        Schedule schedule = Schedule.initial(orgId, siteId, futureWeekStart);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, futureWeekStart)).thenReturn(Optional.of(schedule));
        when(draftRepository.findOpenDraftBySchedule(orgId, schedule.id())).thenReturn(Optional.empty());
        when(templateRepository.findById(orgId, tplId)).thenReturn(Optional.of(otherSiteTemplate));

        assertThatThrownBy(() -> createDraftUseCase.execute(
                orgId, siteId, actorUserId, futureWeekStart, false, false, null, tplId
        ))
                .isInstanceOf(TemplateNotFoundException.class)
                .hasMessageContaining("no pertenece a la sede activa");
    }

    @Test
    @DisplayName("No sobrescribe si la semana destino ya cuenta con publicación vigente")
    void doesNotOverwritePublishedWeek() {
        UUID tplId = UUID.randomUUID();
        Schedule publishedSchedule = new Schedule(
                UUID.randomUUID(), orgId, siteId, futureWeekStart,
                UUID.randomUUID(), 1L, clock.instant(), clock.instant()
        );
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, futureWeekStart)).thenReturn(Optional.of(publishedSchedule));
        when(draftRepository.findOpenDraftBySchedule(orgId, publishedSchedule.id())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> createDraftUseCase.execute(
                orgId, siteId, actorUserId, futureWeekStart, false, false, null, tplId
        ))
                .isInstanceOf(ScheduleAlreadyPublishedException.class)
                .hasMessageContaining("ya cuenta con una publicación vigente");
    }

    @Test
    @DisplayName("No sobrescribe si la semana destino ya cuenta con un borrador abierto")
    void doesNotOverwriteExistingDraft() {
        UUID tplId = UUID.randomUUID();
        Schedule initialSchedule = Schedule.initial(orgId, siteId, futureWeekStart);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, futureWeekStart)).thenReturn(Optional.of(initialSchedule));
        ScheduleDraft openDraft = new ScheduleDraft(
                UUID.randomUUID(), orgId, initialSchedule.id(), null, DraftStatus.BORRADOR,
                null, null, actorUserId, 0L, clock.instant(), clock.instant(), List.of()
        );
        when(draftRepository.findOpenDraftBySchedule(orgId, initialSchedule.id())).thenReturn(Optional.of(openDraft));

        assertThatThrownBy(() -> createDraftUseCase.execute(
                orgId, siteId, actorUserId, futureWeekStart, false, false, null, tplId
        ))
                .isInstanceOf(DraftAlreadyExistsException.class)
                .hasMessageContaining("Ya existe un borrador abierto");
    }
}
