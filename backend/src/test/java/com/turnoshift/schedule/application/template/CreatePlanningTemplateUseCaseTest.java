package com.turnoshift.schedule.application.template;

import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.domain.ports.PlanningTemplateRepository;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.domain.ports.SourceWeekNotPublishedException;
import com.turnoshift.schedule.domain.ports.TemplateNameAlreadyExistsException;
import com.turnoshift.schedule.domain.template.PlanningTemplate;
import com.turnoshift.schedule.domain.template.PlanningTemplateShift;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: CreatePlanningTemplateUseCase — Guardado de Plantillas de Planificación Semanal")
class CreatePlanningTemplateUseCaseTest {

    @Mock
    private PlanningTemplateRepository templateRepository;
    @Mock
    private ScheduleRepository scheduleRepository;
    @Mock
    private SchedulePublicationRepository publicationRepository;
    @Mock
    private OrganizationConfigurationRepository organizationConfigurationRepository;

    private CreatePlanningTemplateUseCase useCase;

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID actorUserId = UUID.randomUUID();
    private final UUID pubId = UUID.randomUUID();
    private final UUID schedId = UUID.randomUUID();
    private final UUID emp1 = UUID.randomUUID();
    private final UUID emp2 = UUID.randomUUID();
    private final UUID pos1 = UUID.randomUUID();
    private final UUID pos2 = UUID.randomUUID();
    private final LocalDate weekStart = LocalDate.of(2026, 11, 9); // Lunes
    private final ZoneId zoneId = ZoneId.of("America/Bogota");
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-06T15:00:00Z"), ZoneId.of("UTC"));

    @BeforeEach
    void setUp() {
        useCase = new CreatePlanningTemplateUseCase(
                templateRepository,
                scheduleRepository,
                publicationRepository,
                organizationConfigurationRepository,
                clock
        );
    }

