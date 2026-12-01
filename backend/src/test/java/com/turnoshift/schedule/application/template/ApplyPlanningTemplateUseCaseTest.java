package com.turnoshift.schedule.application.template;

import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.application.CreateScheduleDraftUseCase;
import com.turnoshift.schedule.application.ScheduleDraftView;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.DraftStatus;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.ports.DraftAlreadyExistsException;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.PlanningTemplateRepository;
import com.turnoshift.schedule.domain.ports.ScheduleAlreadyPublishedException;
import com.turnoshift.schedule.domain.ports.ScheduleDraftRepository;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.domain.ports.TemplateNotFoundException;
import com.turnoshift.schedule.domain.ports.TimezoneTransitionConflictException;
import com.turnoshift.schedule.domain.template.PlanningTemplate;
import com.turnoshift.schedule.domain.template.PlanningTemplateShift;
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
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: CreateScheduleDraftUseCase con templateId — Aplicación de Plantillas de Planificación")
class ApplyPlanningTemplateUseCaseTest {

    @Mock
    private ScheduleRepository scheduleRepository;
    @Mock
    private ScheduleDraftRepository draftRepository;
    @Mock
    private SchedulePublicationRepository publicationRepository;
    @Mock
    private OrganizationConfigurationRepository organizationConfigurationRepository;
    @Mock
    private PlanningOperationalLockPort operationalLockPort;
    @Mock
    private PlanningTemplateRepository templateRepository;

    private CreateScheduleDraftUseCase useCase;

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID actorUserId = UUID.randomUUID();
    private final UUID templateId = UUID.randomUUID();
    private final UUID emp1 = UUID.randomUUID();
    private final UUID emp2 = UUID.randomUUID();
    private final UUID pos1 = UUID.randomUUID();
    private final UUID pos2 = UUID.randomUUID();
    private final LocalDate weekStart = LocalDate.of(2026, 11, 16); // Lunes
    private final ZoneId zoneId = ZoneId.of("America/Bogota"); // UTC-5 constante, sin DST
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-06T15:00:00Z"), ZoneId.of("UTC"));

    @BeforeEach
    void setUp() {
        useCase = new CreateScheduleDraftUseCase(
                scheduleRepository,
                draftRepository,
                publicationRepository,
                organizationConfigurationRepository,
                operationalLockPort,
                clock,
                templateRepository
        );
    }

    private void mockOrganization(ZoneId zone) {
        OrganizationView org = new OrganizationView(
                orgId, "TurnoCorp", zone.getId(), 1L
        );
        when(organizationConfigurationRepository.findOrganizationById(orgId)).thenReturn(Optional.of(org));
    }

