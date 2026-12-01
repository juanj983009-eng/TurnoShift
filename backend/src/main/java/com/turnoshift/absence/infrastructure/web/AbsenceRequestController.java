package com.turnoshift.absence.infrastructure.web;

import com.turnoshift.absence.application.ApproveAbsenceRequestUseCase;
import com.turnoshift.absence.application.CancelAbsenceRequestUseCase;
import com.turnoshift.absence.application.CreateAbsenceRequestUseCase;
import com.turnoshift.absence.application.GetAbsenceRequestsUseCase;
import com.turnoshift.absence.application.RejectAbsenceRequestUseCase;
import com.turnoshift.absence.domain.AbsenceRequest;
import com.turnoshift.absence.domain.AbsenceRequestStatus;
import com.turnoshift.absence.domain.exceptions.AbsenceRequestConflictException;
import com.turnoshift.absence.domain.exceptions.AbsenceRequestNotFoundException;
import com.turnoshift.absence.domain.exceptions.InvalidAbsenceRequestException;
import com.turnoshift.absence.infrastructure.idempotency.AbsenceRequestIdempotentCommand;
import com.turnoshift.absence.infrastructure.web.dto.AbsenceRequestResponse;
import com.turnoshift.absence.infrastructure.web.dto.CreateAbsenceRequestDto;
import com.turnoshift.absence.infrastructure.web.dto.ReviewAbsenceRequestDto;
import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.organization.application.SiteSecurityService;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.ports.EmployeeLinkRequiredException;
import com.turnoshift.schedule.domain.ports.PlanningOperationBusyException;
import com.turnoshift.schedule.domain.ports.PublishedAssignmentConflictException;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import com.turnoshift.security.idempotency.BusinessIdempotencyResult;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
import com.turnoshift.team.domain.Employee;
import com.turnoshift.team.domain.EmployeeRepository;
import com.turnoshift.unavailability.domain.exceptions.EmployeeNotFoundException;
import com.turnoshift.unavailability.domain.exceptions.PastIntervalModificationProhibitedException;
import com.turnoshift.vacation.domain.VacationRequestBreakdownRepository;
import com.turnoshift.vacation.domain.exceptions.DuplicateVacationBalanceException;
import com.turnoshift.vacation.domain.exceptions.InsufficientVacationBalanceException;
import com.turnoshift.vacation.domain.exceptions.VacationBalanceNotFoundException;
import com.turnoshift.vacation.domain.exceptions.VacationBalanceOptimisticLockException;
import com.turnoshift.vacation.infrastructure.web.dto.ConflictingShiftDto;
import com.turnoshift.vacation.infrastructure.web.dto.PublishedConflictProblemDetailDto;
import com.turnoshift.vacation.infrastructure.web.dto.VacationBreakdownDto;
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

