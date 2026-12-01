package com.turnoshift.swap.application;

import com.turnoshift.organization.domain.ActiveSiteView;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.PublicationOrigin;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.SchedulePublication;
import com.turnoshift.schedule.domain.ports.PlanningContextSnapshotPort;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.domain.ports.ValidationFingerprintMismatchException;
import com.turnoshift.schedule.domain.validation.EmployeeSnapshot;
import com.turnoshift.schedule.domain.validation.FrontierShiftsSnapshot;
import com.turnoshift.schedule.domain.validation.PolicyVersionSnapshot;
import com.turnoshift.schedule.domain.validation.PositionSnapshot;
import com.turnoshift.swap.domain.InvalidSwapActionException;
import com.turnoshift.swap.domain.SwapAction;
import com.turnoshift.swap.domain.SwapAssignmentReservedException;
import com.turnoshift.swap.domain.SwapConflictException;
import com.turnoshift.swap.domain.SwapRequest;
import com.turnoshift.swap.domain.SwapSelfApprovalException;
import com.turnoshift.swap.domain.SwapStatus;
import com.turnoshift.swap.domain.ports.SwapRequestRepository;
import com.turnoshift.team.domain.EmployeeUserAccount;
import com.turnoshift.team.domain.EmployeeUserAccountRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Duration;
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
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: Swap Use Cases & Invariants (I4 / MVP-07 - HU-19 a HU-22, RN-034 a RN-039)")
class SwapUseCasesTest {

    @Mock
    private SwapRequestRepository swapRequestRepository;
    @Mock
    private SchedulePublicationRepository publicationRepository;
    @Mock
    private ScheduleRepository scheduleRepository;
    @Mock
    private OrganizationConfigurationRepository organizationConfigurationRepository;
    @Mock
    private EmployeeUserAccountRepository employeeUserAccountRepository;
    @Mock
    private PlanningOperationalLockPort operationalLockPort;
    @Mock
    private PlanningContextSnapshotPort snapshotPort;

    private Clock clock;
    private UUID orgId;
    private UUID siteId;
    private UUID userA;
    private UUID userB;
    private UUID empA;
    private UUID empB;
    private UUID pos1;
    private UUID pos2;
    private UUID schedId;
    private UUID pubId;
    private UUID assignA;
    private UUID assignB;
    private UUID revA;
    private UUID revB;
    private Instant now;

    @BeforeEach
    void setUp() {
        now = Instant.parse("2026-11-02T10:00:00Z");
        clock = Clock.fixed(now, ZoneOffset.UTC);

        orgId = UUID.randomUUID();
        siteId = UUID.randomUUID();
        userA = UUID.randomUUID();
        userB = UUID.randomUUID();
        empA = UUID.randomUUID();
        empB = UUID.randomUUID();
        pos1 = UUID.randomUUID();
        pos2 = UUID.randomUUID();
        schedId = UUID.randomUUID();
        pubId = UUID.randomUUID();
        assignA = UUID.randomUUID();
        assignB = UUID.randomUUID();
        revA = UUID.randomUUID();
        revB = UUID.randomUUID();
    }

