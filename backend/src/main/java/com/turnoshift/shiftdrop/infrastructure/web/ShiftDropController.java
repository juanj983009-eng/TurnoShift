package com.turnoshift.shiftdrop.infrastructure.web;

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
import com.turnoshift.shiftdrop.application.ApplyToShiftDropUseCase;
import com.turnoshift.shiftdrop.application.ApproveShiftDropClaimCommand;
import com.turnoshift.shiftdrop.application.ApproveShiftDropClaimUseCase;
import com.turnoshift.shiftdrop.application.CancelShiftDropClaimUseCase;
import com.turnoshift.shiftdrop.application.CreateShiftDropRequestUseCase;
import com.turnoshift.shiftdrop.application.GetCoveragePoolShiftsUseCase;
import com.turnoshift.shiftdrop.application.GetMyShiftClaimsUseCase;
import com.turnoshift.shiftdrop.application.GetMyShiftDropsUseCase;
import com.turnoshift.shiftdrop.application.GetShiftDropDetailUseCase;
import com.turnoshift.shiftdrop.application.GetSupervisorShiftDropsUseCase;
import com.turnoshift.shiftdrop.application.PreviewShiftDropApprovalUseCase;
import com.turnoshift.shiftdrop.application.RejectShiftDropClaimUseCase;
import com.turnoshift.shiftdrop.application.RejectShiftDropRequestUseCase;
import com.turnoshift.shiftdrop.application.ShiftDropApprovalPreviewResult;
import com.turnoshift.shiftdrop.application.ShiftDropApprovalResult;
import com.turnoshift.shiftdrop.application.ShiftDropDetailView;
import com.turnoshift.shiftdrop.application.WithdrawShiftDropRequestUseCase;
import com.turnoshift.shiftdrop.domain.InvalidShiftDropActionException;
import com.turnoshift.shiftdrop.domain.ShiftDropClaim;
import com.turnoshift.shiftdrop.domain.ShiftDropClaimConflictException;
import com.turnoshift.shiftdrop.domain.ShiftDropClaimNotFoundException;
import com.turnoshift.shiftdrop.domain.ShiftDropConflictException;
import com.turnoshift.shiftdrop.domain.ShiftDropEvent;
import com.turnoshift.shiftdrop.domain.ShiftDropExpiredException;
import com.turnoshift.shiftdrop.domain.ShiftDropIneligibleException;
import com.turnoshift.shiftdrop.domain.ShiftDropInvalidatedException;
import com.turnoshift.shiftdrop.domain.ShiftDropNotFoundException;
import com.turnoshift.shiftdrop.domain.ShiftDropRequest;
import com.turnoshift.shiftdrop.domain.ShiftDropReservationConflictException;
import com.turnoshift.shiftdrop.domain.ShiftDropSelfApprovalException;
import com.turnoshift.shiftdrop.domain.ShiftDropSelfClaimException;
import com.turnoshift.shiftdrop.domain.ShiftDropStatus;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropClaimRepository;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropRequestRepository;
import com.turnoshift.shiftdrop.infrastructure.idempotency.ShiftDropIdempotentCommand;
import com.turnoshift.shiftdrop.infrastructure.web.dto.ApplyShiftDropClaimRequest;
import com.turnoshift.shiftdrop.infrastructure.web.dto.ApproveShiftDropClaimRequest;
import com.turnoshift.shiftdrop.infrastructure.web.dto.CreateShiftDropRequest;
import com.turnoshift.shiftdrop.infrastructure.web.dto.PreviewShiftDropApprovalRequest;
import com.turnoshift.shiftdrop.infrastructure.web.dto.RejectShiftDropClaimRequest;
import com.turnoshift.shiftdrop.infrastructure.web.dto.RejectShiftDropRequest;
import com.turnoshift.shiftdrop.infrastructure.web.dto.ShiftDropApprovalPreviewResponse;
import com.turnoshift.shiftdrop.infrastructure.web.dto.ShiftDropApprovalResponse;
import com.turnoshift.shiftdrop.infrastructure.web.dto.ShiftDropClaimResponse;
import com.turnoshift.shiftdrop.infrastructure.web.dto.ShiftDropDetailResponse;
import com.turnoshift.shiftdrop.infrastructure.web.dto.ShiftDropEventResponse;
import com.turnoshift.shiftdrop.infrastructure.web.dto.ShiftDropResponse;
import com.turnoshift.shiftdrop.infrastructure.web.dto.WithdrawShiftDropRequest;
import com.turnoshift.team.domain.Employee;
import com.turnoshift.team.domain.EmployeeRepository;
import com.turnoshift.team.domain.Position;
import com.turnoshift.team.domain.PositionRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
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
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Controlador REST para Cesión Unilateral de Turnos y Bolsa de Cobertura (Bloque 5 / Documento 41).
 * Rutas bajo /api/v1/shift-drops.
 */
@RestController
public class ShiftDropController {

