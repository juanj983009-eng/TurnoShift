package com.turnoshift.schedule.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.organization.domain.ActiveSiteView;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.application.coverage.CreateStaffingRequirementUseCase;
import com.turnoshift.schedule.application.coverage.DeleteStaffingRequirementUseCase;
import com.turnoshift.schedule.application.coverage.EvaluateOperationalCoverageUseCase;
import com.turnoshift.schedule.application.coverage.GetStaffingRequirementsUseCase;
import com.turnoshift.schedule.application.coverage.UpdateStaffingRequirementUseCase;
import com.turnoshift.schedule.domain.coverage.CoverageSource;
import com.turnoshift.schedule.domain.coverage.OperationalCoverageReport;
import com.turnoshift.schedule.domain.coverage.OperationalCoverageStatus;
import com.turnoshift.schedule.domain.coverage.OperationalCoverageSummary;
import com.turnoshift.schedule.domain.coverage.StaffingRequirement;
import com.turnoshift.schedule.domain.coverage.StaffingRequirementConflictException;
import com.turnoshift.schedule.domain.coverage.StaffingRequirementNotFoundException;
import com.turnoshift.schedule.domain.coverage.StaffingRequirementWithPosition;
import com.turnoshift.schedule.domain.ports.DraftNotEditableException;
import com.turnoshift.schedule.domain.ports.DraftScheduleMismatchException;
import com.turnoshift.schedule.domain.ports.StaffingRequirementRepository;
import com.turnoshift.schedule.infrastructure.web.dto.CreateStaffingRequirementRequest;
import com.turnoshift.schedule.infrastructure.web.dto.OperationalCoverageReportResponse;
import com.turnoshift.schedule.infrastructure.web.dto.StaffingRequirementResponse;
import com.turnoshift.schedule.infrastructure.web.dto.UpdateStaffingRequirementRequest;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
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

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: StaffingCoverageController — Endpoints, RBAC y Validaciones")
class StaffingCoverageControllerTest {

    @Mock
    private CreateStaffingRequirementUseCase createStaffingRequirementUseCase;
    @Mock
    private UpdateStaffingRequirementUseCase updateStaffingRequirementUseCase;
    @Mock
    private DeleteStaffingRequirementUseCase deleteStaffingRequirementUseCase;
    @Mock
    private GetStaffingRequirementsUseCase getStaffingRequirementsUseCase;
    @Mock
    private EvaluateOperationalCoverageUseCase evaluateOperationalCoverageUseCase;
    @Mock
    private StaffingRequirementRepository staffingRequirementRepository;
    @Mock
    private OrganizationConfigurationRepository organizationConfigurationRepository;
    @Mock
    private BusinessIdempotentOperationExecutor executor;
    @Mock
    private com.turnoshift.organization.application.SiteSecurityService siteSecurityService;

    private StaffingCoverageController controller;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID positionId = UUID.randomUUID();
    private final LocalDate weekStart = LocalDate.of(2026, 11, 9); // Lunes

    @BeforeEach
    void setUp() {
        controller = new StaffingCoverageController(
                createStaffingRequirementUseCase,
                updateStaffingRequirementUseCase,
                deleteStaffingRequirementUseCase,
                getStaffingRequirementsUseCase,
                evaluateOperationalCoverageUseCase,
                staffingRequirementRepository,
                organizationConfigurationRepository,
                executor,
                objectMapper,
                siteSecurityService
        );

        com.turnoshift.organization.domain.Site mockSite = new com.turnoshift.organization.domain.Site(
                siteId, orgId, "CENTRAL", "Sede Central", true, true, 1L, Instant.now(), Instant.now()
        );
        org.mockito.Mockito.lenient().when(siteSecurityService.authorizeSiteAccess(any(), any(), any(), any()))
                .thenReturn(mockSite);
        org.mockito.Mockito.lenient().when(siteSecurityService.authorizeSitePlanningAccess(any(), any(), any(), any()))
                .thenReturn(mockSite);
        org.mockito.Mockito.lenient().when(siteSecurityService.findSiteIdByStaffingRequirementId(any(), any()))
                .thenReturn(siteId);

        setSecurityContext("ADMINISTRADOR");
    }

