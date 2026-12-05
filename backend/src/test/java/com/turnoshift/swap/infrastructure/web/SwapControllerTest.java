package com.turnoshift.swap.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.schedule.domain.ports.ValidationFingerprintMismatchException;
import com.turnoshift.security.idempotency.BusinessIdempotencyResult;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
import com.turnoshift.swap.application.AcceptSwapRequestUseCase;
import com.turnoshift.swap.application.ApproveSwapCommand;
import com.turnoshift.swap.application.ApproveSwapRequestUseCase;
import com.turnoshift.swap.application.CancelSwapRequestUseCase;
import com.turnoshift.swap.application.CreateSwapRequestUseCase;
import com.turnoshift.swap.application.GetAdminSwapsUseCase;
import com.turnoshift.swap.application.GetMySwapsUseCase;
import com.turnoshift.swap.application.GetSwapCandidatesUseCase;
import com.turnoshift.swap.application.GetSwapDetailUseCase;
import com.turnoshift.swap.application.PreviewSwapApprovalUseCase;
import com.turnoshift.swap.application.RejectSwapRequestUseCase;
import com.turnoshift.swap.application.SwapApprovalPreviewResult;
import com.turnoshift.swap.application.SwapApprovalResult;
import com.turnoshift.swap.domain.SwapAction;
import com.turnoshift.swap.domain.SwapAssignmentReservedException;
import com.turnoshift.swap.domain.SwapCandidateRecord;
import com.turnoshift.swap.domain.SwapRequest;
import com.turnoshift.swap.domain.SwapSelfApprovalException;
import com.turnoshift.swap.domain.SwapStatus;
import com.turnoshift.swap.infrastructure.idempotency.SwapIdempotentCommand;
import com.turnoshift.swap.infrastructure.web.dto.ApproveSwapRequest;
import com.turnoshift.swap.infrastructure.web.dto.CreateSwapRequest;
import com.turnoshift.swap.infrastructure.web.dto.PreviewSwapApprovalRequest;
import com.turnoshift.swap.infrastructure.web.dto.SwapTransitionRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.bind.support.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: SwapController — API HTTP de Intercambio Supervisado de Turnos (I4 / MVP-07)")
class SwapControllerTest {

    @Mock
    private GetSwapCandidatesUseCase getSwapCandidatesUseCase;
    @Mock
    private CreateSwapRequestUseCase createSwapRequestUseCase;
    @Mock
    private AcceptSwapRequestUseCase acceptSwapRequestUseCase;
    @Mock
    private RejectSwapRequestUseCase rejectSwapRequestUseCase;
    @Mock
    private CancelSwapRequestUseCase cancelSwapRequestUseCase;
    @Mock
    private PreviewSwapApprovalUseCase previewSwapApprovalUseCase;
    @Mock
    private ApproveSwapRequestUseCase approveSwapRequestUseCase;
    @Mock
    private GetMySwapsUseCase getMySwapsUseCase;
    @Mock
    private GetAdminSwapsUseCase getAdminSwapsUseCase;
    @Mock
    private GetSwapDetailUseCase getSwapDetailUseCase;
    @Mock
    private BusinessIdempotentOperationExecutor idempotentExecutor;
    @Mock
    private com.turnoshift.organization.application.SiteSecurityService siteSecurityService;

    private MockMvc mockMvc;
    private ObjectMapper objectMapper;

    private final UUID orgId = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private final UUID userColabA = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private final UUID empColabA = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private final UUID userColabB = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private final UUID empColabB = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private final UUID supervisorUser = UUID.fromString("66666666-6666-6666-6666-666666666666");

    private final UUID assignA = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private final UUID revA = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    private final UUID assignB = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
    private final UUID revB = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
    private final UUID schedId = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee");
    private final UUID pubId = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff");
    private final UUID swapId = UUID.fromString("77777777-7777-7777-7777-777777777777");

    private final Instant now = Instant.parse("2026-11-02T10:00:00Z");