    private final CreateShiftDropRequestUseCase createShiftDropRequestUseCase;
    private final GetCoveragePoolShiftsUseCase getCoveragePoolShiftsUseCase;
    private final ApplyToShiftDropUseCase applyToShiftDropUseCase;
    private final CancelShiftDropClaimUseCase cancelShiftDropClaimUseCase;
    private final WithdrawShiftDropRequestUseCase withdrawShiftDropRequestUseCase;
    private final GetMyShiftDropsUseCase getMyShiftDropsUseCase;
    private final GetMyShiftClaimsUseCase getMyShiftClaimsUseCase;
    private final GetSupervisorShiftDropsUseCase getSupervisorShiftDropsUseCase;
    private final GetShiftDropDetailUseCase getShiftDropDetailUseCase;
    private final PreviewShiftDropApprovalUseCase previewShiftDropApprovalUseCase;
    private final ApproveShiftDropClaimUseCase approveShiftDropClaimUseCase;
    private final RejectShiftDropRequestUseCase rejectShiftDropRequestUseCase;
    private final RejectShiftDropClaimUseCase rejectShiftDropClaimUseCase;
    private final ShiftDropRequestRepository shiftDropRequestRepository;
    private final ShiftDropClaimRepository shiftDropClaimRepository;
    private final EmployeeRepository employeeRepository;
    private final PositionRepository positionRepository;
    private final BusinessIdempotentOperationExecutor idempotentExecutor;
    private final ObjectMapper objectMapper;
    private final SiteSecurityService siteSecurityService;
    private final Clock clock;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    @Autowired
    public ShiftDropController(
            CreateShiftDropRequestUseCase createShiftDropRequestUseCase,
            GetCoveragePoolShiftsUseCase getCoveragePoolShiftsUseCase,
            ApplyToShiftDropUseCase applyToShiftDropUseCase,
            CancelShiftDropClaimUseCase cancelShiftDropClaimUseCase,
            WithdrawShiftDropRequestUseCase withdrawShiftDropRequestUseCase,
            GetMyShiftDropsUseCase getMyShiftDropsUseCase,
            GetMyShiftClaimsUseCase getMyShiftClaimsUseCase,
            GetSupervisorShiftDropsUseCase getSupervisorShiftDropsUseCase,
            GetShiftDropDetailUseCase getShiftDropDetailUseCase,
            PreviewShiftDropApprovalUseCase previewShiftDropApprovalUseCase,
            ApproveShiftDropClaimUseCase approveShiftDropClaimUseCase,
            RejectShiftDropRequestUseCase rejectShiftDropRequestUseCase,
            RejectShiftDropClaimUseCase rejectShiftDropClaimUseCase,
            ShiftDropRequestRepository shiftDropRequestRepository,
            ShiftDropClaimRepository shiftDropClaimRepository,
            EmployeeRepository employeeRepository,
            PositionRepository positionRepository,
            BusinessIdempotentOperationExecutor idempotentExecutor,
            ObjectMapper objectMapper,
            SiteSecurityService siteSecurityService,
            Clock clock
    ) {
        this.createShiftDropRequestUseCase = Objects.requireNonNull(createShiftDropRequestUseCase, "createShiftDropRequestUseCase no puede ser nulo");
        this.getCoveragePoolShiftsUseCase = Objects.requireNonNull(getCoveragePoolShiftsUseCase, "getCoveragePoolShiftsUseCase no puede ser nulo");
        this.applyToShiftDropUseCase = Objects.requireNonNull(applyToShiftDropUseCase, "applyToShiftDropUseCase no puede ser nulo");
        this.cancelShiftDropClaimUseCase = Objects.requireNonNull(cancelShiftDropClaimUseCase, "cancelShiftDropClaimUseCase no puede ser nulo");
        this.withdrawShiftDropRequestUseCase = Objects.requireNonNull(withdrawShiftDropRequestUseCase, "withdrawShiftDropRequestUseCase no puede ser nulo");
        this.getMyShiftDropsUseCase = Objects.requireNonNull(getMyShiftDropsUseCase, "getMyShiftDropsUseCase no puede ser nulo");
        this.getMyShiftClaimsUseCase = Objects.requireNonNull(getMyShiftClaimsUseCase, "getMyShiftClaimsUseCase no puede ser nulo");
        this.getSupervisorShiftDropsUseCase = Objects.requireNonNull(getSupervisorShiftDropsUseCase, "getSupervisorShiftDropsUseCase no puede ser nulo");
        this.getShiftDropDetailUseCase = Objects.requireNonNull(getShiftDropDetailUseCase, "getShiftDropDetailUseCase no puede ser nulo");
        this.previewShiftDropApprovalUseCase = Objects.requireNonNull(previewShiftDropApprovalUseCase, "previewShiftDropApprovalUseCase no puede ser nulo");
        this.approveShiftDropClaimUseCase = Objects.requireNonNull(approveShiftDropClaimUseCase, "approveShiftDropClaimUseCase no puede ser nulo");
        this.rejectShiftDropRequestUseCase = Objects.requireNonNull(rejectShiftDropRequestUseCase, "rejectShiftDropRequestUseCase no puede ser nulo");
        this.rejectShiftDropClaimUseCase = Objects.requireNonNull(rejectShiftDropClaimUseCase, "rejectShiftDropClaimUseCase no puede ser nulo");
        this.shiftDropRequestRepository = Objects.requireNonNull(shiftDropRequestRepository, "shiftDropRequestRepository no puede ser nulo");
        this.shiftDropClaimRepository = Objects.requireNonNull(shiftDropClaimRepository, "shiftDropClaimRepository no puede ser nulo");
        this.employeeRepository = Objects.requireNonNull(employeeRepository, "employeeRepository no puede ser nulo");
        this.positionRepository = Objects.requireNonNull(positionRepository, "positionRepository no puede ser nulo");
        this.idempotentExecutor = Objects.requireNonNull(idempotentExecutor, "idempotentExecutor no puede ser nulo");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
        this.siteSecurityService = Objects.requireNonNull(siteSecurityService, "siteSecurityService no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    private Optional<AuthenticatedIdentity> getAuthenticatedIdentity() {
        Authentication auth = securityContextHolderStrategy.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedIdentity identity) {
            return Optional.of(identity);
        }
        return Optional.empty();
    }

