package com.turnoshift.persistence;

import com.turnoshift.organization.application.SiteSecurityService;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.SiteAccessDeniedException;
import com.turnoshift.organization.infrastructure.JdbcOrganizationConfigurationRepository;
import com.turnoshift.organization.infrastructure.JdbcSiteManagementRepository;
import com.turnoshift.rotation.application.ApplyRotationProjectionUseCase;
import com.turnoshift.rotation.application.CreateEmployeeRotationSubscriptionUseCase;
import com.turnoshift.rotation.application.CreateRotationPatternUseCase;
import com.turnoshift.rotation.application.PreviewRotationProjectionUseCase;
import com.turnoshift.rotation.application.RotationPlanningSupportService;
import com.turnoshift.rotation.domain.EmployeeRotationSubscription;
import com.turnoshift.rotation.domain.EmployeeRotationSubscriptionRepository;
import com.turnoshift.rotation.domain.ProposalFingerprintMismatchException;
import com.turnoshift.rotation.domain.RotationPattern;
import com.turnoshift.rotation.domain.RotationPatternDay;
import com.turnoshift.rotation.domain.RotationPatternDayBreak;
import com.turnoshift.rotation.domain.RotationPatternRepository;
import com.turnoshift.rotation.infrastructure.idempotency.ApplyRotationProjectionIdempotentCommand;
import com.turnoshift.rotation.infrastructure.persistence.JdbcEmployeeRotationSubscriptionRepository;
import com.turnoshift.rotation.infrastructure.persistence.JdbcRotationPatternRepository;
import com.turnoshift.rotation.infrastructure.web.dto.PreviewRotationProjectionResponse;
import com.turnoshift.rotation.infrastructure.web.dto.RotationPatternDayBreakDto;
import com.turnoshift.rotation.infrastructure.web.dto.RotationPatternDayDto;
import com.turnoshift.schedule.application.GetScheduleDraftUseCase;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.domain.ports.DraftOutdatedException;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.ScheduleDraftRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.infrastructure.persistence.JdbcPlanningContextSnapshotAdapter;
import com.turnoshift.schedule.infrastructure.persistence.JdbcPlanningOperationalLockAdapter;
import com.turnoshift.schedule.infrastructure.persistence.JdbcScheduleDraftRepository;
import com.turnoshift.schedule.infrastructure.persistence.JdbcScheduleRepository;
import com.turnoshift.schedule.infrastructure.web.dto.ScheduleDraftDetailResponse;
import com.turnoshift.security.idempotency.BusinessIdempotencyRepository;
import com.turnoshift.security.idempotency.BusinessIdempotencyResult;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
import com.turnoshift.security.idempotency.JdbcBusinessIdempotencyRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("IT Real SQL Server: Bloque 6.3 — Previsualización, Concurrencia, Candado, PRESERVE_EXISTING y Huella Estable")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class RotationPlanningIntegrationSqlServerIT {

    private static final String TEST_DB_NAME = "turnoshift_test_b6";
    private static String dbUrl;
    private static String dbUser;
    private static String dbPass;
    private static JdbcTemplate jdbc;
    private static TransactionTemplate txTemplate;
    private static DriverManagerDataSource dataSource;

    // Repositorios y Servicios reales
    private ScheduleRepository scheduleRepository;
    private ScheduleDraftRepository draftRepository;
    private RotationPatternRepository patternRepository;
    private EmployeeRotationSubscriptionRepository subscriptionRepository;
    private PlanningOperationalLockPort operationalLockPort;
    private OrganizationConfigurationRepository orgConfigRepo;
    private SiteSecurityService siteSecurityService;
    private GetScheduleDraftUseCase getScheduleDraftUseCase;
    private RotationPlanningSupportService supportService;
    private PreviewRotationProjectionUseCase previewUseCase;
    private ApplyRotationProjectionUseCase applyUseCase;
    private CreateRotationPatternUseCase createPatternUseCase;
    private CreateEmployeeRotationSubscriptionUseCase createSubscriptionUseCase;
    private BusinessIdempotencyRepository idempotencyRepo;
    private BusinessIdempotentOperationExecutor idempotentExecutor;
    private ObjectMapper objectMapper;

    // Fixtures
    private UUID orgId;
    private UUID siteAId;
    private UUID siteBId;
    private UUID posId;
    private UUID empAId;
    private UUID empBId;
    private UUID adminUserId;
    private UUID supervisorUserId;
    private UUID scheduleId;
    private UUID draftId;
    private UUID manualAssignmentId;
    private UUID patternId;
    private LocalDate weekStart;

    @BeforeAll
    static void initDatabaseAndFlyway() throws Exception {
        dbUser = System.getenv().getOrDefault("TURNOSHIFT_DB_USER", "sa");
        dbPass = System.getenv("TURNOSHIFT_DB_PASSWORD");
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

        // Crear base de datos aislada turnoshift_test_b6 si no existe
        String masterUrl = "jdbc:sqlserver://127.0.0.1:11433;databaseName=master;encrypt=false";
        try (Connection conn = DriverManager.getConnection(masterUrl, dbUser, dbPass);
             Statement stmt = conn.createStatement()) {
            stmt.execute("IF DB_ID('" + TEST_DB_NAME + "') IS NULL CREATE DATABASE " + TEST_DB_NAME + ";");
        }

        dbUrl = "jdbc:sqlserver://127.0.0.1:11433;databaseName=" + TEST_DB_NAME + ";encrypt=false";

        // Ejecutar Flyway hasta V42
        Flyway flyway = Flyway.configure()
                .dataSource(dbUrl, dbUser, dbPass)
                .locations("classpath:db/migration")
                .cleanDisabled(true)
                .load();

        flyway.migrate();

        dataSource = new DriverManagerDataSource(dbUrl, dbUser, dbPass);
        dataSource.setDriverClassName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
        jdbc = new JdbcTemplate(dataSource);

        DataSourceTransactionManager tm = new DataSourceTransactionManager(dataSource);
        txTemplate = new TransactionTemplate(tm);
    }

    @BeforeEach
    void setUp() {
        NamedParameterJdbcTemplate namedJdbc = new NamedParameterJdbcTemplate(jdbc);

        scheduleRepository = new JdbcScheduleRepository(jdbc);
        draftRepository = new JdbcScheduleDraftRepository(jdbc);
        patternRepository = new JdbcRotationPatternRepository(jdbc);
        subscriptionRepository = new JdbcEmployeeRotationSubscriptionRepository(jdbc);
        operationalLockPort = new JdbcPlanningOperationalLockAdapter(jdbc);
        JdbcPlanningContextSnapshotAdapter snapshotPort = new JdbcPlanningContextSnapshotAdapter(namedJdbc);
        orgConfigRepo = new JdbcOrganizationConfigurationRepository(jdbc);
        siteSecurityService = new SiteSecurityService(new JdbcSiteManagementRepository(jdbc), jdbc);
        getScheduleDraftUseCase = new GetScheduleDraftUseCase(draftRepository, scheduleRepository);

        Clock fixedClock = Clock.systemUTC();
        supportService = new RotationPlanningSupportService(
                subscriptionRepository,
                patternRepository,
                snapshotPort,
                orgConfigRepo,
                fixedClock
        );

        previewUseCase = new PreviewRotationProjectionUseCase(
                draftRepository,
                scheduleRepository,
                supportService,
                siteSecurityService
        );

        applyUseCase = new ApplyRotationProjectionUseCase(
                draftRepository,
                scheduleRepository,
                getScheduleDraftUseCase,
                supportService,
                operationalLockPort,
                siteSecurityService
        );

        createPatternUseCase = new CreateRotationPatternUseCase(patternRepository);
        createSubscriptionUseCase = new CreateEmployeeRotationSubscriptionUseCase(subscriptionRepository, patternRepository, siteSecurityService);

        idempotencyRepo = new JdbcBusinessIdempotencyRepository(jdbc);
        idempotentExecutor = new BusinessIdempotentOperationExecutor(idempotencyRepo, fixedClock);
        objectMapper = new ObjectMapper();

        // ---------------------------------------------------------------------
        // Fixtures de prueba
        // ---------------------------------------------------------------------
        orgId = UUID.randomUUID();
        siteAId = UUID.randomUUID();
        siteBId = UUID.randomUUID();
        posId = UUID.randomUUID();
        empAId = UUID.randomUUID();
        empBId = UUID.randomUUID();
        adminUserId = UUID.randomUUID();
        supervisorUserId = UUID.randomUUID();
        scheduleId = UUID.randomUUID();
        draftId = UUID.randomUUID();
        manualAssignmentId = UUID.randomUUID();
        patternId = UUID.randomUUID();
        weekStart = LocalDate.of(2026, 11, 16); // Lunes

        // 1. Organización con timezone America/Bogota
        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org 6.3 Test', 'ACTIVA', 'America/Bogota', 50, 10);
                """, orgId, "ORG-" + orgId.toString().substring(0, 8).toUpperCase());

        // 2. Sedes A y B
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, 'SITE-A', 'Sede Central', 1);
                """, siteAId, orgId);

        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, 'SITE-B', 'Sede Remota', 1);
                """, siteBId, orgId);

        // 3. Puesto
        jdbc.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, 'OPERARIO', 'Operario Industrial', 1);
                """, posId, orgId);

        // 4. Empleados A y B asignados a Sede A
        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Carlos Empleado', ?, ?, 1);
                """, empAId, orgId, "EMP-A-" + orgId.toString().substring(0, 6).toUpperCase(), posId, siteAId);

        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Diana Empleada', ?, ?, 1);
                """, empBId, orgId, "EMP-B-" + orgId.toString().substring(0, 6).toUpperCase(), posId, siteAId);

        // 5. Usuarios Administrador y Supervisor
        String adminEmail = "admin." + orgId.toString().substring(0, 8) + "@test.com";
        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, password_hash, role_code, is_active, employee_id)
                VALUES (?, ?, ?, ?, 'Admin Test', 'hash', 'ADMINISTRADOR', 1, ?);
                """, adminUserId, orgId, adminEmail, adminEmail.toLowerCase(), empAId);

        String supEmail = "supervisor." + orgId.toString().substring(0, 8) + "@test.com";
        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, password_hash, role_code, is_active)
                VALUES (?, ?, ?, ?, 'Supervisor Test', 'hash', 'SUPERVISOR', 1);
                """, supervisorUserId, orgId, supEmail, supEmail.toLowerCase());

        // 6. Política operativa vigente
        UUID policyId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO planning_policy_versions (
                    id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes,
                    effective_at, created_by_user_id, change_reason, created_at
                ) VALUES (?, ?, 1, 720, 2880, SYSUTCDATETIME(), ?, 'Inicial', SYSUTCDATETIME());
                """, policyId, orgId, adminUserId);

        jdbc.update("UPDATE organizations SET current_policy_version_id = ? WHERE id = ?;", policyId, orgId);

        // Supervisor solo tiene scope en Sede B
        jdbc.update("""
                INSERT INTO supervisor_site_scopes (organization_id, user_id, site_id)
                VALUES (?, ?, ?);
                """, orgId, supervisorUserId, siteBId);

        // 7. Horario semanal y Borrador en Sede A
        jdbc.update("""
                INSERT INTO schedules (id, organization_id, site_id, week_start, lock_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, 1, SYSUTCDATETIME(), SYSUTCDATETIME());
                """, scheduleId, orgId, siteAId, weekStart);

        jdbc.update("""
                INSERT INTO schedule_drafts (id, organization_id, schedule_id, status, lock_version, created_by_user_id, created_at, updated_at)
                VALUES (?, ?, ?, 'BORRADOR', 1, ?, SYSUTCDATETIME(), SYSUTCDATETIME());
                """, draftId, orgId, scheduleId, adminUserId);

        // 8. Turno MANUAL preexistente en el borrador el LUNES (2026-11-16 08:00 a 16:00 UTC-5 -> 13:00 a 21:00 UTC)
        Instant manualStart = Instant.parse("2026-11-16T13:00:00Z");
        Instant manualEnd = Instant.parse("2026-11-16T21:00:00Z");
        jdbc.update("""
                INSERT INTO draft_assignments (
                    id, organization_id, schedule_id, draft_id, employee_id, position_id,
                    starts_at, ends_at, origin, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'MANUAL', SYSUTCDATETIME(), SYSUTCDATETIME());
                """, manualAssignmentId, orgId, scheduleId, draftId, empAId, posId,
                OffsetDateTime.ofInstant(manualStart, ZoneOffset.UTC),
                OffsetDateTime.ofInstant(manualEnd, ZoneOffset.UTC));

        // 9. Crear Patrón de Rotación 5x2 (5 días trabajo 08:00 a 16:00, 2 días descanso) con pausa intrajornada
        List<RotationPatternDay> days = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            UUID dayId = UUID.randomUUID();
            RotationPatternDayBreak brk = new RotationPatternDayBreak(
                    UUID.randomUUID(), "ALMUERZO", 240, 60, false, true
            );
            days.add(new RotationPatternDay(
                    dayId, i, true, LocalTime.of(8, 0), 0, LocalTime.of(16, 0), 480, posId, List.of(brk)
            ));
        }
        for (int i = 5; i < 7; i++) {
            days.add(new RotationPatternDay(
                    UUID.randomUUID(), i, false, null, 0, null, 0, null, List.of()
            ));
        }

        RotationPattern pattern = new RotationPattern(
                patternId, orgId, siteAId, "Ciclo 5x2 Fabril", "Semana estándar", 7, true, adminUserId, null, null, days
        );
        patternRepository.save(pattern);

        // 10. Suscribir Colaborador A al patrón en Sede A con anclaje al Lunes 2026-11-16
        EmployeeRotationSubscription subA = new EmployeeRotationSubscription(
                UUID.randomUUID(), orgId, siteAId, empAId, patternId,
                weekStart, 0, weekStart, null, null, true, adminUserId, null, null
        );
        subscriptionRepository.save(subA);
    }

    @Test
    @Order(1)
    @DisplayName("1. Previsualización calcula turnos propuestos, preserva manual existente y genera huella SHA-256 de 64 caracteres")
    void testPreviewReturnsExpectedCountsAndStableFingerprint() {
        PreviewRotationProjectionResponse preview = previewUseCase.execute(
                orgId, draftId, null, null, adminUserId, "ADMINISTRADOR"
        );

        assertThat(preview).isNotNull();
        assertThat(preview.draftId()).isEqualTo(draftId);
        assertThat(preview.siteId()).isEqualTo(siteAId);
        assertThat(preview.weekStart()).isEqualTo(weekStart);
        assertThat(preview.draftLockVersion()).isEqualTo(1L);
        assertThat(preview.preservedCount()).isEqualTo(1);
        assertThat(preview.projectedCount()).isEqualTo(4); // Martes a Viernes (Lunes ya ocupado por manual)
        assertThat(preview.preservedShifts()).hasSize(1);
        assertThat(preview.preservedShifts().get(0).origin()).isEqualTo("MANUAL");
        assertThat(preview.proposedShifts()).hasSize(4);
        assertThat(preview.previewFingerprintHex()).matches("^[0-9a-f]{64}$");
    }

    @Test
    @Order(2)
    @DisplayName("2. Aplicar bajo el candado persiste turnos proyectados con origin = 'ROTATION' y sus pausas, preserva manual e incrementa lock_version")
    void testApplyInsertsRotationAssignmentsAndPreservesManualShifts() {
        PreviewRotationProjectionResponse preview = previewUseCase.execute(
                orgId, draftId, null, null, adminUserId, "ADMINISTRADOR"
        );

        ScheduleDraftDetailResponse applied = txTemplate.execute(status ->
                applyUseCase.execute(
                        orgId,
                        draftId,
                        siteAId,
                        weekStart,
                        preview.draftLockVersion(),
                        preview.previewFingerprintHex(),
                        adminUserId,
                        "ADMINISTRADOR"
                )
        );

        assertThat(applied).isNotNull();
        assertThat(applied.lockVersion()).isEqualTo(2L);
        assertThat(applied.assignments()).hasSize(5);

        // Verificar en SQL Server real la persistencia con orígenes correctos
        Integer manualCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM draft_assignments WHERE organization_id = ? AND draft_id = ? AND origin = 'MANUAL'",
                Integer.class, orgId, draftId
        );
        Integer rotationCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM draft_assignments WHERE organization_id = ? AND draft_id = ? AND origin = 'ROTATION'",
                Integer.class, orgId, draftId
        );

        assertThat(manualCount).isEqualTo(1);
        assertThat(rotationCount).isEqualTo(4);

        // Verificar que las pausas de los 4 turnos proyectados fueron insertadas en draft_assignment_breaks
        Integer breaksCount = jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM draft_assignment_breaks b
                JOIN draft_assignments a ON b.organization_id = a.organization_id AND b.draft_assignment_id = a.id
                WHERE b.organization_id = ? AND a.draft_id = ? AND a.origin = 'ROTATION'
                """,
                Integer.class, orgId, draftId
        );
        assertThat(breaksCount).isEqualTo(4);
    }

    @Test
    @Order(3)
    @DisplayName("3. Rechazo con 409 cuando la propuesta queda obsoleta por alteración de suscripción aunque el borrador conserve su versión")
    void testApplyRejectsOutdatedProposalWhenUnderlyingSubscriptionChanges() {
        PreviewRotationProjectionResponse preview = previewUseCase.execute(
                orgId, draftId, null, null, adminUserId, "ADMINISTRADOR"
        );
        String capturedFingerprint = preview.previewFingerprintHex();

        // Alteración externa en caliente: se suscribe el Colaborador B a la misma semana sin modificar schedule_drafts
        EmployeeRotationSubscription subB = new EmployeeRotationSubscription(
                UUID.randomUUID(), orgId, siteAId, empBId, patternId,
                weekStart, 0, weekStart, null, null, true, adminUserId, null, null
        );
        subscriptionRepository.save(subB);

        // Intento de aplicar con la huella antigua y versión 1
        assertThatThrownBy(() -> txTemplate.execute(status ->
                applyUseCase.execute(
                        orgId,
                        draftId,
                        siteAId,
                        weekStart,
                        1L,
                        capturedFingerprint,
                        adminUserId,
                        "ADMINISTRADOR"
                )
        )).isInstanceOf(ProposalFingerprintMismatchException.class)
          .hasMessageContaining("obsoleta");

        // El borrador debe conservar versión 1 y 1 solo turno manual
        Long currentLockVersion = jdbc.queryForObject(
                "SELECT lock_version FROM schedule_drafts WHERE organization_id = ? AND id = ?",
                Long.class, orgId, draftId
        );
        assertThat(currentLockVersion).isEqualTo(1L);
    }

    @Test
    @Order(4)
    @DisplayName("4. Rechazo con 409 cuando expectedDraftLockVersion es obsoleta")
    void testApplyRejectsOutdatedDraftVersion() {
        PreviewRotationProjectionResponse preview = previewUseCase.execute(
                orgId, draftId, null, null, adminUserId, "ADMINISTRADOR"
        );

        assertThatThrownBy(() -> txTemplate.execute(status ->
                applyUseCase.execute(
                        orgId,
                        draftId,
                        siteAId,
                        weekStart,
                        999L, // Versión obsoleta
                        preview.previewFingerprintHex(),
                        adminUserId,
                        "ADMINISTRADOR"
                )
        )).isInstanceOf(DraftOutdatedException.class)
          .hasMessageContaining("modificado por otro proceso");
    }

    @Test
    @Order(5)
    @DisplayName("5. Aislamiento por sede: supervisor sin autorización en Sede A es rechazado con SiteAccessDeniedException")
    void testSiteIsolationBlocksUnauthorizedSupervisor() {
        // supervisorUserId solo tiene scope en siteBId, no en siteAId
        assertThatThrownBy(() -> previewUseCase.execute(
                orgId, draftId, null, null, supervisorUserId, "SUPERVISOR"
        )).isInstanceOf(SiteAccessDeniedException.class)
          .hasMessageContaining("no tiene autorización para acceder a la sede");
    }

    @Test
    @Order(6)
    @DisplayName("6. Integración de Idempotency-Key: repetición con la misma clave devuelve Replay idéntico sin duplicar turnos")
    void testApplyIdempotencyReplay() {
        PreviewRotationProjectionResponse preview = previewUseCase.execute(
                orgId, draftId, null, null, adminUserId, "ADMINISTRADOR"
        );

        UUID idempotencyKey = UUID.randomUUID();
        String canonicalPayload = ApplyRotationProjectionIdempotentCommand.buildCanonicalPayload(
                draftId, 1L, preview.previewFingerprintHex()
        );

        ApplyRotationProjectionIdempotentCommand cmd1 = new ApplyRotationProjectionIdempotentCommand(
                orgId, adminUserId, idempotencyKey, canonicalPayload, objectMapper
        );

        // Primer envío -> Proceed
        BusinessIdempotencyResult<ScheduleDraftDetailResponse> res1 = txTemplate.execute(status ->
                idempotentExecutor.execute(cmd1, () -> applyUseCase.execute(
                        orgId, draftId, siteAId, weekStart, 1L, preview.previewFingerprintHex(), adminUserId, "ADMINISTRADOR"
                ))
        );

        assertThat(res1).isInstanceOf(BusinessIdempotencyResult.Proceed.class);

        // Segundo envío idéntico con la misma idempotencyKey -> Replay
        ApplyRotationProjectionIdempotentCommand cmd2 = new ApplyRotationProjectionIdempotentCommand(
                orgId, adminUserId, idempotencyKey, canonicalPayload, objectMapper
        );

        BusinessIdempotencyResult<ScheduleDraftDetailResponse> res2 = txTemplate.execute(status ->
                idempotentExecutor.execute(cmd2, () -> {
                    throw new AssertionError("El efecto no debe volver a ejecutarse en un replay");
                })
        );

        assertThat(res2).isInstanceOf(BusinessIdempotencyResult.Replay.class);

        // Verificar que en base de datos el borrador tiene 5 asignaciones y lock_version 2, sin duplicaciones
        Integer totalAssignments = jdbc.queryForObject(
                "SELECT COUNT(*) FROM draft_assignments WHERE organization_id = ? AND draft_id = ?",
                Integer.class, orgId, draftId
        );
        assertThat(totalAssignments).isEqualTo(5);
    }

    @Test
    @Order(7)
    @DisplayName("7. Rechazo con 409 RotationProjectionBlockedException cuando la propuesta recalculada bajo el candado tiene errores bloqueantes")
    void testApplyRejectsWhenProposalHasBlockingErrorsUnderLock() {
        PreviewRotationProjectionResponse preview = previewUseCase.execute(
                orgId, draftId, null, null, adminUserId, "ADMINISTRADOR"
        );
        String capturedFingerprint = preview.previewFingerprintHex();

        // Se inserta una indisponibilidad sobrevenida bajo el horario de empA que genera EMPLOYEE_UNAVAILABLE
        UUID unavailabilityId = UUID.randomUUID();
        OffsetDateTime unavStart = weekStart.atTime(8, 0).atOffset(ZoneOffset.UTC);
        OffsetDateTime unavEnd = weekStart.atTime(18, 0).atOffset(ZoneOffset.UTC);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        jdbc.update(
                """
                INSERT INTO employee_unavailabilities (
                    organization_id, id, employee_id, starts_at, ends_at, reason_code,
                    restricted_note, created_by_user_id, created_at, updated_at, lock_version
                ) VALUES (?, ?, ?, ?, ?, 'MEDICO', 'Incapacidad médica sobrevenida', ?, ?, ?, 1)
                """,
                orgId, unavailabilityId, empAId, unavStart, unavEnd, adminUserId, now, now
        );

        try {
            assertThatThrownBy(() -> txTemplate.execute(status ->
                    applyUseCase.execute(
                            orgId,
                            draftId,
                            siteAId,
                            weekStart,
                            1L,
                            capturedFingerprint,
                            adminUserId,
                            "ADMINISTRADOR"
                    )
            )).isInstanceOf(com.turnoshift.rotation.domain.RotationProjectionBlockedException.class)
              .satisfies(ex -> {
                  var blockedEx = (com.turnoshift.rotation.domain.RotationProjectionBlockedException) ex;
                  assertThat(blockedEx.getBlockingErrors()).isNotEmpty();
                  assertThat(blockedEx.getBlockingErrors().stream()
                          .anyMatch(err -> err.code().name().equals("EMPLOYEE_UNAVAILABLE"))).isTrue();
              });

            // El borrador debe conservar versión 1 y no haberse insertado ningún turno proyectado
            Long currentLockVersion = jdbc.queryForObject(
                    "SELECT lock_version FROM schedule_drafts WHERE organization_id = ? AND id = ?",
                    Long.class, orgId, draftId
            );
            assertThat(currentLockVersion).isEqualTo(1L);

            Integer assignmentsCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM draft_assignments WHERE organization_id = ? AND draft_id = ? AND origin = 'ROTATION'",
                    Integer.class, orgId, draftId
            );
            assertThat(assignmentsCount).isEqualTo(0);
        } finally {
            jdbc.update("DELETE FROM employee_unavailabilities WHERE organization_id = ? AND id = ?", orgId, unavailabilityId);
        }
    }

    @Test
    @Order(8)
    @DisplayName("8. Recorrido aislado completo: Catálogo → Suscripción → Previsualización → Aplicación con conservación de turno MANUAL y pausas")
    void testIsolatedFullFlowCatalogSubscriptionPreviewApply() {
        // A. Catálogo: Crear un ciclo 3x2 (5 días) con turno nocturno y pausa intrajornada
        List<RotationPatternDayDto> dayDtos = new ArrayList<>();
        dayDtos.add(new RotationPatternDayDto(null, 0, true, LocalTime.of(7, 0), 0, LocalTime.of(15, 0), 480, posId,
                List.of(new RotationPatternDayBreakDto(null, "Almuerzo", 180, 30, true, true))));
        dayDtos.add(new RotationPatternDayDto(null, 1, true, LocalTime.of(22, 0), 1, LocalTime.of(6, 0), 480, posId,
                List.of(new RotationPatternDayBreakDto(null, "Pausa Nocturna", 120, 30, true, true))));
        dayDtos.add(new RotationPatternDayDto(null, 2, true, LocalTime.of(22, 0), 1, LocalTime.of(6, 0), 480, posId, List.of()));
        dayDtos.add(new RotationPatternDayDto(null, 3, false, null, 0, null, 0, null, List.of()));
        dayDtos.add(new RotationPatternDayDto(null, 4, false, null, 0, null, 0, null, List.of()));

        RotationPattern createdPattern = createPatternUseCase.execute(
                orgId,
                siteAId,
                adminUserId,
                "Ciclo 3x2 Nocturno",
                "Patrón rotativo con turno nocturno y pausas relativas",
                5,
                dayDtos
        );
        assertThat(createdPattern.id()).isNotNull();

        // B. Suscripción: Suscribir a empB al nuevo patrón con fecha de anclaje igual a la semana
        EmployeeRotationSubscription createdSub = createSubscriptionUseCase.execute(
                orgId,
                siteAId,
                empBId,
                createdPattern.id(),
                weekStart,
                0, // sin desfase
                weekStart,
                null, // vigencia indefinida
                null,
                adminUserId
        );
        assertThat(createdSub.id()).isNotNull();

        // C. Previsualización: Ejecutar preview para el borrador que ya tiene el turno manual de empA
        PreviewRotationProjectionResponse preview = previewUseCase.execute(
                orgId,
                draftId,
                siteAId,
                weekStart,
                adminUserId,
                "ADMINISTRADOR"
        );

        assertThat(preview.canApply()).isTrue();
        assertThat(preview.preservedCount()).isEqualTo(1); // El turno manual
        assertThat(preview.projectedCount()).isGreaterThanOrEqualTo(3);
        assertThat(preview.previewFingerprintHex()).isNotBlank();

        // Verificar que los preservados contienen el turno manual
        assertThat(preview.preservedShifts()).hasSize(1);
        assertThat(preview.preservedShifts().get(0).origin()).isEqualTo("MANUAL");
        assertThat(preview.preservedShifts().get(0).employeeId()).isEqualTo(empAId);

        // Verificar que los proyectados contienen turnos para empB con sus pausas
        boolean hasNightShift = preview.proposedShifts().stream()
                .anyMatch(s -> s.employeeId().equals(empBId) && s.plannedBreaks().stream()
                        .anyMatch(b -> "Pausa Nocturna".equals(b.breakType())));
        assertThat(hasNightShift).isTrue();

        // D. Aplicación: Aplicar la propuesta sobre el borrador
        ScheduleDraftDetailResponse applyResponse = txTemplate.execute(status ->
                applyUseCase.execute(
                        orgId,
                        draftId,
                        siteAId,
                        weekStart,
                        preview.draftLockVersion(),
                        preview.previewFingerprintHex(),
                        adminUserId,
                        "ADMINISTRADOR"
                )
        );

        assertThat(applyResponse).isNotNull();
        assertThat(applyResponse.id()).isEqualTo(draftId);

        // Comprobación directa en base de datos:
        // 1. Turno manual conservado intacto con origin = 'MANUAL'
        String manualOrigin = jdbc.queryForObject(
                "SELECT origin FROM draft_assignments WHERE organization_id = ? AND id = ?",
                String.class, orgId, manualAssignmentId
        );
        assertThat(manualOrigin).isEqualTo("MANUAL");

        // 2. Turnos proyectados insertados con origin = 'ROTATION'
        List<String> origins = jdbc.queryForList(
                "SELECT origin FROM draft_assignments WHERE organization_id = ? AND draft_id = ? AND id <> ?",
                String.class, orgId, draftId, manualAssignmentId
        );
        assertThat(origins).isNotEmpty();
        assertThat(origins).allMatch(o -> "ROTATION".equals(o));

        // 3. Pausas proyectadas insertadas en draft_assignment_breaks
        Integer breaksCount = jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM draft_assignment_breaks b
                JOIN draft_assignments a ON b.organization_id = a.organization_id AND b.draft_assignment_id = a.id
                WHERE b.organization_id = ? AND a.draft_id = ? AND a.origin = 'ROTATION'
                """,
                Integer.class, orgId, draftId
        );
        assertThat(breaksCount).isGreaterThanOrEqualTo(2);
    }
}
