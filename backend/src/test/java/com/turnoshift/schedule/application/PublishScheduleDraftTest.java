package com.turnoshift.schedule.application;

import com.turnoshift.notification.application.SchedulePublicationNotificationService;
import com.turnoshift.notification.domain.NotificationDataAccessException;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.AssignmentRevision;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.DraftStatus;
import com.turnoshift.schedule.domain.PlannedBreak;
import com.turnoshift.schedule.domain.PublicationOrigin;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleConcurrentModificationException;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.SchedulePublication;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.domain.ports.DraftNotFoundException;
import com.turnoshift.schedule.domain.ports.DraftNotEditableException;
import com.turnoshift.schedule.domain.ports.DraftOutdatedException;
import com.turnoshift.schedule.domain.ports.EmptyScheduleConfirmationRequiredException;
import com.turnoshift.schedule.domain.ports.PlanningContextSnapshotPort;
import com.turnoshift.schedule.domain.ports.PlanningOperationBusyException;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.PublicationBlockedByErrorsException;
import com.turnoshift.schedule.domain.ports.ScheduleDraftRepository;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.domain.ports.UnacknowledgedWarningsException;
import com.turnoshift.schedule.domain.ports.ValidationFingerprintMismatchException;
import org.mockito.ArgumentCaptor;
import com.turnoshift.schedule.domain.validation.EmployeeSnapshot;
import com.turnoshift.schedule.domain.validation.FrontierShiftsSnapshot;
import com.turnoshift.schedule.domain.validation.PolicyVersionSnapshot;
import com.turnoshift.schedule.domain.validation.PositionSnapshot;
import com.turnoshift.schedule.domain.validation.ScheduleValidationEngine;
import com.turnoshift.schedule.domain.validation.ScheduleValidationResult;
import com.turnoshift.schedule.domain.validation.ValidationContext;
import com.turnoshift.schedule.domain.validation.ValidationWarning;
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
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: PublishScheduleDraftUseCase (I3.1-c)")
class PublishScheduleDraftTest {

    @Mock
    private PlanningOperationalLockPort operationalLockPort;
    @Mock
    private ScheduleDraftRepository draftRepository;
    @Mock
    private ScheduleRepository scheduleRepository;
    @Mock
    private SchedulePublicationRepository publicationRepository;
    @Mock
    private PlanningContextSnapshotPort snapshotPort;
    @Mock
    private OrganizationConfigurationRepository organizationConfigurationRepository;

    private Clock clock;
    private PublishScheduleDraftUseCase useCase;

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID scheduleId = UUID.randomUUID();
    private final UUID draftId = UUID.randomUUID();
    private final UUID actorUserId = UUID.randomUUID();
    private final UUID employeeId = UUID.randomUUID();
    private final UUID positionId = UUID.randomUUID();
    private final UUID policyVersionId = UUID.randomUUID();
    private final LocalDate weekStart = LocalDate.of(2026, 9, 21); // Lunes
    private final Instant now = Instant.parse("2026-09-20T10:00:00Z"); // Domingo previo

    @BeforeEach
    void setUp() {
        clock = Clock.fixed(now, ZoneOffset.UTC);
        useCase = new PublishScheduleDraftUseCase(
                operationalLockPort,
                draftRepository,
                scheduleRepository,
                publicationRepository,
                snapshotPort,
                organizationConfigurationRepository,
                clock
        );
    }

    private ScheduleDraft buildDraft(long lockVersion, List<DraftAssignment> assignments, UUID basePubId) {
        return new ScheduleDraft(
                draftId,
                orgId,
                scheduleId,
                basePubId,
                DraftStatus.BORRADOR,
                null,
                null,
                actorUserId,
                lockVersion,
                now,
                now,
                assignments
        );
    }

    private Schedule buildSchedule(UUID currentPubId, long lockVersion) {
        return new Schedule(
                scheduleId,
                orgId,
                siteId,
                weekStart,
                currentPubId,
                lockVersion,
                now,
                now
        );
    }