    @Test
    @DisplayName("SwapRequest: cálculo determinista de acciones disponibles según actor y estado")
    void swapRequestAvailableActions() {
        Instant expires = now.plus(Duration.ofDays(2));
        SwapRequest swap = new SwapRequest(
                UUID.randomUUID(), orgId, userA, userB,
                schedId, pubId, assignA, revA,
                schedId, pubId, assignB, revB,
                SwapStatus.PENDIENTE_COMPANERO, expires,
                null, null, null, null, 0L, now, now
        );

        // Solicitante solo puede cancelar
        List<SwapAction> actionsA = swap.computeAvailableActions(userA, "COLABORADOR");
        assertThat(actionsA).containsExactly(SwapAction.CANCEL);

        // Destinatario puede aceptar o rechazar
        List<SwapAction> actionsB = swap.computeAvailableActions(userB, "COLABORADOR");
        assertThat(actionsB).containsExactlyInAnyOrder(SwapAction.ACCEPT, SwapAction.REJECT);

        // Tercero no participante no tiene acciones
        UUID otherUser = UUID.randomUUID();
        List<SwapAction> actionsOther = swap.computeAvailableActions(otherUser, "COLABORADOR");
        assertThat(actionsOther).isEmpty();

        // En PENDIENTE_SUPERVISOR, supervisor independiente puede revisar y aprobar
        SwapRequest pendingSup = swap.accept(userB, now);
        List<SwapAction> actionsSupervisor = pendingSup.computeAvailableActions(otherUser, "SUPERVISOR");
        assertThat(actionsSupervisor).containsExactlyInAnyOrder(
                SwapAction.APPROVE_PREVIEW, SwapAction.APPROVE, SwapAction.REJECT
        );

        // Supervisor que es participante NO puede aprobar (RN-039)
        List<SwapAction> actionsParticipantSup = pendingSup.computeAvailableActions(userA, "SUPERVISOR");
        assertThat(actionsParticipantSup).doesNotContain(SwapAction.APPROVE, SwapAction.APPROVE_PREVIEW);
    }

    @Test
    @DisplayName("CreateSwap: falla si una de las asignaciones ya está reservada (RN-037)")
    void createSwapFailsIfReserved() {
        CreateSwapRequestUseCase useCase = new CreateSwapRequestUseCase(
                swapRequestRepository, publicationRepository, scheduleRepository,
                organizationConfigurationRepository, employeeUserAccountRepository,
                operationalLockPort, clock
        );

        when(swapRequestRepository.isAssignmentReserved(orgId, assignA)).thenReturn(true);

        assertThatThrownBy(() -> useCase.execute(orgId, userA, empA, assignA, revA, assignB, revB, UUID.randomUUID()))
                .isInstanceOf(SwapAssignmentReservedException.class);
    }

    @Test
    @DisplayName("CreateSwap: falla si el colaborador intenta intercambiar con un turno propio (RN-034)")
    void createSwapFailsSelfSwap() {
        CreateSwapRequestUseCase useCase = new CreateSwapRequestUseCase(
                swapRequestRepository, publicationRepository, scheduleRepository,
                organizationConfigurationRepository, employeeUserAccountRepository,
                operationalLockPort, clock
        );

        when(swapRequestRepository.isAssignmentReserved(orgId, assignA)).thenReturn(false);
        when(swapRequestRepository.isAssignmentReserved(orgId, assignB)).thenReturn(false);
        when(organizationConfigurationRepository.findActiveSiteByOrganizationId(orgId))
                .thenReturn(Optional.of(new ActiveSiteView(siteId, "Principal", "UTC", 0L)));

        PublishedShiftRecord shiftA = new PublishedShiftRecord(
                assignA, revA, empA, pos1,
                now.plus(Duration.ofHours(24)), now.plus(Duration.ofHours(32)),
                "Ana", "Cajero", schedId, LocalDate.of(2026, 11, 2)
        );
        PublishedShiftRecord shiftB = new PublishedShiftRecord(
                assignB, revB, empA, pos1, // Mismo empA
                now.plus(Duration.ofHours(48)), now.plus(Duration.ofHours(56)),
                "Ana", "Cajero", schedId, LocalDate.of(2026, 11, 2)
        );

        when(publicationRepository.findPublishedShiftsInInterval(eq(orgId), eq(siteId), any(), any()))
                .thenReturn(List.of(shiftA, shiftB));

        assertThatThrownBy(() -> useCase.execute(orgId, userA, empA, assignA, revA, assignB, revB, UUID.randomUUID()))
                .isInstanceOf(SwapConflictException.class)
                .hasMessageContaining("mismo solicitante (RN-034)");
    }

