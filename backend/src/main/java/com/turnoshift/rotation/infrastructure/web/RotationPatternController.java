package com.turnoshift.rotation.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.organization.application.SiteSecurityService;
import com.turnoshift.organization.domain.SiteAccessDeniedException;
import com.turnoshift.rotation.application.CreateRotationPatternUseCase;
import com.turnoshift.rotation.application.DeleteRotationPatternUseCase;
import com.turnoshift.rotation.application.GetRotationPatternByIdUseCase;
import com.turnoshift.rotation.application.GetRotationPatternsUseCase;
import com.turnoshift.rotation.application.UpdateRotationPatternUseCase;
import com.turnoshift.rotation.domain.InvalidRotationPatternException;
import com.turnoshift.rotation.domain.RotationDomainException;
import com.turnoshift.rotation.domain.RotationPattern;
import com.turnoshift.rotation.infrastructure.web.dto.CreateRotationPatternRequest;
import com.turnoshift.rotation.infrastructure.web.dto.RotationPatternResponse;
import com.turnoshift.rotation.infrastructure.web.dto.UpdateRotationPatternRequest;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/planning/rotation-patterns")
public class RotationPatternController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json");

    private final CreateRotationPatternUseCase createRotationPatternUseCase;
    private final GetRotationPatternsUseCase getRotationPatternsUseCase;
    private final GetRotationPatternByIdUseCase getRotationPatternByIdUseCase;
    private final UpdateRotationPatternUseCase updateRotationPatternUseCase;
    private final DeleteRotationPatternUseCase deleteRotationPatternUseCase;
    private final SiteSecurityService siteSecurityService;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public RotationPatternController(
            CreateRotationPatternUseCase createRotationPatternUseCase,
            GetRotationPatternsUseCase getRotationPatternsUseCase,
            GetRotationPatternByIdUseCase getRotationPatternByIdUseCase,
            UpdateRotationPatternUseCase updateRotationPatternUseCase,
            DeleteRotationPatternUseCase deleteRotationPatternUseCase,
            SiteSecurityService siteSecurityService
    ) {
        this.createRotationPatternUseCase = Objects.requireNonNull(createRotationPatternUseCase, "createRotationPatternUseCase no puede ser nulo");
        this.getRotationPatternsUseCase = Objects.requireNonNull(getRotationPatternsUseCase, "getRotationPatternsUseCase no puede ser nulo");
        this.getRotationPatternByIdUseCase = Objects.requireNonNull(getRotationPatternByIdUseCase, "getRotationPatternByIdUseCase no puede ser nulo");
        this.updateRotationPatternUseCase = Objects.requireNonNull(updateRotationPatternUseCase, "updateRotationPatternUseCase no puede ser nulo");
        this.deleteRotationPatternUseCase = Objects.requireNonNull(deleteRotationPatternUseCase, "deleteRotationPatternUseCase no puede ser nulo");
        this.siteSecurityService = Objects.requireNonNull(siteSecurityService, "siteSecurityService no puede ser nulo");
    }

    @PostMapping
    public ResponseEntity<?> createPattern(
            @RequestBody CreateRotationPatternRequest request,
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

        if (request == null || request.name() == null || request.name().isBlank()) {
            return validationFailedResponse(httpRequest, "El nombre del patrón es obligatorio.");
        }
        if (request.cycleLengthDays() < 1 || request.cycleLengthDays() > 365) {
            return validationFailedResponse(httpRequest, "La duración del ciclo debe estar entre 1 y 365 días.");
        }

        // Si es supervisor, debe especificar una sede y tener acceso a ella. Los corporativos (siteId == null) son exclusivos del admin.
        if ("SUPERVISOR".equalsIgnoreCase(identity.role())) {
            if (request.siteId() == null) {
                return buildProblemResponse(HttpStatus.FORBIDDEN, "/problems/access-denied", "Acceso denegado",
                        "Los supervisores solo pueden crear patrones vinculados a sus sedes autorizadas.", "ACCESS_DENIED", httpRequest);
            }
            siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), request.siteId(), identity.userId(), identity.role());
        } else if (request.siteId() != null) {
            siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), request.siteId(), identity.userId(), identity.role());
        }

        RotationPattern created = createRotationPatternUseCase.execute(
                identity.organizationId(),
                request.siteId(),
                identity.userId(),
                request.name().trim(),
                request.description(),
                request.cycleLengthDays(),
                request.days()
        );

        return ResponseEntity.created(URI.create("/api/v1/planning/rotation-patterns/" + created.id()))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(RotationPatternResponse.from(created));
    }

    @GetMapping
    public ResponseEntity<?> listPatterns(
            @RequestParam(name = "siteId", required = false) UUID siteId,
            @RequestParam(name = "activeOnly", defaultValue = "false") boolean activeOnly,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (siteId != null) {
            siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), siteId, identity.userId(), identity.role());
        } else if ("SUPERVISOR".equalsIgnoreCase(identity.role())) {
            Set<UUID> authorizedSiteIds = siteSecurityService.getSupervisorAuthorizedSiteIds(identity.organizationId(), identity.userId());
            List<RotationPattern> patterns = getRotationPatternsUseCase.execute(identity.organizationId(), null, activeOnly);
            List<RotationPatternResponse> responses = patterns.stream()
                    .filter(p -> p.siteId() == null || authorizedSiteIds.contains(p.siteId()))
                    .map(RotationPatternResponse::from)
                    .toList();
            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(responses);
        }

        List<RotationPattern> patterns = getRotationPatternsUseCase.execute(identity.organizationId(), siteId, activeOnly);
        List<RotationPatternResponse> responses = patterns.stream()
                .map(RotationPatternResponse::from)
                .toList();

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(responses);
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getPatternById(
            @PathVariable("id") UUID id,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        RotationPattern pattern = getRotationPatternByIdUseCase.execute(identity.organizationId(), id);
        if (pattern.siteId() != null) {
            siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), pattern.siteId(), identity.userId(), identity.role());
        }

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(RotationPatternResponse.from(pattern));
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> updatePattern(
            @PathVariable("id") UUID id,
            @RequestBody UpdateRotationPatternRequest request,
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

        RotationPattern existing = getRotationPatternByIdUseCase.execute(identity.organizationId(), id);
        if (existing.siteId() != null) {
            siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), existing.siteId(), identity.userId(), identity.role());
        } else if ("SUPERVISOR".equalsIgnoreCase(identity.role())) {
            return accessDeniedResponse(httpRequest);
        }

        RotationPattern updated = updateRotationPatternUseCase.execute(
                identity.organizationId(),
                id,
                request.name(),
                request.description(),
                request.cycleLengthDays(),
                request.isActive(),
                request.days()
        );

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(RotationPatternResponse.from(updated));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deletePattern(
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

        RotationPattern existing = getRotationPatternByIdUseCase.execute(identity.organizationId(), id);
        if (existing.siteId() != null) {
            siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), existing.siteId(), identity.userId(), identity.role());
        } else if ("SUPERVISOR".equalsIgnoreCase(identity.role())) {
            return accessDeniedResponse(httpRequest);
        }

        deleteRotationPatternUseCase.execute(identity.organizationId(), id);

        return ResponseEntity.noContent()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .build();
    }

    @ExceptionHandler(InvalidRotationPatternException.class)
    public ResponseEntity<ProblemDetailDto> handleInvalidRotationPattern(HttpServletRequest request, InvalidRotationPatternException ex) {
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "/problems/invalid-rotation-pattern", "Patrón de rotación inválido", ex.getMessage(), "INVALID_ROTATION_PATTERN", request);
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
