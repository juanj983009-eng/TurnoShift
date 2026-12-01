package com.turnoshift.notification.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.notification.application.GetMyNotificationsUseCase;
import com.turnoshift.notification.application.MarkAllNotificationsAsReadUseCase;
import com.turnoshift.notification.application.MarkNotificationAsReadUseCase;
import com.turnoshift.notification.domain.InternalNotification;
import com.turnoshift.notification.domain.NotificationType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: MyNotificationController - API REST de Notificaciones Internas")
class MyNotificationControllerTest {

    @Mock
    private GetMyNotificationsUseCase getMyNotificationsUseCase;
    @Mock
    private MarkNotificationAsReadUseCase markNotificationAsReadUseCase;
    @Mock
    private MarkAllNotificationsAsReadUseCase markAllNotificationsAsReadUseCase;

    private MockMvc mockMvc;

    private final UUID orgId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID empId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        MyNotificationController controller = new MyNotificationController(
                getMyNotificationsUseCase,
                markNotificationAsReadUseCase,
                markAllNotificationsAsReadUseCase
        );
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticate(UUID employeeId) {
        AuthenticatedIdentity identity = new AuthenticatedIdentity(
                userId,
                orgId,
                "colab@turnoshift.test",
                "Juan Pérez",
                "ROLE_COLABORADOR",
                employeeId,
                1L,
                "Empresa Test",
                "America/Bogota"
        );
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                identity,
                null,
                List.of(new SimpleGrantedAuthority("ROLE_COLABORADOR"))
        );
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(auth);
        SecurityContextHolder.setContext(ctx);
    }

    @Test
    @DisplayName("GET /api/v1/my/notifications - Retorna 401 si no hay sesión")
    void getNotifications_unauthenticated_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/my/notifications"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REQUIRED"));
    }

    @Test
    @DisplayName("GET /api/v1/my/notifications - Usuario sin empleado vinculado retorna lista vacía limpia")
    void getNotifications_noEmployeeLinked_returnsEmptyList() throws Exception {
        authenticate(null);

        when(getMyNotificationsUseCase.execute(orgId, userId, null, false))
                .thenReturn(new GetMyNotificationsUseCase.Result(List.of(), 0));

        mockMvc.perform(get("/api/v1/my/notifications"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.unreadCount").value(0));
    }

    @Test
    @DisplayName("GET /api/v1/my/notifications - Retorna lista de notificaciones y conteo no leído")
    void getNotifications_authenticated_returnsList() throws Exception {
        authenticate(empId);

        UUID notifId = UUID.randomUUID();
        InternalNotification item = new InternalNotification(
                notifId,
                orgId,
                empId,
                "Nuevo horario publicado",
                "Se ha publicado el horario para la semana del 2026-11-09.",
                NotificationType.HORARIO_PUBLICADO,
                UUID.randomUUID(),
                LocalDate.of(2026, 11, 9),
                UUID.randomUUID(),
                1,
                false,
                null,
                Instant.parse("2026-11-06T10:00:00Z")
        );

        when(getMyNotificationsUseCase.execute(orgId, userId, empId, false))
                .thenReturn(new GetMyNotificationsUseCase.Result(List.of(item), 1));

        mockMvc.perform(get("/api/v1/my/notifications"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(notifId.toString()))
                .andExpect(jsonPath("$.items[0].title").value("Nuevo horario publicado"))
                .andExpect(jsonPath("$.items[0].isRead").value(false))
                .andExpect(jsonPath("$.items[0].weekStart").value("2026-11-09"))
                .andExpect(jsonPath("$.unreadCount").value(1));
    }

    @Test
    @DisplayName("GET /api/v1/my/notifications - Retorna notificación de propuesta de intercambio con tipo INTERCAMBIO_SOLICITADO")
    void getNotifications_returnsSwapRequestedNotification() throws Exception {
        authenticate(empId);

        UUID notifId = UUID.randomUUID();
        UUID swapId = UUID.randomUUID();
        InternalNotification item = InternalNotification.createForRequest(
                orgId,
                empId,
                "Propuesta de intercambio de turno",
                "Has recibido una propuesta de intercambio para tu turno. Consulta 'Mis intercambios' para responder.",
                NotificationType.INTERCAMBIO_SOLICITADO,
                UUID.randomUUID(),
                LocalDate.of(2026, 11, 9),
                UUID.randomUUID(),
                1,
                swapId,
                Instant.parse("2026-11-06T10:00:00Z")
        );

        when(getMyNotificationsUseCase.execute(orgId, userId, empId, false))
                .thenReturn(new GetMyNotificationsUseCase.Result(List.of(item), 1));

        mockMvc.perform(get("/api/v1/my/notifications"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(item.id().toString()))
                .andExpect(jsonPath("$.items[0].title").value("Propuesta de intercambio de turno"))
                .andExpect(jsonPath("$.items[0].type").value("INTERCAMBIO_SOLICITADO"))
                .andExpect(jsonPath("$.items[0].isRead").value(false))
                .andExpect(jsonPath("$.unreadCount").value(1));
    }

    @Test
    @DisplayName("POST /api/v1/my/notifications/{id}/read - Marca notificación como leída")
    void markAsRead_success() throws Exception {
        authenticate(empId);

        UUID notifId = UUID.randomUUID();
        InternalNotification item = new InternalNotification(
                notifId,
                orgId,
                empId,
                "Nuevo horario publicado",
                "Se ha publicado el horario.",
                NotificationType.HORARIO_PUBLICADO,
                UUID.randomUUID(),
                LocalDate.of(2026, 11, 9),
                UUID.randomUUID(),
                1,
                true,
                Instant.parse("2026-11-06T10:05:00Z"),
                Instant.parse("2026-11-06T10:00:00Z")
        );

        when(markNotificationAsReadUseCase.execute(orgId, userId, empId, notifId))
                .thenReturn(Optional.of(item));

        mockMvc.perform(post("/api/v1/my/notifications/" + notifId + "/read"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(notifId.toString()))
                .andExpect(jsonPath("$.isRead").value(true));

        verify(markNotificationAsReadUseCase).execute(orgId, userId, empId, notifId);
    }

    @Test
    @DisplayName("POST /api/v1/my/notifications/read-all - Marca todas como leídas")
    void markAllAsRead_success() throws Exception {
        authenticate(empId);

        when(markAllNotificationsAsReadUseCase.execute(orgId, userId, empId))
                .thenReturn(3);

        mockMvc.perform(post("/api/v1/my/notifications/read-all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markedCount").value(3));

        verify(markAllNotificationsAsReadUseCase).execute(orgId, userId, empId);
    }

    @Test
    @DisplayName("POST /api/v1/my/notifications/{id}/read - Privacidad: Notificación ajena o inexistente devuelve 404 Problem Detail")
    void markAsRead_unauthorizedOrNotFound_returns404() throws Exception {
        authenticate(empId);
        UUID foreignNotifId = UUID.randomUUID();

        when(markNotificationAsReadUseCase.execute(orgId, userId, empId, foreignNotifId))
                .thenReturn(Optional.empty());

        mockMvc.perform(post("/api/v1/my/notifications/" + foreignNotifId + "/read"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOTIFICATION_NOT_FOUND"))
                .andExpect(jsonPath("$.title").value("Notificación no encontrada"));
    }
}
