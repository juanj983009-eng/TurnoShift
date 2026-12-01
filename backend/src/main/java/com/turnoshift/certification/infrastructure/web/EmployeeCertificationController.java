package com.turnoshift.certification.infrastructure.web;

import com.turnoshift.certification.application.ComplianceImpact;
import com.turnoshift.certification.application.EmployeeCertificationView;
import com.turnoshift.certification.application.GetEmployeeCertificationByIdUseCase;
import com.turnoshift.certification.application.GetEmployeeCertificationsUseCase;
import com.turnoshift.certification.application.GetMyCertificationsUseCase;
import com.turnoshift.certification.application.GrantEmployeeCertificationUseCase;
import com.turnoshift.certification.application.PublishedComplianceTrackingService;
import com.turnoshift.certification.application.RevokeEmployeeCertificationUseCase;
import com.turnoshift.certification.application.UpdateEmployeeCertificationValidityUseCase;
import com.turnoshift.certification.domain.CertificationInactiveException;
import com.turnoshift.certification.domain.CertificationNotFoundException;
import com.turnoshift.certification.domain.EmployeeCertificationNotFoundException;
import com.turnoshift.certification.domain.EmployeeCertificationOptimisticLockException;
import com.turnoshift.certification.domain.EmployeeCertificationOverlapException;
import com.turnoshift.certification.domain.EmployeeCertificationRevokedException;
import com.turnoshift.certification.domain.InvalidEmployeeCertificationDataException;
import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import com.turnoshift.security.idempotency.BusinessFingerprintCalculator;
import com.turnoshift.security.idempotency.BusinessIdempotencyResult;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
import com.turnoshift.team.domain.EmployeeNotFoundException;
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
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

