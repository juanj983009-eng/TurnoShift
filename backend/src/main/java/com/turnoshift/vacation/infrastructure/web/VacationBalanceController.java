package com.turnoshift.vacation.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.organization.application.SiteSecurityService;
import com.turnoshift.schedule.domain.ports.EmployeeLinkRequiredException;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import com.turnoshift.security.idempotency.BusinessIdempotencyResult;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
import com.turnoshift.team.domain.EmployeeRepository;
import com.turnoshift.unavailability.domain.OrganizationTimezonePort;
import com.turnoshift.unavailability.domain.exceptions.EmployeeNotFoundException;
import com.turnoshift.vacation.application.AdjustVacationBalanceUseCase;
import com.turnoshift.vacation.application.AssignVacationBalanceUseCase;
import com.turnoshift.vacation.application.GetVacationBalanceUseCase;
import com.turnoshift.vacation.application.GetVacationLedgerUseCase;
import com.turnoshift.vacation.domain.EmployeeVacationBalance;
import com.turnoshift.vacation.domain.VacationBalanceTransaction;
import com.turnoshift.vacation.domain.exceptions.DuplicateVacationBalanceException;
import com.turnoshift.vacation.domain.exceptions.InsufficientVacationBalanceException;
import com.turnoshift.vacation.domain.exceptions.InvalidVacationBalanceException;
import com.turnoshift.vacation.domain.exceptions.VacationBalanceNotFoundException;
import com.turnoshift.vacation.domain.exceptions.VacationBalanceOptimisticLockException;
import com.turnoshift.vacation.infrastructure.idempotency.VacationBalanceIdempotentCommand;
import com.turnoshift.vacation.infrastructure.web.dto.ManageVacationBalanceRequest;
import com.turnoshift.vacation.infrastructure.web.dto.VacationBalanceResponse;
import com.turnoshift.vacation.infrastructure.web.dto.VacationTransactionResponse;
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

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Controlador REST para la gestión de bolsas de saldo de vacaciones y libro mayor (Bloque 4).
 */
