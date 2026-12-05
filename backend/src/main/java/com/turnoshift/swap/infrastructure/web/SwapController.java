package com.turnoshift.swap.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.organization.application.SiteSecurityService;
import com.turnoshift.organization.domain.SecondarySitePlanningLockedException;
import com.turnoshift.organization.domain.SiteAccessDeniedException;
import com.turnoshift.organization.domain.SiteNotFoundException;
import com.turnoshift.organization.domain.SiteResourceMismatchException;
import com.turnoshift.schedule.domain.ports.PublicationBlockedByErrorsException;
import com.turnoshift.schedule.domain.ports.UnacknowledgedWarningsException;
import com.turnoshift.schedule.domain.ports.ValidationFingerprintMismatchException;
import com.turnoshift.schedule.infrastructure.web.dto.ValidationBlockingErrorResponse;
import com.turnoshift.schedule.infrastructure.web.dto.ValidationWarningResponse;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import com.turnoshift.security.idempotency.BusinessIdempotencyResult;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
import com.turnoshift.swap.application.AcceptSwapRequestUseCase;
import com.turnoshift.swap.application.ApproveSwapCommand;
import com.turnoshift.swap.application.ApproveSwapRequestUseCase;
import com.turnoshift.swap.application.CancelSwapRequestUseCase;
import com.turnoshift.swap.application.CreateSwapRequestUseCase;
import com.turnoshift.swap.application.GetAdminSwapsUseCase;
import com.turnoshift.swap.application.GetMySwapsUseCase;
import com.turnoshift.swap.application.GetSwapCandidatesUseCase;
import com.turnoshift.swap.application.GetSwapDetailUseCase;
import com.turnoshift.swap.application.PreviewSwapApprovalUseCase;
import com.turnoshift.swap.application.RejectSwapRequestUseCase;
import com.turnoshift.swap.application.SwapApprovalPreviewResult;
import com.turnoshift.swap.application.SwapApprovalResult;
import com.turnoshift.swap.application.SwapDetailView;
import com.turnoshift.swap.domain.InvalidSwapActionException;
import com.turnoshift.swap.domain.SwapAssignmentReservedException;
import com.turnoshift.swap.domain.SwapCandidateRecord;
import com.turnoshift.swap.domain.SwapConflictException;
import com.turnoshift.swap.domain.SwapExpiredException;
import com.turnoshift.swap.domain.SwapInvalidatedException;
import com.turnoshift.swap.domain.SwapNotFoundException;
import com.turnoshift.swap.domain.SwapParticipantIneligibleException;
import com.turnoshift.swap.domain.SwapRequest;
import com.turnoshift.swap.domain.SwapSelfApprovalException;
import com.turnoshift.swap.domain.SwapStatus;
import com.turnoshift.swap.infrastructure.idempotency.SwapIdempotentCommand;
import com.turnoshift.swap.infrastructure.web.dto.ApproveSwapRequest;
import com.turnoshift.swap.infrastructure.web.dto.CreateSwapRequest;
import com.turnoshift.swap.infrastructure.web.dto.PreviewSwapApprovalRequest;
import com.turnoshift.swap.infrastructure.web.dto.SwapApprovalPreviewResponse;
import com.turnoshift.swap.infrastructure.web.dto.SwapApprovalResponse;
import com.turnoshift.swap.infrastructure.web.dto.SwapCandidateResponse;
import com.turnoshift.swap.infrastructure.web.dto.SwapDetailResponse;
import com.turnoshift.swap.infrastructure.web.dto.SwapResponse;
import com.turnoshift.swap.infrastructure.web.dto.SwapTransitionRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@RestController
public class SwapController {

    private final GetSwapCandidatesUseCase getSwapCandidatesUseCase;
    private final CreateSwapRequestUseCase createSwapRequestUseCase;
    private final AcceptSwapRequestUseCase acceptSwapRequestUseCase;
    private final RejectSwapRequestUseCase rejectSwapRequestUseCase;
    private final CancelSwapRequestUseCase cancelSwapRequestUseCase;
    private final PreviewSwapApprovalUseCase previewSwapApprovalUseCase;
    private final ApproveSwapRequestUseCase approveSwapRequestUseCase;
    private final GetMySwapsUseCase getMySwapsUseCase;
    private final GetAdminSwapsUseCase getAdminSwapsUseCase;
    private final GetSwapDetailUseCase getSwapDetailUseCase;
    private final BusinessIdempotentOperationExecutor idempotentExecutor;
    private final ObjectMapper objectMapper;
    private final SiteSecurityService siteSecurityService;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public SwapController(
            GetSwapCandidatesUseCase getSwapCandidatesUseCase,
            CreateSwapRequestUseCase createSwapRequestUseCase,
            AcceptSwapRequestUseCase acceptSwapRequestUseCase,
            RejectSwapRequestUseCase rejectSwapRequestUseCase,
            CancelSwapRequestUseCase cancelSwapRequestUseCase,
            PreviewSwapApprovalUseCase previewSwapApprovalUseCase,
            ApproveSwapRequestUseCase approveSwapRequestUseCase,
            GetMySwapsUseCase getMySwapsUseCase,
            GetAdminSwapsUseCase getAdminSwapsUseCase,
            GetSwapDetailUseCase getSwapDetailUseCase,
            BusinessIdempotentOperationExecutor idempotentExecutor,
            ObjectMapper objectMapper,
            SiteSecurityService siteSecurityService
    ) {
        this.getSwapCandidatesUseCase = Objects.requireNonNull(getSwapCandidatesUseCase);
        this.createSwapRequestUseCase = Objects.requireNonNull(createSwapRequestUseCase);
        this.acceptSwapRequestUseCase = Objects.requireNonNull(acceptSwapRequestUseCase);
        this.rejectSwapRequestUseCase = Objects.requireNonNull(rejectSwapRequestUseCase);
        this.cancelSwapRequestUseCase = Objects.requireNonNull(cancelSwapRequestUseCase);
        this.previewSwapApprovalUseCase = Objects.requireNonNull(previewSwapApprovalUseCase);
        this.approveSwapRequestUseCase = Objects.requireNonNull(approveSwapRequestUseCase);
        this.getMySwapsUseCase = Objects.requireNonNull(getMySwapsUseCase);
        this.getAdminSwapsUseCase = Objects.requireNonNull(getAdminSwapsUseCase);
        this.getSwapDetailUseCase = Objects.requireNonNull(getSwapDetailUseCase);
        this.idempotentExecutor = Objects.requireNonNull(idempotentExecutor);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.siteSecurityService = Objects.requireNonNull(siteSecurityService);
    }

