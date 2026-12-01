package com.turnoshift.certification.infrastructure.web;

import com.turnoshift.certification.application.AssignPositionCertificationRequirementsUseCase;
import com.turnoshift.certification.application.ChangeCertificationStatusUseCase;
import com.turnoshift.certification.application.ComplianceImpact;
import com.turnoshift.certification.application.CreateCertificationUseCase;
import com.turnoshift.certification.application.GetCertificationByIdUseCase;
import com.turnoshift.certification.application.GetCertificationsUseCase;
import com.turnoshift.certification.application.GetPositionCertificationRequirementsUseCase;
import com.turnoshift.certification.application.PositionCertificationRequirementsView;
import com.turnoshift.certification.application.PublishedComplianceTrackingService;
import com.turnoshift.certification.application.UpdateCertificationUseCase;
import com.turnoshift.certification.domain.Certification;
import com.turnoshift.certification.domain.CertificationCodeAlreadyExistsException;
import com.turnoshift.certification.domain.CertificationInactiveException;
import com.turnoshift.certification.domain.CertificationNotFoundException;
import com.turnoshift.certification.domain.CertificationOptimisticLockException;
import com.turnoshift.certification.domain.InvalidCertificationDataException;
import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import com.turnoshift.security.idempotency.BusinessFingerprintCalculator;
import com.turnoshift.security.idempotency.BusinessIdempotencyResult;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
import com.turnoshift.team.domain.PositionNotFoundException;
import com.turnoshift.team.domain.PositionOptimisticLockException;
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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Controlador REST para el catálogo de certificaciones y la asignación de requisitos
 * obligatorios por puesto de trabajo (Bloque 2 - Entrega 2.2).
 */
