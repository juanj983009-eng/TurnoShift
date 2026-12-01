package com.turnoshift.shiftdrop.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.organization.application.SiteSecurityService;
import com.turnoshift.organization.domain.Site;
import com.turnoshift.organization.domain.SiteAccessDeniedException;
import com.turnoshift.schedule.domain.ports.PublicationBlockedByErrorsException;
import com.turnoshift.schedule.domain.ports.ValidationFingerprintMismatchException;
import com.turnoshift.security.idempotency.BusinessIdempotencyResult;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
import com.turnoshift.shiftdrop.application.ApplyToShiftDropUseCase;
import com.turnoshift.shiftdrop.application.ApproveShiftDropClaimUseCase;
import com.turnoshift.shiftdrop.application.CancelShiftDropClaimUseCase;
import com.turnoshift.shiftdrop.application.CreateShiftDropRequestUseCase;
import com.turnoshift.shiftdrop.application.GetCoveragePoolShiftsUseCase;
import com.turnoshift.shiftdrop.application.GetMyShiftClaimsUseCase;
import com.turnoshift.shiftdrop.application.GetMyShiftDropsUseCase;
import com.turnoshift.shiftdrop.application.GetShiftDropDetailUseCase;
import com.turnoshift.shiftdrop.application.GetSupervisorShiftDropsUseCase;
import com.turnoshift.shiftdrop.application.PreviewShiftDropApprovalUseCase;
import com.turnoshift.shiftdrop.application.RejectShiftDropClaimUseCase;
import com.turnoshift.shiftdrop.application.RejectShiftDropRequestUseCase;
import com.turnoshift.shiftdrop.application.ShiftDropDetailView;
import com.turnoshift.shiftdrop.application.WithdrawShiftDropRequestUseCase;
import com.turnoshift.shiftdrop.domain.ShiftDropClaim;
import com.turnoshift.shiftdrop.domain.ShiftDropIneligibleException;
import com.turnoshift.shiftdrop.domain.ShiftDropRequest;
import com.turnoshift.shiftdrop.domain.ShiftDropReservationConflictException;
import com.turnoshift.shiftdrop.domain.ShiftDropSelfClaimException;
import com.turnoshift.shiftdrop.domain.ShiftDropStatus;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropClaimRepository;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropRequestRepository;
import com.turnoshift.shiftdrop.infrastructure.web.dto.ApplyShiftDropClaimRequest;
import com.turnoshift.shiftdrop.infrastructure.web.dto.ApproveShiftDropClaimRequest;
import com.turnoshift.shiftdrop.infrastructure.web.dto.CreateShiftDropRequest;
import com.turnoshift.shiftdrop.infrastructure.web.dto.PreviewShiftDropApprovalRequest;
import com.turnoshift.shiftdrop.infrastructure.web.dto.ShiftDropApprovalResponse;
import com.turnoshift.shiftdrop.infrastructure.web.dto.ShiftDropResponse;
import com.turnoshift.team.domain.Employee;
import com.turnoshift.team.domain.EmployeeRepository;
import com.turnoshift.team.domain.Position;
import com.turnoshift.team.domain.PositionRepository;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: ShiftDropController — Capa API HTTP, Idempotencia y Seguridad RBAC (Bloque 5 / V41)")
class ShiftDropControllerTest {

