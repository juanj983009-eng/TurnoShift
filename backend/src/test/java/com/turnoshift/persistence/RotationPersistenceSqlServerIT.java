package com.turnoshift.persistence;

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
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pruebas de integración reales contra SQL Server en base de datos aislada (turnoshift_test_b6).
 *
 * <p>Verifica la Entrega 6.1:
 * <ul>
 *   <li>Migración Flyway V42 limpia y correcta.</li>
 *   <li>Existencia de tablas: rotation_patterns, rotation_pattern_days, rotation_pattern_day_breaks, employee_rotation_subscriptions.</li>
 *   <li>Ciclo de rotación con turnos diurnos, nocturnos (end_day_offset = 1), días de descanso y pausas relativas.</li>
 *   <li>Suscripción de colaboradores con fecha de anclaje, desfase y vigencia.</li>
 *   <li>Rechazo estricto de vigencia inválida (valid_until &lt; valid_from) y desfase negativo.</li>
 *   <li>Rechazo de incoherencias en días laborables vs descanso (chk_rpd_work_day_coherence).</li>
 *   <li>Integridad foránea compuesta: rechazo estricto de cruces entre organizaciones distintas.</li>
 *   <li>Eliminación en cascada de días y pausas al eliminar un patrón.</li>
 *   <li>Retrocompatibilidad de draft_assignments.origin con valor predeterminado 'MANUAL' y valores admitidos por CHECK.</li>
 * </ul>
 */