@RestController
public class CertificationController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json;charset=UTF-8");

    private final CreateCertificationUseCase createCertificationUseCase;
    private final GetCertificationsUseCase getCertificationsUseCase;
    private final GetCertificationByIdUseCase getCertificationByIdUseCase;
    private final UpdateCertificationUseCase updateCertificationUseCase;
    private final ChangeCertificationStatusUseCase changeCertificationStatusUseCase;
    private final GetPositionCertificationRequirementsUseCase getPositionRequirementsUseCase;
    private final AssignPositionCertificationRequirementsUseCase assignPositionRequirementsUseCase;
    private final PublishedComplianceTrackingService complianceTrackingService;
    private final BusinessIdempotentOperationExecutor executor;
    private final ObjectMapper objectMapper;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    @org.springframework.beans.factory.annotation.Autowired
    public CertificationController(
            CreateCertificationUseCase createCertificationUseCase,
            GetCertificationsUseCase getCertificationsUseCase,
            GetCertificationByIdUseCase getCertificationByIdUseCase,
            UpdateCertificationUseCase updateCertificationUseCase,
            ChangeCertificationStatusUseCase changeCertificationStatusUseCase,
            GetPositionCertificationRequirementsUseCase getPositionRequirementsUseCase,
            AssignPositionCertificationRequirementsUseCase assignPositionRequirementsUseCase,
            PublishedComplianceTrackingService complianceTrackingService,
            BusinessIdempotentOperationExecutor executor,
            ObjectMapper objectMapper
    ) {
        this.createCertificationUseCase = Objects.requireNonNull(createCertificationUseCase, "createCertificationUseCase no puede ser nulo");
        this.getCertificationsUseCase = Objects.requireNonNull(getCertificationsUseCase, "getCertificationsUseCase no puede ser nulo");
        this.getCertificationByIdUseCase = Objects.requireNonNull(getCertificationByIdUseCase, "getCertificationByIdUseCase no puede ser nulo");
        this.updateCertificationUseCase = Objects.requireNonNull(updateCertificationUseCase, "updateCertificationUseCase no puede ser nulo");
        this.changeCertificationStatusUseCase = Objects.requireNonNull(changeCertificationStatusUseCase, "changeCertificationStatusUseCase no puede ser nulo");
        this.getPositionRequirementsUseCase = Objects.requireNonNull(getPositionRequirementsUseCase, "getPositionRequirementsUseCase no puede ser nulo");
        this.assignPositionRequirementsUseCase = Objects.requireNonNull(assignPositionRequirementsUseCase, "assignPositionRequirementsUseCase no puede ser nulo");
        this.complianceTrackingService = complianceTrackingService;
        this.executor = Objects.requireNonNull(executor, "executor no puede ser nulo");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
    }

    public CertificationController(
            CreateCertificationUseCase createCertificationUseCase,
            GetCertificationsUseCase getCertificationsUseCase,
            GetCertificationByIdUseCase getCertificationByIdUseCase,
            UpdateCertificationUseCase updateCertificationUseCase,
            ChangeCertificationStatusUseCase changeCertificationStatusUseCase,
            GetPositionCertificationRequirementsUseCase getPositionRequirementsUseCase,
            AssignPositionCertificationRequirementsUseCase assignPositionRequirementsUseCase,
            BusinessIdempotentOperationExecutor executor,
            ObjectMapper objectMapper
    ) {
        this(createCertificationUseCase, getCertificationsUseCase, getCertificationByIdUseCase,
                updateCertificationUseCase, changeCertificationStatusUseCase, getPositionRequirementsUseCase,
                assignPositionRequirementsUseCase, null, executor, objectMapper);
    }

    // =========================================================================
    // 1. GET /api/v1/organization/certifications
    // =========================================================================

    @GetMapping("/api/v1/organization/certifications")
    public ResponseEntity<?> getCertifications(
            @RequestParam(name = "active", required = false) String activeParam,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!isAdmin(identity) && !isSupervisor(identity)) {
            return accessDeniedResponse(httpRequest, "Solo administradores o supervisores pueden consultar el catálogo de certificaciones.");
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

        List<Certification> certs = getCertificationsUseCase.execute(identity.organizationId(), activeFilter);
        List<CertificationResponse> response = certs.stream()
                .map(CertificationResponse::from)
                .toList();

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(response);
    }

    // =========================================================================
    // 2. GET /api/v1/organization/certifications/{certificationId}
    // =========================================================================

    @GetMapping("/api/v1/organization/certifications/{certificationId}")
    public ResponseEntity<?> getCertificationById(
            @PathVariable("certificationId") String certIdParam,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!isAdmin(identity) && !isSupervisor(identity)) {
            return accessDeniedResponse(httpRequest, "Solo administradores o supervisores pueden consultar certificaciones.");
        }

        UUID certId = parseUuid(certIdParam);
        if (certId == null) {
            return validationFailedResponse(httpRequest, "El identificador de certificación debe ser un UUID válido.");
        }

        try {
            Certification cert = getCertificationByIdUseCase.execute(identity.organizationId(), certId);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(CertificationResponse.from(cert));
        } catch (CertificationNotFoundException e) {
            return notFoundResponse(httpRequest, "La certificación solicitada no existe o no pertenece a la organización.");
        }
    }

    // =========================================================================
    // 3. POST /api/v1/organization/certifications
    // =========================================================================

    @PostMapping("/api/v1/organization/certifications")
    public ResponseEntity<?> createCertification(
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
            return accessDeniedResponse(httpRequest, "Solo los administradores pueden crear certificaciones en el catálogo.");
        }

        UUID idempotencyKey = parseIdempotencyKey(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return validationFailedResponse(httpRequest, "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.");
        }

        if (rawBody == null || rawBody.isBlank()) {
            return validationFailedResponse(httpRequest, "El cuerpo de la petición es obligatorio.");
        }

        CreateCertificationRequest req;
        try {
            req = objectMapper.readValue(rawBody, CreateCertificationRequest.class);
        } catch (JacksonException e) {
            return validationFailedResponse(httpRequest, "Estructura JSON inválida.");
        }

        String normalizedCode;
        String normalizedName;
        String normalizedDescription;
        try {
            normalizedCode = Certification.validateAndNormalizeCode(req.code());
            normalizedName = Certification.validateAndNormalizeName(req.name());
            normalizedDescription = Certification.normalizeDescription(req.description());
        } catch (InvalidCertificationDataException e) {
            return validationFailedResponse(httpRequest, e.getMessage());
        }

        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, normalizedCode);
        BusinessFingerprintCalculator.appendField(sb, normalizedName);
        BusinessFingerprintCalculator.appendField(sb, normalizedDescription != null ? normalizedDescription : "");
        String canonicalPayload = sb.toString();

        CertificationIdempotentCommand command = new CertificationIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                "/api/v1/organization/certifications",
                canonicalPayload,
                true,
                objectMapper
        );

        Supplier<CertificationExecutionResult> effect = () -> {
            try {
                Certification cert = createCertificationUseCase.execute(
                        identity.organizationId(),
                        normalizedCode,
                        normalizedName,
                        normalizedDescription
                );
                return new CertificationExecutionResult.Success(CertificationResponse.from(cert));
            } catch (CertificationCodeAlreadyExistsException e) {
                return new CertificationExecutionResult.CodeAlreadyExists(normalizedCode);
            } catch (CertificationNotFoundException e) {
                return new CertificationExecutionResult.NotFound();
            } catch (CertificationOptimisticLockException e) {
                return new CertificationExecutionResult.StaleVersion();
            }
        };

        BusinessIdempotencyResult<CertificationExecutionResult> result = executor.execute(command, effect);
        return renderCertificationResult(result, true, httpRequest);
    }

    // =========================================================================
    // 4. PUT /api/v1/organization/certifications/{certificationId}
    // =========================================================================

    @PutMapping("/api/v1/organization/certifications/{certificationId}")
    public ResponseEntity<?> updateCertification(
            @PathVariable("certificationId") String certIdParam,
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
            return accessDeniedResponse(httpRequest, "Solo los administradores pueden editar certificaciones del catálogo.");
        }

        UUID certId = parseUuid(certIdParam);
        if (certId == null) {
            return validationFailedResponse(httpRequest, "El identificador de certificación debe ser un UUID válido.");
        }

        UUID idempotencyKey = parseIdempotencyKey(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return validationFailedResponse(httpRequest, "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.");
        }

        if (rawBody == null || rawBody.isBlank()) {
            return validationFailedResponse(httpRequest, "El cuerpo de la petición es obligatorio.");
        }

        UpdateCertificationRequest req;
        try {
            req = objectMapper.readValue(rawBody, UpdateCertificationRequest.class);
        } catch (JacksonException e) {
            return validationFailedResponse(httpRequest, "Estructura JSON inválida.");
        }

        if (req.expectedLockVersion() == null || req.expectedLockVersion() < 0) {
            return validationFailedResponse(httpRequest, "El campo expectedLockVersion es obligatorio y debe ser mayor o igual a 0.");
        }

        String normalizedName;
        String normalizedDescription;
        try {
            normalizedName = Certification.validateAndNormalizeName(req.name());
            normalizedDescription = Certification.normalizeDescription(req.description());
        } catch (InvalidCertificationDataException e) {
            return validationFailedResponse(httpRequest, e.getMessage());
        }

        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, certId.toString());
        BusinessFingerprintCalculator.appendField(sb, normalizedName);
        BusinessFingerprintCalculator.appendField(sb, normalizedDescription != null ? normalizedDescription : "");
        BusinessFingerprintCalculator.appendField(sb, String.valueOf(req.expectedLockVersion()));
        String canonicalPayload = sb.toString();

        CertificationIdempotentCommand command = new CertificationIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "PUT",
                "/api/v1/organization/certifications/" + certId,
                canonicalPayload,
                false,
                objectMapper
        );

        Supplier<CertificationExecutionResult> effect = () -> {
            try {
                Certification cert = updateCertificationUseCase.execute(
                        identity.organizationId(),
                        certId,
                        normalizedName,
                        normalizedDescription,
                        req.expectedLockVersion()
                );
                return new CertificationExecutionResult.Success(CertificationResponse.from(cert));
            } catch (CertificationNotFoundException e) {
                return new CertificationExecutionResult.NotFound();
            } catch (CertificationOptimisticLockException e) {
                return new CertificationExecutionResult.StaleVersion();
            }
        };

        BusinessIdempotencyResult<CertificationExecutionResult> result = executor.execute(command, effect);
        return renderCertificationResult(result, false, httpRequest);
    }

    // =========================================================================
    // 5. PATCH /api/v1/organization/certifications/{certificationId}/status
    // =========================================================================

    @PatchMapping("/api/v1/organization/certifications/{certificationId}/status")
    public ResponseEntity<?> changeCertificationStatus(
            @PathVariable("certificationId") String certIdParam,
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
            return accessDeniedResponse(httpRequest, "Solo los administradores pueden activar o desactivar certificaciones.");
        }

        UUID certId = parseUuid(certIdParam);
        if (certId == null) {
            return validationFailedResponse(httpRequest, "El identificador de certificación debe ser un UUID válido.");
        }

        UUID idempotencyKey = parseIdempotencyKey(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return validationFailedResponse(httpRequest, "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.");
        }

        if (rawBody == null || rawBody.isBlank()) {
            return validationFailedResponse(httpRequest, "El cuerpo de la petición es obligatorio.");
        }

        ChangeCertificationStatusRequest req;
        try {
            req = objectMapper.readValue(rawBody, ChangeCertificationStatusRequest.class);
        } catch (JacksonException e) {
            return validationFailedResponse(httpRequest, "Estructura JSON inválida.");
        }

        if (req.isActive() == null) {
            return validationFailedResponse(httpRequest, "El campo isActive es obligatorio.");
        }
        if (req.expectedLockVersion() == null || req.expectedLockVersion() < 0) {
            return validationFailedResponse(httpRequest, "El campo expectedLockVersion es obligatorio y debe ser mayor o igual a 0.");
        }

        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, certId.toString());
        BusinessFingerprintCalculator.appendField(sb, String.valueOf(req.isActive()));
        BusinessFingerprintCalculator.appendField(sb, String.valueOf(req.expectedLockVersion()));
        String canonicalPayload = sb.toString();

        CertificationIdempotentCommand command = new CertificationIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "PATCH",
                "/api/v1/organization/certifications/" + certId + "/status",
                canonicalPayload,
                false,
                objectMapper
        );

        Supplier<CertificationExecutionResult> effect = () -> {
            try {
                Certification cert = changeCertificationStatusUseCase.execute(
                        identity.organizationId(),
                        certId,
                        req.isActive(),
                        req.expectedLockVersion()
                );
                ComplianceImpact impact = complianceTrackingService != null
                        ? complianceTrackingService.evaluateCertificationImpact(identity.organizationId(), certId)
                        : null;
                return new CertificationExecutionResult.Success(CertificationResponse.from(cert, impact));
            } catch (CertificationNotFoundException e) {
                return new CertificationExecutionResult.NotFound();
            } catch (CertificationOptimisticLockException e) {
                return new CertificationExecutionResult.StaleVersion();
            }
        };

        BusinessIdempotencyResult<CertificationExecutionResult> result = executor.execute(command, effect);
        return renderCertificationResult(result, false, httpRequest);
    }

    // =========================================================================
    // 6. GET /api/v1/organization/positions/{positionId}/certification-requirements
    // =========================================================================

    @GetMapping({
            "/api/v1/organization/positions/{positionId}/certification-requirements",
            "/api/v1/positions/{positionId}/certification-requirements"
    })
    public ResponseEntity<?> getPositionRequirements(
            @PathVariable("positionId") String positionIdParam,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!isAdmin(identity) && !isSupervisor(identity)) {
            return accessDeniedResponse(httpRequest, "Solo administradores o supervisores pueden consultar los requisitos por puesto.");
        }

        UUID positionId = parseUuid(positionIdParam);
        if (positionId == null) {
            return validationFailedResponse(httpRequest, "El identificador de puesto debe ser un UUID válido.");
        }

        try {
            PositionCertificationRequirementsView view = getPositionRequirementsUseCase.execute(
                    identity.organizationId(),
                    positionId
            );
            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(PositionCertificationRequirementsResponse.from(view));
        } catch (PositionNotFoundException e) {
            return notFoundResponse(httpRequest, "El puesto solicitado no existe o no pertenece a la organización.");
        }
    }

    // =========================================================================
    // 7. PUT /api/v1/organization/positions/{positionId}/certification-requirements
    // =========================================================================

    @PutMapping({
            "/api/v1/organization/positions/{positionId}/certification-requirements",
            "/api/v1/positions/{positionId}/certification-requirements"
    })
    public ResponseEntity<?> assignPositionRequirements(
            @PathVariable("positionId") String positionIdParam,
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
            return accessDeniedResponse(httpRequest, "Solo los administradores pueden gestionar los requisitos obligatorios de los puestos.");
        }

        UUID positionId = parseUuid(positionIdParam);
        if (positionId == null) {
            return validationFailedResponse(httpRequest, "El identificador de puesto debe ser un UUID válido.");
        }

        UUID idempotencyKey = parseIdempotencyKey(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return validationFailedResponse(httpRequest, "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.");
        }

        if (rawBody == null || rawBody.isBlank()) {
            return validationFailedResponse(httpRequest, "El cuerpo de la petición es obligatorio.");
        }

        AssignPositionCertificationRequirementsRequest req;
        try {
            req = objectMapper.readValue(rawBody, AssignPositionCertificationRequirementsRequest.class);
        } catch (JacksonException e) {
            return validationFailedResponse(httpRequest, "Estructura JSON inválida.");
        }

        if (req.expectedPositionLockVersion() == null || req.expectedPositionLockVersion() < 0) {
            return validationFailedResponse(httpRequest, "El campo expectedPositionLockVersion es obligatorio y debe ser mayor o igual a 0.");
        }

        Set<UUID> certIds = req.certificationIds() != null ? req.certificationIds() : Set.of();

        StringBuilder sb = new StringBuilder();
        BusinessFingerprintCalculator.appendField(sb, positionId.toString());
        BusinessFingerprintCalculator.appendField(sb, String.valueOf(req.expectedPositionLockVersion()));
        certIds.stream().sorted().forEach(id -> BusinessFingerprintCalculator.appendField(sb, id.toString()));
        String canonicalPayload = sb.toString();

        PositionRequirementsIdempotentCommand command = new PositionRequirementsIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "PUT",
                "/api/v1/organization/positions/" + positionId + "/certification-requirements",
                canonicalPayload,
                objectMapper
        );

        Supplier<PositionRequirementsExecutionResult> effect = () -> {
            try {
                PositionCertificationRequirementsView view = assignPositionRequirementsUseCase.execute(
                        identity.organizationId(),
                        positionId,
                        certIds,
                        req.expectedPositionLockVersion(),
                        identity.userId()
                );
                ComplianceImpact impact = complianceTrackingService != null
                        ? complianceTrackingService.evaluatePositionImpact(identity.organizationId(), positionId)
                        : null;
                return new PositionRequirementsExecutionResult.Success(PositionCertificationRequirementsResponse.from(view, impact));
            } catch (PositionNotFoundException e) {
                return new PositionRequirementsExecutionResult.PositionNotFound();
            } catch (PositionOptimisticLockException e) {
                return new PositionRequirementsExecutionResult.PositionStaleVersion();
            } catch (CertificationNotFoundException e) {
                return new PositionRequirementsExecutionResult.CertificationNotFound();
            } catch (CertificationInactiveException e) {
                return new PositionRequirementsExecutionResult.CertificationInactive(e.getCode());
            }
        };

        BusinessIdempotencyResult<PositionRequirementsExecutionResult> result = executor.execute(command, effect);
        return renderPositionRequirementsResult(result, httpRequest);
    }

    // =========================================================================
    // Helpers de Renderizado y Respuestas RFC 9457
    // =========================================================================

    private ResponseEntity<?> renderCertificationResult(
            BusinessIdempotencyResult<CertificationExecutionResult> result,
            boolean isCreate,
            HttpServletRequest request
    ) {
        CertificationExecutionResult value;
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

        if (value instanceof CertificationExecutionResult.Success(var cert)) {
            var builder = ResponseEntity.status(isCreate ? HttpStatus.CREATED : HttpStatus.OK)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store");
            if (isReplay) {
                builder.header("Idempotency-Replayed", "true");
            }
            return builder.contentType(MediaType.APPLICATION_JSON).body(cert);
        } else if (value instanceof CertificationExecutionResult.CodeAlreadyExists(var code)) {
            var builder = ResponseEntity.status(HttpStatus.CONFLICT)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store");
            if (isReplay) {
                builder.header("Idempotency-Replayed", "true");
            }
            return builder.contentType(PROBLEM_JSON_MEDIA_TYPE).body(new ProblemDetailDto(
                    "/problems/certification-code-already-exists",
                    "Código de certificación duplicado",
                    HttpStatus.CONFLICT.value(),
                    "El código de certificación ya existe en la organización.",
                    request.getRequestURI(),
                    "CERTIFICATION_CODE_ALREADY_EXISTS",
                    UUID.randomUUID().toString(),
                    List.of()
            ));
        } else if (value instanceof CertificationExecutionResult.NotFound) {
            return notFoundResponse(request, "La certificación solicitada no existe o no pertenece a la organización.");
        } else if (value instanceof CertificationExecutionResult.StaleVersion) {
            var builder = ResponseEntity.status(HttpStatus.CONFLICT)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store");
            if (isReplay) {
                builder.header("Idempotency-Replayed", "true");
            }
            return builder.contentType(PROBLEM_JSON_MEDIA_TYPE).body(new ProblemDetailDto(
                    "/problems/concurrent-modification",
                    "Conflicto de concurrencia",
                    HttpStatus.CONFLICT.value(),
                    "La certificación fue modificada por otra operación concurrente.",
                    request.getRequestURI(),
                    "CONCURRENT_MODIFICATION",
                    UUID.randomUUID().toString(),
                    List.of()
            ));
        }
        return internalErrorResponse(request);
    }

    private ResponseEntity<?> renderPositionRequirementsResult(
            BusinessIdempotencyResult<PositionRequirementsExecutionResult> result,
            HttpServletRequest request
    ) {
        PositionRequirementsExecutionResult value;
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

        if (value instanceof PositionRequirementsExecutionResult.Success(var reqs)) {
            var builder = ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store");
            if (isReplay) {
                builder.header("Idempotency-Replayed", "true");
            }
            return builder.contentType(MediaType.APPLICATION_JSON).body(reqs);
        } else if (value instanceof PositionRequirementsExecutionResult.PositionNotFound) {
            return notFoundResponse(request, "El puesto solicitado no existe o no pertenece a la organización.");
        } else if (value instanceof PositionRequirementsExecutionResult.PositionStaleVersion) {
            var builder = ResponseEntity.status(HttpStatus.CONFLICT)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store");
            if (isReplay) {
                builder.header("Idempotency-Replayed", "true");
            }
            return builder.contentType(PROBLEM_JSON_MEDIA_TYPE).body(new ProblemDetailDto(
                    "/problems/concurrent-modification",
                    "Conflicto de concurrencia",
                    HttpStatus.CONFLICT.value(),
                    "El puesto fue modificado por otra operación concurrente.",
                    request.getRequestURI(),
                    "CONCURRENT_MODIFICATION",
                    UUID.randomUUID().toString(),
                    List.of()
            ));
        } else if (value instanceof PositionRequirementsExecutionResult.CertificationNotFound) {
            return notFoundResponse(request, "Una o más certificaciones solicitadas no existen en la organización.");
        } else if (value instanceof PositionRequirementsExecutionResult.CertificationInactive(var code)) {
            var builder = ResponseEntity.status(HttpStatus.CONFLICT)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store");
            if (isReplay) {
                builder.header("Idempotency-Replayed", "true");
            }
            return builder.contentType(PROBLEM_JSON_MEDIA_TYPE).body(new ProblemDetailDto(
                    "/problems/certification-inactive",
                    "Certificación inactiva",
                    HttpStatus.CONFLICT.value(),
                    "No se puede exigir la certificación inactiva: " + code,
                    request.getRequestURI(),
                    "CERTIFICATION_INACTIVE",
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

    private UUID parseIdempotencyKey(String header) {
        if (header == null || header.isBlank()) return null;
        try {
            return UUID.fromString(header.trim());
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
            String code,
            HttpServletRequest request
    ) {
        ProblemDetailDto body = new ProblemDetailDto(
                type,
                title,
                status.value(),
                detail,
                request != null ? request.getRequestURI() : "",
                code,
                UUID.randomUUID().toString(),
                List.of()
        );
        return ResponseEntity.status(status)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .body(body);
    }
}
