package com.turnoshift.assisted.infrastructure.web;

import com.turnoshift.assisted.application.ApplyAssistedAssignmentUseCase;
import com.turnoshift.assisted.application.PreviewAssistedAssignmentUseCase;
import com.turnoshift.assisted.domain.AssistedAssignmentBlockedException;
import com.turnoshift.assisted.domain.AssistedAssignmentReport;
import com.turnoshift.assisted.domain.AssistedAssignmentSummary;
import com.turnoshift.assisted.domain.ProposalFingerprintMismatchException;
import com.turnoshift.assisted.infrastructure.web.dto.ApplyAssistedAssignmentRequest;
import com.turnoshift.assisted.infrastructure.web.dto.PreviewAssistedAssignmentRequest;
import com.turnoshift.assisted.infrastructure.web.dto.PreviewAssistedAssignmentResponse;
import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.organization.domain.SiteAccessDeniedException;
import com.turnoshift.schedule.domain.DraftStatus;
import com.turnoshift.schedule.domain.ports.DraftNotEditableException;
import com.turnoshift.schedule.domain.ports.DraftNotFoundException;
import com.turnoshift.schedule.domain.ports.DraftOutdatedException;
import com.turnoshift.schedule.domain.ports.TimezoneTransitionConflictException;
import com.turnoshift.schedule.domain.validation.BlockingErrorCode;
import com.turnoshift.schedule.domain.validation.ValidationBlockingError;
import com.turnoshift.schedule.infrastructure.web.dto.ScheduleDraftDetailResponse;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import com.turnoshift.security.idempotency.BusinessIdempotencyResult;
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

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: AssistedAssignmentController — Endpoints de Previsualización y Aplicación (7.3)")
class AssistedAssignmentControllerTest {

    @Mock
    private PreviewAssistedAssignmentUseCase previewUseCase;
    @Mock
    private ApplyAssistedAssignmentUseCase applyUseCase;
    @Mock
    private BusinessIdempotentOperationExecutor idempotentExecutor;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private AssistedAssignmentController controller;

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID draftId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final LocalDate weekStart = LocalDate.of(2026, 11, 23);
    private final UUID idempotencyKey = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        controller = new AssistedAssignmentController(
                previewUseCase,
                applyUseCase,
                idempotentExecutor,
                objectMapper
        );