    private Optional<AuthenticatedIdentity> getAuthenticatedIdentity() {
        Authentication auth = securityContextHolderStrategy.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedIdentity identity) {
            return Optional.of(identity);
        }
        return Optional.empty();
    }

    private static UUID parseUuid(String val, String fieldName) {
        try {
            return UUID.fromString(val.trim());
        } catch (Exception e) {
            throw new IllegalArgumentException("El campo '" + fieldName + "' debe ser un UUID válido");
        }
    }

    private static ResponseEntity<?> buildProblem(HttpStatus status, String type, String title, String detail, String code, String instance) {
        ProblemDetailDto body = new ProblemDetailDto(
                type.startsWith("http") ? type : ("https://turnoshift.com" + type),
                title,
                status.value(),
                detail,
                instance,
                code,
                UUID.randomUUID().toString(),
                List.of()
        );
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(body);
    }

    private void checkSwapSiteAccess(UUID organizationId, UUID swapId, UUID userId, String role) {
        if ("SUPERVISOR".equalsIgnoreCase(role)) {
            UUID siteId = siteSecurityService.findSiteIdBySwapId(organizationId, swapId);
            if (siteId != null) {
                siteSecurityService.authorizeSiteAccess(organizationId, siteId, userId, role);
            }
        }
    }

    @ExceptionHandler(SiteAccessDeniedException.class)
    public ResponseEntity<?> handleSiteAccessDenied(SiteAccessDeniedException e, HttpServletRequest request) {
        return buildProblem(HttpStatus.FORBIDDEN, "/problems/site-access-denied", "Acceso a sede denegado", e.getMessage(), "SITE_ACCESS_DENIED", request.getRequestURI());
    }

    @ExceptionHandler(SecondarySitePlanningLockedException.class)
    public ResponseEntity<?> handleSecondarySiteLocked(SecondarySitePlanningLockedException e, HttpServletRequest request) {
        return buildProblem(HttpStatus.CONFLICT, "/problems/secondary-site-planning-locked", "Planificación en sede secundaria bloqueada", e.getMessage(), "SECONDARY_SITE_PLANNING_LOCKED", request.getRequestURI());
    }

    @ExceptionHandler(SiteResourceMismatchException.class)
    public ResponseEntity<?> handleSiteResourceMismatch(SiteResourceMismatchException e, HttpServletRequest request) {
        return buildProblem(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/site-resource-mismatch", "Discordancia de sede en el recurso", e.getMessage(), "SITE_RESOURCE_MISMATCH", request.getRequestURI());
    }

    @ExceptionHandler(SiteNotFoundException.class)
    public ResponseEntity<?> handleSiteNotFound(SiteNotFoundException e, HttpServletRequest request) {
        return buildProblem(HttpStatus.NOT_FOUND, "/problems/site-not-found", "Sede no encontrada", e.getMessage(), "SITE_NOT_FOUND", request.getRequestURI());
    }

    private <T> ResponseEntity<?> renderIdempotencyResult(
            BusinessIdempotencyResult<T> result,
            int successStatus,
            String locationUri,
            HttpServletRequest httpRequest
    ) {
        if (result instanceof BusinessIdempotencyResult.Proceed(var resp)) {
            var builder = ResponseEntity.status(successStatus)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .contentType(MediaType.APPLICATION_JSON);
            if (locationUri != null) {
                builder.location(URI.create(locationUri));
            }
            return builder.body(resp);
        } else if (result instanceof BusinessIdempotencyResult.Replay(var resp)) {
            var builder = ResponseEntity.status(successStatus)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .header("Idempotency-Replayed", "true")
                    .contentType(MediaType.APPLICATION_JSON);
            if (locationUri != null) {
                builder.location(URI.create(locationUri));
            }
            return builder.body(resp);
        } else if (result instanceof BusinessIdempotencyResult.KeyReused) {
            return buildProblem(
                    HttpStatus.CONFLICT,
                    "/problems/idempotency-key-reused",
                    "Clave de idempotencia reutilizada",
                    "La clave de idempotencia ya fue utilizada con una petición diferente.",
                    "IDEMPOTENCY_KEY_REUSED",
                    httpRequest.getRequestURI()
            );
        } else if (result instanceof BusinessIdempotencyResult.Expired) {
            return buildProblem(
                    HttpStatus.CONFLICT,
                    "/problems/idempotency-key-expired",
                    "Clave de idempotencia expirada",
                    "La clave de idempotencia ha expirado.",
                    "IDEMPOTENCY_KEY_EXPIRED",
                    httpRequest.getRequestURI()
            );
        }
        throw new IllegalStateException("Resultado no soportado: " + result);
    }

    // ── 1. GET /api/v1/me/swap-candidates ────────────────────────────────────
    @GetMapping("/api/v1/me/swap-candidates")
    public ResponseEntity<?> getSwapCandidates(
            @RequestParam("sourceAssignmentId") String sourceAssignmentIdStr,
            @RequestParam(value = "from", required = false) String fromStr,
            @RequestParam(value = "toExclusive", required = false) String toExclusiveStr,
            HttpServletRequest request
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.", "SESSION_REQUIRED", request.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();
        if (identity.employeeId() == null) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/employee-link-required",
                    "Vínculo de colaborador requerido", "El usuario autenticado debe estar vinculado a un colaborador",
                    "EMPLOYEE_LINK_REQUIRED", request.getRequestURI());
        }

        UUID sourceAssignmentId;
        try {
            sourceAssignmentId = parseUuid(sourceAssignmentIdStr, "sourceAssignmentId");
        } catch (IllegalArgumentException e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-id",
                    "Identificador inválido", e.getMessage(), "INVALID_IDENTIFIER", request.getRequestURI());
        }

        Instant from = fromStr != null ? Instant.parse(fromStr) : null;
        Instant toExclusive = toExclusiveStr != null ? Instant.parse(toExclusiveStr) : null;

        UUID siteId = siteSecurityService.findSiteIdByPublishedAssignmentId(identity.organizationId(), sourceAssignmentId);
        if (siteId != null) {
            siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), siteId, identity.userId(), identity.role());
        }

        try {
            List<SwapCandidateRecord> records = getSwapCandidatesUseCase.execute(
                    identity.organizationId(), identity.employeeId(), sourceAssignmentId, from, toExclusive
            );
            List<SwapCandidateResponse> dtos = records.stream()
                    .map(r -> new SwapCandidateResponse(
                            r.assignmentId(), r.revisionId(), r.scheduleId(), r.publicationId(),
                            r.employeeId(), r.employeeName(), r.positionId(), r.positionName(),
                            r.startsAt(), r.endsAt()
                    ))
                    .toList();
            return ResponseEntity.ok(dtos);
        } catch (InvalidSwapActionException e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-swap-action",
                    "Acción de intercambio inválida", e.getMessage(), "INVALID_SWAP_ACTION", request.getRequestURI());
        }
    }

    // ── 2. POST /api/v1/swaps ────────────────────────────────────────────────
    @PostMapping("/api/v1/swaps")
    public ResponseEntity<?> createSwap(
            @RequestHeader("Idempotency-Key") String idempotencyKeyStr,
            @RequestBody CreateSwapRequest body,
            HttpServletRequest request
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.", "SESSION_REQUIRED", request.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();
        if (identity.employeeId() == null) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/employee-link-required",
                    "Vínculo de colaborador requerido", "El usuario autenticado debe estar vinculado a un colaborador",
                    "EMPLOYEE_LINK_REQUIRED", request.getRequestURI());
        }

        UUID idempotencyKey;
        try {
            idempotencyKey = parseUuid(idempotencyKeyStr, "Idempotency-Key");
        } catch (IllegalArgumentException e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-idempotency-key",
                    "Clave de idempotencia inválida", e.getMessage(), "INVALID_IDEMPOTENCY_KEY", request.getRequestURI());
        }

        if (body.sourceAssignmentId() == null || body.targetAssignmentId() == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/missing-fields",
                    "Campos requeridos", "sourceAssignmentId y targetAssignmentId son obligatorios",
                    "MISSING_REQUIRED_FIELDS", request.getRequestURI());
        }

        UUID sourceSiteId = siteSecurityService.findSiteIdByPublishedAssignmentId(identity.organizationId(), body.sourceAssignmentId());
        UUID targetSiteId = siteSecurityService.findSiteIdByPublishedAssignmentId(identity.organizationId(), body.targetAssignmentId());
        if (sourceSiteId != null && targetSiteId != null) {
            siteSecurityService.validateResourceSiteMatch(sourceSiteId, targetSiteId);
            siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), sourceSiteId, identity.userId(), identity.role());
        }

        String canonicalPayload = SwapIdempotentCommand.buildCreateSwapCanonicalPayload(
                body.sourceAssignmentId(), body.sourceRevisionId(), body.targetAssignmentId(), body.targetRevisionId()
        );

        SwapIdempotentCommand<SwapResponse> cmd = new SwapIdempotentCommand<>(
                identity.organizationId(), identity.userId(), idempotencyKey,
                "POST", "/api/v1/swaps", canonicalPayload, HttpStatus.CREATED.value(),
                SwapResponse.class, objectMapper
        );

        try {
            BusinessIdempotencyResult<SwapResponse> result = idempotentExecutor.execute(cmd, () -> {
                SwapRequest swap = createSwapRequestUseCase.execute(
                        identity.organizationId(), identity.userId(), identity.employeeId(),
                        body.sourceAssignmentId(), body.sourceRevisionId(),
                        body.targetAssignmentId(), body.targetRevisionId(), idempotencyKey
                );
                return new SwapResponse(
                        swap.id(), swap.status(), swap.lockVersion(), swap.expiresAt(),
                        false, swap.computeAvailableActions(identity.userId(), identity.role())
                );
            });

            String locationUri = result instanceof BusinessIdempotencyResult.Proceed(var resp)
                    ? "/api/v1/swaps/" + resp.id()
                    : (result instanceof BusinessIdempotencyResult.Replay(var resp) ? "/api/v1/swaps/" + resp.id() : null);

            return renderIdempotencyResult(result, HttpStatus.CREATED.value(), locationUri, request);

        } catch (SwapAssignmentReservedException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/swap-assignment-reserved",
                    "Turno reservado", e.getMessage(), "SWAP_ASSIGNMENT_RESERVED", request.getRequestURI());
        } catch (SwapConflictException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/swap-conflict",
                    "Conflicto de intercambio", e.getMessage(), "SWAP_CONFLICT", request.getRequestURI());
        } catch (SwapParticipantIneligibleException e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/swap-participant-ineligible",
                    "Participante no elegible", e.getMessage(), "SWAP_PARTICIPANT_INELIGIBLE", request.getRequestURI());
        } catch (InvalidSwapActionException e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-swap-action",
                    "Acción de intercambio inválida", e.getMessage(), "INVALID_SWAP_ACTION", request.getRequestURI());
        }
    }

    public record PagedMySwapsResponse(
            List<SwapDetailResponse> items,
            int page,
            int size,
            long totalItems,
            int totalPages,
            java.util.Map<String, Long> counts,
            List<UUID> activeSourceAssignmentIds
    ) {}

    // ── 3. GET /api/v1/me/swaps ──────────────────────────────────────────────
    @GetMapping("/api/v1/me/swaps")
    public ResponseEntity<?> getMySwaps(
            @RequestParam(value = "filter", required = false) String filterParam,
            @RequestParam(value = "status", required = false) String statusStr,
            @RequestParam(value = "direction", required = false) String directionParam,
            @RequestParam(value = "q", required = false) String searchQuery,
            @RequestParam(value = "page", required = false) Integer pageParam,
            @RequestParam(value = "size", required = false) Integer sizeParam,
            HttpServletRequest request
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.", "SESSION_REQUIRED", request.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        SwapStatus statusFilter = null;
        if (statusStr != null && !statusStr.isBlank()) {
            try {
                statusFilter = SwapStatus.valueOf(statusStr.trim());
            } catch (IllegalArgumentException e) {
                return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-status",
                        "Estado de intercambio inválido", "El estado especificado no existe", "INVALID_STATUS", request.getRequestURI());
            }
        }

        boolean isPagedRequest = pageParam != null
                || sizeParam != null
                || (filterParam != null && !filterParam.isBlank())
                || statusFilter != null
                || (directionParam != null && !directionParam.isBlank())
                || (searchQuery != null && !searchQuery.isBlank());

        if (isPagedRequest) {
            int page = pageParam != null ? Math.max(0, pageParam) : 0;
            int size = sizeParam != null ? Math.min(50, Math.max(1, sizeParam)) : 6;
            GetMySwapsUseCase.PagedMySwapsResult paged = getMySwapsUseCase.executePaged(
                    identity.organizationId(),
                    identity.userId(),
                    identity.role(),
                    filterParam,
                    statusFilter,
                    directionParam,
                    searchQuery,
                    page,
                    size
            );
            List<SwapDetailResponse> items = paged.items().stream().map(this::toDetailResponse).toList();
            return ResponseEntity.ok(new PagedMySwapsResponse(
                    items,
                    paged.page(),
                    paged.size(),
                    paged.totalItems(),
                    paged.totalPages(),
                    paged.counts(),
                    paged.activeSourceAssignmentIds()
            ));
        }

        List<SwapDetailView> views = getMySwapsUseCase.execute(identity.organizationId(), identity.userId(), identity.role());
        List<SwapDetailResponse> responses = views.stream().map(this::toDetailResponse).toList();
        return ResponseEntity.ok(responses);
    }

    public record PagedSwapsResponse(
            List<SwapDetailResponse> items,
            int page,
            int size,
            long totalItems,
            int totalPages,
            java.util.Map<String, Long> counts
    ) {}

    // ── 4. GET /api/v1/swaps ────────────────────────────────────────────────
    @GetMapping("/api/v1/swaps")
    public ResponseEntity<?> getAdminSwaps(
            @RequestParam(value = "status", required = false) String statusStr,
            @RequestParam(value = "page", required = false) Integer pageParam,
            @RequestParam(value = "size", required = false) Integer sizeParam,
            HttpServletRequest request
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.", "SESSION_REQUIRED", request.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();
        if (!"ADMINISTRADOR".equalsIgnoreCase(identity.role()) && !"SUPERVISOR".equalsIgnoreCase(identity.role())) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo supervisores o administradores pueden gestionar intercambios",
                    "ACCESS_DENIED", request.getRequestURI());
        }

        SwapStatus statusFilter = null;
        if (statusStr != null && !statusStr.isBlank()) {
            try {
                statusFilter = SwapStatus.valueOf(statusStr.trim());
            } catch (IllegalArgumentException e) {
                return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-status",
                        "Estado de intercambio inválido", "El estado especificado no existe", "INVALID_STATUS", request.getRequestURI());
            }
        }

        if (pageParam != null || sizeParam != null) {
            int page = pageParam != null ? Math.max(0, pageParam) : 0;
            int size = sizeParam != null ? Math.min(50, Math.max(1, sizeParam)) : 12;
            java.util.Set<UUID> authorizedSiteIds = null;
            if ("SUPERVISOR".equalsIgnoreCase(identity.role())) {
                List<com.turnoshift.organization.domain.AccessibleSiteDto> accessibleSites =
                        siteSecurityService.listAccessibleSites(identity.organizationId(), identity.userId(), identity.role());
                authorizedSiteIds = accessibleSites.stream()
                        .map(com.turnoshift.organization.domain.AccessibleSiteDto::id)
                        .collect(java.util.stream.Collectors.toSet());
            }
            GetAdminSwapsUseCase.PagedSwapResult paged = getAdminSwapsUseCase.executePaged(
                    identity.organizationId(), identity.userId(), identity.role(), authorizedSiteIds, statusFilter, page, size
            );
            List<SwapDetailResponse> items = paged.items().stream().map(this::toDetailResponse).toList();
            return ResponseEntity.ok(new PagedSwapsResponse(
                    items, paged.page(), paged.size(), paged.totalItems(), paged.totalPages(), paged.counts()
            ));
        }

        List<SwapDetailView> views = getAdminSwapsUseCase.execute(identity.organizationId(), identity.userId(), identity.role(), statusFilter);
        if ("SUPERVISOR".equalsIgnoreCase(identity.role())) {
            List<com.turnoshift.organization.domain.AccessibleSiteDto> accessibleSites = siteSecurityService.listAccessibleSites(identity.organizationId(), identity.userId(), identity.role());
            java.util.Set<UUID> accessibleSiteIds = accessibleSites.stream().map(com.turnoshift.organization.domain.AccessibleSiteDto::id).collect(java.util.stream.Collectors.toSet());
            views = views.stream()
                    .filter(v -> {
                        UUID siteId = v.sourceShift() != null ? siteSecurityService.findSiteIdByPublishedAssignmentId(identity.organizationId(), v.sourceShift().assignmentId()) : null;
                        return siteId != null && accessibleSiteIds.contains(siteId);
                    })
                    .toList();
        }
        List<SwapDetailResponse> responses = views.stream().map(this::toDetailResponse).toList();
        return ResponseEntity.ok(responses);
    }

    // ── 5. GET /api/v1/swaps/{id} ───────────────────────────────────────────
    @GetMapping("/api/v1/swaps/{id}")
    public ResponseEntity<?> getSwapById(
            @PathVariable("id") String swapIdStr,
            HttpServletRequest request
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.", "SESSION_REQUIRED", request.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        UUID swapId;
        try {
            swapId = parseUuid(swapIdStr, "id");
        } catch (IllegalArgumentException e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-id",
                    "Identificador inválido", e.getMessage(), "INVALID_IDENTIFIER", request.getRequestURI());
        }

        checkSwapSiteAccess(identity.organizationId(), swapId, identity.userId(), identity.role());

        try {
            SwapDetailView view = getSwapDetailUseCase.execute(identity.organizationId(), identity.userId(), identity.role(), swapId);
            return ResponseEntity.ok(toDetailResponse(view));
        } catch (SwapNotFoundException e) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/swap-not-found",
                    "Solicitud no encontrada", e.getMessage(), "SWAP_NOT_FOUND", request.getRequestURI());
        } catch (InvalidSwapActionException e) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", e.getMessage(), "ACCESS_DENIED", request.getRequestURI());
        }
    }

    // ── 6. POST /api/v1/swaps/{id}/accept ───────────────────────────────────
    @PostMapping("/api/v1/swaps/{id}/accept")
    public ResponseEntity<?> acceptSwap(
            @PathVariable("id") String swapIdStr,
            @RequestHeader("Idempotency-Key") String idempotencyKeyStr,
            @RequestBody SwapTransitionRequest body,
            HttpServletRequest request
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.", "SESSION_REQUIRED", request.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        UUID swapId = parseUuid(swapIdStr, "id");
        checkSwapSiteAccess(identity.organizationId(), swapId, identity.userId(), identity.role());
        UUID idempotencyKey = parseUuid(idempotencyKeyStr, "Idempotency-Key");

        if (body.expectedVersion() == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/missing-expected-version",
                    "Versión requerida", "El campo expectedVersion es obligatorio", "MISSING_EXPECTED_VERSION", request.getRequestURI());
        }

        String canonicalPayload = SwapIdempotentCommand.buildTransitionCanonicalPayload(body.expectedVersion(), body.reason());
        SwapIdempotentCommand<SwapResponse> cmd = new SwapIdempotentCommand<>(
                identity.organizationId(), identity.userId(), idempotencyKey,
                "POST", "/api/v1/swaps/" + swapId + "/accept", canonicalPayload,
                HttpStatus.OK.value(), SwapResponse.class, objectMapper
        );

        try {
            BusinessIdempotencyResult<SwapResponse> result = idempotentExecutor.execute(cmd, () -> {
                SwapRequest swap = acceptSwapRequestUseCase.execute(
                        identity.organizationId(), identity.userId(), swapId, body.expectedVersion(), idempotencyKey
                );
                return new SwapResponse(
                        swap.id(), swap.status(), swap.lockVersion(), swap.expiresAt(),
                        false, swap.computeAvailableActions(identity.userId(), identity.role())
                );
            });
            return renderIdempotencyResult(result, HttpStatus.OK.value(), null, request);

        } catch (SwapNotFoundException e) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/swap-not-found",
                    "Solicitud no encontrada", e.getMessage(), "SWAP_NOT_FOUND", request.getRequestURI());
        } catch (SwapConflictException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/swap-conflict",
                    "Conflicto de intercambio", e.getMessage(), "SWAP_CONFLICT", request.getRequestURI());
        } catch (SwapExpiredException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/swap-expired",
                    "Solicitud vencida", e.getMessage(), "SWAP_EXPIRED", request.getRequestURI());
        } catch (SwapInvalidatedException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/swap-invalidated",
                    "Solicitud invalidada", e.getMessage(), "SWAP_INVALIDATED", request.getRequestURI());
        } catch (InvalidSwapActionException e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-swap-action",
                    "Acción de intercambio inválida", e.getMessage(), "INVALID_SWAP_ACTION", request.getRequestURI());
        }
    }

    // ── 7. POST /api/v1/swaps/{id}/reject ───────────────────────────────────
    @PostMapping("/api/v1/swaps/{id}/reject")
    public ResponseEntity<?> rejectSwap(
            @PathVariable("id") String swapIdStr,
            @RequestHeader("Idempotency-Key") String idempotencyKeyStr,
            @RequestBody SwapTransitionRequest body,
            HttpServletRequest request
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.", "SESSION_REQUIRED", request.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        UUID swapId = parseUuid(swapIdStr, "id");
        checkSwapSiteAccess(identity.organizationId(), swapId, identity.userId(), identity.role());
        UUID idempotencyKey = parseUuid(idempotencyKeyStr, "Idempotency-Key");

        if (body.expectedVersion() == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/missing-expected-version",
                    "Versión requerida", "El campo expectedVersion es obligatorio", "MISSING_EXPECTED_VERSION", request.getRequestURI());
        }

        String canonicalPayload = SwapIdempotentCommand.buildTransitionCanonicalPayload(body.expectedVersion(), body.reason());
        SwapIdempotentCommand<SwapResponse> cmd = new SwapIdempotentCommand<>(
                identity.organizationId(), identity.userId(), idempotencyKey,
                "POST", "/api/v1/swaps/" + swapId + "/reject", canonicalPayload,
                HttpStatus.OK.value(), SwapResponse.class, objectMapper
        );

        try {
            BusinessIdempotencyResult<SwapResponse> result = idempotentExecutor.execute(cmd, () -> {
                SwapRequest swap = rejectSwapRequestUseCase.execute(
                        identity.organizationId(), identity.userId(), identity.role(),
                        swapId, body.expectedVersion(), body.reason(), idempotencyKey
                );
                return new SwapResponse(
                        swap.id(), swap.status(), swap.lockVersion(), swap.expiresAt(),
                        false, swap.computeAvailableActions(identity.userId(), identity.role())
                );
            });
            return renderIdempotencyResult(result, HttpStatus.OK.value(), null, request);

        } catch (SwapNotFoundException e) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/swap-not-found",
                    "Solicitud no encontrada", e.getMessage(), "SWAP_NOT_FOUND", request.getRequestURI());
        } catch (SwapSelfApprovalException e) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/swap-self-approval",
                    "Revisión independiente requerida", e.getMessage(), "SWAP_SELF_APPROVAL", request.getRequestURI());
        } catch (SwapConflictException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/swap-conflict",
                    "Conflicto de intercambio", e.getMessage(), "SWAP_CONFLICT", request.getRequestURI());
        } catch (InvalidSwapActionException e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-swap-action",
                    "Acción de intercambio inválida", e.getMessage(), "INVALID_SWAP_ACTION", request.getRequestURI());
        }
    }

    // ── 8. POST /api/v1/swaps/{id}/cancel ───────────────────────────────────
    @PostMapping("/api/v1/swaps/{id}/cancel")
    public ResponseEntity<?> cancelSwap(
            @PathVariable("id") String swapIdStr,
            @RequestHeader("Idempotency-Key") String idempotencyKeyStr,
            @RequestBody SwapTransitionRequest body,
            HttpServletRequest request
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.", "SESSION_REQUIRED", request.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        UUID swapId = parseUuid(swapIdStr, "id");
        checkSwapSiteAccess(identity.organizationId(), swapId, identity.userId(), identity.role());
        UUID idempotencyKey = parseUuid(idempotencyKeyStr, "Idempotency-Key");

        if (body.expectedVersion() == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/missing-expected-version",
                    "Versión requerida", "El campo expectedVersion es obligatorio", "MISSING_EXPECTED_VERSION", request.getRequestURI());
        }

        String canonicalPayload = SwapIdempotentCommand.buildTransitionCanonicalPayload(body.expectedVersion(), body.reason());
        SwapIdempotentCommand<SwapResponse> cmd = new SwapIdempotentCommand<>(
                identity.organizationId(), identity.userId(), idempotencyKey,
                "POST", "/api/v1/swaps/" + swapId + "/cancel", canonicalPayload,
                HttpStatus.OK.value(), SwapResponse.class, objectMapper
        );

        try {
            BusinessIdempotencyResult<SwapResponse> result = idempotentExecutor.execute(cmd, () -> {
                SwapRequest swap = cancelSwapRequestUseCase.execute(
                        identity.organizationId(), identity.userId(), swapId, body.expectedVersion(), body.reason(), idempotencyKey
                );
                return new SwapResponse(
                        swap.id(), swap.status(), swap.lockVersion(), swap.expiresAt(),
                        false, swap.computeAvailableActions(identity.userId(), identity.role())
                );
            });
            return renderIdempotencyResult(result, HttpStatus.OK.value(), null, request);

        } catch (SwapNotFoundException e) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/swap-not-found",
                    "Solicitud no encontrada", e.getMessage(), "SWAP_NOT_FOUND", request.getRequestURI());
        } catch (SwapConflictException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/swap-conflict",
                    "Conflicto de intercambio", e.getMessage(), "SWAP_CONFLICT", request.getRequestURI());
        } catch (InvalidSwapActionException e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-swap-action",
                    "Acción de intercambio inválida", e.getMessage(), "INVALID_SWAP_ACTION", request.getRequestURI());
        }
    }

    // ── 9. POST /api/v1/swaps/{id}/approval-preview ──────────────────────────
    @PostMapping("/api/v1/swaps/{id}/approval-preview")
    public ResponseEntity<?> previewSwapApproval(
            @PathVariable("id") String swapIdStr,
            @RequestBody PreviewSwapApprovalRequest body,
            HttpServletRequest request
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.", "SESSION_REQUIRED", request.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();
        if (!"ADMINISTRADOR".equalsIgnoreCase(identity.role()) && !"SUPERVISOR".equalsIgnoreCase(identity.role())) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo supervisores o administradores pueden revisar la aprobación de intercambios",
                    "ACCESS_DENIED", request.getRequestURI());
        }

        UUID swapId = parseUuid(swapIdStr, "id");
        checkSwapSiteAccess(identity.organizationId(), swapId, identity.userId(), identity.role());

        if (body.expectedVersion() == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/missing-expected-version",
                    "Versión requerida", "El campo expectedVersion es obligatorio", "MISSING_EXPECTED_VERSION", request.getRequestURI());
        }

        try {
            SwapApprovalPreviewResult preview = previewSwapApprovalUseCase.execute(
                    identity.organizationId(), identity.userId(), identity.role(), swapId, body.expectedVersion()
            );

            List<ValidationBlockingErrorResponse> blockerDtos = preview.blockers().stream()
                    .map(ValidationBlockingErrorResponse::from)
                    .toList();

            List<ValidationWarningResponse> warningDtos = preview.warnings().stream()
                    .map(ValidationWarningResponse::from)
                    .toList();

            SwapApprovalPreviewResponse response = new SwapApprovalPreviewResponse(
                    preview.swapId(), preview.version(), preview.policyVersionId(), preview.canProceed(),
                    blockerDtos, warningDtos, preview.validationFingerprint(),
                    new SwapApprovalPreviewResponse.SwapApprovalRequirementsResponse(preview.reasonRequired())
            );

            return ResponseEntity.ok(response);

        } catch (SwapNotFoundException e) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/swap-not-found",
                    "Solicitud no encontrada", e.getMessage(), "SWAP_NOT_FOUND", request.getRequestURI());
        } catch (SwapSelfApprovalException e) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/swap-self-approval",
                    "Revisión independiente requerida", e.getMessage(), "SWAP_SELF_APPROVAL", request.getRequestURI());
        } catch (SwapConflictException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/swap-conflict",
                    "Conflicto de intercambio", e.getMessage(), "SWAP_CONFLICT", request.getRequestURI());
        } catch (SwapExpiredException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/swap-expired",
                    "Solicitud vencida", e.getMessage(), "SWAP_EXPIRED", request.getRequestURI());
        } catch (SwapInvalidatedException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/swap-invalidated",
                    "Solicitud invalidada", e.getMessage(), "SWAP_INVALIDATED", request.getRequestURI());
        } catch (InvalidSwapActionException e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-swap-action",
                    "Acción de intercambio inválida", e.getMessage(), "INVALID_SWAP_ACTION", request.getRequestURI());
        }
    }

    // ── 10. POST /api/v1/swaps/{id}/approve ─────────────────────────────────
    @PostMapping("/api/v1/swaps/{id}/approve")
    public ResponseEntity<?> approveSwap(
            @PathVariable("id") String swapIdStr,
            @RequestHeader("Idempotency-Key") String idempotencyKeyStr,
            @RequestBody ApproveSwapRequest body,
            HttpServletRequest request
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.", "SESSION_REQUIRED", request.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();
        if (!"ADMINISTRADOR".equalsIgnoreCase(identity.role()) && !"SUPERVISOR".equalsIgnoreCase(identity.role())) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo supervisores o administradores pueden aprobar intercambios",
                    "ACCESS_DENIED", request.getRequestURI());
        }

        UUID swapId = parseUuid(swapIdStr, "id");
        checkSwapSiteAccess(identity.organizationId(), swapId, identity.userId(), identity.role());
        UUID idempotencyKey = parseUuid(idempotencyKeyStr, "Idempotency-Key");

        if (body.expectedVersion() == null || body.validationFingerprint() == null || body.validationFingerprint().isBlank()) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/missing-fields",
                    "Campos requeridos", "expectedVersion y validationFingerprint son obligatorios",
                    "MISSING_REQUIRED_FIELDS", request.getRequestURI());
        }

        String canonicalPayload = SwapIdempotentCommand.buildApproveCanonicalPayload(
                body.expectedVersion(), body.validationFingerprint(), body.reason(), body.acknowledgedWarningFingerprints()
        );

        SwapIdempotentCommand<SwapApprovalResponse> cmd = new SwapIdempotentCommand<>(
                identity.organizationId(), identity.userId(), idempotencyKey,
                "POST", "/api/v1/swaps/" + swapId + "/approve", canonicalPayload,
                HttpStatus.OK.value(), SwapApprovalResponse.class, objectMapper
        );

        try {
            BusinessIdempotencyResult<SwapApprovalResponse> result = idempotentExecutor.execute(cmd, () -> {
                ApproveSwapCommand approveCmd = new ApproveSwapCommand(
                        identity.organizationId(), identity.userId(), identity.role(), swapId,
                        body.expectedVersion(), body.validationFingerprint(), body.reason(),
                        body.acknowledgedWarningFingerprints(), idempotencyKey
                );
                SwapApprovalResult approvalResult = approveSwapRequestUseCase.execute(approveCmd);

                List<SwapApprovalResponse.PublicationSummaryResponse> pubDtos = approvalResult.publications().stream()
                        .map(p -> new SwapApprovalResponse.PublicationSummaryResponse(p.id(), p.scheduleId(), p.number()))
                        .toList();

                return new SwapApprovalResponse(
                        approvalResult.id(), approvalResult.status(), approvalResult.version(),
                        approvalResult.scheduleChanged(), approvalResult.changeSetId(), pubDtos
                );
            });

            return renderIdempotencyResult(result, HttpStatus.OK.value(), null, request);

        } catch (SwapNotFoundException e) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/swap-not-found",
                    "Solicitud no encontrada", e.getMessage(), "SWAP_NOT_FOUND", request.getRequestURI());
        } catch (SwapSelfApprovalException e) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/swap-self-approval",
                    "Revisión independiente requerida", e.getMessage(), "SWAP_SELF_APPROVAL", request.getRequestURI());
        } catch (ValidationFingerprintMismatchException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/invalid-validation-fingerprint",
                    "Huella de validación inválida", e.getMessage(), "INVALID_VALIDATION_FINGERPRINT", request.getRequestURI());
        } catch (PublicationBlockedByErrorsException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/publication-blocked-by-errors",
                    "Intercambio bloqueado por errores", e.getMessage(), "PUBLICATION_BLOCKED_BY_ERRORS", request.getRequestURI());
        } catch (UnacknowledgedWarningsException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/unacknowledged-warnings",
                    "Advertencias no confirmadas", e.getMessage(), "UNACKNOWLEDGED_WARNINGS", request.getRequestURI());
        } catch (SwapConflictException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/swap-conflict",
                    "Conflicto de intercambio", e.getMessage(), "SWAP_CONFLICT", request.getRequestURI());
        } catch (SwapExpiredException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/swap-expired",
                    "Solicitud vencida", e.getMessage(), "SWAP_EXPIRED", request.getRequestURI());
        } catch (SwapInvalidatedException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/swap-invalidated",
                    "Solicitud invalidada", e.getMessage(), "SWAP_INVALIDATED", request.getRequestURI());
        } catch (InvalidSwapActionException e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-swap-action",
                    "Acción de intercambio inválida", e.getMessage(), "INVALID_SWAP_ACTION", request.getRequestURI());
        }
    }

    private SwapDetailResponse toDetailResponse(SwapDetailView v) {
        SwapDetailResponse.SwapShiftItemResponse srcDto = v.sourceShift() == null ? null : new SwapDetailResponse.SwapShiftItemResponse(
                v.sourceShift().assignmentId(), v.sourceShift().revisionId(), v.sourceShift().scheduleId(),
                v.sourceShift().employeeId(), v.sourceShift().employeeName(), v.sourceShift().positionId(),
                v.sourceShift().positionName(), v.sourceShift().startsAt(), v.sourceShift().endsAt()
        );

        SwapDetailResponse.SwapShiftItemResponse tgtDto = v.targetShift() == null ? null : new SwapDetailResponse.SwapShiftItemResponse(
                v.targetShift().assignmentId(), v.targetShift().revisionId(), v.targetShift().scheduleId(),
                v.targetShift().employeeId(), v.targetShift().employeeName(), v.targetShift().positionId(),
                v.targetShift().positionName(), v.targetShift().startsAt(), v.targetShift().endsAt()
        );

        return new SwapDetailResponse(
                v.id(), v.status(), v.version(), v.expiresAt(), v.resolvedAt(),
                v.resolutionCode(), v.resolutionNote(), v.requesterUserId(), v.requesterName(),
                v.recipientUserId(), v.recipientName(), srcDto, tgtDto, v.availableActions(), v.events()
        );
    }
}
