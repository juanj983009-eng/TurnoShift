package com.turnoshift.assisted.infrastructure.web;

import com.turnoshift.assisted.application.ApplyAssistedAssignmentUseCase;
import com.turnoshift.assisted.application.PreviewAssistedAssignmentUseCase;
import com.turnoshift.assisted.domain.AssistedAssignmentBlockedException;
import com.turnoshift.assisted.domain.ProposalFingerprintMismatchException;
import com.turnoshift.assisted.infrastructure.idempotency.ApplyAssistedAssignmentIdempotentCommand;
import com.turnoshift.assisted.infrastructure.web.dto.ApplyAssistedAssignmentRequest;
import com.turnoshift.assisted.infrastructure.web.dto.PreviewAssistedAssignmentRequest;
import com.turnoshift.assisted.infrastructure.web.dto.PreviewAssistedAssignmentResponse;
import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.organization.domain.SiteAccessDeniedException;
import com.turnoshift.schedule.domain.ports.DraftNotEditableException;
import com.turnoshift.schedule.domain.ports.DraftNotFoundException;
import com.turnoshift.schedule.domain.ports.DraftOutdatedException;
import com.turnoshift.schedule.domain.ports.TimezoneTransitionConflictException;
import com.turnoshift.schedule.infrastructure.web.dto.ScheduleDraftDetailResponse;
import com.turnoshift.schedule.infrastructure.web.dto.ValidationBlockingErrorResponse;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import com.turnoshift.security.idempotency.BusinessIdempotencyResult;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