    @Test
    @DisplayName("Aplica exitosamente la plantilla proyectando turnos diurnos y nocturnos a la semana destino")
    void appliesTemplateSuccessfully() {
        mockOrganization(zoneId);

        // Turno diurno: Martes (offset 1) 08:00 a 16:00
        PlanningTemplateShift dayShift = new PlanningTemplateShift(
                UUID.randomUUID(), orgId, templateId,
                1, LocalTime.of(8, 0),
                1, LocalTime.of(16, 0),
                480, emp1, pos1,
                clock.instant()
        );

        // Turno nocturno: Domingo (offset 6) 22:00 a Lunes siguiente (offset 7) 06:00
        PlanningTemplateShift nightShift = new PlanningTemplateShift(
                UUID.randomUUID(), orgId, templateId,
                6, LocalTime.of(22, 0),
                7, LocalTime.of(6, 0),
                480, emp2, pos2,
                clock.instant()
        );

        PlanningTemplate template = new PlanningTemplate(
                templateId, orgId, siteId, "Plantilla Estándar", "Descripción prueba",
                UUID.randomUUID(), 2, actorUserId, clock.instant(), clock.instant(),
                List.of(dayShift, nightShift)
        );

        when(templateRepository.findById(orgId, templateId)).thenReturn(Optional.of(template));

        Schedule schedule = Schedule.initial(orgId, siteId, weekStart);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));
        when(draftRepository.findOpenDraftBySchedule(orgId, schedule.id())).thenReturn(Optional.empty());

        when(draftRepository.createDraft(any(ScheduleDraft.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        ScheduleDraftView result = useCase.execute(
                orgId, siteId, actorUserId, weekStart, false, false, null, templateId
        );

        assertThat(result).isNotNull();
        assertThat(result.scheduleId()).isEqualTo(schedule.id());
        assertThat(result.assignments()).hasSize(2);

        ArgumentCaptor<ScheduleDraft> draftCaptor = ArgumentCaptor.forClass(ScheduleDraft.class);
        verify(draftRepository).createDraft(draftCaptor.capture());
        ScheduleDraft savedDraft = draftCaptor.getValue();

        assertThat(savedDraft.assignments()).hasSize(2);

        // Verificar proyección de turno diurno (Martes 17 nov 2026, 08:00 a 16:00 Bogota UTC-5)
        Instant expectedDayStart = ZonedDateTime.of(2026, 11, 17, 8, 0, 0, 0, zoneId).toInstant();
        Instant expectedDayEnd = ZonedDateTime.of(2026, 11, 17, 16, 0, 0, 0, zoneId).toInstant();

        DraftAssignment foundDay = savedDraft.assignments().stream()
                .filter(a -> a.employeeId().equals(emp1))
                .findFirst().orElseThrow();
        assertThat(foundDay.positionId()).isEqualTo(pos1);
        assertThat(foundDay.interval().startsAt()).isEqualTo(expectedDayStart);
        assertThat(foundDay.interval().endsAt()).isEqualTo(expectedDayEnd);

        // Verificar proyección de turno nocturno (Domingo 22 nov 2026, 22:00 a Lunes 23 nov 06:00 Bogota UTC-5)
        Instant expectedNightStart = ZonedDateTime.of(2026, 11, 22, 22, 0, 0, 0, zoneId).toInstant();
        Instant expectedNightEnd = ZonedDateTime.of(2026, 11, 23, 6, 0, 0, 0, zoneId).toInstant();

        DraftAssignment foundNight = savedDraft.assignments().stream()
                .filter(a -> a.employeeId().equals(emp2))
                .findFirst().orElseThrow();
        assertThat(foundNight.positionId()).isEqualTo(pos2);
        assertThat(foundNight.interval().startsAt()).isEqualTo(expectedNightStart);
        assertThat(foundNight.interval().endsAt()).isEqualTo(expectedNightEnd);
    }

    @Test
    @DisplayName("Lanza ScheduleAlreadyPublishedException si la semana ya tiene una publicación vigente")
    void throwsWhenWeekAlreadyPublished() {
        Schedule publishedSchedule = new Schedule(
                UUID.randomUUID(), orgId, siteId, weekStart,
                UUID.randomUUID(), 1L, clock.instant(), clock.instant()
        );
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(publishedSchedule));
        when(draftRepository.findOpenDraftBySchedule(orgId, publishedSchedule.id())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> useCase.execute(
                orgId, siteId, actorUserId, weekStart, false, false, null, templateId
        ))
                .isInstanceOf(ScheduleAlreadyPublishedException.class)
                .hasMessageContaining("vigente");

        verify(draftRepository, never()).createDraft(any());
    }

    @Test
    @DisplayName("Lanza DraftAlreadyExistsException si ya existe un borrador abierto para la semana")
    void throwsWhenDraftAlreadyExists() {
        Schedule schedule = Schedule.initial(orgId, siteId, weekStart);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));

        ScheduleDraft openDraft = new ScheduleDraft(
                UUID.randomUUID(), orgId, schedule.id(), null, DraftStatus.BORRADOR,
                null, null, actorUserId, 0L, clock.instant(), clock.instant(), List.of()
        );
        when(draftRepository.findOpenDraftBySchedule(orgId, schedule.id())).thenReturn(Optional.of(openDraft));

        assertThatThrownBy(() -> useCase.execute(
                orgId, siteId, actorUserId, weekStart, false, false, null, templateId
        ))
                .isInstanceOf(DraftAlreadyExistsException.class)
                .hasMessageContaining("Ya existe un borrador abierto");

        verify(draftRepository, never()).createDraft(any());
    }

    @Test
    @DisplayName("Lanza TemplateNotFoundException si la plantilla no existe en la organización")
    void throwsWhenTemplateNotFound() {
        Schedule schedule = Schedule.initial(orgId, siteId, weekStart);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));
        when(draftRepository.findOpenDraftBySchedule(orgId, schedule.id())).thenReturn(Optional.empty());
        when(templateRepository.findById(orgId, templateId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> useCase.execute(
                orgId, siteId, actorUserId, weekStart, false, false, null, templateId
        ))
                .isInstanceOf(TemplateNotFoundException.class)
                .hasMessageContaining("Plantilla no encontrada");

        verify(draftRepository, never()).createDraft(any());
    }

    @Test
    @DisplayName("Lanza TimezoneTransitionConflictException si un turno cae en un gap de cambio de horario de verano")
    void throwsWhenShiftFallsInDstGap() {
        // En America/New_York, el domingo 8 de marzo de 2026 a las 02:00 los relojes saltan a las 03:00.
        // Las 02:30 no existe en esa fecha.
        ZoneId dstZone = ZoneId.of("America/New_York");
        mockOrganization(dstZone);

        LocalDate dstWeekStart = LocalDate.of(2026, 3, 2); // Lunes previo al cambio de horario (8 de marzo es domingo, offset 6)

        // Turno que inicia a las 02:30 el domingo (offset 6)
        PlanningTemplateShift gapShift = new PlanningTemplateShift(
                UUID.randomUUID(), orgId, templateId,
                6, LocalTime.of(2, 30),
                6, LocalTime.of(10, 30),
                480, emp1, pos1,
                clock.instant()
        );

        PlanningTemplate template = new PlanningTemplate(
                templateId, orgId, siteId, "Plantilla con DST Gap", "Prueba",
                UUID.randomUUID(), 1, actorUserId, clock.instant(), clock.instant(),
                List.of(gapShift)
        );

        when(templateRepository.findById(orgId, templateId)).thenReturn(Optional.of(template));

        Schedule schedule = Schedule.initial(orgId, siteId, dstWeekStart);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, dstWeekStart)).thenReturn(Optional.of(schedule));
        when(draftRepository.findOpenDraftBySchedule(orgId, schedule.id())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> useCase.execute(
                orgId, siteId, actorUserId, dstWeekStart, false, false, null, templateId
        ))
                .isInstanceOf(TimezoneTransitionConflictException.class)
                .hasMessageContaining("no existe en la zona horaria");

        verify(draftRepository, never()).createDraft(any());
    }

    @Test
    @DisplayName("Lanza excepción y revierte si una pausa relativa queda fuera del turno destino por acortamiento DST")
    void throwsWhenBreakFallsOutsideShiftDueToDstShortening() {
        ZoneId dstZone = ZoneId.of("America/New_York");
        mockOrganization(dstZone);

        LocalDate dstWeekStart = LocalDate.of(2026, 3, 2); // Domingo 8 de marzo es offset 6

        // Pausa planificada en minuto 400 con duración 30m (termina en minuto 430)
        com.turnoshift.schedule.domain.template.PlanningTemplateShiftBreak plannedBreak =
                new com.turnoshift.schedule.domain.template.PlanningTemplateShiftBreak(
                        UUID.randomUUID(), "DESCANSO_NOCTURNO", 400, 30, false, true
                );

        // Turno local: Domingo (offset 6) 00:00 a 08:00.
        // Debido al salto DST (02:00 -> 03:00 EST a EDT), dura físicamente 420 minutos (7 horas), no 480 minutos.
        // La pausa terminaría en el minuto 430, quedando 10 minutos fuera del intervalo destino.
        PlanningTemplateShift nightShift = new PlanningTemplateShift(
                UUID.randomUUID(), orgId, templateId,
                6, LocalTime.of(0, 0),
                6, LocalTime.of(8, 0),
                480, emp1, pos1, clock.instant(),
                List.of(plannedBreak)
        );

        PlanningTemplate template = new PlanningTemplate(
                templateId, orgId, siteId, "Plantilla DST Break Overflow", "Prueba",
                UUID.randomUUID(), 1, actorUserId, clock.instant(), clock.instant(),
                List.of(nightShift)
        );

        when(templateRepository.findById(orgId, templateId)).thenReturn(Optional.of(template));

        Schedule schedule = Schedule.initial(orgId, siteId, dstWeekStart);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, dstWeekStart)).thenReturn(Optional.of(schedule));
        when(draftRepository.findOpenDraftBySchedule(orgId, schedule.id())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> useCase.execute(
                orgId, siteId, actorUserId, dstWeekStart, false, false, null, templateId
        ))
                .isInstanceOf(com.turnoshift.schedule.domain.ScheduleDomainException.class)
                .hasMessageContaining("queda fuera del intervalo del turno destino");

        verify(draftRepository, never()).createDraft(any());
    }

    @Test
    @DisplayName("Lanza TemplateNotFoundException si la plantilla pertenece a otra sede de la organización")
    void throwsWhenTemplateBelongsToDifferentSite() {
        UUID otherSiteId = UUID.randomUUID();
        PlanningTemplate template = new PlanningTemplate(
                templateId, orgId, otherSiteId, "Plantilla Otra Sede", "Prueba",
                UUID.randomUUID(), 1, actorUserId, clock.instant(), clock.instant(), List.of()
        );
        Schedule schedule = Schedule.initial(orgId, siteId, weekStart);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));
        when(draftRepository.findOpenDraftBySchedule(orgId, schedule.id())).thenReturn(Optional.empty());
        when(templateRepository.findById(orgId, templateId)).thenReturn(Optional.of(template));

        assertThatThrownBy(() -> useCase.execute(
                orgId, siteId, actorUserId, weekStart, false, false, null, templateId
        ))
                .isInstanceOf(TemplateNotFoundException.class)
                .hasMessageContaining("no pertenece a la sede activa");

        verify(draftRepository, never()).createDraft(any());
    }

    @Test
    @DisplayName("Aplica plantilla con pausas planificadas reconstruyendo instantes en semana destino y preservando snapshot de tipos desactivados")
    void appliesTemplateWithPlannedBreaks_reconstructsBreaksAtTargetWeekAndPreservesSnapshots() {
        mockOrganization(zoneId);

        // Turno en Lunes (offset 0), 08:00 a 16:00
        // Pausa 1: 12:00 (offset 240m, dur 45m), reducesCoverage = true, computable = false
        com.turnoshift.schedule.domain.template.PlanningTemplateShiftBreak tb1 =
                new com.turnoshift.schedule.domain.template.PlanningTemplateShiftBreak(
                        UUID.randomUUID(), "DESCANSO_PRINCIPAL", 240, 45, false, true
                );
        // Pausa 2: 15:00 (offset 420m, dur 15m), tipo desactivado en catálogo pero conservado en plantilla
        com.turnoshift.schedule.domain.template.PlanningTemplateShiftBreak tb2 =
                new com.turnoshift.schedule.domain.template.PlanningTemplateShiftBreak(
                        UUID.randomUUID(), "CATEGORIA_DESACTIVADA_HISTORICA", 420, 15, true, false
                );

        PlanningTemplateShift shiftWithBreaks = new PlanningTemplateShift(
                UUID.randomUUID(), orgId, templateId,
                0, LocalTime.of(8, 0),
                0, LocalTime.of(16, 0),
                480, emp1, pos1, clock.instant(),
                List.of(tb1, tb2)
        );

        PlanningTemplate template = new PlanningTemplate(
                templateId, orgId, siteId, "Plantilla con Pausas", "Descripción",
                UUID.randomUUID(), 1, actorUserId, clock.instant(), clock.instant(),
                List.of(shiftWithBreaks)
        );

        when(templateRepository.findById(orgId, templateId)).thenReturn(Optional.of(template));

        Schedule schedule = Schedule.initial(orgId, siteId, weekStart);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));
        when(draftRepository.findOpenDraftBySchedule(orgId, schedule.id())).thenReturn(Optional.empty());
        when(draftRepository.createDraft(any(ScheduleDraft.class))).thenAnswer(inv -> inv.getArgument(0));

        ScheduleDraftView result = useCase.execute(
                orgId, siteId, actorUserId, weekStart, false, false, null, templateId
        );

        assertThat(result).isNotNull();
        assertThat(result.assignments()).hasSize(1);

        DraftAssignment assignment = result.assignments().get(0);
        assertThat(assignment.plannedBreaks()).hasSize(2);

        // Pausa 1 proyectada en Lunes 16 nov 2026, 12:00 a 12:45
        com.turnoshift.schedule.domain.PlannedBreak pb1 = assignment.plannedBreaks().get(0);
        assertThat(pb1.breakType()).isEqualTo("DESCANSO_PRINCIPAL");
        Instant expectedPb1Start = ZonedDateTime.of(2026, 11, 16, 12, 0, 0, 0, zoneId).toInstant();
        Instant expectedPb1End = ZonedDateTime.of(2026, 11, 16, 12, 45, 0, 0, zoneId).toInstant();
        assertThat(pb1.breakStart()).isEqualTo(expectedPb1Start);
        assertThat(pb1.breakEnd()).isEqualTo(expectedPb1End);
        assertThat(pb1.isComputable()).isFalse();
        assertThat(pb1.reducesCoverage()).isTrue();

        // Pausa 2 proyectada en Lunes 16 nov 2026, 15:00 a 15:15 con snapshot intacto
        com.turnoshift.schedule.domain.PlannedBreak pb2 = assignment.plannedBreaks().get(1);
        assertThat(pb2.breakType()).isEqualTo("CATEGORIA_DESACTIVADA_HISTORICA");
        Instant expectedPb2Start = ZonedDateTime.of(2026, 11, 16, 15, 0, 0, 0, zoneId).toInstant();
        Instant expectedPb2End = ZonedDateTime.of(2026, 11, 16, 15, 15, 0, 0, zoneId).toInstant();
        assertThat(pb2.breakStart()).isEqualTo(expectedPb2Start);
        assertThat(pb2.breakEnd()).isEqualTo(expectedPb2End);
        assertThat(pb2.isComputable()).isTrue();
        assertThat(pb2.reducesCoverage()).isFalse();
    }
}
