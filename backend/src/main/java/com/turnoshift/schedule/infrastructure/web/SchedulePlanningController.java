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
import com.turnoshift.schedule.application.AddDraftAssignmentUseCase;
import com.turnoshift.schedule.application.CreateScheduleDraftUseCase;
import com.turnoshift.schedule.application.DiscardScheduleDraftUseCase;
import com.turnoshift.schedule.application.GetScheduleDraftUseCase;
import com.turnoshift.schedule.application.GetWeeklyScheduleUseCase;
import com.turnoshift.schedule.application.PreviewSchedulePublicationUseCase;
import com.turnoshift.schedule.application.PublishScheduleCommand;
import com.turnoshift.schedule.application.PublishScheduleDraftUseCase;
import com.turnoshift.schedule.application.RemoveDraftAssignmentUseCase;
import com.turnoshift.schedule.application.ScheduleDraftView;
import com.turnoshift.schedule.application.UpdateDraftAssignmentUseCase;
import com.turnoshift.schedule.application.ValidateScheduleDraftUseCase;
import com.turnoshift.schedule.application.WeeklyScheduleExportData;
import com.turnoshift.schedule.application.WeeklyScheduleStateView;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.ScheduleConcurrentModificationException;
import com.turnoshift.schedule.domain.ScheduleDataAccessException;
import com.turnoshift.schedule.domain.SchedulePublication;
import com.turnoshift.schedule.domain.SchedulePublicationChangedException;
import com.turnoshift.schedule.domain.ports.AssignmentOutsideWeekException;
import com.turnoshift.schedule.domain.ports.DraftAlreadyExistsException;
import com.turnoshift.schedule.domain.ports.DraftAssignmentNotFoundException;
import com.turnoshift.schedule.domain.ports.DraftNotEditableException;
import com.turnoshift.schedule.domain.ports.DraftNotFoundException;
import com.turnoshift.schedule.domain.ports.DraftOutdatedException;
import com.turnoshift.schedule.domain.ports.EmptyScheduleConfirmationRequiredException;
import com.turnoshift.schedule.domain.ports.InvalidScheduleWeekStartException;
import com.turnoshift.schedule.domain.ports.PastShiftModificationProhibitedException;
import com.turnoshift.schedule.domain.ports.PlanningOperationBusyException;
import com.turnoshift.schedule.domain.ports.PolicyNotConfiguredException;
import com.turnoshift.schedule.domain.ports.PreviousWeekNotPublishedException;
import com.turnoshift.schedule.domain.ports.PublicationBlockedByErrorsException;
import com.turnoshift.schedule.domain.ports.PublishedAssignmentConflictException;
import com.turnoshift.schedule.domain.ports.ScheduleAlreadyPublishedException;
import com.turnoshift.schedule.domain.ports.TemplateNotFoundException;
import com.turnoshift.schedule.domain.ports.TimezoneTransitionConflictException;
import com.turnoshift.schedule.domain.ports.UnacknowledgedWarningsException;
import com.turnoshift.schedule.domain.ports.ValidationFingerprintMismatchException;
import com.turnoshift.schedule.domain.validation.ScheduleValidationResult;
import com.turnoshift.schedule.infrastructure.excel.WeeklyScheduleExcelExporter;
import com.turnoshift.schedule.infrastructure.idempotency.SchedulePlanningIdempotentCommand;
import com.turnoshift.team.domain.Employee;
import com.turnoshift.team.domain.EmployeeRepository;
import com.turnoshift.schedule.infrastructure.web.dto.AddDraftAssignmentRequest;
import com.turnoshift.schedule.infrastructure.web.dto.CreateScheduleDraftRequest;
import com.turnoshift.schedule.infrastructure.web.dto.DiscardDraftRequest;
import com.turnoshift.schedule.infrastructure.web.dto.PublicationPreviewResponse;
import com.turnoshift.schedule.infrastructure.web.dto.PublishScheduleDraftRequest;
import com.turnoshift.schedule.infrastructure.web.dto.RemoveDraftAssignmentRequest;
import com.turnoshift.schedule.infrastructure.web.dto.ScheduleDraftDetailResponse;
import com.turnoshift.schedule.infrastructure.web.dto.ScheduleDraftResponse;
import com.turnoshift.schedule.infrastructure.web.dto.SchedulePublicationResponse;
import com.turnoshift.schedule.infrastructure.web.dto.ScheduleValidationResponse;
import com.turnoshift.schedule.infrastructure.web.dto.UpdateDraftAssignmentRequest;
import com.turnoshift.schedule.infrastructure.web.dto.ValidationBlockingErrorResponse;
import com.turnoshift.schedule.infrastructure.web.dto.ValidationWarningResponse;
import com.turnoshift.schedule.infrastructure.web.dto.WeeklyScheduleStateResponse;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

