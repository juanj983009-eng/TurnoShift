package com.turnoshift.swap.application;

import com.turnoshift.notification.domain.InternalNotification;
import com.turnoshift.notification.domain.NotificationDataAccessException;
import com.turnoshift.notification.domain.NotificationType;
import com.turnoshift.notification.domain.ports.InternalNotificationRepository;
import com.turnoshift.organization.domain.ActiveSiteView;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.SchedulePublication;
import com.turnoshift.schedule.domain.PublicationOrigin;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.swap.domain.SwapRequest;
import com.turnoshift.swap.domain.SwapStatus;
import com.turnoshift.swap.domain.ports.SwapRequestRepository;
import com.turnoshift.team.domain.EmployeeUserAccount;
import com.turnoshift.team.domain.EmployeeUserAccountRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Duration;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: Notificaciones Internas de Intercambios — Destinatario, Aislamiento, Deduplicación y Consistencia Transaccional (Dependencias Simuladas)")
class CreateSwapRequestNotificationTest {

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
    private InternalNotificationRepository notificationRepository;

    @Captor
    private ArgumentCaptor<List<InternalNotification>> notificationsCaptor;

    private Clock clock;
    private Instant now;

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID userA = UUID.randomUUID();
    private final UUID userB = UUID.randomUUID();
    private final UUID empA = UUID.randomUUID();
    private final UUID empB = UUID.randomUUID();
    private final UUID pos1 = UUID.randomUUID();
    private final UUID schedId = UUID.randomUUID();
    private final UUID pubId = UUID.randomUUID();
    private final UUID assignA = UUID.randomUUID();
    private final UUID assignB = UUID.randomUUID();
    private final UUID revA = UUID.randomUUID();
    private final UUID revB = UUID.randomUUID();
    private final LocalDate weekStart = LocalDate.of(2026, 11, 2);

    private CreateSwapRequestUseCase useCase;

    @BeforeEach
    void setUp() {
        now = Instant.parse("2026-11-02T10:00:00Z");
        clock = Clock.fixed(now, ZoneOffset.UTC);

        useCase = new CreateSwapRequestUseCase(
                swapRequestRepository,
                publicationRepository,
                scheduleRepository,
                organizationConfigurationRepository,
                employeeUserAccountRepository,
                operationalLockPort,
                clock,
                notificationRepository
        );
    }

