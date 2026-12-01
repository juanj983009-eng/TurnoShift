package com.turnoshift.schedule.application;

import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.DraftStatus;
import com.turnoshift.schedule.domain.PlannedBreak;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDomainException;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakType;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakTypeRepository;
import com.turnoshift.schedule.domain.ports.AssignmentOutsideWeekException;
import com.turnoshift.schedule.domain.ports.DraftAssignmentNotFoundException;
import com.turnoshift.schedule.domain.ports.DraftNotEditableException;
import com.turnoshift.schedule.domain.ports.PastShiftModificationProhibitedException;
import com.turnoshift.schedule.domain.ports.ScheduleDraftRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.infrastructure.web.dto.PlannedBreakDto;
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
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: Draft Mutations Use Cases (Add, Update, Remove - RN-031, PROP-I3-01)")
class DraftMutationsUseCaseTest {

    @Mock
    private ScheduleDraftRepository draftRepository;
    @Mock
    private ScheduleRepository scheduleRepository;
    @Mock
    private OrganizationConfigurationRepository organizationConfigurationRepository;
    @Mock
    private OrganizationBreakTypeRepository breakTypeRepository;

    private Clock clock;
    private AddDraftAssignmentUseCase addUseCase;
    private UpdateDraftAssignmentUseCase updateUseCase;
    private RemoveDraftAssignmentUseCase removeUseCase;

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID scheduleId = UUID.randomUUID();
    private final UUID draftId = UUID.randomUUID();
    private final UUID actorUserId = UUID.randomUUID();
    private final UUID employeeId = UUID.randomUUID();
    private final UUID positionId = UUID.randomUUID();
    private final LocalDate weekStart = LocalDate.of(2026, 9, 21); // Lunes
    private final Instant now = Instant.parse("2026-09-20T10:00:00Z"); // Domingo antes de la semana

    @BeforeEach
    void setUp() {
        clock = Clock.fixed(now, ZoneOffset.UTC);
        addUseCase = new AddDraftAssignmentUseCase(draftRepository, scheduleRepository, organizationConfigurationRepository, clock, breakTypeRepository);
        updateUseCase = new UpdateDraftAssignmentUseCase(draftRepository, scheduleRepository, organizationConfigurationRepository, clock, breakTypeRepository);
        removeUseCase = new RemoveDraftAssignmentUseCase(draftRepository, scheduleRepository, clock);
    }

    private ScheduleDraft buildDraft(DraftStatus status, long lockVersion, List<DraftAssignment> assignments) {
        return new ScheduleDraft(
                draftId,
                orgId,
                scheduleId,
                null,
                status,
                status == DraftStatus.PUBLICADO ? UUID.randomUUID() : null,
                null,
                actorUserId,
                lockVersion,
                now,
                now,
                assignments
        );
    }

    private Schedule buildSchedule() {
        return new Schedule(
                scheduleId,
                orgId,
                siteId,
                weekStart,
                null,
                0L,
                now,
                now
        );
    }