@DisplayName("IT Real SQL Server: Bloque 6 (V42) — Patrones, Días de Trabajo/Descanso, Pausas, Suscripciones y Origin")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class RotationPersistenceSqlServerIT {

    private static final String TEST_DB_NAME = "turnoshift_test_b6";
    private static String dbUrl;
    private static String dbUser;
    private static String dbPass;
    private static JdbcTemplate jdbc;

    // Fixtures de prueba por test
    private UUID orgId;
    private UUID siteAId;
    private UUID siteBId;
    private UUID posId;
    private UUID empAId;
    private UUID empBId;
    private UUID userId;
    private UUID patternId;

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

        // Crear base de datos aislada turnoshift_test_b6 conectando a master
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
                .as("El esquema debe estar al menos en la versión 42")
                .isGreaterThanOrEqualTo(42);

        DriverManagerDataSource dataSource = new DriverManagerDataSource(dbUrl, dbUser, dbPass);
        dataSource.setDriverClassName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
        jdbc = new JdbcTemplate(dataSource);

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
        siteAId = UUID.randomUUID();
        siteBId = UUID.randomUUID();
        posId = UUID.randomUUID();
        empAId = UUID.randomUUID();
        empBId = UUID.randomUUID();
        userId = UUID.randomUUID();
        patternId = UUID.randomUUID();

        // 1. Organización
        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org B6 Test', 'ACTIVA', 'America/Bogota', 50, 10);
                """, orgId, "ORG-" + orgId.toString().substring(0, 8).toUpperCase());

        // 2. Sedes A y B
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, 'SITE-A', 'Sede Centro', 1);
                """, siteAId, orgId);

        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, 'SITE-B', 'Sede Norte', 1);
                """, siteBId, orgId);

        // 3. Puesto
        jdbc.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, 'CAJERO', 'Cajero Polivalente', 1);
                """, posId, orgId);

        // 4. Colaboradores y Usuario
        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Ana Empleada', ?, ?, 1);
                """, empAId, orgId, "EMP-A-" + orgId.toString().substring(0, 6).toUpperCase(), posId, siteAId);

        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Carlos Empleado', ?, ?, 1);
                """, empBId, orgId, "EMP-B-" + orgId.toString().substring(0, 6).toUpperCase(), posId, siteAId);

        String email = "admin." + orgId.toString().substring(0, 8) + "@test.com";
        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, password_hash, role_code, is_active, employee_id)
                VALUES (?, ?, ?, ?, 'Admin Test', 'hash_test', 'ADMINISTRADOR', 1, ?);
                """, userId, orgId, email, email.toLowerCase(), empAId);
    }

    @Test
    @Order(1)
    @DisplayName("1. Las tablas del Bloque 6 existen en INFORMATION_SCHEMA y esquema está en V42+")
    void testTablesExistInSchema() {
        Integer patternTableCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = 'rotation_patterns'",
                Integer.class
        );
        Integer daysTableCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = 'rotation_pattern_days'",
                Integer.class
        );
        Integer breaksTableCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = 'rotation_pattern_day_breaks'",
                Integer.class
        );
        Integer subsTableCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = 'employee_rotation_subscriptions'",
                Integer.class
        );

        assertThat(patternTableCount).isEqualTo(1);
        assertThat(daysTableCount).isEqualTo(1);
        assertThat(breaksTableCount).isEqualTo(1);
        assertThat(subsTableCount).isEqualTo(1);
    }

    @Test
    @Order(2)
    @DisplayName("2. Inserción de patrón con turnos diurnos, nocturnos (end_day_offset=1), pausas y descansos")
    void testCreateRotationPatternWithNightShiftAndBreaks() {
        // 1. Insertar patrón de 7 días
        jdbc.update("""
                INSERT INTO rotation_patterns (id, organization_id, site_id, name, description, cycle_length_days, is_active, created_by_user_id)
                VALUES (?, ?, ?, 'Patrón 5x2 Rotativo Semanal', 'Turnos combinados diurno/nocturno', 7, 1, ?);
                """, patternId, orgId, siteAId, userId);

        UUID day0Id = UUID.randomUUID();
        UUID day1Id = UUID.randomUUID();
        UUID day2Id = UUID.randomUUID();

        // 2. Día 0: Diurno (08:00 a 16:30, 510m brutos, end_day_offset = 0)
        jdbc.update("""
                INSERT INTO rotation_pattern_days (id, organization_id, pattern_id, day_index, is_work_day, start_time, end_day_offset, end_time, duration_minutes, position_id)
                VALUES (?, ?, ?, 0, 1, '08:00:00', 0, '16:30:00', 510, ?);
                """, day0Id, orgId, patternId, posId);

        // Pausa en Día 0 (+240m, 30m)
        UUID break0Id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO rotation_pattern_day_breaks (id, organization_id, pattern_day_id, break_type, start_offset_minutes, duration_minutes, is_computable, reduces_coverage)
                VALUES (?, ?, ?, 'DESCANSO_PRINCIPAL', 240, 30, 0, 1);
                """, break0Id, orgId, day0Id);

        // 3. Día 1: Nocturno con cruce de medianoche (22:00 a 06:00, 480m brutos, end_day_offset = 1)
        jdbc.update("""
                INSERT INTO rotation_pattern_days (id, organization_id, pattern_id, day_index, is_work_day, start_time, end_day_offset, end_time, duration_minutes, position_id)
                VALUES (?, ?, ?, 1, 1, '22:00:00', 1, '06:00:00', 480, ?);
                """, day1Id, orgId, patternId, posId);

        // Pausa en Día 1 (+240m, 45m - a las 02:00 del día siguiente)
        UUID break1Id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO rotation_pattern_day_breaks (id, organization_id, pattern_day_id, break_type, start_offset_minutes, duration_minutes, is_computable, reduces_coverage)
                VALUES (?, ?, ?, 'PAUSA_NOCTURNA', 240, 45, 1, 0);
                """, break1Id, orgId, day1Id);

        // 4. Día 2: Descanso (REST - is_work_day = 0)
        jdbc.update("""
                INSERT INTO rotation_pattern_days (id, organization_id, pattern_id, day_index, is_work_day, start_time, end_day_offset, end_time, duration_minutes, position_id)
                VALUES (?, ?, ?, 2, 0, NULL, 0, NULL, 0, NULL);
                """, day2Id, orgId, patternId);

        // Verificaciones
        Integer patternDaysCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM rotation_pattern_days WHERE pattern_id = ?",
                Integer.class, patternId
        );
        assertThat(patternDaysCount).isEqualTo(3);

        Integer breaksCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM rotation_pattern_day_breaks WHERE organization_id = ?",
                Integer.class, orgId
        );
        assertThat(breaksCount).isEqualTo(2);

        // Verificar recuperación de turno nocturno
        jdbc.query("""
                SELECT day_index, is_work_day, start_time, end_day_offset, end_time, duration_minutes
                FROM rotation_pattern_days WHERE id = ?
                """, (rs) -> {
            assertThat(rs.getInt("day_index")).isEqualTo(1);
            assertThat(rs.getBoolean("is_work_day")).isTrue();
            assertThat(rs.getString("start_time")).startsWith("22:00:00");
            assertThat(rs.getInt("end_day_offset")).isEqualTo(1);
            assertThat(rs.getString("end_time")).startsWith("06:00:00");
            assertThat(rs.getInt("duration_minutes")).isEqualTo(480);
        }, day1Id);
    }

    @Test
    @Order(3)
    @DisplayName("3. Restricción CHECK chk_rpd_work_day_coherence rechaza incongruencias entre laborable y descanso")
    void testCheckWorkDayCoherence() {
        jdbc.update("""
                INSERT INTO rotation_patterns (id, organization_id, site_id, name, description, cycle_length_days, is_active, created_by_user_id)
                VALUES (?, ?, ?, 'Patrón Test Coherencia', 'Test', 7, 1, ?);
                """, patternId, orgId, siteAId, userId);

        // Caso A: is_work_day = 1 pero con start_time NULL
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO rotation_pattern_days (id, organization_id, pattern_id, day_index, is_work_day, start_time, end_day_offset, end_time, duration_minutes, position_id)
                VALUES (?, ?, ?, 0, 1, NULL, 0, '16:00:00', 480, ?);
                """, UUID.randomUUID(), orgId, patternId, posId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_rpd_work_day_coherence");

        // Caso B: is_work_day = 0 pero con start_time no nulo
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO rotation_pattern_days (id, organization_id, pattern_id, day_index, is_work_day, start_time, end_day_offset, end_time, duration_minutes, position_id)
                VALUES (?, ?, ?, 1, 0, '08:00:00', 0, NULL, 0, NULL);
                """, UUID.randomUUID(), orgId, patternId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_rpd_work_day_coherence");
    }

    @Test
    @Order(4)
    @DisplayName("4. Suscripción válida de colaborador con anclaje, desfase y vigencia")
    void testEmployeeRotationSubscriptionValid() {
        jdbc.update("""
                INSERT INTO rotation_patterns (id, organization_id, site_id, name, description, cycle_length_days, is_active, created_by_user_id)
                VALUES (?, ?, ?, 'Patrón Suscripción Test', 'Test', 7, 1, ?);
                """, patternId, orgId, siteAId, userId);

        UUID subId = UUID.randomUUID();
        LocalDate anchor = LocalDate.of(2026, 11, 2);
        LocalDate validFrom = LocalDate.of(2026, 11, 1);
        LocalDate validUntil = LocalDate.of(2026, 12, 31);

        jdbc.update("""
                INSERT INTO employee_rotation_subscriptions (
                    id, organization_id, site_id, employee_id, pattern_id,
                    anchor_date, phase_offset_days, valid_from, valid_until,
                    custom_position_id, is_active, created_by_user_id
                ) VALUES (?, ?, ?, ?, ?, ?, 2, ?, ?, ?, 1, ?);
                """, subId, orgId, siteAId, empAId, patternId, anchor, validFrom, validUntil, posId, userId);

        jdbc.query("""
                SELECT site_id, employee_id, pattern_id, phase_offset_days, valid_from, valid_until, is_active
                FROM employee_rotation_subscriptions WHERE id = ?
                """, (rs) -> {
            assertThat(UUID.fromString(rs.getString("site_id"))).isEqualTo(siteAId);
            assertThat(UUID.fromString(rs.getString("employee_id"))).isEqualTo(empAId);
            assertThat(UUID.fromString(rs.getString("pattern_id"))).isEqualTo(patternId);
            assertThat(rs.getInt("phase_offset_days")).isEqualTo(2);
            assertThat(rs.getDate("valid_from").toLocalDate()).isEqualTo(validFrom);
            assertThat(rs.getDate("valid_until").toLocalDate()).isEqualTo(validUntil);
            assertThat(rs.getBoolean("is_active")).isTrue();
        }, subId);
    }

    @Test
    @Order(5)
    @DisplayName("5. Rechazo estricto de vigencia inválida (valid_until < valid_from) y desfase negativo")
    void testRejectionOfInvalidValidityAndOffset() {
        jdbc.update("""
                INSERT INTO rotation_patterns (id, organization_id, site_id, name, description, cycle_length_days, is_active, created_by_user_id)
                VALUES (?, ?, ?, 'Patrón Checks Test', 'Test', 7, 1, ?);
                """, patternId, orgId, siteAId, userId);

        // A. valid_until < valid_from
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO employee_rotation_subscriptions (
                    id, organization_id, site_id, employee_id, pattern_id,
                    anchor_date, phase_offset_days, valid_from, valid_until, created_by_user_id
                ) VALUES (?, ?, ?, ?, ?, '2026-11-02', 0, '2026-11-10', '2026-11-05', ?);
                """, UUID.randomUUID(), orgId, siteAId, empAId, patternId, userId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_emp_rot_sub_validity");

        // B. phase_offset_days < 0
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO employee_rotation_subscriptions (
                    id, organization_id, site_id, employee_id, pattern_id,
                    anchor_date, phase_offset_days, valid_from, valid_until, created_by_user_id
                ) VALUES (?, ?, ?, ?, ?, '2026-11-02', -1, '2026-11-01', NULL, ?);
                """, UUID.randomUUID(), orgId, siteAId, empAId, patternId, userId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_emp_rot_sub_phase_offset");
    }

    @Test
    @Order(6)
    @DisplayName("6. Integridad multitenant: rechazo de referencias foráneas cruzadas entre organizaciones")
    void testRejectionOfCrossOrganizationReferences() {
        // Crear Org B
        UUID orgBId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org B Foreign Test', 'ACTIVA', 'America/Bogota', 50, 10);
                """, orgBId, "ORG-B-" + orgBId.toString().substring(0, 6).toUpperCase());

        UUID siteBInOrgB = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, 'SITE-B2', 'Sede B2', 1);
                """, siteBInOrgB, orgBId);

        // Usuario en Org B
        UUID userInOrgB = UUID.randomUUID();
        String emailB = "admin.b." + orgBId.toString().substring(0, 6) + "@test.com";
        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, password_hash, role_code, is_active)
                VALUES (?, ?, ?, ?, 'Admin B', 'hash', 'ADMINISTRADOR', 1);
                """, userInOrgB, orgBId, emailB, emailB.toLowerCase());

        // Patrón en Org B
        UUID patternInOrgB = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO rotation_patterns (id, organization_id, site_id, name, description, cycle_length_days, is_active, created_by_user_id)
                VALUES (?, ?, ?, 'Patrón Org B', 'Test', 7, 1, ?);
                """, patternInOrgB, orgBId, siteBInOrgB, userInOrgB);

        // Intentar suscribir colaborador de Org A a un patrón de Org B (con organization_id = Org A)
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO employee_rotation_subscriptions (
                    id, organization_id, site_id, employee_id, pattern_id,
                    anchor_date, phase_offset_days, valid_from, valid_until, created_by_user_id
                ) VALUES (?, ?, ?, ?, ?, '2026-11-02', 0, '2026-11-01', NULL, ?);
                """, UUID.randomUUID(), orgId, siteAId, empAId, patternInOrgB, userId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_emp_rot_sub_pattern");

        // Intentar asociar colaborador de Org A a sede de Org B
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO employee_rotation_subscriptions (
                    id, organization_id, site_id, employee_id, pattern_id,
                    anchor_date, phase_offset_days, valid_from, valid_until, created_by_user_id
                ) VALUES (?, ?, ?, ?, ?, '2026-11-02', 0, '2026-11-01', NULL, ?);
                """, UUID.randomUUID(), orgId, siteBInOrgB, empAId, patternId, userId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_emp_rot_sub_site");
    }

    @Test
    @Order(7)
    @DisplayName("7. Eliminación en cascada de patrón elimina días y pausas asociadas")
    void testCascadeDeleteRotationPattern() {
        jdbc.update("""
                INSERT INTO rotation_patterns (id, organization_id, site_id, name, description, cycle_length_days, is_active, created_by_user_id)
                VALUES (?, ?, ?, 'Patrón Cascada Test', 'Test Cascada', 7, 1, ?);
                """, patternId, orgId, siteAId, userId);

        UUID dayId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO rotation_pattern_days (id, organization_id, pattern_id, day_index, is_work_day, start_time, end_day_offset, end_time, duration_minutes, position_id)
                VALUES (?, ?, ?, 0, 1, '08:00:00', 0, '16:00:00', 480, ?);
                """, dayId, orgId, patternId, posId);

        jdbc.update("""
                INSERT INTO rotation_pattern_day_breaks (id, organization_id, pattern_day_id, break_type, start_offset_minutes, duration_minutes, is_computable, reduces_coverage)
                VALUES (?, ?, ?, 'DESCANSO_PRINCIPAL', 240, 30, 0, 1);
                """, UUID.randomUUID(), orgId, dayId);

        // Borrar el patrón
        jdbc.update("DELETE FROM rotation_patterns WHERE id = ?", patternId);

        Integer daysRemaining = jdbc.queryForObject(
                "SELECT COUNT(*) FROM rotation_pattern_days WHERE pattern_id = ?",
                Integer.class, patternId
        );
        Integer breaksRemaining = jdbc.queryForObject(
                "SELECT COUNT(*) FROM rotation_pattern_day_breaks WHERE pattern_day_id = ?",
                Integer.class, dayId
        );

        assertThat(daysRemaining).isEqualTo(0);
        assertThat(breaksRemaining).isEqualTo(0);
    }

    @Test
    @Order(8)
    @DisplayName("8. Retrocompatibilidad de draft_assignments.origin (default 'MANUAL' y valores CHECK)")
    void testDraftAssignmentsOriginBackwardsCompatibility() {
        // Crear schedule y draft
        UUID scheduleId = UUID.randomUUID();
        LocalDate weekStart = LocalDate.of(2026, 11, 16);
        jdbc.update("""
                INSERT INTO schedules (id, organization_id, site_id, week_start)
                VALUES (?, ?, ?, ?);
                """, scheduleId, orgId, siteAId, weekStart);

        UUID draftId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO schedule_drafts (id, organization_id, schedule_id, created_by_user_id, status)
                VALUES (?, ?, ?, ?, 'BORRADOR');
                """, draftId, orgId, scheduleId, userId);

        UUID asg1Id = UUID.randomUUID();
        OffsetDateTime startsAt = OffsetDateTime.of(2026, 11, 16, 8, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime endsAt = OffsetDateTime.of(2026, 11, 16, 16, 0, 0, 0, ZoneOffset.UTC);

        // A. Inserción legacy sin columna origin (debe recibir 'MANUAL' por defecto)
        jdbc.update("""
                INSERT INTO draft_assignments (
                    id, organization_id, schedule_id, draft_id, employee_id, position_id, starts_at, ends_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?);
                """, asg1Id, orgId, scheduleId, draftId, empAId, posId, startsAt, endsAt);

        String defaultOrigin = jdbc.queryForObject(
                "SELECT origin FROM draft_assignments WHERE id = ?",
                String.class, asg1Id
        );
        assertThat(defaultOrigin).isEqualTo("MANUAL");

        // B. Inserción con origin = 'ROTATION'
        UUID asg2Id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO draft_assignments (
                    id, organization_id, schedule_id, draft_id, employee_id, position_id, starts_at, ends_at, origin
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'ROTATION');
                """, asg2Id, orgId, scheduleId, draftId, empBId, posId, startsAt, endsAt);

        String rotationOrigin = jdbc.queryForObject(
                "SELECT origin FROM draft_assignments WHERE id = ?",
                String.class, asg2Id
        );
        assertThat(rotationOrigin).isEqualTo("ROTATION");

        // C. Inserción con origin inválido (rechazado por CHECK chk_draft_assignments_origin)
        UUID asg3Id = UUID.randomUUID();
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO draft_assignments (
                    id, organization_id, schedule_id, draft_id, employee_id, position_id, starts_at, ends_at, origin
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'INVALID_ORIGIN');
                """, asg3Id, orgId, scheduleId, draftId, empAId, posId, startsAt, endsAt))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_draft_assignments_origin");
    }
}
