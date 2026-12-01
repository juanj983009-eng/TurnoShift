package com.turnoshift.assisted.application;

import com.turnoshift.assisted.domain.AssistedAssignmentBlockedException;
import com.turnoshift.assisted.domain.AssistedAssignmentFingerprintCalculator;
import com.turnoshift.assisted.domain.AssistedAssignmentProposal;
import com.turnoshift.assisted.domain.AssistedAssignmentReport;
import com.turnoshift.assisted.domain.AssistedAssignmentSummary;
import com.turnoshift.assisted.domain.ProposalFingerprintMismatchException;
import com.turnoshift.assisted.infrastructure.web.dto.PreviewAssistedAssignmentResponse;
import com.turnoshift.organization.application.SiteSecurityService;
import com.turnoshift.organization.domain.Site;
import com.turnoshift.organization.domain.SiteAccessDeniedException;
import com.turnoshift.schedule.application.GetScheduleDraftUseCase;
import com.turnoshift.schedule.application.ScheduleDraftView;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.DraftStatus;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.domain.ports.DraftNotEditableException;
import com.turnoshift.schedule.domain.ports.DraftNotFoundException;
import com.turnoshift.schedule.domain.ports.DraftOutdatedException;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.ScheduleDraftRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.domain.validation.BlockingErrorCode;
import com.turnoshift.schedule.domain.validation.ScheduleValidationResult;
import com.turnoshift.schedule.domain.validation.ValidationBlockingError;
import com.turnoshift.schedule.infrastructure.web.dto.ScheduleDraftDetailResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: AssistedAssignment Use Cases (Preview & Apply - Bloque 7.3)")
class AssistedAssignmentUseCasesTest {

    @Mock
    private ScheduleDraftRepository draftRepository;
    @Mock
    private ScheduleRepository scheduleRepository;
    @Mock
    private GetScheduleDraftUseCase getScheduleDraftUseCase;
    @Mock
    private AssistedAssignmentSupportService supportService;
    @Mock
    private PlanningOperationalLockPort operationalLockPort;
    @Mock
    private SiteSecurityService siteSecurityService;

    private PreviewAssistedAssignmentUseCase previewUseCase;
    private ApplyAssistedAssignmentUseCase applyUseCase;

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID scheduleId = UUID.randomUUID();
    private final UUID draftId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final LocalDate weekStart = LocalDate.of(2026, 11, 23); // Lunes
    private final Instant now = Instant.parse("2026-11-20T10:00:00Z");
    private Site dummySite;

    @BeforeEach
    void setUp() {
        previewUseCase = new PreviewAssistedAssignmentUseCase(
                draftRepository,
                scheduleRepository,
                supportService,
                siteSecurityService
        );

        applyUseCase = new ApplyAssistedAssignmentUseCase(
                draftRepository,
                scheduleRepository,
                getScheduleDraftUseCase,
                supportService,
                operationalLockPort,
                siteSecurityService
        );

        dummySite = new Site(siteId, orgId, "SITE_1", "Sede Central", true, true, 0L, now, now);
    }

    private Schedule buildSchedule() {
        return new Schedule(scheduleId, orgId, siteId, weekStart, null, 0L, now, now);
    }

    private ScheduleDraft buildDraft(DraftStatus status, long lockVersion, List<DraftAssignment> assignments) {
        return new ScheduleDraft(
                draftId,
                orgId,
                scheduleId,
                null,
                status,
                status == DraftStatus.PUBLICADO ? UUID.randomUUID() : null,
                null,
                userId,
                lockVersion,
                now,
                now,
                assignments
        );
    }