    @Test
    @DisplayName("CreateSwap: falla si los puestos operativos son diferentes (RN-035)")
    void createSwapFailsDifferentPositions() {
        CreateSwapRequestUseCase useCase = new CreateSwapRequestUseCase(
                swapRequestRepository, publicationRepository, scheduleRepository,
                organizationConfigurationRepository, employeeUserAccountRepository,
                operationalLockPort, clock
        );

        when(swapRequestRepository.isAssignmentReserved(orgId, assignA)).thenReturn(false);
        when(swapRequestRepository.isAssignmentReserved(orgId, assignB)).thenReturn(false);
        when(organizationConfigurationRepository.findActiveSiteByOrganizationId(orgId))
                .thenReturn(Optional.of(new ActiveSiteView(siteId, "Principal", "UTC", 0L)));

        PublishedShiftRecord shiftA = new PublishedShiftRecord(
                assignA, revA, empA, pos1, // pos1
                now.plus(Duration.ofHours(24)), now.plus(Duration.ofHours(32)),
                "Ana", "Cajero", schedId, LocalDate.of(2026, 11, 2)
        );
        PublishedShiftRecord shiftB = new PublishedShiftRecord(
                assignB, revB, empB, pos2, // pos2 diferente
                now.plus(Duration.ofHours(48)), now.plus(Duration.ofHours(56)),
                "Beto", "Barista", schedId, LocalDate.of(2026, 11, 2)
        );

        when(publicationRepository.findPublishedShiftsInInterval(eq(orgId), eq(siteId), any(), any()))
                .thenReturn(List.of(shiftA, shiftB));

        assertThatThrownBy(() -> useCase.execute(orgId, userA, empA, assignA, revA, assignB, revB, UUID.randomUUID()))
                .isInstanceOf(SwapConflictException.class)
                .hasMessageContaining("mismo puesto operativo (RN-035)");
    }

    @Test
    @DisplayName("CreateSwap: falla si uno de los turnos ya inició o finalizó")
    void createSwapFailsPastShift() {
        CreateSwapRequestUseCase useCase = new CreateSwapRequestUseCase(
                swapRequestRepository, publicationRepository, scheduleRepository,
                organizationConfigurationRepository, employeeUserAccountRepository,
                operationalLockPort, clock
        );

        when(swapRequestRepository.isAssignmentReserved(orgId, assignA)).thenReturn(false);
        when(swapRequestRepository.isAssignmentReserved(orgId, assignB)).thenReturn(false);
        when(organizationConfigurationRepository.findActiveSiteByOrganizationId(orgId))
                .thenReturn(Optional.of(new ActiveSiteView(siteId, "Principal", "UTC", 0L)));

        PublishedShiftRecord pastShiftA = new PublishedShiftRecord(
                assignA, revA, empA, pos1,
                now.minus(Duration.ofHours(2)), now.plus(Duration.ofHours(6)), // Ya comenzó
                "Ana", "Cajero", schedId, LocalDate.of(2026, 11, 2)
        );
        PublishedShiftRecord shiftB = new PublishedShiftRecord(
                assignB, revB, empB, pos1,
                now.plus(Duration.ofHours(48)), now.plus(Duration.ofHours(56)),
                "Beto", "Cajero", schedId, LocalDate.of(2026, 11, 2)
        );

        when(publicationRepository.findPublishedShiftsInInterval(eq(orgId), eq(siteId), any(), any()))
                .thenReturn(List.of(pastShiftA, shiftB));

        assertThatThrownBy(() -> useCase.execute(orgId, userA, empA, assignA, revA, assignB, revB, UUID.randomUUID()))
                .isInstanceOf(InvalidSwapActionException.class)
                .hasMessageContaining("ya ha comenzado");
    }

