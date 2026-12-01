package com.turnoshift.attendance.infrastructure.web;

import com.turnoshift.attendance.application.ApplyAttendanceCorrectionUseCase;
import com.turnoshift.attendance.application.CreateAttendanceCorrectionRequestUseCase;
import com.turnoshift.attendance.application.GetAttendanceRecordByIdUseCase;
import com.turnoshift.attendance.application.GetAttendanceRecordCorrectionHistoryUseCase;
import com.turnoshift.attendance.application.GetMyAttendanceCorrectionRequestsUseCase;
import com.turnoshift.attendance.application.GetOrganizationAttendanceCorrectionRequestsUseCase;
import com.turnoshift.attendance.application.ReviewAttendanceCorrectionRequestUseCase;
import com.turnoshift.attendance.domain.AttendanceCorrectionRequest;
import com.turnoshift.attendance.domain.AttendanceCorrectionRequestStatus;
import com.turnoshift.attendance.domain.AttendanceCorrectionRequestWithDetails;
import com.turnoshift.attendance.domain.AttendanceCorrectionTargetField;
import com.turnoshift.attendance.domain.AttendanceRecordCorrectionLog;
import com.turnoshift.attendance.domain.exceptions.AttendanceBreakConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceBreakNotFoundException;
import com.turnoshift.attendance.domain.exceptions.AttendanceCorrectionRequestConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceCorrectionRequestNotFoundException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordChronologyException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotFoundException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotOwnedException;
import com.turnoshift.attendance.domain.exceptions.BreakOutsideAttendanceBoundsException;
import com.turnoshift.attendance.domain.exceptions.InvalidAttendanceCorrectionRequestException;
import com.turnoshift.attendance.domain.exceptions.SelfCorrectionApplicationForbiddenException;
import com.turnoshift.attendance.infrastructure.idempotency.ApplyAttendanceCorrectionIdempotentCommand;
import com.turnoshift.attendance.infrastructure.idempotency.AttendanceCorrectionIdempotentCommand;
import com.turnoshift.attendance.infrastructure.web.dto.ApplyAttendanceCorrectionDto;
import com.turnoshift.attendance.infrastructure.web.dto.AttendanceCorrectionApplicationResponse;
import com.turnoshift.attendance.infrastructure.web.dto.AttendanceCorrectionRequestResponse;
import com.turnoshift.attendance.infrastructure.web.dto.AttendanceRecordCorrectionLogResponse;
import com.turnoshift.attendance.infrastructure.web.dto.AttendanceRecordResponse;
import com.turnoshift.attendance.infrastructure.web.dto.CreateAttendanceCorrectionRequestDto;
import com.turnoshift.attendance.infrastructure.web.dto.ReviewAttendanceCorrectionRequestDto;
import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.schedule.domain.ports.EmployeeLinkRequiredException;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import com.turnoshift.security.idempotency.BusinessIdempotencyResult;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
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

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Controlador REST para solicitudes de revisión y corrección de asistencia.
 *
 * <p>Permite a los colaboradores solicitar la revisión de registros de jornada propios,
 * indicando el motivo y fecha/hora propuesta opcional proyectada en la zona horaria institucional.
 * Permite a Supervisores y Administradores consultar las solicitudes y marcarlas como revisadas o rechazadas.
 */