@RestController
@RequestMapping("/api/v1")
public class EmployeeCertificationController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json;charset=UTF-8");

    private final GrantEmployeeCertificationUseCase grantEmployeeCertificationUseCase;
    private final UpdateEmployeeCertificationValidityUseCase updateValidityUseCase;
    private final RevokeEmployeeCertificationUseCase revokeUseCase;
    private final GetEmployeeCertificationsUseCase getEmployeeCertificationsUseCase;
    private final GetEmployeeCertificationByIdUseCase getEmployeeCertificationByIdUseCase;
    private final GetMyCertificationsUseCase getMyCertificationsUseCase;
    private final PublishedComplianceTrackingService complianceTrackingService;
    private final BusinessIdempotentOperationExecutor executor;
    private final ObjectMapper objectMapper;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    @org.springframework.beans.factory.annotation.Autowired
    public EmployeeCertificationController(
            GrantEmployeeCertificationUseCase grantEmployeeCertificationUseCase,
            UpdateEmployeeCertificationValidityUseCase updateValidityUseCase,
            RevokeEmployeeCertificationUseCase revokeUseCase,
            GetEmployeeCertificationsUseCase getEmployeeCertificationsUseCase,
            GetEmployeeCertificationByIdUseCase getEmployeeCertificationByIdUseCase,
            GetMyCertificationsUseCase getMyCertificationsUseCase,
            PublishedComplianceTrackingService complianceTrackingService,
            BusinessIdempotentOperationExecutor executor,
            ObjectMapper objectMapper
    ) {
        this.grantEmployeeCertificationUseCase = Objects.requireNonNull(grantEmployeeCertificationUseCase, "grantEmployeeCertificationUseCase no puede ser nulo");
        this.updateValidityUseCase = Objects.requireNonNull(updateValidityUseCase, "updateValidityUseCase no puede ser nulo");
        this.revokeUseCase = Objects.requireNonNull(revokeUseCase, "revokeUseCase no puede ser nulo");
        this.getEmployeeCertificationsUseCase = Objects.requireNonNull(getEmployeeCertificationsUseCase, "getEmployeeCertificationsUseCase no puede ser nulo");
        this.getEmployeeCertificationByIdUseCase = Objects.requireNonNull(getEmployeeCertificationByIdUseCase, "getEmployeeCertificationByIdUseCase no puede ser nulo");
        this.getMyCertificationsUseCase = Objects.requireNonNull(getMyCertificationsUseCase, "getMyCertificationsUseCase no puede ser nulo");
        this.complianceTrackingService = complianceTrackingService;
        this.executor = Objects.requireNonNull(executor, "executor no puede ser nulo");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
    }

    public EmployeeCertificationController(
            GrantEmployeeCertificationUseCase grantEmployeeCertificationUseCase,
            UpdateEmployeeCertificationValidityUseCase updateValidityUseCase,
            RevokeEmployeeCertificationUseCase revokeUseCase,
            GetEmployeeCertificationsUseCase getEmployeeCertificationsUseCase,
            GetEmployeeCertificationByIdUseCase getEmployeeCertificationByIdUseCase,
            GetMyCertificationsUseCase getMyCertificationsUseCase,
            BusinessIdempotentOperationExecutor executor,
            ObjectMapper objectMapper
    ) {
        this(grantEmployeeCertificationUseCase, updateValidityUseCase, revokeUseCase,
                getEmployeeCertificationsUseCase, getEmployeeCertificationByIdUseCase,
                getMyCertificationsUseCase, null, executor, objectMapper);
    }

    // =========================================================================
    // 1. GET /api/v1/employees/{employeeId}/certifications
    // =========================================================================

    @GetMapping("/employees/{employeeId}/certifications")
    public ResponseEntity<?> getEmployeeCertifications(
            @PathVariable("employeeId") String employeeIdParam,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        UUID employeeId = parseUuid(employeeIdParam);
        if (employeeId == null) {
            return validationFailedResponse(httpRequest, "El identificador de colaborador debe ser un UUID válido.");
        }

        try {
            List<EmployeeCertificationView> views = getEmployeeCertificationsUseCase.execute(
                    identity.organizationId(),
                    employeeId,
                    identity.userId(),
                    identity.role(),
                    identity.employeeId()
            );

            List<EmployeeCertificationResponse> responses = views.stream()
                    .map(EmployeeCertificationResponse::from)
                    .toList();

            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(responses);
        } catch (EmployeeNotFoundException e) {
            return employeeNotFoundResponse(httpRequest);
        } catch (AccessDeniedException e) {
            return accessDeniedResponse(httpRequest, e.getMessage());
        }
    }

    // =========================================================================
    // 2. POST /api/v1/employees/{employeeId}/certifications
    // =========================================================================

    @PostMapping("/employees/{employeeId}/certifications")
    public ResponseEntity<?> grantEmployeeCertification(
            @PathVariable("employeeId") String employeeIdParam,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody(required = false) String rawBody,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!isAdmin(identity)) {
            return accessDeniedResponse(httpRequest, "Solo administradores pueden otorgar acreditaciones a colaboradores.");
        }

        UUID employeeId = parseUuid(employeeIdParam);
        if (employeeId == null) {
            return validationFailedResponse(httpRequest, "El identificador de colaborador debe ser un UUID válido.");
        }

        UUID idempotencyKey = parseIdempotencyKey(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return validationFailedResponse(httpRequest, "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.");
        }

        if (rawBody == null || rawBody.isBlank()) {
            return validationFailedResponse(httpRequest, "El cuerpo de la petición es obligatorio.");
        }

        GrantEmployeeCertificationRequest req;
        try {
            req = objectMapper.readValue(rawBody, GrantEmployeeCertificationRequest.class);
        } catch (JacksonException e) {
            return validationFailedResponse(httpRequest, "Estructura JSON inválida.");
        }

        if (req.certificationId() == null) {
            return validationFailedResponse(httpRequest, "El campo certificationId es obligatorio.");
        }
        if (req.validFrom() == null) {
            return validationFailedResponse(httpRequest, "El campo validFrom es obligatorio.");
        }
        if (req.validUntil() != null && req.validUntil().isBefore(req.validFrom())) {
            return validationFailedResponse(httpRequest, "La fecha de fin de vigencia no puede ser anterior a la fecha de inicio.");
        }

        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, employeeId.toString());
        BusinessFingerprintCalculator.appendField(sb, req.certificationId().toString());
        BusinessFingerprintCalculator.appendField(sb, req.validFrom().toString());
        BusinessFingerprintCalculator.appendField(sb, req.validUntil() != null ? req.validUntil().toString() : "none");
        String canonicalPayload = sb.toString();

        EmployeeCertificationIdempotentCommand command = new EmployeeCertificationIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                "/api/v1/employees/" + employeeId + "/certifications",
                canonicalPayload,
                true,
                objectMapper
        );

        Supplier<EmployeeCertificationExecutionResult> effect = () -> {
            try {
                EmployeeCertificationView view = grantEmployeeCertificationUseCase.execute(
                        identity.organizationId(),
                        employeeId,
                        req.certificationId(),
                        req.validFrom(),
                        req.validUntil(),
                        identity.userId()
                );
                return new EmployeeCertificationExecutionResult.Success(EmployeeCertificationResponse.from(view));
            } catch (EmployeeNotFoundException e) {
                return new EmployeeCertificationExecutionResult.EmployeeNotFound();
            } catch (CertificationNotFoundException e) {
                return new EmployeeCertificationExecutionResult.CertificationNotFound();
            } catch (CertificationInactiveException e) {
                return new EmployeeCertificationExecutionResult.CertificationInactive(e.getCode());
            } catch (EmployeeCertificationOverlapException e) {
                return new EmployeeCertificationExecutionResult.OverlapConflict();
            }
        };

        BusinessIdempotencyResult<EmployeeCertificationExecutionResult> result = executor.execute(command, effect);
        return renderIdempotencyResult(result, true, httpRequest);
    }

    // =========================================================================
    // 3. GET /api/v1/employees/{employeeId}/certifications/{accreditationId}
    // =========================================================================

    @GetMapping("/employees/{employeeId}/certifications/{accreditationId}")
    public ResponseEntity<?> getEmployeeCertificationById(
            @PathVariable("employeeId") String employeeIdParam,
            @PathVariable("accreditationId") String accreditationIdParam,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        UUID employeeId = parseUuid(employeeIdParam);
        if (employeeId == null) {
            return validationFailedResponse(httpRequest, "El identificador de colaborador debe ser un UUID válido.");
        }

        UUID accreditationId = parseUuid(accreditationIdParam);
        if (accreditationId == null) {
            return validationFailedResponse(httpRequest, "El identificador de acreditación debe ser un UUID válido.");
        }

        try {
            EmployeeCertificationView view = getEmployeeCertificationByIdUseCase.execute(
                    identity.organizationId(),
                    employeeId,
                    accreditationId,
                    identity.userId(),
                    identity.role(),
                    identity.employeeId()
            );

            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(EmployeeCertificationResponse.from(view));
        } catch (EmployeeNotFoundException e) {
            return employeeNotFoundResponse(httpRequest);
        } catch (EmployeeCertificationNotFoundException e) {
            return accreditationNotFoundResponse(httpRequest);
        } catch (AccessDeniedException e) {
            return accessDeniedResponse(httpRequest, e.getMessage());
        }
    }

    // =========================================================================
    // 4. PATCH / PUT /api/v1/employees/{employeeId}/certifications/{accreditationId}/validity
    // =========================================================================

    @PatchMapping("/employees/{employeeId}/certifications/{accreditationId}/validity")
    public ResponseEntity<?> patchEmployeeCertificationValidity(
            @PathVariable("employeeId") String employeeIdParam,
            @PathVariable("accreditationId") String accreditationIdParam,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody(required = false) String rawBody,
            HttpServletRequest httpRequest
    ) {
        return updateEmployeeCertificationValidityInternal(employeeIdParam, accreditationIdParam, idempotencyKeyHeader, rawBody, "PATCH", httpRequest);
    }

    @PutMapping("/employees/{employeeId}/certifications/{accreditationId}/validity")
    public ResponseEntity<?> putEmployeeCertificationValidity(
            @PathVariable("employeeId") String employeeIdParam,
            @PathVariable("accreditationId") String accreditationIdParam,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody(required = false) String rawBody,
            HttpServletRequest httpRequest
    ) {
        return updateEmployeeCertificationValidityInternal(employeeIdParam, accreditationIdParam, idempotencyKeyHeader, rawBody, "PUT", httpRequest);
    }

    private ResponseEntity<?> updateEmployeeCertificationValidityInternal(
            String employeeIdParam,
            String accreditationIdParam,
            String idempotencyKeyHeader,
            String rawBody,
            String httpMethod,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!isAdmin(identity)) {
            return accessDeniedResponse(httpRequest, "Solo administradores pueden modificar vigencias de acreditaciones.");
        }

        UUID employeeId = parseUuid(employeeIdParam);
        if (employeeId == null) {
            return validationFailedResponse(httpRequest, "El identificador de colaborador debe ser un UUID válido.");
        }

        UUID accreditationId = parseUuid(accreditationIdParam);
        if (accreditationId == null) {
            return validationFailedResponse(httpRequest, "El identificador de acreditación debe ser un UUID válido.");
        }

        UUID idempotencyKey = parseIdempotencyKey(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return validationFailedResponse(httpRequest, "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.");
        }

        if (rawBody == null || rawBody.isBlank()) {
            return validationFailedResponse(httpRequest, "El cuerpo de la petición es obligatorio.");
        }

        UpdateEmployeeCertificationValidityRequest req;
        try {
            req = objectMapper.readValue(rawBody, UpdateEmployeeCertificationValidityRequest.class);
        } catch (JacksonException e) {
            return validationFailedResponse(httpRequest, "Estructura JSON inválida.");
        }

        if (req.validFrom() == null) {
            return validationFailedResponse(httpRequest, "El campo validFrom es obligatorio.");
        }
        if (req.validUntil() != null && req.validUntil().isBefore(req.validFrom())) {
            return validationFailedResponse(httpRequest, "La fecha de fin de vigencia no puede ser anterior a la fecha de inicio.");
        }
        if (req.expectedLockVersion() == null || req.expectedLockVersion() < 0) {
            return validationFailedResponse(httpRequest, "El campo expectedLockVersion es obligatorio y debe ser mayor o igual a 0.");
        }

        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, employeeId.toString());
        BusinessFingerprintCalculator.appendField(sb, accreditationId.toString());
        BusinessFingerprintCalculator.appendField(sb, req.validFrom().toString());
        BusinessFingerprintCalculator.appendField(sb, req.validUntil() != null ? req.validUntil().toString() : "none");
        BusinessFingerprintCalculator.appendField(sb, String.valueOf(req.expectedLockVersion()));
        String canonicalPayload = sb.toString();

        EmployeeCertificationIdempotentCommand command = new EmployeeCertificationIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                httpMethod,
                "/api/v1/employees/" + employeeId + "/certifications/" + accreditationId + "/validity",
                canonicalPayload,
                false,
                objectMapper
        );

        Supplier<EmployeeCertificationExecutionResult> effect = () -> {
            try {
                EmployeeCertificationView view = updateValidityUseCase.execute(
                        identity.organizationId(),
                        employeeId,
                        accreditationId,
                        req.validFrom(),
                        req.validUntil(),
                        req.expectedLockVersion(),
                        identity.userId()
                );
                ComplianceImpact impact = complianceTrackingService != null
                        ? complianceTrackingService.evaluateEmployeeImpact(identity.organizationId(), employeeId)
                        : null;
                return new EmployeeCertificationExecutionResult.Success(EmployeeCertificationResponse.from(view, impact));
            } catch (EmployeeNotFoundException e) {
                return new EmployeeCertificationExecutionResult.EmployeeNotFound();
            } catch (EmployeeCertificationNotFoundException e) {
                return new EmployeeCertificationExecutionResult.AccreditationNotFound();
            } catch (EmployeeCertificationRevokedException e) {
                return new EmployeeCertificationExecutionResult.AlreadyRevoked();
            } catch (EmployeeCertificationOptimisticLockException e) {
                return new EmployeeCertificationExecutionResult.StaleVersion();
            } catch (EmployeeCertificationOverlapException e) {
                return new EmployeeCertificationExecutionResult.OverlapConflict();
            }
        };

        BusinessIdempotencyResult<EmployeeCertificationExecutionResult> result = executor.execute(command, effect);
        return renderIdempotencyResult(result, false, httpRequest);
    }

    // =========================================================================
    // 5. POST /api/v1/employees/{employeeId}/certifications/{accreditationId}/revoke
    // =========================================================================

    @PostMapping("/employees/{employeeId}/certifications/{accreditationId}/revoke")
    public ResponseEntity<?> revokeEmployeeCertification(
            @PathVariable("employeeId") String employeeIdParam,
            @PathVariable("accreditationId") String accreditationIdParam,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody(required = false) String rawBody,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!isAdmin(identity)) {
            return accessDeniedResponse(httpRequest, "Solo administradores pueden revocar acreditaciones de colaboradores.");
        }

        UUID employeeId = parseUuid(employeeIdParam);
        if (employeeId == null) {
            return validationFailedResponse(httpRequest, "El identificador de colaborador debe ser un UUID válido.");
        }

        UUID accreditationId = parseUuid(accreditationIdParam);
        if (accreditationId == null) {
            return validationFailedResponse(httpRequest, "El identificador de acreditación debe ser un UUID válido.");
        }

        UUID idempotencyKey = parseIdempotencyKey(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return validationFailedResponse(httpRequest, "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.");
        }

        if (rawBody == null || rawBody.isBlank()) {
            return validationFailedResponse(httpRequest, "El cuerpo de la petición es obligatorio.");
        }

        RevokeEmployeeCertificationRequest req;
        try {
            req = objectMapper.readValue(rawBody, RevokeEmployeeCertificationRequest.class);
        } catch (JacksonException e) {
            return validationFailedResponse(httpRequest, "Estructura JSON inválida.");
        }

        if (req.reason() == null || req.reason().trim().isEmpty()) {
            return validationFailedResponse(httpRequest, "El motivo de revocación (reason) es obligatorio.");
        }
        if (req.reason().trim().length() > 255) {
            return validationFailedResponse(httpRequest, "El motivo de revocación no puede superar los 255 caracteres.");
        }
        if (req.expectedLockVersion() == null || req.expectedLockVersion() < 0) {
            return validationFailedResponse(httpRequest, "El campo expectedLockVersion es obligatorio y debe ser mayor o igual a 0.");
        }

        String trimmedReason = req.reason().trim();

        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, employeeId.toString());
        BusinessFingerprintCalculator.appendField(sb, accreditationId.toString());
        BusinessFingerprintCalculator.appendField(sb, trimmedReason);
        BusinessFingerprintCalculator.appendField(sb, String.valueOf(req.expectedLockVersion()));
        String canonicalPayload = sb.toString();

        EmployeeCertificationIdempotentCommand command = new EmployeeCertificationIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                "/api/v1/employees/" + employeeId + "/certifications/" + accreditationId + "/revoke",
                canonicalPayload,
                false,
                objectMapper
        );

        Supplier<EmployeeCertificationExecutionResult> effect = () -> {
            try {
                EmployeeCertificationView view = revokeUseCase.execute(
                        identity.organizationId(),
                        employeeId,
                        accreditationId,
                        trimmedReason,
                        req.expectedLockVersion(),
                        identity.userId()
                );
                ComplianceImpact impact = complianceTrackingService != null
                        ? complianceTrackingService.evaluateEmployeeImpact(identity.organizationId(), employeeId)
                        : null;
                return new EmployeeCertificationExecutionResult.Success(EmployeeCertificationResponse.from(view, impact));
            } catch (EmployeeNotFoundException e) {
                return new EmployeeCertificationExecutionResult.EmployeeNotFound();
            } catch (EmployeeCertificationNotFoundException e) {
                return new EmployeeCertificationExecutionResult.AccreditationNotFound();
            } catch (EmployeeCertificationRevokedException e) {
                return new EmployeeCertificationExecutionResult.AlreadyRevoked();
            } catch (EmployeeCertificationOptimisticLockException e) {
                return new EmployeeCertificationExecutionResult.StaleVersion();
            } catch (InvalidEmployeeCertificationDataException e) {
                return new EmployeeCertificationExecutionResult.AlreadyRevoked();
            }
        };

        BusinessIdempotencyResult<EmployeeCertificationExecutionResult> result = executor.execute(command, effect);
        return renderIdempotencyResult(result, false, httpRequest);
    }

    // =========================================================================
    // 6. GET /api/v1/my/certifications
    // =========================================================================

    @GetMapping("/my/certifications")
    public ResponseEntity<?> getMyCertifications(HttpServletRequest httpRequest) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (identity.employeeId() == null) {
            return problemResponse(
                    HttpStatus.BAD_REQUEST,
                    "/problems/employee-link-required",
                    "Colaborador no vinculado",
                    "El usuario autenticado no tiene un perfil de colaborador vinculado.",
                    "EMPLOYEE_LINK_REQUIRED",
                    httpRequest
            );
        }

        List<EmployeeCertificationView> views = getMyCertificationsUseCase.execute(
                identity.organizationId(),
                identity.employeeId()
        );

        List<EmployeeCertificationResponse> responses = views.stream()
                .map(EmployeeCertificationResponse::from)
                .toList();

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(responses);
    }

    // =========================================================================
    // Helpers de Renderizado y Respuestas RFC 9457
    // =========================================================================

    private ResponseEntity<?> renderIdempotencyResult(
            BusinessIdempotencyResult<EmployeeCertificationExecutionResult> result,
            boolean isCreate,
            HttpServletRequest request
    ) {
        EmployeeCertificationExecutionResult value;
        boolean isReplay = false;
        if (result instanceof BusinessIdempotencyResult.Proceed(var execResult)) {
            value = execResult;
        } else if (result instanceof BusinessIdempotencyResult.Replay(var execResult)) {
            value = execResult;
            isReplay = true;
        } else if (result instanceof BusinessIdempotencyResult.KeyReused) {
            return problemResponse(
                    HttpStatus.CONFLICT,
                    "/problems/idempotency-key-reused",
                    "Clave de idempotencia reutilizada",
                    "La clave de idempotencia ya fue utilizada con una petición diferente.",
                    "IDEMPOTENCY_KEY_REUSED",
                    request
            );
        } else if (result instanceof BusinessIdempotencyResult.Expired) {
            return problemResponse(
                    HttpStatus.CONFLICT,
                    "/problems/idempotency-key-expired",
                    "Clave de idempotencia expirada",
                    "La clave de idempotencia ha expirado.",
                    "IDEMPOTENCY_KEY_EXPIRED",
                    request
            );
        } else {
            return internalErrorResponse(request);
        }

        if (value instanceof EmployeeCertificationExecutionResult.Success(var cert)) {
            var builder = ResponseEntity.status(isCreate ? HttpStatus.CREATED : HttpStatus.OK)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store");
            if (isReplay) {
                builder.header("Idempotency-Replayed", "true");
            }
            return builder.contentType(MediaType.APPLICATION_JSON).body(cert);
        } else if (value instanceof EmployeeCertificationExecutionResult.EmployeeNotFound) {
            return employeeNotFoundResponse(request);
        } else if (value instanceof EmployeeCertificationExecutionResult.CertificationNotFound) {
            return notFoundResponse(request, "/problems/certification-not-found", "Certificación no encontrada",
                    "La certificación solicitada no existe o no pertenece a la organización.", "CERTIFICATION_NOT_FOUND");
        } else if (value instanceof EmployeeCertificationExecutionResult.AccreditationNotFound) {
            return accreditationNotFoundResponse(request);
        } else if (value instanceof EmployeeCertificationExecutionResult.CertificationInactive(var code)) {
            var builder = ResponseEntity.status(HttpStatus.CONFLICT)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store");
            if (isReplay) {
                builder.header("Idempotency-Replayed", "true");
            }
            return builder.contentType(PROBLEM_JSON_MEDIA_TYPE).body(new ProblemDetailDto(
                    "/problems/certification-inactive",
                    "Certificación inactiva",
                    HttpStatus.CONFLICT.value(),
                    "No se puede otorgar la certificación inactiva: " + code,
                    request.getRequestURI(),
                    "CERTIFICATION_INACTIVE",
                    UUID.randomUUID().toString(),
                    List.of()
            ));
        } else if (value instanceof EmployeeCertificationExecutionResult.AlreadyRevoked) {
            var builder = ResponseEntity.status(HttpStatus.CONFLICT)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store");
            if (isReplay) {
                builder.header("Idempotency-Replayed", "true");
            }
            return builder.contentType(PROBLEM_JSON_MEDIA_TYPE).body(new ProblemDetailDto(
                    "/problems/employee-certification-revoked",
                    "Acreditación revocada",
                    HttpStatus.CONFLICT.value(),
                    "La acreditación ya se encuentra revocada y no admite modificaciones.",
                    request.getRequestURI(),
                    "EMPLOYEE_CERTIFICATION_REVOKED",
                    UUID.randomUUID().toString(),
                    List.of()
            ));
        } else if (value instanceof EmployeeCertificationExecutionResult.StaleVersion) {
            var builder = ResponseEntity.status(HttpStatus.CONFLICT)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store");
            if (isReplay) {
                builder.header("Idempotency-Replayed", "true");
            }
            return builder.contentType(PROBLEM_JSON_MEDIA_TYPE).body(new ProblemDetailDto(
                    "/problems/concurrent-modification",
                    "Conflicto de concurrencia",
                    HttpStatus.CONFLICT.value(),
                    "La acreditación fue modificada por otra operación concurrente.",
                    request.getRequestURI(),
                    "CONCURRENT_MODIFICATION",
                    UUID.randomUUID().toString(),
                    List.of()
            ));
        } else if (value instanceof EmployeeCertificationExecutionResult.OverlapConflict) {
            var builder = ResponseEntity.status(HttpStatus.CONFLICT)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store");
            if (isReplay) {
                builder.header("Idempotency-Replayed", "true");
            }
            return builder.contentType(PROBLEM_JSON_MEDIA_TYPE).body(new ProblemDetailDto(
                    "/problems/employee-certification-overlap",
                    "Solapamiento de vigencia",
                    HttpStatus.CONFLICT.value(),
                    "El periodo de vigencia propuesto se solapa con otra acreditación activa del colaborador.",
                    request.getRequestURI(),
                    "EMPLOYEE_CERTIFICATION_OVERLAP",
                    UUID.randomUUID().toString(),
                    List.of()
            ));
        }
        return internalErrorResponse(request);
    }

    private Optional<AuthenticatedIdentity> getAuthenticatedIdentity() {
        Authentication auth = securityContextHolderStrategy.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedIdentity identity) {
            return Optional.of(identity);
        }
        return Optional.empty();
    }

    private boolean isAdmin(AuthenticatedIdentity identity) {
        return "ROLE_ADMINISTRADOR".equals(identity.role()) || "ADMINISTRADOR".equals(identity.role());
    }

    private UUID parseUuid(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private UUID parseIdempotencyKey(String header) {
        return parseUuid(header);
    }

    private ResponseEntity<?> sessionRequiredResponse(HttpServletRequest request) {
        return problemResponse(
                HttpStatus.UNAUTHORIZED,
                "/problems/session-required",
                "Sesión requerida",
                "No existe sesión activa. Inicia sesión para continuar.",
                "SESSION_REQUIRED",
                request
        );
    }

    private ResponseEntity<?> accessDeniedResponse(HttpServletRequest request, String detail) {
        return problemResponse(
                HttpStatus.FORBIDDEN,
                "/problems/access-denied",
                "Acceso denegado",
                detail != null ? detail : "No tienes los permisos necesarios para realizar esta acción.",
                "ACCESS_DENIED",
                request
        );
    }

    private ResponseEntity<?> employeeNotFoundResponse(HttpServletRequest request) {
        return notFoundResponse(request, "/problems/employee-not-found", "Colaborador no encontrado",
                "El colaborador solicitado no existe o no pertenece a la organización.", "EMPLOYEE_NOT_FOUND");
    }

    private ResponseEntity<?> accreditationNotFoundResponse(HttpServletRequest request) {
        return notFoundResponse(request, "/problems/resource-not-found", "Acreditación no encontrada",
                "La acreditación solicitada no existe o no pertenece al colaborador.", "EMPLOYEE_CERTIFICATION_NOT_FOUND");
    }

    private ResponseEntity<?> notFoundResponse(HttpServletRequest request, String type, String title, String detail, String code) {
        return problemResponse(
                HttpStatus.NOT_FOUND,
                type,
                title,
                detail,
                code,
                request
        );
    }

    private ResponseEntity<?> validationFailedResponse(HttpServletRequest request, String detail) {
        return problemResponse(
                HttpStatus.BAD_REQUEST,
                "/problems/validation-failed",
                "Validación fallida",
                detail,
                "VALIDATION_FAILED",
                request
        );
    }

    private ResponseEntity<?> problemResponse(
            HttpStatus status,
            String type,
            String title,
            String detail,
            String code,
            HttpServletRequest request
    ) {
        ProblemDetailDto problem = new ProblemDetailDto(
                type,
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
                .body(problem);
    }

    private ResponseEntity<?> internalErrorResponse(HttpServletRequest request) {
        return problemResponse(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "/problems/internal-error",
                "Error interno del servidor",
                "Ocurrió un error inesperado al procesar la operación.",
                "INTERNAL_ERROR",
                request
        );
    }
}