@RestController
public class AssistedAssignmentController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json");

    private final PreviewAssistedAssignmentUseCase previewUseCase;
    private final ApplyAssistedAssignmentUseCase applyUseCase;
    private final BusinessIdempotentOperationExecutor idempotentExecutor;
    private final ObjectMapper objectMapper;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public AssistedAssignmentController(
            PreviewAssistedAssignmentUseCase previewUseCase,
            ApplyAssistedAssignmentUseCase applyUseCase,
            BusinessIdempotentOperationExecutor idempotentExecutor,
            ObjectMapper objectMapper
    ) {
        this.previewUseCase = Objects.requireNonNull(previewUseCase, "previewUseCase no puede ser nulo");
        this.applyUseCase = Objects.requireNonNull(applyUseCase, "applyUseCase no puede ser nulo");
        this.idempotentExecutor = Objects.requireNonNull(idempotentExecutor, "idempotentExecutor no puede ser nulo");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
    }

    @PostMapping({"/api/v1/planning/assisted-assignment/preview", "/planning/assisted-assignment/preview"})
    public ResponseEntity<?> preview(
            @RequestBody PreviewAssistedAssignmentRequest request,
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

        if (request == null || (request.draftId() == null && (request.siteId() == null || request.weekStart() == null))) {
            return validationFailedResponse(httpRequest, "Debe especificar 'draftId' o el par ('siteId', 'weekStart').");
        }

        PreviewAssistedAssignmentResponse response = previewUseCase.execute(
                identity.organizationId(),
                request.draftId(),
                request.siteId(),
                request.weekStart(),
                identity.userId(),
                identity.role()
        );

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(response);
    }

    @PostMapping({"/api/v1/planning/assisted-assignment/apply", "/planning/assisted-assignment/apply"})
    public ResponseEntity<?> apply(
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody ApplyAssistedAssignmentRequest request,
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

        UUID idempotencyKey = parseUuid(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return buildProblemResponse(HttpStatus.BAD_REQUEST, "/problems/invalid-idempotency-key", "Cabecera inválida",
                    "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.", "INVALID_IDEMPOTENCY_KEY", httpRequest);
        }

        if (request == null || request.draftId() == null) {
            return validationFailedResponse(httpRequest, "El campo 'draftId' es obligatorio.");
        }
        if (request.previewFingerprintHex() == null || request.previewFingerprintHex().isBlank()) {
            return validationFailedResponse(httpRequest, "El campo 'previewFingerprintHex' es obligatorio.");
        }

        String canonicalPayload = ApplyAssistedAssignmentIdempotentCommand.buildCanonicalPayload(
                request.draftId(),
                request.expectedDraftLockVersion(),
                request.previewFingerprintHex()
        );

        ApplyAssistedAssignmentIdempotentCommand command = new ApplyAssistedAssignmentIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                canonicalPayload,
                objectMapper
        );

        Supplier<ScheduleDraftDetailResponse> effect = () -> applyUseCase.execute(
                identity.organizationId(),
                request.draftId(),
                request.siteId(),
                request.weekStart(),
                request.expectedDraftLockVersion(),
                request.previewFingerprintHex(),
                identity.userId(),
                identity.role()
        );

        BusinessIdempotencyResult<ScheduleDraftDetailResponse> result = idempotentExecutor.execute(command, effect);
        return renderIdempotencyResult(result, HttpStatus.OK.value(), null, httpRequest);
    }

    @ExceptionHandler(ProposalFingerprintMismatchException.class)
    public ResponseEntity<ProblemDetailDto> handleProposalFingerprintMismatch(HttpServletRequest request, ProposalFingerprintMismatchException ex) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/proposal-fingerprint-mismatch", "Propuesta asistida obsoleta", ex.getMessage(), "PROPOSAL_FINGERPRINT_MISMATCH", request);
    }

    @ExceptionHandler(AssistedAssignmentBlockedException.class)
    public ResponseEntity<ProblemDetailDto> handleAssistedAssignmentBlocked(HttpServletRequest request, AssistedAssignmentBlockedException ex) {
        List<Object> errorsList = ex.getBlockingErrors() != null
                ? ex.getBlockingErrors().stream().map(ValidationBlockingErrorResponse::from).map(o -> (Object) o).toList()
                : List.of();

        return ResponseEntity.status(HttpStatus.CONFLICT)
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new ProblemDetailDto(
                        "/problems/assisted-assignment-blocked",
                        "Asignación asistida bloqueada por errores de validación",
                        HttpStatus.CONFLICT.value(),
                        ex.getMessage(),
                        request.getRequestURI(),
                        "ASSISTED_ASSIGNMENT_BLOCKED",
                        UUID.randomUUID().toString(),
                        errorsList
                ));
    }

    @ExceptionHandler(DraftNotEditableException.class)
    public ResponseEntity<ProblemDetailDto> handleDraftNotEditable(HttpServletRequest request, DraftNotEditableException ex) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/draft-not-editable", "Borrador no editable", ex.getMessage(), "DRAFT_NOT_EDITABLE", request);
    }

    @ExceptionHandler(DraftOutdatedException.class)
    public ResponseEntity<ProblemDetailDto> handleDraftOutdated(HttpServletRequest request, DraftOutdatedException ex) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/draft-outdated", "Borrador desactualizado", ex.getMessage(), "DRAFT_OUTDATED", request);
    }

    @ExceptionHandler(DraftNotFoundException.class)
    public ResponseEntity<ProblemDetailDto> handleDraftNotFound(HttpServletRequest request, DraftNotFoundException ex) {
        return buildProblemResponse(HttpStatus.NOT_FOUND, "/problems/draft-not-found", "Borrador no encontrado", ex.getMessage(), "DRAFT_NOT_FOUND", request);
    }

    @ExceptionHandler(SiteAccessDeniedException.class)
    public ResponseEntity<ProblemDetailDto> handleSiteAccessDenied(HttpServletRequest request, SiteAccessDeniedException ex) {
        return buildProblemResponse(HttpStatus.FORBIDDEN, "/problems/site-access-denied", "Acceso denegado a la sede", ex.getMessage(), "SITE_ACCESS_DENIED", request);
    }

    @ExceptionHandler(TimezoneTransitionConflictException.class)
    public ResponseEntity<ProblemDetailDto> handleTimezoneTransitionConflict(HttpServletRequest request, TimezoneTransitionConflictException ex) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/timezone-transition-conflict", "Conflicto por cambio de horario", ex.getMessage(), "TIMEZONE_TRANSITION_CONFLICT", request);
    }

    private Optional<AuthenticatedIdentity> getAuthenticatedIdentity() {
        Authentication auth = securityContextHolderStrategy.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedIdentity identity) {
            return Optional.of(identity);
        }
        return Optional.empty();
    }

    private UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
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
            return builder.body(resp);
        } else if (result instanceof BusinessIdempotencyResult.Replay(var resp)) {
            var builder = ResponseEntity.status(successStatus)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .header("Idempotency-Replayed", "true")
                    .contentType(MediaType.APPLICATION_JSON);
            return builder.body(resp);
        } else if (result instanceof BusinessIdempotencyResult.KeyReused) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .contentType(PROBLEM_JSON_MEDIA_TYPE)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(new ProblemDetailDto(
                            "/problems/idempotency-key-reused",
                            "Clave de idempotencia reutilizada",
                            HttpStatus.CONFLICT.value(),
                            "La clave de idempotencia ya fue utilizada con una petición diferente.",
                            httpRequest.getRequestURI(),
                            "IDEMPOTENCY_KEY_REUSED",
                            UUID.randomUUID().toString(),
                            List.of()
                    ));
        } else if (result instanceof BusinessIdempotencyResult.Expired) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .contentType(PROBLEM_JSON_MEDIA_TYPE)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(new ProblemDetailDto(
                            "/problems/idempotency-key-expired",
                            "Clave de idempotencia expirada",
                            HttpStatus.CONFLICT.value(),
                            "La clave de idempotencia ha expirado.",
                            httpRequest.getRequestURI(),
                            "IDEMPOTENCY_KEY_EXPIRED",
                            UUID.randomUUID().toString(),
                            List.of()
                    ));
        }
        throw new IllegalStateException("Resultado no soportado: " + result);
    }
}
