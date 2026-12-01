package com.turnoshift.persistence;

import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.PlannedBreak;
import com.turnoshift.schedule.domain.ScheduleConcurrentModificationException;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.infrastructure.persistence.JdbcScheduleDraftRepository;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pruebas de integración reales contra SQL Server en base de datos aislada (turnoshift_test_b7).
 *
 * <p>Verifica la Entrega 7.1:
 * <ul>
 *   <li>Migración Flyway V43 limpia y correcta, admitiendo 'ASSISTED' en draft_assignments.origin.</li>
 *   <li>Conservación estricta de valores predeterminados y orígenes existentes ('MANUAL', 'ROTATION', 'TEMPLATE', 'COPIED').</li>
 *   <li>Rechazo de orígenes no autorizados por la restricción CHECK chk_draft_assignments_origin.</li>
 *   <li>Persistencia y recarga atómica de asignaciones asistidas con origin = 'ASSISTED' y sus pausas intrajornada.</li>
 *   <li>Conservación íntegra de los datos y orígenes de turnos preexistentes en el borrador (PRESERVE_EXISTING).</li>
 *   <li>Control de concurrencia optimista del borrador: rechazo estricto si lock_version está desactualizada.</li>
 * </ul>
 */
@DisplayName("IT Real SQL Server: Bloque 7.1 (V43) — Asignaciones Asistidas, Pausas, Origin y Control de Versión")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AssistedAssignmentPersistenceSqlServerIT {

    private static final String TEST_DB_NAME = "turnoshift_test_b7";
    private static String dbUrl;
    private static String dbUser;
    private static String dbPass;
    private static JdbcTemplate jdbc;
    private static JdbcScheduleDraftRepository draftRepository;

    // Fixtures de prueba
    private UUID orgId;
    private UUID siteId;
    private UUID posId;
    private UUID empAId;
    private UUID empBId;
    private UUID userId;
    private UUID scheduleId;
    private UUID draftId;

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

        // Crear base de datos aislada turnoshift_test_b7 conectando a master
        String masterUrl = "jdbc:sqlserver://127.0.0.1:11433;databaseName=master;encrypt=false";
        try (Connection conn = DriverManager.getConnection(masterUrl, dbUser, dbPass);
             Statement stmt = conn.createStatement()) {
            stmt.execute("IF DB_ID('" + TEST_DB_NAME + "') IS NOT NULL ALTER DATABASE " + TEST_DB_NAME + " SET SINGLE_USER WITH ROLLBACK IMMEDIATE;");
            stmt.execute("IF DB_ID('" + TEST_DB_NAME + "') IS NOT NULL DROP DATABASE " + TEST_DB_NAME + ";");
            stmt.execute("CREATE DATABASE " + TEST_DB_NAME + ";");
        }

        dbUrl = "jdbc:sqlserver://127.0.0.1:11433;databaseName=" + TEST_DB_NAME + ";encrypt=false";

        // Ejecutar Flyway sobre la base de pruebas aislada
        Flyway flyway = Flyway.configure()
                .dataSource(dbUrl, dbUser, dbPass)
                .locations("classpath:db/migration")
                .cleanDisabled(true)
                .load();

        MigrateResult result = flyway.migrate();
        assertThat(result.success).as("Flyway migrate debe ser exitoso").isTrue();

        String currentVersion = flyway.info().current() != null
                ? flyway.info().current().getVersion().getVersion()
                : result.targetSchemaVersion;

        assertThat(Integer.parseInt(currentVersion))
                .as("El esquema debe estar al menos en la versión 43")
                .isGreaterThanOrEqualTo(43);

        DriverManagerDataSource dataSource = new DriverManagerDataSource(dbUrl, dbUser, dbPass);
        dataSource.setDriverClassName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
        jdbc = new JdbcTemplate(dataSource);
        draftRepository = new JdbcScheduleDraftRepository(jdbc);

        verifyTestDatabaseSafety();
    }

    private static void verifyTestDatabaseSafety() {
        if (jdbc != null) {
            String currentDb = jdbc.queryForObject("SELECT DB_NAME()", String.class);
            if (!TEST_DB_NAME.equalsIgnoreCase(currentDb)) {
                throw new IllegalStateException(
                        "¡ERROR DE SEGURIDAD! La base de datos actual es '" + currentDb + "', se esperaba estrictamente '" + TEST_DB_NAME + "'"
                );
            }
        }
    }

    @BeforeEach
    void setUpTestData() {
        verifyTestDatabaseSafety();

        orgId = UUID.randomUUID();
        siteId = UUID.randomUUID();
        posId = UUID.randomUUID();
        empAId = UUID.randomUUID();
        empBId = UUID.randomUUID();
        userId = UUID.randomUUID();
        scheduleId = UUID.randomUUID();
        draftId = UUID.randomUUID();

        // 1. Organización
        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org Test Bloque 7', 'ACTIVA', 'Europe/Madrid', 100, 10);
                """, orgId, "ORG" + orgId.toString().substring(0, 6).toUpperCase());

        // 2. Sede
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, 'SITE-A', 'Sede Principal Test', 1);
                """, siteId, orgId);

        // 3. Puesto
        jdbc.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, 'POS-AUX', 'Auxiliar de Operaciones', 1);
                """, posId, orgId);

        // 4. Empleados
        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Colaborador A', ?, ?, 1);
                """, empAId, orgId, "EMP-A-" + orgId.toString().substring(0, 6).toUpperCase(), posId, siteId);

        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Colaborador B', ?, ?, 1);
                """, empBId, orgId, "EMP-B-" + orgId.toString().substring(0, 6).toUpperCase(), posId, siteId);

        // 5. Usuario
        String email = "admin." + orgId.toString().substring(0, 8) + "@test.com";
        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, password_hash, role_code, is_active, employee_id)
                VALUES (?, ?, ?, ?, 'Admin Test', 'hash_test', 'ADMINISTRADOR', 1, ?);
                """, userId, orgId, email, email.toLowerCase(), empAId);

        // 6. Horario semanal y borrador con lock_version = 0
        LocalDate weekStart = LocalDate.of(2026, 11, 23); // Lunes
        jdbc.update("""
                INSERT INTO schedules (id, organization_id, site_id, week_start)
                VALUES (?, ?, ?, ?);
                """, scheduleId, orgId, siteId, weekStart);

        jdbc.update("""
                INSERT INTO schedule_drafts (id, organization_id, schedule_id, created_by_user_id, status, lock_version)
                VALUES (?, ?, ?, ?, 'BORRADOR', 0);
                """, draftId, orgId, scheduleId, userId);
    }

    @Test
    @Order(1)
    @DisplayName("V43 CHECK chk_draft_assignments_origin: admite 'ASSISTED', valores previos y rechaza inválidos")
    void testOriginCheckConstraintWithAssisted() {
        OffsetDateTime startsAt = OffsetDateTime.of(2026, 11, 23, 8, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime endsAt = OffsetDateTime.of(2026, 11, 23, 16, 0, 0, 0, ZoneOffset.UTC);

        // A. Inserción legacy sin columna origin: recibe 'MANUAL' por defecto
        UUID idManualDef = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO draft_assignments (
                    id, organization_id, schedule_id, draft_id, employee_id, position_id, starts_at, ends_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?);
                """, idManualDef, orgId, scheduleId, draftId, empAId, posId, startsAt, endsAt);

        String originDef = jdbc.queryForObject("SELECT origin FROM draft_assignments WHERE id = ?", String.class, idManualDef);
        assertThat(originDef).isEqualTo("MANUAL");

        // B. Inserción con origin = 'ASSISTED' (V43)
        UUID idAssisted = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO draft_assignments (
                    id, organization_id, schedule_id, draft_id, employee_id, position_id, starts_at, ends_at, origin
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'ASSISTED');
                """, idAssisted, orgId, scheduleId, draftId, empBId, posId, startsAt, endsAt);

        String originAssisted = jdbc.queryForObject("SELECT origin FROM draft_assignments WHERE id = ?", String.class, idAssisted);
        assertThat(originAssisted).isEqualTo("ASSISTED");

        // C. Inserción con origin = 'ROTATION' (V42)
        UUID idRotation = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO draft_assignments (
                    id, organization_id, schedule_id, draft_id, employee_id, position_id, starts_at, ends_at, origin
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'ROTATION');
                """, idRotation, orgId, scheduleId, draftId, empBId, posId, startsAt.plusDays(1), endsAt.plusDays(1));

        String originRotation = jdbc.queryForObject("SELECT origin FROM draft_assignments WHERE id = ?", String.class, idRotation);
        assertThat(originRotation).isEqualTo("ROTATION");

        // D. Inserción con origin inválido: rechazado por CHECK chk_draft_assignments_origin
        UUID idInvalid = UUID.randomUUID();
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO draft_assignments (
                    id, organization_id, schedule_id, draft_id, employee_id, position_id, starts_at, ends_at, origin
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'INVALID_ORIGIN');
                """, idInvalid, orgId, scheduleId, draftId, empAId, posId, startsAt, endsAt))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_draft_assignments_origin");
    }

    @Test
    @Order(2)
    @DisplayName("insertAssistedAssignments guarda turno con origin = 'ASSISTED' y sus pausas, preservando turnos existentes")
    void testInsertAssistedAssignmentsWithBreaksAndPreserveExisting() {
        Instant shiftStartA = Instant.parse("2026-11-23T08:00:00Z");
        Instant shiftEndA = Instant.parse("2026-11-23T16:00:00Z");

        // 1. Insertar turno manual preexistente para Colaborador A
        UUID manualId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO draft_assignments (
                    id, organization_id, schedule_id, draft_id, employee_id, position_id, starts_at, ends_at, origin
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'MANUAL');
                """, manualId, orgId, scheduleId, draftId, empAId, posId,
                OffsetDateTime.ofInstant(shiftStartA, ZoneOffset.UTC),
                OffsetDateTime.ofInstant(shiftEndA, ZoneOffset.UTC));

        // 2. Preparar turno asistido para Colaborador B con 2 pausas intrajornada
        UUID assistedId = UUID.randomUUID();
        Instant shiftStartB = Instant.parse("2026-11-23T09:00:00Z");
        Instant shiftEndB = Instant.parse("2026-11-23T17:30:00Z");
        ShiftInterval intervalB = ShiftInterval.of(shiftStartB, shiftEndB);

        PlannedBreak break1 = new PlannedBreak(
                UUID.randomUUID(),
                "ALMUERZO",
                Instant.parse("2026-11-23T13:00:00Z"),
                Instant.parse("2026-11-23T13:30:00Z"),
                false, // isComputable = false
                true   // reducesCoverage = true
        );

        PlannedBreak break2 = new PlannedBreak(
                UUID.randomUUID(),
                "DESCANSO_PANTALLA",
                Instant.parse("2026-11-23T15:30:00Z"),
                Instant.parse("2026-11-23T15:45:00Z"),
                true,  // isComputable = true
                false  // reducesCoverage = false
        );

        DraftAssignment assistedAssignment = new DraftAssignment(
                assistedId,
                orgId,
                scheduleId,
                draftId,
                null,
                null,
                empBId,
                posId,
                intervalB,
                Instant.now(),
                Instant.now(),
                List.of(break1, break2),
                "ASSISTED"
        );

        // 3. Ejecutar insertAssistedAssignments con expectedDraftLockVersion = 0
        draftRepository.insertAssistedAssignments(orgId, draftId, List.of(assistedAssignment), 0L);

        // 4. Verificar que la versión de bloqueo del borrador se incrementó a 1
        Long currentLockVersion = jdbc.queryForObject(
                "SELECT lock_version FROM schedule_drafts WHERE id = ?",
                Long.class, draftId
        );
        assertThat(currentLockVersion).isEqualTo(1L);

        // 5. Recargar asignaciones del borrador y verificar integridad completa
        List<DraftAssignment> reloadedAssignments = draftRepository.findAssignmentsByDraftId(orgId, draftId);
        assertThat(reloadedAssignments).hasSize(2);

        // Turno manual preexistente: conserva origin 'MANUAL', sin pausas
        DraftAssignment reloadedManual = reloadedAssignments.stream()
                .filter(a -> a.id().equals(manualId))
                .findFirst()
                .orElseThrow();
        assertThat(reloadedManual.employeeId()).isEqualTo(empAId);
        assertThat(reloadedManual.origin()).isEqualTo("MANUAL");
        assertThat(reloadedManual.startsAt()).isEqualTo(shiftStartA);
        assertThat(reloadedManual.endsAt()).isEqualTo(shiftEndA);
        assertThat(reloadedManual.plannedBreaks()).isEmpty();

        // Turno asistido: asignado con origin 'ASSISTED' y sus 2 pausas recargadas
        DraftAssignment reloadedAssisted = reloadedAssignments.stream()
                .filter(a -> a.id().equals(assistedId))
                .findFirst()
                .orElseThrow();
        assertThat(reloadedAssisted.employeeId()).isEqualTo(empBId);
        assertThat(reloadedAssisted.origin()).isEqualTo("ASSISTED");
        assertThat(reloadedAssisted.startsAt()).isEqualTo(shiftStartB);
        assertThat(reloadedAssisted.endsAt()).isEqualTo(shiftEndB);
        assertThat(reloadedAssisted.plannedBreaks()).hasSize(2);

        PlannedBreak reloadedBreak1 = reloadedAssisted.plannedBreaks().stream()
                .filter(b -> b.breakType().equals("ALMUERZO"))
                .findFirst()
                .orElseThrow();
        assertThat(reloadedBreak1.breakStart()).isEqualTo(Instant.parse("2026-11-23T13:00:00Z"));
        assertThat(reloadedBreak1.breakEnd()).isEqualTo(Instant.parse("2026-11-23T13:30:00Z"));
        assertThat(reloadedBreak1.isComputable()).isFalse();
        assertThat(reloadedBreak1.reducesCoverage()).isTrue();

        PlannedBreak reloadedBreak2 = reloadedAssisted.plannedBreaks().stream()
                .filter(b -> b.breakType().equals("DESCANSO_PANTALLA"))
                .findFirst()
                .orElseThrow();
        assertThat(reloadedBreak2.breakStart()).isEqualTo(Instant.parse("2026-11-23T15:30:00Z"));
        assertThat(reloadedBreak2.breakEnd()).isEqualTo(Instant.parse("2026-11-23T15:45:00Z"));
        assertThat(reloadedBreak2.isComputable()).isTrue();
        assertThat(reloadedBreak2.reducesCoverage()).isFalse();
    }

    @Test
    @Order(3)
    @DisplayName("insertAssistedAssignments rechaza la inserción si lock_version está desactualizada")
    void testRejectInsertionOnOutdatedLockVersion() {
        // El borrador se inicializa en setUpTestData con lock_version = 0.
        // Lo incrementamos manualmente a 5 para simular que otro proceso lo modificó concurrentemente.
        jdbc.update("UPDATE schedule_drafts SET lock_version = 5 WHERE id = ?", draftId);

        UUID assignmentId = UUID.randomUUID();
        ShiftInterval interval = ShiftInterval.of(
                Instant.parse("2026-11-24T08:00:00Z"),
                Instant.parse("2026-11-24T16:00:00Z")
        );
        DraftAssignment assignment = new DraftAssignment(
                assignmentId,
                orgId,
                scheduleId,
                draftId,
                null,
                null,
                empAId,
                posId,
                interval,
                Instant.now(),
                Instant.now(),
                List.of(),
                "ASSISTED"
        );

        // Se intenta aplicar esperando lock_version = 4 (desactualizada)
        assertThatThrownBy(() -> draftRepository.insertAssistedAssignments(orgId, draftId, List.of(assignment), 4L))
                .isInstanceOf(ScheduleConcurrentModificationException.class)
                .hasMessageContaining("lock_version esperada 4, actual 5");

        // Verificar que la asignación no se insertó en la base de datos
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM draft_assignments WHERE id = ?",
                Integer.class, assignmentId
        );
        assertThat(count).isEqualTo(0);

        // Verificar que lock_version permanece intacta en 5
        Long currentLockVersion = jdbc.queryForObject(
                "SELECT lock_version FROM schedule_drafts WHERE id = ?",
                Long.class, draftId
        );
        assertThat(currentLockVersion).isEqualTo(5L);
    }
}