    private void setSecurityContext(String role) {
        AuthenticatedIdentity identity = new AuthenticatedIdentity(
                userId,
                orgId,
                "admin@turnoshift.com",
                "Admin User",
                role,
                null,
                1L,
                "TurnoShift Demo",
                "America/Lima"
        );
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new TestingAuthenticationToken(identity, null, "ROLE_" + role));
        SecurityContextHolder.setContext(context);
    }

    @Test
    @DisplayName("GET /staffing-requirements denegado para rol COLABORADOR")
    void getRequirementsAccessDeniedForColaborador() {
        setSecurityContext("COLABORADOR");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/schedules/staffing-requirements");

        ResponseEntity<?> response = controller.getRequirements(
                weekStart.toString(), siteId.toString(), null, null, request
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        ProblemDetailDto problem = (ProblemDetailDto) response.getBody();
        assertThat(problem).isNotNull();
        assertThat(problem.code()).isEqualTo("ACCESS_DENIED");
    }

    @Test
    @DisplayName("GET /staffing-requirements falla si weekStart no es lunes")
    void getRequirementsFailsIfWeekStartIsNotMonday() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/schedules/staffing-requirements");

        ResponseEntity<?> response = controller.getRequirements(
                "2026-11-10", siteId.toString(), null, null, request // Martes
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ProblemDetailDto problem = (ProblemDetailDto) response.getBody();
        assertThat(problem).isNotNull();
        assertThat(problem.code()).isEqualTo("INVALID_SCHEDULE_WEEK_START");
    }

    @Test
    @DisplayName("GET /staffing-requirements exitoso")
    void getRequirementsSuccess() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/schedules/staffing-requirements");

        StaffingRequirement req = new StaffingRequirement(
                UUID.randomUUID(), orgId, siteId, weekStart, weekStart,
                positionId, LocalTime.of(8, 0), LocalTime.of(16, 0),
                2, 0L, userId, Instant.now(), Instant.now()
        );
        StaffingRequirementWithPosition item = new StaffingRequirementWithPosition(req, "Cajero", "CAJ");

        when(getStaffingRequirementsUseCase.execute(eq(orgId), eq(siteId), eq(weekStart), any(), any()))
                .thenReturn(List.of(item));

        ResponseEntity<?> response = controller.getRequirements(
                weekStart.toString(), siteId.toString(), null, null, request
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        @SuppressWarnings("unchecked")
        List<StaffingRequirementResponse> body = (List<StaffingRequirementResponse>) response.getBody();
        assertThat(body).hasSize(1);
        assertThat(body.getFirst().positionName()).isEqualTo("Cajero");
        assertThat(body.getFirst().minEmployees()).isEqualTo(2);
    }

    @Test
    @DisplayName("POST /staffing-requirements falla si startTime >= endTime")
    void createRequirementFailsIfStartNotBeforeEnd() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/schedules/staffing-requirements");

        CreateStaffingRequirementRequest req = new CreateStaffingRequirementRequest(
                siteId,
                weekStart,
                weekStart,
                positionId,
                LocalTime.of(16, 0),
                LocalTime.of(8, 0), // Posterior al revés
                2
        );

        ResponseEntity<?> response = controller.createRequirement(null, req, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ProblemDetailDto problem = (ProblemDetailDto) response.getBody();
        assertThat(problem.detail()).contains("startTime debe ser estrictamente anterior a endTime");
    }

    @Test
    @DisplayName("POST /staffing-requirements exitoso crea y retorna 201 con Location")
    void createRequirementSuccess() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/schedules/staffing-requirements");

        CreateStaffingRequirementRequest req = new CreateStaffingRequirementRequest(
                siteId,
                weekStart,
                weekStart,
                positionId,
                LocalTime.of(8, 0),
                LocalTime.of(16, 0),
                2
        );

        UUID generatedId = UUID.randomUUID();
        StaffingRequirement created = new StaffingRequirement(
                generatedId, orgId, siteId, weekStart, weekStart,
                positionId, LocalTime.of(8, 0), LocalTime.of(16, 0),
                2, 0L, userId, Instant.now(), Instant.now()
        );
        StaffingRequirementWithPosition item = new StaffingRequirementWithPosition(created, "Cajero", "CAJ");

        when(createStaffingRequirementUseCase.execute(any())).thenReturn(item);

        ResponseEntity<?> response = controller.createRequirement(null, req, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getHeaders().getLocation()).isEqualTo(URI.create("/api/v1/schedules/staffing-requirements/" + generatedId));
        StaffingRequirementResponse body = (StaffingRequirementResponse) response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.id()).isEqualTo(generatedId);
    }

    @Test
    @DisplayName("PUT /staffing-requirements/{id} lanza StaffingRequirementConflictException en conflicto")
    void updateRequirementThrowsConflictException() {
        MockHttpServletRequest request = new MockHttpServletRequest("PUT", "/api/v1/schedules/staffing-requirements/" + UUID.randomUUID());
        UUID id = UUID.randomUUID();

        UpdateStaffingRequirementRequest req = new UpdateStaffingRequirementRequest(
                weekStart,
                positionId,
                LocalTime.of(8, 0),
                LocalTime.of(16, 0),
                3,
                1L
        );

        when(updateStaffingRequirementUseCase.execute(any()))
                .thenThrow(new StaffingRequirementConflictException("Conflicto de versión"));

        org.junit.jupiter.api.Assertions.assertThrows(
                StaffingRequirementConflictException.class,
                () -> controller.updateRequirement(id.toString(), null, req, request)
        );
    }

    @Test
    @DisplayName("ExceptionHandler: conflicto de concurrencia retorna 409 Conflict")
    void handleStaffingRequirementConflictReturns409() {
        MockHttpServletRequest request = new MockHttpServletRequest("PUT", "/api/v1/schedules/staffing-requirements/" + UUID.randomUUID());
        StaffingRequirementConflictException ex = new StaffingRequirementConflictException("Conflicto de versión");

        ResponseEntity<ProblemDetailDto> response = controller.handleStaffingRequirementConflict(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ProblemDetailDto problem = response.getBody();
        assertThat(problem).isNotNull();
        assertThat(problem.code()).isEqualTo("STAFFING_REQUIREMENT_CONFLICT");
    }

    @Test
    @DisplayName("DELETE /staffing-requirements/{id} exitoso retorna 204 No Content")
    void deleteRequirementSuccess() {
        MockHttpServletRequest request = new MockHttpServletRequest("DELETE", "/api/v1/schedules/staffing-requirements/" + UUID.randomUUID());
        UUID id = UUID.randomUUID();

        doNothing().when(deleteStaffingRequirementUseCase).execute(orgId, id, 2L);

        ResponseEntity<?> response = controller.deleteRequirement(id.toString(), 2L, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(deleteStaffingRequirementUseCase).execute(orgId, id, 2L);
    }

    @Test
    @DisplayName("ExceptionHandler: requisito no encontrado retorna 404 Not Found")
    void handleStaffingRequirementNotFoundReturns404() {
        MockHttpServletRequest request = new MockHttpServletRequest("DELETE", "/api/v1/schedules/staffing-requirements/" + UUID.randomUUID());
        StaffingRequirementNotFoundException ex = new StaffingRequirementNotFoundException("No encontrado");

        ResponseEntity<ProblemDetailDto> response = controller.handleStaffingRequirementNotFound(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        ProblemDetailDto problem = response.getBody();
        assertThat(problem).isNotNull();
        assertThat(problem.code()).isEqualTo("STAFFING_REQUIREMENT_NOT_FOUND");
    }

    @Test
    @DisplayName("ExceptionHandler: borrador no corresponde al cuadrante retorna 400 Bad Request")
    void handleDraftScheduleMismatchReturns400() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/schedules/coverage");
        DraftScheduleMismatchException ex = new DraftScheduleMismatchException("El borrador pertenece a otra semana");

        ResponseEntity<ProblemDetailDto> response = controller.handleDraftScheduleMismatch(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ProblemDetailDto problem = response.getBody();
        assertThat(problem).isNotNull();
        assertThat(problem.code()).isEqualTo("DRAFT_SCHEDULE_MISMATCH");
        assertThat(problem.type()).isEqualTo("/problems/draft-schedule-mismatch");
        assertThat(problem.title()).isEqualTo("Borrador no corresponde al cuadrante");
        assertThat(problem.detail()).isEqualTo("El borrador pertenece a otra semana");
    }

    @Test
    @DisplayName("ExceptionHandler: borrador no editable retorna 409 Conflict")
    void handleDraftNotEditableReturns409() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/schedules/coverage");
        DraftNotEditableException ex = new DraftNotEditableException("El borrador no se encuentra en estado abierto");

        ResponseEntity<ProblemDetailDto> response = controller.handleDraftNotEditable(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ProblemDetailDto problem = response.getBody();
        assertThat(problem).isNotNull();
        assertThat(problem.code()).isEqualTo("DRAFT_NOT_EDITABLE");
        assertThat(problem.type()).isEqualTo("/problems/draft-not-editable");
        assertThat(problem.title()).isEqualTo("Borrador no editable");
        assertThat(problem.detail()).isEqualTo("El borrador no se encuentra en estado abierto");
    }

    @Test
    @DisplayName("GET /coverage falla si source es DRAFT pero draftId es omitido")
    void getCoverageFailsWhenDraftIdMissingForDraftSource() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/schedules/coverage");

        ResponseEntity<?> response = controller.getCoverage(
                weekStart.toString(), siteId.toString(), "DRAFT", null, null, null, request
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ProblemDetailDto problem = (ProblemDetailDto) response.getBody();
        assertThat(problem.detail()).contains("draftId");
    }

    @Test
    @DisplayName("GET /coverage exitoso para publicación vigente")
    void getCoveragePublishedSuccess() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/schedules/coverage");

        when(organizationConfigurationRepository.findOrganizationById(orgId))
                .thenReturn(Optional.of(new OrganizationView(orgId, "TurnoShift Demo", "America/Lima", 1L)));

        OperationalCoverageSummary summary = new OperationalCoverageSummary(
                1, 1, 0, 8L * 3600, 8L * 3600, 0L, 100.0
        );
        OperationalCoverageReport report = new OperationalCoverageReport(
                CoverageSource.PUBLISHED,
                UUID.randomUUID(),
                "Publicación oficial vigente",
                orgId,
                siteId,
                weekStart,
                "America/Lima",
                OperationalCoverageStatus.CONFIGURADA,
                "Cobertura calculada",
                summary,
                List.of()
        );

        when(evaluateOperationalCoverageUseCase.execute(any())).thenReturn(report);

        ResponseEntity<?> response = controller.getCoverage(
                weekStart.toString(), siteId.toString(), "PUBLISHED", null, null, null, request
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        OperationalCoverageReportResponse body = (OperationalCoverageReportResponse) response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.source()).isEqualTo(CoverageSource.PUBLISHED);
        assertThat(body.status()).isEqualTo(OperationalCoverageStatus.CONFIGURADA);
        assertThat(body.timeZone()).isEqualTo("America/Lima");
    }
}
