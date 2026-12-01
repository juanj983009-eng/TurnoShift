package com.turnoshift.schedule.application;

import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.DraftStatus;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.SchedulePublication;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.domain.ports.DraftAlreadyExistsException;
import com.turnoshift.schedule.domain.ports.DraftNotFoundException;
import com.turnoshift.schedule.domain.ports.DraftNotEditableException;
import com.turnoshift.schedule.domain.ports.InvalidScheduleWeekStartException;
import com.turnoshift.schedule.domain.ports.PlanningContextSnapshotPort;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.PolicyNotConfiguredException;
import com.turnoshift.schedule.domain.ports.PreviousWeekNotPublishedException;
import com.turnoshift.schedule.domain.ports.ScheduleDraftRepository;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.domain.ports.TimezoneTransitionConflictException;
import com.turnoshift.schedule.domain.SchedulePublicationChangedException;
import com.turnoshift.schedule.domain.validation.FrontierShiftsSnapshot;
import com.turnoshift.schedule.domain.validation.PolicyVersionSnapshot;
import com.turnoshift.schedule.domain.validation.ScheduleValidationResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: Schedule Draft Lifecycle & Query Use Cases (Get, Create, Discard, Validate, Preview)")
class ScheduleDraftQueryAndLifecycleUseCaseTest {

    @Mock
    private ScheduleRepository scheduleRepository;
    @Mock
    private ScheduleDraftRepository draftRepository;
    @Mock
    private SchedulePublicationRepository publicationRepository;
    @Mock
    private PlanningContextSnapshotPort snapshotPort;
    @Mock
    private OrganizationConfigurationRepository organizationConfigurationRepository;
    @Mock
    private PlanningOperationalLockPort operationalLockPort;

    private Clock clock;
    private GetWeeklyScheduleUseCase getWeeklyScheduleUseCase;
    private CreateScheduleDraftUseCase createScheduleDraftUseCase;
    private GetScheduleDraftUseCase getScheduleDraftUseCase;
    private DiscardScheduleDraftUseCase discardScheduleDraftUseCase;
    private ValidateScheduleDraftUseCase validateScheduleDraftUseCase;
    private PreviewSchedulePublicationUseCase previewSchedulePublicationUseCase;

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID scheduleId = UUID.randomUUID();
    private final UUID draftId = UUID.randomUUID();
    private final UUID actorUserId = UUID.randomUUID();
    private final UUID employeeId = UUID.randomUUID();
    private final UUID positionId = UUID.randomUUID();
    private final UUID policyVersionId = UUID.randomUUID();
    private final LocalDate weekStart = LocalDate.of(2026, 9, 21); // Lunes
    private final Instant now = Instant.parse("2026-09-20T10:00:00Z");

    @BeforeEach
    void setUp() {
        clock = Clock.fixed(now, ZoneOffset.UTC);
        getWeeklyScheduleUseCase = new GetWeeklyScheduleUseCase(
                scheduleRepository, draftRepository, publicationRepository, snapshotPort, organizationConfigurationRepository
        );
        createScheduleDraftUseCase = new CreateScheduleDraftUseCase(
                scheduleRepository, draftRepository, publicationRepository, organizationConfigurationRepository, operationalLockPort, clock
        );
        getScheduleDraftUseCase = new GetScheduleDraftUseCase(draftRepository, scheduleRepository);
        discardScheduleDraftUseCase = new DiscardScheduleDraftUseCase(draftRepository);
        validateScheduleDraftUseCase = new ValidateScheduleDraftUseCase(
                draftRepository, scheduleRepository, snapshotPort, organizationConfigurationRepository, clock
        );
        previewSchedulePublicationUseCase = new PreviewSchedulePublicationUseCase(validateScheduleDraftUseCase);
    }