import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@RestController
public class AbsenceRequestController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json;charset=UTF-8");

    private final CreateAbsenceRequestUseCase createAbsenceRequestUseCase;
    private final CancelAbsenceRequestUseCase cancelAbsenceRequestUseCase;
    private final ApproveAbsenceRequestUseCase approveAbsenceRequestUseCase;
    private final RejectAbsenceRequestUseCase rejectAbsenceRequestUseCase;
    private final GetAbsenceRequestsUseCase getAbsenceRequestsUseCase;
    private final EmployeeRepository employeeRepository;
    private final BusinessIdempotentOperationExecutor idempotentExecutor;
    private final ObjectMapper objectMapper;
    private final SiteSecurityService siteSecurityService;
    private final VacationRequestBreakdownRepository vacationRequestBreakdownRepository;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public AbsenceRequestController(
            CreateAbsenceRequestUseCase createAbsenceRequestUseCase,
            CancelAbsenceRequestUseCase cancelAbsenceRequestUseCase,
            ApproveAbsenceRequestUseCase approveAbsenceRequestUseCase,
            RejectAbsenceRequestUseCase rejectAbsenceRequestUseCase,
            GetAbsenceRequestsUseCase getAbsenceRequestsUseCase,
            EmployeeRepository employeeRepository,
            BusinessIdempotentOperationExecutor idempotentExecutor,
            ObjectMapper objectMapper,
            SiteSecurityService siteSecurityService,
            @Autowired(required = false) VacationRequestBreakdownRepository vacationRequestBreakdownRepository
    ) {
        this.createAbsenceRequestUseCase = Objects.requireNonNull(createAbsenceRequestUseCase, "createAbsenceRequestUseCase no puede ser nulo");
        this.cancelAbsenceRequestUseCase = Objects.requireNonNull(cancelAbsenceRequestUseCase, "cancelAbsenceRequestUseCase no puede ser nulo");
        this.approveAbsenceRequestUseCase = Objects.requireNonNull(approveAbsenceRequestUseCase, "approveAbsenceRequestUseCase no puede ser nulo");
        this.rejectAbsenceRequestUseCase = Objects.requireNonNull(rejectAbsenceRequestUseCase, "rejectAbsenceRequestUseCase no puede ser nulo");
        this.getAbsenceRequestsUseCase = Objects.requireNonNull(getAbsenceRequestsUseCase, "getAbsenceRequestsUseCase no puede ser nulo");
        this.employeeRepository = Objects.requireNonNull(employeeRepository, "employeeRepository no puede ser nulo");
        this.idempotentExecutor = Objects.requireNonNull(idempotentExecutor, "idempotentExecutor no puede ser nulo");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
        this.siteSecurityService = Objects.requireNonNull(siteSecurityService, "siteSecurityService no puede ser nulo");
        this.vacationRequestBreakdownRepository = vacationRequestBreakdownRepository;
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

    private AbsenceRequestResponse toResponse(UUID orgId, AbsenceRequest request) {
        Optional<Employee> emp = employeeRepository.findById(orgId, request.getEmployeeId());
        String code = emp.map(Employee::code).orElse(null);
        String displayName = emp.map(Employee::displayName).orElse(null);
        List<VacationBreakdownDto> breakdowns = List.of();
        if ("VACACIONES".equalsIgnoreCase(request.getReasonCode()) && vacationRequestBreakdownRepository != null) {
            breakdowns = vacationRequestBreakdownRepository.findByAbsenceRequest(orgId, request.getId())
                    .stream()
                    .map(b -> new VacationBreakdownDto(b.getPeriodYear(), b.getDaysRequested()))
                    .toList();
        }
        return AbsenceRequestResponse.from(request, code, displayName, breakdowns);
    }

    private List<AbsenceRequestResponse> toResponses(UUID orgId, List<AbsenceRequest> list) {
        return list.stream().map(r -> toResponse(orgId, r)).toList();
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

    // ─────────────────────────────────────────────────────────────────────────────
    // COLABORADOR: MIS SOLICITUDES DE AUSENCIA
    // ─────────────────────────────────────────────────────────────────────────────

    @PostMapping("/api/v1/me/absence-requests")
    public ResponseEntity<?> createMyAbsenceRequest(
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody CreateAbsenceRequestDto dto,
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
                    "Acceso denegado", "Solo los colaboradores pueden crear solicitudes de ausencia personales.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        if (identity.employeeId() == null) {
            throw new EmployeeLinkRequiredException("La cuenta debe estar vinculada a un colaborador.");
        }

        UUID idempotencyKey = parseUuid(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-idempotency-key",
                    "Cabecera inválida", "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.",
                    "INVALID_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        if (dto == null || dto.startsAt() == null || dto.endsAt() == null || dto.reasonCode() == null || dto.reasonCode().isBlank()) {
            throw new InvalidAbsenceRequestException("El periodo (inicio y fin) y el motivo de la ausencia son obligatorios.");
        }

        String canonicalPayload = AbsenceRequestIdempotentCommand.buildCreateCanonicalPayload(
                dto.startsAt().toString(),
                dto.endsAt().toString(),
                dto.reasonCode(),
                dto.explanation()
        );

        AbsenceRequestIdempotentCommand command = new AbsenceRequestIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                "/api/v1/me/absence-requests",
                canonicalPayload,
                HttpStatus.CREATED.value(),
                objectMapper
        );

        BusinessIdempotencyResult<AbsenceRequestResponse> result = idempotentExecutor.execute(command, () -> {
            AbsenceRequest created = createAbsenceRequestUseCase.execute(
                    identity.organizationId(),
                    identity.employeeId(),
                    dto.startsAt(),
                    dto.endsAt(),
                    dto.reasonCode(),
                    dto.explanation(),
                    identity.userId()
            );
            return toResponse(identity.organizationId(), created);
        });

        String locationUri = null;
        if (result instanceof BusinessIdempotencyResult.Proceed(var resp)) {
            locationUri = "/api/v1/me/absence-requests/" + resp.id();
        } else if (result instanceof BusinessIdempotencyResult.Replay(var resp)) {
            locationUri = "/api/v1/me/absence-requests/" + resp.id();
        }

        return renderIdempotencyResult(result, HttpStatus.CREATED.value(), locationUri, httpRequest);
    }

    @GetMapping("/api/v1/me/absence-requests")
    public ResponseEntity<?> getMyAbsenceRequests(HttpServletRequest httpRequest) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return buildProblem(HttpStatus.UNAUTHORIZED, "/problems/session-required",
                    "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.",
                    "SESSION_REQUIRED", httpRequest.getRequestURI());
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!"COLABORADOR".equalsIgnoreCase(identity.role())) {
            return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                    "Acceso denegado", "Solo los colaboradores pueden consultar sus solicitudes de ausencia.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        if (identity.employeeId() == null) {
            throw new EmployeeLinkRequiredException("La cuenta debe estar vinculada a un colaborador.");
        }

        List<AbsenceRequest> list = getAbsenceRequestsUseCase.listByEmployee(identity.organizationId(), identity.employeeId());
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(toResponses(identity.organizationId(), list));
    }

    @PostMapping("/api/v1/me/absence-requests/{id}/cancel")
    public ResponseEntity<?> cancelMyAbsenceRequest(
            @PathVariable("id") UUID id,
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
                    "Acceso denegado", "Solo los colaboradores pueden retirar sus solicitudes de ausencia.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        if (identity.employeeId() == null) {
            throw new EmployeeLinkRequiredException("La cuenta debe estar vinculada a un colaborador.");
        }

        UUID idempotencyKey = parseUuid(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-idempotency-key",
                    "Cabecera inválida", "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.",
                    "INVALID_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        String canonicalPayload = AbsenceRequestIdempotentCommand.buildActionCanonicalPayload(id, "CANCEL");

        AbsenceRequestIdempotentCommand command = new AbsenceRequestIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                "/api/v1/me/absence-requests/" + id + "/cancel",
                canonicalPayload,
                HttpStatus.OK.value(),
                objectMapper
        );

        BusinessIdempotencyResult<AbsenceRequestResponse> result = idempotentExecutor.execute(command, () -> {
            AbsenceRequest cancelled = cancelAbsenceRequestUseCase.execute(
                    identity.organizationId(),
                    id,
                    identity.employeeId()
            );
            return toResponse(identity.organizationId(), cancelled);
        });

        return renderIdempotencyResult(result, HttpStatus.OK.value(), null, httpRequest);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // ADMINISTRADOR Y SUPERVISOR: GESTIÓN DE SOLICITUDES
    // ─────────────────────────────────────────────────────────────────────────────

    @GetMapping("/api/v1/absence-requests")
    public ResponseEntity<?> getOrganizationAbsenceRequests(
            @RequestParam(name = "status", required = false) AbsenceRequestStatus status,
            @RequestParam(name = "employeeId", required = false) UUID employeeId,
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
                    "Acceso denegado", "Solo administradores o supervisores pueden consultar las solicitudes organizacionales.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        List<AbsenceRequest> list = getAbsenceRequestsUseCase.listByOrganization(
                identity.organizationId(),
                status,
                employeeId
        );

        if ("SUPERVISOR".equalsIgnoreCase(identity.role())) {
            list = list.stream()
                    .filter(req -> siteSecurityService.isEmployeeInSupervisorScope(
                            identity.organizationId(), identity.userId(), req.getEmployeeId()))
                    .toList();
        }

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(toResponses(identity.organizationId(), list));
    }

    @GetMapping("/api/v1/absence-requests/{id}")
    public ResponseEntity<?> getAbsenceRequestById(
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

        boolean isSupervisorOrAdmin = "SUPERVISOR".equalsIgnoreCase(identity.role())
                || "ADMINISTRADOR".equalsIgnoreCase(identity.role());

        AbsenceRequest request = getAbsenceRequestsUseCase.getById(identity.organizationId(), id)
                .orElseThrow(() -> new AbsenceRequestNotFoundException("Solicitud de ausencia no encontrada."));

        if (!isSupervisorOrAdmin) {
            // Un colaborador solo puede acceder a su propia solicitud
            if (!request.getEmployeeId().equals(identity.employeeId())) {
                return buildProblem(HttpStatus.NOT_FOUND, "/problems/absence-request-not-found",
                        "Solicitud no encontrada", "Solicitud de ausencia no encontrada.",
                        "ABSENCE_REQUEST_NOT_FOUND", httpRequest.getRequestURI());
            }
        } else if ("SUPERVISOR".equalsIgnoreCase(identity.role())) {
            boolean inScope = siteSecurityService.isEmployeeInSupervisorScope(
                    identity.organizationId(), identity.userId(), request.getEmployeeId());
            if (!inScope) {
                return buildProblem(HttpStatus.NOT_FOUND, "/problems/absence-request-not-found",
                        "Solicitud no encontrada", "Solicitud de ausencia no encontrada.",
                        "ABSENCE_REQUEST_NOT_FOUND", httpRequest.getRequestURI());
            }
        }

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(toResponse(identity.organizationId(), request));
    }

    @PostMapping("/api/v1/absence-requests/{id}/approve")
    public ResponseEntity<?> approveAbsenceRequest(
            @PathVariable("id") UUID id,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody(required = false) ReviewAbsenceRequestDto dto,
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
                    "Acceso denegado", "Solo administradores o supervisores pueden aprobar solicitudes de ausencia.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        AbsenceRequest targetRequest = getAbsenceRequestsUseCase.getById(identity.organizationId(), id)
                .orElseThrow(() -> new AbsenceRequestNotFoundException("Solicitud de ausencia no encontrada."));

        if ("SUPERVISOR".equalsIgnoreCase(identity.role())) {
            boolean inScope = siteSecurityService.isEmployeeInSupervisorScope(
                    identity.organizationId(), identity.userId(), targetRequest.getEmployeeId());
            if (!inScope) {
                return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                        "Acceso denegado", "El supervisor no tiene autorización para gestionar solicitudes de colaboradores fuera de sus sedes asignadas.",
                        "ACCESS_DENIED", httpRequest.getRequestURI());
            }
        }

        UUID idempotencyKey = parseUuid(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-idempotency-key",
                    "Cabecera inválida", "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.",
                    "INVALID_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        String comment = dto != null ? dto.comment() : null;
        String canonicalPayload = AbsenceRequestIdempotentCommand.buildActionCanonicalPayload(id, comment);

        AbsenceRequestIdempotentCommand command = new AbsenceRequestIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                "/api/v1/absence-requests/" + id + "/approve",
                canonicalPayload,
                HttpStatus.OK.value(),
                objectMapper
        );

        BusinessIdempotencyResult<AbsenceRequestResponse> result = idempotentExecutor.execute(command, () -> {
            AbsenceRequest approved = approveAbsenceRequestUseCase.execute(
                    identity.organizationId(),
                    id,
                    comment,
                    identity.userId()
            );
            return toResponse(identity.organizationId(), approved);
        });

        return renderIdempotencyResult(result, HttpStatus.OK.value(), null, httpRequest);
    }

    @PostMapping("/api/v1/absence-requests/{id}/reject")
    public ResponseEntity<?> rejectAbsenceRequest(
            @PathVariable("id") UUID id,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody(required = false) ReviewAbsenceRequestDto dto,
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
                    "Acceso denegado", "Solo administradores o supervisores pueden rechazar solicitudes de ausencia.",
                    "ACCESS_DENIED", httpRequest.getRequestURI());
        }

        AbsenceRequest targetRequest = getAbsenceRequestsUseCase.getById(identity.organizationId(), id)
                .orElseThrow(() -> new AbsenceRequestNotFoundException("Solicitud de ausencia no encontrada."));

        if ("SUPERVISOR".equalsIgnoreCase(identity.role())) {
            boolean inScope = siteSecurityService.isEmployeeInSupervisorScope(
                    identity.organizationId(), identity.userId(), targetRequest.getEmployeeId());
            if (!inScope) {
                return buildProblem(HttpStatus.FORBIDDEN, "/problems/access-denied",
                        "Acceso denegado", "El supervisor no tiene autorización para gestionar solicitudes de colaboradores fuera de sus sedes asignadas.",
                        "ACCESS_DENIED", httpRequest.getRequestURI());
            }
        }

        UUID idempotencyKey = parseUuid(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return buildProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-idempotency-key",
                    "Cabecera inválida", "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.",
                    "INVALID_IDEMPOTENCY_KEY", httpRequest.getRequestURI());
        }

        String comment = dto != null ? dto.comment() : null;
        String canonicalPayload = AbsenceRequestIdempotentCommand.buildActionCanonicalPayload(id, comment);

        AbsenceRequestIdempotentCommand command = new AbsenceRequestIdempotentCommand(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                "/api/v1/absence-requests/" + id + "/reject",
                canonicalPayload,
                HttpStatus.OK.value(),
                objectMapper
        );

        BusinessIdempotencyResult<AbsenceRequestResponse> result = idempotentExecutor.execute(command, () -> {
            AbsenceRequest rejected = rejectAbsenceRequestUseCase.execute(
                    identity.organizationId(),
                    id,
                    comment,
                    identity.userId()
            );
            return toResponse(identity.organizationId(), rejected);
        });

        return renderIdempotencyResult(result, HttpStatus.OK.value(), null, httpRequest);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // GESTIÓN DE EXCEPCIONES
    // ─────────────────────────────────────────────────────────────────────────────

    @ExceptionHandler(AbsenceRequestNotFoundException.class)
    public ResponseEntity<ProblemDetailDto> handleNotFound(HttpServletRequest request, AbsenceRequestNotFoundException ex) {
        return buildProblem(HttpStatus.NOT_FOUND, "/problems/absence-request-not-found",
                "Solicitud no encontrada", ex.getMessage(), "ABSENCE_REQUEST_NOT_FOUND", request.getRequestURI());
    }

    @ExceptionHandler(AbsenceRequestConflictException.class)
    public ResponseEntity<ProblemDetailDto> handleConflict(HttpServletRequest request, AbsenceRequestConflictException ex) {
        return buildProblem(HttpStatus.CONFLICT, "/problems/absence-request-conflict",
                "Conflicto de solicitud de ausencia", ex.getMessage(), "ABSENCE_REQUEST_CONFLICT", request.getRequestURI());
    }

    @ExceptionHandler(InvalidAbsenceRequestException.class)
    public ResponseEntity<ProblemDetailDto> handleInvalid(HttpServletRequest request, InvalidAbsenceRequestException ex) {
        return buildProblem(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/invalid-absence-request",
                "Datos de solicitud inválidos", ex.getMessage(), "INVALID_ABSENCE_REQUEST", request.getRequestURI());
    }

    @ExceptionHandler(PublishedAssignmentConflictException.class)
    public ResponseEntity<?> handlePublishedConflict(HttpServletRequest request, PublishedAssignmentConflictException ex) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        List<PublishedShiftRecord> allConflicting = ex.getConflictingShifts();

        List<ConflictingShiftDto> visibleShifts = List.of();
        boolean hasExternalConflicts = false;

        if (identityOpt.isPresent()) {
            AuthenticatedIdentity identity = identityOpt.get();
            if ("ADMINISTRADOR".equalsIgnoreCase(identity.role())) {
                visibleShifts = allConflicting.stream()
                        .map(s -> new ConflictingShiftDto(s.assignmentId(), s.startsAt(), s.endsAt(), s.siteId(), s.siteName(), s.positionNameSnapshot()))
                        .toList();
            } else if ("SUPERVISOR".equalsIgnoreCase(identity.role())) {
                Set<UUID> supervisorSiteIds = siteSecurityService.getSupervisorAuthorizedSiteIds(identity.organizationId(), identity.userId());
                visibleShifts = allConflicting.stream()
                        .filter(s -> s.siteId() != null && supervisorSiteIds.contains(s.siteId()))
                        .map(s -> new ConflictingShiftDto(s.assignmentId(), s.startsAt(), s.endsAt(), s.siteId(), s.siteName(), s.positionNameSnapshot()))
                        .toList();
                if (visibleShifts.size() < allConflicting.size()) {
                    hasExternalConflicts = true;
                }
            }
        } else {
            visibleShifts = allConflicting.stream()
                    .map(s -> new ConflictingShiftDto(s.assignmentId(), s.startsAt(), s.endsAt(), s.siteId(), s.siteName(), s.positionNameSnapshot()))
                    .toList();
        }

        String detail;
        if (hasExternalConflicts && visibleShifts.isEmpty()) {
            detail = "No se pueden aprobar las vacaciones porque el colaborador tiene turnos publicados en conflicto en sedes fuera de su alcance de supervisión. Debe coordinar la reorganización de los turnos antes de autorizar la ausencia.";
        } else if (hasExternalConflicts) {
            detail = String.format("No se pueden aprobar las vacaciones porque el colaborador tiene turnos publicados en conflicto (%d en sus sedes autorizadas y otros en sedes fuera de su alcance). Debe reorganizar o desasignar los turnos antes de autorizar la ausencia.", visibleShifts.size());
        } else if (!visibleShifts.isEmpty()) {
            detail = String.format("No se pueden aprobar las vacaciones porque el colaborador tiene %d turno(s) publicado(s) en ese intervalo. Debe reorganizar o desasignar los turnos en el planificador antes de autorizar la ausencia.", visibleShifts.size());
        } else {
            detail = ex.getMessage();
        }

        PublishedConflictProblemDetailDto problem = new PublishedConflictProblemDetailDto(
                "/problems/published-assignment-conflict",
                "Conflicto con turnos publicados vigentes",
                HttpStatus.CONFLICT.value(),
                detail,
                request.getRequestURI(),
                "PUBLISHED_ASSIGNMENT_CONFLICT",
                UUID.randomUUID().toString(),
                visibleShifts,
                hasExternalConflicts
        );

        return ResponseEntity.status(HttpStatus.CONFLICT)
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(problem);
    }

    @ExceptionHandler(InsufficientVacationBalanceException.class)
    public ResponseEntity<ProblemDetailDto> handleInsufficientVacationBalance(HttpServletRequest request, InsufficientVacationBalanceException ex) {
        return buildProblem(HttpStatus.BAD_REQUEST, "/problems/insufficient-vacation-balance",
                "Saldo de vacaciones insuficiente", ex.getMessage(), "INSUFFICIENT_VACATION_BALANCE", request.getRequestURI());
    }

    @ExceptionHandler(VacationBalanceNotFoundException.class)
    public ResponseEntity<ProblemDetailDto> handleVacationBalanceNotFound(HttpServletRequest request, VacationBalanceNotFoundException ex) {
        return buildProblem(HttpStatus.NOT_FOUND, "/problems/vacation-balance-not-found",
                "Bolsa de vacaciones no encontrada", ex.getMessage(), "VACATION_BALANCE_NOT_FOUND", request.getRequestURI());
    }

    @ExceptionHandler(DuplicateVacationBalanceException.class)
    public ResponseEntity<ProblemDetailDto> handleDuplicateVacationBalance(HttpServletRequest request, DuplicateVacationBalanceException ex) {
        return buildProblem(HttpStatus.CONFLICT, "/problems/duplicate-vacation-balance",
                "Bolsa de vacaciones ya existente", ex.getMessage(), "DUPLICATE_VACATION_BALANCE", request.getRequestURI());
    }

    @ExceptionHandler(VacationBalanceOptimisticLockException.class)
    public ResponseEntity<ProblemDetailDto> handleVacationBalanceConflict(HttpServletRequest request, VacationBalanceOptimisticLockException ex) {
        return buildProblem(HttpStatus.CONFLICT, "/problems/vacation-balance-conflict",
                "Conflicto de versión de saldo de vacaciones", ex.getMessage(), "VACATION_BALANCE_CONFLICT", request.getRequestURI());
    }

    @ExceptionHandler(PastIntervalModificationProhibitedException.class)
    public ResponseEntity<ProblemDetailDto> handlePastInterval(HttpServletRequest request, PastIntervalModificationProhibitedException ex) {
        return buildProblem(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/past-interval-prohibited",
                "Intervalo en el pasado no permitido", ex.getMessage(), "PAST_INTERVAL_PROHIBITED", request.getRequestURI());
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

    @ExceptionHandler(PlanningOperationBusyException.class)
    public ResponseEntity<ProblemDetailDto> handleBusy(HttpServletRequest request, PlanningOperationBusyException ex) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.RETRY_AFTER, "1")
                .body(new ProblemDetailDto(
                        "/problems/planning-operation-busy",
                        "Operación de planificación ocupada",
                        HttpStatus.SERVICE_UNAVAILABLE.value(),
                        ex.getMessage(),
                        request.getRequestURI(),
                        "PLANNING_OPERATION_BUSY",
                        UUID.randomUUID().toString(),
                        List.of()
                ));
    }
}