@RestController
public class VacationBalanceController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json;charset=UTF-8");

    private final GetVacationBalanceUseCase getVacationBalanceUseCase;
    private final GetVacationLedgerUseCase getVacationLedgerUseCase;
    private final AssignVacationBalanceUseCase assignVacationBalanceUseCase;
    private final AdjustVacationBalanceUseCase adjustVacationBalanceUseCase;
    private final SiteSecurityService siteSecurityService;
    private final EmployeeRepository employeeRepository;
    private final OrganizationTimezonePort organizationTimezonePort;
    private final BusinessIdempotentOperationExecutor idempotentExecutor;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public VacationBalanceController(
            GetVacationBalanceUseCase getVacationBalanceUseCase,
            GetVacationLedgerUseCase getVacationLedgerUseCase,
            AssignVacationBalanceUseCase assignVacationBalanceUseCase,
            AdjustVacationBalanceUseCase adjustVacationBalanceUseCase,
            SiteSecurityService siteSecurityService,
            EmployeeRepository employeeRepository,
            OrganizationTimezonePort organizationTimezonePort,
            BusinessIdempotentOperationExecutor idempotentExecutor,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.getVacationBalanceUseCase = Objects.requireNonNull(getVacationBalanceUseCase, "getVacationBalanceUseCase no puede ser nulo");
        this.getVacationLedgerUseCase = Objects.requireNonNull(getVacationLedgerUseCase, "getVacationLedgerUseCase no puede ser nulo");
        this.assignVacationBalanceUseCase = Objects.requireNonNull(assignVacationBalanceUseCase, "assignVacationBalanceUseCase no puede ser nulo");
        this.adjustVacationBalanceUseCase = Objects.requireNonNull(adjustVacationBalanceUseCase, "adjustVacationBalanceUseCase no puede ser nulo");
        this.siteSecurityService = Objects.requireNonNull(siteSecurityService, "siteSecurityService no puede ser nulo");
        this.employeeRepository = Objects.requireNonNull(employeeRepository, "employeeRepository no puede ser nulo");
        this.organizationTimezonePort = Objects.requireNonNull(organizationTimezonePort, "organizationTimezonePort no puede ser nulo");
        this.idempotentExecutor = Objects.requireNonNull(idempotentExecutor, "idempotentExecutor no puede ser nulo");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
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

    private int resolveYearOrDefault(UUID organizationId, Integer year) {
        if (year != null) {
            return year;
        }
        ZoneId zoneId = organizationTimezonePort.resolveZoneId(organizationId);
        return LocalDate.now(clock.withZone(zoneId)).getYear();
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // 1. GET /api/v1/me/vacation-balance?year={year}
    // ─────────────────────────────────────────────────────────────────────────────

    @GetMapping("/api/v1/me/vacation-balance")
    public ResponseEntity<?> getMyVacationBalance(
            @RequestParam(name = "year", required = false) Integer yearParam,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (identity.employeeId() == null) {
            throw new EmployeeLinkRequiredException("La cuenta debe estar vinculada a un colaborador.");
        }

        int year = resolveYearOrDefault(identity.organizationId(), yearParam);
        EmployeeVacationBalance balance = getVacationBalanceUseCase.execute(
                identity.organizationId(),
                identity.employeeId(),
                year
        );

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(VacationBalanceResponse.from(balance));
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // 2. GET /api/v1/employees/{id}/vacation-balance?year={year}
    // ─────────────────────────────────────────────────────────────────────────────

    @GetMapping("/api/v1/employees/{id}/vacation-balance")
    public ResponseEntity<?> getEmployeeVacationBalance(
            @PathVariable("id") UUID employeeId,
            @RequestParam(name = "year", required = false) Integer yearParam,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        boolean isSupervisorOrAdmin = "SUPERVISOR".equalsIgnoreCase(identity.role())
                || "ADMINISTRADOR".equalsIgnoreCase(identity.role());

        if (!isSupervisorOrAdmin) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo administradores o supervisores pueden consultar el saldo de vacaciones de colaboradores.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        // Validación de pertenencia del empleado a la organización
        if (employeeRepository.findById(identity.organizationId(), employeeId).isEmpty()) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/employee-not-found",
                    "Colaborador no encontrado", "Colaborador no encontrado o inactivo en la organización.",
                    "EMPLOYEE_NOT_FOUND", httpRequest.getRequestURI());
        }

        // Gobernanza multisede estricta: Supervisor solo consulta empleados en sus sedes autorizadas
        if ("SUPERVISOR".equalsIgnoreCase(identity.role())) {
            boolean inScope = siteSecurityService.isEmployeeInSupervisorScope(
                    identity.organizationId(), identity.userId(), employeeId);
            if (!inScope) {
                return buildProblem(HttpStatus.NOT_FOUND, "/problems/employee-not-found",
                        "Colaborador no encontrado", "Colaborador no encontrado o inactivo en la organización.",
                        "EMPLOYEE_NOT_FOUND", httpRequest.getRequestURI());
            }
        }

        int year = resolveYearOrDefault(identity.organizationId(), yearParam);
        EmployeeVacationBalance balance = getVacationBalanceUseCase.execute(
                identity.organizationId(),
                employeeId,
                year
        );

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(VacationBalanceResponse.from(balance));
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // 3. POST /api/v1/employees/{id}/vacation-balance (Idempotente, Solo Administrador)
    // ─────────────────────────────────────────────────────────────────────────────

    @PostMapping("/api/v1/employees/{id}/vacation-balance")
    public ResponseEntity<?> manageEmployeeVacationBalance(
            @PathVariable("id") UUID employeeId,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody ManageVacationBalanceRequest req,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!"ADMINISTRADOR".equalsIgnoreCase(identity.role())) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo el administrador puede asignar o ajustar bolsas anuales de vacaciones.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        UUID idempotencyKey = parseUuid(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-idempotency-key",
                    "Cabecera inválida", "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.",
                    "INVALID_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        if (req == null) {
            throw new InvalidVacationBalanceException("El cuerpo de la petición es obligatorio.");
        }

        if (req.periodYear() == null || req.periodYear() < 2000 || req.periodYear() > 2100) {
            throw new InvalidVacationBalanceException("periodYear es obligatorio y debe estar entre 2000 y 2100.");
        }

        BigDecimal days = req.resolvedDays();
        if (days == null || days.compareTo(BigDecimal.ZERO) < 0) {
            throw new InvalidVacationBalanceException("totalDays es obligatorio y no puede ser negativo.");
        }

        if (employeeRepository.findById(identity.organizationId(), employeeId).isEmpty()) {
            throw new EmployeeNotFoundException("Colaborador no encontrado o inactivo en la organización.");
        }

        String action = req.action() != null ? req.action().trim().toUpperCase() : null;
        String reasonOrNotes = req.resolvedReasonOrNotes();

        // Determinar acción si no fue explícita
        boolean isAssign;
        if ("ASSIGN".equals(action)) {
            isAssign = true;
        } else if ("ADJUST".equals(action)) {
            isAssign = false;
        } else {
            // Si la bolsa no existe aún para ese año, es asignación inicial; si existe, es ajuste
            isAssign = getVacationBalanceUseCase.findOptional(identity.organizationId(), employeeId, req.periodYear()).isEmpty();
        }

        if (!isAssign && (reasonOrNotes == null || reasonOrNotes.isBlank())) {
            throw new InvalidVacationBalanceException("El motivo del ajuste administrativo es obligatorio.");
        }

        String canonicalPayload = VacationBalanceIdempotentCommand.buildCanonicalPayload(
                employeeId,
                isAssign ? "ASSIGN" : "ADJUST",
                req.periodYear(),
                days,
                reasonOrNotes
        );

        VacationBalanceIdempotentCommand command = new VacationBalanceIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                "/api/v1/employees/" + employeeId + "/vacation-balance",
                canonicalPayload,
                HttpStatus.OK.value(),
                objectMapper
        );

        final boolean finalIsAssign = isAssign;
        BusinessIdempotencyResult<VacationBalanceResponse> result = idempotentExecutor.execute(command, () -> {
            EmployeeVacationBalance balance;
            if (finalIsAssign) {
                balance = assignVacationBalanceUseCase.execute(
                        identity.organizationId(),
                        employeeId,
                        req.periodYear(),
                        days,
                        reasonOrNotes,
                        identity.userId()
                );
            } else {
                balance = adjustVacationBalanceUseCase.execute(
                        identity.organizationId(),
                        employeeId,
                        req.periodYear(),
                        days,
                        reasonOrNotes,
                        identity.userId()
                );
            }
            return VacationBalanceResponse.from(balance);
        });

        if (result instanceof BusinessIdempotencyResult.Proceed(var resp)) {
            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(resp);
        } else if (result instanceof BusinessIdempotencyResult.Replay(var resp)) {
            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .header("Idempotency-Replayed", "true")
                    .body(resp);
        } else if (result instanceof BusinessIdempotencyResult.KeyReused) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/idempotency-key-reused",
                    "Clave de idempotencia reutilizada", "La clave de idempotencia ya fue utilizada con una petición diferente.",
                    "IDEMPOTENCY_KEY_REUSED", httpRequest.getRequestURI());
        } else if (result instanceof BusinessIdempotencyResult.Expired) {
            return buildProblem(HttpStatus.CONFLICT, "/problems/idempotency-key-expired",
                    "Clave de idempotencia expirada", "La clave de idempotencia ha expirado.",
                    "IDEMPOTENCY_KEY_EXPIRED", httpRequest.getRequestURI());
        }
        throw new IllegalStateException("Resultado de idempotencia no soportado: " + result);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // 4. GET /api/v1/employees/{id}/vacation-balance/transactions?year={year}
    // ─────────────────────────────────────────────────────────────────────────────

    @GetMapping("/api/v1/employees/{id}/vacation-balance/transactions")
    public ResponseEntity<?> getEmployeeVacationTransactions(
            @PathVariable("id") UUID employeeId,
            @RequestParam(name = "year", required = false) Integer yearParam,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        boolean isSupervisorOrAdmin = "SUPERVISOR".equalsIgnoreCase(identity.role())
                || "ADMINISTRADOR".equalsIgnoreCase(identity.role());

        if (!isSupervisorOrAdmin) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo administradores o supervisores pueden consultar el libro mayor de vacaciones.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        if (employeeRepository.findById(identity.organizationId(), employeeId).isEmpty()) {
            return buildProblem(HttpStatus.NOT_FOUND, "/problems/employee-not-found",
                    "Colaborador no encontrado", "Colaborador no encontrado o inactivo en la organización.",
                    "EMPLOYEE_NOT_FOUND", httpRequest.getRequestURI());
        }

        if ("SUPERVISOR".equalsIgnoreCase(identity.role())) {
            boolean inScope = siteSecurityService.isEmployeeInSupervisorScope(
                    identity.organizationId(), identity.userId(), employeeId);
            if (!inScope) {
                return buildProblem(HttpStatus.NOT_FOUND, "/problems/employee-not-found",
                        "Colaborador no encontrado", "Colaborador no encontrado o inactivo en la organización.",
                        "EMPLOYEE_NOT_FOUND", httpRequest.getRequestURI());
            }
        }

        int year = resolveYearOrDefault(identity.organizationId(), yearParam);
        List<VacationBalanceTransaction> txs = getVacationLedgerUseCase.listByEmployeeAndYear(
                identity.organizationId(),
                employeeId,
                year
        );

        List<VacationTransactionResponse> responses = txs.stream()
                .map(VacationTransactionResponse::from)
                .toList();

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(responses);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // GESTIÓN DE EXCEPCIONES
    // ─────────────────────────────────────────────────────────────────────────────

    @ExceptionHandler(VacationBalanceNotFoundException.class)
    public ResponseEntity<ProblemDetailDto> handleNotFound(HttpServletRequest request, VacationBalanceNotFoundException ex) {
        return buildProblem(HttpStatus.NOT_FOUND, "/problems/vacation-balance-not-found",
                "Bolsa de vacaciones no encontrada", ex.getMessage(), "VACATION_BALANCE_NOT_FOUND", request.getRequestURI());
    }

    @ExceptionHandler(InsufficientVacationBalanceException.class)
    public ResponseEntity<ProblemDetailDto> handleInsufficient(HttpServletRequest request, InsufficientVacationBalanceException ex) {
        return buildProblem(HttpStatus.BAD_REQUEST, "/problems/insufficient-vacation-balance",
                "Saldo de vacaciones insuficiente", ex.getMessage(), "INSUFFICIENT_VACATION_BALANCE", request.getRequestURI());
    }

    @ExceptionHandler(DuplicateVacationBalanceException.class)
    public ResponseEntity<ProblemDetailDto> handleDuplicate(HttpServletRequest request, DuplicateVacationBalanceException ex) {
        return buildProblem(HttpStatus.CONFLICT, "/problems/duplicate-vacation-balance",
                "Bolsa de vacaciones ya existente", ex.getMessage(), "DUPLICATE_VACATION_BALANCE", request.getRequestURI());
    }

    @ExceptionHandler(VacationBalanceOptimisticLockException.class)
    public ResponseEntity<ProblemDetailDto> handleOptimisticLock(HttpServletRequest request, VacationBalanceOptimisticLockException ex) {
        return buildProblem(HttpStatus.CONFLICT, "/problems/vacation-balance-conflict",
                "Conflicto de versión de saldo de vacaciones", ex.getMessage(), "VACATION_BALANCE_CONFLICT", request.getRequestURI());
    }

    @ExceptionHandler(InvalidVacationBalanceException.class)
    public ResponseEntity<ProblemDetailDto> handleInvalid(HttpServletRequest request, InvalidVacationBalanceException ex) {
        return buildProblem(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/invalid-vacation-balance",
                "Datos de saldo de vacaciones inválidos", ex.getMessage(), "INVALID_VACATION_BALANCE", request.getRequestURI());
    }

    @ExceptionHandler(EmployeeNotFoundException.class)
    public ResponseEntity<ProblemDetailDto> handleEmployeeNotFound(HttpServletRequest request, EmployeeNotFoundException ex) {
        return buildProblem(HttpStatus.NOT_FOUND, "/problems/employee-not-found",
                "Colaborador no encontrado", ex.getMessage(), "EMPLOYEE_NOT_FOUND", request.getRequestURI());
    }

    @ExceptionHandler(EmployeeLinkRequiredException.class)
    public ResponseEntity<ProblemDetailDto> handleEmployeeLinkRequired(HttpServletRequest request, EmployeeLinkRequiredException ex) {
        return buildProblem(HttpStatus.FORBIDDEN, "/problems/employee-link-required",
                "Colaborador vinculado requerido", ex.getMessage(), "EMPLOYEE_LINK_REQUIRED", request.getRequestURI());
    }
}