    @Test
    @DisplayName("Adición exitosa de asignación en borrador")
    void adicionExitosa() {
        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 0L, List.of());
        Schedule schedule = buildSchedule();

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(new OrganizationView(orgId, "TurnoCorp", "UTC", 0L)));

        Instant startsAt = Instant.parse("2026-09-21T08:00:00Z");
        Instant endsAt = Instant.parse("2026-09-21T16:00:00Z");

        DraftAssignment createdAssignment = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, draftId,
                null, null, employeeId, positionId, ShiftInterval.of(startsAt, endsAt), now, now
        );
        ScheduleDraft updatedDraft = buildDraft(DraftStatus.BORRADOR, 1L, List.of(createdAssignment));
        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft), Optional.of(updatedDraft));

        ScheduleDraftView view = addUseCase.execute(orgId, draftId, actorUserId, employeeId, positionId, startsAt, endsAt, 0L);

        assertThat(view).isNotNull();
        assertThat(view.lockVersion()).isEqualTo(1L);
        assertThat(view.assignments()).hasSize(1);
        verify(draftRepository).insertAssignment(any(), eq(0L));
    }

    @Test
    @DisplayName("Rechazo de adición si el borrador no es editable")
    void adicionRechazadaBorradorNoEditable() {
        ScheduleDraft draft = buildDraft(DraftStatus.PUBLICADO, 1L, List.of());
        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));

        Instant startsAt = Instant.parse("2026-09-21T08:00:00Z");
        Instant endsAt = Instant.parse("2026-09-21T16:00:00Z");

        assertThatThrownBy(() -> addUseCase.execute(orgId, draftId, actorUserId, employeeId, positionId, startsAt, endsAt, 1L))
                .isInstanceOf(DraftNotEditableException.class);
    }

    @Test
    @DisplayName("Rechazo de adición de turno pasado (RN-031)")
    void adicionRechazadaTurnoPasadoRN031() {
        // Reloj dentro de la semana de planificación (martes a las 10:00 UTC)
        Instant tuesdayNow = Instant.parse("2026-09-22T10:00:00Z");
        Clock tuesdayClock = Clock.fixed(tuesdayNow, ZoneOffset.UTC);
        AddDraftAssignmentUseCase tuesdayAddUseCase = new AddDraftAssignmentUseCase(
                draftRepository, scheduleRepository, organizationConfigurationRepository, tuesdayClock
        );

        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 0L, List.of());
        Schedule schedule = buildSchedule();

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(new OrganizationView(orgId, "TurnoCorp", "UTC", 0L)));

        // startsAt anterior a tuesdayNow pero dentro de la semana (martes a las 08:00 UTC)
        Instant pastStartsAt = Instant.parse("2026-09-22T08:00:00Z");
        Instant endsAt = pastStartsAt.plusSeconds(28800);

        assertThatThrownBy(() -> tuesdayAddUseCase.execute(orgId, draftId, actorUserId, employeeId, positionId, pastStartsAt, endsAt, 0L))
                .isInstanceOf(PastShiftModificationProhibitedException.class);
    }

    @Test
    @DisplayName("Rechazo de adición fuera de los límites de la semana (PROP-I3-01)")
    void adicionRechazadaFueraDeSemana() {
        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 0L, List.of());
        Schedule schedule = buildSchedule();

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(new OrganizationView(orgId, "TurnoCorp", "UTC", 0L)));

        // Semana es 21 a 28 de septiembre. Turno en 29 de septiembre
        Instant nextWeekStart = Instant.parse("2026-09-29T08:00:00Z");
        Instant endsAt = nextWeekStart.plusSeconds(28800);

        assertThatThrownBy(() -> addUseCase.execute(orgId, draftId, actorUserId, employeeId, positionId, nextWeekStart, endsAt, 0L))
                .isInstanceOf(AssignmentOutsideWeekException.class);
    }

    @Test
    @DisplayName("Actualización exitosa de asignación en borrador")
    void actualizacionExitosa() {
        UUID draftAssignId = UUID.randomUUID();
        ShiftInterval origInterval = ShiftInterval.of(
                Instant.parse("2026-09-21T08:00:00Z"),
                Instant.parse("2026-09-21T16:00:00Z")
        );
        DraftAssignment existing = new DraftAssignment(
                draftAssignId, orgId, scheduleId, draftId,
                null, null, employeeId, positionId, origInterval, now, now
        );
        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 1L, List.of(existing));
        Schedule schedule = buildSchedule();

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(new OrganizationView(orgId, "TurnoCorp", "UTC", 0L)));

        Instant newStartsAt = Instant.parse("2026-09-21T09:00:00Z");
        Instant newEndsAt = Instant.parse("2026-09-21T17:00:00Z");

        DraftAssignment updatedAssign = new DraftAssignment(
                draftAssignId, orgId, scheduleId, draftId,
                null, null, employeeId, positionId, ShiftInterval.of(newStartsAt, newEndsAt), now, now
        );
        ScheduleDraft updatedDraft = buildDraft(DraftStatus.BORRADOR, 2L, List.of(updatedAssign));
        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft), Optional.of(updatedDraft));

        ScheduleDraftView view = updateUseCase.execute(
                orgId, draftId, draftAssignId, actorUserId, employeeId, positionId, newStartsAt, newEndsAt, 1L
        );

        assertThat(view).isNotNull();
        assertThat(view.lockVersion()).isEqualTo(2L);
        verify(draftRepository).updateAssignment(any(), eq(1L));
    }

    @Test
    @DisplayName("Rechazo de actualización sobre turno publicado ya iniciado (RN-031)")
    void actualizacionRechazadaTurnoPublicadoYaIniciadoRN031() {
        UUID draftAssignId = UUID.randomUUID();
        UUID assignmentId = UUID.randomUUID();
        UUID baseRevisionId = UUID.randomUUID();

        // El turno comenzó a las 09:00, y 'now' es las 10:00 (ya iniciado)
        ShiftInterval pastInterval = ShiftInterval.of(
                now.minusSeconds(3600),
                now.plusSeconds(18000)
        );
        DraftAssignment existing = new DraftAssignment(
                draftAssignId, orgId, scheduleId, draftId,
                assignmentId, baseRevisionId, employeeId, positionId, pastInterval, now, now
        );
        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 0L, List.of(existing));
        Schedule schedule = buildSchedule();

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(new OrganizationView(orgId, "TurnoCorp", "UTC", 0L)));

        Instant newStartsAt = Instant.parse("2026-09-21T08:00:00Z");
        Instant newEndsAt = Instant.parse("2026-09-21T16:00:00Z");

        assertThatThrownBy(() -> updateUseCase.execute(
                orgId, draftId, draftAssignId, actorUserId, employeeId, positionId, newStartsAt, newEndsAt, 0L
        )).isInstanceOf(PastShiftModificationProhibitedException.class);
    }

    @Test
    @DisplayName("Eliminación exitosa de asignación en borrador")
    void eliminacionExitosa() {
        UUID draftAssignId = UUID.randomUUID();
        ShiftInterval interval = ShiftInterval.of(
                Instant.parse("2026-09-21T08:00:00Z"),
                Instant.parse("2026-09-21T16:00:00Z")
        );
        DraftAssignment existing = new DraftAssignment(
                draftAssignId, orgId, scheduleId, draftId,
                null, null, employeeId, positionId, interval, now, now
        );
        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 1L, List.of(existing));
        ScheduleDraft updatedDraft = buildDraft(DraftStatus.BORRADOR, 2L, List.of());
        Schedule schedule = buildSchedule();

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft), Optional.of(updatedDraft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));

        ScheduleDraftView view = removeUseCase.execute(orgId, draftId, draftAssignId, actorUserId, 1L);

        assertThat(view).isNotNull();
        assertThat(view.assignments()).isEmpty();
        verify(draftRepository).deleteAssignment(orgId, draftId, draftAssignId, 1L);
    }

    @Test
    @DisplayName("Rechazo de eliminación sobre turno publicado ya iniciado (RN-031)")
    void eliminacionRechazadaTurnoPublicadoYaIniciadoRN031() {
        UUID draftAssignId = UUID.randomUUID();
        UUID assignmentId = UUID.randomUUID();
        UUID baseRevisionId = UUID.randomUUID();

        // Turno ya iniciado
        ShiftInterval pastInterval = ShiftInterval.of(
                now.minusSeconds(3600),
                now.plusSeconds(18000)
        );
        DraftAssignment existing = new DraftAssignment(
                draftAssignId, orgId, scheduleId, draftId,
                assignmentId, baseRevisionId, employeeId, positionId, pastInterval, now, now
        );
        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 0L, List.of(existing));

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));

        assertThatThrownBy(() -> removeUseCase.execute(orgId, draftId, draftAssignId, actorUserId, 0L))
                .isInstanceOf(PastShiftModificationProhibitedException.class);
    }

    @Test
    @DisplayName("Adición exitosa con pausas planificadas resolviendo atributos del catálogo")
    void adicionExitosaConPausasPlanificadas() {
        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 0L, List.of());
        Schedule schedule = buildSchedule();

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(new OrganizationView(orgId, "TurnoCorp", "UTC", 0L)));

        Instant startsAt = Instant.parse("2026-09-21T08:00:00Z");
        Instant endsAt = Instant.parse("2026-09-21T16:00:00Z");
        Instant breakStart = Instant.parse("2026-09-21T12:00:00Z");
        Instant breakEnd = Instant.parse("2026-09-21T12:30:00Z");

        OrganizationBreakType type = new OrganizationBreakType(
                UUID.randomUUID(), orgId, "DESCANSO_CORTO", "Descanso corto",
                false, true, true, 0L, now, now
        );
        when(breakTypeRepository.findByCode(orgId, "DESCANSO_CORTO")).thenReturn(Optional.of(type));

        PlannedBreakDto breakDto = new PlannedBreakDto(null, "DESCANSO_CORTO", breakStart, breakEnd, null, null);

        DraftAssignment createdAssignment = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, draftId,
                null, null, employeeId, positionId, ShiftInterval.of(startsAt, endsAt), now, now,
                List.of(new PlannedBreak(UUID.randomUUID(), "DESCANSO_CORTO", breakStart, breakEnd, false, true))
        );
        ScheduleDraft updatedDraft = buildDraft(DraftStatus.BORRADOR, 1L, List.of(createdAssignment));
        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft), Optional.of(updatedDraft));

        ScheduleDraftView view = addUseCase.execute(
                orgId, draftId, actorUserId, employeeId, positionId, startsAt, endsAt, 0L, List.of(breakDto)
        );

        assertThat(view).isNotNull();
        assertThat(view.assignments()).hasSize(1);

        ArgumentCaptor<DraftAssignment> captor = ArgumentCaptor.forClass(DraftAssignment.class);
        verify(draftRepository).insertAssignment(captor.capture(), eq(0L));
        DraftAssignment inserted = captor.getValue();
        assertThat(inserted.plannedBreaks()).hasSize(1);
        PlannedBreak pb = inserted.plannedBreaks().get(0);
        assertThat(pb.breakType()).isEqualTo("DESCANSO_CORTO");
        assertThat(pb.isComputable()).isFalse();
        assertThat(pb.reducesCoverage()).isTrue();
    }

    @Test
    @DisplayName("Rechazo de adición cuando la pausa planificada desborda el turno")
    void adicionRechazadaPausaFueraDeTurno() {
        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 0L, List.of());
        Schedule schedule = buildSchedule();

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(new OrganizationView(orgId, "TurnoCorp", "UTC", 0L)));

        Instant startsAt = Instant.parse("2026-09-21T08:00:00Z");
        Instant endsAt = Instant.parse("2026-09-21T16:00:00Z");
        // Pausa termina a las 16:30 (fuera de turno)
        PlannedBreakDto breakDto = new PlannedBreakDto(
                null, "DESCANSO", Instant.parse("2026-09-21T15:00:00Z"), Instant.parse("2026-09-21T16:30:00Z"), null, null
        );

        assertThatThrownBy(() -> addUseCase.execute(
                orgId, draftId, actorUserId, employeeId, positionId, startsAt, endsAt, 0L, List.of(breakDto)
        )).isInstanceOf(ScheduleDomainException.class)
                .hasMessageContaining("totalmente contenida");
    }

    @Test
    @DisplayName("Rechazo de adición cuando existen pausas planificadas solapadas")
    void adicionRechazadaPausasSolapadas() {
        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 0L, List.of());
        Schedule schedule = buildSchedule();

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(new OrganizationView(orgId, "TurnoCorp", "UTC", 0L)));

        Instant startsAt = Instant.parse("2026-09-21T08:00:00Z");
        Instant endsAt = Instant.parse("2026-09-21T16:00:00Z");

        OrganizationBreakType type = new OrganizationBreakType(
                UUID.randomUUID(), orgId, "DESCANSO", "Descanso", false, true, true, 0L, now, now
        );
        when(breakTypeRepository.findByCode(orgId, "DESCANSO")).thenReturn(Optional.of(type));

        PlannedBreakDto b1 = new PlannedBreakDto(
                null, "DESCANSO", Instant.parse("2026-09-21T10:00:00Z"), Instant.parse("2026-09-21T10:30:00Z"), null, null
        );
        PlannedBreakDto b2 = new PlannedBreakDto(
                null, "DESCANSO", Instant.parse("2026-09-21T10:15:00Z"), Instant.parse("2026-09-21T10:45:00Z"), null, null
        );

        assertThatThrownBy(() -> addUseCase.execute(
                orgId, draftId, actorUserId, employeeId, positionId, startsAt, endsAt, 0L, List.of(b1, b2)
        )).isInstanceOf(ScheduleDomainException.class)
                .hasMessageContaining("no pueden solaparse entre sí");
    }

    @Test
    @DisplayName("Rechazo de adición con tipo de pausa inactivo en el catálogo")
    void adicionRechazadaTipoPausaInactivo() {
        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 0L, List.of());
        Schedule schedule = buildSchedule();

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(new OrganizationView(orgId, "TurnoCorp", "UTC", 0L)));

        Instant startsAt = Instant.parse("2026-09-21T08:00:00Z");
        Instant endsAt = Instant.parse("2026-09-21T16:00:00Z");

        OrganizationBreakType inactiveType = new OrganizationBreakType(
                UUID.randomUUID(), orgId, "INACTIVO", "Tipo Inactivo", false, true, false, 0L, now, now
        );
        when(breakTypeRepository.findByCode(orgId, "INACTIVO")).thenReturn(Optional.of(inactiveType));

        PlannedBreakDto b = new PlannedBreakDto(
                null, "INACTIVO", Instant.parse("2026-09-21T10:00:00Z"), Instant.parse("2026-09-21T10:30:00Z"), null, null
        );

        assertThatThrownBy(() -> addUseCase.execute(
                orgId, draftId, actorUserId, employeeId, positionId, startsAt, endsAt, 0L, List.of(b)
        )).isInstanceOf(ScheduleDomainException.class)
                .hasMessageContaining("inactivo");
    }

    @Test
    @DisplayName("Actualización: conserva snapshot de pausa existente aunque su categoría esté inactiva o cambie en el catálogo")
    void actualizacionConservaSnapshotPausaExistente() {
        UUID draftAssignId = UUID.randomUUID();
        UUID breakId = UUID.randomUUID();
        Instant startsAt = Instant.parse("2026-09-21T08:00:00Z");
        Instant endsAt = Instant.parse("2026-09-21T16:00:00Z");
        Instant breakStart = Instant.parse("2026-09-21T12:00:00Z");
        Instant breakEnd = Instant.parse("2026-09-21T13:00:00Z");

        // Pausa existente guardada con isComputable = true, reducesCoverage = false
        PlannedBreak existingBreak = new PlannedBreak(
                breakId, "PAUSA_ANTIGUA", breakStart, breakEnd, true, false
        );
        DraftAssignment existing = new DraftAssignment(
                draftAssignId, orgId, scheduleId, draftId,
                null, null, employeeId, positionId, ShiftInterval.of(startsAt, endsAt), now, now,
                List.of(existingBreak)
        );
        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 1L, List.of(existing));
        Schedule schedule = buildSchedule();

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(new OrganizationView(orgId, "TurnoCorp", "UTC", 0L)));

        // Al editar se envían las mismas horas de turno pero el DTO de la pausa conserva su ID y tipo
        PlannedBreakDto breakDto = new PlannedBreakDto(
                breakId, "PAUSA_ANTIGUA", breakStart, breakEnd, null, null
        );

        ScheduleDraft updatedDraft = buildDraft(DraftStatus.BORRADOR, 2L, List.of(existing));
        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft), Optional.of(updatedDraft));

        ScheduleDraftView view = updateUseCase.execute(
                orgId, draftId, draftAssignId, actorUserId, employeeId, positionId, startsAt, endsAt, 1L, List.of(breakDto)
        );

        assertThat(view).isNotNull();
        ArgumentCaptor<DraftAssignment> captor = ArgumentCaptor.forClass(DraftAssignment.class);
        verify(draftRepository).updateAssignment(captor.capture(), eq(1L));
        DraftAssignment updated = captor.getValue();
        assertThat(updated.plannedBreaks()).hasSize(1);
        PlannedBreak pb = updated.plannedBreaks().get(0);
        assertThat(pb.id()).isEqualTo(breakId);
        assertThat(pb.breakType()).isEqualTo("PAUSA_ANTIGUA");
        assertThat(pb.isComputable()).isTrue();
        assertThat(pb.reducesCoverage()).isFalse();
    }

    @Test
    @DisplayName("Actualización: reclasificar pausa consulta el catálogo y rechaza si el nuevo tipo está inactivo")
    void actualizacionReclasificarPausaRechazaSiInactivo() {
        UUID draftAssignId = UUID.randomUUID();
        UUID breakId = UUID.randomUUID();
        Instant startsAt = Instant.parse("2026-09-21T08:00:00Z");
        Instant endsAt = Instant.parse("2026-09-21T16:00:00Z");

        PlannedBreak existingBreak = new PlannedBreak(
                breakId, "DESCANSO", Instant.parse("2026-09-21T12:00:00Z"), Instant.parse("2026-09-21T13:00:00Z"), false, true
        );
        DraftAssignment existing = new DraftAssignment(
                draftAssignId, orgId, scheduleId, draftId,
                null, null, employeeId, positionId, ShiftInterval.of(startsAt, endsAt), now, now,
                List.of(existingBreak)
        );
        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 1L, List.of(existing));
        Schedule schedule = buildSchedule();

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(new OrganizationView(orgId, "TurnoCorp", "UTC", 0L)));

        // Reclasifica a "NUEVA_CATEGORIA" que está inactiva en el catálogo
        OrganizationBreakType inactiveType = new OrganizationBreakType(
                UUID.randomUUID(), orgId, "NUEVA_CATEGORIA", "Nueva Inactiva", false, true, false, 0L, now, now
        );
        when(breakTypeRepository.findByCode(orgId, "NUEVA_CATEGORIA")).thenReturn(Optional.of(inactiveType));

        PlannedBreakDto reclassifiedDto = new PlannedBreakDto(
                breakId, "NUEVA_CATEGORIA", Instant.parse("2026-09-21T12:00:00Z"), Instant.parse("2026-09-21T13:00:00Z"), null, null
        );

        assertThatThrownBy(() -> updateUseCase.execute(
                orgId, draftId, draftAssignId, actorUserId, employeeId, positionId, startsAt, endsAt, 1L, List.of(reclassifiedDto)
        )).isInstanceOf(ScheduleDomainException.class)
                .hasMessageContaining("inactivo");
    }
}