@RestController
public class AttendanceCorrectionRequestController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json;charset=UTF-8");

    private final CreateAttendanceCorrectionRequestUseCase createUseCase;
    private final GetMyAttendanceCorrectionRequestsUseCase getMyRequestsUseCase;
    private final GetOrganizationAttendanceCorrectionRequestsUseCase getOrgRequestsUseCase;
    private final ReviewAttendanceCorrectionRequestUseCase reviewUseCase;
    private final ApplyAttendanceCorrectionUseCase applyUseCase;
    private final GetAttendanceRecordCorrectionHistoryUseCase getHistoryUseCase;
    private final GetAttendanceRecordByIdUseCase getRecordByIdUseCase;
    private final BusinessIdempotentOperationExecutor idempotentExecutor;
    private final ObjectMapper objectMapper;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    @Autowired
    public AttendanceCorrectionRequestController(
            CreateAttendanceCorrectionRequestUseCase createUseCase,
            GetMyAttendanceCorrectionRequestsUseCase getMyRequestsUseCase,
            GetOrganizationAttendanceCorrectionRequestsUseCase getOrgRequestsUseCase,
            ReviewAttendanceCorrectionRequestUseCase reviewUseCase,
            ApplyAttendanceCorrectionUseCase applyUseCase,
            GetAttendanceRecordCorrectionHistoryUseCase getHistoryUseCase,
            GetAttendanceRecordByIdUseCase getRecordByIdUseCase,
            BusinessIdempotentOperationExecutor idempotentExecutor,
            ObjectMapper objectMapper
    ) {
        this.createUseCase = Objects.requireNonNull(createUseCase, "createUseCase no puede ser nulo");
        this.getMyRequestsUseCase = Objects.requireNonNull(getMyRequestsUseCase, "getMyRequestsUseCase no puede ser nulo");
        this.getOrgRequestsUseCase = Objects.requireNonNull(getOrgRequestsUseCase, "getOrgRequestsUseCase no puede ser nulo");
        this.reviewUseCase = Objects.requireNonNull(reviewUseCase, "reviewUseCase no puede ser nulo");
        this.applyUseCase = Objects.requireNonNull(applyUseCase, "applyUseCase no puede ser nulo");
        this.getHistoryUseCase = Objects.requireNonNull(getHistoryUseCase, "getHistoryUseCase no puede ser nulo");
        this.getRecordByIdUseCase = getRecordByIdUseCase;
        this.idempotentExecutor = Objects.requireNonNull(idempotentExecutor, "idempotentExecutor no puede ser nulo");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
    }

    public AttendanceCorrectionRequestController(
            CreateAttendanceCorrectionRequestUseCase createUseCase,
            GetMyAttendanceCorrectionRequestsUseCase getMyRequestsUseCase,
            GetOrganizationAttendanceCorrectionRequestsUseCase getOrgRequestsUseCase,
            ReviewAttendanceCorrectionRequestUseCase reviewUseCase,
            ApplyAttendanceCorrectionUseCase applyUseCase,
            GetAttendanceRecordCorrectionHistoryUseCase getHistoryUseCase,
            BusinessIdempotentOperationExecutor idempotentExecutor,
            ObjectMapper objectMapper
    ) {
        this(createUseCase, getMyRequestsUseCase, getOrgRequestsUseCase, reviewUseCase, applyUseCase,
                getHistoryUseCase, null, idempotentExecutor, objectMapper);
    }

    private Optional<AuthenticatedIdentity> getAuthenticatedIdentity() {
        Authentication auth = securityContextHolderStrategy.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof AuthenticatedIdentity identity) {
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

    private ZoneId resolveZoneId(AuthenticatedIdentity identity) {
        if (identity.organizationTimeZone() != null && !identity.organizationTimeZone().isBlank()) {
            try {
                return ZoneId.of(identity.organizationTimeZone());
            } catch (Exception ignored) {
            }
        }
        return ZoneId.of("UTC");
    }

    private Instant parseProposedDateTime(String str, ZoneId zoneId) {
        if (str == null || str.isBlank()) {
            return null;
        }
        String trimmed = str.trim();
        try {
            return OffsetDateTime.parse(trimmed).toInstant();
        } catch (DateTimeParseException ignored) {
        }
        try {
            return Instant.parse(trimmed);
        } catch (DateTimeParseException ignored) {
        }
        try {
            return LocalDateTime.parse(trimmed).atZone(zoneId).toInstant();
        } catch (DateTimeParseException ignored) {
        }
        try {
            DateTimeFormatter dtf = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
            return LocalDateTime.parse(trimmed, dtf).atZone(zoneId).toInstant();
        } catch (DateTimeParseException ignored) {
        }
        throw new InvalidAttendanceCorrectionRequestException(
                "La fecha y hora propuesta debe tener formato ISO-8601 o YYYY-MM-DDTHH:mm."
        );
    }

    private <T> ResponseEntity<?> renderIdempotencyResult(
            BusinessIdempotencyResult<T> result,
            int successStatus,
            HttpServletRequest httpRequest
    ) {
        if (result instanceof BusinessIdempotencyResult.Proceed(var resp)) {
            return ResponseEntity.status(successStatus)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(resp);
        } else if (result instanceof BusinessIdempotencyResult.Replay(var resp)) {
            return ResponseEntity.status(successStatus)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .header("Idempotency-Replayed", "true")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(resp);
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

    // ─────────────────────────────────────────────────────────────────────────────
    // 1. COLABORADOR: CREAR SOLICITUD DE CORRECCIÓN
    // ─────────────────────────────────────────────────────────────────────────────

    @PostMapping({"/api/v1/attendance/correction-requests", "/api/v1/me/attendance/correction-requests"})
    public ResponseEntity<?> createCorrectionRequest(
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody CreateAttendanceCorrectionRequestDto dto,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para solicitar revisión de asistencia debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (identity.employeeId() == null) {
            throw new EmployeeLinkRequiredException("La cuenta debe estar vinculada a un colaborador para solicitar revisiones de asistencia.");
        }

        UUID idempotencyKey = parseUuid(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-idempotency-key",
                    "Cabecera inválida", "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.",
                    "INVALID_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        if (dto == null || dto.attendanceRecordId() == null) {
            throw new InvalidAttendanceCorrectionRequestException("El identificador del registro de asistencia es obligatorio.");
        }

        if (dto.targetField() == null || dto.targetField().isBlank()) {
            throw new InvalidAttendanceCorrectionRequestException("Debe indicar el campo a revisar (ENTRADA, SALIDA o PAUSA).");
        }

        AttendanceCorrectionTargetField targetField;
        try {
            targetField = AttendanceCorrectionTargetField.valueOf(dto.targetField().trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new InvalidAttendanceCorrectionRequestException("El campo a revisar debe ser ENTRADA, SALIDA, PAUSA_AGREGAR, PAUSA_INICIO, PAUSA_FIN o PAUSA_ANULAR.");
        }

        if (dto.reason() == null || dto.reason().isBlank()) {
            throw new InvalidAttendanceCorrectionRequestException("El motivo de la solicitud es obligatorio.");
        }

        ZoneId zone = resolveZoneId(identity);
        Instant proposedInstant = parseProposedDateTime(dto.proposedDateTime(), zone);
        Instant proposedBreakEndInstant = parseProposedDateTime(dto.proposedBreakEnd(), zone);

        String canonicalPayload = AttendanceCorrectionIdempotentCommand.buildCreateCanonicalPayload(
                dto.attendanceRecordId(),
                targetField.name(),
                dto.proposedDateTime(),
                dto.reason(),
                dto.attendanceBreakId(),
                dto.breakType(),
                dto.proposedBreakEnd()
        );

        AttendanceCorrectionIdempotentCommand command = new AttendanceCorrectionIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                "/api/v1/attendance/correction-requests",
                canonicalPayload,
                HttpStatus.CREATED.value(),
                objectMapper
        );

        BusinessIdempotencyResult<AttendanceCorrectionRequestResponse> result = idempotentExecutor.execute(command, () -> {
            AttendanceCorrectionRequest created = createUseCase.execute(
                    identity.organizationId(),
                    identity.employeeId(),
                    dto.attendanceRecordId(),
                    targetField,
                    proposedInstant,
                    dto.reason(),
                    identity.userId(),
                    dto.attendanceBreakId(),
                    dto.breakType(),
                    proposedBreakEndInstant
            );
            return AttendanceCorrectionRequestResponse.fromDomain(created);
        });

        return renderIdempotencyResult(result, HttpStatus.CREATED.value(), httpRequest);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // 2. COLABORADOR: CONSULTAR SOLICITUDES PROPIAS
    // ─────────────────────────────────────────────────────────────────────────────

    @GetMapping({"/api/v1/attendance/my/correction-requests", "/api/v1/me/attendance/correction-requests"})
    public ResponseEntity<?> getMyCorrectionRequests(HttpServletRequest httpRequest) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para consultar solicitudes debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (identity.employeeId() == null) {
            throw new EmployeeLinkRequiredException("La cuenta debe estar vinculada a un colaborador para consultar solicitudes.");
        }

        List<AttendanceCorrectionRequestWithDetails> requests = getMyRequestsUseCase.execute(
                identity.organizationId(),
                identity.employeeId()
        );

        List<AttendanceCorrectionRequestResponse> response = requests.stream()
                .map(AttendanceCorrectionRequestResponse::fromDetails)
                .toList();

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(response);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // 3. ADMINISTRADOR Y SUPERVISOR: CONSULTA ORGANIZACIONAL
    // ─────────────────────────────────────────────────────────────────────────────

    @GetMapping("/api/v1/attendance/correction-requests")
    public ResponseEntity<?> getOrganizationCorrectionRequests(
            @RequestParam(name = "employeeId", required = false) UUID employeeId,
            @RequestParam(name = "status", required = false) String statusStr,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para consultar solicitudes organizacionales debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        boolean isSupervisorOrAdmin = "SUPERVISOR".equalsIgnoreCase(identity.role())
                || "ADMINISTRADOR".equalsIgnoreCase(identity.role());

        if (!isSupervisorOrAdmin) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo supervisores y administradores pueden consultar las solicitudes de corrección de la organización.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        AttendanceCorrectionRequestStatus status = null;
        if (statusStr != null && !statusStr.isBlank()) {
            try {
                status = AttendanceCorrectionRequestStatus.valueOf(statusStr.trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-status",
                        "Estado inválido", "El estado debe ser PENDIENTE, REVISADA o RECHAZADA.",
                        "INVALID_STATUS", httpRequest.getRequestURI());
            }
        }

        List<AttendanceCorrectionRequestWithDetails> requests = getOrgRequestsUseCase.execute(
                identity.organizationId(),
                employeeId,
                status
        );

        List<AttendanceCorrectionRequestResponse> response = requests.stream()
                .map(AttendanceCorrectionRequestResponse::fromDetails)
                .toList();

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(response);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // 4. ADMINISTRADOR Y SUPERVISOR: MARCAR COMO REVISADA
    // ─────────────────────────────────────────────────────────────────────────────

    @PostMapping("/api/v1/attendance/correction-requests/{id}/review")
    public ResponseEntity<?> markAsReviewed(
            @PathVariable("id") UUID id,
            @RequestBody(required = false) ReviewAttendanceCorrectionRequestDto dto,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para revisar solicitudes debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        boolean isSupervisorOrAdmin = "SUPERVISOR".equalsIgnoreCase(identity.role())
                || "ADMINISTRADOR".equalsIgnoreCase(identity.role());

        if (!isSupervisorOrAdmin) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo supervisores y administradores pueden marcar solicitudes como revisadas.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        String comment = dto != null ? dto.comment() : null;
        AttendanceCorrectionRequest updated = reviewUseCase.execute(
                identity.organizationId(),
                id,
                identity.userId(),
                true,
                comment
        );

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(AttendanceCorrectionRequestResponse.fromDomain(updated));
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // 5. ADMINISTRADOR Y SUPERVISOR: MARCAR COMO RECHAZADA
    // ─────────────────────────────────────────────────────────────────────────────

    @PostMapping("/api/v1/attendance/correction-requests/{id}/reject")
    public ResponseEntity<?> markAsRejected(
            @PathVariable("id") UUID id,
            @RequestBody(required = false) ReviewAttendanceCorrectionRequestDto dto,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para rechazar solicitudes debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        boolean isSupervisorOrAdmin = "SUPERVISOR".equalsIgnoreCase(identity.role())
                || "ADMINISTRADOR".equalsIgnoreCase(identity.role());

        if (!isSupervisorOrAdmin) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo supervisores y administradores pueden rechazar solicitudes.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        String comment = dto != null ? dto.comment() : null;
        AttendanceCorrectionRequest updated = reviewUseCase.execute(
                identity.organizationId(),
                id,
                identity.userId(),
                false,
                comment
        );

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(AttendanceCorrectionRequestResponse.fromDomain(updated));
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // 6. ADMINISTRADOR Y SUPERVISOR: APLICAR CORRECCIÓN
    // ─────────────────────────────────────────────────────────────────────────────

    @PostMapping("/api/v1/attendance/correction-requests/{id}/apply")
    public ResponseEntity<?> applyCorrection(
            @PathVariable("id") UUID id,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody ApplyAttendanceCorrectionDto dto,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para aplicar correcciones debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        boolean isSupervisorOrAdmin = "SUPERVISOR".equalsIgnoreCase(identity.role())
                || "ADMINISTRADOR".equalsIgnoreCase(identity.role());

        if (!isSupervisorOrAdmin) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo supervisores y administradores pueden aplicar correcciones sobre jornadas de asistencia.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        UUID idempotencyKey = parseUuid(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-idempotency-key",
                    "Cabecera inválida", "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.",
                    "INVALID_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        if (dto == null || dto.targetField() == null) {
            throw new InvalidAttendanceCorrectionRequestException("El campo a corregir es obligatorio.");
        }
        if (dto.targetField() != AttendanceCorrectionTargetField.PAUSA_ANULAR && dto.newInstant() == null) {
            throw new InvalidAttendanceCorrectionRequestException("El campo a corregir y el nuevo instante son obligatorios.");
        }

        if (dto.reason() == null || dto.reason().trim().length() < 3) {
            throw new InvalidAttendanceCorrectionRequestException("El motivo de aplicación debe contener al menos 3 caracteres.");
        }

        if (dto.targetField() == AttendanceCorrectionTargetField.PAUSA_INICIO
                || dto.targetField() == AttendanceCorrectionTargetField.PAUSA_FIN
                || dto.targetField() == AttendanceCorrectionTargetField.PAUSA_ANULAR) {
            if (dto.expectedBreakLockVersion() == null || dto.expectedBreakLockVersion() < 0) {
                throw new InvalidAttendanceCorrectionRequestException("La versión esperada de la pausa (expectedBreakLockVersion) es obligatoria para corregir o anular una pausa.");
            }
        }

        String canonicalPayload = ApplyAttendanceCorrectionIdempotentCommand.buildCanonicalPayload(
                id,
                dto.targetField().name(),
                dto.newInstant(),
                dto.reason(),
                dto.expectedRecordLockVersion(),
                dto.expectedRequestLockVersion(),
                dto.attendanceBreakId(),
                dto.expectedBreakLockVersion(),
                dto.newBreakEnd(),
                dto.breakType()
        );

        ApplyAttendanceCorrectionIdempotentCommand command = new ApplyAttendanceCorrectionIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                httpRequest.getRequestURI(),
                canonicalPayload,
                HttpStatus.OK.value(),
                objectMapper
        );

        BusinessIdempotencyResult<AttendanceCorrectionApplicationResponse> result = idempotentExecutor.execute(command, () -> {
            ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand appCommand =
                    new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                            identity.organizationId(),
                            id,
                            identity.userId(),
                            identity.employeeId(),
                            dto.targetField(),
                            dto.newInstant(),
                            dto.reason(),
                            dto.expectedRecordLockVersion(),
                            dto.expectedRequestLockVersion(),
                            dto.attendanceBreakId(),
                            dto.expectedBreakLockVersion(),
                            dto.newBreakEnd(),
                            dto.breakType()
                    );

            ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionResult res = applyUseCase.execute(appCommand);

            return new AttendanceCorrectionApplicationResponse(
                    AttendanceCorrectionRequestResponse.fromDomain(res.request()),
                    AttendanceRecordResponse.fromDomain(res.record()),
                    AttendanceRecordCorrectionLogResponse.fromDomain(res.log())
            );
        });

        return renderIdempotencyResult(result, HttpStatus.OK.value(), httpRequest);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // 7. HISTORIAL INMUTABLE DE CORRECCIONES DE UNA JORNADA
    // ─────────────────────────────────────────────────────────────────────────────

    @GetMapping("/api/v1/attendance/records/{id}/corrections")
    public ResponseEntity<?> getRecordCorrectionHistory(
            @PathVariable("id") UUID id,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para consultar el historial de correcciones debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        boolean isSupervisorOrAdmin = "SUPERVISOR".equalsIgnoreCase(identity.role())
                || "ADMINISTRADOR".equalsIgnoreCase(identity.role());

        List<AttendanceRecordCorrectionLog> logs = getHistoryUseCase.execute(
                identity.organizationId(),
                id,
                identity.employeeId(),
                isSupervisorOrAdmin
        );

        List<AttendanceRecordCorrectionLogResponse> response = logs.stream()
                .map(AttendanceRecordCorrectionLogResponse::fromDomain)
                .toList();

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(response);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // 8. CONSULTA DE JORNADA INDIVIDUAL AUTORIZADA POR ID (CON SUS PAUSAS)
    // ─────────────────────────────────────────────────────────────────────────────

    @GetMapping("/api/v1/attendance/records/{id}")
    public ResponseEntity<?> getAttendanceRecordById(
            @PathVariable("id") UUID id,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para consultar un registro de asistencia debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (getRecordByIdUseCase == null) {
            return buildProblem(HttpStatus.SERVICE_UNAVAILABLE, "/problems/service-unavailable",
                    "Servicio no disponible", "La consulta individual de jornadas no está configurada.",
                    "SERVICE_UNAVAILABLE", httpRequest.getRequestURI());
        }

        boolean isSupervisorOrAdmin = "SUPERVISOR".equalsIgnoreCase(identity.role())
                || "ADMINISTRADOR".equalsIgnoreCase(identity.role());

        com.turnoshift.attendance.domain.AttendanceRecord record = getRecordByIdUseCase.execute(
                identity.organizationId(),
                id,
                identity.employeeId(),
                isSupervisorOrAdmin
        );

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(AttendanceRecordResponse.fromDomain(record));
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // MANEJADORES DE EXCEPCIONES
    // ─────────────────────────────────────────────────────────────────────────────

    @ExceptionHandler(AttendanceRecordConflictException.class)
    public ResponseEntity<ProblemDetailDto> handleRecordConflict(HttpServletRequest request, AttendanceRecordConflictException ex) {
        return buildProblem(HttpStatus.CONFLICT, "/problems/attendance-record-conflict",
                "Conflicto en registro de jornada", ex.getMessage(), "RECORD_LOCK_CONFLICT", request.getRequestURI());
    }

    @ExceptionHandler(SelfCorrectionApplicationForbiddenException.class)
    public ResponseEntity<ProblemDetailDto> handleSelfApplicationForbidden(HttpServletRequest request, SelfCorrectionApplicationForbiddenException ex) {
        return buildProblem(HttpStatus.FORBIDDEN, "/problems/forbidden-self-application",
                "Auto-aplicación de corrección no permitida", ex.getMessage(), "FORBIDDEN_SELF_APPLICATION", request.getRequestURI());
    }

    @ExceptionHandler(AttendanceRecordChronologyException.class)
    public ResponseEntity<ProblemDetailDto> handleChronology(HttpServletRequest request, AttendanceRecordChronologyException ex) {
        return buildProblem(HttpStatus.BAD_REQUEST, "/problems/attendance-chronology-violation",
                "Violación cronológica de jornada", ex.getMessage(), "ATTENDANCE_CHRONOLOGY_VIOLATION", request.getRequestURI());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ProblemDetailDto> handleIllegalArgument(HttpServletRequest request, IllegalArgumentException ex) {
        return buildProblem(HttpStatus.BAD_REQUEST, "/problems/bad-request",
                "Petición inválida", ex.getMessage(), "INVALID_REQUEST", request.getRequestURI());
    }

    @ExceptionHandler(AttendanceRecordNotOwnedException.class)
    public ResponseEntity<ProblemDetailDto> handleNotOwned(HttpServletRequest request, AttendanceRecordNotOwnedException ex) {
        return buildProblem(HttpStatus.FORBIDDEN, "/problems/attendance-record-not-owned",
                "Registro no pertenece al colaborador", ex.getMessage(), "RECORD_NOT_OWNED", request.getRequestURI());
    }

    @ExceptionHandler(AttendanceCorrectionRequestNotFoundException.class)
    public ResponseEntity<ProblemDetailDto> handleNotFound(HttpServletRequest request, AttendanceCorrectionRequestNotFoundException ex) {
        return buildProblem(HttpStatus.NOT_FOUND, "/problems/attendance-correction-not-found",
                "Solicitud no encontrada", ex.getMessage(), "CORRECTION_REQUEST_NOT_FOUND", request.getRequestURI());
    }

    @ExceptionHandler(AttendanceCorrectionRequestConflictException.class)
    public ResponseEntity<ProblemDetailDto> handleConflict(HttpServletRequest request, AttendanceCorrectionRequestConflictException ex) {
        return buildProblem(HttpStatus.CONFLICT, "/problems/attendance-correction-conflict",
                "Conflicto de solicitud de corrección", ex.getMessage(), "CORRECTION_REQUEST_CONFLICT", request.getRequestURI());
    }

    @ExceptionHandler(InvalidAttendanceCorrectionRequestException.class)
    public ResponseEntity<ProblemDetailDto> handleInvalid(HttpServletRequest request, InvalidAttendanceCorrectionRequestException ex) {
        return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-attendance-correction-request",
                "Solicitud inválida", ex.getMessage(), "INVALID_CORRECTION_REQUEST", request.getRequestURI());
    }

    @ExceptionHandler(AttendanceRecordNotFoundException.class)
    public ResponseEntity<ProblemDetailDto> handleRecordNotFound(HttpServletRequest request, AttendanceRecordNotFoundException ex) {
        return buildProblem(HttpStatus.NOT_FOUND, "/problems/attendance-record-not-found",
                "Registro no encontrado", ex.getMessage(), "ATTENDANCE_RECORD_NOT_FOUND", request.getRequestURI());
    }

    @ExceptionHandler(EmployeeLinkRequiredException.class)
    public ResponseEntity<ProblemDetailDto> handleEmployeeLinkRequired(HttpServletRequest request, EmployeeLinkRequiredException ex) {
        return buildProblem(HttpStatus.FORBIDDEN, "/problems/employee-link-required",
                "Colaborador vinculado requerido", ex.getMessage(), "EMPLOYEE_LINK_REQUIRED", request.getRequestURI());
    }

    @ExceptionHandler(BreakOutsideAttendanceBoundsException.class)
    public ResponseEntity<ProblemDetailDto> handleBreakOutsideBounds(HttpServletRequest request, BreakOutsideAttendanceBoundsException ex) {
        return buildProblem(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/break-outside-attendance-bounds",
                "Pausa fuera de los límites de la jornada", ex.getMessage(), "BREAK_OUTSIDE_ATTENDANCE_BOUNDS", request.getRequestURI());
    }

    @ExceptionHandler(AttendanceBreakConflictException.class)
    public ResponseEntity<ProblemDetailDto> handleBreakConflict(HttpServletRequest request, AttendanceBreakConflictException ex) {
        return buildProblem(HttpStatus.CONFLICT, "/problems/attendance-break-conflict",
                "Conflicto en registro de pausa", ex.getMessage(), "BREAK_LOCK_CONFLICT", request.getRequestURI());
    }

    @ExceptionHandler(AttendanceBreakNotFoundException.class)
    public ResponseEntity<ProblemDetailDto> handleBreakNotFound(HttpServletRequest request, AttendanceBreakNotFoundException ex) {
        return buildProblem(HttpStatus.NOT_FOUND, "/problems/attendance-break-not-found",
                "Pausa de asistencia no encontrada", ex.getMessage(), "BREAK_NOT_FOUND", request.getRequestURI());
    }
}
