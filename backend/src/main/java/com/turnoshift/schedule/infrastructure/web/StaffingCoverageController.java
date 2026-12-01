package com.turnoshift.schedule.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.organization.application.SiteSecurityService;
import com.turnoshift.organization.domain.ActiveSiteView;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.organization.domain.SecondarySitePlanningLockedException;
import com.turnoshift.organization.domain.Site;
import com.turnoshift.organization.domain.SiteAccessDeniedException;
import com.turnoshift.organization.domain.SiteNotFoundException;
import com.turnoshift.organization.domain.SiteResourceMismatchException;
import com.turnoshift.schedule.application.coverage.CreateStaffingRequirementUseCase;
import com.turnoshift.schedule.application.coverage.DeleteStaffingRequirementUseCase;
import com.turnoshift.schedule.application.coverage.EvaluateOperationalCoverageUseCase;
import com.turnoshift.schedule.application.coverage.GetStaffingRequirementsUseCase;
import com.turnoshift.schedule.application.coverage.UpdateStaffingRequirementUseCase;
import com.turnoshift.schedule.domain.coverage.CoverageSource;
import com.turnoshift.schedule.domain.coverage.InvalidStaffingRequirementException;
import com.turnoshift.schedule.domain.coverage.OperationalCoverageReport;
import com.turnoshift.schedule.domain.coverage.StaffingRequirement;
import com.turnoshift.schedule.domain.coverage.StaffingRequirementConflictException;
import com.turnoshift.schedule.domain.coverage.StaffingRequirementNotFoundException;
import com.turnoshift.schedule.domain.coverage.StaffingRequirementWithPosition;
import com.turnoshift.schedule.domain.ports.DraftNotEditableException;
import com.turnoshift.schedule.domain.ports.DraftNotFoundException;
import com.turnoshift.schedule.domain.ports.DraftScheduleMismatchException;
import com.turnoshift.schedule.domain.ports.InvalidScheduleWeekStartException;
import com.turnoshift.schedule.domain.ports.StaffingRequirementRepository;
import com.turnoshift.schedule.infrastructure.idempotency.SchedulePlanningIdempotentCommand;
import com.turnoshift.schedule.infrastructure.web.dto.CreateStaffingRequirementRequest;
import com.turnoshift.schedule.infrastructure.web.dto.OperationalCoverageReportResponse;
import com.turnoshift.schedule.infrastructure.web.dto.StaffingRequirementResponse;
import com.turnoshift.schedule.infrastructure.web.dto.UpdateStaffingRequirementRequest;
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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Controlador REST para la gestión y evaluación de cobertura operativa de personal en TurnoShift.
 * <p>
 * Alcance:
 * <ul>
 *   <li>CRUD de requisitos de dotación por semana, sede, puesto y franja horaria dentro de un mismo día.</li>
 *   <li>Evaluación de cobertura por intervalos semiabiertos frente a borrador activo o publicación oficial.</li>
 *   <li>Aislamiento multiempresa y RBAC estricto (ADMINISTRADOR y SUPERVISOR).</li>
 * </ul>
 */