    @Test
    @DisplayName("CreateSwap: éxito registra solicitud y reserva ambas asignaciones atómicamente")
    void createSwapSuccess() {
        CreateSwapRequestUseCase useCase = new CreateSwapRequestUseCase(
                swapRequestRepository, publicationRepository, scheduleRepository,
                organizationConfigurationRepository, employeeUserAccountRepository,
                operationalLockPort, clock
        );

        when(swapRequestRepository.isAssignmentReserved(orgId, assignA)).thenReturn(false);
        when(swapRequestRepository.isAssignmentReserved(orgId, assignB)).thenReturn(false);
        when(organizationConfigurationRepository.findActiveSiteByOrganizationId(orgId))
                .thenReturn(Optional.of(new ActiveSiteView(siteId, "Principal", "UTC", 0L)));

        PublishedShiftRecord shiftA = new PublishedShiftRecord(
                assignA, revA, empA, pos1,
                now.plus(Duration.ofHours(24)), now.plus(Duration.ofHours(32)),
                "Ana", "Cajero", schedId, LocalDate.of(2026, 11, 2)
        );
        PublishedShiftRecord shiftB = new PublishedShiftRecord(
                assignB, revB, empB, pos1,
                now.plus(Duration.ofHours(48)), now.plus(Duration.ofHours(56)),
                "Beto", "Cajero", schedId, LocalDate.of(2026, 11, 2)
        );

        when(publicationRepository.findPublishedShiftsInInterval(eq(orgId), eq(siteId), any(), any()))
                .thenReturn(List.of(shiftA, shiftB));
        when(employeeUserAccountRepository.findByEmployeeId(orgId, empB))
                .thenReturn(Optional.of(new EmployeeUserAccount(userB, orgId, empB, "beto@example.com", "beto@example.com", "COLABORADOR", true, true, 0L, now, now)));

        Schedule sched = new Schedule(schedId, orgId, siteId, LocalDate.of(2026, 11, 2), pubId, 1L, now, now);
        when(scheduleRepository.findById(orgId, schedId)).thenReturn(Optional.of(sched));

        when(swapRequestRepository.createSwapAtomic(any(), any(), any())).thenAnswer(inv -> inv.getArgument(0));

        SwapRequest result = useCase.execute(orgId, userA, empA, assignA, revA, assignB, revB, UUID.randomUUID());

        assertThat(result).isNotNull();
        assertThat(result.status()).isEqualTo(SwapStatus.PENDIENTE_COMPANERO);
        assertThat(result.requesterUserId()).isEqualTo(userA);
        assertThat(result.recipientUserId()).isEqualTo(userB);
        verify(swapRequestRepository).createSwapAtomic(any(), any(), any());
    }