    private void mockCommonContext(PolicyVersionSnapshot policy, boolean employeeActive) {
        when(snapshotPort.findActivePolicySnapshot(orgId)).thenReturn(Optional.of(policy));
        when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(new OrganizationView(orgId, "TurnoCorp", "UTC", 0L)));
        when(snapshotPort.findFrontierShifts(eq(orgId), eq(siteId), eq(weekStart), eq(ZoneId.of("UTC")), anyInt()))
                .thenReturn(new FrontierShiftsSnapshot(List.of(), List.of()));
        when(snapshotPort.findActiveUnavailabilities(eq(orgId), any(), any(), any()))
                .thenReturn(List.of());
        when(snapshotPort.findEmployeeSnapshots(eq(orgId), any()))
                .thenReturn(Map.of(employeeId, new EmployeeSnapshot(employeeId, "Juan Perez", positionId, employeeActive)));
        when(snapshotPort.findPositionSnapshots(eq(orgId), any()))
                .thenReturn(Map.of(positionId, new PositionSnapshot(positionId, "Cajero", true)));
    }

    private ScheduleValidationResult evaluateRealEngine(List<DraftAssignment> assignments, PolicyVersionSnapshot policy, boolean employeeActive) {
        ValidationContext ctx = new ValidationContext(
                orgId, siteId, scheduleId, weekStart, ZoneId.of("UTC"),
                policy, null,
                Map.of(employeeId, new EmployeeSnapshot(employeeId, "Juan Perez", positionId, employeeActive)),
                Map.of(positionId, new PositionSnapshot(positionId, "Cajero", true)),
                List.of(),
                new FrontierShiftsSnapshot(List.of(), List.of()),
                now,
                0L
        );
        return ScheduleValidationEngine.validate(ctx, assignments);
    }

    @Test
    @DisplayName("Publicación exitosa con turnos nuevos y generación de revisión #1")
    void publicacionExitosaConTurnosNuevos() {
        ShiftInterval interval = ShiftInterval.of(
                Instant.parse("2026-09-21T08:00:00Z"),
                Instant.parse("2026-09-21T16:00:00Z")
        );
        DraftAssignment assignment = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, draftId,
                null, null, employeeId, positionId, interval, now, now
        );
        ScheduleDraft draft = buildDraft(0L, List.of(assignment), null);
        Schedule schedule = buildSchedule(null, 0L);
        PolicyVersionSnapshot policy = new PolicyVersionSnapshot(policyVersionId, 1, 720, 2400);

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        mockCommonContext(policy, true);

        ScheduleValidationResult realResult = evaluateRealEngine(List.of(assignment), policy, true);
        assertThat(realResult.canPublish()).isTrue();
        assertThat(realResult.blockingErrors()).isEmpty();

        when(publicationRepository.findNextPublicationNumber(orgId, scheduleId)).thenReturn(1);
        SchedulePublication expectedPub = new SchedulePublication(
                UUID.randomUUID(), orgId, scheduleId, 1, null, policyVersionId,
                ZoneId.of("UTC"), PublicationOrigin.INICIAL, UUID.randomUUID(), now, List.of()
        );
        when(publicationRepository.createPublicationAtomic(any(), any(), any(), any(), any(), any(), eq(0L), eq(0L)))
                .thenReturn(expectedPub);

        PublishScheduleCommand command = new PublishScheduleCommand(
                orgId, draftId, actorUserId, 0L, realResult.validationFingerprintHex(),
                false, Set.of(), null, null
        );

        SchedulePublication result = useCase.execute(command);

        assertThat(result).isNotNull();
        assertThat(result.publicationNumber()).isEqualTo(1);
        verify(operationalLockPort).acquirePlanningLock(orgId);
        verify(publicationRepository).createPublicationAtomic(any(), any(), any(), any(), any(), any(), eq(0L), eq(0L));
    }

    @Test
    @DisplayName("Publicación exitosa con pausas planificadas preservadas en las revisiones")
    void publicacionExitosaConPausasPlanificadasPreservadas() {
        ShiftInterval interval = ShiftInterval.of(
                Instant.parse("2026-09-21T08:00:00Z"),
                Instant.parse("2026-09-21T16:00:00Z")
        );
        PlannedBreak plannedBreak = new PlannedBreak(
                UUID.randomUUID(),
                "ALMUERZO",
                Instant.parse("2026-09-21T12:00:00Z"),
                Instant.parse("2026-09-21T13:00:00Z"),
                false,
                true
        );
        DraftAssignment assignment = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, draftId,
                null, null, employeeId, positionId, interval, now, now,
                List.of(plannedBreak)
        );
        ScheduleDraft draft = buildDraft(0L, List.of(assignment), null);
        Schedule schedule = buildSchedule(null, 0L);
        PolicyVersionSnapshot policy = new PolicyVersionSnapshot(policyVersionId, 1, 720, 2400);

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        mockCommonContext(policy, true);

        ScheduleValidationResult realResult = evaluateRealEngine(List.of(assignment), policy, true);
        assertThat(realResult.canPublish()).isTrue();
        assertThat(realResult.validationFingerprintHex()).isNotEmpty();

        when(publicationRepository.findNextPublicationNumber(orgId, scheduleId)).thenReturn(1);
        SchedulePublication expectedPub = new SchedulePublication(
                UUID.randomUUID(), orgId, scheduleId, 1, null, policyVersionId,
                ZoneId.of("UTC"), PublicationOrigin.INICIAL, UUID.randomUUID(), now, List.of()
        );
        when(publicationRepository.createPublicationAtomic(any(), any(), any(), any(), any(), any(), eq(0L), eq(0L)))
                .thenReturn(expectedPub);

        PublishScheduleCommand command = new PublishScheduleCommand(
                orgId, draftId, actorUserId, 0L, realResult.validationFingerprintHex(),
                false, Set.of(), null, null
        );

        SchedulePublication result = useCase.execute(command);

        assertThat(result).isNotNull();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AssignmentRevision>> revisionsCaptor = ArgumentCaptor.forClass(List.class);
        verify(publicationRepository).createPublicationAtomic(any(), any(), any(), any(), revisionsCaptor.capture(), any(), eq(0L), eq(0L));
        List<AssignmentRevision> revisions = revisionsCaptor.getValue();
        assertThat(revisions).hasSize(1);
        assertThat(revisions.get(0).plannedBreaks()).hasSize(1);
        PlannedBreak revBreak = revisions.get(0).plannedBreaks().get(0);
        assertThat(revBreak.breakType()).isEqualTo("ALMUERZO");
        assertThat(revBreak.isComputable()).isFalse();
        assertThat(revBreak.reducesCoverage()).isTrue();
    }

    @Test
    @DisplayName("Publicación exitosa de semana vacía confirmada con motivo (DEC-03)")
    void publicacionExitosaSemanaVaciaConfirmadaDEC03() {
        ScheduleDraft draft = buildDraft(0L, List.of(), null);
        Schedule schedule = buildSchedule(null, 0L);
        PolicyVersionSnapshot policy = new PolicyVersionSnapshot(policyVersionId, 1, 720, 2400);

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        mockCommonContext(policy, true);

        ScheduleValidationResult realResult = evaluateRealEngine(List.of(), policy, true);
        assertThat(realResult.emptySchedule()).isTrue();

        when(publicationRepository.findNextPublicationNumber(orgId, scheduleId)).thenReturn(1);
        SchedulePublication expectedPub = new SchedulePublication(
                UUID.randomUUID(), orgId, scheduleId, 1, null, policyVersionId,
                ZoneId.of("UTC"), PublicationOrigin.INICIAL, UUID.randomUUID(), now, List.of()
        );
        when(publicationRepository.createPublicationAtomic(any(), any(), any(), any(), any(), any(), eq(0L), eq(0L)))
                .thenReturn(expectedPub);

        PublishScheduleCommand command = new PublishScheduleCommand(
                orgId, draftId, actorUserId, 0L, realResult.validationFingerprintHex(),
                true, Set.of(), "Sede en remodelación semanal", null
        );

        SchedulePublication result = useCase.execute(command);

        assertThat(result).isNotNull();
        verify(publicationRepository).createPublicationAtomic(any(), any(), any(), any(), any(), any(), eq(0L), eq(0L));
    }

    @Test
    @DisplayName("Rechazo de publicación de semana vacía sin confirmación ni motivo (DEC-03)")
    void publicacionSemanaVaciaRechazadaSinConfirmacionDEC03() {
        ScheduleDraft draft = buildDraft(0L, List.of(), null);
        Schedule schedule = buildSchedule(null, 0L);
        PolicyVersionSnapshot policy = new PolicyVersionSnapshot(policyVersionId, 1, 720, 2400);

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        mockCommonContext(policy, true);

        ScheduleValidationResult realResult = evaluateRealEngine(List.of(), policy, true);

        PublishScheduleCommand command = new PublishScheduleCommand(
                orgId, draftId, actorUserId, 0L, realResult.validationFingerprintHex(),
                false, Set.of(), null, null
        );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(EmptyScheduleConfirmationRequiredException.class);

        verify(publicationRepository, never()).createPublicationAtomic(any(), any(), any(), any(), any(), any(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("Publicación exitosa con reconocimiento de advertencias por horas extras (DEC-04)")
    void publicacionExitosaConAdvertenciasReconocidasDEC04() {
        // Política con umbral de 400 minutos (6h40m) para forzar advertencia con turno de 8h (480 min)
        PolicyVersionSnapshot policy = new PolicyVersionSnapshot(policyVersionId, 1, 720, 400);
        ShiftInterval interval = ShiftInterval.of(
                Instant.parse("2026-09-21T08:00:00Z"),
                Instant.parse("2026-09-21T16:00:00Z")
        );
        DraftAssignment assignment = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, draftId,
                null, null, employeeId, positionId, interval, now, now
        );
        ScheduleDraft draft = buildDraft(0L, List.of(assignment), null);
        Schedule schedule = buildSchedule(null, 0L);

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        mockCommonContext(policy, true);

        ScheduleValidationResult realResult = evaluateRealEngine(List.of(assignment), policy, true);
        assertThat(realResult.warnings()).isNotEmpty();
        ValidationWarning warning = realResult.warnings().get(0);

        when(publicationRepository.findNextPublicationNumber(orgId, scheduleId)).thenReturn(1);
        SchedulePublication expectedPub = new SchedulePublication(
                UUID.randomUUID(), orgId, scheduleId, 1, null, policyVersionId,
                ZoneId.of("UTC"), PublicationOrigin.INICIAL, UUID.randomUUID(), now, List.of()
        );
        when(publicationRepository.createPublicationAtomic(any(), any(), any(), any(), any(), any(), eq(0L), eq(0L)))
                .thenReturn(expectedPub);

        PublishScheduleCommand command = new PublishScheduleCommand(
                orgId, draftId, actorUserId, 0L, realResult.validationFingerprintHex(),
                false, Set.of(warning.warningFingerprintHex()), "Horas extras autorizadas por gerencia", null
        );

        SchedulePublication result = useCase.execute(command);

        assertThat(result).isNotNull();
        verify(publicationRepository).createPublicationAtomic(any(), any(), any(), any(), any(), any(), eq(0L), eq(0L));
    }

    @Test
    @DisplayName("Rechazo de publicación si existen advertencias operativas no reconocidas (DEC-04)")
    void publicacionRechazadaConAdvertenciasNoReconocidasDEC04() {
        // Umbral de 400 minutos para forzar advertencia
        PolicyVersionSnapshot policy = new PolicyVersionSnapshot(policyVersionId, 1, 720, 400);
        ShiftInterval interval = ShiftInterval.of(
                Instant.parse("2026-09-21T08:00:00Z"),
                Instant.parse("2026-09-21T16:00:00Z")
        );
        DraftAssignment assignment = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, draftId,
                null, null, employeeId, positionId, interval, now, now
        );
        ScheduleDraft draft = buildDraft(0L, List.of(assignment), null);
        Schedule schedule = buildSchedule(null, 0L);

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        mockCommonContext(policy, true);

        ScheduleValidationResult realResult = evaluateRealEngine(List.of(assignment), policy, true);
        assertThat(realResult.warnings()).isNotEmpty();

        // Enviamos sin reconocer las advertencias
        PublishScheduleCommand command = new PublishScheduleCommand(
                orgId, draftId, actorUserId, 0L, realResult.validationFingerprintHex(),
                false, Set.of(), null, null
        );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(UnacknowledgedWarningsException.class);
    }

    @Test
    @DisplayName("Rechazo de publicación si hay errores bloqueantes (canPublish == false)")
    void publicacionRechazadaSiHayErroresBloqueantes() {
        PolicyVersionSnapshot policy = new PolicyVersionSnapshot(policyVersionId, 1, 720, 2400);
        ShiftInterval interval = ShiftInterval.of(
                Instant.parse("2026-09-21T08:00:00Z"),
                Instant.parse("2026-09-21T16:00:00Z")
        );
        DraftAssignment assignment = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, draftId,
                null, null, employeeId, positionId, interval, now, now
        );
        ScheduleDraft draft = buildDraft(0L, List.of(assignment), null);
        Schedule schedule = buildSchedule(null, 0L);

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        // Empleado inactivo genera error bloqueante EMPLOYEE_INACTIVE
        mockCommonContext(policy, false);

        ScheduleValidationResult realResult = evaluateRealEngine(List.of(assignment), policy, false);
        assertThat(realResult.canPublish()).isFalse();

        PublishScheduleCommand command = new PublishScheduleCommand(
                orgId, draftId, actorUserId, 0L, realResult.validationFingerprintHex(),
                false, Set.of(), null, null
        );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(PublicationBlockedByErrorsException.class);
    }

    @Test
    @DisplayName("Rechazo ante discrepancia de validationFingerprint recalculada en caliente")
    void publicacionRechazadaDiscrepanciaFingerprint() {
        ScheduleDraft draft = buildDraft(0L, List.of(), null);
        Schedule schedule = buildSchedule(null, 0L);
        PolicyVersionSnapshot policy = new PolicyVersionSnapshot(policyVersionId, 1, 720, 2400);

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        mockCommonContext(policy, true);

        // Envía una huella diferente a la real calculada en caliente
        PublishScheduleCommand command = new PublishScheduleCommand(
                orgId, draftId, actorUserId, 0L, "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff",
                true, Set.of(), "Motivo", null
        );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(ValidationFingerprintMismatchException.class);
    }

    @Test
    @DisplayName("Rechazo ante borrador obsoleto (RN-030)")
    void publicacionRechazadaBorradorObsoletoRN030() {
        UUID oldBasePubId = UUID.randomUUID();
        UUID newCurrentPubId = UUID.randomUUID();
        ScheduleDraft draft = buildDraft(0L, List.of(), oldBasePubId);
        Schedule schedule = buildSchedule(newCurrentPubId, 1L);

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));

        PublishScheduleCommand command = new PublishScheduleCommand(
                orgId, draftId, actorUserId, 0L, "abcd",
                false, Set.of(), null, null
        );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(DraftOutdatedException.class);
    }

    @Test
    @DisplayName("Rechazo ante conflicto de lock_version optimista")
    void publicacionRechazadaConflictoLockVersion() {
        ScheduleDraft draft = buildDraft(5L, List.of(), null);

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));

        PublishScheduleCommand command = new PublishScheduleCommand(
                orgId, draftId, actorUserId, 0L, "abcd",
                false, Set.of(), null, null
        );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(ScheduleConcurrentModificationException.class);
    }

    @Test
    @DisplayName("Fallo si el candado operativo sp_getapplock no se puede adquirir (PlanningOperationBusyException)")
    void publicacionFallaTimeoutCandadoOperativo() {
        doThrow(new PlanningOperationBusyException("Timeout al adquirir candado de planificación"))
                .when(operationalLockPort).acquirePlanningLock(orgId);

        PublishScheduleCommand command = new PublishScheduleCommand(
                orgId, draftId, actorUserId, 0L, "abcd",
                false, Set.of(), null, null
        );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(PlanningOperationBusyException.class);

        verify(draftRepository, never()).findById(any(), any());
    }

    @Test
    @DisplayName("Fallo controlado de persistencia en notificaciones propaga excepción para forzar rollback atómico de la publicación (Dependencias simuladas)")
    void publicacionFallaPersistenciaNotificacionesFuerzaRollback() {
        SchedulePublicationNotificationService mockNotifService = org.mockito.Mockito.mock(SchedulePublicationNotificationService.class);
        PublishScheduleDraftUseCase useCaseWithNotifications = new PublishScheduleDraftUseCase(
                operationalLockPort,
                draftRepository,
                scheduleRepository,
                publicationRepository,
                snapshotPort,
                organizationConfigurationRepository,
                clock,
                mockNotifService
        );

        ShiftInterval interval = ShiftInterval.of(
                Instant.parse("2026-09-21T08:00:00Z"),
                Instant.parse("2026-09-21T16:00:00Z")
        );
        DraftAssignment assignment = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, draftId,
                null, null, employeeId, positionId, interval, now, now
        );
        ScheduleDraft draft = buildDraft(0L, List.of(assignment), null);
        Schedule schedule = buildSchedule(null, 0L);
        PolicyVersionSnapshot policy = new PolicyVersionSnapshot(policyVersionId, 1, 720, 2400);

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        mockCommonContext(policy, true);

        ScheduleValidationResult realResult = evaluateRealEngine(List.of(assignment), policy, true);
        assertThat(realResult.canPublish()).isTrue();

        when(publicationRepository.findNextPublicationNumber(orgId, scheduleId)).thenReturn(1);
        SchedulePublication createdPub = new SchedulePublication(
                UUID.randomUUID(), orgId, scheduleId, 1, null, policyVersionId,
                ZoneId.of("UTC"), PublicationOrigin.INICIAL, UUID.randomUUID(), now, List.of()
        );
        when(publicationRepository.createPublicationAtomic(any(), any(), any(), any(), any(), any(), eq(0L), eq(0L)))
                .thenReturn(createdPub);

        // Simulamos fallo de base de datos al guardar las notificaciones
        org.mockito.Mockito.doThrow(new NotificationDataAccessException("Fallo JDBC al insertar notificaciones"))
                .when(mockNotifService).notifyPublication(any(), any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any(), any(), any(), any(), any());

        PublishScheduleCommand command = new PublishScheduleCommand(
                orgId, draftId, actorUserId, 0L, realResult.validationFingerprintHex(),
                false, Set.of(), null, null
        );

        // La excepción no debe ser silenciada: debe propagarse para que Spring ejecute rollback de la transacción
        assertThatThrownBy(() -> useCaseWithNotifications.execute(command))
                .isInstanceOf(NotificationDataAccessException.class)
                .hasMessageContaining("Fallo JDBC al insertar notificaciones");
    }
}
