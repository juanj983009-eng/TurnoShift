package com.turnoshift.attendance.infrastructure.web;

import com.turnoshift.attendance.application.BreakInUseCase;
import com.turnoshift.attendance.application.BreakOutUseCase;
import com.turnoshift.attendance.application.ClockInUseCase;
import com.turnoshift.attendance.application.ClockOutUseCase;
import com.turnoshift.attendance.application.GetAttendanceHoursReportUseCase;
import com.turnoshift.attendance.application.GetMyAttendanceRecordsUseCase;
import com.turnoshift.attendance.application.GetMyAttendanceStatusUseCase;
import com.turnoshift.attendance.application.GetOrganizationAttendanceRecordsUseCase;
import com.turnoshift.attendance.domain.AttendanceHoursEmployeeSummary;
import com.turnoshift.attendance.domain.AttendanceHoursGlobalSummary;
import com.turnoshift.attendance.domain.AttendanceHoursReport;
import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordBreak;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.AttendanceRecordWithEmployee;
import com.turnoshift.organization.application.SiteSecurityService;
import com.turnoshift.attendance.domain.AttendanceStatusView;
import com.turnoshift.attendance.domain.exceptions.AttendanceBreakConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceBreakNotFoundException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordChronologyException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotFoundException;
import com.turnoshift.attendance.domain.exceptions.InvalidAttendanceBreakTypeException;
import com.turnoshift.attendance.domain.exceptions.NoOpenAttendanceRecordException;
import com.turnoshift.attendance.domain.exceptions.NoOpenBreakException;
import com.turnoshift.attendance.domain.exceptions.OpenAttendanceRecordAlreadyExistsException;
import com.turnoshift.attendance.domain.exceptions.OpenBreakExistsException;
import com.turnoshift.attendance.infrastructure.excel.AttendanceExcelExporter;
import com.turnoshift.attendance.infrastructure.idempotency.AttendanceBreakIdempotentCommand;
import com.turnoshift.attendance.infrastructure.idempotency.AttendanceIdempotentCommand;
import com.turnoshift.attendance.infrastructure.web.dto.AttendanceBreakResponse;
import com.turnoshift.attendance.infrastructure.web.dto.AttendanceRecordResponse;
import com.turnoshift.attendance.infrastructure.web.dto.AttendanceRecordWithEmployeeResponse;
import com.turnoshift.attendance.infrastructure.web.dto.AttendanceStatusResponse;
import com.turnoshift.attendance.infrastructure.web.dto.BreakInRequest;
import com.turnoshift.attendance.infrastructure.web.dto.BreakOutRequest;
import com.turnoshift.attendance.infrastructure.web.dto.ClockOutRequest;
import com.turnoshift.attendance.infrastructure.web.dto.AttendanceOperationStatusResponse;
import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.ports.EmployeeLinkRequiredException;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import com.turnoshift.security.idempotency.BusinessApiOperationRecord;
import com.turnoshift.security.idempotency.BusinessIdempotencyRepository;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Controlador REST para el control básico de asistencia y jornadas de trabajo en TurnoShift.
 *
 * <p>Permite a los colaboradores registrar su entrada y salida oficiales generadas en UTC
 * por el servidor e inspeccionar su historial personal, e interactuar bajo el mecanismo
 * transversal de idempotencia empresarial.
 *
 * <p>Permite a Administradores y Supervisores consultar los registros de asistencia de su
 * organización bajo estricto aislamiento multiempresa.
 */