    private static UUID parseUuid(String val, String fieldName) {
        if (val == null || val.isBlank()) {
            throw new IllegalArgumentException("El campo '" + fieldName + "' no puede ser nulo ni estar vacío");
        }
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

    public ShiftDropResponse toShiftDropResponse(ShiftDropRequest drop) {
        String empName = employeeRepository.findById(drop.organizationId(), drop.titularEmployeeId())
                .map(Employee::displayName)
                .orElse("");
        String posName = positionRepository.findById(drop.organizationId(), drop.positionId())
                .map(Position::name)
                .orElse("");
        int breaksCount = shiftDropRequestRepository.findBreaksForRevision(drop.organizationId(), drop.sourceRevisionId()).size();
        int claimsCount = shiftDropClaimRepository.findByShiftDropId(drop.organizationId(), drop.id()).size();
        return new ShiftDropResponse(
                drop.id(),
                drop.scheduleId(),
                drop.siteId(),
                drop.assignmentId(),
                drop.titularEmployeeId(),
                empName,
                drop.positionId(),
                posName,
                drop.startsAt(),
                drop.endsAt(),
                breaksCount,
                drop.status(),
                drop.reasonNote(),
                drop.expiresAt(),
                claimsCount,
                drop.lockVersion(),
                drop.createdAt()
        );
    }

    public ShiftDropClaimResponse toClaimResponse(ShiftDropClaim claim) {
        String candidateName = employeeRepository.findById(claim.organizationId(), claim.candidateEmployeeId())
                .map(Employee::displayName)
                .orElse("");
        return new ShiftDropClaimResponse(
                claim.id(),
                claim.shiftDropId(),
                claim.candidateEmployeeId(),
                candidateName,
                claim.status(),
                claim.candidateNote(),
                claim.rejectionReason(),
                claim.lockVersion(),
                claim.createdAt(),
                claim.updatedAt()
        );
    }

    public ShiftDropEventResponse toEventResponse(ShiftDropEvent event) {
        return new ShiftDropEventResponse(
                event.id(),
                event.sequenceNumber(),
                event.previousStatus(),
                event.newStatus(),
                event.actorType(),
                event.actorUserId(),
                event.reasonCode(),
                event.reasonNote(),
                event.occurredAt()
        );
    }

    // ── Exception Handlers ───────────────────────────────────────────────────

    @ExceptionHandler(ShiftDropNotFoundException.class)
    public ResponseEntity<?> handleDropNotFound(ShiftDropNotFoundException e, HttpServletRequest request) {
        return buildProblem(HttpStatus.NOT_FOUND, "/problems/shift-drop-not-found", "Solicitud de cesión no encontrada", e.getMessage(), "SHIFT_DROP_NOT_FOUND", request.getRequestURI());
    }

    @ExceptionHandler(ShiftDropClaimNotFoundException.class)
    public ResponseEntity<?> handleClaimNotFound(ShiftDropClaimNotFoundException e, HttpServletRequest request) {
        return buildProblem(HttpStatus.NOT_FOUND, "/problems/shift-drop-claim-not-found", "Postulación no encontrada", e.getMessage(), "SHIFT_DROP_CLAIM_NOT_FOUND", request.getRequestURI());
    }

    @ExceptionHandler(ShiftDropReservationConflictException.class)
    public ResponseEntity<?> handleReservationConflict(ShiftDropReservationConflictException e, HttpServletRequest request) {
        return buildProblem(HttpStatus.CONFLICT, "/problems/shift-drop-reservation-conflict", "Turno reservado", e.getMessage(), "SHIFT_DROP_RESERVATION_CONFLICT", request.getRequestURI());
    }

    @ExceptionHandler(ShiftDropConflictException.class)
    public ResponseEntity<?> handleConflict(ShiftDropConflictException e, HttpServletRequest request) {
        return buildProblem(HttpStatus.CONFLICT, "/problems/shift-drop-conflict", "Conflicto en cesión de turno", e.getMessage(), "SHIFT_DROP_CONFLICT", request.getRequestURI());
    }

    @ExceptionHandler(ShiftDropClaimConflictException.class)
    public ResponseEntity<?> handleClaimConflict(ShiftDropClaimConflictException e, HttpServletRequest request) {
        return buildProblem(HttpStatus.CONFLICT, "/problems/shift-drop-claim-conflict", "Conflicto en postulación", e.getMessage(), "SHIFT_DROP_CLAIM_CONFLICT", request.getRequestURI());
    }

    @ExceptionHandler(ShiftDropExpiredException.class)
    public ResponseEntity<?> handleExpired(ShiftDropExpiredException e, HttpServletRequest request) {
        return buildProblem(HttpStatus.CONFLICT, "/problems/shift-drop-expired", "Solicitud de cesión vencida", e.getMessage(), "SHIFT_DROP_EXPIRED", request.getRequestURI());
    }

    @ExceptionHandler(ShiftDropInvalidatedException.class)
    public ResponseEntity<?> handleInvalidated(ShiftDropInvalidatedException e, HttpServletRequest request) {
        return buildProblem(HttpStatus.CONFLICT, "/problems/shift-drop-invalidated", "Solicitud de cesión invalidada", e.getMessage(), "SHIFT_DROP_INVALIDATED", request.getRequestURI());
    }

    @ExceptionHandler(ShiftDropSelfApprovalException.class)
    public ResponseEntity<?> handleSelfApproval(ShiftDropSelfApprovalException e, HttpServletRequest request) {
        return buildProblem(HttpStatus.FORBIDDEN, "/problems/shift-drop-self-approval", "Revisión independiente requerida", e.getMessage(), "SHIFT_DROP_SELF_APPROVAL", request.getRequestURI());
    }

    @ExceptionHandler(ShiftDropSelfClaimException.class)
    public ResponseEntity<?> handleSelfClaim(ShiftDropSelfClaimException e, HttpServletRequest request) {
        return buildProblem(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/shift-drop-self-claim", "Auto-postulación no permitida", e.getMessage(), "SHIFT_DROP_SELF_CLAIM", request.getRequestURI());
    }

    @ExceptionHandler(ShiftDropIneligibleException.class)
    public ResponseEntity<?> handleIneligible(ShiftDropIneligibleException e, HttpServletRequest request) {
        return buildProblem(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/shift-drop-ineligible", "Candidato no elegible", e.getMessage(), "SHIFT_DROP_INELIGIBLE", request.getRequestURI());
    }

    @ExceptionHandler(InvalidShiftDropActionException.class)
    public ResponseEntity<?> handleInvalidAction(InvalidShiftDropActionException e, HttpServletRequest request) {
        return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-shift-drop-action", "Acción de cesión inválida", e.getMessage(), "INVALID_SHIFT_DROP_ACTION", request.getRequestURI());
    }

    @ExceptionHandler(ValidationFingerprintMismatchException.class)
    public ResponseEntity<?> handleFingerprintMismatch(ValidationFingerprintMismatchException e, HttpServletRequest request) {
        return buildProblem(HttpStatus.CONFLICT, "/problems/invalid-validation-fingerprint", "Huella de validación inválida", e.getMessage(), "INVALID_VALIDATION_FINGERPRINT", request.getRequestURI());
    }

    @ExceptionHandler(PublicationBlockedByErrorsException.class)
    public ResponseEntity<?> handlePublicationBlocked(PublicationBlockedByErrorsException e, HttpServletRequest request) {
        return buildProblem(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/publication-blocked-by-errors", "Aprobación bloqueada por errores", e.getMessage(), "PUBLICATION_BLOCKED_BY_ERRORS", request.getRequestURI());
    }

    @ExceptionHandler(UnacknowledgedWarningsException.class)
    public ResponseEntity<?> handleUnackWarnings(UnacknowledgedWarningsException e, HttpServletRequest request) {
        return buildProblem(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/unacknowledged-warnings", "Advertencias no confirmadas", e.getMessage(), "UNACKNOWLEDGED_WARNINGS", request.getRequestURI());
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

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<?> handleAccessDenied(AccessDeniedException e, HttpServletRequest request) {
        return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied", "Acceso denegado", e.getMessage(), "ACCESS_DENIED", request.getRequestURI());
    }

    // ── 1. POST /api/v1/shift-drops ──────────────────────────────────────────
    @PostMapping("/api/v1/shift-drops")
    public ResponseEntity<?> createShiftDrop(
            @RequestHeader("Idempotency-Key") String idempotencyKeyStr,
            @RequestBody CreateShiftDropRequest body,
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

        if (body == null || body.assignmentId() == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/missing-fields",
                    "Campos requeridos", "assignmentId es obligatorio", "MISSING_REQUIRED_FIELDS", request.getRequestURI());
        }

        String canonicalPayload = ShiftDropIdempotentCommand.buildCreateDropCanonicalPayload(body.assignmentId(), body.reasonNote());

        ShiftDropIdempotentCommand<ShiftDropResponse> cmd = new ShiftDropIdempotentCommand<>(
                identity.organizationId(), identity.userId(), idempotencyKey,
                "POST", "/api/v1/shift-drops", canonicalPayload, HttpStatus.CREATED.value(),
                ShiftDropResponse.class, objectMapper
        );

        BusinessIdempotencyResult<ShiftDropResponse> result = idempotentExecutor.execute(cmd, () -> {
            ShiftDropRequest drop = createShiftDropRequestUseCase.execute(
                    identity.organizationId(), identity.userId(), identity.employeeId(),
                    body.assignmentId(), body.reasonNote(), idempotencyKey
            );
            return toShiftDropResponse(drop);
        });

        String locationUri = result instanceof BusinessIdempotencyResult.Proceed(var resp)
                ? "/api/v1/shift-drops/" + resp.id()
                : (result instanceof BusinessIdempotencyResult.Replay(var resp) ? "/api/v1/shift-drops/" + resp.id() : null);

        return renderIdempotencyResult(result, HttpStatus.CREATED.value(), locationUri, request);
    }

    // ── 2. GET /api/v1/shift-drops/coverage-pool ─────────────────────────────
    @GetMapping("/api/v1/shift-drops/coverage-pool")
    public ResponseEntity<?> getCoveragePool(
            @RequestParam(value = "siteId", required = false) String siteIdStr,
            HttpServletRequest request
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.", "SESSION_REQUIRED", request.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        UUID siteId = null;
        if (siteIdStr != null && !siteIdStr.isBlank()) {
            try {
                siteId = parseUuid(siteIdStr, "siteId");
            } catch (IllegalArgumentException e) {
                return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-id",
                        "Identificador inválido", e.getMessage(), "INVALID_IDENTIFIER", request.getRequestURI());
            }
        }

        List<ShiftDropRequest> drops = getCoveragePoolShiftsUseCase.execute(
                identity.organizationId(), identity.employeeId(), siteId
        );

        List<ShiftDropResponse> dtos = drops.stream().map(this::toShiftDropResponse).toList();
        return ResponseEntity.ok(dtos);
    }

    // ── 3. POST /api/v1/shift-drops/{dropId}/claims ──────────────────────────
    @PostMapping("/api/v1/shift-drops/{dropId}/claims")
    public ResponseEntity<?> applyToShiftDrop(
            @PathVariable("dropId") String dropIdStr,
            @RequestHeader("Idempotency-Key") String idempotencyKeyStr,
            @RequestBody(required = false) ApplyShiftDropClaimRequest body,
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

        UUID dropId;
        try {
            dropId = parseUuid(dropIdStr, "dropId");
        } catch (IllegalArgumentException e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-id",
                    "Identificador inválido", e.getMessage(), "INVALID_IDENTIFIER", request.getRequestURI());
        }

        UUID idempotencyKey;
        try {
            idempotencyKey = parseUuid(idempotencyKeyStr, "Idempotency-Key");
        } catch (IllegalArgumentException e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-idempotency-key",
                    "Clave de idempotencia inválida", e.getMessage(), "INVALID_IDEMPOTENCY_KEY", request.getRequestURI());
        }

        String note = body != null ? body.candidateNote() : null;
        String canonicalPayload = ShiftDropIdempotentCommand.buildApplyClaimCanonicalPayload(note);

        ShiftDropIdempotentCommand<ShiftDropClaimResponse> cmd = new ShiftDropIdempotentCommand<>(
                identity.organizationId(), identity.userId(), idempotencyKey,
                "POST", "/api/v1/shift-drops/" + dropId + "/claims", canonicalPayload,
                HttpStatus.CREATED.value(), ShiftDropClaimResponse.class, objectMapper
        );

        BusinessIdempotencyResult<ShiftDropClaimResponse> result = idempotentExecutor.execute(cmd, () -> {
            ShiftDropClaim claim = applyToShiftDropUseCase.execute(
                    identity.organizationId(), identity.userId(), identity.role(),
                    identity.employeeId(), dropId, note
            );
            return toClaimResponse(claim);
        });

        String locationUri = result instanceof BusinessIdempotencyResult.Proceed(var resp)
                ? "/api/v1/shift-drops/" + dropId + "/claims/" + resp.id()
                : (result instanceof BusinessIdempotencyResult.Replay(var resp) ? "/api/v1/shift-drops/" + dropId + "/claims/" + resp.id() : null);

        return renderIdempotencyResult(result, HttpStatus.CREATED.value(), locationUri, request);
    }

    // ── 4. POST /api/v1/shift-drops/{dropId}/claims/{claimId}/cancel ──────────
    @PostMapping("/api/v1/shift-drops/{dropId}/claims/{claimId}/cancel")
    public ResponseEntity<?> cancelClaim(
            @PathVariable("dropId") String dropIdStr,
            @PathVariable("claimId") String claimIdStr,
            @RequestHeader("Idempotency-Key") String idempotencyKeyStr,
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

        UUID dropId = parseUuid(dropIdStr, "dropId");
        UUID claimId = parseUuid(claimIdStr, "claimId");
        UUID idempotencyKey = parseUuid(idempotencyKeyStr, "Idempotency-Key");

        String canonicalPayload = ShiftDropIdempotentCommand.buildTransitionCanonicalPayload(null, null);

        ShiftDropIdempotentCommand<ShiftDropClaimResponse> cmd = new ShiftDropIdempotentCommand<>(
                identity.organizationId(), identity.userId(), idempotencyKey,
                "POST", "/api/v1/shift-drops/" + dropId + "/claims/" + claimId + "/cancel", canonicalPayload,
                HttpStatus.OK.value(), ShiftDropClaimResponse.class, objectMapper
        );

        BusinessIdempotencyResult<ShiftDropClaimResponse> result = idempotentExecutor.execute(cmd, () -> {
            ShiftDropClaim claim = cancelShiftDropClaimUseCase.execute(
                    identity.organizationId(), identity.userId(), identity.employeeId(), dropId, claimId
            );
            return toClaimResponse(claim);
        });

        return renderIdempotencyResult(result, HttpStatus.OK.value(), null, request);
    }

    // ── 5. POST /api/v1/shift-drops/{dropId}/withdraw ────────────────────────
    @PostMapping("/api/v1/shift-drops/{dropId}/withdraw")
    public ResponseEntity<?> withdrawShiftDrop(
            @PathVariable("dropId") String dropIdStr,
            @RequestHeader("Idempotency-Key") String idempotencyKeyStr,
            @RequestBody(required = false) WithdrawShiftDropRequest body,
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

        UUID dropId = parseUuid(dropIdStr, "dropId");
        UUID idempotencyKey = parseUuid(idempotencyKeyStr, "Idempotency-Key");

        String reason = body != null ? body.reason() : null;
        Long expectedVersion = body != null ? body.expectedVersion() : null;
        String canonicalPayload = ShiftDropIdempotentCommand.buildTransitionCanonicalPayload(expectedVersion, reason);

        ShiftDropIdempotentCommand<ShiftDropResponse> cmd = new ShiftDropIdempotentCommand<>(
                identity.organizationId(), identity.userId(), idempotencyKey,
                "POST", "/api/v1/shift-drops/" + dropId + "/withdraw", canonicalPayload,
                HttpStatus.OK.value(), ShiftDropResponse.class, objectMapper
        );

        BusinessIdempotencyResult<ShiftDropResponse> result = idempotentExecutor.execute(cmd, () -> {
            ShiftDropRequest drop = withdrawShiftDropRequestUseCase.execute(
                    identity.organizationId(), identity.userId(), identity.employeeId(), dropId, reason
            );
            return toShiftDropResponse(drop);
        });

        return renderIdempotencyResult(result, HttpStatus.OK.value(), null, request);
    }

    // ── 6. GET /api/v1/shift-drops/my-drops ──────────────────────────────────
    @GetMapping("/api/v1/shift-drops/my-drops")
    public ResponseEntity<?> getMyDrops(HttpServletRequest request) {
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

        List<ShiftDropRequest> drops = getMyShiftDropsUseCase.execute(identity.organizationId(), identity.employeeId());
        List<ShiftDropResponse> dtos = drops.stream().map(this::toShiftDropResponse).toList();
        return ResponseEntity.ok(dtos);
    }

    // ── 7. GET /api/v1/shift-drops/my-claims ─────────────────────────────────
    @GetMapping("/api/v1/shift-drops/my-claims")
    public ResponseEntity<?> getMyClaims(HttpServletRequest request) {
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

        List<ShiftDropClaim> claims = getMyShiftClaimsUseCase.execute(identity.organizationId(), identity.employeeId());
        List<ShiftDropClaimResponse> dtos = claims.stream().map(this::toClaimResponse).toList();
        return ResponseEntity.ok(dtos);
    }

    public record PagedShiftDropsResponse(
            List<ShiftDropResponse> items,
            int page,
            int size,
            long totalItems,
            int totalPages,
            java.util.Map<String, Long> counts
    ) {}

    // ── 8. GET /api/v1/shift-drops/supervisor ────────────────────────────────
    @GetMapping("/api/v1/shift-drops/supervisor")
    public ResponseEntity<?> getSupervisorShiftDrops(
            @RequestParam(value = "status", required = false) String statusStr,
            @RequestParam(value = "siteId", required = false) String siteIdStr,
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
                    "Acceso denegado", "Solo supervisores o administradores pueden gestionar cesiones",
                    "ACCESS_DENIED", request.getRequestURI());
        }

        ShiftDropStatus statusFilter = null;
        if (statusStr != null && !statusStr.isBlank()) {
            try {
                statusFilter = ShiftDropStatus.valueOf(statusStr.trim());
            } catch (IllegalArgumentException e) {
                return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-status",
                        "Estado de cesión inválido", "El estado especificado no existe", "INVALID_STATUS", request.getRequestURI());
            }
        }

