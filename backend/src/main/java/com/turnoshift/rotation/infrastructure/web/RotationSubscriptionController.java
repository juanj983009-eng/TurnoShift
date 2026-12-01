package com.turnoshift.rotation.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.organization.application.SiteSecurityService;
import com.turnoshift.organization.domain.SiteAccessDeniedException;
import com.turnoshift.rotation.application.CreateEmployeeRotationSubscriptionUseCase;
import com.turnoshift.rotation.application.DeleteEmployeeRotationSubscriptionUseCase;
import com.turnoshift.rotation.application.GetEmployeeRotationSubscriptionsUseCase;
import com.turnoshift.rotation.domain.EmployeeRotationSubscription;
import com.turnoshift.rotation.domain.InvalidRotationSubscriptionException;
import com.turnoshift.rotation.domain.OverlappingRotationSubscriptionException;
import com.turnoshift.rotation.domain.PatternSiteMismatchException;
import com.turnoshift.rotation.infrastructure.web.dto.CreateRotationSubscriptionRequest;
import com.turnoshift.rotation.infrastructure.web.dto.RotationSubscriptionResponse;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/planning/rotation-subscriptions")
public class RotationSubscriptionController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json");

    private final CreateEmployeeRotationSubscriptionUseCase createSubscriptionUseCase;
    private final GetEmployeeRotationSubscriptionsUseCase getSubscriptionsUseCase;
    private final DeleteEmployeeRotationSubscriptionUseCase deleteSubscriptionUseCase;
    private final SiteSecurityService siteSecurityService;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public RotationSubscriptionController(
            CreateEmployeeRotationSubscriptionUseCase createSubscriptionUseCase,
            GetEmployeeRotationSubscriptionsUseCase getSubscriptionsUseCase,
            DeleteEmployeeRotationSubscriptionUseCase deleteSubscriptionUseCase,
            SiteSecurityService siteSecurityService
    ) {
        this.createSubscriptionUseCase = Objects.requireNonNull(createSubscriptionUseCase, "createSubscriptionUseCase no puede ser nulo");
        this.getSubscriptionsUseCase = Objects.requireNonNull(getSubscriptionsUseCase, "getSubscriptionsUseCase no puede ser nulo");
        this.deleteSubscriptionUseCase = Objects.requireNonNull(deleteSubscriptionUseCase, "deleteSubscriptionUseCase no puede ser nulo");
        this.siteSecurityService = Objects.requireNonNull(siteSecurityService, "siteSecurityService no puede ser nulo");
    }

    @PostMapping
    public ResponseEntity<?> createSubscription(
            @RequestBody CreateRotationSubscriptionRequest request,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!"ADMINISTRADOR".equalsIgnoreCase(identity.role()) && !"SUPERVISOR".equalsIgnoreCase(identity.role())) {
            return accessDeniedResponse(httpRequest);
        }

        if (request == null || request.siteId() == null || request.employeeId() == null || request.patternId() == null) {
            return validationFailedResponse(httpRequest, "Los campos 'siteId', 'employeeId' y 'patternId' son obligatorios.");
        }
        if (request.anchorDate() == null || request.validFrom() == null) {
            return validationFailedResponse(httpRequest, "Los campos 'anchorDate' y 'validFrom' son obligatorios.");
        }
        if (request.phaseOffsetDays() < 0) {
            return validationFailedResponse(httpRequest, "El desfase de fase no puede ser negativo.");
        }

        siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), request.siteId(), identity.userId(), identity.role());

        EmployeeRotationSubscription created = createSubscriptionUseCase.execute(
                identity.organizationId(),
                request.siteId(),
                request.employeeId(),
                request.patternId(),
                request.anchorDate(),
                request.phaseOffsetDays(),
                request.validFrom(),
                request.validUntil(),
                request.customPositionId(),
                identity.userId()
        );

        return ResponseEntity.created(URI.create("/api/v1/planning/rotation-subscriptions/" + created.id()))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(RotationSubscriptionResponse.from(created));
    }

    @GetMapping
    public ResponseEntity<?> listSubscriptions(
            @RequestParam(name = "siteId", required = false) UUID siteId,
            @RequestParam(name = "employeeId", required = false) UUID employeeId,
            @RequestParam(name = "activeOnly", defaultValue = "false") boolean activeOnly,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (employeeId != null) {
            List<EmployeeRotationSubscription> subs = getSubscriptionsUseCase.executeByEmployee(identity.organizationId(), employeeId);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(subs.stream().map(RotationSubscriptionResponse::from).toList());
        }

        if (siteId == null) {
            return validationFailedResponse(httpRequest, "Debe especificar 'siteId' o 'employeeId' para consultar suscripciones.");
        }

        siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), siteId, identity.userId(), identity.role());

        List<EmployeeRotationSubscription> subs = getSubscriptionsUseCase.execute(identity.organizationId(), siteId, activeOnly);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(subs.stream().map(RotationSubscriptionResponse::from).toList());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteSubscription(
            @PathVariable("id") UUID id,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!"ADMINISTRADOR".equalsIgnoreCase(identity.role()) && !"SUPERVISOR".equalsIgnoreCase(identity.role())) {
            return accessDeniedResponse(httpRequest);
        }

        deleteSubscriptionUseCase.execute(identity.organizationId(), id);

        return ResponseEntity.noContent()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .build();
    }

    @ExceptionHandler(OverlappingRotationSubscriptionException.class)
    public ResponseEntity<ProblemDetailDto> handleOverlappingSubscription(HttpServletRequest request, OverlappingRotationSubscriptionException ex) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/overlapping-rotation-subscription", "Suscripción superpuesta", ex.getMessage(), "OVERLAPPING_ROTATION_SUBSCRIPTION", request);
    }

    @ExceptionHandler(PatternSiteMismatchException.class)
    public ResponseEntity<ProblemDetailDto> handlePatternSiteMismatch(HttpServletRequest request, PatternSiteMismatchException ex) {
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "/problems/pattern-site-mismatch", "Incompatibilidad de sede de patrón", ex.getMessage(), "PATTERN_SITE_MISMATCH", request);
    }

    @ExceptionHandler(InvalidRotationSubscriptionException.class)
    public ResponseEntity<ProblemDetailDto> handleInvalidSubscription(HttpServletRequest request, InvalidRotationSubscriptionException ex) {
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "/problems/invalid-rotation-subscription", "Suscripción inválida", ex.getMessage(), "INVALID_ROTATION_SUBSCRIPTION", request);
    }

    @ExceptionHandler(SiteAccessDeniedException.class)
    public ResponseEntity<ProblemDetailDto> handleSiteAccessDenied(HttpServletRequest request, SiteAccessDeniedException ex) {
        return buildProblemResponse(HttpStatus.FORBIDDEN, "/problems/site-access-denied", "Acceso denegado a la sede", ex.getMessage(), "SITE_ACCESS_DENIED", request);
    }

    private Optional<AuthenticatedIdentity> getAuthenticatedIdentity() {
        Authentication auth = securityContextHolderStrategy.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedIdentity identity) {
            return Optional.of(identity);
        }
        return Optional.empty();
    }

    private ResponseEntity<ProblemDetailDto> sessionRequiredResponse(HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.UNAUTHORIZED, "/problems/session-required", "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.", "SESSION_REQUIRED", request);
    }

    private ResponseEntity<ProblemDetailDto> accessDeniedResponse(HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.FORBIDDEN, "/problems/access-denied", "Acceso denegado", "No tienes permisos suficientes para realizar esta acción.", "ACCESS_DENIED", request);
    }

    private ResponseEntity<ProblemDetailDto> validationFailedResponse(HttpServletRequest request, String detail) {
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "/problems/validation-failed", "Error de validación", detail, "VALIDATION_FAILED", request);
    }

    private ResponseEntity<ProblemDetailDto> buildProblemResponse(
            HttpStatus status,
            String type,
            String title,
            String detail,
            String code,
            HttpServletRequest request
    ) {
        return ResponseEntity.status(status)
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new ProblemDetailDto(
                        type,
                        title,
                        status.value(),
                        detail,
                        request.getRequestURI(),
                        code,
                        UUID.randomUUID().toString(),
                        List.of()
                ));
    }
}
