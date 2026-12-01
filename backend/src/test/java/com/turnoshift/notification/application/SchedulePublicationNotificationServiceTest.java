package com.turnoshift.notification.application;

import com.turnoshift.notification.domain.InternalNotification;
import com.turnoshift.notification.domain.NotificationDataAccessException;
import com.turnoshift.notification.domain.NotificationType;
import com.turnoshift.notification.domain.ports.InternalNotificationRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: SchedulePublicationNotificationService — Política Transaccional y Deduplicación (Dependencias Simuladas)")
class SchedulePublicationNotificationServiceTest {

    @Mock
    private InternalNotificationRepository repository;

    @InjectMocks
    private SchedulePublicationNotificationService service;

    private final UUID orgId = UUID.randomUUID();
    private final UUID schedId = UUID.randomUUID();
    private final UUID pubId = UUID.randomUUID();
    private final LocalDate weekStart = LocalDate.of(2026, 11, 9);
    private final Instant now = Instant.parse("2026-11-06T12:00:00Z");

    @Test
    @DisplayName("notifyPublication — Emite notificaciones y deduplica destinatarios duplicados en memoria")
    void notifyPublication_savesIdempotentAndDeduplicatesInMemory() {
        UUID emp1 = UUID.randomUUID();
        UUID emp2 = UUID.randomUUID();

        // Se envía emp1 duplicado intencionalmente
        service.notifyPublication(
                orgId,
                schedId,
                weekStart,
                pubId,
                1,
                NotificationType.HORARIO_PUBLICADO,
                "Nuevo horario publicado",
                "Se ha publicado el horario para la semana del 2026-11-09.",
                List.of(emp1, emp2, emp1),
                now
        );

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<InternalNotification>> captor = ArgumentCaptor.forClass(List.class);
        verify(repository).saveAllIdempotent(captor.capture());

        List<InternalNotification> captured = captor.getValue();
        assertThat(captured).hasSize(2);
        assertThat(captured).extracting(InternalNotification::recipientEmployeeId)
                .containsExactly(emp1, emp2);
        assertThat(captured).allMatch(n -> n.type() == NotificationType.HORARIO_PUBLICADO);
        assertThat(captured).allMatch(n -> n.weekStart().equals(weekStart));
        assertThat(captured).allMatch(n -> !n.isRead());
    }

    @Test
    @DisplayName("notifyPublication — No realiza llamadas si la lista de destinatarios está vacía")
    void notifyPublication_emptyRecipients_doesNothing() {
        service.notifyPublication(
                orgId,
                schedId,
                weekStart,
                pubId,
                1,
                NotificationType.HORARIO_PUBLICADO,
                "Título",
                "Mensaje",
                List.of(),
                now
        );

        verify(repository, never()).saveAllIdempotent(anyList());
    }

    @Test
    @DisplayName("notifyPublication — Política Transaccional: error de persistencia se propaga para forzar rollback atómico")
    void notifyPublication_repositoryException_propagatesToRollbackTransaction() {
        UUID emp1 = UUID.randomUUID();
        doThrow(new NotificationDataAccessException("Fallo simulado de conexión a base de datos"))
                .when(repository).saveAllIdempotent(anyList());

        assertThatThrownBy(() -> service.notifyPublication(
                orgId,
                schedId,
                weekStart,
                pubId,
                1,
                NotificationType.HORARIO_PUBLICADO,
                "Título",
                "Mensaje",
                List.of(emp1),
                now
        ))
        .isInstanceOf(NotificationDataAccessException.class)
        .hasMessageContaining("Fallo simulado de conexión");
    }
}