        UUID siteIdFilter = null;
        if (siteIdStr != null && !siteIdStr.isBlank() && !"ALL".equalsIgnoreCase(siteIdStr.trim())) {
            try {
                siteIdFilter = UUID.fromString(siteIdStr.trim());
            } catch (IllegalArgumentException e) {
                return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-site-id",
                        "Sede inválida", "El identificador de sede no tiene formato UUID válido", "INVALID_SITE_ID", request.getRequestURI());
            }
        }

        if (pageParam != null || sizeParam != null) {
            int page = pageParam != null ? Math.max(0, pageParam) : 0;
            int size = sizeParam != null ? Math.min(50, Math.max(1, sizeParam)) : 12;
            Set<UUID> authorizedSiteIds = "SUPERVISOR".equalsIgnoreCase(identity.role())
                    ? siteSecurityService.getSupervisorAuthorizedSiteIds(identity.organizationId(), identity.userId())
                    : null;
            GetSupervisorShiftDropsUseCase.PagedShiftDropResult paged = getSupervisorShiftDropsUseCase.executePaged(
                    identity.organizationId(), identity.role(), authorizedSiteIds, siteIdFilter, statusFilter, page, size
            );
            List<ShiftDropResponse> items = paged.items().stream().map(this::toShiftDropResponse).toList();
            return ResponseEntity.ok(new PagedShiftDropsResponse(
                    items, paged.page(), paged.size(), paged.totalItems(), paged.totalPages(), paged.counts()
            ));
        }

        List<ShiftDropRequest> drops;
        if ("SUPERVISOR".equalsIgnoreCase(identity.role())) {
            Set<UUID> authorizedSiteIds = siteSecurityService.getSupervisorAuthorizedSiteIds(identity.organizationId(), identity.userId());
            drops = getSupervisorShiftDropsUseCase.execute(identity.organizationId(), identity.role(), authorizedSiteIds, statusFilter);
        } else {
            drops = getSupervisorShiftDropsUseCase.execute(identity.organizationId(), identity.role(), statusFilter);
        }

        List<ShiftDropResponse> dtos = drops.stream().map(this::toShiftDropResponse).toList();
        return ResponseEntity.ok(dtos);
    }

    // ── 9. GET /api/v1/shift-drops/{dropId} ──────────────────────────────────
    @GetMapping("/api/v1/shift-drops/{dropId}")
    public ResponseEntity<?> getShiftDropDetail(
            @PathVariable("dropId") String dropIdStr,
            HttpServletRequest request
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.", "SESSION_REQUIRED", request.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        UUID dropId = parseUuid(dropIdStr, "dropId");
        ShiftDropDetailView view = getShiftDropDetailUseCase.execute(identity.organizationId(), dropId);

        // Control de Alcance RBAC:
        if ("ADMINISTRADOR".equalsIgnoreCase(identity.role())) {
            // Permitido en toda la organización
        } else if ("SUPERVISOR".equalsIgnoreCase(identity.role())) {
            siteSecurityService.authorizeSiteAccess(identity.organizationId(), view.drop().siteId(), identity.userId(), identity.role());
        } else {
            // COLABORADOR: Solo puede consultar si es el titular o si es un postulante registrado
            if (identity.employeeId() == null) {
                return buildProblem(HttpStatus.FORBIDDEN, "/problems/employee-link-required",
                        "Vínculo de colaborador requerido", "El usuario autenticado debe estar vinculado a un colaborador",
                        "EMPLOYEE_LINK_REQUIRED", request.getRequestURI());
            }
            boolean isTitular = view.drop().isTitular(identity.employeeId());
            boolean isClaimant = view.claims().stream().anyMatch(c -> c.candidateEmployeeId().equals(identity.employeeId()));

            if (!isTitular && !isClaimant) {
                return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                        "Acceso denegado", "No tiene permisos para ver esta cesión", "ACCESS_DENIED", request.getRequestURI());
            }

            // Privacidad de postulantes: si es postulante (y no titular), solo ve su propia postulación
            if (!isTitular) {
                List<ShiftDropClaim> filteredClaims = view.claims().stream()
                        .filter(c -> c.candidateEmployeeId().equals(identity.employeeId()))
                        .toList();
                view = new ShiftDropDetailView(view.drop(), filteredClaims, List.of());
            }
        }

        ShiftDropResponse dropDto = toShiftDropResponse(view.drop());
        List<ShiftDropClaimResponse> claimDtos = view.claims().stream().map(this::toClaimResponse).toList();
        List<ShiftDropEventResponse> eventDtos = view.events().stream().map(this::toEventResponse).toList();

        return ResponseEntity.ok(new ShiftDropDetailResponse(dropDto, claimDtos, eventDtos));
    }

    // ── 10. POST /api/v1/shift-drops/{dropId}/preview-approval ───────────────
    @PostMapping("/api/v1/shift-drops/{dropId}/preview-approval")
    public ResponseEntity<?> previewApproval(
            @PathVariable("dropId") String dropIdStr,
            @RequestBody PreviewShiftDropApprovalRequest body,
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
                    "Acceso denegado", "Solo supervisores o administradores pueden previsualizar aprobaciones",
                    "ACCESS_DENIED", request.getRequestURI());
        }

        UUID dropId = parseUuid(dropIdStr, "dropId");
        if (body == null || body.claimId() == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/missing-fields",
                    "Campos requeridos", "claimId es obligatorio", "MISSING_REQUIRED_FIELDS", request.getRequestURI());
        }

        ShiftDropRequest drop = shiftDropRequestRepository.findById(identity.organizationId(), dropId)
                .orElseThrow(() -> new ShiftDropNotFoundException(dropId));

        siteSecurityService.authorizeSiteAccess(identity.organizationId(), drop.siteId(), identity.userId(), identity.role());

        ShiftDropApprovalPreviewResult preview = previewShiftDropApprovalUseCase.execute(
                identity.organizationId(), identity.userId(), identity.role(), identity.employeeId(), dropId, body.claimId()
        );

        String candidateName = employeeRepository.findById(identity.organizationId(), preview.candidateEmployeeId())
                .map(Employee::displayName)
                .orElse("");

        List<ValidationBlockingErrorResponse> blockerDtos = preview.blockers().stream()
                .map(ValidationBlockingErrorResponse::from)
                .toList();

        List<ValidationWarningResponse> warningDtos = preview.warnings().stream()
                .map(ValidationWarningResponse::from)
                .toList();

        ShiftDropApprovalPreviewResponse response = new ShiftDropApprovalPreviewResponse(
                preview.shiftDropId(),
                preview.candidateEmployeeId(),
                candidateName,
                preview.canProceed(),
                preview.validationFingerprint(),
                blockerDtos,
                warningDtos
        );

        return ResponseEntity.ok(response);
    }

    // ── 11. POST /api/v1/shift-drops/{dropId}/approve ────────────────────────
    @PostMapping("/api/v1/shift-drops/{dropId}/approve")
    public ResponseEntity<?> approveClaim(
            @PathVariable("dropId") String dropIdStr,
            @RequestHeader("Idempotency-Key") String idempotencyKeyStr,
            @RequestBody ApproveShiftDropClaimRequest body,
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
                    "Acceso denegado", "Solo supervisores o administradores pueden aprobar cesiones",
                    "ACCESS_DENIED", request.getRequestURI());
        }

        UUID dropId = parseUuid(dropIdStr, "dropId");
        UUID idempotencyKey = parseUuid(idempotencyKeyStr, "Idempotency-Key");

        if (body == null || body.claimId() == null || body.expectedDropVersion() == null || body.expectedClaimVersion() == null
                || body.validationFingerprint() == null || body.validationFingerprint().isBlank()) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/missing-fields",
                    "Campos requeridos", "claimId, expectedDropVersion, expectedClaimVersion y validationFingerprint son obligatorios",
                    "MISSING_REQUIRED_FIELDS", request.getRequestURI());
        }

        ShiftDropRequest drop = shiftDropRequestRepository.findById(identity.organizationId(), dropId)
                .orElseThrow(() -> new ShiftDropNotFoundException(dropId));

        siteSecurityService.authorizeSiteAccess(identity.organizationId(), drop.siteId(), identity.userId(), identity.role());

        String canonicalPayload = ShiftDropIdempotentCommand.buildApproveCanonicalPayload(
                body.claimId(), body.expectedDropVersion(), body.expectedClaimVersion(),
                body.validationFingerprint(), body.reason(), body.acknowledgedWarningFingerprints()
        );

        ShiftDropIdempotentCommand<ShiftDropApprovalResponse> cmd = new ShiftDropIdempotentCommand<>(
                identity.organizationId(), identity.userId(), idempotencyKey,
                "POST", "/api/v1/shift-drops/" + dropId + "/approve", canonicalPayload,
                HttpStatus.OK.value(), ShiftDropApprovalResponse.class, objectMapper
        );

        BusinessIdempotencyResult<ShiftDropApprovalResponse> result = idempotentExecutor.execute(cmd, () -> {
            ApproveShiftDropClaimCommand approveCmd = new ApproveShiftDropClaimCommand(
                    identity.organizationId(),
                    identity.userId(),
                    identity.role(),
                    identity.employeeId(),
                    dropId,
                    body.claimId(),
                    body.expectedDropVersion(),
                    body.expectedClaimVersion(),
                    body.validationFingerprint(),
                    body.acknowledgedWarningFingerprints(),
                    body.reason(),
                    idempotencyKey
            );

            ShiftDropApprovalResult res = approveShiftDropClaimUseCase.execute(approveCmd);

            String candidateName = employeeRepository.findById(identity.organizationId(), res.candidateEmployeeId())
                    .map(Employee::displayName)
                    .orElse("");

            int breaksCount = shiftDropRequestRepository.findBreaksForRevision(identity.organizationId(), drop.sourceRevisionId()).size();

            return new ShiftDropApprovalResponse(
                    res.shiftDropId(),
                    res.status(),
                    res.publicationId(),
                    res.publicationNumber(),
                    res.newRevisionId(),
                    res.candidateEmployeeId(),
                    candidateName,
                    breaksCount,
                    Instant.now(clock)
            );
        });

        return renderIdempotencyResult(result, HttpStatus.OK.value(), null, request);
    }

    // ── 12. POST /api/v1/shift-drops/{dropId}/reject ─────────────────────────
    @PostMapping("/api/v1/shift-drops/{dropId}/reject")
    public ResponseEntity<?> rejectShiftDrop(
            @PathVariable("dropId") String dropIdStr,
            @RequestHeader("Idempotency-Key") String idempotencyKeyStr,
            @RequestBody(required = false) RejectShiftDropRequest body,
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
                    "Acceso denegado", "Solo supervisores o administradores pueden rechazar solicitudes de cesión",
                    "ACCESS_DENIED", request.getRequestURI());
        }

        UUID dropId = parseUuid(dropIdStr, "dropId");
        UUID idempotencyKey = parseUuid(idempotencyKeyStr, "Idempotency-Key");

        ShiftDropRequest drop = shiftDropRequestRepository.findById(identity.organizationId(), dropId)
                .orElseThrow(() -> new ShiftDropNotFoundException(dropId));

        siteSecurityService.authorizeSiteAccess(identity.organizationId(), drop.siteId(), identity.userId(), identity.role());

        String reason = body != null ? body.reason() : null;
        Long expectedVersion = body != null ? body.expectedVersion() : null;
        String canonicalPayload = ShiftDropIdempotentCommand.buildTransitionCanonicalPayload(expectedVersion, reason);

        ShiftDropIdempotentCommand<ShiftDropResponse> cmd = new ShiftDropIdempotentCommand<>(
                identity.organizationId(), identity.userId(), idempotencyKey,
                "POST", "/api/v1/shift-drops/" + dropId + "/reject", canonicalPayload,
                HttpStatus.OK.value(), ShiftDropResponse.class, objectMapper
        );

        BusinessIdempotencyResult<ShiftDropResponse> result = idempotentExecutor.execute(cmd, () -> {
            ShiftDropRequest rejected = rejectShiftDropRequestUseCase.execute(
                    identity.organizationId(), identity.userId(), identity.role(),
                    identity.employeeId(), dropId, reason
            );
            return toShiftDropResponse(rejected);
        });

        return renderIdempotencyResult(result, HttpStatus.OK.value(), null, request);
    }

    // ── 13. POST /api/v1/shift-drops/{dropId}/claims/{claimId}/reject ────────
    @PostMapping("/api/v1/shift-drops/{dropId}/claims/{claimId}/reject")
    public ResponseEntity<?> rejectClaim(
            @PathVariable("dropId") String dropIdStr,
            @PathVariable("claimId") String claimIdStr,
            @RequestHeader("Idempotency-Key") String idempotencyKeyStr,
            @RequestBody(required = false) RejectShiftDropClaimRequest body,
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
                    "Acceso denegado", "Solo supervisores o administradores pueden rechazar postulaciones",
                    "ACCESS_DENIED", request.getRequestURI());
        }

        UUID dropId = parseUuid(dropIdStr, "dropId");
        UUID claimId = parseUuid(claimIdStr, "claimId");
        UUID idempotencyKey = parseUuid(idempotencyKeyStr, "Idempotency-Key");

        ShiftDropRequest drop = shiftDropRequestRepository.findById(identity.organizationId(), dropId)
                .orElseThrow(() -> new ShiftDropNotFoundException(dropId));

        siteSecurityService.authorizeSiteAccess(identity.organizationId(), drop.siteId(), identity.userId(), identity.role());

        String reason = body != null ? body.reason() : null;
        Long expectedVersion = body != null ? body.expectedVersion() : null;
        String canonicalPayload = ShiftDropIdempotentCommand.buildTransitionCanonicalPayload(expectedVersion, reason);

        ShiftDropIdempotentCommand<ShiftDropClaimResponse> cmd = new ShiftDropIdempotentCommand<>(
                identity.organizationId(), identity.userId(), idempotencyKey,
                "POST", "/api/v1/shift-drops/" + dropId + "/claims/" + claimId + "/reject", canonicalPayload,
                HttpStatus.OK.value(), ShiftDropClaimResponse.class, objectMapper
        );

        BusinessIdempotencyResult<ShiftDropClaimResponse> result = idempotentExecutor.execute(cmd, () -> {
            ShiftDropClaim rejected = rejectShiftDropClaimUseCase.execute(
                    identity.organizationId(), identity.userId(), identity.role(),
                    dropId, claimId, reason
            );
            return toClaimResponse(rejected);
        });

        return renderIdempotencyResult(result, HttpStatus.OK.value(), null, request);
    }
}
