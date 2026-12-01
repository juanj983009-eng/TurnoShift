package com.turnoshift.schedule.infrastructure.web.breaktype;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.schedule.application.breaktype.ChangeOrganizationBreakTypeStatusUseCase;
import com.turnoshift.schedule.application.breaktype.CreateOrganizationBreakTypeUseCase;
import com.turnoshift.schedule.application.breaktype.GetOrganizationBreakTypesUseCase;
import com.turnoshift.schedule.application.breaktype.UpdateOrganizationBreakTypeUseCase;
import com.turnoshift.schedule.domain.breaktype.InvalidOrganizationBreakTypeDataException;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakType;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakTypeCodeAlreadyExistsException;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakTypeNotFoundException;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakTypeOptimisticLockException;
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
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@RestController
public class OrganizationBreakTypeController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json;charset=UTF-8");

    private final GetOrganizationBreakTypesUseCase getBreakTypesUseCase;
    private final CreateOrganizationBreakTypeUseCase createBreakTypeUseCase;
    private final UpdateOrganizationBreakTypeUseCase updateBreakTypeUseCase;
    private final ChangeOrganizationBreakTypeStatusUseCase changeBreakTypeStatusUseCase;

    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public OrganizationBreakTypeController(
            GetOrganizationBreakTypesUseCase getBreakTypesUseCase,
            CreateOrganizationBreakTypeUseCase createBreakTypeUseCase,
            UpdateOrganizationBreakTypeUseCase updateBreakTypeUseCase,
            ChangeOrganizationBreakTypeStatusUseCase changeBreakTypeStatusUseCase
    ) {
        this.getBreakTypesUseCase = Objects.requireNonNull(getBreakTypesUseCase, "getBreakTypesUseCase no puede ser nulo");
        this.createBreakTypeUseCase = Objects.requireNonNull(createBreakTypeUseCase, "createBreakTypeUseCase no puede ser nulo");
        this.updateBreakTypeUseCase = Objects.requireNonNull(updateBreakTypeUseCase, "updateBreakTypeUseCase no puede ser nulo");
        this.changeBreakTypeStatusUseCase = Objects.requireNonNull(changeBreakTypeStatusUseCase, "changeBreakTypeStatusUseCase no puede ser nulo");
    }

    // =========================================================================
    // 1. GET /api/v1/organization/break-types
    // =========================================================================

    @GetMapping("/api/v1/organization/break-types")
    public ResponseEntity<?> getBreakTypes(
            @RequestParam(name = "active", required = false) String activeParam,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        // ADMINISTRADOR y SUPERVISOR pueden consultar el catálogo completo; COLABORADOR puede consultar únicamente tipos activos para marcación
        if (!isAdmin(identity) && !isSupervisor(identity)) {
            if (activeParam == null || !"true".equalsIgnoreCase(activeParam.trim())) {
                return accessDeniedResponse(httpRequest, "Solo administradores o supervisores pueden consultar el catálogo completo de tipos de pausa.");
            }
        }

        Boolean activeFilter = null;
        if (activeParam != null) {
            String trimmed = activeParam.trim().toLowerCase(Locale.ROOT);
            if ("true".equals(trimmed)) {
                activeFilter = Boolean.TRUE;
            } else if ("false".equals(trimmed)) {
                activeFilter = Boolean.FALSE;
            } else {
                return validationFailedResponse(httpRequest, "El parámetro 'active' solo admite los valores 'true' o 'false'.");
            }
        }

        List<OrganizationBreakType> breakTypes = getBreakTypesUseCase.execute(identity.organizationId(), activeFilter);
        List<OrganizationBreakTypeResponse> response = breakTypes.stream()
                .map(OrganizationBreakTypeResponse::from)
                .toList();

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(response);
    }

    // =========================================================================
    // 2. POST /api/v1/organization/break-types
    // =========================================================================

    @PostMapping("/api/v1/organization/break-types")
    public ResponseEntity<?> createBreakType(
            @RequestBody CreateOrganizationBreakTypeRequest request,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!isAdmin(identity)) {
            return accessDeniedResponse(httpRequest, "Solo los administradores pueden crear tipos de pausa.");
        }

        if (request == null || request.code() == null || request.code().isBlank()
                || request.name() == null || request.name().isBlank()) {
            return validationFailedResponse(httpRequest, "El código y el nombre del tipo de pausa son obligatorios.");
        }

        boolean isComputable = Boolean.TRUE.equals(request.isComputable());
        boolean reducesCoverageDefault = request.reducesCoverageDefault() == null || request.reducesCoverageDefault();

        try {
            OrganizationBreakType created = createBreakTypeUseCase.execute(
                    identity.organizationId(),
                    request.code(),
                    request.name(),
                    isComputable,
                    reducesCoverageDefault
            );

            return ResponseEntity.status(HttpStatus.CREATED)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(OrganizationBreakTypeResponse.from(created));
        } catch (InvalidOrganizationBreakTypeDataException e) {
            return validationFailedResponse(httpRequest, e.getMessage());
        } catch (OrganizationBreakTypeCodeAlreadyExistsException e) {
            return conflictResponse(httpRequest, "/problems/break-type-code-exists", "Código de tipo de pausa duplicado", e.getMessage(), "BREAK_TYPE_CODE_ALREADY_EXISTS");
        }
    }

    // =========================================================================
    // 3. PUT /api/v1/organization/break-types/{id}
    // =========================================================================

    @PutMapping("/api/v1/organization/break-types/{id}")
    public ResponseEntity<?> updateBreakType(
            @PathVariable("id") String idParam,
            @RequestBody UpdateOrganizationBreakTypeRequest request,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!isAdmin(identity)) {
            return accessDeniedResponse(httpRequest, "Solo los administradores pueden modificar tipos de pausa.");
        }

        UUID id = parseUuid(idParam);
        if (id == null) {
            return validationFailedResponse(httpRequest, "El identificador del tipo de pausa debe ser un UUID válido.");
        }

        if (request == null || request.name() == null || request.name().isBlank() || request.expectedLockVersion() == null) {
            return validationFailedResponse(httpRequest, "El nombre y expectedLockVersion son obligatorios.");
        }

        boolean isComputable = Boolean.TRUE.equals(request.isComputable());
        boolean reducesCoverageDefault = request.reducesCoverageDefault() == null || request.reducesCoverageDefault();

        try {
            OrganizationBreakType updated = updateBreakTypeUseCase.execute(
                    identity.organizationId(),
                    id,
                    request.name(),
                    isComputable,
                    reducesCoverageDefault,
                    request.expectedLockVersion()
            );

            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(OrganizationBreakTypeResponse.from(updated));
        } catch (InvalidOrganizationBreakTypeDataException e) {
            return validationFailedResponse(httpRequest, e.getMessage());
        } catch (OrganizationBreakTypeNotFoundException e) {
            return notFoundResponse(httpRequest, "El tipo de pausa solicitado no existe.");
        } catch (OrganizationBreakTypeOptimisticLockException e) {
            return conflictResponse(httpRequest, "/problems/concurrent-modification", "Conflicto de concurrencia", e.getMessage(), "CONCURRENT_MODIFICATION");
        }
    }

    // =========================================================================
    // 4. PATCH /api/v1/organization/break-types/{id}/status
    // =========================================================================

    @PatchMapping("/api/v1/organization/break-types/{id}/status")
    public ResponseEntity<?> changeBreakTypeStatus(
            @PathVariable("id") String idParam,
            @RequestBody ChangeOrganizationBreakTypeStatusRequest request,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!isAdmin(identity)) {
            return accessDeniedResponse(httpRequest, "Solo los administradores pueden cambiar el estado de tipos de pausa.");
        }

        UUID id = parseUuid(idParam);
        if (id == null) {
            return validationFailedResponse(httpRequest, "El identificador del tipo de pausa debe ser un UUID válido.");
        }

        if (request == null || request.isActive() == null || request.expectedLockVersion() == null) {
            return validationFailedResponse(httpRequest, "isActive y expectedLockVersion son obligatorios.");
        }

        try {
            OrganizationBreakType updated = changeBreakTypeStatusUseCase.execute(
                    identity.organizationId(),
                    id,
                    request.isActive(),
                    request.expectedLockVersion()
            );

            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(OrganizationBreakTypeResponse.from(updated));
        } catch (OrganizationBreakTypeNotFoundException e) {
            return notFoundResponse(httpRequest, "El tipo de pausa solicitado no existe.");
        } catch (OrganizationBreakTypeOptimisticLockException e) {
            return conflictResponse(httpRequest, "/problems/concurrent-modification", "Conflicto de concurrencia", e.getMessage(), "CONCURRENT_MODIFICATION");
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private Optional<AuthenticatedIdentity> getAuthenticatedIdentity() {
        Authentication auth = securityContextHolderStrategy.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedIdentity identity) {
            return Optional.of(identity);
        }
        return Optional.empty();
    }

    private boolean isAdmin(AuthenticatedIdentity identity) {
        return "ADMINISTRADOR".equalsIgnoreCase(identity.role());
    }

    private boolean isSupervisor(AuthenticatedIdentity identity) {
        return "SUPERVISOR".equalsIgnoreCase(identity.role());
    }

    private UUID parseUuid(String value) {
        if (value == null) return null;
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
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

    private ResponseEntity<ProblemDetailDto> notFoundResponse(HttpServletRequest request, String detail) {
        return problemResponse(
                HttpStatus.NOT_FOUND,
                "/problems/not-found",
                "Recurso no encontrado",
                detail,
                "NOT_FOUND",
                request
        );
    }

    private ResponseEntity<ProblemDetailDto> validationFailedResponse(HttpServletRequest request, String detail) {
        return problemResponse(
                HttpStatus.BAD_REQUEST,
                "/problems/validation-failed",
                "Validación fallida",
                detail,
                "VALIDATION_FAILED",
                request
        );
    }

    private ResponseEntity<ProblemDetailDto> conflictResponse(
            HttpServletRequest request,
            String typeUri,
            String title,
            String detail,
            String code
    ) {
        return problemResponse(
                HttpStatus.CONFLICT,
                typeUri,
                title,
                detail,
                code,
                request
        );
    }

    private ResponseEntity<ProblemDetailDto> problemResponse(
            HttpStatus status,
            String typeUri,
            String title,
            String detail,
            String code,
            HttpServletRequest request
    ) {
        ProblemDetailDto dto = new ProblemDetailDto(
                typeUri,
                title,
                status.value(),
                detail,
                request.getRequestURI(),
                code,
                UUID.randomUUID().toString(),
                List.of()
        );
        return ResponseEntity.status(status)
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(dto);
    }
}