    @Test
    @DisplayName("AcceptSwap: destinatario acepta y avanza a PENDIENTE_SUPERVISOR")
    void acceptSwapSuccess() {
        AcceptSwapRequestUseCase useCase = new AcceptSwapRequestUseCase(
                swapRequestRepository, publicationRepository, operationalLockPort, clock
        );

        UUID swapId = UUID.randomUUID();
        SwapRequest swap = new SwapRequest(
                swapId, orgId, userA, userB,
                schedId, pubId, assignA, revA,
                schedId, pubId, assignB, revB,
                SwapStatus.PENDIENTE_COMPANERO, now.plus(Duration.ofDays(2)),
                null, null, null, null, 0L, now, now
        );

        when(swapRequestRepository.findById(orgId, swapId)).thenReturn(Optional.of(swap));

        PublishedShiftRecord shiftA = new PublishedShiftRecord(
                assignA, revA, empA, pos1,
                now.plus(Duration.ofHours(24)), now.plus(Duration.ofHours(32)),
                "Ana", "Cajero", schedId, LocalDate.of(2026, 11, 2)
        );
        PublishedShiftRecord shiftB = new PublishedShiftRecord(
                assignB, revB, empB, pos1,
                now.plus(Duration.ofHours(48)), now.plus(Duration.ofHours(56)),
                "Beto", "Cajero", schedId, LocalDate.of(2026, 11, 2)
        );

        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, pubId))
                .thenReturn(List.of(shiftA, shiftB));
        when(swapRequestRepository.findEventsBySwapId(orgId, swapId)).thenReturn(List.of());
        when(swapRequestRepository.updateStatusAtomic(any(), anyBoolean(), any())).thenAnswer(inv -> inv.getArgument(0));

        SwapRequest accepted = useCase.execute(orgId, userB, swapId, 0L, UUID.randomUUID());
        assertThat(accepted.status()).isEqualTo(SwapStatus.PENDIENTE_SUPERVISOR);
        verify(swapRequestRepository).updateStatusAtomic(any(), eq(false), any());
    }

    @Test
    @DisplayName("AcceptSwap: no destinatario no puede aceptar")
    void acceptSwapUnauthorizedCaller() {
        AcceptSwapRequestUseCase useCase = new AcceptSwapRequestUseCase(
                swapRequestRepository, publicationRepository, operationalLockPort, clock
        );

        UUID swapId = UUID.randomUUID();
        SwapRequest swap = new SwapRequest(
                swapId, orgId, userA, userB,
                schedId, pubId, assignA, revA,
                schedId, pubId, assignB, revB,
                SwapStatus.PENDIENTE_COMPANERO, now.plus(Duration.ofDays(2)),
                null, null, null, null, 0L, now, now
        );

        when(swapRequestRepository.findById(orgId, swapId)).thenReturn(Optional.of(swap));

        UUID intruder = UUID.randomUUID();
        assertThatThrownBy(() -> useCase.execute(orgId, intruder, swapId, 0L, UUID.randomUUID()))
                .isInstanceOf(InvalidSwapActionException.class)
                .hasMessageContaining("destinatario");
    }

    @Test
    @DisplayName("RejectSwap: supervisor requiere motivo obligatorio (RN-039)")
    void rejectSwapBySupervisorRequiresReason() {
        RejectSwapRequestUseCase useCase = new RejectSwapRequestUseCase(
                swapRequestRepository, operationalLockPort, clock
        );

        UUID swapId = UUID.randomUUID();
        SwapRequest swap = new SwapRequest(
                swapId, orgId, userA, userB,
                schedId, pubId, assignA, revA,
                schedId, pubId, assignB, revB,
                SwapStatus.PENDIENTE_SUPERVISOR, now.plus(Duration.ofDays(2)),
                null, null, null, null, 1L, now, now
        );

        when(swapRequestRepository.findById(orgId, swapId)).thenReturn(Optional.of(swap));

        UUID supervisor = UUID.randomUUID();
        // Sin motivo (null o vacío) debe fallar
        assertThatThrownBy(() -> useCase.execute(orgId, supervisor, "SUPERVISOR", swapId, 1L, "   ", UUID.randomUUID()))
                .isInstanceOf(InvalidSwapActionException.class)
                .hasMessageContaining("obligatorio");
    }

    @Test
    @DisplayName("RejectSwap: supervisor participante no puede rechazar como supervisor (RN-039)")
    void rejectSwapParticipantSupervisorForbidden() {
        RejectSwapRequestUseCase useCase = new RejectSwapRequestUseCase(
                swapRequestRepository, operationalLockPort, clock
        );

        UUID swapId = UUID.randomUUID();
        SwapRequest swap = new SwapRequest(
                swapId, orgId, userA, userB,
                schedId, pubId, assignA, revA,
                schedId, pubId, assignB, revB,
                SwapStatus.PENDIENTE_SUPERVISOR, now.plus(Duration.ofDays(2)),
                null, null, null, null, 1L, now, now
        );

        when(swapRequestRepository.findById(orgId, swapId)).thenReturn(Optional.of(swap));

        // userA es el solicitante e intenta rechazar con rol SUPERVISOR
        assertThatThrownBy(() -> useCase.execute(orgId, userA, "SUPERVISOR", swapId, 1L, "Motivo", UUID.randomUUID()))
                .isInstanceOf(SwapSelfApprovalException.class)
                .hasMessageContaining("RN-039");
    }

    @Test
    @DisplayName("CancelSwap: solo el solicitante puede cancelar y libera reservas")
    void cancelSwapSuccess() {
        CancelSwapRequestUseCase useCase = new CancelSwapRequestUseCase(
                swapRequestRepository, operationalLockPort, clock
        );

        UUID swapId = UUID.randomUUID();
        SwapRequest swap = new SwapRequest(
                swapId, orgId, userA, userB,
                schedId, pubId, assignA, revA,
                schedId, pubId, assignB, revB,
                SwapStatus.PENDIENTE_COMPANERO, now.plus(Duration.ofDays(2)),
                null, null, null, null, 0L, now, now
        );

        when(swapRequestRepository.findById(orgId, swapId)).thenReturn(Optional.of(swap));
        when(swapRequestRepository.findEventsBySwapId(orgId, swapId)).thenReturn(List.of());
        when(swapRequestRepository.updateStatusAtomic(any(), anyBoolean(), any())).thenAnswer(inv -> inv.getArgument(0));

        SwapRequest cancelled = useCase.execute(orgId, userA, swapId, 0L, "Ya no necesito el cambio", UUID.randomUUID());
        assertThat(cancelled.status()).isEqualTo(SwapStatus.CANCELADA);
        verify(swapRequestRepository).updateStatusAtomic(any(), eq(true), any()); // true = liberar reservas
    }

    @Test
    @DisplayName("PreviewSwapApproval: supervisor participante no puede previsualizar (RN-039)")
    void previewSwapParticipantForbidden() {
        PreviewSwapApprovalUseCase useCase = new PreviewSwapApprovalUseCase(
                swapRequestRepository, scheduleRepository, publicationRepository,
                snapshotPort, organizationConfigurationRepository, clock
        );

        UUID swapId = UUID.randomUUID();
        SwapRequest swap = new SwapRequest(
                swapId, orgId, userA, userB,
                schedId, pubId, assignA, revA,
                schedId, pubId, assignB, revB,
                SwapStatus.PENDIENTE_SUPERVISOR, now.plus(Duration.ofDays(2)),
                null, null, null, null, 1L, now, now
        );

        when(swapRequestRepository.findById(orgId, swapId)).thenReturn(Optional.of(swap));

        assertThatThrownBy(() -> useCase.execute(orgId, userA, "SUPERVISOR", swapId, 1L))
                .isInstanceOf(SwapSelfApprovalException.class)
                .hasMessageContaining("RN-039");
    }

    @Test
    @DisplayName("ApproveSwap: supervisor participante no puede aprobar (RN-039)")
    void approveSwapParticipantForbidden() {
        ApproveSwapRequestUseCase useCase = new ApproveSwapRequestUseCase(
                swapRequestRepository, scheduleRepository, publicationRepository,
                snapshotPort, organizationConfigurationRepository, operationalLockPort, clock
        );

        UUID swapId = UUID.randomUUID();
        SwapRequest swap = new SwapRequest(
                swapId, orgId, userA, userB,
                schedId, pubId, assignA, revA,
                schedId, pubId, assignB, revB,
                SwapStatus.PENDIENTE_SUPERVISOR, now.plus(Duration.ofDays(2)),
                null, null, null, null, 1L, now, now
        );

        when(swapRequestRepository.findById(orgId, swapId)).thenReturn(Optional.of(swap));

        ApproveSwapCommand command = new ApproveSwapCommand(
                orgId, userA, "SUPERVISOR", swapId, 1L, "abc", null, Set.of(), UUID.randomUUID()
        );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(SwapSelfApprovalException.class)
                .hasMessageContaining("RN-039");
    }

    @Test
    @DisplayName("ApproveSwap: huella de validación inválida es rechazada con excepción")
    void approveSwapFingerprintMismatch() {
        PreviewSwapApprovalUseCase previewUseCase = new PreviewSwapApprovalUseCase(
                swapRequestRepository, scheduleRepository, publicationRepository,
                snapshotPort, organizationConfigurationRepository, clock
        );
        ApproveSwapRequestUseCase approveUseCase = new ApproveSwapRequestUseCase(
                swapRequestRepository, scheduleRepository, publicationRepository,
                snapshotPort, organizationConfigurationRepository, operationalLockPort, clock
        );

        UUID swapId = UUID.randomUUID();
        SwapRequest swap = new SwapRequest(
                swapId, orgId, userA, userB,
                schedId, pubId, assignA, revA,
                schedId, pubId, assignB, revB,
                SwapStatus.PENDIENTE_SUPERVISOR, now.plus(Duration.ofDays(2)),
                null, null, null, null, 1L, now, now
        );

        when(swapRequestRepository.findById(orgId, swapId)).thenReturn(Optional.of(swap));

        PublishedShiftRecord shiftA = new PublishedShiftRecord(
                assignA, revA, empA, pos1,
                now.plus(Duration.ofHours(24)), now.plus(Duration.ofHours(32)),
                "Ana", "Cajero", schedId, LocalDate.of(2026, 11, 2)
        );
        PublishedShiftRecord shiftB = new PublishedShiftRecord(
                assignB, revB, empB, pos1,
                now.plus(Duration.ofHours(48)), now.plus(Duration.ofHours(56)),
                "Beto", "Cajero", schedId, LocalDate.of(2026, 11, 2)
        );

        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, pubId))
                .thenReturn(List.of(shiftA, shiftB));

        PolicyVersionSnapshot policy = new PolicyVersionSnapshot(
                UUID.randomUUID(), 1, 720, 2880
        );
        when(snapshotPort.findActivePolicySnapshot(orgId)).thenReturn(Optional.of(policy));
        when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(new OrganizationView(orgId, "TurnoCorp", "UTC", 0L)));

        Schedule sched = new Schedule(schedId, orgId, siteId, LocalDate.of(2026, 11, 2), pubId, 1L, now, now);
        when(scheduleRepository.findById(orgId, schedId)).thenReturn(Optional.of(sched));

        when(snapshotPort.findEmployeeSnapshots(eq(orgId), any())).thenReturn(Map.of(
                empA, new EmployeeSnapshot(empA, "Ana", pos1, true),
                empB, new EmployeeSnapshot(empB, "Beto", pos1, true)
        ));
        when(snapshotPort.findPositionSnapshots(eq(orgId), any())).thenReturn(Map.of(
                pos1, new PositionSnapshot(pos1, "Cajero", true)
        ));
        when(snapshotPort.findActiveUnavailabilities(eq(orgId), any(), any(), any())).thenReturn(List.of());
        when(snapshotPort.findFrontierShifts(eq(orgId), eq(siteId), eq(LocalDate.of(2026, 11, 2)), eq(ZoneId.of("UTC")), anyInt()))
                .thenReturn(new FrontierShiftsSnapshot(List.of(), List.of()));
        when(snapshotPort.findBasePublicationSnapshot(orgId, pubId)).thenReturn(Optional.empty());

        UUID supervisor = UUID.randomUUID();
        ApproveSwapCommand command = new ApproveSwapCommand(
                orgId, supervisor, "SUPERVISOR", swapId, 1L, "huella-invalida", null, Set.of(), UUID.randomUUID()
        );

        assertThatThrownBy(() -> approveUseCase.execute(command))
                .isInstanceOf(ValidationFingerprintMismatchException.class);
    }

    @Test
    @DisplayName("Preview y Approve: flujo exitoso completo con recálculo atómico de publicación e historial")
    void previewAndApproveSwapSuccess() {
        PreviewSwapApprovalUseCase previewUseCase = new PreviewSwapApprovalUseCase(
                swapRequestRepository, scheduleRepository, publicationRepository,
                snapshotPort, organizationConfigurationRepository, clock
        );
        ApproveSwapRequestUseCase approveUseCase = new ApproveSwapRequestUseCase(
                swapRequestRepository, scheduleRepository, publicationRepository,
                snapshotPort, organizationConfigurationRepository, operationalLockPort, clock
        );

        UUID swapId = UUID.randomUUID();
        SwapRequest swap = new SwapRequest(
                swapId, orgId, userA, userB,
                schedId, pubId, assignA, revA,
                schedId, pubId, assignB, revB,
                SwapStatus.PENDIENTE_SUPERVISOR, now.plus(Duration.ofDays(2)),
                null, null, null, null, 1L, now, now
        );

        when(swapRequestRepository.findById(orgId, swapId)).thenReturn(Optional.of(swap));

        PublishedShiftRecord shiftA = new PublishedShiftRecord(
                assignA, revA, empA, pos1,
                now.plus(Duration.ofHours(24)), now.plus(Duration.ofHours(32)),
                "Ana", "Cajero", schedId, LocalDate.of(2026, 11, 2)
        );
        PublishedShiftRecord shiftB = new PublishedShiftRecord(
                assignB, revB, empB, pos1,
                now.plus(Duration.ofHours(48)), now.plus(Duration.ofHours(56)),
                "Beto", "Cajero", schedId, LocalDate.of(2026, 11, 2)
        );

        when(publicationRepository.findPublishedShiftsByPublicationId(orgId, pubId))
                .thenReturn(List.of(shiftA, shiftB));

        PolicyVersionSnapshot policy = new PolicyVersionSnapshot(
                UUID.randomUUID(), 1, 720, 2880
        );
        when(snapshotPort.findActivePolicySnapshot(orgId)).thenReturn(Optional.of(policy));
        when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(new OrganizationView(orgId, "TurnoCorp", "UTC", 0L)));

        Schedule sched = new Schedule(schedId, orgId, siteId, LocalDate.of(2026, 11, 2), pubId, 1L, now, now);
        when(scheduleRepository.findById(orgId, schedId)).thenReturn(Optional.of(sched));

        when(snapshotPort.findEmployeeSnapshots(eq(orgId), any())).thenReturn(Map.of(
                empA, new EmployeeSnapshot(empA, "Ana", pos1, true),
                empB, new EmployeeSnapshot(empB, "Beto", pos1, true)
        ));
        when(snapshotPort.findPositionSnapshots(eq(orgId), any())).thenReturn(Map.of(
                pos1, new PositionSnapshot(pos1, "Cajero", true)
        ));
        when(snapshotPort.findActiveUnavailabilities(eq(orgId), any(), any(), any())).thenReturn(List.of());
        when(snapshotPort.findFrontierShifts(eq(orgId), eq(siteId), eq(LocalDate.of(2026, 11, 2)), eq(ZoneId.of("UTC")), anyInt()))
                .thenReturn(new FrontierShiftsSnapshot(List.of(), List.of()));
        when(snapshotPort.findBasePublicationSnapshot(orgId, pubId)).thenReturn(Optional.empty());

        UUID supervisor = UUID.randomUUID();

        // 1. Preview
        SwapApprovalPreviewResult preview = previewUseCase.execute(orgId, supervisor, "SUPERVISOR", swapId, 1L);
        assertThat(preview.canProceed()).isTrue();
        assertThat(preview.blockers()).isEmpty();
        assertThat(preview.validationFingerprint()).isNotBlank();

        // 2. Approve con la huella generada en preview
        when(publicationRepository.findNextPublicationNumber(orgId, schedId)).thenReturn(2);
        when(publicationRepository.findNextAssignmentRevisionNumber(eq(orgId), eq(schedId), any())).thenReturn(2);
        when(publicationRepository.createPublicationAtomic(any(), any(), any(), any(), any(), any(), anyLong(), anyLong()))
                .thenAnswer(inv -> inv.getArgument(0));

        when(swapRequestRepository.findEventsBySwapId(orgId, swapId)).thenReturn(List.of());
        when(swapRequestRepository.updateStatusAtomic(any(), anyBoolean(), any())).thenAnswer(inv -> inv.getArgument(0));

        ApproveSwapCommand command = new ApproveSwapCommand(
                orgId, supervisor, "SUPERVISOR", swapId, 1L, preview.validationFingerprint(), null, Set.of(), UUID.randomUUID()
        );

        SwapApprovalResult approvalResult = approveUseCase.execute(command);
        assertThat(approvalResult).isNotNull();
        assertThat(approvalResult.status()).isEqualTo(SwapStatus.APROBADA);
        assertThat(approvalResult.publications()).hasSize(1);
        verify(publicationRepository).createPublicationAtomic(any(), any(), any(), any(), any(), any(), anyLong(), anyLong());
        verify(swapRequestRepository).updateStatusAtomic(any(), eq(true), any()); // true = liberar reservas
    }
}