@RestController
public class AttendanceController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json;charset=UTF-8");

    private final ClockInUseCase clockInUseCase;
    private final ClockOutUseCase clockOutUseCase;
    private final BreakInUseCase breakInUseCase;
    private final BreakOutUseCase breakOutUseCase;
    private final GetMyAttendanceStatusUseCase getMyAttendanceStatusUseCase;
    private final GetMyAttendanceRecordsUseCase getMyAttendanceRecordsUseCase;
    private final GetOrganizationAttendanceRecordsUseCase getOrganizationAttendanceRecordsUseCase;
    private final BusinessIdempotentOperationExecutor idempotentExecutor;
    private final BusinessIdempotencyRepository idempotencyRepository;
    private final Clock clock;
    private final ObjectMapper objectMapper;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final AttendanceExcelExporter attendanceExcelExporter;
    private final GetAttendanceHoursReportUseCase getAttendanceHoursReportUseCase;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SiteSecurityService siteSecurityService;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public AttendanceController(
            ClockInUseCase clockInUseCase,
            ClockOutUseCase clockOutUseCase,
            GetMyAttendanceStatusUseCase getMyAttendanceStatusUseCase,
            GetMyAttendanceRecordsUseCase getMyAttendanceRecordsUseCase,
            GetOrganizationAttendanceRecordsUseCase getOrganizationAttendanceRecordsUseCase,
            BusinessIdempotentOperationExecutor idempotentExecutor,
            ObjectMapper objectMapper
    ) {
        this(clockInUseCase, clockOutUseCase, null, null, getMyAttendanceStatusUseCase, getMyAttendanceRecordsUseCase,
                getOrganizationAttendanceRecordsUseCase, idempotentExecutor, null, Clock.systemUTC(), objectMapper,
                null, new AttendanceExcelExporter(), null);
    }

    public AttendanceController(
            ClockInUseCase clockInUseCase,
            ClockOutUseCase clockOutUseCase,
            GetMyAttendanceStatusUseCase getMyAttendanceStatusUseCase,
            GetMyAttendanceRecordsUseCase getMyAttendanceRecordsUseCase,
            GetOrganizationAttendanceRecordsUseCase getOrganizationAttendanceRecordsUseCase,
            BusinessIdempotentOperationExecutor idempotentExecutor,
            BusinessIdempotencyRepository idempotencyRepository,
            Clock clock,
            ObjectMapper objectMapper
    ) {
        this(clockInUseCase, clockOutUseCase, null, null, getMyAttendanceStatusUseCase, getMyAttendanceRecordsUseCase,
                getOrganizationAttendanceRecordsUseCase, idempotentExecutor, idempotencyRepository, clock,
                objectMapper, null, new AttendanceExcelExporter(), null);
    }

    public AttendanceController(
            ClockInUseCase clockInUseCase,
            ClockOutUseCase clockOutUseCase,
            GetMyAttendanceStatusUseCase getMyAttendanceStatusUseCase,
            GetMyAttendanceRecordsUseCase getMyAttendanceRecordsUseCase,
            GetOrganizationAttendanceRecordsUseCase getOrganizationAttendanceRecordsUseCase,
            BusinessIdempotentOperationExecutor idempotentExecutor,
            BusinessIdempotencyRepository idempotencyRepository,
            Clock clock,
            ObjectMapper objectMapper,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            AttendanceExcelExporter attendanceExcelExporter,
            GetAttendanceHoursReportUseCase getAttendanceHoursReportUseCase
    ) {
        this(clockInUseCase, clockOutUseCase, null, null, getMyAttendanceStatusUseCase, getMyAttendanceRecordsUseCase,
                getOrganizationAttendanceRecordsUseCase, idempotentExecutor, idempotencyRepository, clock,
                objectMapper, organizationConfigurationRepository, attendanceExcelExporter, getAttendanceHoursReportUseCase);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public AttendanceController(
            ClockInUseCase clockInUseCase,
            ClockOutUseCase clockOutUseCase,
            BreakInUseCase breakInUseCase,
            BreakOutUseCase breakOutUseCase,
            GetMyAttendanceStatusUseCase getMyAttendanceStatusUseCase,
            GetMyAttendanceRecordsUseCase getMyAttendanceRecordsUseCase,
            GetOrganizationAttendanceRecordsUseCase getOrganizationAttendanceRecordsUseCase,
            BusinessIdempotentOperationExecutor idempotentExecutor,
            BusinessIdempotencyRepository idempotencyRepository,
            Clock clock,
            ObjectMapper objectMapper,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            AttendanceExcelExporter attendanceExcelExporter,
            GetAttendanceHoursReportUseCase getAttendanceHoursReportUseCase
    ) {
        this.clockInUseCase = Objects.requireNonNull(clockInUseCase, "clockInUseCase no puede ser nulo");
        this.clockOutUseCase = Objects.requireNonNull(clockOutUseCase, "clockOutUseCase no puede ser nulo");
        this.breakInUseCase = breakInUseCase;
        this.breakOutUseCase = breakOutUseCase;
        this.getMyAttendanceStatusUseCase = Objects.requireNonNull(getMyAttendanceStatusUseCase, "getMyAttendanceStatusUseCase no puede ser nulo");
        this.getMyAttendanceRecordsUseCase = Objects.requireNonNull(getMyAttendanceRecordsUseCase, "getMyAttendanceRecordsUseCase no puede ser nulo");
        this.getOrganizationAttendanceRecordsUseCase = Objects.requireNonNull(getOrganizationAttendanceRecordsUseCase, "getOrganizationAttendanceRecordsUseCase no puede ser nulo");
        this.idempotentExecutor = Objects.requireNonNull(idempotentExecutor, "idempotentExecutor no puede ser nulo");
        this.idempotencyRepository = idempotencyRepository;
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
        this.organizationConfigurationRepository = organizationConfigurationRepository;
        this.attendanceExcelExporter = attendanceExcelExporter != null ? attendanceExcelExporter : new AttendanceExcelExporter();
        this.getAttendanceHoursReportUseCase = getAttendanceHoursReportUseCase;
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

    private UUID parseUuid(String val) {
        if (val == null || val.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(val.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private Instant parseDateParam(String val, ZoneId zoneId, boolean endOfDay) {
        if (val == null || val.isBlank()) {
            return null;
        }
        String trimmed = val.trim();
        if (trimmed.contains("T")) {
            try {
                return Instant.parse(trimmed);
            } catch (DateTimeParseException e) {
                return OffsetDateTime.parse(trimmed).toInstant();
            }
        }
        LocalDate date = LocalDate.parse(trimmed);
        if (endOfDay) {
            return date.atTime(LocalTime.MAX).atZone(zoneId).toInstant();
        } else {
            return date.atStartOfDay(zoneId).toInstant();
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

    // ─────────────────────────────────────────────────────────────────────────────
    // COLABORADOR: MARCACIONES PERSONALES (CLOCK-IN / CLOCK-OUT)
    // ─────────────────────────────────────────────────────────────────────────────

    @PostMapping({"/api/v1/attendance/clock-in", "/api/v1/me/attendance/clock-in"})
    public ResponseEntity<?> clockIn(
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para registrar entrada debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (identity.employeeId() == null) {
            throw new EmployeeLinkRequiredException("La cuenta debe estar vinculada a un colaborador para registrar asistencia.");
        }

        UUID idempotencyKey = parseUuid(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-idempotency-key",
                    "Cabecera inválida", "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.",
                    "INVALID_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        String canonicalPayload = AttendanceIdempotentCommand.buildClockInCanonicalPayload(identity.employeeId());
        AttendanceIdempotentCommand command = new AttendanceIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                "/api/v1/attendance/clock-in",
                canonicalPayload,
                HttpStatus.CREATED.value(),
                objectMapper
        );

        BusinessIdempotencyResult<AttendanceRecordResponse> result = idempotentExecutor.execute(command, () -> {
            AttendanceRecord record = clockInUseCase.execute(identity.organizationId(), identity.employeeId());
            return AttendanceRecordResponse.fromDomain(record);
        });

        return renderIdempotencyResult(result, HttpStatus.CREATED.value(), httpRequest);
    }

    @PostMapping({"/api/v1/attendance/clock-out", "/api/v1/me/attendance/clock-out"})
    public ResponseEntity<?> clockOut(
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody(required = false) ClockOutRequest request,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para registrar salida debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (identity.employeeId() == null) {
            throw new EmployeeLinkRequiredException("La cuenta debe estar vinculada a un colaborador para registrar asistencia.");
        }

        UUID idempotencyKey = parseUuid(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-idempotency-key",
                    "Cabecera inválida", "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.",
                    "INVALID_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        if (request == null || request.attendanceRecordId() == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-attendance-record-id",
                    "Identificador de jornada obligatorio",
                    "El cuerpo de la petición debe incluir el identificador de la jornada abierta que se pretende cerrar (attendanceRecordId).",
                    "INVALID_ATTENDANCE_RECORD_ID", httpRequest.getRequestURI());
        }

        if (Boolean.TRUE.equals(request.closeOpenBreak())) {
            if (request.attendanceBreakId() == null) {
                return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-attendance-break-id",
                        "Identificador de pausa obligatorio",
                        "El cierre conjunto de jornada y pausa exige attendanceBreakId.",
                        "INVALID_ATTENDANCE_BREAK_ID", httpRequest.getRequestURI());
            }
            if (request.expectedRecordLockVersion() == null) {
                return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-record-lock-version",
                        "Versión de jornada obligatoria",
                        "El cierre conjunto exige expectedRecordLockVersion.",
                        "INVALID_RECORD_LOCK_VERSION", httpRequest.getRequestURI());
            }
            if (request.expectedBreakLockVersion() == null) {
                return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-break-lock-version",
                        "Versión de pausa obligatoria",
                        "El cierre conjunto exige expectedBreakLockVersion.",
                        "INVALID_BREAK_LOCK_VERSION", httpRequest.getRequestURI());
            }
        }

        String canonicalPayload = AttendanceIdempotentCommand.buildClockOutCanonicalPayload(
                identity.employeeId(),
                request.attendanceRecordId(),
                request.closeOpenBreak(),
                request.attendanceBreakId()
        );
        AttendanceIdempotentCommand command = new AttendanceIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                "/api/v1/attendance/clock-out",
                canonicalPayload,
                HttpStatus.OK.value(),
                objectMapper
        );

        BusinessIdempotencyResult<AttendanceRecordResponse> result = idempotentExecutor.execute(command, () -> {
            AttendanceRecord record = clockOutUseCase.execute(
                    identity.organizationId(),
                    identity.employeeId(),
                    request.attendanceRecordId(),
                    request.expectedRecordLockVersion(),
                    request.closeOpenBreak(),
                    request.attendanceBreakId(),
                    request.expectedBreakLockVersion()
            );
            return AttendanceRecordResponse.fromDomain(record);
        });

        return renderIdempotencyResult(result, HttpStatus.OK.value(), httpRequest);
    }

    @PostMapping({"/api/v1/attendance/break-in", "/api/v1/me/attendance/break-in"})
    public ResponseEntity<?> breakIn(
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody(required = false) BreakInRequest request,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para registrar una pausa debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (identity.employeeId() == null) {
            throw new EmployeeLinkRequiredException("La cuenta debe estar vinculada a un colaborador para registrar pausas.");
        }

        UUID idempotencyKey = parseUuid(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-idempotency-key",
                    "Cabecera inválida", "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.",
                    "INVALID_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        if (request == null || request.attendanceRecordId() == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-attendance-record-id",
                    "Identificador de jornada obligatorio",
                    "El cuerpo de la petición debe incluir el identificador de la jornada abierta vinculada (attendanceRecordId).",
                    "INVALID_ATTENDANCE_RECORD_ID", httpRequest.getRequestURI());
        }

        if (request.breakType() == null || request.breakType().isBlank()) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-break-type",
                    "Tipo de pausa obligatorio",
                    "El cuerpo de la petición debe incluir el tipo de pausa a registrar (breakType).",
                    "INVALID_BREAK_TYPE", httpRequest.getRequestURI());
        }

        if (breakInUseCase == null) {
            return buildProblem(HttpStatus.NOT_IMPLEMENTED, "/problems/service-unavailable",
                    "Servicio no disponible", "El servicio de pausas no está configurado.",
                    "SERVICE_UNAVAILABLE", httpRequest.getRequestURI());
        }

        String canonicalPayload = AttendanceBreakIdempotentCommand.buildBreakInCanonicalPayload(
                identity.employeeId(), request.attendanceRecordId(), request.breakType());
        AttendanceBreakIdempotentCommand command = new AttendanceBreakIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                "/api/v1/attendance/break-in",
                canonicalPayload,
                HttpStatus.CREATED.value(),
                objectMapper
        );

        BusinessIdempotencyResult<AttendanceBreakResponse> result = idempotentExecutor.execute(command, () -> {
            AttendanceRecordBreak breakRecord = breakInUseCase.execute(
                    identity.organizationId(),
                    identity.employeeId(),
                    request.attendanceRecordId(),
                    request.breakType()
            );
            return AttendanceBreakResponse.fromDomain(breakRecord);
        });

        return renderIdempotencyResult(result, HttpStatus.CREATED.value(), httpRequest);
    }

    @PostMapping({"/api/v1/attendance/break-out", "/api/v1/me/attendance/break-out"})
    public ResponseEntity<?> breakOut(
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody(required = false) BreakOutRequest request,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para finalizar una pausa debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (identity.employeeId() == null) {
            throw new EmployeeLinkRequiredException("La cuenta debe estar vinculada a un colaborador para registrar pausas.");
        }

        UUID idempotencyKey = parseUuid(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-idempotency-key",
                    "Cabecera inválida", "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.",
                    "INVALID_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        if (request == null || request.attendanceRecordId() == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-attendance-record-id",
                    "Identificador de jornada obligatorio",
                    "El cuerpo de la petición debe incluir el identificador de la jornada abierta vinculada (attendanceRecordId).",
                    "INVALID_ATTENDANCE_RECORD_ID", httpRequest.getRequestURI());
        }

        if (request.attendanceBreakId() == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-attendance-break-id",
                    "Identificador de pausa obligatorio",
                    "El cuerpo de la petición debe incluir el identificador de la pausa que se desea finalizar (attendanceBreakId).",
                    "INVALID_ATTENDANCE_BREAK_ID", httpRequest.getRequestURI());
        }

        if (breakOutUseCase == null) {
            return buildProblem(HttpStatus.NOT_IMPLEMENTED, "/problems/service-unavailable",
                    "Servicio no disponible", "El servicio de pausas no está configurado.",
                    "SERVICE_UNAVAILABLE", httpRequest.getRequestURI());
        }

        String canonicalPayload = AttendanceBreakIdempotentCommand.buildBreakOutCanonicalPayload(
                identity.employeeId(), request.attendanceRecordId(), request.attendanceBreakId());
        AttendanceBreakIdempotentCommand command = new AttendanceBreakIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                "/api/v1/attendance/break-out",
                canonicalPayload,
                HttpStatus.OK.value(),
                objectMapper
        );

        BusinessIdempotencyResult<AttendanceBreakResponse> result = idempotentExecutor.execute(command, () -> {
            AttendanceRecordBreak breakRecord = breakOutUseCase.execute(
                    identity.organizationId(),
                    identity.employeeId(),
                    request.attendanceRecordId(),
                    request.attendanceBreakId(),
                    request.expectedBreakLockVersion()
            );
            return AttendanceBreakResponse.fromDomain(breakRecord);
        });

        return renderIdempotencyResult(result, HttpStatus.OK.value(), httpRequest);
    }

    @GetMapping({"/api/v1/attendance/operations/{idempotencyKey}", "/api/v1/me/attendance/operations/{idempotencyKey}"})
    public ResponseEntity<?> getAttendanceOperationStatus(
            @PathVariable("idempotencyKey") String idempotencyKeyStr,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para consultar el estado de una operación debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        UUID idempotencyKey = parseUuid(idempotencyKeyStr);
        if (idempotencyKey == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-idempotency-key",
                    "Clave inválida", "La clave de idempotencia debe ser un UUID válido.",
                    "INVALID_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        if (idempotencyRepository == null) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/operation-not-found",
                    "Operación no encontrada",
                    "No existe registro de la operación con la clave indicada para este usuario y organización.",
                    "OPERATION_NOT_FOUND", httpRequest.getRequestURI());
        }

        Optional<BusinessApiOperationRecord> opOpt = idempotencyRepository.findOperation(
                identity.organizationId(), identity.userId(), idempotencyKey);

        if (opOpt.isEmpty()) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/operation-not-found",
                    "Operación no encontrada",
                    "No existe registro de la operación con la clave indicada para este usuario y organización. La solicitud original puede no haber alcanzado el servidor o encontrarse en tránsito.",
                    "OPERATION_NOT_FOUND", httpRequest.getRequestURI());
        }

        BusinessApiOperationRecord op = opOpt.get();
        Instant now = clock.instant();

        if (now.isAfter(op.expiresAt())) {
            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(new AttendanceOperationStatusResponse(
                            op.idempotencyKey(),
                            "EXPIRED",
                            op.outcome(),
                            op.httpStatus(),
                            null,
                            op.completedAt(),
                            op.expiresAt()
                    ));
        }

        AttendanceRecordResponse recordResponse = null;
        if ("COMPLETED".equals(op.status()) && "SUCCEEDED".equals(op.outcome()) && op.responseBody() != null) {
            try {
                recordResponse = objectMapper.readValue(op.responseBody(), AttendanceRecordResponse.class);
            } catch (Exception ignored) {
            }
        }

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new AttendanceOperationStatusResponse(
                        op.idempotencyKey(),
                        op.status(),
                        op.outcome(),
                        op.httpStatus(),
                        recordResponse,
                        op.completedAt(),
                        op.expiresAt()
                ));
    }

    @GetMapping({"/api/v1/attendance/my/status", "/api/v1/me/attendance/status"})
    public ResponseEntity<?> getMyAttendanceStatus(HttpServletRequest httpRequest) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para consultar el estado de asistencia debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (identity.employeeId() == null) {
            throw new EmployeeLinkRequiredException("La cuenta debe estar vinculada a un colaborador para consultar asistencia.");
        }

        AttendanceStatusView statusView = getMyAttendanceStatusUseCase.execute(
                identity.organizationId(),
                identity.employeeId()
        );

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(AttendanceStatusResponse.fromDomain(statusView));
    }

    @GetMapping({"/api/v1/attendance/my/records", "/api/v1/me/attendance"})
    public ResponseEntity<?> getMyAttendanceRecords(
            @RequestParam(name = "from", required = false) String fromStr,
            @RequestParam(name = "to", required = false) String toStr,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para consultar los registros de asistencia debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (identity.employeeId() == null) {
            throw new EmployeeLinkRequiredException("La cuenta debe estar vinculada a un colaborador para consultar asistencia.");
        }

        ZoneId zone = resolveZoneId(identity);
        Instant from;
        Instant to;
        try {
            from = parseDateParam(fromStr, zone, false);
            to = parseDateParam(toStr, zone, true);
        } catch (Exception e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-date-format",
                    "Formato de fecha inválido", "Las fechas deben tener formato YYYY-MM-DD o ISO-8601.",
                    "INVALID_DATE_FORMAT", httpRequest.getRequestURI());
        }

        List<AttendanceRecord> records = getMyAttendanceRecordsUseCase.execute(
                identity.organizationId(),
                identity.employeeId(),
                from,
                to
        );

        List<AttendanceRecordResponse> response = records.stream()
                .map(AttendanceRecordResponse::fromDomain)
                .toList();

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(response);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // ADMINISTRADOR Y SUPERVISOR: CONSULTA ORGANIZACIONAL
    // ─────────────────────────────────────────────────────────────────────────────

    @GetMapping({"/api/v1/attendance/records", "/api/v1/attendance"})
    public ResponseEntity<?> getOrganizationAttendanceRecords(
            @RequestParam(name = "employeeId", required = false) UUID employeeId,
            @RequestParam(name = "from", required = false) String fromStr,
            @RequestParam(name = "to", required = false) String toStr,
            @RequestParam(name = "status", required = false) String statusStr,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para consultar registros organizacionales debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        boolean isSupervisorOrAdmin = "SUPERVISOR".equalsIgnoreCase(identity.role())
                || "ADMINISTRADOR".equalsIgnoreCase(identity.role());

        if (!isSupervisorOrAdmin) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo supervisores y administradores pueden consultar los registros de asistencia de la organización.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        ZoneId zone = resolveZoneId(identity);
        Instant from;
        Instant to;
        try {
            from = parseDateParam(fromStr, zone, false);
            to = parseDateParam(toStr, zone, true);
        } catch (Exception e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-date-format",
                    "Formato de fecha inválido", "Las fechas deben tener formato YYYY-MM-DD o ISO-8601.",
                    "INVALID_DATE_FORMAT", httpRequest.getRequestURI());
        }

        AttendanceRecordStatus status = null;
        if (statusStr != null && !statusStr.isBlank()) {
            try {
                status = AttendanceRecordStatus.valueOf(statusStr.trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-status",
                        "Estado inválido", "El estado debe ser ABIERTA o CERRADA.",
                        "INVALID_STATUS", httpRequest.getRequestURI());
            }
        }

        List<AttendanceRecordWithEmployee> records = filterRecordsForActor(
                identity,
                getOrganizationAttendanceRecordsUseCase.execute(
                        identity.organizationId(),
                        employeeId,
                        from,
                        to,
                        status
                )
        );

        List<AttendanceRecordWithEmployeeResponse> response = records.stream()
                .map(AttendanceRecordWithEmployeeResponse::fromDomain)
                .toList();

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(response);
    }

    @GetMapping({"/api/v1/attendance/export", "/api/v1/attendance/records/export"})
    public ResponseEntity<?> exportOrganizationAttendance(
            @RequestParam(name = "employeeId", required = false) UUID employeeId,
            @RequestParam(name = "from", required = false) String fromStr,
            @RequestParam(name = "to", required = false) String toStr,
            @RequestParam(name = "status", required = false) String statusStr,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para exportar registros de asistencia debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        boolean isSupervisorOrAdmin = "SUPERVISOR".equalsIgnoreCase(identity.role())
                || "ADMINISTRADOR".equalsIgnoreCase(identity.role());

        if (!isSupervisorOrAdmin) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo supervisores y administradores pueden exportar los registros de asistencia de la organización.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        ZoneId zone = resolveZoneId(identity);
        Instant from;
        Instant to;
        try {
            from = parseDateParam(fromStr, zone, false);
            to = parseDateParam(toStr, zone, true);
        } catch (Exception e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-date-format",
                    "Formato de fecha inválido", "Las fechas deben tener formato YYYY-MM-DD o ISO-8601.",
                    "INVALID_DATE_FORMAT", httpRequest.getRequestURI());
        }

        AttendanceRecordStatus status = null;
        if (statusStr != null && !statusStr.isBlank()) {
            try {
                status = AttendanceRecordStatus.valueOf(statusStr.trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-status",
                        "Estado inválido", "El estado debe ser ABIERTA o CERRADA.",
                        "INVALID_STATUS", httpRequest.getRequestURI());
            }
        }

        List<AttendanceRecordWithEmployee> records = filterRecordsForActor(
                identity,
                getOrganizationAttendanceRecordsUseCase.execute(
                        identity.organizationId(),
                        employeeId,
                        from,
                        to,
                        status
                )
        );

        String orgDisplayName = "TurnoShift";
        if (organizationConfigurationRepository != null) {
            orgDisplayName = organizationConfigurationRepository.findOrganizationById(identity.organizationId())
                    .map(OrganizationView::displayName)
                    .orElse("TurnoShift");
        }

        String filterPeriod = (fromStr != null && !fromStr.isBlank()) || (toStr != null && !toStr.isBlank())
                ? (fromStr != null && !fromStr.isBlank() ? fromStr : "Inicio") + " a " + (toStr != null && !toStr.isBlank() ? toStr : "Fin")
                : "Todas las fechas";
        String filterEmp = "Todos los colaboradores";
        if (employeeId != null) {
            if (!records.isEmpty()) {
                filterEmp = records.get(0).employeeDisplayName() + " (" + records.get(0).employeeCode() + ")";
            } else {
                filterEmp = employeeId.toString();
            }
        }
        String filterSt = status != null ? status.name() : "Todos los estados";
        String filterSummary = "Período: " + filterPeriod + " | Colaborador: " + filterEmp + " | Estado: " + filterSt;

        byte[] excelBytes = attendanceExcelExporter.exportAttendanceRecords(
                orgDisplayName,
                zone,
                filterSummary,
                records
        );

        String filename = String.format("asistencia-%s.xlsx", LocalDate.now(zone));

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(excelBytes);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // REPORTE OPERATIVO DE HORAS POR COLABORADOR
    // ─────────────────────────────────────────────────────────────────────────────

    @GetMapping("/api/v1/attendance/reports/hours")
    public ResponseEntity<?> getAttendanceHoursReport(
            @RequestParam(name = "startDate", required = false) String startDateStr,
            @RequestParam(name = "endDate", required = false) String endDateStr,
            @RequestParam(name = "employeeId", required = false) UUID employeeId,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para consultar el reporte de horas debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        boolean isSupervisorOrAdmin = "SUPERVISOR".equalsIgnoreCase(identity.role())
                || "ADMINISTRADOR".equalsIgnoreCase(identity.role());

        if (!isSupervisorOrAdmin) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo supervisores y administradores pueden consultar el reporte de horas de asistencia.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        if (getAttendanceHoursReportUseCase == null) {
            return buildProblem(HttpStatus.NOT_IMPLEMENTED, "/problems/service-unavailable",
                    "Servicio no disponible", "El servicio de reporte de horas no está configurado.",
                    "SERVICE_UNAVAILABLE", httpRequest.getRequestURI());
        }

        ZoneId zone = resolveZoneId(identity);
        LocalDate startDate;
        LocalDate endDate;
        try {
            LocalDate today = LocalDate.now(zone);
            startDate = (startDateStr != null && !startDateStr.isBlank())
                    ? LocalDate.parse(startDateStr.trim())
                    : today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            endDate = (endDateStr != null && !endDateStr.isBlank())
                    ? LocalDate.parse(endDateStr.trim())
                    : today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
        } catch (DateTimeParseException e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-date-format",
                    "Formato de fecha inválido", "Las fechas deben tener formato YYYY-MM-DD.",
                    "INVALID_DATE_FORMAT", httpRequest.getRequestURI());
        }

        if (startDate.isAfter(endDate)) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-date-range",
                    "Rango de fechas inválido", "La fecha inicial (" + startDate + ") no puede ser posterior a la fecha final (" + endDate + ").",
                    "INVALID_DATE_RANGE", httpRequest.getRequestURI());
        }

        AttendanceHoursReport report = buildHoursReportForActor(identity, startDate, endDate, employeeId, zone);

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(report);
    }

    @GetMapping("/api/v1/attendance/reports/hours/export")
    public ResponseEntity<?> exportAttendanceHoursReport(
            @RequestParam(name = "startDate", required = false) String startDateStr,
            @RequestParam(name = "endDate", required = false) String endDateStr,
            @RequestParam(name = "employeeId", required = false) UUID employeeId,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para exportar el reporte de horas debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        boolean isSupervisorOrAdmin = "SUPERVISOR".equalsIgnoreCase(identity.role())
                || "ADMINISTRADOR".equalsIgnoreCase(identity.role());

        if (!isSupervisorOrAdmin) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo supervisores y administradores pueden exportar el reporte de horas de asistencia.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        if (getAttendanceHoursReportUseCase == null) {
            return buildProblem(HttpStatus.NOT_IMPLEMENTED, "/problems/service-unavailable",
                    "Servicio no disponible", "El servicio de reporte de horas no está configurado.",
                    "SERVICE_UNAVAILABLE", httpRequest.getRequestURI());
        }

        ZoneId zone = resolveZoneId(identity);
        LocalDate startDate;
        LocalDate endDate;
        try {
            LocalDate today = LocalDate.now(zone);
            startDate = (startDateStr != null && !startDateStr.isBlank())
                    ? LocalDate.parse(startDateStr.trim())
                    : today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            endDate = (endDateStr != null && !endDateStr.isBlank())
                    ? LocalDate.parse(endDateStr.trim())
                    : today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
        } catch (DateTimeParseException e) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-date-format",
                    "Formato de fecha inválido", "Las fechas deben tener formato YYYY-MM-DD.",
                    "INVALID_DATE_FORMAT", httpRequest.getRequestURI());
        }

        if (startDate.isAfter(endDate)) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-date-range",
                    "Rango de fechas inválido", "La fecha inicial (" + startDate + ") no puede ser posterior a la fecha final (" + endDate + ").",
                    "INVALID_DATE_RANGE", httpRequest.getRequestURI());
        }

        AttendanceHoursReport report = buildHoursReportForActor(identity, startDate, endDate, employeeId, zone);

        String orgDisplayName = "TurnoShift";
        if (organizationConfigurationRepository != null) {
            orgDisplayName = organizationConfigurationRepository.findOrganizationById(identity.organizationId())
                    .map(OrganizationView::displayName)
                    .orElse("TurnoShift");
        }

        byte[] excelBytes = attendanceExcelExporter.exportHoursReport(
                orgDisplayName,
                zone,
                report
        );

        String filename = String.format("reporte-horas-asistencia-%s-%s.xlsx", startDate, endDate);

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(excelBytes);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // MANEJADORES DE EXCEPCIONES
    // ─────────────────────────────────────────────────────────────────────────────

    @ExceptionHandler(OpenAttendanceRecordAlreadyExistsException.class)
    public ResponseEntity<ProblemDetailDto> handleOpenAlreadyExists(HttpServletRequest request, OpenAttendanceRecordAlreadyExistsException ex) {
        return buildProblem(HttpStatus.CONFLICT, "/problems/open-attendance-record-already-exists",
                "Jornada ya abierta", ex.getMessage(), "OPEN_ATTENDANCE_RECORD_ALREADY_EXISTS", request.getRequestURI());
    }

    @ExceptionHandler(NoOpenAttendanceRecordException.class)
    public ResponseEntity<ProblemDetailDto> handleNoOpenRecord(HttpServletRequest request, NoOpenAttendanceRecordException ex) {
        return buildProblem(HttpStatus.CONFLICT, "/problems/no-open-attendance-record",
                "No hay jornada abierta", ex.getMessage(), "NO_OPEN_ATTENDANCE_RECORD", request.getRequestURI());
    }

    @ExceptionHandler(AttendanceRecordChronologyException.class)
    public ResponseEntity<ProblemDetailDto> handleChronology(HttpServletRequest request, AttendanceRecordChronologyException ex) {
        return buildProblem(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/attendance-chronology-invalid",
                "Incoherencia cronológica", ex.getMessage(), "ATTENDANCE_CHRONOLOGY_INVALID", request.getRequestURI());
    }

    @ExceptionHandler(AttendanceRecordNotFoundException.class)
    public ResponseEntity<ProblemDetailDto> handleNotFound(HttpServletRequest request, AttendanceRecordNotFoundException ex) {
        return buildProblem(HttpStatus.NOT_FOUND, "/problems/attendance-record-not-found",
                "Registro no encontrado", ex.getMessage(), "ATTENDANCE_RECORD_NOT_FOUND", request.getRequestURI());
    }

    @ExceptionHandler(EmployeeLinkRequiredException.class)
    public ResponseEntity<ProblemDetailDto> handleEmployeeLinkRequired(HttpServletRequest request, EmployeeLinkRequiredException ex) {
        return buildProblem(HttpStatus.FORBIDDEN, "/problems/employee-link-required",
                "Colaborador vinculado requerido", ex.getMessage(), "EMPLOYEE_LINK_REQUIRED", request.getRequestURI());
    }

    @ExceptionHandler(OpenBreakExistsException.class)
    public ResponseEntity<?> handleOpenBreakExists(HttpServletRequest request, OpenBreakExistsException ex) {
        record OpenBreakProblemDetailDto(
                String type,
                String title,
                int status,
                String detail,
                String instance,
                String code,
                String requestId,
                List<Object> errors,
                UUID openBreakId,
                String openBreakType,
                Instant openBreakInAt,
                Long openBreakLockVersion
        ) {}

        OpenBreakProblemDetailDto body = new OpenBreakProblemDetailDto(
                "/problems/open-break-exists",
                "Pausa activa en curso",
                HttpStatus.CONFLICT.value(),
                ex.getMessage(),
                request.getRequestURI(),
                "OPEN_BREAK_EXISTS",
                UUID.randomUUID().toString(),
                List.of(),
                ex.getOpenBreakId(),
                ex.getOpenBreakType(),
                ex.getOpenBreakInAt(),
                ex.getOpenBreakLockVersion()
        );

        return ResponseEntity.status(HttpStatus.CONFLICT)
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(body);
    }

    @ExceptionHandler(NoOpenBreakException.class)
    public ResponseEntity<ProblemDetailDto> handleNoOpenBreak(HttpServletRequest request, NoOpenBreakException ex) {
        return buildProblem(HttpStatus.CONFLICT, "/problems/no-open-break",
                "No hay pausa abierta", ex.getMessage(), "NO_OPEN_BREAK", request.getRequestURI());
    }

    @ExceptionHandler(AttendanceBreakNotFoundException.class)
    public ResponseEntity<ProblemDetailDto> handleAttendanceBreakNotFound(HttpServletRequest request, AttendanceBreakNotFoundException ex) {
        return buildProblem(HttpStatus.NOT_FOUND, "/problems/attendance-break-not-found",
                "Pausa no encontrada", ex.getMessage(), "ATTENDANCE_BREAK_NOT_FOUND", request.getRequestURI());
    }

    @ExceptionHandler(AttendanceBreakConflictException.class)
    public ResponseEntity<ProblemDetailDto> handleAttendanceBreakConflict(HttpServletRequest request, AttendanceBreakConflictException ex) {
        return buildProblem(HttpStatus.CONFLICT, "/problems/attendance-break-conflict",
                "Conflicto de concurrencia en pausa", ex.getMessage(), "ATTENDANCE_BREAK_CONFLICT", request.getRequestURI());
    }

    @ExceptionHandler(InvalidAttendanceBreakTypeException.class)
    public ResponseEntity<ProblemDetailDto> handleInvalidBreakType(HttpServletRequest request, InvalidAttendanceBreakTypeException ex) {
        return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-break-type",
                "Tipo de pausa inválido", ex.getMessage(), "INVALID_BREAK_TYPE", request.getRequestURI());
    }

    @ExceptionHandler(AttendanceRecordConflictException.class)
    public ResponseEntity<ProblemDetailDto> handleRecordConflict(HttpServletRequest request, AttendanceRecordConflictException ex) {
        return buildProblem(HttpStatus.CONFLICT, "/problems/attendance-record-conflict",
                "Conflicto de concurrencia en jornada", ex.getMessage(), "ATTENDANCE_RECORD_CONFLICT", request.getRequestURI());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ProblemDetailDto> handleIllegalArgument(HttpServletRequest request, IllegalArgumentException ex) {
        return buildProblem(HttpStatus.BAD_REQUEST, "/problems/validation-failed",
                "Petición inválida", ex.getMessage(), "VALIDATION_FAILED", request.getRequestURI());
    }

    private List<AttendanceRecordWithEmployee> filterRecordsForActor(
            AuthenticatedIdentity identity,
            List<AttendanceRecordWithEmployee> records
    ) {
        if (!"SUPERVISOR".equalsIgnoreCase(identity.role())) {
            return records;
        }
        if (siteSecurityService == null || records.isEmpty()) {
            return List.of();
        }
        java.util.Map<UUID, Boolean> scopeCache = new java.util.HashMap<>();
        return records.stream()
                .filter(r -> scopeCache.computeIfAbsent(
                        r.employeeId(),
                        empId -> siteSecurityService.isEmployeeInSupervisorScope(identity.organizationId(), identity.userId(), empId)
                ))
                .toList();
    }

    private AttendanceHoursReport buildHoursReportForActor(
            AuthenticatedIdentity identity,
            LocalDate startDate,
            LocalDate endDate,
            UUID employeeId,
            ZoneId zone
    ) {
        boolean isSupervisor = "SUPERVISOR".equalsIgnoreCase(identity.role());
        if (isSupervisor && siteSecurityService == null) {
            return emptyHoursReport(startDate, endDate, zone);
        }
        if (isSupervisor && employeeId != null
                && !siteSecurityService.isEmployeeInSupervisorScope(identity.organizationId(), identity.userId(), employeeId)) {
            return emptyHoursReport(startDate, endDate, zone);
        }

        AttendanceHoursReport report = getAttendanceHoursReportUseCase.execute(
                identity.organizationId(),
                startDate,
                endDate,
                employeeId,
                zone
        );
        if (!isSupervisor) {
            return report;
        }

        java.util.Map<UUID, Boolean> scopeCache = new java.util.HashMap<>();
        List<AttendanceHoursEmployeeSummary> filteredItems = report.items().stream()
                .filter(item -> scopeCache.computeIfAbsent(
                        item.employeeId(),
                        empId -> siteSecurityService.isEmployeeInSupervisorScope(identity.organizationId(), identity.userId(), empId)
                ))
                .toList();

        int closed = 0;
        int open = 0;
        int corrected = 0;
        long netSec = 0L;
        long grossSec = 0L;
        long compBreakSec = 0L;
        long nonCompBreakSec = 0L;
        for (AttendanceHoursEmployeeSummary item : filteredItems) {
            closed += item.closedRecordsCount();
            open += item.openRecordsCount();
            corrected += item.correctedRecordsCount();
            netSec += item.totalDurationSeconds();
            grossSec += item.grossDurationSeconds();
            compBreakSec += item.computableBreakSeconds();
            nonCompBreakSec += item.nonComputableBreakSeconds();
        }

        AttendanceHoursGlobalSummary summary = new AttendanceHoursGlobalSummary(
                filteredItems.size(),
                closed,
                open,
                corrected,
                netSec,
                GetAttendanceHoursReportUseCase.formatDuration(netSec),
                grossSec,
                GetAttendanceHoursReportUseCase.formatDuration(grossSec),
                compBreakSec,
                GetAttendanceHoursReportUseCase.formatDuration(compBreakSec),
                nonCompBreakSec,
                GetAttendanceHoursReportUseCase.formatDuration(nonCompBreakSec)
        );
        return new AttendanceHoursReport(
                report.startDate(),
                report.endDate(),
                report.rangeStart(),
                report.rangeEnd(),
                report.timeZone(),
                filteredItems,
                summary
        );
    }

    private static AttendanceHoursReport emptyHoursReport(LocalDate startDate, LocalDate endDate, ZoneId zone) {
        return new AttendanceHoursReport(
                startDate,
                endDate,
                startDate.atStartOfDay(zone).toInstant(),
                endDate.plusDays(1).atStartOfDay(zone).toInstant(),
                zone.getId(),
                List.of(),
                new AttendanceHoursGlobalSummary(0, 0, 0, 0, 0L, "0m")
        );
    }
}
