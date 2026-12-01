package com.turnoshift.organization.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.organization.application.ChangeSiteStatusUseCase;
import com.turnoshift.organization.application.CreateSiteUseCase;
import com.turnoshift.organization.application.GetEmployeeSiteAuthorizationsUseCase;
import com.turnoshift.organization.application.GetSupervisorSiteScopesUseCase;
import com.turnoshift.organization.application.ListSitesUseCase;
import com.turnoshift.organization.application.ListSupervisorsUseCase;
import com.turnoshift.organization.application.SiteSecurityService;
import com.turnoshift.organization.application.UpdateEmployeeSiteAuthorizationsUseCase;
import com.turnoshift.organization.application.UpdateSiteUseCase;
import com.turnoshift.organization.application.UpdateSupervisorSiteScopesUseCase;
import com.turnoshift.organization.domain.AccessibleSiteDto;
import com.turnoshift.organization.domain.EmployeeHasPendingCommitmentsException;
import com.turnoshift.organization.domain.EmployeeHomeSiteRequiredException;
import com.turnoshift.organization.domain.EmployeeSiteAuthorizationItem;
import com.turnoshift.organization.domain.InvalidSiteDataException;
import com.turnoshift.organization.domain.InvalidSupervisorRoleException;
import com.turnoshift.organization.domain.PrimarySiteProtectedException;
import com.turnoshift.organization.domain.SecondarySitePlanningLockedException;
import com.turnoshift.organization.domain.Site;
import com.turnoshift.organization.domain.SiteAccessDeniedException;
import com.turnoshift.organization.domain.SiteCodeAlreadyExistsException;
import com.turnoshift.organization.domain.SiteHasPendingCommitmentsException;
import com.turnoshift.organization.domain.SiteLicenseLimitExceededException;
import com.turnoshift.organization.domain.SiteNotFoundException;
import com.turnoshift.organization.domain.SiteOptimisticLockException;
import com.turnoshift.organization.domain.SiteResourceMismatchException;
import com.turnoshift.organization.domain.SupervisorSiteScopeItem;
import com.turnoshift.organization.domain.SupervisorUserSummary;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Controlador REST para la gestión administrativa de sedes, scopes de supervisores
 * y autorizaciones territoriales de colaboradores (Multisede Entrega 1.2).
 */