    @Test
    @DisplayName("Guarda exitosamente una plantilla extrayendo turnos diurnos y nocturnos en offsets locales")
    void execute_successfulCreation() {
        // Horario publicado existente
        Schedule schedule = new Schedule(
                schedId, orgId, siteId, weekStart, pubId, 1L,
                Instant.now(), Instant.now()
        );
        when(templateRepository.findByName(orgId, siteId, "Semana Estándar")).thenReturn(Optional.empty());
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));

        // Turno 1: Diurno normal (Lunes 08:00 a 16:00, día 0)
        Instant t1Start = weekStart.atTime(8, 0).atZone(zoneId).toInstant();
        Instant t1End = weekStart.atTime(16, 0).atZone(zoneId).toInstant();
        PublishedShiftRecord shift1 = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), schedId, weekStart, emp1, pos1,
                ShiftInterval.of(t1Start, t1End), "Empleado 1", "Puesto 1"
        );

        // Turno 2: Nocturno cruzando medianoche (Viernes 22:00 a Sábado 06:00, día 4 a día 5)
        LocalDate friday = weekStart.plusDays(4);
        LocalDate saturday = weekStart.plusDays(5);
        Instant t2Start = friday.atTime(22, 0).atZone(zoneId).toInstant();
        Instant t2End = saturday.atTime(6, 0).atZone(zoneId).toInstant();
        PublishedShiftRecord shift2 = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), schedId, weekStart, emp2, pos2,
                ShiftInterval.of(t2Start, t2End), "Empleado 2", "Puesto 2"
        );

        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, pubId))
                .thenReturn(List.of(shift1, shift2));

        OrganizationView orgView = new OrganizationView(
                orgId, "Org Test", "America/Bogota", 1L
        );
        when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(orgView));

        when(templateRepository.createTemplate(any(PlanningTemplate.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        PlanningTemplate result = useCase.execute(
                orgId, siteId, actorUserId, "Semana Estándar", "Plantilla de prueba", weekStart
        );

        assertThat(result).isNotNull();
        assertThat(result.name()).isEqualTo("Semana Estándar");
        assertThat(result.description()).isEqualTo("Plantilla de prueba");
        assertThat(result.sourcePublicationId()).isEqualTo(pubId);
        assertThat(result.shiftCount()).isEqualTo(2);
        assertThat(result.shifts()).hasSize(2);

        // Verificación Turno 1
        PlanningTemplateShift s1 = result.shifts().stream()
                .filter(s -> s.employeeId().equals(emp1))
                .findFirst().orElseThrow();
        assertThat(s1.startDayOffset()).isEqualTo(0); // Lunes
        assertThat(s1.startTime()).isEqualTo(LocalTime.of(8, 0));
        assertThat(s1.endDayOffset()).isEqualTo(0);
        assertThat(s1.endTime()).isEqualTo(LocalTime.of(16, 0));
        assertThat(s1.durationMinutes()).isEqualTo(480);
        assertThat(s1.positionId()).isEqualTo(pos1);

        // Verificación Turno 2 (Nocturno)
        PlanningTemplateShift s2 = result.shifts().stream()
                .filter(s -> s.employeeId().equals(emp2))
                .findFirst().orElseThrow();
        assertThat(s2.startDayOffset()).isEqualTo(4); // Viernes
        assertThat(s2.startTime()).isEqualTo(LocalTime.of(22, 0));
        assertThat(s2.endDayOffset()).isEqualTo(5); // Sábado (cruce de medianoche)
        assertThat(s2.endTime()).isEqualTo(LocalTime.of(6, 0));
        assertThat(s2.durationMinutes()).isEqualTo(480);
        assertThat(s2.positionId()).isEqualTo(pos2);
    }

    @Test
    @DisplayName("Falla si la semana indicada no cuenta con una publicación oficial")
    void execute_sourceWeekNotPublished_throwsException() {
        // Horario no publicado (sin currentPublicationId)
        Schedule schedule = new Schedule(
                schedId, orgId, siteId, weekStart, null, 0L,
                Instant.now(), Instant.now()
        );
        when(templateRepository.findByName(orgId, siteId, "Plantilla")).thenReturn(Optional.empty());
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));

        assertThatThrownBy(() -> useCase.execute(orgId, siteId, actorUserId, "Plantilla", null, weekStart))
                .isInstanceOf(SourceWeekNotPublishedException.class)
                .hasMessageContaining("no cuenta con una publicación oficial");
    }

    @Test
    @DisplayName("Falla si ya existe una plantilla con el mismo nombre en la sede")
    void execute_templateNameAlreadyExists_throwsException() {
        PlanningTemplate existing = new PlanningTemplate(
                UUID.randomUUID(), orgId, siteId, "Semana Duplicada", null, null, 0, actorUserId, Instant.now(), Instant.now(), List.of()
        );
        when(templateRepository.findByName(orgId, siteId, "Semana Duplicada")).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> useCase.execute(orgId, siteId, actorUserId, "Semana Duplicada", null, weekStart))
                .isInstanceOf(TemplateNameAlreadyExistsException.class)
                .hasMessageContaining("Ya existe una plantilla");
    }

    @Test
    @DisplayName("Falla si la fecha de semana no inicia en lunes")
    void execute_invalidWeekStartNotMonday_throwsException() {
        LocalDate tuesday = weekStart.plusDays(1);
        assertThatThrownBy(() -> useCase.execute(orgId, siteId, actorUserId, "Plantilla", null, tuesday))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("debe iniciar obligatoriamente en lunes");
    }

    @Test
    @DisplayName("Conserva las pausas planificadas como offsets relativos y duraciones en minutos")
    void execute_preservesPlannedBreaksInTemplate() {
        Schedule schedule = new Schedule(
                schedId, orgId, siteId, weekStart, pubId, 1L,
                Instant.now(), Instant.now()
        );
        when(templateRepository.findByName(orgId, siteId, "Semana Con Pausas")).thenReturn(Optional.empty());
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));

        OrganizationView orgView = new OrganizationView(orgId, "Org Test", zoneId.getId(), 1L);
        when(organizationConfigurationRepository.findOrganizationById(orgId)).thenReturn(Optional.of(orgView));

        // Turno con 2 pausas: una de 12:00 a 12:45 (offset 240m, dur 45m), otra de 15:00 a 15:15 (offset 420m, dur 15m)
        Instant t1Start = weekStart.atTime(8, 0).atZone(zoneId).toInstant();
        Instant t1End = weekStart.atTime(16, 0).atZone(zoneId).toInstant();

        com.turnoshift.schedule.domain.PlannedBreak b1 = new com.turnoshift.schedule.domain.PlannedBreak(
                UUID.randomUUID(), "DESCANSO_PRINCIPAL",
                weekStart.atTime(12, 0).atZone(zoneId).toInstant(),
                weekStart.atTime(12, 45).atZone(zoneId).toInstant(),
                false, true
        );
        com.turnoshift.schedule.domain.PlannedBreak b2 = new com.turnoshift.schedule.domain.PlannedBreak(
                UUID.randomUUID(), "PAUSA_OPERATIVA",
                weekStart.atTime(15, 0).atZone(zoneId).toInstant(),
                weekStart.atTime(15, 15).atZone(zoneId).toInstant(),
                true, false
        );

        PublishedShiftRecord shiftWithBreaks = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), schedId, weekStart, emp1, pos1,
                ShiftInterval.of(t1Start, t1End), "Empleado 1", "Puesto 1",
                siteId, "Sede Central", List.of(b1, b2)
        );

        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, pubId)).thenReturn(List.of(shiftWithBreaks));
        when(templateRepository.createTemplate(any(PlanningTemplate.class))).thenAnswer(inv -> inv.getArgument(0));

        PlanningTemplate result = useCase.execute(orgId, siteId, actorUserId, "Semana Con Pausas", null, weekStart);

        assertThat(result).isNotNull();
        assertThat(result.shifts()).hasSize(1);

        PlanningTemplateShift shift = result.shifts().get(0);
        assertThat(shift.breaks()).hasSize(2);

        com.turnoshift.schedule.domain.template.PlanningTemplateShiftBreak tb1 = shift.breaks().get(0);
        assertThat(tb1.breakType()).isEqualTo("DESCANSO_PRINCIPAL");
        assertThat(tb1.startOffsetMinutes()).isEqualTo(240); // 4 horas desde 08:00
        assertThat(tb1.durationMinutes()).isEqualTo(45);
        assertThat(tb1.isComputable()).isFalse();
        assertThat(tb1.reducesCoverage()).isTrue();

        com.turnoshift.schedule.domain.template.PlanningTemplateShiftBreak tb2 = shift.breaks().get(1);
        assertThat(tb2.breakType()).isEqualTo("PAUSA_OPERATIVA");
        assertThat(tb2.startOffsetMinutes()).isEqualTo(420); // 7 horas desde 08:00
        assertThat(tb2.durationMinutes()).isEqualTo(15);
        assertThat(tb2.isComputable()).isTrue();
        assertThat(tb2.reducesCoverage()).isFalse();
    }
}