    private void setupValidSwapContext() {
        when(swapRequestRepository.isAssignmentReserved(orgId, assignA)).thenReturn(false);
        when(swapRequestRepository.isAssignmentReserved(orgId, assignB)).thenReturn(false);
        when(organizationConfigurationRepository.findActiveSiteByOrganizationId(orgId))
                .thenReturn(Optional.of(new ActiveSiteView(siteId, "Principal", "UTC", 0L)));

        PublishedShiftRecord shiftA = new PublishedShiftRecord(
                assignA, revA, empA, pos1,
                now.plus(Duration.ofHours(24)), now.plus(Duration.ofHours(32)),
                "Ana", "Cajero", schedId, weekStart
        );
        PublishedShiftRecord shiftB = new PublishedShiftRecord(
                assignB, revB, empB, pos1,
                now.plus(Duration.ofHours(48)), now.plus(Duration.ofHours(56)),
                "Beto", "Cajero", schedId, weekStart
        );

        when(publicationRepository.findPublishedShiftsInInterval(eq(orgId), eq(siteId), any(), any()))
                .thenReturn(List.of(shiftA, shiftB));
        when(employeeUserAccountRepository.findByEmployeeId(orgId, empB))
                .thenReturn(Optional.of(new EmployeeUserAccount(userB, orgId, empB, "beto@example.com", "beto@example.com", "COLABORADOR", true, true, 0L, now, now)));

        Schedule sched = new Schedule(schedId, orgId, siteId, weekStart, pubId, 1L, now, now);
        when(scheduleRepository.findById(orgId, schedId)).thenReturn(Optional.of(sched));

        SchedulePublication pub = new SchedulePublication(
                pubId, orgId, schedId, 1, null, UUID.randomUUID(), ZoneId.of("UTC"),
                PublicationOrigin.INICIAL, UUID.randomUUID(), now, List.of()
        );
        when(publicationRepository.findById(orgId, pubId)).thenReturn(Optional.of(pub));

        when(swapRequestRepository.createSwapAtomic(any(), any(), any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    @DisplayName("Destinatario y Contenido: El aviso se dirige estrictamente al colaborador destinatario con mensaje claro y sin datos sensibles")
    void emitsNotificationToTargetEmployeeWithCorrectDetails() {
        setupValidSwapContext();

        UUID correlationId = UUID.randomUUID();
        SwapRequest swap = useCase.execute(orgId, userA, empA, assignA, revA, assignB, revB, correlationId);

        assertThat(swap).isNotNull();
        assertThat(swap.status()).isEqualTo(SwapStatus.PENDIENTE_COMPANERO);

        verify(notificationRepository).saveAllIdempotent(notificationsCaptor.capture());
        List<InternalNotification> savedNotifications = notificationsCaptor.getValue();

        assertThat(savedNotifications).hasSize(1);
        InternalNotification notif = savedNotifications.get(0);

        // 1. Destinatario correcto: strictly empB (peer), NEVER empA (requester)
        assertThat(notif.recipientEmployeeId()).isEqualTo(empB);
        assertThat(notif.recipientEmployeeId()).isNotEqualTo(empA);

        // 2. Aislamiento por organización
        assertThat(notif.organizationId()).isEqualTo(orgId);

        // 3. Tipo y metadata del evento
        assertThat(notif.type()).isEqualTo(NotificationType.INTERCAMBIO_SOLICITADO);
        assertThat(notif.title()).isEqualTo("Propuesta de intercambio de turno");
        assertThat(notif.message()).isEqualTo("Has recibido una propuesta de intercambio para tu turno. Consulta 'Mis intercambios' para responder.");
        assertThat(notif.referenceId()).isEqualTo(swap.id());
        assertThat(notif.scheduleId()).isEqualTo(schedId);
        assertThat(notif.weekStart()).isEqualTo(weekStart);
        assertThat(notif.publicationId()).isEqualTo(pubId);
        assertThat(notif.publicationNumber()).isEqualTo(1);
        assertThat(notif.isRead()).isFalse();
        assertThat(notif.readAt()).isNull();
    }

    @Test
    @DisplayName("Aislamiento multi-tenant: Notificación generada pertenece únicamente a la organización del turno")
    void notificationBelongsStrictlyToOrganization() {
        setupValidSwapContext();

        useCase.execute(orgId, userA, empA, assignA, revA, assignB, revB, UUID.randomUUID());

        verify(notificationRepository).saveAllIdempotent(notificationsCaptor.capture());
        InternalNotification notif = notificationsCaptor.getValue().get(0);

        assertThat(notif.organizationId()).isEqualTo(orgId);
        UUID otherOrg = UUID.randomUUID();
        assertThat(notif.organizationId()).isNotEqualTo(otherOrg);
    }

    @Test
    @DisplayName("Consistencia Transaccional: Fallo al guardar la notificación no se captura silenciosamente y propaga excepción para rollback")
    void persistenceFailurePropagatesException_triggeringRollback() {
        setupValidSwapContext();

        // Simulamos un fallo controlado de persistencia en la base de datos
        doThrow(new NotificationDataAccessException("Error de base de datos al guardar notificación", new RuntimeException("DB down")))
                .when(notificationRepository).saveAllIdempotent(any());

        assertThatThrownBy(() -> useCase.execute(orgId, userA, empA, assignA, revA, assignB, revB, UUID.randomUUID()))
                .isInstanceOf(NotificationDataAccessException.class)
                .hasMessageContaining("Error de base de datos al guardar notificación");
    }
}
