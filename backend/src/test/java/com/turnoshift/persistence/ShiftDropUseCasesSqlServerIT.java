package com.turnoshift.persistence;

import com.turnoshift.organization.application.SiteSecurityService;
import com.turnoshift.organization.domain.SiteAccessDeniedException;
import com.turnoshift.organization.domain.SiteManagementRepository;
import com.turnoshift.organization.infrastructure.JdbcOrganizationConfigurationRepository;
import com.turnoshift.organization.infrastructure.JdbcSiteManagementRepository;
import com.turnoshift.schedule.domain.PlannedBreak;
import com.turnoshift.schedule.domain.PublicationOrigin;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ports.PublicationBlockedByErrorsException;
import com.turnoshift.schedule.domain.ports.ValidationFingerprintMismatchException;
import com.turnoshift.schedule.infrastructure.persistence.JdbcPlanningContextSnapshotAdapter;
import com.turnoshift.schedule.infrastructure.persistence.JdbcPlanningOperationalLockAdapter;
import com.turnoshift.schedule.infrastructure.persistence.JdbcSchedulePublicationRepository;
import com.turnoshift.schedule.infrastructure.persistence.JdbcScheduleRepository;
import com.turnoshift.security.idempotency.BusinessIdempotencyResult;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
import com.turnoshift.security.idempotency.JdbcBusinessIdempotencyRepository;
import com.turnoshift.shiftdrop.application.ApplyToShiftDropUseCase;
import com.turnoshift.shiftdrop.application.ApproveShiftDropClaimCommand;
import com.turnoshift.shiftdrop.application.ApproveShiftDropClaimUseCase;
import com.turnoshift.shiftdrop.application.CreateShiftDropRequestUseCase;
import com.turnoshift.shiftdrop.application.ExpireShiftDropRequestsUseCase;
import com.turnoshift.shiftdrop.application.GetSupervisorShiftDropsUseCase;
import com.turnoshift.shiftdrop.application.PreviewShiftDropApprovalUseCase;
import com.turnoshift.shiftdrop.application.RejectShiftDropClaimUseCase;
import com.turnoshift.shiftdrop.application.RejectShiftDropRequestUseCase;
import com.turnoshift.shiftdrop.application.ShiftDropApprovalPreviewResult;
import com.turnoshift.shiftdrop.application.ShiftDropApprovalResult;
import com.turnoshift.shiftdrop.application.WithdrawShiftDropRequestUseCase;
import com.turnoshift.shiftdrop.domain.ShiftDropClaim;
import com.turnoshift.shiftdrop.domain.ShiftDropClaimStatus;
import com.turnoshift.shiftdrop.domain.ShiftDropConflictException;
import com.turnoshift.shiftdrop.domain.ShiftDropEvent;
import com.turnoshift.shiftdrop.domain.ShiftDropIneligibleException;
import com.turnoshift.shiftdrop.domain.ShiftDropNotFoundException;
import com.turnoshift.shiftdrop.domain.ShiftDropRequest;
import com.turnoshift.shiftdrop.domain.ShiftDropReservationConflictException;
import com.turnoshift.shiftdrop.domain.ShiftDropStatus;
import com.turnoshift.shiftdrop.infrastructure.idempotency.ShiftDropIdempotentCommand;
import com.turnoshift.shiftdrop.infrastructure.persistence.JdbcShiftDropClaimRepository;
import com.turnoshift.shiftdrop.infrastructure.persistence.JdbcShiftDropRequestRepository;
import com.turnoshift.shiftdrop.infrastructure.web.dto.ShiftDropResponse;
import com.turnoshift.swap.application.CreateSwapRequestUseCase;
import com.turnoshift.swap.domain.SwapAssignmentReservedException;
import com.turnoshift.swap.domain.SwapRequest;
import com.turnoshift.swap.infrastructure.persistence.JdbcSwapRequestRepository;
import com.turnoshift.team.infrastructure.JdbcEmployeeRepository;
import com.turnoshift.team.infrastructure.persistence.JdbcEmployeeUserAccountRepository;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pruebas de integración focalizadas en SQL Server real (turnoshift_test_b5) para los casos de uso
 * del Bloque 5 — Entrega 5.3: Cesión Unilateral de Turnos y Bolsa de Cobertura.
 *
 * <p>Cubre:
 * <ul>
 *   <li>Exclusividad estricta en ambos sentidos entre solicitudes de cesión e intercambio (RN-037).</li>
 *   <li>Re-validación en caliente bajo candado de planificación y rechazo ante pérdida de elegibilidad entre previsualización y aprobación.</li>
 *   <li>Prevención de carreras y aprobaciones concurrentes con control de concurrencia optimista.</li>
 *   <li>Conservación íntegra de pausas planificadas e inmutabilidad de la publicación anterior con origen CESION.</li>
 *   <li>Ciclos de vida completos de retiro voluntario por titular, rechazo por supervisor y vencimiento automático.</li>
 * </ul>
 */
