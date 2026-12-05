package com.turnoshift.notification.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.notification.application.GetMyNotificationsUseCase;
import com.turnoshift.notification.application.MarkAllNotificationsAsReadUseCase;
import com.turnoshift.notification.application.MarkNotificationAsReadUseCase;
import com.turnoshift.notification.domain.InternalNotification;
import com.turnoshift.notification.infrastructure.web.dto.MarkAllNotificationsResponse;
import com.turnoshift.notification.infrastructure.web.dto.NotificationItemResponse;
import com.turnoshift.notification.infrastructure.web.dto.NotificationListResponse;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Controlador REST para la consulta y gestión de notificaciones internas del colaborador autenticado.
 * Aislamiento multi-tenant estricto: cada usuario solo accede a sus propias notificaciones en su organización.
 */
@RestController
public class MyNotificationController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json;charset=UTF-8");

    private final GetMyNotificationsUseCase getMyNotificationsUseCase;
    private final MarkNotificationAsReadUseCase markNotificationAsReadUseCase;
    private final MarkAllNotificationsAsReadUseCase markAllNotificationsAsReadUseCase;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public MyNotificationController(
            GetMyNotificationsUseCase getMyNotificationsUseCase,
            MarkNotificationAsReadUseCase markNotificationAsReadUseCase,
            MarkAllNotificationsAsReadUseCase markAllNotificationsAsReadUseCase
    ) {
        this.getMyNotificationsUseCase = Objects.requireNonNull(getMyNotificationsUseCase, "getMyNotificationsUseCase no puede ser nulo");
        this.markNotificationAsReadUseCase = Objects.requireNonNull(markNotificationAsReadUseCase, "markNotificationAsReadUseCase no puede ser nulo");
        this.markAllNotificationsAsReadUseCase = Objects.requireNonNull(markAllNotificationsAsReadUseCase, "markAllNotificationsAsReadUseCase no puede ser nulo");
    }

    /**
     * Consulta las notificaciones del colaborador autenticado.
     */
    @GetMapping("/api/v1/my/notifications")
    public ResponseEntity<?> getMyNotifications(
            @RequestParam(name = "unreadOnly", defaultValue = "false") boolean unreadOnly,
            @RequestParam(name = "page", required = false) Integer page,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (page != null) {
            if (page < 0 || page > 10000) return ResponseEntity.badRequest().build();
            var result = getMyNotificationsUseCase.executePage(identity.organizationId(), identity.userId(), identity.employeeId(), unreadOnly, page, 20);
            return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(new NotificationListResponse(result.items().stream().map(NotificationItemResponse::fromDomain).toList(), result.unreadCount(), result.hasMore()));
        }

        GetMyNotificationsUseCase.Result result = getMyNotificationsUseCase.execute(
                identity.organizationId(),
                identity.userId(),
                identity.employeeId(),
                unreadOnly
        );

        List<NotificationItemResponse> items = result.items().stream()
                .map(NotificationItemResponse::fromDomain)
                .toList();

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new NotificationListResponse(items, result.unreadCount()));
    }

    /**
     * Marca una notificación específica como leída.
     */
    @PostMapping("/api/v1/my/notifications/{id}/read")
    public ResponseEntity<?> markAsRead(
            @PathVariable("id") UUID notificationId,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        Optional<InternalNotification> updated = markNotificationAsReadUseCase.execute(
                identity.organizationId(),
                identity.userId(),
                identity.employeeId(),
                notificationId
        );

        if (updated.isEmpty()) {
            return buildProblem(
                    HttpStatus.NOT_FOUND,
                    "/problems/notification-not-found",
                    "Notificación no encontrada",
                    "La notificación solicitada no existe o no pertenece a tu usuario.",
                    "NOTIFICATION_NOT_FOUND",
                    httpRequest.getRequestURI()
            );
        }

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(NotificationItemResponse.fromDomain(updated.get()));
    }

    /**
     * Marca todas las notificaciones pendientes del usuario como leídas.
     */
    @PostMapping("/api/v1/my/notifications/read-all")
    public ResponseEntity<?> markAllAsRead(HttpServletRequest httpRequest) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        int count = markAllNotificationsAsReadUseCase.execute(
                identity.organizationId(),
                identity.userId(),
                identity.employeeId()
        );

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new MarkAllNotificationsResponse(count));
    }

    private Optional<AuthenticatedIdentity> getAuthenticatedIdentity() {
        Authentication auth = securityContextHolderStrategy.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedIdentity identity) {
            return Optional.of(identity);
        }
        return Optional.empty();
    }

    private ResponseEntity<?> sessionRequiredResponse(HttpServletRequest request) {
        return buildProblem(
                HttpStatus.UNAUTHORIZED,
                "/problems/session-required",
                "Sesión requerida",
                "Se requiere una sesión autenticada para acceder a las notificaciones.",
                "SESSION_REQUIRED",
                request.getRequestURI()
        );
    }

    private ResponseEntity<?> buildProblem(
            HttpStatus status,
            String type,
            String title,
            String detail,
            String code,
            String instance
    ) {
        return ResponseEntity.status(status)
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new ProblemDetailDto(
                        type,
                        title,
                        status.value(),
                        detail,
                        instance,
                        code,
                        UUID.randomUUID().toString(),
                        List.of()
                ));
    }
}
