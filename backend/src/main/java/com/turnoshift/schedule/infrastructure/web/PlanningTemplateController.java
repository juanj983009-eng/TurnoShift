package com.turnoshift.schedule.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.organization.application.SiteSecurityService;
import com.turnoshift.organization.domain.ActiveSiteView;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.SecondarySitePlanningLockedException;
import com.turnoshift.organization.domain.Site;
import com.turnoshift.organization.domain.SiteAccessDeniedException;
import com.turnoshift.organization.domain.SiteNotFoundException;
import com.turnoshift.organization.domain.SiteResourceMismatchException;
import com.turnoshift.schedule.application.template.CreatePlanningTemplateUseCase;
import com.turnoshift.schedule.application.template.GetPlanningTemplatesUseCase;
import com.turnoshift.schedule.domain.ports.ScheduleAlreadyPublishedException;
import com.turnoshift.schedule.domain.ports.SourceWeekNotPublishedException;
import com.turnoshift.schedule.domain.ports.TemplateNameAlreadyExistsException;
import com.turnoshift.schedule.domain.ports.TemplateNotFoundException;
import com.turnoshift.schedule.domain.template.PlanningTemplate;
import com.turnoshift.schedule.domain.template.PlanningTemplateShift;
import com.turnoshift.schedule.infrastructure.web.dto.CreatePlanningTemplateRequest;
import com.turnoshift.schedule.infrastructure.web.dto.PlanningTemplateDetailResponse;
import com.turnoshift.schedule.infrastructure.web.dto.PlanningTemplateHeaderResponse;
import com.turnoshift.schedule.infrastructure.web.dto.PlanningTemplateShiftBreakResponse;
import com.turnoshift.schedule.infrastructure.web.dto.PlanningTemplateShiftResponse;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import com.turnoshift.team.domain.Employee;
import com.turnoshift.team.domain.EmployeeRepository;
import com.turnoshift.team.domain.Position;
import com.turnoshift.team.domain.PositionRepository;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.turnoshift.schedule.infrastructure.idempotency.SchedulePlanningIdempotentCommand;
import com.turnoshift.security.idempotency.BusinessIdempotencyResult;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1/planning/templates")
public class PlanningTemplateController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json");

    private final CreatePlanningTemplateUseCase createPlanningTemplateUseCase;
    private final GetPlanningTemplatesUseCase getPlanningTemplatesUseCase;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final EmployeeRepository employeeRepository;
    private final PositionRepository positionRepository;
    private final BusinessIdempotentOperationExecutor executor;
    private final ObjectMapper objectMapper;
    private final SiteSecurityService siteSecurityService;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public PlanningTemplateController(
            CreatePlanningTemplateUseCase createPlanningTemplateUseCase,
            GetPlanningTemplatesUseCase getPlanningTemplatesUseCase,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            EmployeeRepository employeeRepository,
            PositionRepository positionRepository,
            BusinessIdempotentOperationExecutor executor,
            ObjectMapper objectMapper,
            SiteSecurityService siteSecurityService
    ) {
        this.createPlanningTemplateUseCase = Objects.requireNonNull(createPlanningTemplateUseCase, "createPlanningTemplateUseCase no puede ser nulo");
        this.getPlanningTemplatesUseCase = Objects.requireNonNull(getPlanningTemplatesUseCase, "getPlanningTemplatesUseCase no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.employeeRepository = Objects.requireNonNull(employeeRepository, "employeeRepository no puede ser nulo");
        this.positionRepository = Objects.requireNonNull(positionRepository, "positionRepository no puede ser nulo");
        this.executor = Objects.requireNonNull(executor, "executor no puede ser nulo");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
        this.siteSecurityService = Objects.requireNonNull(siteSecurityService, "siteSecurityService no puede ser nulo");
    }

    @PostMapping
    public ResponseEntity<?> createTemplate(
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestBody CreatePlanningTemplateRequest request,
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

        if (request == null || request.name() == null || request.name().isBlank()) {
            return validationFailedResponse(httpRequest, "El campo 'name' es obligatorio.");
        }
        if (request.sourceWeekStart() == null) {
            return validationFailedResponse(httpRequest, "El campo 'sourceWeekStart' es obligatorio.");
        }
        if (request.siteId() == null) {
            return validationFailedResponse(httpRequest, "El campo 'siteId' es obligatorio.");
        }

        Site site = siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), request.siteId(), identity.userId(), identity.role());

        String canonicalPayload = SchedulePlanningIdempotentCommand.buildCreatePlanningTemplateCanonicalPayload(
                site.id(), request.name(), request.description(), request.sourceWeekStart().toString()
        );

        SchedulePlanningIdempotentCommand<PlanningTemplateHeaderResponse> command = new SchedulePlanningIdempotentCommand<>(
                identity.organizationId(),
                identity.userId(),
                idempotencyKey,
                "POST",
                "/api/v1/planning/templates",
                canonicalPayload,
                HttpStatus.CREATED.value(),
                PlanningTemplateHeaderResponse.class,
                objectMapper
        );

        Supplier<PlanningTemplateHeaderResponse> effect = () -> {
            PlanningTemplate template = createPlanningTemplateUseCase.execute(
                    identity.organizationId(),
                    site.id(),
                    identity.userId(),
                    request.name(),
                    request.description(),
                    request.sourceWeekStart()
            );
            return PlanningTemplateHeaderResponse.from(template);
        };

        BusinessIdempotencyResult<PlanningTemplateHeaderResponse> result = executor.execute(command, effect);

        String locationUri = result instanceof BusinessIdempotencyResult.Proceed(var resp)
                ? "/api/v1/planning/templates/" + resp.id()
                : (result instanceof BusinessIdempotencyResult.Replay(var resp) ? "/api/v1/planning/templates/" + resp.id() : null);

        return renderIdempotencyResult(result, HttpStatus.CREATED.value(), locationUri, httpRequest);
    }

    @GetMapping
    public ResponseEntity<?> listTemplates(
            @RequestParam(name = "siteId", required = false) String siteIdParam,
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

        if (siteIdParam == null || siteIdParam.isBlank()) {
            return validationFailedResponse(httpRequest, "El parámetro 'siteId' es obligatorio.");
        }

        UUID siteId = parseUuid(siteIdParam);
        if (siteId == null) {
            return validationFailedResponse(httpRequest, "El parámetro 'siteId' debe ser un UUID válido.");
        }

        Site site = siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), siteId, identity.userId(), identity.role());

        List<PlanningTemplate> list = getPlanningTemplatesUseCase.listBySite(identity.organizationId(), site.id());
        List<PlanningTemplateHeaderResponse> response = list.stream()
                .map(PlanningTemplateHeaderResponse::from)
                .toList();

        return ResponseEntity.ok(response);
    }

    @GetMapping("/{templateId}")
    public ResponseEntity<?> getTemplate(
            @PathVariable("templateId") String templateIdParam,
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

        UUID templateId = parseUuid(templateIdParam);
        if (templateId == null) {
            return validationFailedResponse(httpRequest, "El identificador de plantilla debe ser un UUID válido.");
        }

        UUID siteId = siteSecurityService.findSiteIdByTemplateId(identity.organizationId(), templateId);
        siteSecurityService.authorizeSitePlanningAccess(identity.organizationId(), siteId, identity.userId(), identity.role());

        PlanningTemplate template = getPlanningTemplatesUseCase.getById(identity.organizationId(), templateId);

        // Enriquecer turnos con nombres de colaborador y puesto
        List<Employee> employees = employeeRepository.findAll(identity.organizationId(), null);
        Map<UUID, String> employeeNames = employees.stream()
                .collect(Collectors.toMap(Employee::id, Employee::displayName, (e1, e2) -> e1));

        List<Position> positions = positionRepository.findAll(identity.organizationId(), null);
        Map<UUID, String> positionNames = positions.stream()
                .collect(Collectors.toMap(Position::id, Position::name, (p1, p2) -> p1));

        List<PlanningTemplateShiftResponse> shiftResponses = new ArrayList<>();
        for (PlanningTemplateShift s : template.shifts()) {
            String empName = employeeNames.getOrDefault(s.employeeId(), "Colaborador " + s.employeeId());
            String posName = positionNames.getOrDefault(s.positionId(), "Puesto " + s.positionId());
            List<PlanningTemplateShiftBreakResponse> breakResponses = s.breaks() == null ? List.of() : s.breaks().stream()
                    .map(b -> new PlanningTemplateShiftBreakResponse(
                            b.id(),
                            b.breakType(),
                            b.startOffsetMinutes(),
                            b.durationMinutes(),
                            b.isComputable(),
                            b.reducesCoverage()
                    ))
                    .toList();
            shiftResponses.add(new PlanningTemplateShiftResponse(
                    s.id(),
                    s.startDayOffset(),
                    s.startTime().toString(),
                    s.endDayOffset(),
                    s.endTime().toString(),
                    s.durationMinutes(),
                    s.employeeId(),
                    empName,
                    s.positionId(),
                    posName,
                    breakResponses
            ));
        }

        PlanningTemplateDetailResponse detail = new PlanningTemplateDetailResponse(
                template.id(),
                template.organizationId(),
                template.siteId(),
                template.name(),
                template.description(),
                template.sourcePublicationId(),
                template.shiftCount(),
                template.createdAt(),
                template.updatedAt(),
                shiftResponses
        );

        return ResponseEntity.ok(detail);
    }

    @DeleteMapping("/{templateId}")
    public ResponseEntity<?> deleteTemplate(
            @PathVariable("templateId") String templateIdParam,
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

        UUID templateId = parseUuid(templateIdParam);
        if (templateId == null) {
            return validationFailedResponse(httpRequest, "El identificador de plantilla debe ser un UUID válido.");
        }

        boolean deleted = getPlanningTemplatesUseCase.deleteTemplate(identity.organizationId(), templateId);
        if (!deleted) {
            return buildProblemResponse(HttpStatus.NOT_FOUND, "/problems/template-not-found", "Plantilla no encontrada", "No se encontró la plantilla para eliminar.", "TEMPLATE_NOT_FOUND", httpRequest);
        }

        return ResponseEntity.noContent().build();
    }

    // =========================================================================
    // Manejo de Excepciones del Dominio de Plantillas
    // =========================================================================

    @ExceptionHandler(TemplateNotFoundException.class)
    public ResponseEntity<ProblemDetailDto> handleTemplateNotFound(TemplateNotFoundException e, HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.NOT_FOUND, "/problems/template-not-found", "Plantilla no encontrada", e.getMessage(), "TEMPLATE_NOT_FOUND", request);
    }

    @ExceptionHandler(TemplateNameAlreadyExistsException.class)
    public ResponseEntity<ProblemDetailDto> handleTemplateNameAlreadyExists(TemplateNameAlreadyExistsException e, HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/template-name-conflict", "Nombre de plantilla duplicado", e.getMessage(), "TEMPLATE_NAME_ALREADY_EXISTS", request);
    }

    @ExceptionHandler(SourceWeekNotPublishedException.class)
    public ResponseEntity<ProblemDetailDto> handleSourceWeekNotPublished(SourceWeekNotPublishedException e, HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/source-week-not-published", "Semana sin publicación oficial", e.getMessage(), "SOURCE_WEEK_NOT_PUBLISHED", request);
    }

    @ExceptionHandler(ScheduleAlreadyPublishedException.class)
    public ResponseEntity<ProblemDetailDto> handleScheduleAlreadyPublished(ScheduleAlreadyPublishedException e, HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/schedule-already-published", "Semana ya publicada", e.getMessage(), "SCHEDULE_ALREADY_PUBLISHED", request);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ProblemDetailDto> handleIllegalArgument(IllegalArgumentException e, HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "/problems/validation-failed", "Parámetros inválidos", e.getMessage(), "VALIDATION_FAILED", request);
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
    // Helpers de ProblemDetail RFC 7807 y Seguridad
    // =========================================================================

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

    private ResponseEntity<ProblemDetailDto> validationFailedResponse(HttpServletRequest request, String detail) {
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "/problems/validation-failed", "Error de validación", detail, "VALIDATION_FAILED", request);
    }

    private ResponseEntity<ProblemDetailDto> sessionRequiredResponse(HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.UNAUTHORIZED, "/problems/session-required", "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.", "SESSION_REQUIRED", request);
    }

    private ResponseEntity<ProblemDetailDto> accessDeniedResponse(HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.FORBIDDEN, "/problems/access-denied", "Acceso denegado", "No tienes permisos suficientes para realizar esta acción.", "ACCESS_DENIED", request);
    }

    private ResponseEntity<ProblemDetailDto> noActiveSiteResponse(HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/no-active-site", "Sin sede activa", "La organización no cuenta con una sede activa.", "NO_ACTIVE_SITE", request);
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
}