    @Mock private CreateShiftDropRequestUseCase createShiftDropRequestUseCase;
    @Mock private GetCoveragePoolShiftsUseCase getCoveragePoolShiftsUseCase;
    @Mock private ApplyToShiftDropUseCase applyToShiftDropUseCase;
    @Mock private CancelShiftDropClaimUseCase cancelShiftDropClaimUseCase;
    @Mock private WithdrawShiftDropRequestUseCase withdrawShiftDropRequestUseCase;
    @Mock private GetMyShiftDropsUseCase getMyShiftDropsUseCase;
    @Mock private GetMyShiftClaimsUseCase getMyShiftClaimsUseCase;
    @Mock private GetSupervisorShiftDropsUseCase getSupervisorShiftDropsUseCase;
    @Mock private GetShiftDropDetailUseCase getShiftDropDetailUseCase;
    @Mock private PreviewShiftDropApprovalUseCase previewShiftDropApprovalUseCase;
    @Mock private ApproveShiftDropClaimUseCase approveShiftDropClaimUseCase;
    @Mock private RejectShiftDropRequestUseCase rejectShiftDropRequestUseCase;
    @Mock private RejectShiftDropClaimUseCase rejectShiftDropClaimUseCase;
    @Mock private ShiftDropRequestRepository shiftDropRequestRepository;
    @Mock private ShiftDropClaimRepository shiftDropClaimRepository;
    @Mock private EmployeeRepository employeeRepository;
    @Mock private PositionRepository positionRepository;
    @Mock private BusinessIdempotentOperationExecutor idempotentExecutor;
    @Mock private SiteSecurityService siteSecurityService;

    private MockMvc mockMvc;
    private ObjectMapper objectMapper;

    private final UUID orgId = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private final UUID siteId = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private final UUID userTitular = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private final UUID empTitular = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private final UUID userCandidate = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private final UUID empCandidate = UUID.fromString("66666666-6666-6666-6666-666666666666");
    private final UUID userSupervisor = UUID.fromString("77777777-7777-7777-7777-777777777777");

    private final UUID dropId = UUID.fromString("88888888-8888-8888-8888-888888888888");
    private final UUID claimId = UUID.fromString("99999999-9999-9999-9999-999999999999");
    private final UUID assignmentId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private final UUID positionId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");

    private final Instant now = Instant.parse("2026-11-20T08:00:00Z");