@RestController
@Validated
public class SiteManagementController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json;charset=UTF-8");

    private final ListSitesUseCase listSitesUseCase;
    private final CreateSiteUseCase createSiteUseCase;
    private final UpdateSiteUseCase updateSiteUseCase;
    private final ChangeSiteStatusUseCase changeSiteStatusUseCase;
    private final GetSupervisorSiteScopesUseCase getSupervisorSiteScopesUseCase;
    private final UpdateSupervisorSiteScopesUseCase updateSupervisorSiteScopesUseCase;
    private final ListSupervisorsUseCase listSupervisorsUseCase;
    private final GetEmployeeSiteAuthorizationsUseCase getEmployeeSiteAuthorizationsUseCase;
    private final UpdateEmployeeSiteAuthorizationsUseCase updateEmployeeSiteAuthorizationsUseCase;
    private final SiteSecurityService siteSecurityService;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public SiteManagementController(
            ListSitesUseCase listSitesUseCase,
            CreateSiteUseCase createSiteUseCase,
            UpdateSiteUseCase updateSiteUseCase,
            ChangeSiteStatusUseCase changeSiteStatusUseCase,
            GetSupervisorSiteScopesUseCase getSupervisorSiteScopesUseCase,
            UpdateSupervisorSiteScopesUseCase updateSupervisorSiteScopesUseCase,
            ListSupervisorsUseCase listSupervisorsUseCase,
            GetEmployeeSiteAuthorizationsUseCase getEmployeeSiteAuthorizationsUseCase,
            UpdateEmployeeSiteAuthorizationsUseCase updateEmployeeSiteAuthorizationsUseCase,
            SiteSecurityService siteSecurityService
    ) {
        this.listSitesUseCase = Objects.requireNonNull(listSitesUseCase, "listSitesUseCase no puede ser nulo");
        this.createSiteUseCase = Objects.requireNonNull(createSiteUseCase, "createSiteUseCase no puede ser nulo");
        this.updateSiteUseCase = Objects.requireNonNull(updateSiteUseCase, "updateSiteUseCase no puede ser nulo");
        this.changeSiteStatusUseCase = Objects.requireNonNull(changeSiteStatusUseCase, "changeSiteStatusUseCase no puede ser nulo");
        this.getSupervisorSiteScopesUseCase = Objects.requireNonNull(getSupervisorSiteScopesUseCase, "getSupervisorSiteScopesUseCase no puede ser nulo");
        this.updateSupervisorSiteScopesUseCase = Objects.requireNonNull(updateSupervisorSiteScopesUseCase, "updateSupervisorSiteScopesUseCase no puede ser nulo");
        this.listSupervisorsUseCase = Objects.requireNonNull(listSupervisorsUseCase, "listSupervisorsUseCase no puede ser nulo");
        this.getEmployeeSiteAuthorizationsUseCase = Objects.requireNonNull(getEmployeeSiteAuthorizationsUseCase, "getEmployeeSiteAuthorizationsUseCase no puede ser nulo");
        this.updateEmployeeSiteAuthorizationsUseCase = Objects.requireNonNull(updateEmployeeSiteAuthorizationsUseCase, "updateEmployeeSiteAuthorizationsUseCase no puede ser nulo");
        this.siteSecurityService = Objects.requireNonNull(siteSecurityService, "siteSecurityService no puede ser nulo");
    }

    // =========================================================================
    // 0. GET /api/v1/organization/accessible-sites
    // =========================================================================

    @GetMapping("/api/v1/organization/accessible-sites")
    public ResponseEntity<?> listAccessibleSites(HttpServletRequest request) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(request);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        List<AccessibleSiteDto> response = siteSecurityService.listAccessibleSites(
                identity.organizationId(),
                identity.userId(),
                identity.role()
        );

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(response);
    }

    // =========================================================================
    // 1. GET /api/v1/organization/sites
    // =========================================================================

    @GetMapping("/api/v1/organization/sites")
    public ResponseEntity<?> listSites(HttpServletRequest request) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(request);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        List<Site> sites = listSitesUseCase.execute(identity.organizationId());
        List<SiteResponse> response = sites.stream()
                .map(SiteResponse::from)
                .toList();

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(response);
    }

    // =========================================================================
    // 2. POST /api/v1/organization/sites
    // =========================================================================

    @PostMapping("/api/v1/organization/sites")
    public ResponseEntity<?> createSite(
            @RequestBody CreateSiteRequest body,
            HttpServletRequest request
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(request);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (body == null) {
            return validationFailedResponse(request, "El cuerpo de la petición es obligatorio.");
        }

        Site created = createSiteUseCase.execute(identity.organizationId(), body.code(), body.name());
        return ResponseEntity.status(HttpStatus.CREATED)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(SiteResponse.from(created));
    }

    // =========================================================================
    // 3. PUT /api/v1/organization/sites/{siteId}
    // =========================================================================

    @PutMapping("/api/v1/organization/sites/{siteId}")
    public ResponseEntity<?> updateSite(
            @PathVariable("siteId") UUID siteId,
            @RequestBody UpdateSiteRequest body,
            HttpServletRequest request
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(request);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (body == null || body.expectedLockVersion() == null) {
            return validationFailedResponse(request, "expectedLockVersion y name son campos obligatorios.");
        }

        Site updated = updateSiteUseCase.execute(
                identity.organizationId(),
                siteId,
                body.name(),
                body.expectedLockVersion()
        );

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(SiteResponse.from(updated));
    }

    // =========================================================================
    // 4. PATCH /api/v1/organization/sites/{siteId}/status
    // =========================================================================

    @PatchMapping("/api/v1/organization/sites/{siteId}/status")
    public ResponseEntity<?> changeSiteStatus(
            @PathVariable("siteId") UUID siteId,
            @RequestBody ChangeSiteStatusRequest body,
            HttpServletRequest request
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(request);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (body == null || body.isActive() == null || body.expectedLockVersion() == null) {
            return validationFailedResponse(request, "isActive y expectedLockVersion son campos obligatorios.");
        }

        Site updated = changeSiteStatusUseCase.execute(
                identity.organizationId(),
                siteId,
                body.isActive(),
                body.expectedLockVersion()
        );

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(SiteResponse.from(updated));
    }

    // =========================================================================
    // 4b. GET /api/v1/organization/supervisors
    // =========================================================================

    @GetMapping("/api/v1/organization/supervisors")
    public ResponseEntity<?> listSupervisors(HttpServletRequest request) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(request);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        List<SupervisorUserSummary> supervisors = listSupervisorsUseCase.execute(identity.organizationId());
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(supervisors);
    }

    // =========================================================================
    // 5. GET /api/v1/organization/supervisors/{userId}/site-scopes
    // =========================================================================

    @GetMapping("/api/v1/organization/supervisors/{userId}/site-scopes")
    public ResponseEntity<?> getSupervisorScopes(
            @PathVariable("userId") UUID userId,
            HttpServletRequest request
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(request);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        List<SupervisorSiteScopeItem> scopes = getSupervisorSiteScopesUseCase.execute(identity.organizationId(), userId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new SupervisorScopesResponse(userId, scopes));
    }

    // =========================================================================
    // 6. PUT /api/v1/organization/supervisors/{userId}/site-scopes
    // =========================================================================

    @PutMapping("/api/v1/organization/supervisors/{userId}/site-scopes")
    public ResponseEntity<?> updateSupervisorScopes(
            @PathVariable("userId") UUID userId,
            @RequestBody UpdateSupervisorScopesRequest body,
            HttpServletRequest request
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(request);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (body == null || body.siteIds() == null) {
            return validationFailedResponse(request, "siteIds es un campo obligatorio.");
        }

        List<SupervisorSiteScopeItem> updated = updateSupervisorSiteScopesUseCase.execute(
                identity.organizationId(),
                userId,
                body.siteIds(),
                identity.userId()
        );

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new SupervisorScopesResponse(userId, updated));
    }

    // =========================================================================
    // 7. GET /api/v1/employees/{employeeId}/site-authorizations
    // =========================================================================

    @GetMapping("/api/v1/employees/{employeeId}/site-authorizations")
    public ResponseEntity<?> getEmployeeAuthorizations(
            @PathVariable("employeeId") UUID employeeId,
            HttpServletRequest request
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(request);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        var result = getEmployeeSiteAuthorizationsUseCase.execute(identity.organizationId(), employeeId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new EmployeeAuthorizationsResponse(result.employeeId(), result.homeSiteId(), result.authorizations()));
    }

    // =========================================================================
    // 8. PUT /api/v1/employees/{employeeId}/site-authorizations
    // =========================================================================

    @PutMapping("/api/v1/employees/{employeeId}/site-authorizations")
    public ResponseEntity<?> updateEmployeeAuthorizations(
            @PathVariable("employeeId") UUID employeeId,
            @RequestBody UpdateEmployeeAuthorizationsRequest body,
            HttpServletRequest request
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(request);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (body == null || body.siteIds() == null) {
            return validationFailedResponse(request, "siteIds es un campo obligatorio.");
        }

        List<EmployeeSiteAuthorizationItem> updated = updateEmployeeSiteAuthorizationsUseCase.execute(
                identity.organizationId(),
                employeeId,
                body.siteIds(),
                identity.userId()
        );

        UUID homeSiteId = updated.stream()
                .filter(EmployeeSiteAuthorizationItem::isHomeSite)
                .map(EmployeeSiteAuthorizationItem::siteId)
                .findFirst()
                .orElse(body.siteIds().iterator().next());

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new EmployeeAuthorizationsResponse(employeeId, homeSiteId, updated));
    }

    // =========================================================================
    // Manejo de Excepciones Problem Details (RFC 9457)
    // =========================================================================

    @ExceptionHandler(SiteNotFoundException.class)
    public ResponseEntity<ProblemDetailDto> handleSiteNotFound(SiteNotFoundException ex, HttpServletRequest req) {
        return problem(HttpStatus.NOT_FOUND, "/problems/site-not-found", "Sede no encontrada", ex.getMessage(), "SITE_NOT_FOUND", req);
    }

    @ExceptionHandler(SiteCodeAlreadyExistsException.class)
    public ResponseEntity<ProblemDetailDto> handleCodeConflict(SiteCodeAlreadyExistsException ex, HttpServletRequest req) {
        return problem(HttpStatus.CONFLICT, "/problems/site-code-conflict", "Código de sede ya registrado", ex.getMessage(), "SITE_CODE_ALREADY_EXISTS", req);
    }

    @ExceptionHandler(PrimarySiteProtectedException.class)
    public ResponseEntity<ProblemDetailDto> handlePrimaryProtected(PrimarySiteProtectedException ex, HttpServletRequest req) {
        return problem(HttpStatus.CONFLICT, "/problems/primary-site-protected", "Sede principal protegida", ex.getMessage(), "PRIMARY_SITE_CANNOT_BE_DEACTIVATED", req);
    }

    @ExceptionHandler(SiteLicenseLimitExceededException.class)
    public ResponseEntity<ProblemDetailDto> handleLicenseLimit(SiteLicenseLimitExceededException ex, HttpServletRequest req) {
        return problem(HttpStatus.CONFLICT, "/problems/site-license-limit-exceeded", "Límite de sedes activas alcanzado", ex.getMessage(), "SITE_LICENSE_LIMIT_EXCEEDED", req);
    }

    @ExceptionHandler(SiteHasPendingCommitmentsException.class)
    public ResponseEntity<ProblemDetailDto> handleSitePendingCommitments(SiteHasPendingCommitmentsException ex, HttpServletRequest req) {
        return problem(HttpStatus.CONFLICT, "/problems/site-pending-commitments", "Sede con compromisos pendientes", ex.getMessage(), "SITE_HAS_PENDING_COMMITMENTS", req);
    }

    @ExceptionHandler(InvalidSupervisorRoleException.class)
    public ResponseEntity<ProblemDetailDto> handleInvalidSupervisorRole(InvalidSupervisorRoleException ex, HttpServletRequest req) {
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/invalid-user-role", "Rol de usuario inválido", ex.getMessage(), "INVALID_USER_ROLE", req);
    }

    @ExceptionHandler(EmployeeHomeSiteRequiredException.class)
    public ResponseEntity<ProblemDetailDto> handleHomeSiteRequired(EmployeeHomeSiteRequiredException ex, HttpServletRequest req) {
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/home-site-required", "Sede principal de adscripción requerida", ex.getMessage(), "HOME_SITE_AUTHORIZATION_REQUIRED", req);
    }

    @ExceptionHandler(EmployeeHasPendingCommitmentsException.class)
    public ResponseEntity<ProblemDetailDto> handleEmployeePendingCommitments(EmployeeHasPendingCommitmentsException ex, HttpServletRequest req) {
        return problem(HttpStatus.CONFLICT, "/problems/employee-pending-commitments", "Colaborador con compromisos pendientes", ex.getMessage(), "EMPLOYEE_HAS_PENDING_COMMITMENTS", req);
    }

    @ExceptionHandler(SiteOptimisticLockException.class)
    public ResponseEntity<ProblemDetailDto> handleOptimisticLock(SiteOptimisticLockException ex, HttpServletRequest req) {
        return problem(HttpStatus.CONFLICT, "/problems/concurrent-modification", "Conflicto de concurrencia", "El recurso fue modificado por otra operación concurrente.", "CONCURRENT_MODIFICATION", req);
    }

    @ExceptionHandler(InvalidSiteDataException.class)
    public ResponseEntity<ProblemDetailDto> handleInvalidSiteData(InvalidSiteDataException ex, HttpServletRequest req) {
        return problem(HttpStatus.BAD_REQUEST, "/problems/invalid-site-data", "Datos de sede inválidos", ex.getMessage(), "INVALID_SITE_DATA", req);
    }

    @ExceptionHandler(SiteAccessDeniedException.class)
    public ResponseEntity<ProblemDetailDto> handleSiteAccessDenied(SiteAccessDeniedException ex, HttpServletRequest req) {
        return problem(HttpStatus.FORBIDDEN, "/problems/site-access-denied", "Acceso a sede denegado", ex.getMessage(), "SITE_ACCESS_DENIED", req);
    }

    @ExceptionHandler(SecondarySitePlanningLockedException.class)
    public ResponseEntity<ProblemDetailDto> handleSecondarySiteLocked(SecondarySitePlanningLockedException ex, HttpServletRequest req) {
        return problem(HttpStatus.CONFLICT, "/problems/secondary-site-planning-locked", "Planificación en sede secundaria bloqueada", ex.getMessage(), "SECONDARY_SITE_PLANNING_LOCKED", req);
    }

    @ExceptionHandler(SiteResourceMismatchException.class)
    public ResponseEntity<ProblemDetailDto> handleSiteResourceMismatch(SiteResourceMismatchException ex, HttpServletRequest req) {
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/site-resource-mismatch", "Discordancia de sede en el recurso", ex.getMessage(), "SITE_RESOURCE_MISMATCH", req);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private Optional<AuthenticatedIdentity> getAuthenticatedIdentity() {
        Authentication auth = securityContextHolderStrategy.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken) && auth.getPrincipal() instanceof AuthenticatedIdentity identity) {
            return Optional.of(identity);
        }
        return Optional.empty();
    }

    private ResponseEntity<ProblemDetailDto> problem(HttpStatus status, String type, String title, String detail, String code, HttpServletRequest req) {
        return ResponseEntity.status(status)
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new ProblemDetailDto(
                        type,
                        title,
                        status.value(),
                        detail,
                        req.getRequestURI(),
                        code,
                        UUID.randomUUID().toString(),
                        List.of()
                ));
    }

    private ResponseEntity<ProblemDetailDto> sessionRequiredResponse(HttpServletRequest req) {
        return problem(HttpStatus.UNAUTHORIZED, "/problems/session-required", "Sesión requerida", "No existe sesión activa. Inicia sesión para continuar.", "SESSION_REQUIRED", req);
    }

    private ResponseEntity<ProblemDetailDto> validationFailedResponse(HttpServletRequest req, String detail) {
        return problem(HttpStatus.BAD_REQUEST, "/problems/validation-failed", "Error de validación", detail, "VALIDATION_FAILED", req);
    }
}
