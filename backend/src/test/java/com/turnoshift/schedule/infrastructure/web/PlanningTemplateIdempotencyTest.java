package com.turnoshift.schedule.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.organization.domain.ActiveSiteView;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.schedule.application.template.CreatePlanningTemplateUseCase;
import com.turnoshift.schedule.application.template.GetPlanningTemplatesUseCase;
import com.turnoshift.schedule.domain.template.PlanningTemplate;
import com.turnoshift.schedule.infrastructure.web.dto.CreatePlanningTemplateRequest;
import com.turnoshift.schedule.infrastructure.web.dto.PlanningTemplateHeaderResponse;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import com.turnoshift.security.idempotency.BusinessIdempotencyResult;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
import com.turnoshift.team.domain.EmployeeRepository;
import com.turnoshift.team.domain.PositionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: PlanningTemplateController Idempotencia — Reintentos y Respuestas Replayed")
class PlanningTemplateIdempotencyTest {

    @Mock
    private CreatePlanningTemplateUseCase createPlanningTemplateUseCase;
    @Mock
    private GetPlanningTemplatesUseCase getPlanningTemplatesUseCase;
    @Mock
    private OrganizationConfigurationRepository organizationConfigurationRepository;
    @Mock
    private EmployeeRepository employeeRepository;
    @Mock
    private PositionRepository positionRepository;
    @Mock
    private BusinessIdempotentOperationExecutor executor;
    @Mock
    private com.turnoshift.organization.application.SiteSecurityService siteSecurityService;

    private PlanningTemplateController controller;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID idempotencyKey = UUID.randomUUID();
    private final LocalDate weekStart = LocalDate.of(2026, 11, 9);

    @BeforeEach
    void setUp() {
        controller = new PlanningTemplateController(
                createPlanningTemplateUseCase,
                getPlanningTemplatesUseCase,
                organizationConfigurationRepository,
                employeeRepository,
                positionRepository,
                executor,
                objectMapper,
                siteSecurityService
        );

        AuthenticatedIdentity identity = new AuthenticatedIdentity(
                userId, orgId, "supervisor@turnoshift.com", "Supervisor Test", "ADMINISTRADOR",
                null, 1L, "Org Test", "America/Bogota"
        );
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new TestingAuthenticationToken(identity, null, "ROLE_ADMINISTRADOR"));
        SecurityContextHolder.setContext(context);

        ActiveSiteView activeSite = new ActiveSiteView(siteId, "CENTRAL", "Sede Central", 1L);
        org.mockito.Mockito.lenient().when(organizationConfigurationRepository.findActiveSiteByOrganizationId(orgId))
                .thenReturn(Optional.of(activeSite));

        com.turnoshift.organization.domain.Site mockSite = new com.turnoshift.organization.domain.Site(
                siteId, orgId, "CENTRAL", "Sede Central", true, true, 1L, Instant.now(), Instant.now()
        );
        org.mockito.Mockito.lenient().when(siteSecurityService.authorizeSitePlanningAccess(any(), any(), any(), any()))
                .thenReturn(mockSite);
    }

    @Test
    @DisplayName("Petición inicial procesa exitosamente retornando 201 Created")
    @SuppressWarnings("unchecked")
    void initialRequestProceedsSuccessfully() {
        CreatePlanningTemplateRequest request = new CreatePlanningTemplateRequest(
                siteId, "Semana Hospitalaria", "Notas", weekStart
        );
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/planning/templates");

        PlanningTemplate template = new PlanningTemplate(
                UUID.randomUUID(), orgId, siteId, "Semana Hospitalaria", "Notas",
                UUID.randomUUID(), 5, userId, Instant.now(), Instant.now(), List.of()
        );
        PlanningTemplateHeaderResponse headerResp = PlanningTemplateHeaderResponse.from(template);

        when(executor.execute(any(), any(Supplier.class)))
                .thenReturn(new BusinessIdempotencyResult.Proceed<>(headerResp));

        ResponseEntity<?> response = controller.createTemplate(idempotencyKey.toString(), request, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getHeaders().get("Idempotency-Replayed")).isNull();
        assertThat(response.getBody()).isEqualTo(headerResp);
    }

    @Test
    @DisplayName("Reintento con misma clave e intención retorna respuesta Replay con Idempotency-Replayed: true")
    @SuppressWarnings("unchecked")
    void replayedRequestReturnsOriginalResponseWithReplayedHeader() {
        CreatePlanningTemplateRequest request = new CreatePlanningTemplateRequest(
                siteId, "Semana Hospitalaria", "Notas", weekStart
        );
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/planning/templates");

        PlanningTemplate template = new PlanningTemplate(
                UUID.randomUUID(), orgId, siteId, "Semana Hospitalaria", "Notas",
                UUID.randomUUID(), 5, userId, Instant.now(), Instant.now(), List.of()
        );
        PlanningTemplateHeaderResponse headerResp = PlanningTemplateHeaderResponse.from(template);

        when(executor.execute(any(), any(Supplier.class)))
                .thenReturn(new BusinessIdempotencyResult.Replay<>(headerResp));

        ResponseEntity<?> response = controller.createTemplate(idempotencyKey.toString(), request, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getHeaders().getFirst("Idempotency-Replayed")).isEqualTo("true");
        assertThat(response.getBody()).isEqualTo(headerResp);
    }

    @Test
    @DisplayName("Reutilización de clave con diferente payload retorna 409 IDEMPOTENCY_KEY_REUSED")
    @SuppressWarnings("unchecked")
    void keyReusedReturns409Conflict() {
        CreatePlanningTemplateRequest request = new CreatePlanningTemplateRequest(
                siteId, "Semana Diferente", "Otras notas", weekStart
        );
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/planning/templates");

        when(executor.execute(any(), any(Supplier.class)))
                .thenReturn(new BusinessIdempotencyResult.KeyReused<>());

        ResponseEntity<?> response = controller.createTemplate(idempotencyKey.toString(), request, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isInstanceOf(ProblemDetailDto.class);
        ProblemDetailDto error = (ProblemDetailDto) response.getBody();
        assertThat(error.code()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    @DisplayName("Falla con 400 INVALID_IDEMPOTENCY_KEY si falta la cabecera Idempotency-Key")
    void missingIdempotencyKeyReturns400() {
        CreatePlanningTemplateRequest request = new CreatePlanningTemplateRequest(
                siteId, "Semana Hospitalaria", "Notas", weekStart
        );
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/planning/templates");

        ResponseEntity<?> response = controller.createTemplate(null, request, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ProblemDetailDto error = (ProblemDetailDto) response.getBody();
        assertThat(error.code()).isEqualTo("INVALID_IDEMPOTENCY_KEY");
    }
}
