package com.turnoshift.openshift.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.openshift.application.ApplyToOpenShiftUseCase;
import com.turnoshift.openshift.application.CancelOpenShiftClaimUseCase;
import com.turnoshift.openshift.application.ApproveOpenShiftClaimCommand;
import com.turnoshift.openshift.application.ApproveOpenShiftClaimUseCase;
import com.turnoshift.openshift.application.CreateOpenShiftCommand;
import com.turnoshift.openshift.application.CreateOpenShiftUseCase;
import com.turnoshift.openshift.application.GetMyOpenShiftClaimsUseCase;
import com.turnoshift.openshift.application.GetOpenShiftClaimByIdUseCase;
import com.turnoshift.openshift.application.GetOpenShiftClaimsUseCase;
import com.turnoshift.openshift.application.GetOpenShiftsUseCase;
import com.turnoshift.openshift.application.OpenShiftAdjudicationPreviewResult;
import com.turnoshift.openshift.application.OpenShiftAdjudicationResult;
import com.turnoshift.openshift.application.OpenShiftClaimView;
import com.turnoshift.openshift.application.OpenShiftView;
import com.turnoshift.openshift.application.PreviewOpenShiftAdjudicationUseCase;
import com.turnoshift.openshift.application.RejectOpenShiftClaimUseCase;
import com.turnoshift.openshift.domain.OpenShiftClaimConflictException;
import com.turnoshift.openshift.domain.OpenShiftClaimNotFoundException;
import com.turnoshift.openshift.domain.OpenShiftNotFoundException;
import com.turnoshift.openshift.domain.OpenShiftStatus;
import com.turnoshift.openshift.domain.OpenShiftValidationException;
import com.turnoshift.openshift.infrastructure.idempotency.OpenShiftAdjudicationIdempotentCommand;
import com.turnoshift.openshift.infrastructure.idempotency.OpenShiftClaimIdempotentCommand;
import com.turnoshift.openshift.infrastructure.idempotency.OpenShiftIdempotentCommand;
import com.turnoshift.openshift.infrastructure.web.dto.AdjudicationPreviewResponse;
import com.turnoshift.openshift.infrastructure.web.dto.AdjudicationResultResponse;
import com.turnoshift.openshift.infrastructure.web.dto.ApproveClaimRequest;
import com.turnoshift.openshift.infrastructure.web.dto.CancelClaimRequest;
import com.turnoshift.openshift.infrastructure.web.dto.CreateOpenShiftRequest;
import com.turnoshift.openshift.infrastructure.web.dto.OpenShiftClaimResponse;
import com.turnoshift.openshift.infrastructure.web.dto.OpenShiftResponse;
import com.turnoshift.openshift.infrastructure.web.dto.PreviewAdjudicationRequest;
import com.turnoshift.openshift.infrastructure.web.dto.RejectClaimRequest;
import com.turnoshift.schedule.domain.ports.EmployeeLinkRequiredException;
import com.turnoshift.schedule.domain.ports.PublicationBlockedByErrorsException;
import com.turnoshift.schedule.domain.ports.UnacknowledgedWarningsException;
import com.turnoshift.schedule.domain.ports.ValidationFingerprintMismatchException;
import com.turnoshift.schedule.infrastructure.web.dto.ValidationBlockingErrorResponse;
import com.turnoshift.schedule.infrastructure.web.dto.ValidationWarningResponse;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import com.turnoshift.security.idempotency.BusinessIdempotencyResult;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DuplicateKeyException;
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
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@RestController
public class OpenShiftController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json;charset=UTF-8");

    private final CreateOpenShiftUseCase createOpenShiftUseCase;
    private final GetOpenShiftsUseCase getOpenShiftsUseCase;
    private final ApplyToOpenShiftUseCase applyToOpenShiftUseCase;
    private final CancelOpenShiftClaimUseCase cancelOpenShiftClaimUseCase;
    private final GetMyOpenShiftClaimsUseCase getMyOpenShiftClaimsUseCase;
    private final GetOpenShiftClaimByIdUseCase getOpenShiftClaimByIdUseCase;
    private final GetOpenShiftClaimsUseCase getOpenShiftClaimsUseCase;
    private final PreviewOpenShiftAdjudicationUseCase previewOpenShiftAdjudicationUseCase;
    private final ApproveOpenShiftClaimUseCase approveOpenShiftClaimUseCase;
    private final RejectOpenShiftClaimUseCase rejectOpenShiftClaimUseCase;
    private final BusinessIdempotentOperationExecutor idempotentExecutor;
    private final ObjectMapper objectMapper;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public OpenShiftController(
            CreateOpenShiftUseCase createOpenShiftUseCase,
            GetOpenShiftsUseCase getOpenShiftsUseCase,
            ApplyToOpenShiftUseCase applyToOpenShiftUseCase,
            CancelOpenShiftClaimUseCase cancelOpenShiftClaimUseCase,
            GetMyOpenShiftClaimsUseCase getMyOpenShiftClaimsUseCase,
            GetOpenShiftClaimByIdUseCase getOpenShiftClaimByIdUseCase,
            GetOpenShiftClaimsUseCase getOpenShiftClaimsUseCase,
            PreviewOpenShiftAdjudicationUseCase previewOpenShiftAdjudicationUseCase,
            ApproveOpenShiftClaimUseCase approveOpenShiftClaimUseCase,
            RejectOpenShiftClaimUseCase rejectOpenShiftClaimUseCase,
            BusinessIdempotentOperationExecutor idempotentExecutor,
            ObjectMapper objectMapper
    ) {
        this.createOpenShiftUseCase = Objects.requireNonNull(createOpenShiftUseCase, "createOpenShiftUseCase no puede ser nulo");
        this.getOpenShiftsUseCase = Objects.requireNonNull(getOpenShiftsUseCase, "getOpenShiftsUseCase no puede ser nulo");
        this.applyToOpenShiftUseCase = Objects.requireNonNull(applyToOpenShiftUseCase, "applyToOpenShiftUseCase no puede ser nulo");
        this.cancelOpenShiftClaimUseCase = Objects.requireNonNull(cancelOpenShiftClaimUseCase, "cancelOpenShiftClaimUseCase no puede ser nulo");
        this.getMyOpenShiftClaimsUseCase = Objects.requireNonNull(getMyOpenShiftClaimsUseCase, "getMyOpenShiftClaimsUseCase no puede ser nulo");
        this.getOpenShiftClaimByIdUseCase = Objects.requireNonNull(getOpenShiftClaimByIdUseCase, "getOpenShiftClaimByIdUseCase no puede ser nulo");
        this.getOpenShiftClaimsUseCase = Objects.requireNonNull(getOpenShiftClaimsUseCase, "getOpenShiftClaimsUseCase no puede ser nulo");
        this.previewOpenShiftAdjudicationUseCase = Objects.requireNonNull(previewOpenShiftAdjudicationUseCase, "previewOpenShiftAdjudicationUseCase no puede ser nulo");
        this.approveOpenShiftClaimUseCase = Objects.requireNonNull(approveOpenShiftClaimUseCase, "approveOpenShiftClaimUseCase no puede ser nulo");
        this.rejectOpenShiftClaimUseCase = Objects.requireNonNull(rejectOpenShiftClaimUseCase, "rejectOpenShiftClaimUseCase no puede ser nulo");
        this.idempotentExecutor = Objects.requireNonNull(idempotentExecutor, "idempotentExecutor no puede ser nulo");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
    }

    private Optional<AuthenticatedIdentity> getAuthenticatedIdentity() {
        Authentication auth = securityContextHolderStrategy.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            return Optional.empty();
        }
        Object principal = auth.getPrincipal();
        if (principal instanceof AuthenticatedIdentity identity) {
            return Optional.of(identity);
        }
        return Optional.empty();
    }

    private ResponseEntity<ProblemDetailDto> buildProblem(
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
        throw new IllegalStateException("Resultado de idempotencia no soportado: " + result);
    }

    @PostMapping("/api/v1/open-shifts")
    public ResponseEntity<?> createOpenShift(
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody CreateOpenShiftRequest request,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!"ADMINISTRADOR".equalsIgnoreCase(identity.role()) && !"SUPERVISOR".equalsIgnoreCase(identity.role())) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo supervisores y administradores pueden ofertar turnos abiertos.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        if (idempotencyKeyHeader == null || idempotencyKeyHeader.isBlank()) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/missing-idempotency-key",
                    "Cabecera requerida", "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.",
                    "MISSING_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        UUID idempotencyKey;
        try {
            idempotencyKey = UUID.fromString(idempotencyKeyHeader.trim());
        } catch (IllegalArgumentException e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-idempotency-key",
                    "Cabecera inválida", "La cabecera Idempotency-Key debe ser un UUID válido.",
                    "INVALID_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        if (request == null || request.scheduleId() == null || request.siteId() == null
                || request.positionId() == null || request.startsAt() == null || request.endsAt() == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/missing-required-fields",
                    "Campos requeridos", "Los campos scheduleId, siteId, positionId, startsAt y endsAt son obligatorios.",
                    "MISSING_REQUIRED_FIELDS", httpRequest.getRequestURI());
        }

        try {
            String canonicalPayload = OpenShiftIdempotentCommand.buildCreateCanonicalPayload(
                    request.scheduleId(),
                    request.siteId(),
                    request.positionId(),
                    request.startsAt(),
                    request.endsAt(),
                    request.note()
            );

            OpenShiftIdempotentCommand command = new OpenShiftIdempotentCommand(
                    identity.organizationId(),
                    identity.userId(),
                    idempotencyKey,
                    "POST",
                    "/api/v1/open-shifts",
                    canonicalPayload,
                    objectMapper
            );

            BusinessIdempotencyResult<OpenShiftResponse> result = idempotentExecutor.execute(command, () -> {
                CreateOpenShiftCommand createCommand = new CreateOpenShiftCommand(
                        identity.organizationId(),
                        identity.userId(),
                        identity.role(),
                        request.scheduleId(),
                        request.siteId(),
                        request.positionId(),
                        request.startsAt(),
                        request.endsAt(),
                        request.note()
                );

                OpenShiftView created = createOpenShiftUseCase.execute(createCommand);
                return OpenShiftResponse.from(created);
            });

            String locationUri = null;
            if (result instanceof BusinessIdempotencyResult.Proceed(var resp)) {
                locationUri = "/api/v1/open-shifts/" + resp.id();
            } else if (result instanceof BusinessIdempotencyResult.Replay(var resp)) {
                locationUri = "/api/v1/open-shifts/" + resp.id();
            }

            return renderIdempotencyResult(result, HttpStatus.CREATED.value(), locationUri, httpRequest);

        } catch (OpenShiftValidationException e) {
            return buildProblem(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/validation-error",
                    "Error de validación", e.getMessage(), "VALIDATION_ERROR", httpRequest.getRequestURI());
        }
    }

    @GetMapping("/api/v1/open-shifts")
    public ResponseEntity<?> getOpenShifts(
            @RequestParam(name = "scheduleId", required = false) UUID scheduleId,
            @RequestParam(name = "status", required = false) OpenShiftStatus status,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        try {
            List<OpenShiftView> list = getOpenShiftsUseCase.getOpenShifts(
                    identity.organizationId(),
                    identity.userId(),
                    identity.role(),
                    identity.employeeId(),
                    scheduleId,
                    status
            );

            List<OpenShiftResponse> responses = list.stream().map(OpenShiftResponse::from).toList();
            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(responses);

        } catch (EmployeeLinkRequiredException e) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/employee-link-required",
                    "Colaborador vinculado requerido", e.getMessage(), "EMPLOYEE_LINK_REQUIRED", httpRequest.getRequestURI());
        } catch (OpenShiftValidationException e) {
            return buildProblem(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/validation-error",
                    "Error de validación", e.getMessage(), "VALIDATION_ERROR", httpRequest.getRequestURI());
        }
    }

    @GetMapping("/api/v1/open-shifts/{id}")
    public ResponseEntity<?> getOpenShiftById(
            @PathVariable("id") UUID id,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        try {
            OpenShiftView view = getOpenShiftsUseCase.getById(
                    identity.organizationId(),
                    identity.userId(),
                    identity.role(),
                    identity.employeeId(),
                    id
            );
            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(OpenShiftResponse.from(view));

        } catch (EmployeeLinkRequiredException e) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/employee-link-required",
                    "Colaborador vinculado requerido", e.getMessage(), "EMPLOYEE_LINK_REQUIRED", httpRequest.getRequestURI());
        } catch (OpenShiftNotFoundException e) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/open-shift-not-found",
                    "Oferta no encontrada", e.getMessage(), "OPEN_SHIFT_NOT_FOUND", httpRequest.getRequestURI());
        } catch (OpenShiftValidationException e) {
            return buildProblem(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/validation-error",
                    "Error de validación", e.getMessage(), "VALIDATION_ERROR", httpRequest.getRequestURI());
        }
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // POSTULACIONES (CLAIMS) - BLOQUE 2
    // ─────────────────────────────────────────────────────────────────────────────

    @PostMapping("/api/v1/open-shifts/{id}/claims")
    public ResponseEntity<?> applyToOpenShift(
            @PathVariable("id") UUID openShiftId,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!"COLABORADOR".equalsIgnoreCase(identity.role())) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo los colaboradores pueden postularse a ofertas de turnos abiertos.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        if (idempotencyKeyHeader == null || idempotencyKeyHeader.isBlank()) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/missing-idempotency-key",
                    "Cabecera requerida", "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.",
                    "MISSING_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        UUID idempotencyKey;
        try {
            idempotencyKey = UUID.fromString(idempotencyKeyHeader.trim());
        } catch (IllegalArgumentException e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-idempotency-key",
                    "Cabecera inválida", "La cabecera Idempotency-Key debe ser un UUID válido.",
                    "INVALID_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        try {
            String canonicalPayload = OpenShiftClaimIdempotentCommand.buildApplyCanonicalPayload(openShiftId);
            OpenShiftClaimIdempotentCommand command = new OpenShiftClaimIdempotentCommand(
                    identity.organizationId(),
                    identity.userId(),
                    idempotencyKey,
                    "POST",
                    "/api/v1/open-shifts/" + openShiftId + "/claims",
                    canonicalPayload,
                    HttpStatus.CREATED.value(),
                    objectMapper
            );

            BusinessIdempotencyResult<OpenShiftClaimResponse> result = idempotentExecutor.execute(command, () -> {
                OpenShiftClaimView claimView = applyToOpenShiftUseCase.execute(
                        identity.organizationId(),
                        identity.userId(),
                        identity.role(),
                        identity.employeeId(),
                        openShiftId
                );
                return OpenShiftClaimResponse.from(claimView);
            });

            String locationUri = null;
            if (result instanceof BusinessIdempotencyResult.Proceed(var resp)) {
                locationUri = "/api/v1/open-shifts/claims/" + resp.id();
            } else if (result instanceof BusinessIdempotencyResult.Replay(var resp)) {
                locationUri = "/api/v1/open-shifts/claims/" + resp.id();
            }

            return renderIdempotencyResult(result, HttpStatus.CREATED.value(), locationUri, httpRequest);

        } catch (EmployeeLinkRequiredException e) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/employee-link-required",
                    "Colaborador vinculado requerido", e.getMessage(), "EMPLOYEE_LINK_REQUIRED", httpRequest.getRequestURI());
        } catch (OpenShiftNotFoundException e) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/open-shift-not-found",
                    "Oferta no encontrada", e.getMessage(), "OPEN_SHIFT_NOT_FOUND", httpRequest.getRequestURI());
        } catch (OpenShiftClaimConflictException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/open-shift-claim-conflict",
                    "Conflicto de postulación", e.getMessage(), "OPEN_SHIFT_CLAIM_CONFLICT", httpRequest.getRequestURI());
        } catch (OpenShiftValidationException e) {
            return buildProblem(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/validation-error",
                    "Error de validación", e.getMessage(), "VALIDATION_ERROR", httpRequest.getRequestURI());
        }
    }

    @GetMapping({"/api/v1/open-shifts/my-claims", "/api/v1/me/open-shift-claims"})
    public ResponseEntity<?> getMyClaims(HttpServletRequest httpRequest) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!"COLABORADOR".equalsIgnoreCase(identity.role())) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo los colaboradores pueden consultar sus postulaciones personales.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        try {
            List<OpenShiftClaimView> views = getMyOpenShiftClaimsUseCase.execute(
                    identity.organizationId(),
                    identity.userId(),
                    identity.role(),
                    identity.employeeId()
            );
            List<OpenShiftClaimResponse> responses = views.stream().map(OpenShiftClaimResponse::from).toList();
            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(responses);

        } catch (EmployeeLinkRequiredException e) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/employee-link-required",
                    "Colaborador vinculado requerido", e.getMessage(), "EMPLOYEE_LINK_REQUIRED", httpRequest.getRequestURI());
        }
    }

    @GetMapping("/api/v1/open-shifts/claims/{claimId}")
    public ResponseEntity<?> getClaimById(
            @PathVariable("claimId") UUID claimId,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        try {
            OpenShiftClaimView view = getOpenShiftClaimByIdUseCase.execute(
                    identity.organizationId(),
                    identity.userId(),
                    identity.role(),
                    identity.employeeId(),
                    claimId
            );
            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(OpenShiftClaimResponse.from(view));

        } catch (EmployeeLinkRequiredException e) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/employee-link-required",
                    "Colaborador vinculado requerido", e.getMessage(), "EMPLOYEE_LINK_REQUIRED", httpRequest.getRequestURI());
        } catch (OpenShiftClaimNotFoundException e) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/open-shift-claim-not-found",
                    "Postulación no encontrada", e.getMessage(), "OPEN_SHIFT_CLAIM_NOT_FOUND", httpRequest.getRequestURI());
        }
    }

    @PostMapping("/api/v1/open-shifts/claims/{claimId}/cancel")
    public ResponseEntity<?> cancelClaim(
            @PathVariable("claimId") UUID claimId,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody(required = false) CancelClaimRequest request,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!"COLABORADOR".equalsIgnoreCase(identity.role())) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo los colaboradores pueden retirar sus postulaciones.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        if (idempotencyKeyHeader == null || idempotencyKeyHeader.isBlank()) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/missing-idempotency-key",
                    "Cabecera requerida", "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.",
                    "MISSING_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        UUID idempotencyKey;
        try {
            idempotencyKey = UUID.fromString(idempotencyKeyHeader.trim());
        } catch (IllegalArgumentException e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-idempotency-key",
                    "Cabecera inválida", "La cabecera Idempotency-Key debe ser un UUID válido.",
                    "INVALID_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        String reason = request != null ? request.reason() : null;
        Long expectedVersion = request != null ? request.expectedVersion() : null;

        try {
            String canonicalPayload = OpenShiftClaimIdempotentCommand.buildCancelCanonicalPayload(claimId, reason, expectedVersion);
            OpenShiftClaimIdempotentCommand command = new OpenShiftClaimIdempotentCommand(
                    identity.organizationId(),
                    identity.userId(),
                    idempotencyKey,
                    "POST",
                    "/api/v1/open-shifts/claims/" + claimId + "/cancel",
                    canonicalPayload,
                    HttpStatus.OK.value(),
                    objectMapper
            );

            BusinessIdempotencyResult<OpenShiftClaimResponse> result = idempotentExecutor.execute(command, () -> {
                OpenShiftClaimView claimView = cancelOpenShiftClaimUseCase.execute(
                        identity.organizationId(),
                        identity.userId(),
                        identity.role(),
                        identity.employeeId(),
                        claimId,
                        reason,
                        expectedVersion
                );
                return OpenShiftClaimResponse.from(claimView);
            });

            return renderIdempotencyResult(result, HttpStatus.OK.value(), null, httpRequest);

        } catch (EmployeeLinkRequiredException e) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/employee-link-required",
                    "Colaborador vinculado requerido", e.getMessage(), "EMPLOYEE_LINK_REQUIRED", httpRequest.getRequestURI());
        } catch (OpenShiftClaimNotFoundException e) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/open-shift-claim-not-found",
                    "Postulación no encontrada", e.getMessage(), "OPEN_SHIFT_CLAIM_NOT_FOUND", httpRequest.getRequestURI());
        } catch (OpenShiftClaimConflictException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/open-shift-claim-conflict",
                    "Conflicto de postulación", e.getMessage(), "OPEN_SHIFT_CLAIM_CONFLICT", httpRequest.getRequestURI());
        } catch (OpenShiftValidationException e) {
            return buildProblem(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/validation-error",
                    "Error de validación", e.getMessage(), "VALIDATION_ERROR", httpRequest.getRequestURI());
        }
    }

    @GetMapping("/api/v1/open-shifts/{openShiftId}/claims")
    public ResponseEntity<?> getClaimsByOpenShift(
            @PathVariable("openShiftId") UUID openShiftId,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!"SUPERVISOR".equalsIgnoreCase(identity.role()) && !"ADMINISTRADOR".equalsIgnoreCase(identity.role())) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo supervisores o administradores pueden consultar los postulantes a una oferta.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        try {
            List<OpenShiftClaimView> views = getOpenShiftClaimsUseCase.execute(
                    identity.organizationId(),
                    identity.userId(),
                    identity.role(),
                    openShiftId
            );
            List<OpenShiftClaimResponse> responses = views.stream().map(OpenShiftClaimResponse::from).toList();
            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(responses);

        } catch (OpenShiftNotFoundException e) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/open-shift-not-found",
                    "Oferta no encontrada", e.getMessage(), "OPEN_SHIFT_NOT_FOUND", httpRequest.getRequestURI());
        }
    }

    @PostMapping({"/api/v1/open-shifts/claims/{claimId}/preview-adjudication", "/api/v1/open-shifts/claims/{claimId}/preview"})
    public ResponseEntity<?> previewAdjudication(
            @PathVariable("claimId") UUID claimId,
            @RequestBody(required = false) PreviewAdjudicationRequest request,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!"SUPERVISOR".equalsIgnoreCase(identity.role()) && !"ADMINISTRADOR".equalsIgnoreCase(identity.role())) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo supervisores o administradores pueden previsualizar la adjudicación.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        Long expectedVersion = request != null ? request.expectedVersion() : null;

        try {
            OpenShiftAdjudicationPreviewResult preview = previewOpenShiftAdjudicationUseCase.execute(
                    identity.organizationId(),
                    identity.userId(),
                    identity.role(),
                    claimId,
                    expectedVersion
            );

            List<ValidationBlockingErrorResponse> blockerDtos = preview.blockers().stream()
                    .map(ValidationBlockingErrorResponse::from)
                    .toList();

            List<ValidationWarningResponse> warningDtos = preview.warnings().stream()
                    .map(ValidationWarningResponse::from)
                    .toList();

            AdjudicationPreviewResponse response = new AdjudicationPreviewResponse(
                    preview.claimId(),
                    preview.openShiftId(),
                    preview.employeeId(),
                    preview.version(),
                    preview.policyVersionId(),
                    preview.canProceed(),
                    blockerDtos,
                    warningDtos,
                    preview.validationFingerprint(),
                    new AdjudicationPreviewResponse.AdjudicationRequirementsResponse(preview.reasonRequired())
            );

            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(response);

        } catch (OpenShiftClaimNotFoundException e) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/open-shift-claim-not-found",
                    "Postulación no encontrada", e.getMessage(), "OPEN_SHIFT_CLAIM_NOT_FOUND", httpRequest.getRequestURI());
        } catch (OpenShiftNotFoundException e) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/open-shift-not-found",
                    "Oferta no encontrada", e.getMessage(), "OPEN_SHIFT_NOT_FOUND", httpRequest.getRequestURI());
        } catch (OpenShiftClaimConflictException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/open-shift-claim-conflict",
                    "Conflicto de postulación", e.getMessage(), "OPEN_SHIFT_CLAIM_CONFLICT", httpRequest.getRequestURI());
        } catch (OpenShiftValidationException e) {
            return buildProblem(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/validation-error",
                    "Error de validación", e.getMessage(), "VALIDATION_ERROR", httpRequest.getRequestURI());
        }
    }

    @PostMapping("/api/v1/open-shifts/claims/{claimId}/approve")
    public ResponseEntity<?> approveClaim(
            @PathVariable("claimId") UUID claimId,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody(required = false) ApproveClaimRequest request,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!"SUPERVISOR".equalsIgnoreCase(identity.role()) && !"ADMINISTRADOR".equalsIgnoreCase(identity.role())) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo supervisores o administradores pueden adjudicar turnos abiertos.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        if (idempotencyKeyHeader == null || idempotencyKeyHeader.isBlank()) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/missing-idempotency-key",
                    "Cabecera requerida", "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.",
                    "MISSING_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        UUID idempotencyKey;
        try {
            idempotencyKey = UUID.fromString(idempotencyKeyHeader.trim());
        } catch (IllegalArgumentException e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-idempotency-key",
                    "Cabecera inválida", "La cabecera Idempotency-Key debe ser un UUID válido.",
                    "INVALID_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        if (request == null || request.expectedVersion() == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/missing-expected-version",
                    "Versión requerida", "El campo expectedVersion es obligatorio.",
                    "MISSING_EXPECTED_VERSION", httpRequest.getRequestURI());
        }

        if (request.validationFingerprint() == null || request.validationFingerprint().isBlank()) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/missing-validation-fingerprint",
                    "Huella de validación requerida", "El campo validationFingerprint es obligatorio y debe proceder de una previsualización previa.",
                    "MISSING_VALIDATION_FINGERPRINT", httpRequest.getRequestURI());
        }

        try {
            String canonicalPayload = OpenShiftAdjudicationIdempotentCommand.buildApproveCanonicalPayload(
                    request.expectedVersion(),
                    request.validationFingerprint(),
                    request.reason(),
                    request.acknowledgedWarningFingerprints()
            );

            OpenShiftAdjudicationIdempotentCommand command = new OpenShiftAdjudicationIdempotentCommand(
                    identity.organizationId(),
                    identity.userId(),
                    idempotencyKey,
                    "POST",
                    "/api/v1/open-shifts/claims/" + claimId + "/approve",
                    canonicalPayload,
                    HttpStatus.OK.value(),
                    objectMapper
            );

            BusinessIdempotencyResult<AdjudicationResultResponse> result = idempotentExecutor.execute(command, () -> {
                ApproveOpenShiftClaimCommand approveCmd = new ApproveOpenShiftClaimCommand(
                        identity.organizationId(),
                        identity.userId(),
                        identity.role(),
                        claimId,
                        request.expectedVersion(),
                        request.validationFingerprint(),
                        request.reason(),
                        request.acknowledgedWarningFingerprints(),
                        idempotencyKey
                );

                OpenShiftAdjudicationResult res = approveOpenShiftClaimUseCase.execute(approveCmd);
                return new AdjudicationResultResponse(
                        res.claimId(),
                        res.openShiftId(),
                        res.employeeId(),
                        res.claimStatus(),
                        res.shiftStatus(),
                        res.claimVersion(),
                        res.shiftVersion(),
                        res.changeSetId(),
                        res.publicationId(),
                        res.publicationNumber()
                );
            });

            return renderIdempotencyResult(result, HttpStatus.OK.value(), null, httpRequest);

        } catch (OpenShiftClaimNotFoundException e) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/open-shift-claim-not-found",
                    "Postulación no encontrada", e.getMessage(), "OPEN_SHIFT_CLAIM_NOT_FOUND", httpRequest.getRequestURI());
        } catch (OpenShiftNotFoundException e) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/open-shift-not-found",
                    "Oferta no encontrada", e.getMessage(), "OPEN_SHIFT_NOT_FOUND", httpRequest.getRequestURI());
        } catch (OpenShiftClaimConflictException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/open-shift-claim-conflict",
                    "Conflicto de postulación", e.getMessage(), "OPEN_SHIFT_CLAIM_CONFLICT", httpRequest.getRequestURI());
        } catch (OpenShiftValidationException e) {
            return buildProblem(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/validation-error",
                    "Error de validación", e.getMessage(), "VALIDATION_ERROR", httpRequest.getRequestURI());
        } catch (ValidationFingerprintMismatchException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/validation-fingerprint-mismatch",
                    "Huella de validación no coincide", e.getMessage(), "VALIDATION_FINGERPRINT_MISMATCH", httpRequest.getRequestURI());
        } catch (PublicationBlockedByErrorsException e) {
            List<Object> errorsList = e.getBlockingErrors() != null
                    ? e.getBlockingErrors().stream().map(ValidationBlockingErrorResponse::from).map(o -> (Object) o).toList()
                    : List.of();
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .contentType(PROBLEM_JSON_MEDIA_TYPE)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(new ProblemDetailDto(
                            "/problems/publication-blocked-by-errors",
                            "Publicación bloqueada por errores de validación",
                            HttpStatus.CONFLICT.value(),
                            e.getMessage(),
                            httpRequest.getRequestURI(),
                            "PUBLICATION_BLOCKED_BY_ERRORS",
                            UUID.randomUUID().toString(),
                            errorsList
                    ));
        } catch (UnacknowledgedWarningsException e) {
            List<Object> warningsList = e.getUnacknowledgedWarnings() != null
                    ? e.getUnacknowledgedWarnings().stream().map(ValidationWarningResponse::from).map(o -> (Object) o).toList()
                    : List.of();
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .contentType(PROBLEM_JSON_MEDIA_TYPE)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(new ProblemDetailDto(
                            "/problems/unacknowledged-warnings",
                            "Advertencias no confirmadas",
                            HttpStatus.CONFLICT.value(),
                            e.getMessage(),
                            httpRequest.getRequestURI(),
                            "UNACKNOWLEDGED_WARNINGS",
                            UUID.randomUUID().toString(),
                            warningsList
                    ));
        }
    }

    @PostMapping("/api/v1/open-shifts/claims/{claimId}/reject")
    public ResponseEntity<?> rejectClaim(
            @PathVariable("claimId") UUID claimId,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody(required = false) RejectClaimRequest request,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!"SUPERVISOR".equalsIgnoreCase(identity.role()) && !"ADMINISTRADOR".equalsIgnoreCase(identity.role())) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo supervisores o administradores pueden rechazar postulaciones.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        if (idempotencyKeyHeader == null || idempotencyKeyHeader.isBlank()) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/missing-idempotency-key",
                    "Cabecera requerida", "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.",
                    "MISSING_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        UUID idempotencyKey;
        try {
            idempotencyKey = UUID.fromString(idempotencyKeyHeader.trim());
        } catch (IllegalArgumentException e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-idempotency-key",
                    "Cabecera inválida", "La cabecera Idempotency-Key debe ser un UUID válido.",
                    "INVALID_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        if (request == null || request.expectedVersion() == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/missing-expected-version",
                    "Versión requerida", "El campo expectedVersion es obligatorio.",
                    "MISSING_EXPECTED_VERSION", httpRequest.getRequestURI());
        }

        String reason = request.reason();

        try {
            String canonicalPayload = OpenShiftClaimIdempotentCommand.buildRejectCanonicalPayload(claimId, request.expectedVersion(), reason);
            OpenShiftClaimIdempotentCommand command = new OpenShiftClaimIdempotentCommand(
                    identity.organizationId(),
                    identity.userId(),
                    idempotencyKey,
                    "POST",
                    "/api/v1/open-shifts/claims/" + claimId + "/reject",
                    canonicalPayload,
                    HttpStatus.OK.value(),
                    objectMapper
            );

            BusinessIdempotencyResult<OpenShiftClaimResponse> result = idempotentExecutor.execute(command, () -> {
                OpenShiftClaimView claimView = rejectOpenShiftClaimUseCase.execute(
                        identity.organizationId(),
                        identity.userId(),
                        identity.role(),
                        claimId,
                        request.expectedVersion(),
                        reason
                );
                return OpenShiftClaimResponse.from(claimView);
            });

            return renderIdempotencyResult(result, HttpStatus.OK.value(), null, httpRequest);

        } catch (OpenShiftClaimNotFoundException e) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/open-shift-claim-not-found",
                    "Postulación no encontrada", e.getMessage(), "OPEN_SHIFT_CLAIM_NOT_FOUND", httpRequest.getRequestURI());
        } catch (OpenShiftNotFoundException e) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/open-shift-not-found",
                    "Oferta no encontrada", e.getMessage(), "OPEN_SHIFT_NOT_FOUND", httpRequest.getRequestURI());
        } catch (OpenShiftClaimConflictException e) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/open-shift-claim-conflict",
                    "Conflicto de postulación", e.getMessage(), "OPEN_SHIFT_CLAIM_CONFLICT", httpRequest.getRequestURI());
        } catch (OpenShiftValidationException e) {
            return buildProblem(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/validation-error",
                    "Error de validación", e.getMessage(), "VALIDATION_ERROR", httpRequest.getRequestURI());
        }
    }

    @ExceptionHandler(EmployeeLinkRequiredException.class)
    public ResponseEntity<ProblemDetailDto> handleEmployeeLinkRequired(
            EmployeeLinkRequiredException ex,
            HttpServletRequest request
    ) {
        return buildProblem(
                HttpStatus.FORBIDDEN,
                "/problems/employee-link-required",
                "Colaborador vinculado requerido",
                ex.getMessage(),
                "EMPLOYEE_LINK_REQUIRED",
                request.getRequestURI()
        );
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetailDto> handleAccessDenied(
            AccessDeniedException ex,
            HttpServletRequest request
    ) {
        return buildProblem(
                HttpStatus.FORBIDDEN,
                "/problems/access-denied",
                "Acceso denegado",
                ex.getMessage(),
                "ACCESS_DENIED",
                request.getRequestURI()
        );
    }

    @ExceptionHandler(OpenShiftValidationException.class)
    public ResponseEntity<ProblemDetailDto> handleValidationException(
            OpenShiftValidationException ex,
            HttpServletRequest request
    ) {
        return buildProblem(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "/problems/validation-error",
                "Error de validación",
                ex.getMessage(),
                "VALIDATION_ERROR",
                request.getRequestURI()
        );
    }

    @ExceptionHandler(OpenShiftNotFoundException.class)
    public ResponseEntity<ProblemDetailDto> handleNotFoundException(
            OpenShiftNotFoundException ex,
            HttpServletRequest request
    ) {
        return buildProblem(
                HttpStatus.NOT_FOUND,
                "/problems/open-shift-not-found",
                "Oferta no encontrada",
                ex.getMessage(),
                "OPEN_SHIFT_NOT_FOUND",
                request.getRequestURI()
        );
    }

    @ExceptionHandler(OpenShiftClaimNotFoundException.class)
    public ResponseEntity<ProblemDetailDto> handleClaimNotFoundException(
            OpenShiftClaimNotFoundException ex,
            HttpServletRequest request
    ) {
        return buildProblem(
                HttpStatus.NOT_FOUND,
                "/problems/open-shift-claim-not-found",
                "Postulación no encontrada",
                ex.getMessage(),
                "OPEN_SHIFT_CLAIM_NOT_FOUND",
                request.getRequestURI()
        );
    }

    @ExceptionHandler(OpenShiftClaimConflictException.class)
    public ResponseEntity<ProblemDetailDto> handleClaimConflictException(
            OpenShiftClaimConflictException ex,
            HttpServletRequest request
    ) {
        return buildProblem(
                HttpStatus.CONFLICT,
                "/problems/open-shift-claim-conflict",
                "Conflicto de postulación",
                ex.getMessage(),
                "OPEN_SHIFT_CLAIM_CONFLICT",
                request.getRequestURI()
        );
    }

    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<ProblemDetailDto> handleDuplicateKeyException(
            DuplicateKeyException ex,
            HttpServletRequest request
    ) {
        return buildProblem(
                HttpStatus.CONFLICT,
                "/problems/open-shift-claim-conflict",
                "Conflicto de postulación",
                "Ya existe una postulación pendiente para este turno.",
                "OPEN_SHIFT_CLAIM_CONFLICT",
                request.getRequestURI()
        );
    }

    @ExceptionHandler(ValidationFingerprintMismatchException.class)
    public ResponseEntity<ProblemDetailDto> handleFingerprintMismatch(
            ValidationFingerprintMismatchException ex,
            HttpServletRequest request
    ) {
        return buildProblem(
                HttpStatus.CONFLICT,
                "/problems/validation-fingerprint-mismatch",
                "Huella de validación no coincide",
                ex.getMessage(),
                "VALIDATION_FINGERPRINT_MISMATCH",
                request.getRequestURI()
        );
    }

    @ExceptionHandler(PublicationBlockedByErrorsException.class)
    public ResponseEntity<ProblemDetailDto> handlePublicationBlocked(
            PublicationBlockedByErrorsException ex,
            HttpServletRequest request
    ) {
        List<Object> errorsList = ex.getBlockingErrors() != null
                ? ex.getBlockingErrors().stream().map(ValidationBlockingErrorResponse::from).map(o -> (Object) o).toList()
                : List.of();
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new ProblemDetailDto(
                        "/problems/publication-blocked-by-errors",
                        "Publicación bloqueada por errores de validación",
                        HttpStatus.CONFLICT.value(),
                        ex.getMessage(),
                        request.getRequestURI(),
                        "PUBLICATION_BLOCKED_BY_ERRORS",
                        UUID.randomUUID().toString(),
                        errorsList
                ));
    }

    @ExceptionHandler(UnacknowledgedWarningsException.class)
    public ResponseEntity<ProblemDetailDto> handleUnacknowledgedWarnings(
            UnacknowledgedWarningsException ex,
            HttpServletRequest request
    ) {
        List<Object> warningsList = ex.getUnacknowledgedWarnings() != null
                ? ex.getUnacknowledgedWarnings().stream().map(ValidationWarningResponse::from).map(o -> (Object) o).toList()
                : List.of();
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new ProblemDetailDto(
                        "/problems/unacknowledged-warnings",
                        "Advertencias no confirmadas",
                        HttpStatus.CONFLICT.value(),
                        ex.getMessage(),
                        request.getRequestURI(),
                        "UNACKNOWLEDGED_WARNINGS",
                        UUID.randomUUID().toString(),
                        warningsList
                ));
    }
}