        setSecurityContext("SUPERVISOR");
    }

    private void setSecurityContext(String role) {
        if (role == null) {
            SecurityContextHolder.clearContext();
            return;
        }
        AuthenticatedIdentity identity = new AuthenticatedIdentity(
                userId, orgId, "supervisor@turnoshift.com", "Supervisor Test", role,
                null, 1L, "Org Test", "America/Bogota"
        );
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new TestingAuthenticationToken(identity, null, "ROLE_" + role));
        SecurityContextHolder.setContext(context);
    }

    // =========================================================================
    // PREVIEW ENDPOINT TESTS
    // =========================================================================

    @Test
    @DisplayName("Preview: 200 OK con respuesta completa y no-store cuando los datos son válidos")
    void previewSuccess() {
        PreviewAssistedAssignmentRequest request = new PreviewAssistedAssignmentRequest(
                draftId, null, null
        );
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/planning/assisted-assignment/preview");

        AssistedAssignmentSummary summary = AssistedAssignmentSummary.of(1, 1, 0, 1);
        AssistedAssignmentReport report = new AssistedAssignmentReport(draftId, siteId, weekStart, Instant.now(), summary, List.of());
        PreviewAssistedAssignmentResponse mockResp = new PreviewAssistedAssignmentResponse(
                draftId, siteId, weekStart, 1L, "aabbcc112233", 0, 1, List.of(), report, List.of(), List.of(), true
        );

        when(previewUseCase.execute(orgId, draftId, null, null, userId, "SUPERVISOR"))
                .thenReturn(mockResp);

        ResponseEntity<?> response = controller.preview(request, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getFirst("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getBody()).isEqualTo(mockResp);
    }

    @Test
    @DisplayName("Preview: 401 SESSION_REQUIRED cuando no hay usuario autenticado")
    void previewRequiresSession() {
        setSecurityContext(null);
        PreviewAssistedAssignmentRequest request = new PreviewAssistedAssignmentRequest(draftId, null, null);
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/planning/assisted-assignment/preview");

        ResponseEntity<?> response = controller.preview(request, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        ProblemDetailDto problem = (ProblemDetailDto) response.getBody();
        assertThat(problem.code()).isEqualTo("SESSION_REQUIRED");
    }

    @Test
    @DisplayName("Preview: 403 ACCESS_DENIED si el rol es COLABORADOR")
    void previewAccessDeniedForEmployeeRole() {
        setSecurityContext("COLABORADOR");
        PreviewAssistedAssignmentRequest request = new PreviewAssistedAssignmentRequest(draftId, null, null);
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/planning/assisted-assignment/preview");

        ResponseEntity<?> response = controller.preview(request, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        ProblemDetailDto problem = (ProblemDetailDto) response.getBody();
        assertThat(problem.code()).isEqualTo("ACCESS_DENIED");
    }

    @Test
    @DisplayName("Preview: 400 VALIDATION_FAILED si no se envía draftId ni (siteId, weekStart)")
    void previewFailsWhenNoIdentifiersProvided() {
        PreviewAssistedAssignmentRequest request = new PreviewAssistedAssignmentRequest(null, null, null);
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/planning/assisted-assignment/preview");

        ResponseEntity<?> response = controller.preview(request, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ProblemDetailDto problem = (ProblemDetailDto) response.getBody();
        assertThat(problem.code()).isEqualTo("VALIDATION_FAILED");
    }

    // =========================================================================
    // APPLY ENDPOINT TESTS
    // =========================================================================

    @Test
    @DisplayName("Apply: 200 OK en primera ejecución (Proceed) con Idempotency-Key obligatoria")
    @SuppressWarnings("unchecked")
    void applyInitialRequestProceedsSuccessfully() {
        ApplyAssistedAssignmentRequest request = new ApplyAssistedAssignmentRequest(
                draftId, null, null, 1L, "aabbcc112233"
        );
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/planning/assisted-assignment/apply");

        ScheduleDraftDetailResponse detailResp = new ScheduleDraftDetailResponse(
                draftId, orgId, UUID.randomUUID(), null, DraftStatus.BORRADOR, null, null, userId, 2L,
                Instant.now(), Instant.now(), false, List.of()
        );

        when(idempotentExecutor.execute(any(), any(Supplier.class)))
                .thenReturn(new BusinessIdempotencyResult.Proceed<>(detailResp));

        ResponseEntity<?> response = controller.apply(idempotencyKey.toString(), request, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getFirst("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getHeaders().get("Idempotency-Replayed")).isNull();
        assertThat(response.getBody()).isEqualTo(detailResp);
    }

    @Test
    @DisplayName("Apply: 200 OK con cabecera Idempotency-Replayed: true en reintento idéntico (Replay)")
    @SuppressWarnings("unchecked")
    void applyReplayedRequestReturnsOriginalResponseWithReplayedHeader() {
        ApplyAssistedAssignmentRequest request = new ApplyAssistedAssignmentRequest(
                draftId, null, null, 1L, "aabbcc112233"
        );
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/planning/assisted-assignment/apply");

        ScheduleDraftDetailResponse detailResp = new ScheduleDraftDetailResponse(
                draftId, orgId, UUID.randomUUID(), null, DraftStatus.BORRADOR, null, null, userId, 2L,
                Instant.now(), Instant.now(), false, List.of()
        );

        when(idempotentExecutor.execute(any(), any(Supplier.class)))
                .thenReturn(new BusinessIdempotencyResult.Replay<>(detailResp));

        ResponseEntity<?> response = controller.apply(idempotencyKey.toString(), request, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getFirst("Idempotency-Replayed")).isEqualTo("true");
        assertThat(response.getBody()).isEqualTo(detailResp);
    }

    @Test
    @DisplayName("Apply: 400 INVALID_IDEMPOTENCY_KEY si falta la cabecera Idempotency-Key o no es UUID")
    void applyFailsWhenIdempotencyKeyMissingOrInvalid() {
        ApplyAssistedAssignmentRequest request = new ApplyAssistedAssignmentRequest(
                draftId, null, null, 1L, "aabbcc112233"
        );
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/planning/assisted-assignment/apply");

        // Cabecera nula
        ResponseEntity<?> respNull = controller.apply(null, request, httpRequest);
        assertThat(respNull.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(((ProblemDetailDto) respNull.getBody()).code()).isEqualTo("INVALID_IDEMPOTENCY_KEY");

        // Cabecera no UUID
        ResponseEntity<?> respInvalid = controller.apply("no-es-uuid", request, httpRequest);
        assertThat(respInvalid.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(((ProblemDetailDto) respInvalid.getBody()).code()).isEqualTo("INVALID_IDEMPOTENCY_KEY");
    }

    @Test
    @DisplayName("Apply: 400 VALIDATION_FAILED si falta draftId o previewFingerprintHex")
    void applyFailsWhenDraftIdOrFingerprintMissing() {
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/planning/assisted-assignment/apply");

        ApplyAssistedAssignmentRequest reqWithoutDraft = new ApplyAssistedAssignmentRequest(
                null, null, null, 1L, "aabbcc112233"
        );
        ResponseEntity<?> resp1 = controller.apply(idempotencyKey.toString(), reqWithoutDraft, httpRequest);
        assertThat(resp1.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(((ProblemDetailDto) resp1.getBody()).detail()).contains("draftId");

        ApplyAssistedAssignmentRequest reqWithoutFingerprint = new ApplyAssistedAssignmentRequest(
                draftId, null, null, 1L, ""
        );
        ResponseEntity<?> resp2 = controller.apply(idempotencyKey.toString(), reqWithoutFingerprint, httpRequest);
        assertThat(resp2.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(((ProblemDetailDto) resp2.getBody()).detail()).contains("previewFingerprintHex");
    }

    @Test
    @DisplayName("Apply: 409 IDEMPOTENCY_KEY_REUSED si se reutiliza la clave con payload diferente")
    @SuppressWarnings("unchecked")
    void applyKeyReusedReturns409() {
        ApplyAssistedAssignmentRequest request = new ApplyAssistedAssignmentRequest(
                draftId, null, null, 1L, "aabbcc112233"
        );
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/planning/assisted-assignment/apply");

        when(idempotentExecutor.execute(any(), any(Supplier.class)))
                .thenReturn(new BusinessIdempotencyResult.KeyReused<>());

        ResponseEntity<?> response = controller.apply(idempotencyKey.toString(), request, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ProblemDetailDto problem = (ProblemDetailDto) response.getBody();
        assertThat(problem.code()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    @DisplayName("Apply: 409 IDEMPOTENCY_KEY_EXPIRED si la clave expiró")
    @SuppressWarnings("unchecked")
    void applyKeyExpiredReturns409() {
        ApplyAssistedAssignmentRequest request = new ApplyAssistedAssignmentRequest(
                draftId, null, null, 1L, "aabbcc112233"
        );
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/planning/assisted-assignment/apply");

        when(idempotentExecutor.execute(any(), any(Supplier.class)))
                .thenReturn(new BusinessIdempotencyResult.Expired<>());

        ResponseEntity<?> response = controller.apply(idempotencyKey.toString(), request, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ProblemDetailDto problem = (ProblemDetailDto) response.getBody();
        assertThat(problem.code()).isEqualTo("IDEMPOTENCY_KEY_EXPIRED");
    }

    // =========================================================================
    // EXCEPTION HANDLERS TESTS
    // =========================================================================

    @Test
    @DisplayName("ExceptionHandler: ProposalFingerprintMismatchException retorna 409 PROPOSAL_FINGERPRINT_MISMATCH")
    void handleProposalFingerprintMismatch() {
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/planning/assisted-assignment/apply");
        ProposalFingerprintMismatchException ex = new ProposalFingerprintMismatchException("Huella obsoleta", "expected", "actual");

        ResponseEntity<ProblemDetailDto> response = controller.handleProposalFingerprintMismatch(httpRequest, ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody().code()).isEqualTo("PROPOSAL_FINGERPRINT_MISMATCH");
    }

    @Test
    @DisplayName("ExceptionHandler: AssistedAssignmentBlockedException retorna 409 ASSISTED_ASSIGNMENT_BLOCKED con errores bloqueantes")
    void handleAssistedAssignmentBlocked() {
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/planning/assisted-assignment/apply");
        ValidationBlockingError error = ValidationBlockingError.of(BlockingErrorCode.EMPLOYEE_UNAVAILABLE, "Indisponibilidad");
        AssistedAssignmentBlockedException ex = new AssistedAssignmentBlockedException("Propuesta bloqueada", List.of(error));

        ResponseEntity<ProblemDetailDto> response = controller.handleAssistedAssignmentBlocked(httpRequest, ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody().code()).isEqualTo("ASSISTED_ASSIGNMENT_BLOCKED");
        assertThat(response.getBody().errors()).isNotEmpty();
    }

    @Test
    @DisplayName("ExceptionHandler: DraftNotEditableException retorna 409 DRAFT_NOT_EDITABLE")
    void handleDraftNotEditable() {
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/planning/assisted-assignment/apply");
        DraftNotEditableException ex = new DraftNotEditableException("Borrador no editable");

        ResponseEntity<ProblemDetailDto> response = controller.handleDraftNotEditable(httpRequest, ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody().code()).isEqualTo("DRAFT_NOT_EDITABLE");
    }

    @Test
    @DisplayName("ExceptionHandler: DraftOutdatedException retorna 409 DRAFT_OUTDATED")
    void handleDraftOutdated() {
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/planning/assisted-assignment/apply");
        DraftOutdatedException ex = new DraftOutdatedException("Borrador desactualizado");

        ResponseEntity<ProblemDetailDto> response = controller.handleDraftOutdated(httpRequest, ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody().code()).isEqualTo("DRAFT_OUTDATED");
    }

    @Test
    @DisplayName("ExceptionHandler: DraftNotFoundException retorna 404 DRAFT_NOT_FOUND")
    void handleDraftNotFound() {
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/planning/assisted-assignment/preview");
        DraftNotFoundException ex = new DraftNotFoundException("Borrador no encontrado");

        ResponseEntity<ProblemDetailDto> response = controller.handleDraftNotFound(httpRequest, ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody().code()).isEqualTo("DRAFT_NOT_FOUND");
    }

    @Test
    @DisplayName("ExceptionHandler: SiteAccessDeniedException retorna 403 SITE_ACCESS_DENIED")
    void handleSiteAccessDenied() {
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/planning/assisted-assignment/preview");
        SiteAccessDeniedException ex = new SiteAccessDeniedException("Acceso no autorizado");

        ResponseEntity<ProblemDetailDto> response = controller.handleSiteAccessDenied(httpRequest, ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getBody().code()).isEqualTo("SITE_ACCESS_DENIED");
    }

    @Test
    @DisplayName("ExceptionHandler: TimezoneTransitionConflictException retorna 409 TIMEZONE_TRANSITION_CONFLICT")
    void handleTimezoneTransitionConflict() {
        MockHttpServletRequest httpRequest = new MockHttpServletRequest("POST", "/api/v1/planning/assisted-assignment/preview");
        TimezoneTransitionConflictException ex = new TimezoneTransitionConflictException("Conflicto DST");

        ResponseEntity<ProblemDetailDto> response = controller.handleTimezoneTransitionConflict(httpRequest, ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody().code()).isEqualTo("TIMEZONE_TRANSITION_CONFLICT");
    }
}
