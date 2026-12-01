package com.turnoshift.certification.infrastructure.web;

import com.turnoshift.certification.application.PendingRegularizationsResponse;
import com.turnoshift.certification.application.PublishedComplianceTrackingService;
import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Controlador REST para consultas de cumplimiento normativo y compromisos pendientes de regularización.
 *
 * <p>Expone el endpoint centralizado {@code GET /api/v1/compliance/pending-regularizations}
 * respetando el control de acceso RBAC y alcance multisede:
 * <ul>
 *   <li>ADMINISTRADOR: audita los compromisos de toda la organización.</li>
 *   <li>SUPERVISOR: restringido a compromisos de sus sedes asignadas ({@code supervisor_site_scopes}).</li>
 *   <li>COLABORADOR: denegado (HTTP 403).</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/compliance")
public class ComplianceController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json;charset=UTF-8");

    private final PublishedComplianceTrackingService complianceTrackingService;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public ComplianceController(PublishedComplianceTrackingService complianceTrackingService) {
        this.complianceTrackingService = Objects.requireNonNull(complianceTrackingService, "complianceTrackingService no puede ser nulo");
    }

    @GetMapping("/pending-regularizations")
    public ResponseEntity<?> getPendingRegularizations(HttpServletRequest httpRequest) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!isAdmin(identity) && !isSupervisor(identity)) {
            return accessDeniedResponse(httpRequest, "Solo administradores y supervisores pueden consultar compromisos de cumplimiento.");
        }

        try {
            PendingRegularizationsResponse response = complianceTrackingService.findPendingRegularizations(
                    identity.organizationId(),
                    identity.userId(),
                    identity.role()
            );

            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(response);
        } catch (AccessDeniedException e) {
            return accessDeniedResponse(httpRequest, e.getMessage());
        } catch (Exception e) {
            return internalErrorResponse(httpRequest);
        }
    }

    private Optional<AuthenticatedIdentity> getAuthenticatedIdentity() {
        Authentication auth = securityContextHolderStrategy.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedIdentity identity) {
            return Optional.of(identity);
        }
        return Optional.empty();
    }

    private boolean isAdmin(AuthenticatedIdentity identity) {
        return "ADMINISTRADOR".equalsIgnoreCase(identity.role())
                || "ROLE_ADMINISTRADOR".equalsIgnoreCase(identity.role());
    }

    private boolean isSupervisor(AuthenticatedIdentity identity) {
        return "SUPERVISOR".equalsIgnoreCase(identity.role())
                || "ROLE_SUPERVISOR".equalsIgnoreCase(identity.role());
    }

    private ResponseEntity<ProblemDetailDto> sessionRequiredResponse(HttpServletRequest request) {
        return problemResponse(
                HttpStatus.UNAUTHORIZED,
                "/problems/session-required",
                "Sesión requerida",
                "Se requiere autenticación activa para acceder a este recurso.",
                "SESSION_REQUIRED",
                request
        );
    }

    private ResponseEntity<ProblemDetailDto> accessDeniedResponse(HttpServletRequest request, String detail) {
        return problemResponse(
                HttpStatus.FORBIDDEN,
                "/problems/access-denied",
                "Acceso denegado",
                detail,
                "ACCESS_DENIED",
                request
        );
    }

    private ResponseEntity<ProblemDetailDto> internalErrorResponse(HttpServletRequest request) {
        return problemResponse(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "/problems/internal-error",
                "Error interno del servidor",
                "Ha ocurrido un error inesperado al procesar la solicitud.",
                "INTERNAL_ERROR",
                request
        );
    }

    private ResponseEntity<ProblemDetailDto> problemResponse(
            HttpStatus status,
            String type,
            String title,
            String detail,
            String errorCode,
            HttpServletRequest request
    ) {
        ProblemDetailDto body = new ProblemDetailDto(
                type,
                title,
                status.value(),
                detail,
                request.getRequestURI(),
                errorCode,
                UUID.randomUUID().toString(),
                List.of()
        );
        return ResponseEntity.status(status)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .body(body);
    }
}