@RestController
public class StaffingCoverageController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json;charset=UTF-8");

    private final CreateStaffingRequirementUseCase createStaffingRequirementUseCase;
    private final UpdateStaffingRequirementUseCase updateStaffingRequirementUseCase;
    private final DeleteStaffingRequirementUseCase deleteStaffingRequirementUseCase;
    private final GetStaffingRequirementsUseCase getStaffingRequirementsUseCase;
    private final EvaluateOperationalCoverageUseCase evaluateOperationalCoverageUseCase;
    private final StaffingRequirementRepository staffingRequirementRepository;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final BusinessIdempotentOperationExecutor executor;
    private final ObjectMapper objectMapper;
    private final SiteSecurityService siteSecurityService;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public StaffingCoverageController(
            CreateStaffingRequirementUseCase createStaffingRequirementUseCase,
            UpdateStaffingRequirementUseCase updateStaffingRequirementUseCase,
            DeleteStaffingRequirementUseCase deleteStaffingRequirementUseCase,
            GetStaffingRequirementsUseCase getStaffingRequirementsUseCase,
            EvaluateOperationalCoverageUseCase evaluateOperationalCoverageUseCase,
            StaffingRequirementRepository staffingRequirementRepository,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            BusinessIdempotentOperationExecutor executor,
            ObjectMapper objectMapper,
            SiteSecurityService siteSecurityService
    ) {
        this.createStaffingRequirementUseCase = Objects.requireNonNull(createStaffingRequirementUseCase, "createStaffingRequirementUseCase no puede ser nulo");
        this.updateStaffingRequirementUseCase = Objects.requireNonNull(updateStaffingRequirementUseCase, "updateStaffingRequirementUseCase no puede ser nulo");
        this.deleteStaffingRequirementUseCase = Objects.requireNonNull(deleteStaffingRequirementUseCase, "deleteStaffingRequirementUseCase no puede ser nulo");
        this.getStaffingRequirementsUseCase = Objects.requireNonNull(getStaffingRequirementsUseCase, "getStaffingRequirementsUseCase no puede ser nulo");
        this.evaluateOperationalCoverageUseCase = Objects.requireNonNull(evaluateOperationalCoverageUseCase, "evaluateOperationalCoverageUseCase no puede ser nulo");
        this.staffingRequirementRepository = Objects.requireNonNull(staffingRequirementRepository, "staffingRequirementRepository no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.executor = Objects.requireNonNull(executor, "executor no puede ser nulo");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
        this.siteSecurityService = Objects.requireNonNull(siteSecurityService, "siteSecurityService no puede ser nulo");
    }

    // =========================================================================
    // 1. GET /api/v1/schedules/staffing-requirements
    // =========================================================================

    @GetMapping("/api/v1/schedules/staffing-requirements")
    public ResponseEntity<?> getRequirements(
            @RequestParam(name = "weekStart", required = false) String weekStartParam,
            @RequestParam(name = "siteId", required = false) String siteIdParam,
            @RequestParam(name = "date", required = false) String dateParam,
            @RequestParam(name = "positionId", required = false) String positionIdParam,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!isAuthorized(identity)) {
            return accessDeniedResponse(httpRequest);
        }

        if (weekStartParam == null || weekStartParam.isBlank()) {
            return validationFailedResponse(httpRequest, "El parámetro 'weekStart' es obligatorio.");
        }

        LocalDate weekStart;
        try {
            weekStart = LocalDate.parse(weekStartParam.trim());
        } catch (DateTimeParseException e) {
            return validationFailedResponse(httpRequest, "El parámetro 'weekStart' debe tener formato YYYY-MM-DD.");
        }

        if (weekStart.getDayOfWeek() != DayOfWeek.MONDAY) {
            return invalidWeekStartResponse(httpRequest, "La semana de planificación debe iniciar obligatoriamente en lunes. Fecha recibida: " + weekStart);
        }

        if (siteIdParam == null || siteIdParam.isBlank()) {
            return validationFailedResponse(httpRequest, "El parámetro 'siteId' es obligatorio.");
        }

        UUID siteId = parseUuid(siteIdParam);
        if (siteId == null) {
            return validationFailedResponse(httpRequest, "El parámetro 'siteId' debe ser un UUID válido.");
        }

        Site site = siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), siteId, identity.userId(), identity.role());

        LocalDate dateFilter = null;
        if (dateParam != null && !dateParam.isBlank()) {
            try {
                dateFilter = LocalDate.parse(dateParam.trim());
            } catch (DateTimeParseException e) {
                return validationFailedResponse(httpRequest, "El parámetro 'date' debe tener formato YYYY-MM-DD.");
            }
        }

        UUID positionIdFilter = parseUuid(positionIdParam);

        List<StaffingRequirementWithPosition> items = getStaffingRequirementsUseCase.execute(
                identity.organizationId(),
                siteId,
                weekStart,
                dateFilter,
                positionIdFilter
        );

        List<StaffingRequirementResponse> responses = items.stream()
                .map(StaffingRequirementResponse::from)
                .toList();

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(responses);
    }

    // =========================================================================
    // 2. POST /api/v1/schedules/staffing-requirements
    // =========================================================================

    @PostMapping("/api/v1/schedules/staffing-requirements")
    public ResponseEntity<?> createRequirement(
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody CreateStaffingRequirementRequest request,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!isAuthorized(identity)) {
            return accessDeniedResponse(httpRequest);
        }

        if (request == null) {
            return validationFailedResponse(httpRequest, "El cuerpo de la petición es obligatorio.");
        }
        if (request.weekStart() == null) {
            return validationFailedResponse(httpRequest, "weekStart es obligatorio.");
        }
        if (request.requirementDate() == null) {
            return validationFailedResponse(httpRequest, "requirementDate es obligatorio.");
        }
        if (request.positionId() == null) {
            return validationFailedResponse(httpRequest, "positionId es obligatorio.");
        }
        if (request.startTime() == null || request.endTime() == null) {
            return validationFailedResponse(httpRequest, "startTime y endTime son obligatorios.");
        }
        if (!request.startTime().isBefore(request.endTime())) {
            return validationFailedResponse(httpRequest, "startTime debe ser estrictamente anterior a endTime dentro del mismo día.");
        }
        if (request.minEmployees() <= 0) {
            return validationFailedResponse(httpRequest, "minEmployees debe ser mayor que cero.");
        }

        if (request.siteId() == null) {
            return validationFailedResponse(httpRequest, "El campo 'siteId' es obligatorio.");
        }

        Site site = siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), request.siteId(), identity.userId(), identity.role());
        UUID effectiveSiteId = site.id();

        CreateStaffingRequirementUseCase.CreateStaffingRequirementCommand command =
                new CreateStaffingRequirementUseCase.CreateStaffingRequirementCommand(
                        identity.organizationId(),
                        effectiveSiteId,
                        request.weekStart(),
                        request.requirementDate(),
                        request.positionId(),
                        request.startTime(),
                        request.endTime(),
                        request.minEmployees(),
                        identity.userId()
                );

        if (idempotencyKeyHeader != null && !idempotencyKeyHeader.isBlank()) {
            UUID idempotencyKey = parseUuid(idempotencyKeyHeader);
            if (idempotencyKey == null) {
                return validationFailedResponse(httpRequest, "El encabezado Idempotency-Key debe ser un UUID válido.");
            }

            String canonicalPayload = SchedulePlanningIdempotentCommand.buildCreateStaffingRequirementCanonicalPayload(
                    effectiveSiteId,
                    request.weekStart().toString(),
                    request.requirementDate().toString(),
                    request.positionId(),
                    request.startTime().toString(),
                    request.endTime().toString(),
                    request.minEmployees()
            );

            SchedulePlanningIdempotentCommand<StaffingRequirementResponse> idempotentCmd =
                    new SchedulePlanningIdempotentCommand<>(
                            identity.organizationId(),
                            identity.userId(),
                            idempotencyKey,
                            "POST",
                            "/api/v1/schedules/staffing-requirements",
                            canonicalPayload,
                            HttpStatus.CREATED.value(),
                            StaffingRequirementResponse.class,
                            objectMapper
                    );

            Supplier<StaffingRequirementResponse> effect = () -> {
                StaffingRequirementWithPosition created = createStaffingRequirementUseCase.execute(command);
                return StaffingRequirementResponse.from(created);
            };

            BusinessIdempotencyResult<StaffingRequirementResponse> result = executor.execute(idempotentCmd, effect);
            String locationUri = null;
            if (result instanceof BusinessIdempotencyResult.Proceed(var resp)) {
                locationUri = "/api/v1/schedules/staffing-requirements/" + resp.id();
            } else if (result instanceof BusinessIdempotencyResult.Replay(var resp)) {
                locationUri = "/api/v1/schedules/staffing-requirements/" + resp.id();
            }
            return renderIdempotencyResult(result, HttpStatus.CREATED.value(), locationUri, httpRequest);
        }

        StaffingRequirementWithPosition created = createStaffingRequirementUseCase.execute(command);
        StaffingRequirementResponse response = StaffingRequirementResponse.from(created);

        return ResponseEntity.created(URI.create("/api/v1/schedules/staffing-requirements/" + response.id()))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(response);
    }

    // =========================================================================
    // 3. PUT /api/v1/schedules/staffing-requirements/{id}
    // =========================================================================

    @PutMapping("/api/v1/schedules/staffing-requirements/{id}")
    public ResponseEntity<?> updateRequirement(
            @PathVariable("id") String idParam,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody UpdateStaffingRequirementRequest request,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!isAuthorized(identity)) {
            return accessDeniedResponse(httpRequest);
        }

        UUID id = parseUuid(idParam);
        if (id == null) {
            return validationFailedResponse(httpRequest, "El identificador del requisito debe ser un UUID válido.");
        }

        UUID siteId = siteSecurityService.findSiteIdByStaffingRequirementId(identity.organizationId(), id);
        siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), siteId, identity.userId(), identity.role());

        if (request == null) {
            return validationFailedResponse(httpRequest, "El cuerpo de la petición es obligatorio.");
        }
        if (request.requirementDate() == null) {
            return validationFailedResponse(httpRequest, "requirementDate es obligatorio.");
        }
        if (request.positionId() == null) {
            return validationFailedResponse(httpRequest, "positionId es obligatorio.");
        }
        if (request.startTime() == null || request.endTime() == null) {
            return validationFailedResponse(httpRequest, "startTime y endTime son obligatorios.");
        }
        if (!request.startTime().isBefore(request.endTime())) {
            return validationFailedResponse(httpRequest, "startTime debe ser estrictamente anterior a endTime dentro del mismo día.");
        }
        if (request.minEmployees() <= 0) {
            return validationFailedResponse(httpRequest, "minEmployees debe ser mayor que cero.");
        }
        if (request.expectedLockVersion() < 0) {
            return validationFailedResponse(httpRequest, "expectedLockVersion debe ser mayor o igual a 0.");
        }

        UpdateStaffingRequirementUseCase.UpdateStaffingRequirementCommand command =
                new UpdateStaffingRequirementUseCase.UpdateStaffingRequirementCommand(
                        identity.organizationId(),
                        id,
                        request.requirementDate(),
                        request.positionId(),
                        request.startTime(),
                        request.endTime(),
                        request.minEmployees(),
                        request.expectedLockVersion()
                );

        if (idempotencyKeyHeader != null && !idempotencyKeyHeader.isBlank()) {
            UUID idempotencyKey = parseUuid(idempotencyKeyHeader);
            if (idempotencyKey == null) {
                return validationFailedResponse(httpRequest, "El encabezado Idempotency-Key debe ser un UUID válido.");
            }

            String canonicalPayload = SchedulePlanningIdempotentCommand.buildUpdateStaffingRequirementCanonicalPayload(
                    request.requirementDate().toString(),
                    request.positionId(),
                    request.startTime().toString(),
                    request.endTime().toString(),
                    request.minEmployees(),
                    request.expectedLockVersion()
            );

            SchedulePlanningIdempotentCommand<StaffingRequirementResponse> idempotentCmd =
                    new SchedulePlanningIdempotentCommand<>(
                            identity.organizationId(),
                            identity.userId(),
                            idempotencyKey,
                            "PUT",
                            "/api/v1/schedules/staffing-requirements/" + id,
                            canonicalPayload,
                            HttpStatus.OK.value(),
                            StaffingRequirementResponse.class,
                            objectMapper
                    );

            Supplier<StaffingRequirementResponse> effect = () -> {
                StaffingRequirementWithPosition updated = updateStaffingRequirementUseCase.execute(command);
                return StaffingRequirementResponse.from(updated);
            };

            BusinessIdempotencyResult<StaffingRequirementResponse> result = executor.execute(idempotentCmd, effect);
            return renderIdempotencyResult(result, HttpStatus.OK.value(), null, httpRequest);
        }

        StaffingRequirementWithPosition updated = updateStaffingRequirementUseCase.execute(command);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(StaffingRequirementResponse.from(updated));
    }

    // =========================================================================
    // 4. DELETE /api/v1/schedules/staffing-requirements/{id}
    // =========================================================================

    @DeleteMapping("/api/v1/schedules/staffing-requirements/{id}")
    public ResponseEntity<?> deleteRequirement(
            @PathVariable("id") String idParam,
            @RequestParam(name = "expectedLockVersion", required = false) Long expectedLockVersion,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!isAuthorized(identity)) {
            return accessDeniedResponse(httpRequest);
        }

        UUID id = parseUuid(idParam);
        if (id == null) {
            return validationFailedResponse(httpRequest, "El identificador del requisito debe ser un UUID válido.");
        }

        UUID siteId = siteSecurityService.findSiteIdByStaffingRequirementId(identity.organizationId(), id);
        siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), siteId, identity.userId(), identity.role());

        long lockVersion;
        if (expectedLockVersion != null) {
            if (expectedLockVersion < 0) {
                return validationFailedResponse(httpRequest, "expectedLockVersion debe ser mayor o igual a 0.");
            }
            lockVersion = expectedLockVersion;
        } else {
            StaffingRequirement existing = staffingRequirementRepository.findById(identity.organizationId(), id)
                    .orElseThrow(() -> new StaffingRequirementNotFoundException("Requisito de dotación con ID " + id + " no encontrado."));
            lockVersion = existing.lockVersion();
        }

        deleteStaffingRequirementUseCase.execute(identity.organizationId(), id, lockVersion);

        return ResponseEntity.noContent().build();
    }

    // =========================================================================
    // 5. GET /api/v1/schedules/coverage
    // =========================================================================

    @GetMapping("/api/v1/schedules/coverage")
    public ResponseEntity<?> getCoverage(
            @RequestParam(name = "weekStart", required = false) String weekStartParam,
            @RequestParam(name = "siteId", required = false) String siteIdParam,
            @RequestParam(name = "source", required = false, defaultValue = "PUBLISHED") String sourceParam,
            @RequestParam(name = "draftId", required = false) String draftIdParam,
            @RequestParam(name = "date", required = false) String dateParam,
            @RequestParam(name = "positionId", required = false) String positionIdParam,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (!isAuthorized(identity)) {
            return accessDeniedResponse(httpRequest);
        }

        if (weekStartParam == null || weekStartParam.isBlank()) {
            return validationFailedResponse(httpRequest, "El parámetro 'weekStart' es obligatorio.");
        }

        LocalDate weekStart;
        try {
            weekStart = LocalDate.parse(weekStartParam.trim());
        } catch (DateTimeParseException e) {
            return validationFailedResponse(httpRequest, "El parámetro 'weekStart' debe tener formato YYYY-MM-DD.");
        }

        if (weekStart.getDayOfWeek() != DayOfWeek.MONDAY) {
            return invalidWeekStartResponse(httpRequest, "La semana de planificación debe iniciar obligatoriamente en lunes. Fecha recibida: " + weekStart);
        }

        if (siteIdParam == null || siteIdParam.isBlank()) {
            return validationFailedResponse(httpRequest, "El parámetro 'siteId' es obligatorio.");
        }

        UUID siteId = parseUuid(siteIdParam);
        if (siteId == null) {
            return validationFailedResponse(httpRequest, "El parámetro 'siteId' debe ser un UUID válido.");
        }

        Site site = siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), siteId, identity.userId(), identity.role());

        CoverageSource source;
        try {
            source = CoverageSource.valueOf(sourceParam.trim().toUpperCase());
        } catch (Exception e) {
            return validationFailedResponse(httpRequest, "El parámetro 'source' debe ser 'DRAFT' o 'PUBLISHED'.");
        }

        UUID draftId = parseUuid(draftIdParam);
        if (source == CoverageSource.DRAFT && draftId == null) {
            return validationFailedResponse(httpRequest, "El parámetro 'draftId' es obligatorio cuando source es 'DRAFT'.");
        }

        if (source == CoverageSource.DRAFT) {
            UUID draftSiteId = siteSecurityService.findSiteIdByDraftId(identity.organizationId(), draftId);
            siteSecurityService.validateResourceSiteMatch(site.id(), draftSiteId);
            siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), draftSiteId, identity.userId(), identity.role());
        }

        LocalDate dateFilter = null;
        if (dateParam != null && !dateParam.isBlank()) {
            try {
                dateFilter = LocalDate.parse(dateParam.trim());
            } catch (DateTimeParseException e) {
                return validationFailedResponse(httpRequest, "El parámetro 'date' debe tener formato YYYY-MM-DD.");
            }
        }

        UUID positionIdFilter = parseUuid(positionIdParam);

        ZoneId timeZone = organizationConfigurationRepository.findOrganizationById(identity.organizationId())
                .map(OrganizationView::timezoneId)
                .map(ZoneId::of)
                .orElse(ZoneId.of("UTC"));

        EvaluateOperationalCoverageUseCase.EvaluateCoverageQuery query =
                new EvaluateOperationalCoverageUseCase.EvaluateCoverageQuery(
                        identity.organizationId(),
                        siteId,
                        weekStart,
                        source,
                        draftId,
                        dateFilter,
                        positionIdFilter,
                        timeZone
                );

        OperationalCoverageReport report = evaluateOperationalCoverageUseCase.execute(query);
        OperationalCoverageReportResponse response = OperationalCoverageReportResponse.from(report);

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(response);
    }

    // =========================================================================
    // Manejo de Excepciones del Dominio
    // =========================================================================

    @ExceptionHandler(InvalidStaffingRequirementException.class)
    public ResponseEntity<ProblemDetailDto> handleInvalidStaffingRequirement(
            InvalidStaffingRequirementException e, HttpServletRequest request
    ) {
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "/problems/invalid-staffing-requirement", "Requisito de dotación inválido", e.getMessage(), "INVALID_STAFFING_REQUIREMENT", request);
    }

    @ExceptionHandler(StaffingRequirementNotFoundException.class)
    public ResponseEntity<ProblemDetailDto> handleStaffingRequirementNotFound(
            StaffingRequirementNotFoundException e, HttpServletRequest request
    ) {
        return buildProblemResponse(HttpStatus.NOT_FOUND, "/problems/staffing-requirement-not-found", "Requisito de dotación no encontrado", e.getMessage(), "STAFFING_REQUIREMENT_NOT_FOUND", request);
    }

    @ExceptionHandler(StaffingRequirementConflictException.class)
    public ResponseEntity<ProblemDetailDto> handleStaffingRequirementConflict(
            StaffingRequirementConflictException e, HttpServletRequest request
    ) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/staffing-requirement-conflict", "Conflicto de concurrencia en requisito de dotación", e.getMessage(), "STAFFING_REQUIREMENT_CONFLICT", request);
    }

    @ExceptionHandler(InvalidScheduleWeekStartException.class)
    public ResponseEntity<ProblemDetailDto> handleInvalidScheduleWeekStart(
            InvalidScheduleWeekStartException e, HttpServletRequest request
    ) {
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "/problems/invalid-schedule-week-start", "Semana inválida", e.getMessage(), "INVALID_SCHEDULE_WEEK_START", request);
    }

    @ExceptionHandler(DraftNotFoundException.class)
    public ResponseEntity<ProblemDetailDto> handleDraftNotFound(
            DraftNotFoundException e, HttpServletRequest request
    ) {
        return buildProblemResponse(HttpStatus.NOT_FOUND, "/problems/draft-not-found", "Borrador no encontrado", e.getMessage(), "DRAFT_NOT_FOUND", request);
    }

    @ExceptionHandler(DraftScheduleMismatchException.class)
    public ResponseEntity<ProblemDetailDto> handleDraftScheduleMismatch(
            DraftScheduleMismatchException e, HttpServletRequest request
    ) {
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "/problems/draft-schedule-mismatch", "Borrador no corresponde al cuadrante", e.getMessage(), "DRAFT_SCHEDULE_MISMATCH", request);
    }

    @ExceptionHandler(DraftNotEditableException.class)
    public ResponseEntity<ProblemDetailDto> handleDraftNotEditable(
            DraftNotEditableException e, HttpServletRequest request
    ) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/draft-not-editable", "Borrador no editable", e.getMessage(), "DRAFT_NOT_EDITABLE", request);
    }

    @ExceptionHandler(SiteNotFoundException.class)
    public ResponseEntity<ProblemDetailDto> handleSiteNotFound(SiteNotFoundException e, HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.NOT_FOUND, "/problems/site-not-found", "Sede no encontrada", e.getMessage(), "SITE_NOT_FOUND", request);
    }

    @ExceptionHandler(SiteAccessDeniedException.class)
    public ResponseEntity<ProblemDetailDto> handleSiteAccessDenied(SiteAccessDeniedException e, HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.FORBIDDEN, "/problems/site-access-denied", "Acceso a sede denegado", e.getMessage(), "SITE_ACCESS_DENIED", request);
    }

    @ExceptionHandler(SecondarySitePlanningLockedException.class)
    public ResponseEntity<ProblemDetailDto> handleSecondarySiteLocked(SecondarySitePlanningLockedException e, HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/secondary-site-planning-locked", "Planificación en sede secundaria bloqueada", e.getMessage(), "SECONDARY_SITE_PLANNING_LOCKED", request);
    }

    @ExceptionHandler(SiteResourceMismatchException.class)
    public ResponseEntity<ProblemDetailDto> handleSiteResourceMismatch(SiteResourceMismatchException e, HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/site-resource-mismatch", "Discordancia de sede en el recurso", e.getMessage(), "SITE_RESOURCE_MISMATCH", request);
    }

    // =========================================================================
    // Métodos auxiliares y respuestas estándar de problemas
    // =========================================================================

    private boolean isAuthorized(AuthenticatedIdentity identity) {
        return "ADMINISTRADOR".equalsIgnoreCase(identity.role())
                || "SUPERVISOR".equalsIgnoreCase(identity.role());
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

    private ResponseEntity<ProblemDetailDto> buildProblemResponse(
            HttpStatus status, String type, String title, String detail, String code, HttpServletRequest request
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

    private ResponseEntity<ProblemDetailDto> validationFailedResponse(HttpServletRequest request, String detail) {
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "/problems/validation-failed", "Error de validación", detail, "VALIDATION_FAILED", request);
    }

    private ResponseEntity<ProblemDetailDto> invalidWeekStartResponse(HttpServletRequest request, String detail) {
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "/problems/invalid-schedule-week-start", "Semana inválida", detail, "INVALID_SCHEDULE_WEEK_START", request);
    }

    private ResponseEntity<ProblemDetailDto> sessionRequiredResponse(HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.UNAUTHORIZED, "/problems/session-required", "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.", "SESSION_REQUIRED", request);
    }

    private ResponseEntity<ProblemDetailDto> noActiveSiteResponse(HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/no-active-site", "Sin sede activa", "La organización no cuenta con una sede activa.", "NO_ACTIVE_SITE", request);
    }

    private ResponseEntity<ProblemDetailDto> accessDeniedResponse(HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.FORBIDDEN, "/problems/access-denied", "Acceso denegado", "No tienes permisos suficientes para realizar esta acción.", "ACCESS_DENIED", request);
    }

    private Optional<AuthenticatedIdentity> getAuthenticatedIdentity() {
        Authentication auth = securityContextHolderStrategy.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedIdentity identity) {
            return Optional.of(identity);
        }
        return Optional.empty();
    }

    private UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