@DisplayName("IT Real SQL Server: Bloque 5 (5.3) — Casos de Uso de Cesión Unilateral y Bolsa de Cobertura")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ShiftDropUseCasesSqlServerIT {

    private static final String TEST_DB_NAME = "turnoshift_test_b5";

    private static JdbcTemplate jdbc;
    private static NamedParameterJdbcTemplate namedJdbc;
    private static PlatformTransactionManager txManager;
    private static TransactionTemplate txTemplate;

    private static Clock fixedClock;
    private static JdbcPlanningOperationalLockAdapter lockPort;
    private static JdbcShiftDropRequestRepository dropRepo;
    private static JdbcShiftDropClaimRepository claimRepo;
    private static JdbcSwapRequestRepository swapRepo;
    private static JdbcScheduleRepository scheduleRepo;
    private static JdbcSchedulePublicationRepository publicationRepo;
    private static JdbcOrganizationConfigurationRepository orgConfigRepo;
    private static JdbcEmployeeRepository employeeRepo;
    private static JdbcEmployeeUserAccountRepository userAccountRepo;
    private static JdbcPlanningContextSnapshotAdapter snapshotPort;
    private static JdbcSiteManagementRepository siteMgmtRepo;
    private static SiteSecurityService siteSecurityService;
    private static GetSupervisorShiftDropsUseCase supervisorDropsUseCase;
    private static JdbcBusinessIdempotencyRepository idempotencyRepo;
    private static BusinessIdempotentOperationExecutor idempotentExecutor;
    private static final ObjectMapper OBJECT_MAPPER = JsonMapper.builder().build();

    private static CreateShiftDropRequestUseCase createDropUseCase;
    private static ApplyToShiftDropUseCase applyDropUseCase;
    private static PreviewShiftDropApprovalUseCase previewDropUseCase;
    private static ApproveShiftDropClaimUseCase approveDropUseCase;
    private static WithdrawShiftDropRequestUseCase withdrawDropUseCase;
    private static RejectShiftDropRequestUseCase rejectDropUseCase;
    private static RejectShiftDropClaimUseCase rejectClaimUseCase;
    private static ExpireShiftDropRequestsUseCase expireDropUseCase;
    private static CreateSwapRequestUseCase createSwapUseCase;

    @BeforeAll
    static void initDatabase() throws Exception {
        String dbUser = System.getenv().getOrDefault("TURNOSHIFT_DB_USER", "sa");
        String dbPass = System.getenv("TURNOSHIFT_DB_PASSWORD");
        if (dbPass == null || dbPass.isBlank()) {
            Path envPath = Path.of("../infra/.env.dev");
            if (!Files.exists(envPath)) {
                envPath = Path.of("infra/.env.dev");
            }
            if (Files.exists(envPath)) {
                String content = Files.readString(envPath);
                Matcher m = Pattern.compile("MSSQL_SA_PASSWORD=(.+)").matcher(content);
                if (m.find()) {
                    dbPass = m.group(1).trim();
                }
            }
        }
        if (dbPass == null || dbPass.isBlank()) {
            throw new IllegalStateException("No se encontró la credencial de conexión a SQL Server.");
        }

        String masterUrl = "jdbc:sqlserver://127.0.0.1:11433;databaseName=master;encrypt=false";
        try (Connection conn = DriverManager.getConnection(masterUrl, dbUser, dbPass);
             Statement stmt = conn.createStatement()) {
            stmt.execute("IF DB_ID('" + TEST_DB_NAME + "') IS NULL CREATE DATABASE " + TEST_DB_NAME + ";");
        }

        String dbUrl = "jdbc:sqlserver://127.0.0.1:11433;databaseName=" + TEST_DB_NAME + ";encrypt=false";
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
        dataSource.setUrl(dbUrl);
        dataSource.setUsername(dbUser);
        dataSource.setPassword(dbPass);

        jdbc = new JdbcTemplate(dataSource);
        namedJdbc = new NamedParameterJdbcTemplate(jdbc);
        txManager = new DataSourceTransactionManager(dataSource);
        txTemplate = new TransactionTemplate(txManager);

        Instant fixedNow = Instant.parse("2026-11-20T10:00:00Z");
        fixedClock = Clock.fixed(fixedNow, ZoneOffset.UTC);

        lockPort = new JdbcPlanningOperationalLockAdapter(jdbc);
        dropRepo = new JdbcShiftDropRequestRepository(jdbc);
        claimRepo = new JdbcShiftDropClaimRepository(jdbc);
        swapRepo = new JdbcSwapRequestRepository(jdbc);
        scheduleRepo = new JdbcScheduleRepository(jdbc);
        publicationRepo = new JdbcSchedulePublicationRepository(jdbc);
        orgConfigRepo = new JdbcOrganizationConfigurationRepository(jdbc);
        employeeRepo = new JdbcEmployeeRepository(jdbc);
        userAccountRepo = new JdbcEmployeeUserAccountRepository(jdbc);
        snapshotPort = new JdbcPlanningContextSnapshotAdapter(namedJdbc);
        siteMgmtRepo = new JdbcSiteManagementRepository(jdbc);
        siteSecurityService = new SiteSecurityService(siteMgmtRepo, jdbc);
        supervisorDropsUseCase = new GetSupervisorShiftDropsUseCase(dropRepo);
        idempotencyRepo = new JdbcBusinessIdempotencyRepository(jdbc);
        idempotentExecutor = new BusinessIdempotentOperationExecutor(idempotencyRepo, fixedClock);

        createDropUseCase = new CreateShiftDropRequestUseCase(dropRepo, swapRepo, lockPort, fixedClock);
        applyDropUseCase = new ApplyToShiftDropUseCase(dropRepo, claimRepo, employeeRepo, snapshotPort, orgConfigRepo, lockPort, fixedClock, publicationRepo);
        previewDropUseCase = new PreviewShiftDropApprovalUseCase(dropRepo, claimRepo, scheduleRepo, publicationRepo, snapshotPort, orgConfigRepo, fixedClock);
        approveDropUseCase = new ApproveShiftDropClaimUseCase(dropRepo, claimRepo, scheduleRepo, publicationRepo, snapshotPort, orgConfigRepo, lockPort, fixedClock);
        withdrawDropUseCase = new WithdrawShiftDropRequestUseCase(dropRepo, claimRepo, lockPort, fixedClock);
        rejectDropUseCase = new RejectShiftDropRequestUseCase(dropRepo, claimRepo, lockPort, fixedClock);
        rejectClaimUseCase = new RejectShiftDropClaimUseCase(claimRepo, fixedClock);
        expireDropUseCase = new ExpireShiftDropRequestsUseCase(dropRepo, claimRepo, lockPort, fixedClock);
        createSwapUseCase = new CreateSwapRequestUseCase(
                swapRepo, publicationRepo, scheduleRepo, orgConfigRepo, userAccountRepo,
                lockPort, fixedClock, null, snapshotPort, dropRepo
        );
    }

    private <T> T inTransaction(java.util.function.Supplier<T> action) {
        return txTemplate.execute(status -> action.get());
    }

    private void inTransaction(Runnable action) {
        txTemplate.executeWithoutResult(status -> action.run());
    }

    private static class FixtureContext {
        UUID orgId;
        UUID siteAId;
        UUID siteBId;
        UUID posId;
        UUID titularEmpId;
        UUID candidate1EmpId;
        UUID candidate2EmpId;
        UUID supervisorEmpId;
        UUID titularUserId;
        UUID candidate1UserId;
        UUID candidate2UserId;
        UUID supervisorUserId;
        UUID policyVersionId;
        UUID scheduleId;
        UUID publicationId;
        UUID assignment1Id;
        UUID revision1Id;
        UUID assignment2Id;
        UUID revision2Id;
        UUID assignment3Id;
        UUID revision3Id;
    }

    private FixtureContext setUpFixture() {
        FixtureContext ctx = new FixtureContext();
        ctx.orgId = UUID.randomUUID();
        ctx.siteAId = UUID.randomUUID();
        ctx.siteBId = UUID.randomUUID();
        ctx.posId = UUID.randomUUID();
        ctx.titularEmpId = UUID.randomUUID();
        ctx.candidate1EmpId = UUID.randomUUID();
        ctx.candidate2EmpId = UUID.randomUUID();
        ctx.supervisorEmpId = UUID.randomUUID();
        ctx.titularUserId = UUID.randomUUID();
        ctx.candidate1UserId = UUID.randomUUID();
        ctx.candidate2UserId = UUID.randomUUID();
        ctx.supervisorUserId = UUID.randomUUID();
        ctx.policyVersionId = UUID.randomUUID();
        ctx.scheduleId = UUID.randomUUID();
        ctx.publicationId = UUID.randomUUID();
        ctx.assignment1Id = UUID.randomUUID();
        ctx.revision1Id = UUID.randomUUID();
        ctx.assignment2Id = UUID.randomUUID();
        ctx.revision2Id = UUID.randomUUID();
        ctx.assignment3Id = UUID.randomUUID();
        ctx.revision3Id = UUID.randomUUID();

        // 1. Organismo
        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org B5 UseCases Test', 'ACTIVA', 'America/Bogota', 50, 10);
                """, ctx.orgId, "ORG-" + ctx.orgId.toString().substring(0, 8).toUpperCase());

        // 2. Sedes A y B
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active, is_primary)
                VALUES (?, ?, 'SITE-A', 'Sede Centro', 1, 1);
                """, ctx.siteAId, ctx.orgId);

        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active, is_primary)
                VALUES (?, ?, 'SITE-B', 'Sede Norte', 1, 0);
                """, ctx.siteBId, ctx.orgId);

        // 3. Puesto
        jdbc.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, 'CAJERO', 'Cajero Polivalente', 1);
                """, ctx.posId, ctx.orgId);

        // 4. Empleados
        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Ana Titular', ?, ?, 1);
                """, ctx.titularEmpId, ctx.orgId, "EMP-TIT-" + ctx.orgId.toString().substring(0, 6).toUpperCase(), ctx.posId, ctx.siteAId);

        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Carlos Candidato', ?, ?, 1);
                """, ctx.candidate1EmpId, ctx.orgId, "EMP-C1-" + ctx.orgId.toString().substring(0, 6).toUpperCase(), ctx.posId, ctx.siteAId);

        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Diana Candidata', ?, ?, 1);
                """, ctx.candidate2EmpId, ctx.orgId, "EMP-C2-" + ctx.orgId.toString().substring(0, 6).toUpperCase(), ctx.posId, ctx.siteAId);

        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Sofia Supervisora', ?, ?, 1);
                """, ctx.supervisorEmpId, ctx.orgId, "EMP-SUP-" + ctx.orgId.toString().substring(0, 6).toUpperCase(), ctx.posId, ctx.siteAId);

        // 5. Usuarios vinculados
        insertUser(ctx.orgId, ctx.titularUserId, "titular." + ctx.orgId.toString().substring(0, 6) + "@test.com", "Ana Titular", "COLABORADOR", ctx.titularEmpId);
        insertUser(ctx.orgId, ctx.candidate1UserId, "cand1." + ctx.orgId.toString().substring(0, 6) + "@test.com", "Carlos Candidato", "COLABORADOR", ctx.candidate1EmpId);
        insertUser(ctx.orgId, ctx.candidate2UserId, "cand2." + ctx.orgId.toString().substring(0, 6) + "@test.com", "Diana Candidata", "COLABORADOR", ctx.candidate2EmpId);
        insertUser(ctx.orgId, ctx.supervisorUserId, "sup." + ctx.orgId.toString().substring(0, 6) + "@test.com", "Sofia Supervisora", "SUPERVISOR", ctx.supervisorEmpId);

        // 6. Política activa
        jdbc.update("""
                INSERT INTO planning_policy_versions (
                    id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes,
                    created_by_user_id, change_reason
                ) VALUES (
                    ?, ?, 1, 660, 2400, ?, 'Politica inicial b5'
                );
                """, ctx.policyVersionId, ctx.orgId, ctx.supervisorUserId);

        jdbc.update("UPDATE organizations SET current_policy_version_id = ? WHERE id = ?;", ctx.policyVersionId, ctx.orgId);

        // 7. Horario semanal (Semana del 23 de Noviembre de 2026)
        LocalDate weekStart = LocalDate.of(2026, 11, 23);
        jdbc.update("""
                INSERT INTO schedules (id, organization_id, site_id, week_start, lock_version)
                VALUES (?, ?, ?, ?, 0);
                """, ctx.scheduleId, ctx.orgId, ctx.siteAId, java.sql.Date.valueOf(weekStart));

        // 8. Borrador, ChangeSet y Publicación inicial
        UUID draftId = UUID.randomUUID();
        UUID changeSetId = UUID.randomUUID();

        jdbc.update("""
                INSERT INTO schedule_drafts (id, organization_id, schedule_id, created_by_user_id)
                VALUES (?, ?, ?, ?);
                """, draftId, ctx.orgId, ctx.scheduleId, ctx.supervisorUserId);

        jdbc.update("""
                INSERT INTO planning_change_sets (
                    id, organization_id, schedule_id, change_type, actor_user_id, policy_version_id,
                    source_draft_id, empty_schedule_confirmed, validation_fingerprint, validation_schema_version, correlation_id
                ) VALUES (
                    ?, ?, ?, 'PUBLICACION_BORRADOR', ?, ?, ?, 0, ?, 1, ?
                );
                """, changeSetId, ctx.orgId, ctx.scheduleId, ctx.supervisorUserId, ctx.policyVersionId, draftId, new byte[32], UUID.randomUUID());

        jdbc.update("""
                INSERT INTO schedule_publications (
                    id, organization_id, schedule_id, publication_number, previous_publication_id,
                    policy_version_id, timezone_id_snapshot, origin, change_set_id
                ) VALUES (
                    ?, ?, ?, 1, NULL, ?, 'America/Bogota', 'INICIAL', ?
                );
                """, ctx.publicationId, ctx.orgId, ctx.scheduleId, ctx.policyVersionId, changeSetId);

        jdbc.update("UPDATE schedules SET current_publication_id = ? WHERE id = ?;", ctx.publicationId, ctx.scheduleId);

        // 9. Asignaciones y Revisiones iniciales:
        // Asignación 1 (Titular): Lunes 23 Nov 08:00 - 16:00
        OffsetDateTime a1Start = OffsetDateTime.of(2026, 11, 23, 8, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime a1End = OffsetDateTime.of(2026, 11, 23, 16, 0, 0, 0, ZoneOffset.UTC);
        insertAssignment(ctx.orgId, ctx.scheduleId, ctx.publicationId, ctx.assignment1Id, ctx.revision1Id,
                ctx.titularEmpId, ctx.posId, a1Start, a1End, "Ana Titular", ctx.supervisorUserId);

        // Pausa planificada para Asignación 1: 12:00 a 12:30 (30 min)
        OffsetDateTime b1Start = OffsetDateTime.of(2026, 11, 23, 12, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime b1End = OffsetDateTime.of(2026, 11, 23, 12, 30, 0, 0, ZoneOffset.UTC);
        jdbc.update("""
                INSERT INTO assignment_revision_breaks (
                    id, organization_id, assignment_revision_id, break_type, break_start, break_end, is_computable, reduces_coverage
                ) VALUES (
                    NEWID(), ?, ?, 'DESCANSO_PRINCIPAL', ?, ?, 1, 1
                );
                """, ctx.orgId, ctx.revision1Id, b1Start, b1End);

        // Asignación 2 (Candidato 1): Martes 24 Nov 08:00 - 16:00
        OffsetDateTime a2Start = OffsetDateTime.of(2026, 11, 24, 8, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime a2End = OffsetDateTime.of(2026, 11, 24, 16, 0, 0, 0, ZoneOffset.UTC);
        insertAssignment(ctx.orgId, ctx.scheduleId, ctx.publicationId, ctx.assignment2Id, ctx.revision2Id,
                ctx.candidate1EmpId, ctx.posId, a2Start, a2End, "Carlos Candidato", ctx.supervisorUserId);

        // Asignación 3 (Candidato 2): Miércoles 25 Nov 08:00 - 16:00
        OffsetDateTime a3Start = OffsetDateTime.of(2026, 11, 25, 8, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime a3End = OffsetDateTime.of(2026, 11, 25, 16, 0, 0, 0, ZoneOffset.UTC);
        insertAssignment(ctx.orgId, ctx.scheduleId, ctx.publicationId, ctx.assignment3Id, ctx.revision3Id,
                ctx.candidate2EmpId, ctx.posId, a3Start, a3End, "Diana Candidata", ctx.supervisorUserId);

        return ctx;
    }

    private void insertUser(UUID orgId, UUID userId, String email, String name, String role, UUID empId) {
        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, password_hash, role_code, is_active, employee_id)
                VALUES (?, ?, ?, ?, ?, 'hash_test', ?, 1, ?);
                """, userId, orgId, email, email.toLowerCase(), name, role, empId);
    }

    private void insertAssignment(UUID orgId, UUID schedId, UUID pubId, UUID assignId, UUID revId,
                                  UUID empId, UUID posId, OffsetDateTime starts, OffsetDateTime ends,
                                  String empName, UUID creatorUserId) {
        jdbc.update("""
                INSERT INTO assignments (id, organization_id, schedule_id)
                VALUES (?, ?, ?);
                """, assignId, orgId, schedId);

        jdbc.update("""
                INSERT INTO assignment_revisions (
                    id, organization_id, schedule_id, assignment_id, revision_number, employee_id,
                    position_id, starts_at, ends_at, employee_name_snapshot, position_name_snapshot,
                    created_by_user_id
                ) VALUES (
                    ?, ?, ?, ?, 1, ?, ?, ?, ?, ?, 'Cajero Polivalente', ?
                );
                """, revId, orgId, schedId, assignId, empId, posId, starts, ends, empName, creatorUserId);

        jdbc.update("""
                INSERT INTO publication_assignments (
                    organization_id, schedule_id, publication_id, assignment_id, assignment_revision_id
                ) VALUES (
                    ?, ?, ?, ?, ?
                );
                """, orgId, schedId, pubId, assignId, revId);
    }

    @Test
    @Order(1)
    @DisplayName("1. Exclusividad en ambos sentidos: Cesión bloquea Intercambio e Intercambio bloquea Cesión (RN-037)")
    void testBidirectionalExclusivityBetweenShiftDropAndSwap() {
        FixtureContext ctx = setUpFixture();

        // -------------------------------------------------------------------------
        // Sentido 1: Asignación 1 tiene una cesión activa -> Intercambio debe ser rechazado
        // -------------------------------------------------------------------------
        ShiftDropRequest drop1 = inTransaction(() -> createDropUseCase.execute(
                ctx.orgId, ctx.titularUserId, ctx.titularEmpId, ctx.assignment1Id,
                "Cedo mi turno a la bolsa", UUID.randomUUID()
        ));
        assertThat(drop1).isNotNull();
        assertThat(drop1.status()).isEqualTo(ShiftDropStatus.DISPONIBLE_EN_BOLSA);
        assertThat(dropRepo.isAssignmentReserved(ctx.orgId, ctx.assignment1Id)).isTrue();

        // Intentar proponer intercambio sobre Asignación 1 (debe fallar con SwapAssignmentReservedException)
        assertThatThrownBy(() -> inTransaction(() -> createSwapUseCase.execute(
                ctx.orgId, ctx.titularUserId, ctx.titularEmpId,
                ctx.assignment1Id, ctx.revision1Id,
                ctx.assignment2Id, ctx.revision2Id,
                UUID.randomUUID()
        )))
                .isInstanceOf(SwapAssignmentReservedException.class)
                .hasMessageContaining(ctx.assignment1Id.toString());

        // -------------------------------------------------------------------------
        // Sentido 2: Crear intercambio válido entre Asignación 2 y Asignación 3
        // -> Cesión sobre Asignación 2 debe ser rechazada
        // -------------------------------------------------------------------------
        SwapRequest swap = inTransaction(() -> createSwapUseCase.execute(
                ctx.orgId, ctx.candidate1UserId, ctx.candidate1EmpId,
                ctx.assignment2Id, ctx.revision2Id,
                ctx.assignment3Id, ctx.revision3Id,
                UUID.randomUUID()
        ));
        assertThat(swap).isNotNull();
        assertThat(swapRepo.isAssignmentReserved(ctx.orgId, ctx.assignment2Id)).isTrue();

        // Intentar crear solicitud de cesión sobre Asignación 2 reservada en intercambio (debe fallar)
        assertThatThrownBy(() -> inTransaction(() -> createDropUseCase.execute(
                ctx.orgId, ctx.candidate1UserId, ctx.candidate1EmpId, ctx.assignment2Id,
                "Intento ceder asignación que ya está en intercambio", UUID.randomUUID()
        )))
                .isInstanceOf(ShiftDropReservationConflictException.class)
                .hasMessageContaining("intercambio activa");
    }

    @Test
    @Order(2)
    @DisplayName("2. Pérdida de elegibilidad entre previsualización y aprobación: re-validación bajo candado rechaza y preserva estado")
    void testLossOfEligibilityBetweenPreviewAndApproval() {
        FixtureContext ctx = setUpFixture();

        // 1. Titular crea la solicitud de cesión
        ShiftDropRequest drop = inTransaction(() -> createDropUseCase.execute(
                ctx.orgId, ctx.titularUserId, ctx.titularEmpId, ctx.assignment1Id,
                "Cesión para cobertura", UUID.randomUUID()
        ));

        // 2. Candidato 1 se postula
        ShiftDropClaim claim = inTransaction(() -> applyDropUseCase.execute(
                ctx.orgId, ctx.candidate1UserId, "COLABORADOR", ctx.candidate1EmpId, drop.id(), "Me postulo al turno"
        ));
        assertThat(claim.status()).isEqualTo(ShiftDropClaimStatus.PENDIENTE);

        // 3. Supervisor previsualiza la aprobación (Barrera 2 inicial exitosa)
        ShiftDropApprovalPreviewResult preview = previewDropUseCase.execute(
                ctx.orgId, ctx.supervisorUserId, "SUPERVISOR", ctx.supervisorEmpId, drop.id(), claim.id()
        );
        assertThat(preview.blockers()).isEmpty();
        assertThat(preview.validationFingerprint()).isNotBlank();
        String validFingerprint = preview.validationFingerprint();

        // 4. Se introduce una pérdida de elegibilidad antes de aprobar:
        // Desactivamos al colaborador candidato (is_active = 0)
        jdbc.update("UPDATE employees SET is_active = 0 WHERE id = ?;", ctx.candidate1EmpId);

        // 5. El supervisor intenta aprobar usando la huella previa:
        // Debe fallar en caliente al re-evaluar ScheduleValidationEngine bajo el candado operativo
        ApproveShiftDropClaimCommand cmd = new ApproveShiftDropClaimCommand(
                ctx.orgId,
                ctx.supervisorUserId,
                "SUPERVISOR",
                ctx.supervisorEmpId,
                drop.id(),
                claim.id(),
                drop.lockVersion(),
                claim.lockVersion(),
                validFingerprint,
                Set.of(),
                "Aprobación de cobertura",
                UUID.randomUUID()
        );

        assertThatThrownBy(() -> inTransaction(() -> approveDropUseCase.execute(cmd)))
                .isInstanceOf(PublicationBlockedByErrorsException.class);

        // 6. Verificar que el estado del dominio permanece intacto (sin cambios en publicación ni reservas)
        ShiftDropRequest reloadedDrop = dropRepo.findById(ctx.orgId, drop.id()).orElseThrow();
        assertThat(reloadedDrop.status()).isEqualTo(ShiftDropStatus.DISPONIBLE_EN_BOLSA);
        assertThat(dropRepo.isAssignmentReserved(ctx.orgId, ctx.assignment1Id)).isTrue();

        ShiftDropClaim reloadedClaim = claimRepo.findById(ctx.orgId, claim.id()).orElseThrow();
        assertThat(reloadedClaim.status()).isEqualTo(ShiftDropClaimStatus.PENDIENTE);

        Schedule schedule = scheduleRepo.findById(ctx.orgId, ctx.scheduleId).orElseThrow();
        assertThat(schedule.currentPublicationId()).isEqualTo(ctx.publicationId);
    }

    @Test
    @Order(3)
    @DisplayName("3. Aprobación concurrente: control de concurrencia optimista y prevención de carreras")
    void testConcurrentApprovalAndRaceCondition() {
        FixtureContext ctx = setUpFixture();

        // 1. Titular crea cesión
        ShiftDropRequest drop = inTransaction(() -> createDropUseCase.execute(
                ctx.orgId, ctx.titularUserId, ctx.titularEmpId, ctx.assignment1Id,
                "Cesión para prueba de concurrencia", UUID.randomUUID()
        ));

        // 2. Candidato 1 se postula
        ShiftDropClaim claim = inTransaction(() -> applyDropUseCase.execute(
                ctx.orgId, ctx.candidate1UserId, "COLABORADOR", ctx.candidate1EmpId, drop.id(), "Postulación concurrente"
        ));

        // 3. Supervisor 1 previsualiza
        ShiftDropApprovalPreviewResult preview = previewDropUseCase.execute(
                ctx.orgId, ctx.supervisorUserId, "SUPERVISOR", ctx.supervisorEmpId, drop.id(), claim.id()
        );

        // 4. Supervisor 1 aprueba exitosamente
        ApproveShiftDropClaimCommand cmd1 = new ApproveShiftDropClaimCommand(
                ctx.orgId,
                ctx.supervisorUserId,
                "SUPERVISOR",
                ctx.supervisorEmpId,
                drop.id(),
                claim.id(),
                drop.lockVersion(),
                claim.lockVersion(),
                preview.validationFingerprint(),
                Set.of(),
                "Aprobado por Supervisor 1",
                UUID.randomUUID()
        );
        ShiftDropApprovalResult result = inTransaction(() -> approveDropUseCase.execute(cmd1));
        assertThat(result.status()).isEqualTo(ShiftDropStatus.APROBADA);
        ShiftDropClaim approvedClaim = claimRepo.findById(ctx.orgId, claim.id()).orElseThrow();
        assertThat(approvedClaim.status()).isEqualTo(ShiftDropClaimStatus.APROBADA);

        // 5. Intento concurrente: Supervisor 2 (o el mismo supervisor) intenta aprobar nuevamente
        ApproveShiftDropClaimCommand cmd2 = new ApproveShiftDropClaimCommand(
                ctx.orgId,
                ctx.supervisorUserId,
                "SUPERVISOR",
                ctx.supervisorEmpId,
                drop.id(),
                claim.id(),
                drop.lockVersion(),
                claim.lockVersion(),
                preview.validationFingerprint(),
                Set.of(),
                "Intento concurrente de aprobación",
                UUID.randomUUID()
        );
        assertThatThrownBy(() -> inTransaction(() -> approveDropUseCase.execute(cmd2)))
                .isInstanceOf(ShiftDropConflictException.class);

        // 6. Intento concurrente: El titular intenta retirar la solicitud ya aprobada
        assertThatThrownBy(() -> inTransaction(() -> withdrawDropUseCase.execute(
                ctx.orgId, ctx.titularUserId, ctx.titularEmpId, drop.id(), "Intento retirar tarde"
        )))
                .isInstanceOf(com.turnoshift.shiftdrop.domain.InvalidShiftDropActionException.class);
    }

    @Test
    @Order(4)
    @DisplayName("4. Conservación de pausas planificadas e historial de publicaciones con origen CESION")
    void testPreservationOfPlannedBreaksAndPublicationHistory() {
        FixtureContext ctx = setUpFixture();

        // 1. Titular crea la cesión de la Asignación 1 (la cual tiene una pausa planificada de 30 min)
        ShiftDropRequest drop = inTransaction(() -> createDropUseCase.execute(
                ctx.orgId, ctx.titularUserId, ctx.titularEmpId, ctx.assignment1Id,
                "Cesión con pausas planificadas", UUID.randomUUID()
        ));

        // 2. Candidato 1 se postula
        ShiftDropClaim claim = inTransaction(() -> applyDropUseCase.execute(
                ctx.orgId, ctx.candidate1UserId, "COLABORADOR", ctx.candidate1EmpId, drop.id(), "Postulación para validar pausas"
        ));

        // 3. Supervisor previsualiza y aprueba
        ShiftDropApprovalPreviewResult preview = previewDropUseCase.execute(
                ctx.orgId, ctx.supervisorUserId, "SUPERVISOR", ctx.supervisorEmpId, drop.id(), claim.id()
        );

        ApproveShiftDropClaimCommand cmd = new ApproveShiftDropClaimCommand(
                ctx.orgId,
                ctx.supervisorUserId,
                "SUPERVISOR",
                ctx.supervisorEmpId,
                drop.id(),
                claim.id(),
                drop.lockVersion(),
                claim.lockVersion(),
                preview.validationFingerprint(),
                Set.of(),
                "Aprobación oficial con pausas",
                UUID.randomUUID()
        );

        ShiftDropApprovalResult result = inTransaction(() -> approveDropUseCase.execute(cmd));
        assertThat(result.publicationId()).isNotNull();
        assertThat(result.newRevisionId()).isNotNull();

        // 4. Verificaciones de publicación oficial y origen CESION
        Schedule reloadedSchedule = scheduleRepo.findById(ctx.orgId, ctx.scheduleId).orElseThrow();
        assertThat(reloadedSchedule.currentPublicationId()).isEqualTo(result.publicationId());

        String pubOrigin = jdbc.queryForObject(
                "SELECT origin FROM schedule_publications WHERE organization_id = ? AND id = ?;",
                String.class, ctx.orgId, result.publicationId()
        );
        assertThat(pubOrigin).isEqualTo("CESION");

        // 5. Inmutabilidad de la publicación anterior:
        // La publicación previa (pub 1) aún apunta a revision1Id
        UUID prevPubRevId = jdbc.queryForObject(
                "SELECT assignment_revision_id FROM publication_assignments WHERE organization_id = ? AND publication_id = ? AND assignment_id = ?;",
                UUID.class, ctx.orgId, ctx.publicationId, ctx.assignment1Id
        );
        assertThat(prevPubRevId).isEqualTo(ctx.revision1Id);

        // La nueva publicación (pub 2) apunta a newRevisionId
        UUID newPubRevId = jdbc.queryForObject(
                "SELECT assignment_revision_id FROM publication_assignments WHERE organization_id = ? AND publication_id = ? AND assignment_id = ?;",
                UUID.class, ctx.orgId, result.publicationId(), ctx.assignment1Id
        );
        assertThat(newPubRevId).isEqualTo(result.newRevisionId());

        // 6. Conservación íntegra de pausas planificadas:
        // La nueva revisión debe poseer la pausa clonada de 30 minutos
        List<Map<String, Object>> newBreaks = jdbc.queryForList(
                "SELECT break_type, is_computable, reduces_coverage FROM assignment_revision_breaks WHERE organization_id = ? AND assignment_revision_id = ?;",
                ctx.orgId, result.newRevisionId()
        );
        assertThat(newBreaks).hasSize(1);
        assertThat(newBreaks.get(0).get("break_type")).isEqualTo("DESCANSO_PRINCIPAL");
        assertThat((Boolean) newBreaks.get(0).get("is_computable")).isTrue();
        assertThat((Boolean) newBreaks.get(0).get("reduces_coverage")).isTrue();

        // La pausa original de la revisión 1 sigue existiendo sin modificaciones
        List<Map<String, Object>> oldBreaks = jdbc.queryForList(
                "SELECT break_type FROM assignment_revision_breaks WHERE organization_id = ? AND assignment_revision_id = ?;",
                ctx.orgId, ctx.revision1Id
        );
        assertThat(oldBreaks).hasSize(1);

        // 7. Liberación de la reserva y resolución
        assertThat(dropRepo.isAssignmentReserved(ctx.orgId, ctx.assignment1Id)).isFalse();
    }

    @Test
    @Order(5)
    @DisplayName("5. Ciclos de vida completos: Retiro voluntario, Rechazo y Vencimiento liberan reserva y descartan postulaciones")
    void testWithdrawalRejectionAndExpirationLifecycles() {
        FixtureContext ctx = setUpFixture();

        // -------------------------------------------------------------------------
        // A) Retiro voluntario por el titular
        // -------------------------------------------------------------------------
        ShiftDropRequest dropA = inTransaction(() -> createDropUseCase.execute(
                ctx.orgId, ctx.titularUserId, ctx.titularEmpId, ctx.assignment1Id,
                "Cesión para retiro", UUID.randomUUID()
        ));
        ShiftDropClaim claimA = inTransaction(() -> applyDropUseCase.execute(
                ctx.orgId, ctx.candidate1UserId, "COLABORADOR", ctx.candidate1EmpId, dropA.id(), "Postulo a A"
        ));
        assertThat(dropRepo.isAssignmentReserved(ctx.orgId, ctx.assignment1Id)).isTrue();
        assertThat(claimA.status()).isEqualTo(ShiftDropClaimStatus.PENDIENTE);

        ShiftDropRequest withdrawn = inTransaction(() -> withdrawDropUseCase.execute(
                ctx.orgId, ctx.titularUserId, ctx.titularEmpId, dropA.id(), "Ya puedo asistir al turno"
        ));
        assertThat(withdrawn.status()).isEqualTo(ShiftDropStatus.RETIRADA);
        assertThat(dropRepo.isAssignmentReserved(ctx.orgId, ctx.assignment1Id)).isFalse();

        ShiftDropClaim discardedClaimA = claimRepo.findById(ctx.orgId, claimA.id()).orElseThrow();
        assertThat(discardedClaimA.status()).isEqualTo(ShiftDropClaimStatus.DESCARTADA);

        // -------------------------------------------------------------------------
        // B) Rechazo por supervisor
        // -------------------------------------------------------------------------
        // Liberada la Asignación 1, podemos volver a crear una cesión sobre ella
        ShiftDropRequest dropB = inTransaction(() -> createDropUseCase.execute(
                ctx.orgId, ctx.titularUserId, ctx.titularEmpId, ctx.assignment1Id,
                "Cesión para rechazo", UUID.randomUUID()
        ));
        ShiftDropClaim claimB = inTransaction(() -> applyDropUseCase.execute(
                ctx.orgId, ctx.candidate1UserId, "COLABORADOR", ctx.candidate1EmpId, dropB.id(), "Postulo a B"
        ));
        assertThat(dropRepo.isAssignmentReserved(ctx.orgId, ctx.assignment1Id)).isTrue();

        ShiftDropRequest rejected = inTransaction(() -> rejectDropUseCase.execute(
                ctx.orgId, ctx.supervisorUserId, "SUPERVISOR", ctx.supervisorEmpId, dropB.id(), "No justificado"
        ));
        assertThat(rejected.status()).isEqualTo(ShiftDropStatus.RECHAZADA);
        assertThat(dropRepo.isAssignmentReserved(ctx.orgId, ctx.assignment1Id)).isFalse();

        ShiftDropClaim discardedClaimB = claimRepo.findById(ctx.orgId, claimB.id()).orElseThrow();
        assertThat(discardedClaimB.status()).isEqualTo(ShiftDropClaimStatus.DESCARTADA);

        // -------------------------------------------------------------------------
        // C) Vencimiento automático
        // -------------------------------------------------------------------------
        // Creamos una cesión y forzamos su expires_at en el pasado
        ShiftDropRequest dropC = inTransaction(() -> createDropUseCase.execute(
                ctx.orgId, ctx.titularUserId, ctx.titularEmpId, ctx.assignment1Id,
                "Cesión para vencimiento", UUID.randomUUID()
        ));
        ShiftDropClaim claimC = inTransaction(() -> applyDropUseCase.execute(
                ctx.orgId, ctx.candidate1UserId, "COLABORADOR", ctx.candidate1EmpId, dropC.id(), "Postulo a C"
        ));
        assertThat(dropRepo.isAssignmentReserved(ctx.orgId, ctx.assignment1Id)).isTrue();

        // Simular que expires_at ya pasó (1 hora atrás)
        OffsetDateTime pastExpiration = OffsetDateTime.ofInstant(
                Instant.now(fixedClock).minusSeconds(3600), ZoneOffset.UTC
        );
        jdbc.update("UPDATE shift_drop_requests SET expires_at = ? WHERE id = ?;", pastExpiration, dropC.id());

        // Ejecutar expiración programada
        int expiredCount = inTransaction(() -> expireDropUseCase.execute(ctx.orgId));
        assertThat(expiredCount).isEqualTo(1);

        ShiftDropRequest expiredDrop = dropRepo.findById(ctx.orgId, dropC.id()).orElseThrow();
        assertThat(expiredDrop.status()).isEqualTo(ShiftDropStatus.VENCIDA);
        assertThat(dropRepo.isAssignmentReserved(ctx.orgId, ctx.assignment1Id)).isFalse();

        ShiftDropClaim discardedClaimC = claimRepo.findById(ctx.orgId, claimC.id()).orElseThrow();
        assertThat(discardedClaimC.status()).isEqualTo(ShiftDropClaimStatus.DESCARTADA);
    }

    @Test
    @Order(6)
    @DisplayName("5.4: Postulación incompatible rechazada preventivamente por solapamiento (RN-017) o descanso mínimo insuficiente (RN-018)")
    void testIncompatibleClaimRejectionDueToOverlapAndMinimumRest() {
        FixtureContext ctx = setUpFixture();

        // 1. Asignación 4 para Titular: Martes 24 Nov 10:00 a 18:00 (solapa con Asignación 2 de Candidato 1: 08:00 a 16:00)
        UUID assign4Id = UUID.randomUUID();
        UUID rev4Id = UUID.randomUUID();
        OffsetDateTime a4Start = OffsetDateTime.of(2026, 11, 24, 10, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime a4End = OffsetDateTime.of(2026, 11, 24, 18, 0, 0, 0, ZoneOffset.UTC);
        insertAssignment(ctx.orgId, ctx.scheduleId, ctx.publicationId, assign4Id, rev4Id,
                ctx.titularEmpId, ctx.posId, a4Start, a4End, "Ana Titular", ctx.supervisorUserId);

        ShiftDropRequest dropOverlap = inTransaction(() -> createDropUseCase.execute(
                ctx.orgId, ctx.titularUserId, ctx.titularEmpId, assign4Id,
                "Cesión para prueba de solapamiento", UUID.randomUUID()
        ));

        // Candidato 1 ya tiene turno publicado el Martes de 08:00 a 16:00 -> solapa con 10:00 a 18:00 (RN-017)
        assertThatThrownBy(() -> inTransaction(() -> applyDropUseCase.execute(
                ctx.orgId, ctx.candidate1UserId, "COLABORADOR", ctx.candidate1EmpId, dropOverlap.id(), "Intento postular con solapamiento"
        )))
                .isInstanceOf(ShiftDropIneligibleException.class)
                .hasMessageContaining("solapa");

        // 2. Asignación 5 para Titular: Martes 24 Nov 18:00 a 22:00
        // Candidato 1 sale a las 16:00. Entre 16:00 y 18:00 solo hay 2h (120 min) de descanso (< 660 min de política laboral RN-018)
        UUID assign5Id = UUID.randomUUID();
        UUID rev5Id = UUID.randomUUID();
        OffsetDateTime a5Start = OffsetDateTime.of(2026, 11, 24, 18, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime a5End = OffsetDateTime.of(2026, 11, 24, 22, 0, 0, 0, ZoneOffset.UTC);
        insertAssignment(ctx.orgId, ctx.scheduleId, ctx.publicationId, assign5Id, rev5Id,
                ctx.titularEmpId, ctx.posId, a5Start, a5End, "Ana Titular", ctx.supervisorUserId);

        ShiftDropRequest dropRest = inTransaction(() -> createDropUseCase.execute(
                ctx.orgId, ctx.titularUserId, ctx.titularEmpId, assign5Id,
                "Cesión para prueba de descanso mínimo", UUID.randomUUID()
        ));

        // Candidato 1 intenta postularse a dropRest -> descanso de 120 min < 660 min (RN-018)
        assertThatThrownBy(() -> inTransaction(() -> applyDropUseCase.execute(
                ctx.orgId, ctx.candidate1UserId, "COLABORADOR", ctx.candidate1EmpId, dropRest.id(), "Intento postular con descanso insuficiente"
        )))
                .isInstanceOf(ShiftDropIneligibleException.class)
                .hasMessageContaining("descanso");
    }

    @Test
    @Order(7)
    @DisplayName("5.4: Aislamiento estricto multi-tenant por organización y alcance por sede del supervisor")
    void testMultiTenantAndSiteScopeIsolation() {
        FixtureContext ctx = setUpFixture();

        // 1. Crear cesión en Org A (Sede A)
        ShiftDropRequest dropOrgA = inTransaction(() -> createDropUseCase.execute(
                ctx.orgId, ctx.titularUserId, ctx.titularEmpId, ctx.assignment1Id,
                "Cesión Org A", UUID.randomUUID()
        ));

        // 2. Crear Org B aislada
        UUID orgBId = UUID.randomUUID();
        UUID siteBId = UUID.randomUUID();
        UUID userBId = UUID.randomUUID();
        UUID empBId = UUID.randomUUID();
        UUID posBId = UUID.randomUUID();

        jdbc.update("INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites) " +
                "VALUES (?, ?, 'Org B Aislamiento', 'ACTIVA', 'America/Bogota', 10, 1);", orgBId, "ORG-B-" + orgBId.toString().substring(0, 8).toUpperCase());
        jdbc.update("INSERT INTO sites (id, organization_id, code, name, is_active, is_primary) VALUES (?, ?, 'SITE-B1', 'Sede B1', 1, 1);", siteBId, orgBId);
        jdbc.update("INSERT INTO positions (id, organization_id, code, name, is_active) VALUES (?, ?, 'POS-B', 'Cargo B', 1);", posBId, orgBId);
        jdbc.update("INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active) VALUES (?, ?, ?, 'Colab B', ?, ?, 1);",
                empBId, orgBId, "EMP-B-" + orgBId.toString().substring(0, 6).toUpperCase(), posBId, siteBId);
        insertUser(orgBId, userBId, "userb." + orgBId.toString().substring(0, 6) + "@test.com", "User B", "COLABORADOR", empBId);

        // Aislamiento Multi-Tenant: Org B no puede ver ni postular a la cesión de Org A
        assertThat(dropRepo.findById(orgBId, dropOrgA.id())).isEmpty();
        assertThatThrownBy(() -> inTransaction(() -> applyDropUseCase.execute(
                orgBId, userBId, "COLABORADOR", empBId, dropOrgA.id(), "Intrusión cruzada"
        ))).isInstanceOf(ShiftDropNotFoundException.class);

        // Aislamiento por Sede: Supervisor con alcance en Sede A ve la cesión de Sede A
        List<ShiftDropRequest> supervisorDropsSiteA = inTransaction(() ->
                supervisorDropsUseCase.execute(ctx.orgId, "SUPERVISOR", Set.of(ctx.siteAId), null)
        );
        assertThat(supervisorDropsSiteA).hasSize(1);
        assertThat(supervisorDropsSiteA.get(0).id()).isEqualTo(dropOrgA.id());

        // Si el supervisor solo tiene alcance en Sede B (donde no está esta cesión), la bandeja queda vacía
        List<ShiftDropRequest> supervisorDropsSiteB = inTransaction(() ->
                supervisorDropsUseCase.execute(ctx.orgId, "SUPERVISOR", Set.of(ctx.siteBId), null)
        );
        assertThat(supervisorDropsSiteB).isEmpty();

        // Supervisor restringido a Sede A que intente acceder a una sede no autorizada recibe SiteAccessDeniedException
        assertThatThrownBy(() -> siteSecurityService.authorizeSiteAccess(ctx.orgId, ctx.siteBId, ctx.supervisorUserId, "SUPERVISOR"))
                .isInstanceOf(SiteAccessDeniedException.class);
    }

    @Test
    @Order(8)
    @DisplayName("5.4: Reintento idempotente con persistencia real y detección de clave reutilizada con payload alterado")
    void testIdempotentOperationAndReplayPersistence() {
        FixtureContext ctx = setUpFixture();

        UUID idemKey = UUID.randomUUID();
        String canonicalPayload = ShiftDropIdempotentCommand.buildCreateDropCanonicalPayload(ctx.assignment1Id, "Cesión con idempotencia real");

        ShiftDropIdempotentCommand<ShiftDropResponse> cmd = new ShiftDropIdempotentCommand<>(
                ctx.orgId, ctx.titularUserId, idemKey,
                "POST", "/api/v1/shift-drops", canonicalPayload, 201,
                ShiftDropResponse.class, OBJECT_MAPPER
        );

        // 1. Primera ejecución: Procede y persiste en business_idempotency_records
        java.util.concurrent.atomic.AtomicInteger executionCounter = new java.util.concurrent.atomic.AtomicInteger(0);
        BusinessIdempotencyResult<ShiftDropResponse> firstResult = inTransaction(() ->
                idempotentExecutor.execute(cmd, () -> {
                    executionCounter.incrementAndGet();
                    ShiftDropRequest drop = createDropUseCase.execute(
                            ctx.orgId, ctx.titularUserId, ctx.titularEmpId, ctx.assignment1Id,
                            "Cesión con idempotencia real", idemKey
                    );
                    return new ShiftDropResponse(
                            drop.id(), drop.scheduleId(), drop.siteId(), drop.assignmentId(),
                            drop.titularEmployeeId(), "Ana Titular", drop.positionId(), "Cajero",
                            drop.startsAt(), drop.endsAt(), 0, drop.status(), drop.reasonNote(),
                            drop.expiresAt(), 0, drop.lockVersion(), drop.createdAt()
                    );
                })
        );

        assertThat(firstResult).isInstanceOf(BusinessIdempotencyResult.Proceed.class);
        ShiftDropResponse firstResp = ((BusinessIdempotencyResult.Proceed<ShiftDropResponse>) firstResult).response();
        assertThat(firstResp.status()).isEqualTo(ShiftDropStatus.DISPONIBLE_EN_BOLSA);
        assertThat(executionCounter.get()).isEqualTo(1);

        // 2. Segunda ejecución: Con la misma clave y mismo payload -> Retorna REPLAY sin re-ejecutar el comando
        BusinessIdempotencyResult<ShiftDropResponse> secondResult = inTransaction(() ->
                idempotentExecutor.execute(cmd, () -> {
                    executionCounter.incrementAndGet();
                    throw new IllegalStateException("El supplier no debe ser llamado en replay");
                })
        );

        assertThat(secondResult).isInstanceOf(BusinessIdempotencyResult.Replay.class);
        ShiftDropResponse replayResp = ((BusinessIdempotencyResult.Replay<ShiftDropResponse>) secondResult).response();
        assertThat(replayResp.id()).isEqualTo(firstResp.id());
        assertThat(executionCounter.get()).isEqualTo(1); // No incrementó

        // 3. Tercera ejecución: Misma clave de idempotencia pero payload alterado -> KEY_REUSED
        String tamperedPayload = ShiftDropIdempotentCommand.buildCreateDropCanonicalPayload(ctx.assignment1Id, "Payload alterado");
        ShiftDropIdempotentCommand<ShiftDropResponse> tamperedCmd = new ShiftDropIdempotentCommand<>(
                ctx.orgId, ctx.titularUserId, idemKey,
                "POST", "/api/v1/shift-drops", tamperedPayload, 201,
                ShiftDropResponse.class, OBJECT_MAPPER
        );

        BusinessIdempotencyResult<ShiftDropResponse> thirdResult = inTransaction(() ->
                idempotentExecutor.execute(tamperedCmd, () -> {
                    executionCounter.incrementAndGet();
                    throw new IllegalStateException("El supplier no debe ser llamado");
                })
        );

        assertThat(thirdResult).isInstanceOf(BusinessIdempotencyResult.KeyReused.class);
        assertThat(executionCounter.get()).isEqualTo(1);
    }
}