    private void mockOrg() {
        when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(new OrganizationView(orgId, "TurnoCorp", "UTC", 0L)));
    }

    @Test
    @DisplayName("GetWeeklyScheduleUseCase retorna estado completo cuando existe publicación y borrador")
    void getWeeklyScheduleCompleto() {
        UUID pubId = UUID.randomUUID();
        Schedule schedule = new Schedule(scheduleId, orgId, siteId, weekStart, pubId, 1L, now, now);
        SchedulePublication pub = new SchedulePublication(
                pubId, orgId, scheduleId, 1, null, policyVersionId,
                ZoneId.of("UTC"), com.turnoshift.schedule.domain.PublicationOrigin.INICIAL,
                UUID.randomUUID(), now, List.of()
        );
        ScheduleDraft draft = new ScheduleDraft(
                draftId, orgId, scheduleId, pubId, DraftStatus.BORRADOR,
                null, null, actorUserId, 0L, now, now, List.of()
        );
        PolicyVersionSnapshot policy = new PolicyVersionSnapshot(policyVersionId, 1, 720, 2400);

        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));
        when(snapshotPort.findActivePolicySnapshot(orgId)).thenReturn(Optional.of(policy));
        when(publicationRepository.findCurrentPublication(orgId, scheduleId)).thenReturn(Optional.of(pub));
        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, pubId))
                .thenReturn(List.of());
        when(draftRepository.findOpenDraftBySchedule(orgId, scheduleId)).thenReturn(Optional.of(draft));

        WeeklyScheduleStateView state = getWeeklyScheduleUseCase.execute(orgId, siteId, weekStart);

        assertThat(state).isNotNull();
        assertThat(state.schedule()).isEqualTo(schedule);
        assertThat(state.currentPublication()).isEqualTo(pub);
        assertThat(state.activeDraft()).isEqualTo(draft);
        assertThat(state.isDraftOutdated()).isFalse();
        assertThat(state.currentPolicy()).isEqualTo(policy);
    }

    @Test
    @DisplayName("GetWeeklyScheduleUseCase retorna estado vacío si el schedule no existe")
    void getWeeklyScheduleSinSchedule() {
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.empty());
        when(snapshotPort.findActivePolicySnapshot(orgId)).thenReturn(Optional.empty());

        WeeklyScheduleStateView state = getWeeklyScheduleUseCase.execute(orgId, siteId, weekStart);

        assertThat(state).isNotNull();
        assertThat(state.schedule()).isNull();
        assertThat(state.currentPublication()).isNull();
        assertThat(state.activeDraft()).isNull();
        assertThat(state.isDraftOutdated()).isFalse();
        assertThat(state.currentPolicy()).isNull();
    }

    @Test
    @DisplayName("CreateScheduleDraftUseCase crea borrador vacío si initializeFromCurrentPublication es false")
    void createScheduleDraftVacio() {
        Schedule schedule = new Schedule(scheduleId, orgId, siteId, weekStart, null, 0L, now, now);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));
        when(draftRepository.findOpenDraftBySchedule(orgId, scheduleId)).thenReturn(Optional.empty());

        ScheduleDraftView result = createScheduleDraftUseCase.execute(orgId, siteId, actorUserId, weekStart, false);

        assertThat(result).isNotNull();
        assertThat(result.status()).isEqualTo(DraftStatus.BORRADOR);
        assertThat(result.assignments()).isEmpty();
        assertThat(result.basePublicationId()).isNull();
        verify(operationalLockPort).acquirePlanningLock(orgId);
        verify(draftRepository).createDraft(any());
    }

    @Test
    @DisplayName("CreateScheduleDraftUseCase clona turnos de la publicación vigente si initializeFromCurrentPublication es true")
    void createScheduleDraftClonaPublicacion() {
        UUID pubId = UUID.randomUUID();
        Schedule schedule = new Schedule(scheduleId, orgId, siteId, weekStart, pubId, 1L, now, now);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));
        when(draftRepository.findOpenDraftBySchedule(orgId, scheduleId)).thenReturn(Optional.empty());

        PublishedShiftRecord publishedShift = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), employeeId, positionId,
                Instant.parse("2026-09-21T08:00:00Z"), Instant.parse("2026-09-21T16:00:00Z"),
                "Juan Perez", "Cajero", scheduleId, weekStart
        );
        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, pubId))
                .thenReturn(List.of(publishedShift));

        ScheduleDraftView result = createScheduleDraftUseCase.execute(orgId, siteId, actorUserId, weekStart, true);

        assertThat(result).isNotNull();
        assertThat(result.basePublicationId()).isEqualTo(pubId);
        assertThat(result.assignments()).hasSize(1);
        DraftAssignment cloned = result.assignments().get(0);
        assertThat(cloned.assignmentId()).isEqualTo(publishedShift.assignmentId());
        assertThat(cloned.baseRevisionId()).isEqualTo(publishedShift.assignmentRevisionId());
        verify(operationalLockPort).acquirePlanningLock(orgId);
        verify(draftRepository).createDraft(any());
    }

    @Test
    @DisplayName("CreateScheduleDraftUseCase conserva basePublicationId al crear borrador vacío sobre semana publicada")
    void createScheduleDraftVacioConservaBasePublicationId() {
        UUID pubId = UUID.randomUUID();
        Schedule schedule = new Schedule(scheduleId, orgId, siteId, weekStart, pubId, 1L, now, now);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));
        when(draftRepository.findOpenDraftBySchedule(orgId, scheduleId)).thenReturn(Optional.empty());

        ScheduleDraftView result = createScheduleDraftUseCase.execute(orgId, siteId, actorUserId, weekStart, false);

        assertThat(result).isNotNull();
        assertThat(result.status()).isEqualTo(DraftStatus.BORRADOR);
        assertThat(result.assignments()).isEmpty();
        assertThat(result.basePublicationId()).isEqualTo(pubId);
        verify(operationalLockPort).acquirePlanningLock(orgId);
        verify(draftRepository).createDraft(any());
    }

    @Test
    @DisplayName("CreateScheduleDraftUseCase rechaza con 409 DraftAlreadyExistsException si ya hay un borrador abierto")
    void createScheduleDraftRechazaConflictoBorradorAbierto() {
        Schedule schedule = new Schedule(scheduleId, orgId, siteId, weekStart, null, 0L, now, now);
        ScheduleDraft existing = new ScheduleDraft(
                draftId, orgId, scheduleId, null, DraftStatus.BORRADOR,
                null, null, actorUserId, 0L, now, now, List.of()
        );
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));
        when(draftRepository.findOpenDraftBySchedule(orgId, scheduleId)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> createScheduleDraftUseCase.execute(orgId, siteId, actorUserId, weekStart, false))
                .isInstanceOf(DraftAlreadyExistsException.class);
    }

    @Test
    @DisplayName("CreateScheduleDraftUseCase rechaza 400 si fecha no es lunes")
    void createScheduleDraftRechazaFechaNoLunes() {
        LocalDate sunday = LocalDate.of(2026, 9, 20);

        assertThatThrownBy(() -> createScheduleDraftUseCase.execute(orgId, siteId, actorUserId, sunday, false))
                .isInstanceOf(InvalidScheduleWeekStartException.class);
    }

    @Test
    @DisplayName("CreateScheduleDraftUseCase copia exitosamente turnos de la semana anterior preservando día y hora local con turnos nocturnos")
    void createScheduleDraftCopiaSemanaAnteriorExitoso() {
        when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(new OrganizationView(orgId, "TurnoCorp", "Europe/Madrid", 0L)));

        LocalDate prevWeekStart = weekStart.minusWeeks(1); // 2026-09-14
        UUID prevPubId = UUID.randomUUID();
        UUID prevScheduleId = UUID.randomUUID();
        Schedule prevSchedule = new Schedule(prevScheduleId, orgId, siteId, prevWeekStart, prevPubId, 1L, now, now);

        Schedule currentSchedule = new Schedule(scheduleId, orgId, siteId, weekStart, null, 0L, now, now);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(currentSchedule));
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, prevWeekStart)).thenReturn(Optional.of(prevSchedule));
        when(draftRepository.findOpenDraftBySchedule(orgId, scheduleId)).thenReturn(Optional.empty());

        // Turno 1: Lunes 08:00 a 16:00 (en Europe/Madrid es UTC+2)
        PublishedShiftRecord shift1 = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), employeeId, positionId,
                Instant.parse("2026-09-14T06:00:00Z"), Instant.parse("2026-09-14T14:00:00Z"),
                "Juan Perez", "Cajero", prevScheduleId, prevWeekStart
        );
        // Turno 2 (Nocturno): Domingo 22:00 a Lunes 06:00
        PublishedShiftRecord shift2 = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), employeeId, positionId,
                Instant.parse("2026-09-20T20:00:00Z"), Instant.parse("2026-09-21T04:00:00Z"),
                "Juan Perez", "Cajero", prevScheduleId, prevWeekStart
        );

        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, prevPubId))
                .thenReturn(List.of(shift1, shift2));

        ScheduleDraftView result = createScheduleDraftUseCase.execute(
                orgId, siteId, actorUserId, weekStart, false, true, prevPubId
        );

        assertThat(result).isNotNull();
        assertThat(result.status()).isEqualTo(DraftStatus.BORRADOR);
        assertThat(result.basePublicationId()).isNull();
        assertThat(result.assignments()).hasSize(2);

        // Turno 1 copiado a lunes de la nueva semana (2026-09-21T06:00:00Z a 2026-09-21T14:00:00Z)
        DraftAssignment a1 = result.assignments().get(0);
        assertThat(a1.assignmentId()).isNull();
        assertThat(a1.baseRevisionId()).isNull();
        assertThat(a1.employeeId()).isEqualTo(employeeId);
        assertThat(a1.timeInterval().startsAt()).isEqualTo(Instant.parse("2026-09-21T06:00:00Z"));
        assertThat(a1.timeInterval().endsAt()).isEqualTo(Instant.parse("2026-09-21T14:00:00Z"));

        // Turno 2 nocturno copiado a domingo noche de la nueva semana (2026-09-27T20:00:00Z a 2026-09-28T04:00:00Z)
        DraftAssignment a2 = result.assignments().get(1);
        assertThat(a2.assignmentId()).isNull();
        assertThat(a2.baseRevisionId()).isNull();
        assertThat(a2.timeInterval().startsAt()).isEqualTo(Instant.parse("2026-09-27T20:00:00Z"));
        assertThat(a2.timeInterval().endsAt()).isEqualTo(Instant.parse("2026-09-28T04:00:00Z"));

        verify(operationalLockPort).acquirePlanningLock(orgId);
        verify(draftRepository).createDraft(any());
    }

    @Test
    @DisplayName("CreateScheduleDraftUseCase copia de semana anterior falla con PreviousWeekNotPublishedException si no está publicada")
    void createScheduleDraftCopiaFallaSemanaAnteriorNoPublicada() {
        mockOrg();
        LocalDate prevWeekStart = weekStart.minusWeeks(1);
        Schedule currentSchedule = new Schedule(scheduleId, orgId, siteId, weekStart, null, 0L, now, now);
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(currentSchedule));
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, prevWeekStart)).thenReturn(Optional.empty());
        when(draftRepository.findOpenDraftBySchedule(orgId, scheduleId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> createScheduleDraftUseCase.execute(
                orgId, siteId, actorUserId, weekStart, false, true, null
        )).isInstanceOf(PreviousWeekNotPublishedException.class)
          .hasMessageContaining("no cuenta con una publicación oficial");
    }

    @Test
    @DisplayName("CreateScheduleDraftUseCase copia de semana anterior falla con SchedulePublicationChangedException si expectedSourcePublicationId no coincide")
    void createScheduleDraftCopiaFallaPublicacionCambioConcurrentemente() {
        mockOrg();
        LocalDate prevWeekStart = weekStart.minusWeeks(1);
        UUID actualPubId = UUID.randomUUID();
        UUID staleExpectedPubId = UUID.randomUUID();
        Schedule prevSchedule = new Schedule(UUID.randomUUID(), orgId, siteId, prevWeekStart, actualPubId, 2L, now, now);
        Schedule currentSchedule = new Schedule(scheduleId, orgId, siteId, weekStart, null, 0L, now, now);

        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(currentSchedule));
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, prevWeekStart)).thenReturn(Optional.of(prevSchedule));
        when(draftRepository.findOpenDraftBySchedule(orgId, scheduleId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> createScheduleDraftUseCase.execute(
                orgId, siteId, actorUserId, weekStart, false, true, staleExpectedPubId
        )).isInstanceOf(SchedulePublicationChangedException.class);
    }

    @Test
    @DisplayName("CreateScheduleDraftUseCase copia detecta hora local inexistente por cambio de horario de verano (DST spring-forward)")
    void createScheduleDraftCopiaFallaDSTHoraInexistente() {
        when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(new OrganizationView(orgId, "TurnoCorp", "Europe/Madrid", 0L)));

        // Semana objetivo: Lunes 2026-03-23. Domingo es 2026-03-29 (cambio de hora: de 02:00 pasa a 03:00 en Madrid)
        LocalDate targetWeek = LocalDate.of(2026, 3, 23);
        LocalDate prevWeek = LocalDate.of(2026, 3, 16);
        UUID prevPubId = UUID.randomUUID();

        Schedule targetSchedule = new Schedule(scheduleId, orgId, siteId, targetWeek, null, 0L, now, now);
        Schedule prevSchedule = new Schedule(UUID.randomUUID(), orgId, siteId, prevWeek, prevPubId, 1L, now, now);

        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, targetWeek)).thenReturn(Optional.of(targetSchedule));
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, prevWeek)).thenReturn(Optional.of(prevSchedule));
        when(draftRepository.findOpenDraftBySchedule(orgId, scheduleId)).thenReturn(Optional.empty());

        // En la semana anterior, domingo 2026-03-22 a las 02:30 (en UTC+1: 01:30Z)
        PublishedShiftRecord shiftDst = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), employeeId, positionId,
                Instant.parse("2026-03-22T01:30:00Z"), Instant.parse("2026-03-22T08:00:00Z"),
                "Juan Perez", "Cajero", prevSchedule.id(), prevWeek
        );
        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, prevPubId))
                .thenReturn(List.of(shiftDst));

        assertThatThrownBy(() -> createScheduleDraftUseCase.execute(
                orgId, siteId, actorUserId, targetWeek, false, true, prevPubId
        )).isInstanceOf(TimezoneTransitionConflictException.class)
          .hasMessageContaining("no existe en la zona horaria")
          .hasMessageContaining("adelanto de hora");
    }

    @Test
    @DisplayName("CreateScheduleDraftUseCase copia detecta hora local ambigua por cambio de horario de verano (DST fall-back)")
    void createScheduleDraftCopiaFallaDSTHoraAmbigua() {
        when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(new OrganizationView(orgId, "TurnoCorp", "Europe/Madrid", 0L)));

        // Semana objetivo: Lunes 2026-10-19. Domingo es 2026-10-25 (cambio de hora: a las 03:00 retrocede a 02:00 en Madrid)
        LocalDate targetWeek = LocalDate.of(2026, 10, 19);
        LocalDate prevWeek = LocalDate.of(2026, 10, 12);
        UUID prevPubId = UUID.randomUUID();

        Schedule targetSchedule = new Schedule(scheduleId, orgId, siteId, targetWeek, null, 0L, now, now);
        Schedule prevSchedule = new Schedule(UUID.randomUUID(), orgId, siteId, prevWeek, prevPubId, 1L, now, now);

        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, targetWeek)).thenReturn(Optional.of(targetSchedule));
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, prevWeek)).thenReturn(Optional.of(prevSchedule));
        when(draftRepository.findOpenDraftBySchedule(orgId, scheduleId)).thenReturn(Optional.empty());

        // En la semana anterior, domingo 2026-10-18 a las 02:30 (en UTC+2: 00:30Z)
        PublishedShiftRecord shiftDst = new PublishedShiftRecord(
                UUID.randomUUID(), UUID.randomUUID(), employeeId, positionId,
                Instant.parse("2026-10-18T00:30:00Z"), Instant.parse("2026-10-18T08:00:00Z"),
                "Juan Perez", "Cajero", prevSchedule.id(), prevWeek
        );
        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, prevPubId))
                .thenReturn(List.of(shiftDst));

        assertThatThrownBy(() -> createScheduleDraftUseCase.execute(
                orgId, siteId, actorUserId, targetWeek, false, true, prevPubId
        )).isInstanceOf(TimezoneTransitionConflictException.class)
          .hasMessageContaining("es ambigua en la zona horaria")
          .hasMessageContaining("retraso de hora");
    }

    @Test
    @DisplayName("CreateScheduleDraftUseCase copia de semana anterior no sobrescribe borrador existente")
    void createScheduleDraftCopiaNoSobrescribeBorradorExistente() {
        Schedule schedule = new Schedule(scheduleId, orgId, siteId, weekStart, null, 0L, now, now);
        ScheduleDraft existing = new ScheduleDraft(
                draftId, orgId, scheduleId, null, DraftStatus.BORRADOR,
                null, null, actorUserId, 0L, now, now, List.of()
        );
        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));
        when(draftRepository.findOpenDraftBySchedule(orgId, scheduleId)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> createScheduleDraftUseCase.execute(
                orgId, siteId, actorUserId, weekStart, false, true, null
        )).isInstanceOf(DraftAlreadyExistsException.class);
    }

    @Test
    @DisplayName("DiscardScheduleDraftUseCase descarta borrador abierto")
    void discardScheduleDraftExitoso() {
        ScheduleDraft draft = new ScheduleDraft(
                draftId, orgId, scheduleId, null, DraftStatus.BORRADOR,
                null, null, actorUserId, 0L, now, now, List.of()
        );
        ScheduleDraft discarded = new ScheduleDraft(
                draftId, orgId, scheduleId, null, DraftStatus.DESCARTADO,
                null, null, actorUserId, 1L, now, now, List.of()
        );
        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft), Optional.of(discarded));

        ScheduleDraftView view = discardScheduleDraftUseCase.execute(orgId, draftId, actorUserId, 0L);

        assertThat(view).isNotNull();
        assertThat(view.status()).isEqualTo(DraftStatus.DESCARTADO);
        verify(draftRepository).updateDraftStatus(orgId, draftId, DraftStatus.DESCARTADO, null, 0L);
    }

    @Test
    @DisplayName("DiscardScheduleDraftUseCase rechaza 409 si el borrador ya no está en estado BORRADOR")
    void discardScheduleDraftRechazaSiYaDescartado() {
        ScheduleDraft draft = new ScheduleDraft(
                draftId, orgId, scheduleId, null, DraftStatus.DESCARTADO,
                null, null, actorUserId, 1L, now, now, List.of()
        );
        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));

        assertThatThrownBy(() -> discardScheduleDraftUseCase.execute(orgId, draftId, actorUserId, 1L))
                .isInstanceOf(DraftNotEditableException.class);
    }

    @Test
    @DisplayName("ValidateScheduleDraftUseCase y PreviewSchedulePublicationUseCase ejecutan evaluación pura")
    void validateYPreviewExitosos() {
        ScheduleDraft draft = new ScheduleDraft(
                draftId, orgId, scheduleId, null, DraftStatus.BORRADOR,
                null, null, actorUserId, 0L, now, now, List.of()
        );
        Schedule schedule = new Schedule(scheduleId, orgId, siteId, weekStart, null, 0L, now, now);
        PolicyVersionSnapshot policy = new PolicyVersionSnapshot(policyVersionId, 1, 720, 2400);

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(snapshotPort.findActivePolicySnapshot(orgId)).thenReturn(Optional.of(policy));
        mockOrg();
        when(snapshotPort.findFrontierShifts(eq(orgId), eq(siteId), eq(weekStart), eq(ZoneId.of("UTC")), anyInt()))
                .thenReturn(new FrontierShiftsSnapshot(List.of(), List.of()));
        when(snapshotPort.findActiveUnavailabilities(eq(orgId), any(), any(), any()))
                .thenReturn(List.of());

        ScheduleValidationResult valResult = validateScheduleDraftUseCase.execute(orgId, draftId);
        assertThat(valResult).isNotNull();
        assertThat(valResult.canPublish()).isTrue();
        assertThat(valResult.emptySchedule()).isTrue();
        assertThat(valResult.validationFingerprintHex()).hasSize(64);

        ScheduleValidationResult prevResult = previewSchedulePublicationUseCase.execute(orgId, draftId);
        assertThat(prevResult).isEqualTo(valResult);
    }

    @Test
    @DisplayName("ValidateScheduleDraftUseCase rechaza 404 si el borrador no existe")
    void validateRechazaBorradorInexistente() {
        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> validateScheduleDraftUseCase.execute(orgId, draftId))
                .isInstanceOf(DraftNotFoundException.class);
    }

    @Test
    @DisplayName("ValidateScheduleDraftUseCase rechaza 409 si no hay política activa configurada")
    void validateRechazaPoliticaNoConfigurada() {
        ScheduleDraft draft = new ScheduleDraft(
                draftId, orgId, scheduleId, null, DraftStatus.BORRADOR,
                null, null, actorUserId, 0L, now, now, List.of()
        );
        Schedule schedule = new Schedule(scheduleId, orgId, siteId, weekStart, null, 0L, now, now);

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(snapshotPort.findActivePolicySnapshot(orgId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> validateScheduleDraftUseCase.execute(orgId, draftId))
                .isInstanceOf(PolicyNotConfiguredException.class);
    }
}