    private DraftAssignment createSampleShift(UUID empId, UUID posId, Instant start, Instant end) {
        return new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, draftId, null, null,
                empId, posId, ShiftInterval.of(start, end), now, now, List.of(), "ASSISTED"
        );
    }

    private AssistedAssignmentProposal createProposal(
            List<DraftAssignment> proposed,
            List<ValidationBlockingError> blockingErrors
    ) {
        AssistedAssignmentSummary summary = AssistedAssignmentSummary.of(1, 1, 0, proposed.size());
        AssistedAssignmentReport report = new AssistedAssignmentReport(
                draftId, siteId, weekStart, now, summary, List.of()
        );
        byte[] dummyFingerprint = new byte[32];
        ScheduleValidationResult valResult = new ScheduleValidationResult(
                blockingErrors.isEmpty(),
                false,
                UUID.randomUUID(),
                blockingErrors,
                List.of(),
                List.of(),
                dummyFingerprint
        );

        return new AssistedAssignmentProposal(
                siteId,
                weekStart,
                0,
                proposed.size(),
                proposed,
                proposed,
                report,
                valResult
        );
    }

    // =========================================================================
    // PREVIEW USE CASE TESTS
    // =========================================================================

    @Test
    @DisplayName("Preview: Ejecución exitosa por draftId retorna respuesta completa y no escribe en BD")
    void previewSuccessByDraftId() {
        Schedule schedule = buildSchedule();
        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 1L, List.of());
        DraftAssignment proposedShift = createSampleShift(
                UUID.randomUUID(), UUID.randomUUID(),
                Instant.parse("2026-11-23T08:00:00Z"), Instant.parse("2026-11-23T16:00:00Z")
        );
        AssistedAssignmentProposal proposal = createProposal(List.of(proposedShift), List.of());

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(siteSecurityService.authorizeSitePlanningAccess(orgId, siteId, userId, "SUPERVISOR")).thenReturn(dummySite);
        when(siteSecurityService.getSupervisorAuthorizedSiteIds(orgId, userId)).thenReturn(Set.of(siteId));
        when(supportService.computeProposal(eq(orgId), eq(draft), eq(schedule), eq(Set.of(siteId)), eq(false)))
                .thenReturn(proposal);

        PreviewAssistedAssignmentResponse response = previewUseCase.execute(
                orgId, draftId, null, null, userId, "SUPERVISOR"
        );

        assertThat(response).isNotNull();
        assertThat(response.draftId()).isEqualTo(draftId);
        assertThat(response.siteId()).isEqualTo(siteId);
        assertThat(response.draftLockVersion()).isEqualTo(1L);
        assertThat(response.previewFingerprintHex()).hasSize(64);
        assertThat(response.proposedAssignments()).hasSize(1);
        assertThat(response.report()).isNotNull();
        assertThat(response.canApply()).isTrue();
        assertThat(response.blockingErrors()).isEmpty();

        // Verificación de solo lectura: nunca debe escribir
        verify(draftRepository, never()).insertAssistedAssignments(any(), any(), any(), anyLong());
    }

    @Test
    @DisplayName("Preview: Ejecución exitosa por (siteId, weekStart) resuelve horario y borrador")
    void previewSuccessBySiteAndWeek() {
        Schedule schedule = buildSchedule();
        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 1L, List.of());
        AssistedAssignmentProposal proposal = createProposal(List.of(), List.of());

        when(scheduleRepository.findBySiteAndWeek(orgId, siteId, weekStart)).thenReturn(Optional.of(schedule));
        when(draftRepository.findOpenDraftBySchedule(orgId, scheduleId)).thenReturn(Optional.of(draft));
        when(siteSecurityService.authorizeSitePlanningAccess(orgId, siteId, userId, "ADMINISTRADOR")).thenReturn(dummySite);
        when(supportService.computeProposal(eq(orgId), eq(draft), eq(schedule), eq(Set.of()), eq(true)))
                .thenReturn(proposal);

        PreviewAssistedAssignmentResponse response = previewUseCase.execute(
                orgId, null, siteId, weekStart, userId, "ADMINISTRADOR"
        );

        assertThat(response).isNotNull();
        assertThat(response.draftId()).isEqualTo(draftId);
        assertThat(response.draftLockVersion()).isEqualTo(1L);
        verify(draftRepository, never()).insertAssistedAssignments(any(), any(), any(), anyLong());
    }

    @Test
    @DisplayName("Preview: Falla con IllegalArgumentException si no se pasa draftId ni (siteId, weekStart)")
    void previewFailsWhenNoIdentifiersProvided() {
        assertThatThrownBy(() -> previewUseCase.execute(orgId, null, null, null, userId, "ADMINISTRADOR"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Debe indicarse draftId o el par (siteId, weekStart)");
    }

    @Test
    @DisplayName("Preview: Falla con SiteAccessDeniedException si el supervisor no tiene acceso a la sede")
    void previewFailsWhenSupervisorAccessDenied() {
        Schedule schedule = buildSchedule();
        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 1L, List.of());

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(siteSecurityService.authorizeSitePlanningAccess(orgId, siteId, userId, "SUPERVISOR"))
                .thenThrow(new SiteAccessDeniedException("Acceso denegado a sede"));

        assertThatThrownBy(() -> previewUseCase.execute(orgId, draftId, null, null, userId, "SUPERVISOR"))
                .isInstanceOf(SiteAccessDeniedException.class);
    }

    @Test
    @DisplayName("Preview: Falla con DraftNotFoundException si el borrador no existe")
    void previewFailsWhenDraftNotFound() {
        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> previewUseCase.execute(orgId, draftId, null, null, userId, "ADMINISTRADOR"))
                .isInstanceOf(DraftNotFoundException.class);
    }

    // =========================================================================
    // APPLY USE CASE TESTS
    // =========================================================================

    @Test
    @DisplayName("Apply: Éxito con propuestas — adquiere candado, valida versión y huella, inserta y retorna borrador")
    void applySuccessWithProposedShifts() {
        Schedule schedule = buildSchedule();
        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 1L, List.of());
        DraftAssignment proposedShift = createSampleShift(
                UUID.randomUUID(), UUID.randomUUID(),
                Instant.parse("2026-11-23T08:00:00Z"), Instant.parse("2026-11-23T16:00:00Z")
        );
        AssistedAssignmentProposal proposal = createProposal(List.of(proposedShift), List.of());

        String canonicalFingerprint = AssistedAssignmentFingerprintCalculator.calculateHex(
                orgId, siteId, weekStart, 1L, proposal.proposedAssignments(), proposal.preservedExistingCount(), proposal.newlyAssignedCount()
        );

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(siteSecurityService.authorizeSitePlanningAccess(orgId, siteId, userId, "SUPERVISOR")).thenReturn(dummySite);
        when(siteSecurityService.getSupervisorAuthorizedSiteIds(orgId, userId)).thenReturn(Set.of(siteId));
        when(supportService.computeProposal(eq(orgId), eq(draft), eq(schedule), eq(Set.of(siteId)), eq(false)))
                .thenReturn(proposal);

        ScheduleDraftView updatedView = new ScheduleDraftView(
                draftId, orgId, scheduleId, null, DraftStatus.BORRADOR, null, null, userId, 2L, now, now, List.of(proposedShift), false
        );
        when(getScheduleDraftUseCase.execute(orgId, draftId)).thenReturn(updatedView);

        ScheduleDraftDetailResponse response = applyUseCase.execute(
                orgId, draftId, null, null, 1L, canonicalFingerprint, userId, "SUPERVISOR"
        );

        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(draftId);
        assertThat(response.lockVersion()).isEqualTo(2L);

        // Verifica que se adquirió el candado de planificación
        verify(operationalLockPort).acquirePlanningLock(orgId);

        // Verifica que se insertaron las propuestas con control de versión
        verify(draftRepository).insertAssistedAssignments(orgId, draftId, proposal.proposedAssignments(), 1L);
    }

    @Test
    @DisplayName("Apply: Éxito con propuesta vacía — conserva la versión sin insertar y retorna el borrador actual")
    void applySuccessWhenProposalIsEmptyPreservesVersionWithoutInserting() {
        Schedule schedule = buildSchedule();
        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 2L, List.of());
        AssistedAssignmentProposal emptyProposal = createProposal(List.of(), List.of());

        String emptyFingerprint = AssistedAssignmentFingerprintCalculator.calculateHex(
                orgId, siteId, weekStart, 2L, emptyProposal.proposedAssignments(), emptyProposal.preservedExistingCount(), emptyProposal.newlyAssignedCount()
        );

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(siteSecurityService.authorizeSitePlanningAccess(orgId, siteId, userId, "ADMINISTRADOR")).thenReturn(dummySite);
        when(supportService.computeProposal(eq(orgId), eq(draft), eq(schedule), eq(Set.of()), eq(true)))
                .thenReturn(emptyProposal);

        ScheduleDraftView currentView = new ScheduleDraftView(
                draftId, orgId, scheduleId, null, DraftStatus.BORRADOR, null, null, userId, 2L, now, now, List.of(), false
        );
        when(getScheduleDraftUseCase.execute(orgId, draftId)).thenReturn(currentView);

        ScheduleDraftDetailResponse response = applyUseCase.execute(
                orgId, draftId, null, null, 2L, emptyFingerprint, userId, "ADMINISTRADOR"
        );

        assertThat(response).isNotNull();
        assertThat(response.lockVersion()).isEqualTo(2L);

        // Candado adquirido
        verify(operationalLockPort).acquirePlanningLock(orgId);

        // No se debe llamar a insertAssistedAssignments si proposedAssignments está vacío
        verify(draftRepository, never()).insertAssistedAssignments(any(), any(), any(), anyLong());
    }

    @Test
    @DisplayName("Apply: Falla con 409 DraftOutdatedException si lockVersion no coincide")
    void applyFailsWhenVersionOutdated() {
        Schedule schedule = buildSchedule();
        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 3L, List.of()); // Versión real 3

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(siteSecurityService.authorizeSitePlanningAccess(orgId, siteId, userId, "SUPERVISOR")).thenReturn(dummySite);

        // Solicitud envía expectedDraftLockVersion = 2L (desactualizado)
        assertThatThrownBy(() -> applyUseCase.execute(
                orgId, draftId, null, null, 2L, "any-fingerprint", userId, "SUPERVISOR"
        )).isInstanceOf(DraftOutdatedException.class)
          .hasMessageContaining("versión esperada: 2, versión actual: 3");

        verify(draftRepository, never()).insertAssistedAssignments(any(), any(), any(), anyLong());
    }

    @Test
    @DisplayName("Apply: Falla con 409 ProposalFingerprintMismatchException si la huella cambió")
    void applyFailsWhenFingerprintMismatches() {
        Schedule schedule = buildSchedule();
        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 1L, List.of());
        DraftAssignment proposedShift = createSampleShift(
                UUID.randomUUID(), UUID.randomUUID(),
                Instant.parse("2026-11-23T08:00:00Z"), Instant.parse("2026-11-23T16:00:00Z")
        );
        AssistedAssignmentProposal proposal = createProposal(List.of(proposedShift), List.of());

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(siteSecurityService.authorizeSitePlanningAccess(orgId, siteId, userId, "SUPERVISOR")).thenReturn(dummySite);
        when(siteSecurityService.getSupervisorAuthorizedSiteIds(orgId, userId)).thenReturn(Set.of(siteId));
        when(supportService.computeProposal(any(), any(), any(), any(), anyBoolean())).thenReturn(proposal);

        String staleFingerprint = "0000000000000000000000000000000000000000000000000000000000000000";

        assertThatThrownBy(() -> applyUseCase.execute(
                orgId, draftId, null, null, 1L, staleFingerprint, userId, "SUPERVISOR"
        )).isInstanceOf(ProposalFingerprintMismatchException.class)
          .hasMessageContaining("ha cambiado o quedó obsoleta");

        verify(draftRepository, never()).insertAssistedAssignments(any(), any(), any(), anyLong());
    }

    @Test
    @DisplayName("Apply: Falla con 409 DraftNotEditableException si el borrador no está en estado BORRADOR")
    void applyFailsWhenDraftNotEditable() {
        Schedule schedule = buildSchedule();
        ScheduleDraft draft = buildDraft(DraftStatus.PUBLICADO, 1L, List.of()); // Ya publicado

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(siteSecurityService.authorizeSitePlanningAccess(orgId, siteId, userId, "SUPERVISOR")).thenReturn(dummySite);

        assertThatThrownBy(() -> applyUseCase.execute(
                orgId, draftId, null, null, 1L, "any-fingerprint", userId, "SUPERVISOR"
        )).isInstanceOf(DraftNotEditableException.class)
          .hasMessageContaining("Solo se pueden aplicar propuestas asistidas a borradores en estado BORRADOR");

        verify(draftRepository, never()).insertAssistedAssignments(any(), any(), any(), anyLong());
    }

    @Test
    @DisplayName("Apply: Falla con 409 AssistedAssignmentBlockedException si la propuesta tiene errores bloqueantes")
    void applyFailsWhenProposalHasBlockingValidationErrors() {
        Schedule schedule = buildSchedule();
        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 1L, List.of());
        DraftAssignment proposedShift = createSampleShift(
                UUID.randomUUID(), UUID.randomUUID(),
                Instant.parse("2026-11-23T08:00:00Z"), Instant.parse("2026-11-23T16:00:00Z")
        );
        ValidationBlockingError blockingErr = ValidationBlockingError.of(
                BlockingErrorCode.EMPLOYEE_UNAVAILABLE, "Colaborador no disponible por indisponibilidad médica"
        );
        AssistedAssignmentProposal blockedProposal = createProposal(List.of(proposedShift), List.of(blockingErr));

        String fingerprint = AssistedAssignmentFingerprintCalculator.calculateHex(
                orgId, siteId, weekStart, 1L, blockedProposal.proposedAssignments(), blockedProposal.preservedExistingCount(), blockedProposal.newlyAssignedCount()
        );

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(siteSecurityService.authorizeSitePlanningAccess(orgId, siteId, userId, "ADMINISTRADOR")).thenReturn(dummySite);
        when(supportService.computeProposal(any(), any(), any(), any(), anyBoolean())).thenReturn(blockedProposal);

        assertThatThrownBy(() -> applyUseCase.execute(
                orgId, draftId, null, null, 1L, fingerprint, userId, "ADMINISTRADOR"
        )).isInstanceOf(AssistedAssignmentBlockedException.class)
          .hasMessageContaining("bloqueada por errores operativos de validación");

        verify(draftRepository, never()).insertAssistedAssignments(any(), any(), any(), anyLong());
    }

    @Test
    @DisplayName("Apply: Falla con 403 SiteAccessDeniedException si el usuario no tiene permiso en la sede")
    void applyFailsWhenSiteAccessDenied() {
        Schedule schedule = buildSchedule();
        ScheduleDraft draft = buildDraft(DraftStatus.BORRADOR, 1L, List.of());

        when(draftRepository.findById(orgId, draftId)).thenReturn(Optional.of(draft));
        when(scheduleRepository.findById(orgId, scheduleId)).thenReturn(Optional.of(schedule));
        when(siteSecurityService.authorizeSitePlanningAccess(orgId, siteId, userId, "SUPERVISOR"))
                .thenThrow(new SiteAccessDeniedException("Acceso no autorizado a sede"));

        assertThatThrownBy(() -> applyUseCase.execute(
                orgId, draftId, null, null, 1L, "any-fingerprint", userId, "SUPERVISOR"
        )).isInstanceOf(SiteAccessDeniedException.class);

        verify(draftRepository, never()).insertAssistedAssignments(any(), any(), any(), anyLong());
    }
}