    @BeforeEach
    void setUp() {
        objectMapper = JsonMapper.builder().build();
        SwapController controller = new SwapController(
                getSwapCandidatesUseCase,
                createSwapRequestUseCase,
                acceptSwapRequestUseCase,
                rejectSwapRequestUseCase,
                cancelSwapRequestUseCase,
                previewSwapApprovalUseCase,
                approveSwapRequestUseCase,
                getMySwapsUseCase,
                getAdminSwapsUseCase,
                getSwapDetailUseCase,
                idempotentExecutor,
                objectMapper,
                siteSecurityService
        );

        UUID mockSiteId = UUID.randomUUID();
        com.turnoshift.organization.domain.Site mockSite = new com.turnoshift.organization.domain.Site(
                mockSiteId, orgId, "CENTRAL", "Sede Central", true, true, 1L, Instant.now(), Instant.now()
        );
        org.mockito.Mockito.lenient().when(siteSecurityService.findSiteIdByPublishedAssignmentId(any(), any()))
                .thenReturn(mockSiteId);
        org.mockito.Mockito.lenient().when(siteSecurityService.findSiteIdBySwapId(any(), any()))
                .thenReturn(mockSiteId);
        org.mockito.Mockito.lenient().when(siteSecurityService.authorizeSiteAccess(any(), any(), any(), any()))
                .thenReturn(mockSite);
        org.mockito.Mockito.lenient().when(siteSecurityService.authorizeSitePlanningAccess(any(), any(), any(), any()))
                .thenReturn(mockSite);

        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticate(UUID userId, UUID employeeId, String role) {
        AuthenticatedIdentity identity = new AuthenticatedIdentity(
                userId, orgId, "user@turnoshift.test", "Usuario Test",
                role, employeeId, 1L, "Empresa Demo", "UTC"
        );
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                identity, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))
        );
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(auth);
        SecurityContextHolder.setContext(context);
    }

    @Test
    @DisplayName("GET /api/v1/me/swap-candidates: colaborador consulta compañeros elegibles para un turno publicado")
    void getSwapCandidatesSuccess() throws Exception {
        authenticate(userColabA, empColabA, "COLABORADOR");

        SwapCandidateRecord cand = new SwapCandidateRecord(
                assignB, revB, schedId, pubId, empColabB, "Beto Perez",
                UUID.randomUUID(), "Cajero", now.plus(Duration.ofHours(24)), now.plus(Duration.ofHours(32))
        );

        when(getSwapCandidatesUseCase.execute(eq(orgId), eq(empColabA), eq(assignA), any(), any()))
                .thenReturn(List.of(cand));

        mockMvc.perform(get("/api/v1/me/swap-candidates")
                        .param("sourceAssignmentId", assignA.toString())
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$[0].assignmentId").value(assignB.toString()))
                .andExpect(jsonPath("$[0].employeeName").value("Beto Perez"))
                .andExpect(jsonPath("$[0].positionName").value("Cajero"));
    }

    @Test
    @DisplayName("POST /api/v1/swaps: conflicto 409 SWAP_ASSIGNMENT_RESERVED si un turno ya está reservado")
    void createSwapConflictReserved() throws Exception {
        authenticate(userColabA, empColabA, "COLABORADOR");

        UUID idemKey = UUID.randomUUID();
        CreateSwapRequest requestBody = new CreateSwapRequest(
                assignA, revA, assignB, revB
        );

        when(idempotentExecutor.execute(any(), any()))
                .thenThrow(new SwapAssignmentReservedException(assignA));

        mockMvc.perform(post("/api/v1/swaps")
                        .header("Idempotency-Key", idemKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(requestBody)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SWAP_ASSIGNMENT_RESERVED"))
                .andExpect(jsonPath("$.title").value("Turno reservado"));
    }

    @Test
    @DisplayName("POST /api/v1/swaps/{id}/approval-preview: rechaza con 403 SWAP_SELF_APPROVAL si supervisor es participante")
    void previewSwapParticipantForbidden() throws Exception {
        // userColabA intenta previsualizar aprobación como SUPERVISOR pero fue el solicitante
        authenticate(userColabA, empColabA, "SUPERVISOR");

        PreviewSwapApprovalRequest req = new PreviewSwapApprovalRequest(0L);

        when(previewSwapApprovalUseCase.execute(orgId, userColabA, "SUPERVISOR", swapId, 0L))
                .thenThrow(new SwapSelfApprovalException("El aprobador no puede ser participante (RN-039)"));

        mockMvc.perform(post("/api/v1/swaps/" + swapId + "/approval-preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SWAP_SELF_APPROVAL"))
                .andExpect(jsonPath("$.title").value("Revisión independiente requerida"));
    }

    @Test
    @DisplayName("POST /api/v1/swaps/{id}/approve: rechaza con 409 INVALID_VALIDATION_FINGERPRINT si huella no coincide")
    void approveSwapFingerprintMismatch() throws Exception {
        authenticate(supervisorUser, null, "SUPERVISOR");

        UUID idemKey = UUID.randomUUID();
        ApproveSwapRequest req = new ApproveSwapRequest(
                1L, "huella-invalida", "Cambio necesario", Set.of()
        );

        when(idempotentExecutor.execute(any(), any()))
                .thenThrow(new ValidationFingerprintMismatchException("Huella inválida", "huella-invalida", "huella-esperada"));

        mockMvc.perform(post("/api/v1/swaps/" + swapId + "/approve")
                        .header("Idempotency-Key", idemKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_VALIDATION_FINGERPRINT"))
                .andExpect(jsonPath("$.title").value("Huella de validación inválida"));
    }

    @Test
    @DisplayName("POST /api/v1/swaps/{id}/approve: supervisor independiente aprueba exitosamente con idempotencia")
    void approveSwapSuccess() throws Exception {
        authenticate(supervisorUser, null, "SUPERVISOR");

        UUID idemKey = UUID.randomUUID();
        ApproveSwapRequest req = new ApproveSwapRequest(
                1L, "huella-valida-123", "Aprobado operativamente", Set.of()
        );

        when(idempotentExecutor.execute(any(), any())).thenAnswer(inv -> {
            return new BusinessIdempotencyResult.Proceed<>(
                    new com.turnoshift.swap.infrastructure.web.dto.SwapApprovalResponse(
                            swapId, SwapStatus.APROBADA, 2L, true, UUID.randomUUID(),
                            List.of(new com.turnoshift.swap.infrastructure.web.dto.SwapApprovalResponse.PublicationSummaryResponse(
                                    pubId, schedId, 3
                            ))
                    )
            );
        });

        mockMvc.perform(post("/api/v1/swaps/" + swapId + "/approve")
                        .header("Idempotency-Key", idemKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(swapId.toString()))
                .andExpect(jsonPath("$.status").value("APROBADA"))
                .andExpect(jsonPath("$.publications[0].number").value(3));
    }

    @Test
    @DisplayName("OpenAPI: openapi.yaml es sintácticamente válido y contiene el contrato de intercambios I4")
    void openApiContractIsValid() throws Exception {
        org.yaml.snakeyaml.Yaml yaml = new org.yaml.snakeyaml.Yaml();
        java.io.File file = new java.io.File("src/test/resources/openapi.yaml");
        if (!file.exists()) {
            file = new java.io.File("backend/src/test/resources/openapi.yaml");
        }
        org.assertj.core.api.Assertions.assertThat(file).exists();
        try (java.io.InputStream is = new java.io.FileInputStream(file)) {
            java.util.Map<String, Object> doc = yaml.load(is);
            org.assertj.core.api.Assertions.assertThat(doc).isNotNull();
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> paths = (java.util.Map<String, Object>) doc.get("paths");
            org.assertj.core.api.Assertions.assertThat(paths)
                    .containsKey("/swaps")
                    .containsKey("/swaps/{id}")
                    .containsKey("/swaps/{id}/accept")
                    .containsKey("/swaps/{id}/reject")
                    .containsKey("/swaps/{id}/cancel")
                    .containsKey("/swaps/{id}/approval-preview")
                    .containsKey("/swaps/{id}/approve")
                    .containsKey("/me/swap-candidates")
                    .containsKey("/me/swaps");

            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> components = (java.util.Map<String, Object>) doc.get("components");
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> schemas = (java.util.Map<String, Object>) components.get("schemas");
            org.assertj.core.api.Assertions.assertThat(schemas)
                    .containsKey("SwapResponse")
                    .containsKey("SwapDetailResponse")
                    .containsKey("SwapApprovalPreviewResponse")
                    .containsKey("SwapApprovalResponse")
                    .containsKey("SwapCandidateResponse");
        }
    }

    @Test
    @DisplayName("GET /api/v1/swaps?status=PENDIENTE_SUPERVISOR devuelve 200 filtrado por sedes autorizadas para SUPERVISOR")
    void getAdminSwaps_unpagedSupervisor_filtersByAuthorizedSites() throws Exception {
        authenticate(supervisorUser, null, "SUPERVISOR");
        UUID authorizedSite = UUID.randomUUID();
        UUID unauthorizedSite = UUID.randomUUID();
        UUID assignAuth = UUID.randomUUID();
        UUID assignUnauth = UUID.randomUUID();
        UUID swapAuth = UUID.randomUUID();
        UUID swapUnauth = UUID.randomUUID();

        UUID posId = UUID.randomUUID();
        var srcAuth = new com.turnoshift.swap.application.SwapDetailView.SwapShiftItemView(
                assignAuth, revA, schedId, empColabA, "Colab A", posId, "Mantenimiento",
                Instant.parse("2026-12-04T13:00:00Z"), Instant.parse("2026-12-04T21:00:00Z")
        );
        var srcUnauth = new com.turnoshift.swap.application.SwapDetailView.SwapShiftItemView(
                assignUnauth, revA, schedId, empColabA, "Colab A", posId, "Mantenimiento",
                Instant.parse("2026-12-04T13:00:00Z"), Instant.parse("2026-12-04T21:00:00Z")
        );
        var targetShift = new com.turnoshift.swap.application.SwapDetailView.SwapShiftItemView(
                assignB, revB, schedId, empColabB, "Colab B", posId, "Mantenimiento",
                Instant.parse("2026-12-05T13:00:00Z"), Instant.parse("2026-12-05T21:00:00Z")
        );

        var viewAuth = new com.turnoshift.swap.application.SwapDetailView(
                swapAuth, SwapStatus.PENDIENTE_SUPERVISOR, 1L, now.plusSeconds(3600), null, null, null,
                userColabA, "Colab A", userColabB, "Colab B",
                srcAuth, targetShift, List.of(), List.of()
        );
        var viewUnauth = new com.turnoshift.swap.application.SwapDetailView(
                swapUnauth, SwapStatus.PENDIENTE_SUPERVISOR, 1L, now.plusSeconds(3600), null, null, null,
                userColabA, "Colab A", userColabB, "Colab B",
                srcUnauth, targetShift, List.of(), List.of()
        );

        when(getAdminSwapsUseCase.execute(orgId, supervisorUser, "SUPERVISOR", SwapStatus.PENDIENTE_SUPERVISOR))
                .thenReturn(List.of(viewAuth, viewUnauth));
        when(siteSecurityService.listAccessibleSites(orgId, supervisorUser, "SUPERVISOR"))
                .thenReturn(List.of(new com.turnoshift.organization.domain.AccessibleSiteDto(authorizedSite, "PRINCIPAL", "Sede Surco", true, true, true)));
        when(siteSecurityService.findSiteIdByPublishedAssignmentId(orgId, assignAuth)).thenReturn(authorizedSite);
        when(siteSecurityService.findSiteIdByPublishedAssignmentId(orgId, assignUnauth)).thenReturn(unauthorizedSite);

        mockMvc.perform(get("/api/v1/swaps").param("status", "PENDIENTE_SUPERVISOR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(swapAuth.toString()));
    }

    @Test
    @DisplayName("GET /api/v1/me/swaps soporta paginación y filtros de servidor para colaborador")
    void getMySwapsSoportaPaginacionYFiltrosDeServidor() throws Exception {
        authenticate(userColabA, empColabA, "COLABORADOR");

        UUID swapId = UUID.randomUUID();
        UUID assignId = UUID.randomUUID();
        var now = java.time.Instant.now();
        var view = new com.turnoshift.swap.application.SwapDetailView(
                swapId, SwapStatus.PENDIENTE_COMPANERO, 1L, now.plusSeconds(3600), null, null, null,
                userColabA, "Juan", userColabB, "Ana",
                null, null, List.of(com.turnoshift.swap.domain.SwapAction.CANCEL), List.of()
        );

        when(getMySwapsUseCase.executePaged(orgId, userColabA, "COLABORADOR", "PENDING", null, "SENT", "Ana", 0, 6))
                .thenReturn(new com.turnoshift.swap.application.GetMySwapsUseCase.PagedMySwapsResult(
                        List.of(view), 0, 6, 1L, 1,
                        java.util.Map.of("ALL", 3L, "PENDING", 1L, "COMPLETED", 2L),
                        List.of(assignId)
                ));

        mockMvc.perform(get("/api/v1/me/swaps")
                        .param("filter", "PENDING")
                        .param("direction", "SENT")
                        .param("q", "Ana")
                        .param("page", "0")
                        .param("size", "6"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.counts.PENDING").value(1))
                .andExpect(jsonPath("$.items[0].id").value(swapId.toString()))
                .andExpect(jsonPath("$.activeSourceAssignmentIds[0]").value(assignId.toString()));
    }
}