@RestController
public class SchedulePlanningController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json;charset=UTF-8");

    private final GetWeeklyScheduleUseCase getWeeklyScheduleUseCase;
    private final CreateScheduleDraftUseCase createScheduleDraftUseCase;
    private final GetScheduleDraftUseCase getScheduleDraftUseCase;
    private final AddDraftAssignmentUseCase addDraftAssignmentUseCase;
    private final UpdateDraftAssignmentUseCase updateDraftAssignmentUseCase;
    private final RemoveDraftAssignmentUseCase removeDraftAssignmentUseCase;
    private final DiscardScheduleDraftUseCase discardScheduleDraftUseCase;
    private final ValidateScheduleDraftUseCase validateScheduleDraftUseCase;
    private final PreviewSchedulePublicationUseCase previewSchedulePublicationUseCase;
    private final PublishScheduleDraftUseCase publishScheduleDraftUseCase;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final BusinessIdempotentOperationExecutor executor;
    private final ObjectMapper objectMapper;
    private final WeeklyScheduleExcelExporter weeklyScheduleExcelExporter;
    private final EmployeeRepository employeeRepository;
    private final SiteSecurityService siteSecurityService;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public SchedulePlanningController(
            GetWeeklyScheduleUseCase getWeeklyScheduleUseCase,
            CreateScheduleDraftUseCase createScheduleDraftUseCase,
            GetScheduleDraftUseCase getScheduleDraftUseCase,
            AddDraftAssignmentUseCase addDraftAssignmentUseCase,
            UpdateDraftAssignmentUseCase updateDraftAssignmentUseCase,
            RemoveDraftAssignmentUseCase removeDraftAssignmentUseCase,
            DiscardScheduleDraftUseCase discardScheduleDraftUseCase,
            ValidateScheduleDraftUseCase validateScheduleDraftUseCase,
            PreviewSchedulePublicationUseCase previewSchedulePublicationUseCase,
            PublishScheduleDraftUseCase publishScheduleDraftUseCase,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            BusinessIdempotentOperationExecutor executor,
            ObjectMapper objectMapper,
            WeeklyScheduleExcelExporter weeklyScheduleExcelExporter,
            EmployeeRepository employeeRepository,
            SiteSecurityService siteSecurityService
    ) {
        this.getWeeklyScheduleUseCase = Objects.requireNonNull(getWeeklyScheduleUseCase, "getWeeklyScheduleUseCase no puede ser nulo");
        this.createScheduleDraftUseCase = Objects.requireNonNull(createScheduleDraftUseCase, "createScheduleDraftUseCase no puede ser nulo");
        this.getScheduleDraftUseCase = Objects.requireNonNull(getScheduleDraftUseCase, "getScheduleDraftUseCase no puede ser nulo");
        this.addDraftAssignmentUseCase = Objects.requireNonNull(addDraftAssignmentUseCase, "addDraftAssignmentUseCase no puede ser nulo");
        this.updateDraftAssignmentUseCase = Objects.requireNonNull(updateDraftAssignmentUseCase, "updateDraftAssignmentUseCase no puede ser nulo");
        this.removeDraftAssignmentUseCase = Objects.requireNonNull(removeDraftAssignmentUseCase, "removeDraftAssignmentUseCase no puede ser nulo");
        this.discardScheduleDraftUseCase = Objects.requireNonNull(discardScheduleDraftUseCase, "discardScheduleDraftUseCase no puede ser nulo");
        this.validateScheduleDraftUseCase = Objects.requireNonNull(validateScheduleDraftUseCase, "validateScheduleDraftUseCase no puede ser nulo");
        this.previewSchedulePublicationUseCase = Objects.requireNonNull(previewSchedulePublicationUseCase, "previewSchedulePublicationUseCase no puede ser nulo");
        this.publishScheduleDraftUseCase = Objects.requireNonNull(publishScheduleDraftUseCase, "publishScheduleDraftUseCase no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.executor = Objects.requireNonNull(executor, "executor no puede ser nulo");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
        this.weeklyScheduleExcelExporter = Objects.requireNonNull(weeklyScheduleExcelExporter, "weeklyScheduleExcelExporter no puede ser nulo");
        this.employeeRepository = Objects.requireNonNull(employeeRepository, "employeeRepository no puede ser nulo");
        this.siteSecurityService = Objects.requireNonNull(siteSecurityService, "siteSecurityService no puede ser nulo");
    }

    // =========================================================================
    // 1. GET /api/v1/schedules/week?weekStart=YYYY-MM-DD&siteId=UUID
    // =========================================================================

    @GetMapping("/api/v1/schedules/week")
    public ResponseEntity<?> getWeeklySchedule(
            @RequestParam(name = "weekStart", required = false) String weekStartParam,
            @RequestParam(name = "siteId", required = false) String siteIdParam,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (weekStartParam == null || weekStartParam.isBlank()) {
            return validationFailedResponse(httpRequest, "El parámetro 'weekStart' es obligatorio.");
        }

        LocalDate weekStart;
        try {
            weekStart = LocalDate.parse(weekStartParam.trim());
        } catch (DateTimeParseException e) {
            return validationFailedResponse(httpRequest, "El parámetro 'weekStart' debe tener el formato YYYY-MM-DD.");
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

        WeeklyScheduleStateView state = getWeeklyScheduleUseCase.execute(identity.organizationId(), site.id(), weekStart);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(WeeklyScheduleStateResponse.from(state));
    }

    // =========================================================================
    // 1b. GET /api/v1/schedules/week/export?weekStart=YYYY-MM-DD&siteId=UUID[&expectedPublicationId=UUID]
    // =========================================================================

    @GetMapping("/api/v1/schedules/week/export")
    public ResponseEntity<?> exportWeeklySchedule(
            @RequestParam(name = "weekStart", required = false) String weekStartParam,
            @RequestParam(name = "siteId", required = false) String siteIdParam,
            @RequestParam(name = "expectedPublicationId", required = false) String expectedPublicationIdParam,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        // 1. Verificación de roles: Exclusivo para ADMINISTRADOR y SUPERVISOR
        if (!"ADMINISTRADOR".equalsIgnoreCase(identity.role()) && !"SUPERVISOR".equalsIgnoreCase(identity.role())) {
            return accessDeniedResponse(httpRequest);
        }

        // 2. Validación de parámetro weekStart
        if (weekStartParam == null || weekStartParam.isBlank()) {
            return validationFailedResponse(httpRequest, "El parámetro 'weekStart' es obligatorio.");
        }

        LocalDate weekStart;
        try {
            weekStart = LocalDate.parse(weekStartParam.trim());
        } catch (DateTimeParseException e) {
            return validationFailedResponse(httpRequest, "El parámetro 'weekStart' debe tener el formato YYYY-MM-DD.");
        }

        if (weekStart.getDayOfWeek() != DayOfWeek.MONDAY) {
            return invalidWeekStartResponse(httpRequest, "La semana de planificación debe iniciar obligatoriamente en lunes. Fecha recibida: " + weekStart);
        }

        // 3. Validación de expectedPublicationId si fue proporcionado
        UUID expectedPublicationId = null;
        if (expectedPublicationIdParam != null && !expectedPublicationIdParam.isBlank()) {
            expectedPublicationId = parseUuid(expectedPublicationIdParam);
            if (expectedPublicationId == null) {
                return validationFailedResponse(httpRequest, "El parámetro 'expectedPublicationId' debe ser un UUID válido.");
            }
        }

        // 4. Verificación y autorización de sede
        if (siteIdParam == null || siteIdParam.isBlank()) {
            return validationFailedResponse(httpRequest, "El parámetro 'siteId' es obligatorio.");
        }

        UUID siteId = parseUuid(siteIdParam);
        if (siteId == null) {
            return validationFailedResponse(httpRequest, "El parámetro 'siteId' debe ser un UUID válido.");
        }

        Site site = siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), siteId, identity.userId(), identity.role());

        // 5. Consulta atómica y coherente de la publicación oficial y asignaciones para exportar (RN-053, RN-054, RN-055)
        Optional<WeeklyScheduleExportData> exportDataOpt;
        try {
            exportDataOpt = getWeeklyScheduleUseCase.getWeeklyScheduleForExport(
                    identity.organizationId(),
                    site.id(),
                    weekStart,
                    expectedPublicationId
            );
        } catch (SchedulePublicationChangedException e) {
            return publicationChangedResponse(httpRequest);
        }

        // 6. Si no existe horario o no hay publicación oficial vigente
        if (exportDataOpt.isEmpty()) {
            return noPublishedScheduleResponse(httpRequest);
        }

        WeeklyScheduleExportData exportData = exportDataOpt.get();

        // 7. Consulta de la organización para el título oficial
        OrganizationView orgView = organizationConfigurationRepository.findOrganizationById(identity.organizationId())
                .orElse(new OrganizationView(identity.organizationId(), "TurnoShift", "UTC", 0L));

        // 8. Consulta del catálogo de colaboradores de la organización (para códigos actuales)
        List<Employee> allEmployees = employeeRepository.findAll(identity.organizationId(), null);

        // 9. Generación del libro Excel (.xlsx) con Apache POI
        byte[] excelBytes = weeklyScheduleExcelExporter.exportSchedule(
                orgView.displayName(),
                site.name(),
                weekStart,
                exportData.publication(),
                exportData.publishedShifts(),
                exportData.incomingFrontierShifts(),
                exportData.previousPublication(),
                allEmployees
        );

        String filename = String.format("horario-semanal-%s.xlsx", weekStart);

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(excelBytes);
    }

    // =========================================================================
    // 2. POST /api/v1/schedules/week/drafts
    // =========================================================================

    @PostMapping("/api/v1/schedules/week/drafts")
    public ResponseEntity<?> createScheduleDraft(
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody(required = false) String rawBody,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        UUID idempotencyKey = parseUuid(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return validationFailedResponse(httpRequest, "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.");
        }

        if (rawBody == null || rawBody.isBlank()) {
            return validationFailedResponse(httpRequest, "El cuerpo de la petición es obligatorio.");
        }

        CreateScheduleDraftRequest req;
        try {
            req = objectMapper.readValue(rawBody, CreateScheduleDraftRequest.class);
        } catch (JacksonException e) {
            return validationFailedResponse(httpRequest, "Estructura JSON inválida.");
        }

        if (req.weekStart() == null) {
            return validationFailedResponse(httpRequest, "El campo 'weekStart' es obligatorio.");
        }

        if (req.weekStart().getDayOfWeek() != DayOfWeek.MONDAY) {
            return invalidWeekStartResponse(httpRequest, "La semana de planificación debe iniciar obligatoriamente en lunes. Fecha recibida: " + req.weekStart());
        }

        if (req.siteId() == null) {
            return validationFailedResponse(httpRequest, "El campo 'siteId' es obligatorio.");
        }

        Site site = siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), req.siteId(), identity.userId(), identity.role());

        boolean initFromCurrent = req.shouldInitializeFromCurrentPublication();
        boolean copyFromPreviousWeek = req.shouldCopyFromPreviousWeek();
        UUID expectedSourcePubId = req.expectedSourcePublicationId();
        UUID templateId = req.templateId();

        String canonicalPayload = SchedulePlanningIdempotentCommand.buildCreateDraftCanonicalPayload(
                site.id(), req.weekStart().toString(), initFromCurrent, copyFromPreviousWeek, expectedSourcePubId, templateId
        );

        SchedulePlanningIdempotentCommand<ScheduleDraftResponse> command = new SchedulePlanningIdempotentCommand<>(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                "/api/v1/schedules/week/drafts",
                canonicalPayload,
                HttpStatus.CREATED.value(),
                ScheduleDraftResponse.class,
                objectMapper
        );

        Supplier<ScheduleDraftResponse> effect = () -> {
            ScheduleDraftView draftView = createScheduleDraftUseCase.execute(
                    identity.organizationId(),
                    site.id(),
                    identity.userId(),
                    req.weekStart(),
                    initFromCurrent,
                    copyFromPreviousWeek,
                    expectedSourcePubId,
                    templateId
            );
            return ScheduleDraftResponse.from(draftView);
        };

        BusinessIdempotencyResult<ScheduleDraftResponse> result = executor.execute(command, effect);
        String locationUri = result instanceof BusinessIdempotencyResult.Proceed(var resp)
                ? "/api/v1/schedule-drafts/" + resp.id()
                : (result instanceof BusinessIdempotencyResult.Replay(var resp) ? "/api/v1/schedule-drafts/" + resp.id() : null);

        return renderIdempotencyResult(result, HttpStatus.CREATED.value(), locationUri, httpRequest);
    }

    // =========================================================================
    // 3. GET /api/v1/schedule-drafts/{draftId}
    // =========================================================================

    @GetMapping("/api/v1/schedule-drafts/{draftId}")
    public ResponseEntity<?> getScheduleDraft(
            @PathVariable("draftId") String draftIdParam,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        UUID draftId = parseUuid(draftIdParam);
        if (draftId == null) {
            return validationFailedResponse(httpRequest, "El identificador del borrador debe ser un UUID válido.");
        }

        UUID siteId = siteSecurityService.findSiteIdByDraftId(identity.organizationId(), draftId);
        siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), siteId, identity.userId(), identity.role());

        ScheduleDraftView draftView = getScheduleDraftUseCase.execute(identity.organizationId(), draftId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(ScheduleDraftDetailResponse.from(draftView));
    }

    // =========================================================================
    // 4. POST /api/v1/schedule-drafts/{draftId}/assignments
    // =========================================================================

    @PostMapping("/api/v1/schedule-drafts/{draftId}/assignments")
    public ResponseEntity<?> addDraftAssignment(
            @PathVariable("draftId") String draftIdParam,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody(required = false) String rawBody,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        UUID draftId = parseUuid(draftIdParam);
        if (draftId == null) {
            return validationFailedResponse(httpRequest, "El identificador del borrador debe ser un UUID válido.");
        }

        UUID siteId = siteSecurityService.findSiteIdByDraftId(identity.organizationId(), draftId);
        siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), siteId, identity.userId(), identity.role());

        UUID idempotencyKey = parseUuid(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return validationFailedResponse(httpRequest, "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.");
        }

        if (rawBody == null || rawBody.isBlank()) {
            return validationFailedResponse(httpRequest, "El cuerpo de la petición es obligatorio.");
        }

        AddDraftAssignmentRequest req;
        try {
            req = objectMapper.readValue(rawBody, AddDraftAssignmentRequest.class);
        } catch (JacksonException e) {
            return validationFailedResponse(httpRequest, "Estructura JSON inválida.");
        }

        if (req.employeeId() == null || req.positionId() == null || req.startsAt() == null || req.endsAt() == null || req.expectedDraftLockVersion() == null) {
            return validationFailedResponse(httpRequest, "Todos los campos de la asignación y expectedDraftLockVersion son obligatorios.");
        }

        if (req.expectedDraftLockVersion() < 0) {
            return validationFailedResponse(httpRequest, "expectedDraftLockVersion debe ser mayor o igual a 0.");
        }

        String canonicalPayload = SchedulePlanningIdempotentCommand.buildAddAssignmentCanonicalPayload(
                req.employeeId(), req.positionId(), req.startsAt().toString(), req.endsAt().toString(), req.expectedDraftLockVersion(), req.plannedBreaks()
        );

        SchedulePlanningIdempotentCommand<ScheduleDraftDetailResponse> command = new SchedulePlanningIdempotentCommand<>(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                "/api/v1/schedule-drafts/" + draftId + "/assignments",
                canonicalPayload,
                HttpStatus.CREATED.value(),
                ScheduleDraftDetailResponse.class,
                objectMapper
        );

        Supplier<ScheduleDraftDetailResponse> effect = () -> {
            ScheduleDraftView updated = addDraftAssignmentUseCase.execute(
                    identity.organizationId(),
                    draftId,
                    identity.userId(),
                    req.employeeId(),
                    req.positionId(),
                    req.startsAt(),
                    req.endsAt(),
                    req.expectedDraftLockVersion(),
                    req.plannedBreaks()
            );
            return ScheduleDraftDetailResponse.from(updated);
        };

        BusinessIdempotencyResult<ScheduleDraftDetailResponse> result = executor.execute(command, effect);
        return renderIdempotencyResult(result, HttpStatus.CREATED.value(), null, httpRequest);
    }

    // =========================================================================
    // 5. PUT /api/v1/schedule-drafts/{draftId}/assignments/{draftAssignmentId}
    // =========================================================================

    @PutMapping("/api/v1/schedule-drafts/{draftId}/assignments/{draftAssignmentId}")
    public ResponseEntity<?> updateDraftAssignment(
            @PathVariable("draftId") String draftIdParam,
            @PathVariable("draftAssignmentId") String draftAssignmentIdParam,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody(required = false) String rawBody,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        UUID draftId = parseUuid(draftIdParam);
        UUID draftAssignmentId = parseUuid(draftAssignmentIdParam);
        if (draftId == null || draftAssignmentId == null) {
            return validationFailedResponse(httpRequest, "Los identificadores deben ser UUIDs válidos.");
        }

        UUID siteId = siteSecurityService.findSiteIdByDraftId(identity.organizationId(), draftId);
        siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), siteId, identity.userId(), identity.role());

        UUID idempotencyKey = parseUuid(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return validationFailedResponse(httpRequest, "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.");
        }

        if (rawBody == null || rawBody.isBlank()) {
            return validationFailedResponse(httpRequest, "El cuerpo de la petición es obligatorio.");
        }

        UpdateDraftAssignmentRequest req;
        try {
            req = objectMapper.readValue(rawBody, UpdateDraftAssignmentRequest.class);
        } catch (JacksonException e) {
            return validationFailedResponse(httpRequest, "Estructura JSON inválida.");
        }

        if (req.employeeId() == null || req.positionId() == null || req.startsAt() == null || req.endsAt() == null || req.expectedDraftLockVersion() == null) {
            return validationFailedResponse(httpRequest, "Todos los campos de la asignación y expectedDraftLockVersion son obligatorios.");
        }

        if (req.expectedDraftLockVersion() < 0) {
            return validationFailedResponse(httpRequest, "expectedDraftLockVersion debe ser mayor o igual a 0.");
        }

        String canonicalPayload = SchedulePlanningIdempotentCommand.buildUpdateAssignmentCanonicalPayload(
                draftAssignmentId, req.employeeId(), req.positionId(), req.startsAt().toString(), req.endsAt().toString(), req.expectedDraftLockVersion(), req.plannedBreaks()
        );

        SchedulePlanningIdempotentCommand<ScheduleDraftDetailResponse> command = new SchedulePlanningIdempotentCommand<>(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "PUT",
                "/api/v1/schedule-drafts/" + draftId + "/assignments/" + draftAssignmentId,
                canonicalPayload,
                HttpStatus.OK.value(),
                ScheduleDraftDetailResponse.class,
                objectMapper
        );

        Supplier<ScheduleDraftDetailResponse> effect = () -> {
            ScheduleDraftView updated = updateDraftAssignmentUseCase.execute(
                    identity.organizationId(),
                    draftId,
                    draftAssignmentId,
                    identity.userId(),
                    req.employeeId(),
                    req.positionId(),
                    req.startsAt(),
                    req.endsAt(),
                    req.expectedDraftLockVersion(),
                    req.plannedBreaks()
            );
            return ScheduleDraftDetailResponse.from(updated);
        };

        BusinessIdempotencyResult<ScheduleDraftDetailResponse> result = executor.execute(command, effect);
        return renderIdempotencyResult(result, HttpStatus.OK.value(), null, httpRequest);
    }

    // =========================================================================
    // 6. POST /api/v1/schedule-drafts/{draftId}/assignments/{draftAssignmentId}/remove
    // =========================================================================

    @PostMapping("/api/v1/schedule-drafts/{draftId}/assignments/{draftAssignmentId}/remove")
    public ResponseEntity<?> removeDraftAssignment(
            @PathVariable("draftId") String draftIdParam,
            @PathVariable("draftAssignmentId") String draftAssignmentIdParam,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody(required = false) String rawBody,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        UUID draftId = parseUuid(draftIdParam);
        UUID draftAssignmentId = parseUuid(draftAssignmentIdParam);
        if (draftId == null || draftAssignmentId == null) {
            return validationFailedResponse(httpRequest, "Los identificadores deben ser UUIDs válidos.");
        }

        UUID siteId = siteSecurityService.findSiteIdByDraftId(identity.organizationId(), draftId);
        siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), siteId, identity.userId(), identity.role());

        UUID idempotencyKey = parseUuid(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return validationFailedResponse(httpRequest, "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.");
        }

        if (rawBody == null || rawBody.isBlank()) {
            return validationFailedResponse(httpRequest, "El cuerpo de la petición es obligatorio.");
        }

        RemoveDraftAssignmentRequest req;
        try {
            req = objectMapper.readValue(rawBody, RemoveDraftAssignmentRequest.class);
        } catch (JacksonException e) {
            return validationFailedResponse(httpRequest, "Estructura JSON inválida.");
        }

        if (req.expectedDraftLockVersion() == null || req.expectedDraftLockVersion() < 0) {
            return validationFailedResponse(httpRequest, "expectedDraftLockVersion es obligatorio y debe ser mayor o igual a 0.");
        }

        String canonicalPayload = SchedulePlanningIdempotentCommand.buildRemoveAssignmentCanonicalPayload(
                draftAssignmentId, req.expectedDraftLockVersion()
        );

        SchedulePlanningIdempotentCommand<ScheduleDraftDetailResponse> command = new SchedulePlanningIdempotentCommand<>(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                "/api/v1/schedule-drafts/" + draftId + "/assignments/" + draftAssignmentId + "/remove",
                canonicalPayload,
                HttpStatus.OK.value(),
                ScheduleDraftDetailResponse.class,
                objectMapper
        );

        Supplier<ScheduleDraftDetailResponse> effect = () -> {
            ScheduleDraftView updated = removeDraftAssignmentUseCase.execute(
                    identity.organizationId(),
                    draftId,
                    draftAssignmentId,
                    identity.userId(),
                    req.expectedDraftLockVersion()
            );
            return ScheduleDraftDetailResponse.from(updated);
        };

        BusinessIdempotencyResult<ScheduleDraftDetailResponse> result = executor.execute(command, effect);
        return renderIdempotencyResult(result, HttpStatus.OK.value(), null, httpRequest);
    }

    // =========================================================================
    // 7. POST /api/v1/schedule-drafts/{draftId}/discard
    // =========================================================================

    @PostMapping("/api/v1/schedule-drafts/{draftId}/discard")
    public ResponseEntity<?> discardScheduleDraft(
            @PathVariable("draftId") String draftIdParam,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody(required = false) String rawBody,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        UUID draftId = parseUuid(draftIdParam);
        if (draftId == null) {
            return validationFailedResponse(httpRequest, "El identificador del borrador debe ser un UUID válido.");
        }

        UUID siteId = siteSecurityService.findSiteIdByDraftId(identity.organizationId(), draftId);
        siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), siteId, identity.userId(), identity.role());

        UUID idempotencyKey = parseUuid(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return validationFailedResponse(httpRequest, "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.");
        }

        if (rawBody == null || rawBody.isBlank()) {
            return validationFailedResponse(httpRequest, "El cuerpo de la petición es obligatorio.");
        }

        DiscardDraftRequest req;
        try {
            req = objectMapper.readValue(rawBody, DiscardDraftRequest.class);
        } catch (JacksonException e) {
            return validationFailedResponse(httpRequest, "Estructura JSON inválida.");
        }

        if (req.expectedDraftLockVersion() == null || req.expectedDraftLockVersion() < 0) {
            return validationFailedResponse(httpRequest, "expectedDraftLockVersion es obligatorio y debe ser mayor o igual a 0.");
        }

        String canonicalPayload = SchedulePlanningIdempotentCommand.buildDiscardDraftCanonicalPayload(
                draftId, req.expectedDraftLockVersion()
        );

        SchedulePlanningIdempotentCommand<ScheduleDraftResponse> command = new SchedulePlanningIdempotentCommand<>(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                "/api/v1/schedule-drafts/" + draftId + "/discard",
                canonicalPayload,
                HttpStatus.OK.value(),
                ScheduleDraftResponse.class,
                objectMapper
        );

        Supplier<ScheduleDraftResponse> effect = () -> {
            ScheduleDraftView discarded = discardScheduleDraftUseCase.execute(
                    identity.organizationId(),
                    draftId,
                    identity.userId(),
                    req.expectedDraftLockVersion()
            );
            return ScheduleDraftResponse.from(discarded);
        };

        BusinessIdempotencyResult<ScheduleDraftResponse> result = executor.execute(command, effect);
        return renderIdempotencyResult(result, HttpStatus.OK.value(), null, httpRequest);
    }

    // =========================================================================
    // 8. POST /api/v1/schedule-drafts/{draftId}/validate
    // =========================================================================

    @PostMapping("/api/v1/schedule-drafts/{draftId}/validate")
    public ResponseEntity<?> validateScheduleDraft(
            @PathVariable("draftId") String draftIdParam,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        UUID draftId = parseUuid(draftIdParam);
        if (draftId == null) {
            return validationFailedResponse(httpRequest, "El identificador del borrador debe ser un UUID válido.");
        }

        UUID siteId = siteSecurityService.findSiteIdByDraftId(identity.organizationId(), draftId);
        siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), siteId, identity.userId(), identity.role());

        boolean isGlobal = "ADMINISTRADOR".equalsIgnoreCase(identity.role());
        Set<UUID> authorizedSiteIds = isGlobal ? Set.of() : siteSecurityService.getSupervisorAuthorizedSiteIds(identity.organizationId(), identity.userId());

        ScheduleValidationResult result = validateScheduleDraftUseCase.execute(identity.organizationId(), draftId, authorizedSiteIds, isGlobal);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(ScheduleValidationResponse.from(result));
    }

    // =========================================================================
    // 9. POST /api/v1/schedule-drafts/{draftId}/publication-preview
    // =========================================================================

    @PostMapping("/api/v1/schedule-drafts/{draftId}/publication-preview")
    public ResponseEntity<?> previewSchedulePublication(
            @PathVariable("draftId") String draftIdParam,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        UUID draftId = parseUuid(draftIdParam);
        if (draftId == null) {
            return validationFailedResponse(httpRequest, "El identificador del borrador debe ser un UUID válido.");
        }

        UUID siteId = siteSecurityService.findSiteIdByDraftId(identity.organizationId(), draftId);
        siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), siteId, identity.userId(), identity.role());

        boolean isGlobal = "ADMINISTRADOR".equalsIgnoreCase(identity.role());
        Set<UUID> authorizedSiteIds = isGlobal ? Set.of() : siteSecurityService.getSupervisorAuthorizedSiteIds(identity.organizationId(), identity.userId());

        ScheduleValidationResult result = previewSchedulePublicationUseCase.execute(identity.organizationId(), draftId, authorizedSiteIds, isGlobal);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(PublicationPreviewResponse.from(result));
    }

    // =========================================================================
    // 10. POST /api/v1/schedule-drafts/{draftId}/publish
    // =========================================================================

    @PostMapping("/api/v1/schedule-drafts/{draftId}/publish")
    public ResponseEntity<?> publishScheduleDraft(
            @PathVariable("draftId") String draftIdParam,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody(required = false) String rawBody,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        UUID draftId = parseUuid(draftIdParam);
        if (draftId == null) {
            return validationFailedResponse(httpRequest, "El identificador del borrador debe ser un UUID válido.");
        }

        UUID siteId = siteSecurityService.findSiteIdByDraftId(identity.organizationId(), draftId);
        siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), siteId, identity.userId(), identity.role());

        boolean isGlobal = "ADMINISTRADOR".equalsIgnoreCase(identity.role());
        Set<UUID> authorizedSiteIds = isGlobal ? Set.of() : siteSecurityService.getSupervisorAuthorizedSiteIds(identity.organizationId(), identity.userId());

        UUID idempotencyKey = parseUuid(idempotencyKeyHeader);
        if (idempotencyKey == null) {
            return validationFailedResponse(httpRequest, "La cabecera Idempotency-Key es obligatoria y debe ser un UUID válido.");
        }

        if (rawBody == null || rawBody.isBlank()) {
            return validationFailedResponse(httpRequest, "El cuerpo de la petición es obligatorio.");
        }

        PublishScheduleDraftRequest req;
        try {
            req = objectMapper.readValue(rawBody, PublishScheduleDraftRequest.class);
        } catch (JacksonException e) {
            return validationFailedResponse(httpRequest, "Estructura JSON inválida.");
        }

        if (req.expectedDraftLockVersion() == null || req.expectedDraftLockVersion() < 0) {
            return validationFailedResponse(httpRequest, "expectedDraftLockVersion es obligatorio y debe ser mayor o igual a 0.");
        }

        if (req.validationFingerprint() == null || req.validationFingerprint().isBlank()) {
            return validationFailedResponse(httpRequest, "validationFingerprint es obligatorio para publicar.");
        }

        String canonicalPayload = SchedulePlanningIdempotentCommand.buildPublishDraftCanonicalPayload(
                draftId,
                req.expectedDraftLockVersion(),
                req.validationFingerprint(),
                req.isConfirmEmptySchedule(),
                req.effectiveAcknowledgedWarningFingerprints(),
                req.reason()
        );

        SchedulePlanningIdempotentCommand<SchedulePublicationResponse> command = new SchedulePlanningIdempotentCommand<>(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                "/api/v1/schedule-drafts/" + draftId + "/publish",
                canonicalPayload,
                HttpStatus.CREATED.value(),
                SchedulePublicationResponse.class,
                objectMapper
        );

        Supplier<SchedulePublicationResponse> effect = () -> {
            PublishScheduleCommand publishCommand = new PublishScheduleCommand(
                    identity.organizationId(),
                    draftId,
                    identity.userId(),
                    req.expectedDraftLockVersion(),
                    req.validationFingerprint(),
                    req.isConfirmEmptySchedule(),
                    req.effectiveAcknowledgedWarningFingerprints(),
                    req.reason(),
                    UUID.randomUUID(),
                    authorizedSiteIds,
                    isGlobal
            );

            SchedulePublication publication = publishScheduleDraftUseCase.execute(publishCommand);
            return SchedulePublicationResponse.from(publication);
        };

        BusinessIdempotencyResult<SchedulePublicationResponse> result = executor.execute(command, effect);
        return renderIdempotencyResult(result, HttpStatus.CREATED.value(), null, httpRequest);
    }

    // =========================================================================
    // Manejo de Excepciones de Planificación (RFC 9457 Problem Details)
    // =========================================================================

    @ExceptionHandler(DraftNotFoundException.class)
    public ResponseEntity<ProblemDetailDto> handleDraftNotFound(HttpServletRequest request, DraftNotFoundException ex) {
        return buildProblemResponse(HttpStatus.NOT_FOUND, "/problems/draft-not-found", "Borrador no encontrado", ex.getMessage(), "DRAFT_NOT_FOUND", request);
    }

    @ExceptionHandler(DraftAssignmentNotFoundException.class)
    public ResponseEntity<ProblemDetailDto> handleDraftAssignmentNotFound(HttpServletRequest request, DraftAssignmentNotFoundException ex) {
        return buildProblemResponse(HttpStatus.NOT_FOUND, "/problems/draft-assignment-not-found", "Línea de asignación no encontrada", ex.getMessage(), "DRAFT_ASSIGNMENT_NOT_FOUND", request);
    }

    @ExceptionHandler(DraftAlreadyExistsException.class)
    public ResponseEntity<ProblemDetailDto> handleDraftAlreadyExists(HttpServletRequest request, DraftAlreadyExistsException ex) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/draft-already-exists", "Borrador ya existente", ex.getMessage(), "DRAFT_ALREADY_EXISTS", request);
    }

    @ExceptionHandler(DraftNotEditableException.class)
    public ResponseEntity<ProblemDetailDto> handleDraftNotEditable(HttpServletRequest request, DraftNotEditableException ex) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/draft-not-editable", "Borrador no editable", ex.getMessage(), "DRAFT_NOT_EDITABLE", request);
    }

    @ExceptionHandler(DraftOutdatedException.class)
    public ResponseEntity<ProblemDetailDto> handleDraftOutdated(HttpServletRequest request, DraftOutdatedException ex) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/draft-outdated", "Borrador obsoleto", ex.getMessage(), "DRAFT_OUTDATED", request);
    }

    @ExceptionHandler(ScheduleConcurrentModificationException.class)
    public ResponseEntity<ProblemDetailDto> handleConcurrentModification(HttpServletRequest request, ScheduleConcurrentModificationException ex) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/concurrent-modification", "Conflicto de concurrencia", ex.getMessage(), "CONCURRENT_MODIFICATION", request);
    }

    @ExceptionHandler(SchedulePublicationChangedException.class)
    public ResponseEntity<ProblemDetailDto> handlePublicationChangedException(HttpServletRequest request, SchedulePublicationChangedException ex) {
        String detail = ex.getMessage() != null && !ex.getMessage().isBlank()
                ? ex.getMessage()
                : (request.getRequestURI().contains("/export")
                    ? "La publicación del horario ha cambiado desde que se cargó la pantalla. Actualiza la pantalla para ver y exportar la versión más reciente."
                    : "La publicación oficial de la semana anterior ha cambiado en el servidor. Actualiza la pantalla antes de copiar.");
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/schedule-publication-changed", "Publicación modificada", detail, "PUBLICATION_CHANGED", request);
    }

    @ExceptionHandler(PreviousWeekNotPublishedException.class)
    public ResponseEntity<ProblemDetailDto> handlePreviousWeekNotPublished(HttpServletRequest request, PreviousWeekNotPublishedException ex) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/previous-week-not-published", "Semana anterior no publicada", ex.getMessage(), "PREVIOUS_WEEK_NOT_PUBLISHED", request);
    }

    @ExceptionHandler(TimezoneTransitionConflictException.class)
    public ResponseEntity<ProblemDetailDto> handleTimezoneTransitionConflict(HttpServletRequest request, TimezoneTransitionConflictException ex) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/timezone-transition-conflict", "Conflicto por cambio de horario de verano", ex.getMessage(), "TIMEZONE_TRANSITION_CONFLICT", request);
    }

    @ExceptionHandler(ScheduleAlreadyPublishedException.class)
    public ResponseEntity<ProblemDetailDto> handleScheduleAlreadyPublished(HttpServletRequest request, ScheduleAlreadyPublishedException ex) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/schedule-already-published", "Semana ya publicada", ex.getMessage(), "SCHEDULE_ALREADY_PUBLISHED", request);
    }

    @ExceptionHandler(TemplateNotFoundException.class)
    public ResponseEntity<ProblemDetailDto> handleTemplateNotFound(HttpServletRequest request, TemplateNotFoundException ex) {
        return buildProblemResponse(HttpStatus.NOT_FOUND, "/problems/template-not-found", "Plantilla no encontrada", ex.getMessage(), "TEMPLATE_NOT_FOUND", request);
    }

    @ExceptionHandler(InvalidScheduleWeekStartException.class)
    public ResponseEntity<ProblemDetailDto> handleInvalidWeekStart(HttpServletRequest request, InvalidScheduleWeekStartException ex) {
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "/problems/invalid-schedule-week-start", "Semana inválida", ex.getMessage(), "INVALID_SCHEDULE_WEEK_START", request);
    }

    @ExceptionHandler(AssignmentOutsideWeekException.class)
    public ResponseEntity<ProblemDetailDto> handleAssignmentOutsideWeek(HttpServletRequest request, AssignmentOutsideWeekException ex) {
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "/problems/assignment-outside-week", "Asignación fuera de la semana", ex.getMessage(), "ASSIGNMENT_OUTSIDE_WEEK", request);
    }

    @ExceptionHandler(PastShiftModificationProhibitedException.class)
    public ResponseEntity<ProblemDetailDto> handlePastShiftModification(HttpServletRequest request, PastShiftModificationProhibitedException ex) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/past-shift-modification-prohibited", "Modificación de turno pasado prohibida", ex.getMessage(), "PAST_SHIFT_MODIFICATION_PROHIBITED", request);
    }

    @ExceptionHandler(PublicationBlockedByErrorsException.class)
    public ResponseEntity<ProblemDetailDto> handlePublicationBlocked(HttpServletRequest request, PublicationBlockedByErrorsException ex) {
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

    @ExceptionHandler(ValidationFingerprintMismatchException.class)
    public ResponseEntity<ProblemDetailDto> handleFingerprintMismatch(HttpServletRequest request, ValidationFingerprintMismatchException ex) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/validation-fingerprint-mismatch", "Huella de validación no coincide", ex.getMessage(), "VALIDATION_FINGERPRINT_MISMATCH", request);
    }

    @ExceptionHandler(EmptyScheduleConfirmationRequiredException.class)
    public ResponseEntity<ProblemDetailDto> handleEmptyScheduleConfirmationRequired(HttpServletRequest request, EmptyScheduleConfirmationRequiredException ex) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/empty-schedule-confirmation-required", "Confirmación de horario vacío requerida", ex.getMessage(), "EMPTY_SCHEDULE_CONFIRMATION_REQUIRED", request);
    }

    @ExceptionHandler(UnacknowledgedWarningsException.class)
    public ResponseEntity<ProblemDetailDto> handleUnacknowledgedWarnings(HttpServletRequest request, UnacknowledgedWarningsException ex) {
        List<Object> warningsList = ex.getUnacknowledgedWarnings() != null
                ? ex.getUnacknowledgedWarnings().stream().map(ValidationWarningResponse::from).map(o -> (Object) o).toList()
                : List.of();

        return ResponseEntity.status(HttpStatus.CONFLICT)
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new ProblemDetailDto(
                        "/problems/unacknowledged-warnings",
                        "Advertencias no reconocidas",
                        HttpStatus.CONFLICT.value(),
                        ex.getMessage(),
                        request.getRequestURI(),
                        "UNACKNOWLEDGED_WARNINGS",
                        UUID.randomUUID().toString(),
                        warningsList
                ));
    }

    @ExceptionHandler(PolicyNotConfiguredException.class)
    public ResponseEntity<ProblemDetailDto> handlePolicyNotConfigured(HttpServletRequest request, PolicyNotConfiguredException ex) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/policy-not-configured", "Política no configurada", ex.getMessage(), "POLICY_NOT_CONFIGURED", request);
    }

    @ExceptionHandler(PlanningOperationBusyException.class)
    public ResponseEntity<ProblemDetailDto> handlePlanningOperationBusy(HttpServletRequest request, PlanningOperationBusyException ex) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.RETRY_AFTER, "1")
                .body(new ProblemDetailDto(
                        "/problems/planning-operation-busy",
                        "Operación de planificación ocupada",
                        HttpStatus.SERVICE_UNAVAILABLE.value(),
                        "El recurso de planificación de la organización está ocupado por otra operación concurrente. Intente nuevamente más tarde.",
                        request.getRequestURI(),
                        "PLANNING_OPERATION_BUSY",
                        UUID.randomUUID().toString(),
                        List.of()
                ));
    }

    @ExceptionHandler(PublishedAssignmentConflictException.class)
    public ResponseEntity<ProblemDetailDto> handlePublishedAssignmentConflict(HttpServletRequest request, PublishedAssignmentConflictException ex) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/published-assignment-conflict", "Conflicto con turnos publicados vigentes", ex.getMessage(), "PUBLISHED_ASSIGNMENT_CONFLICT", request);
    }

    @ExceptionHandler(ScheduleDataAccessException.class)
    public ResponseEntity<ProblemDetailDto> handleDataAccessException(HttpServletRequest request, ScheduleDataAccessException ex) {
        return buildProblemResponse(HttpStatus.SERVICE_UNAVAILABLE, "/problems/service-unavailable", "Servicio no disponible", "El servicio no está disponible temporalmente. Intente más tarde.", "SERVICE_UNAVAILABLE", request);
    }

    @ExceptionHandler(SiteNotFoundException.class)
    public ResponseEntity<ProblemDetailDto> handleSiteNotFound(HttpServletRequest request, SiteNotFoundException ex) {
        return buildProblemResponse(HttpStatus.NOT_FOUND, "/problems/site-not-found", "Sede no encontrada", ex.getMessage(), "SITE_NOT_FOUND", request);
    }

    @ExceptionHandler(SiteAccessDeniedException.class)
    public ResponseEntity<ProblemDetailDto> handleSiteAccessDenied(HttpServletRequest request, SiteAccessDeniedException ex) {
        return buildProblemResponse(HttpStatus.FORBIDDEN, "/problems/site-access-denied", "Acceso a sede denegado", ex.getMessage(), "SITE_ACCESS_DENIED", request);
    }

    @ExceptionHandler(SecondarySitePlanningLockedException.class)
    public ResponseEntity<ProblemDetailDto> handleSecondarySiteLocked(HttpServletRequest request, SecondarySitePlanningLockedException ex) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/secondary-site-planning-locked", "Planificación en sede secundaria bloqueada", ex.getMessage(), "SECONDARY_SITE_PLANNING_LOCKED", request);
    }

    @ExceptionHandler(SiteResourceMismatchException.class)
    public ResponseEntity<ProblemDetailDto> handleSiteResourceMismatch(HttpServletRequest request, SiteResourceMismatchException ex) {
        return buildProblemResponse(HttpStatus.UNPROCESSABLE_ENTITY, "/problems/site-resource-mismatch", "Discordancia de sede en el recurso", ex.getMessage(), "SITE_RESOURCE_MISMATCH", request);
    }

    // =========================================================================
    // Métodos Auxiliares
    // =========================================================================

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

    private ResponseEntity<ProblemDetailDto> noPublishedScheduleResponse(HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/no-published-schedule", "Sin horario publicado", "No existe un horario publicado para la semana seleccionada. La exportación solo está disponible para horarios oficiales publicados.", "NO_PUBLISHED_SCHEDULE", request);
    }

    private ResponseEntity<ProblemDetailDto> publicationChangedResponse(HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/schedule-publication-changed", "Publicación modificada", "La publicación del horario ha cambiado desde que se cargó la pantalla. Actualiza la pantalla para ver y exportar la versión más reciente.", "PUBLICATION_CHANGED", request);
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