    @BeforeEach
    void setUp() {
        objectMapper = JsonMapper.builder().build();
        Clock clock = Clock.fixed(now, java.time.ZoneOffset.UTC);

        ShiftDropController controller = new ShiftDropController(
                createShiftDropRequestUseCase,
                getCoveragePoolShiftsUseCase,
                applyToShiftDropUseCase,
                cancelShiftDropClaimUseCase,
                withdrawShiftDropRequestUseCase,
                getMyShiftDropsUseCase,
                getMyShiftClaimsUseCase,
                getSupervisorShiftDropsUseCase,
                getShiftDropDetailUseCase,
                previewShiftDropApprovalUseCase,
                approveShiftDropClaimUseCase,
                rejectShiftDropRequestUseCase,
                rejectShiftDropClaimUseCase,
                shiftDropRequestRepository,
                shiftDropClaimRepository,
                employeeRepository,
                positionRepository,
                idempotentExecutor,
                objectMapper,
                siteSecurityService,
                clock
        );

        Site mockSite = new Site(siteId, orgId, "CENTRO", "Sede Centro", true, true, 1L, now, now);
        lenient().when(siteSecurityService.authorizeSiteAccess(any(), any(), any(), any())).thenReturn(mockSite);
        lenient().when(siteSecurityService.authorizeSitePlanningAccess(any(), any(), any(), any())).thenReturn(mockSite);
        lenient().when(siteSecurityService.findSiteIdByPublishedAssignmentId(any(), any())).thenReturn(siteId);

        Employee titularEmp = new Employee(empTitular, orgId, "E01", "Ana Gómez", positionId, siteId, true, 0L, now, now);
        Employee candEmp = new Employee(empCandidate, orgId, "E02", "Carlos Mendoza", positionId, siteId, true, 0L, now, now);
        lenient().when(employeeRepository.findById(orgId, empTitular)).thenReturn(Optional.of(titularEmp));
        lenient().when(employeeRepository.findById(orgId, empCandidate)).thenReturn(Optional.of(candEmp));

        Position pos = new Position(positionId, orgId, "CAJ", "Cajero", true, 0L, now, now);
        lenient().when(positionRepository.findById(orgId, positionId)).thenReturn(Optional.of(pos));
        lenient().when(shiftDropRequestRepository.findBreaksForRevision(any(), any())).thenReturn(List.of());
        lenient().when(shiftDropClaimRepository.findByShiftDropId(any(), any())).thenReturn(List.of());

        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticate(UUID userId, UUID employeeId, String role) {
        AuthenticatedIdentity identity = new AuthenticatedIdentity(
                userId, orgId, "user@turnoshift.test", "Usuario Test",
                role, employeeId, 1L, "Empresa Test", "UTC"
        );
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                identity, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))
        );
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(auth);
        SecurityContextHolder.setContext(context);
    }

    private ShiftDropRequest buildSampleDrop(ShiftDropStatus status) {
        return new ShiftDropRequest(
                dropId, orgId, UUID.randomUUID(), siteId, assignmentId,
                UUID.randomUUID(), UUID.randomUUID(), empTitular, positionId,
                now.plusSeconds(3600), now.plusSeconds(28800), status,
                "Cita médica", now.plusSeconds(3600),
                status == ShiftDropStatus.APROBADA ? now : null,
                null,
                status == ShiftDropStatus.APROBADA ? claimId : null,
                status == ShiftDropStatus.APROBADA ? UUID.randomUUID() : null,
                0L, now, now
        );
    }

    @Test
    @DisplayName("POST /api/v1/shift-drops: crea solicitud con idempotencia y retorna 201 Created con cabecera Location")
    void createShiftDropSuccess() throws Exception {
        authenticate(userTitular, empTitular, "COLABORADOR");
        UUID idemKey = UUID.randomUUID();
        CreateShiftDropRequest req = new CreateShiftDropRequest(assignmentId, "Cita médica familiar");

        ShiftDropRequest createdDrop = buildSampleDrop(ShiftDropStatus.DISPONIBLE_EN_BOLSA);
        when(createShiftDropRequestUseCase.execute(eq(orgId), eq(userTitular), eq(empTitular), eq(assignmentId), eq("Cita médica familiar"), eq(idemKey)))
                .thenReturn(createdDrop);

        when(idempotentExecutor.execute(any(), any())).thenAnswer(inv -> {
            var supplier = inv.getArgument(1, java.util.function.Supplier.class);
            return new BusinessIdempotencyResult.Proceed<>(supplier.get());
        });

        mockMvc.perform(post("/api/v1/shift-drops")
                        .header("Idempotency-Key", idemKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/v1/shift-drops/" + dropId))
                .andExpect(jsonPath("$.id").value(dropId.toString()))
                .andExpect(jsonPath("$.status").value("DISPONIBLE_EN_BOLSA"))
                .andExpect(jsonPath("$.titularEmployeeName").value("Ana Gómez"))
                .andExpect(jsonPath("$.positionName").value("Cajero"));
    }

    @Test
    @DisplayName("POST /api/v1/shift-drops: retorna 409 CONFLICT si el turno ya está reservado")
    void createShiftDropReservationConflict() throws Exception {
        authenticate(userTitular, empTitular, "COLABORADOR");
        UUID idemKey = UUID.randomUUID();
        CreateShiftDropRequest req = new CreateShiftDropRequest(assignmentId, "Motivo");

        when(idempotentExecutor.execute(any(), any()))
                .thenThrow(new ShiftDropReservationConflictException(assignmentId));

        mockMvc.perform(post("/api/v1/shift-drops")
                        .header("Idempotency-Key", idemKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SHIFT_DROP_RESERVATION_CONFLICT"))
                .andExpect(jsonPath("$.title").value("Turno reservado"));
    }

    @Test
    @DisplayName("POST /api/v1/shift-drops/{dropId}/claims: rechaza postulación incompatible con 422 SHIFT_DROP_INELIGIBLE")
    void applyClaimIneligible() throws Exception {
        authenticate(userCandidate, empCandidate, "COLABORADOR");
        UUID idemKey = UUID.randomUUID();
        ApplyShiftDropClaimRequest req = new ApplyShiftDropClaimRequest("Disponible");

        when(idempotentExecutor.execute(any(), any()))
                .thenThrow(new ShiftDropIneligibleException("El descanso previo al turno (300 min) no alcanza el mínimo continuo obligatorio (660 min) (RN-018)"));

        mockMvc.perform(post("/api/v1/shift-drops/" + dropId + "/claims")
                        .header("Idempotency-Key", idemKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SHIFT_DROP_INELIGIBLE"))
                .andExpect(jsonPath("$.title").value("Candidato no elegible"));
    }

    @Test
    @DisplayName("POST /api/v1/shift-drops/{dropId}/claims: rechaza auto-postulación del titular con 422 SHIFT_DROP_SELF_CLAIM")
    void applyClaimSelfPostulationForbidden() throws Exception {
        authenticate(userTitular, empTitular, "COLABORADOR");
        UUID idemKey = UUID.randomUUID();

        when(idempotentExecutor.execute(any(), any()))
                .thenThrow(new ShiftDropSelfClaimException("El colaborador titular no puede postularse a su propia cesión"));

        mockMvc.perform(post("/api/v1/shift-drops/" + dropId + "/claims")
                        .header("Idempotency-Key", idemKey.toString())
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SHIFT_DROP_SELF_CLAIM"))
                .andExpect(jsonPath("$.title").value("Auto-postulación no permitida"));
    }

    @Test
    @DisplayName("POST /api/v1/shift-drops/{dropId}/preview-approval: deniega acceso 403 si sede está fuera de alcance del supervisor")
    void previewApprovalSiteAccessDenied() throws Exception {
        authenticate(userSupervisor, null, "SUPERVISOR");
        PreviewShiftDropApprovalRequest req = new PreviewShiftDropApprovalRequest(claimId);

        ShiftDropRequest drop = buildSampleDrop(ShiftDropStatus.DISPONIBLE_EN_BOLSA);
        when(shiftDropRequestRepository.findById(orgId, dropId)).thenReturn(Optional.of(drop));
        when(siteSecurityService.authorizeSiteAccess(eq(orgId), eq(siteId), eq(userSupervisor), eq("SUPERVISOR")))
                .thenThrow(new SiteAccessDeniedException("Acceso a sede denegado para el supervisor"));

        mockMvc.perform(post("/api/v1/shift-drops/" + dropId + "/preview-approval")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SITE_ACCESS_DENIED"))
                .andExpect(jsonPath("$.title").value("Acceso a sede denegado"));
    }

    @Test
    @DisplayName("POST /api/v1/shift-drops/{dropId}/approve: rechaza con 400 si faltan versiones o huella requeridas")
    void approveMissingRequiredFields() throws Exception {
        authenticate(userSupervisor, null, "SUPERVISOR");
        UUID idemKey = UUID.randomUUID();
        ApproveShiftDropClaimRequest req = new ApproveShiftDropClaimRequest(
                claimId, null, 0L, null, Set.of(), "Motivo"
        );

        mockMvc.perform(post("/api/v1/shift-drops/" + dropId + "/approve")
                        .header("Idempotency-Key", idemKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MISSING_REQUIRED_FIELDS"));
    }

    @Test
    @DisplayName("POST /api/v1/shift-drops/{dropId}/approve: rechaza con 409 INVALID_VALIDATION_FINGERPRINT si huella no coincide")
    void approveFingerprintMismatch() throws Exception {
        authenticate(userSupervisor, null, "SUPERVISOR");
        UUID idemKey = UUID.randomUUID();
        ApproveShiftDropClaimRequest req = new ApproveShiftDropClaimRequest(
                claimId, 0L, 0L, "huella-desfasada", Set.of(), "Motivo"
        );

        ShiftDropRequest drop = buildSampleDrop(ShiftDropStatus.DISPONIBLE_EN_BOLSA);
        when(shiftDropRequestRepository.findById(orgId, dropId)).thenReturn(Optional.of(drop));
        when(idempotentExecutor.execute(any(), any()))
                .thenThrow(new ValidationFingerprintMismatchException("Huella inválida", "huella-desfasada", "huella-real"));

        mockMvc.perform(post("/api/v1/shift-drops/" + dropId + "/approve")
                        .header("Idempotency-Key", idemKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_VALIDATION_FINGERPRINT"));
    }

    @Test
    @DisplayName("POST /api/v1/shift-drops/{dropId}/approve: reintento idempotente devuelve respuesta previa con cabecera Idempotency-Replayed")
    void approveIdempotentReplay() throws Exception {
        authenticate(userSupervisor, null, "SUPERVISOR");
        UUID idemKey = UUID.randomUUID();
        ApproveShiftDropClaimRequest req = new ApproveShiftDropClaimRequest(
                claimId, 0L, 0L, "huella-valida", Set.of(), "Aprobado"
        );

        ShiftDropRequest drop = buildSampleDrop(ShiftDropStatus.DISPONIBLE_EN_BOLSA);
        when(shiftDropRequestRepository.findById(orgId, dropId)).thenReturn(Optional.of(drop));

        ShiftDropApprovalResponse cachedResp = new ShiftDropApprovalResponse(
                dropId, ShiftDropStatus.APROBADA, UUID.randomUUID(), 2, UUID.randomUUID(),
                empCandidate, "Carlos Mendoza", 0, now
        );

        when(idempotentExecutor.execute(any(), any())).thenReturn(new BusinessIdempotencyResult.Replay<>(cachedResp));

        mockMvc.perform(post("/api/v1/shift-drops/" + dropId + "/approve")
                        .header("Idempotency-Key", idemKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotency-Replayed", "true"))
                .andExpect(jsonPath("$.shiftDropId").value(dropId.toString()))
                .andExpect(jsonPath("$.status").value("APROBADA"))
                .andExpect(jsonPath("$.reassignedEmployeeName").value("Carlos Mendoza"));
    }

    @Test
    @DisplayName("POST /api/v1/shift-drops/{dropId}/approve: clave reutilizada con payload diferente retorna 409 IDEMPOTENCY_KEY_REUSED")
    void approveIdempotencyKeyReused() throws Exception {
        authenticate(userSupervisor, null, "SUPERVISOR");
        UUID idemKey = UUID.randomUUID();
        ApproveShiftDropClaimRequest req = new ApproveShiftDropClaimRequest(
                claimId, 0L, 0L, "huella-valida", Set.of(), "Aprobado"
        );

        ShiftDropRequest drop = buildSampleDrop(ShiftDropStatus.DISPONIBLE_EN_BOLSA);
        when(shiftDropRequestRepository.findById(orgId, dropId)).thenReturn(Optional.of(drop));

        when(idempotentExecutor.execute(any(), any())).thenReturn(new BusinessIdempotencyResult.KeyReused<>());

        mockMvc.perform(post("/api/v1/shift-drops/" + dropId + "/approve")
                        .header("Idempotency-Key", idemKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"))
                .andExpect(jsonPath("$.title").value("Clave de idempotencia reutilizada"));
    }

    @Test
    @DisplayName("GET /api/v1/shift-drops/{dropId}: colaborador candidato solo ve su postulación, no postulaciones ajenas")
    void getDetailCollaboratorPrivacy() throws Exception {
        authenticate(userCandidate, empCandidate, "COLABORADOR");

        ShiftDropRequest drop = buildSampleDrop(ShiftDropStatus.DISPONIBLE_EN_BOLSA);
        ShiftDropClaim candidateClaim = new ShiftDropClaim(claimId, orgId, dropId, empCandidate, com.turnoshift.shiftdrop.domain.ShiftDropClaimStatus.PENDIENTE, "Nota", null, 0L, now, now);
        ShiftDropClaim otherClaim = new ShiftDropClaim(UUID.randomUUID(), orgId, dropId, UUID.randomUUID(), com.turnoshift.shiftdrop.domain.ShiftDropClaimStatus.PENDIENTE, "Nota ajena", null, 0L, now, now);

        ShiftDropDetailView view = new ShiftDropDetailView(drop, List.of(candidateClaim, otherClaim), List.of());
        when(getShiftDropDetailUseCase.execute(orgId, dropId)).thenReturn(view);

        mockMvc.perform(get("/api/v1/shift-drops/" + dropId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.drop.id").value(dropId.toString()))
                .andExpect(jsonPath("$.claims.length()").value(1))
                .andExpect(jsonPath("$.claims[0].candidateEmployeeId").value(empCandidate.toString()));
    }

    @Test
    @DisplayName("GET /api/v1/shift-drops/{dropId}: colaborador sin vínculo ni postulación recibe 403 ACCESS_DENIED")
    void getDetailUnrelatedCollaboratorForbidden() throws Exception {
        UUID strangerEmp = UUID.randomUUID();
        authenticate(UUID.randomUUID(), strangerEmp, "COLABORADOR");

        ShiftDropRequest drop = buildSampleDrop(ShiftDropStatus.DISPONIBLE_EN_BOLSA);
        ShiftDropClaim candidateClaim = new ShiftDropClaim(claimId, orgId, dropId, empCandidate, com.turnoshift.shiftdrop.domain.ShiftDropClaimStatus.PENDIENTE, "Nota", null, 0L, now, now);

        ShiftDropDetailView view = new ShiftDropDetailView(drop, List.of(candidateClaim), List.of());
        when(getShiftDropDetailUseCase.execute(orgId, dropId)).thenReturn(view);

        mockMvc.perform(get("/api/v1/shift-drops/" + dropId))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("OpenAPI: openapi.yaml es sintácticamente válido y contiene el catálogo de cesiones (Bloque 5 / V41)")
    void openApiContractIsValidForShiftDrops() throws Exception {
        org.yaml.snakeyaml.Yaml yaml = new org.yaml.snakeyaml.Yaml();
        File file = new File("src/test/resources/openapi.yaml");
        if (!file.exists()) {
            file = new File("backend/src/test/resources/openapi.yaml");
        }
        assertThat(file).exists();

        try (InputStream is = new FileInputStream(file)) {
            Map<String, Object> doc = yaml.load(is);
            assertThat(doc).isNotNull();

            @SuppressWarnings("unchecked")
            Map<String, Object> paths = (Map<String, Object>) doc.get("paths");
            assertThat(paths)
                    .containsKey("/shift-drops")
                    .containsKey("/shift-drops/coverage-pool")
                    .containsKey("/shift-drops/{dropId}/claims")
                    .containsKey("/shift-drops/{dropId}/claims/{claimId}/cancel")
                    .containsKey("/shift-drops/{dropId}/withdraw")
                    .containsKey("/shift-drops/my-drops")
                    .containsKey("/shift-drops/my-claims")
                    .containsKey("/shift-drops/supervisor")
                    .containsKey("/shift-drops/{dropId}")
                    .containsKey("/shift-drops/{dropId}/preview-approval")
                    .containsKey("/shift-drops/{dropId}/approve")
                    .containsKey("/shift-drops/{dropId}/reject")
                    .containsKey("/shift-drops/{dropId}/claims/{claimId}/reject");

            @SuppressWarnings("unchecked")
            Map<String, Object> components = (Map<String, Object>) doc.get("components");
            @SuppressWarnings("unchecked")
            Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
            assertThat(schemas)
                    .containsKey("CreateShiftDropRequest")
                    .containsKey("ShiftDropResponse")
                    .containsKey("ApplyShiftDropClaimRequest")
                    .containsKey("ShiftDropClaimResponse")
                    .containsKey("WithdrawShiftDropRequest")
                    .containsKey("RejectShiftDropRequest")
                    .containsKey("RejectShiftDropClaimRequest")
                    .containsKey("PreviewShiftDropApprovalRequest")
                    .containsKey("ShiftDropApprovalPreviewResponse")
                    .containsKey("ApproveShiftDropClaimRequest")
                    .containsKey("ShiftDropApprovalResponse")
                    .containsKey("ShiftDropEventResponse")
                    .containsKey("ShiftDropDetailResponse");
        }
    }
}
