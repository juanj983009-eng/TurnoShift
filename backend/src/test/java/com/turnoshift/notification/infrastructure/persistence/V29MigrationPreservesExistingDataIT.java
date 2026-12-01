package com.turnoshift.notification.infrastructure.persistence;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("IT: Migración V29 en Base Aislada — Soporte para Administradores/Supervisores y Conservación de Datos V26/V28")
class V29MigrationPreservesExistingDataIT {

    private static final String MASTER_URL = "jdbc:sqlserver://localhost:11433;databaseName=master;encrypt=false";
    private static final String ISOLATED_DB_NAME = "turnoshift_v29_isolated_test";
    private static final String ISOLATED_URL = "jdbc:sqlserver://localhost:11433;databaseName=" + ISOLATED_DB_NAME + ";encrypt=false";
    private static final String DB_USER = "sa";
    private static final String DB_PASS = "ST%2EF@97CDL@JRf2XkKupVb";

    private static JdbcTemplate masterJdbc;
    private static JdbcTemplate isolatedJdbc;

    @BeforeAll
    static void setUpDatabase() {
        DriverManagerDataSource masterDataSource = new DriverManagerDataSource();
        masterDataSource.setDriverClassName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
        masterDataSource.setUrl(MASTER_URL);
        masterDataSource.setUsername(DB_USER);
        masterDataSource.setPassword(DB_PASS);
        masterJdbc = new JdbcTemplate(masterDataSource);

        masterJdbc.execute("IF DB_ID('" + ISOLATED_DB_NAME + "') IS NOT NULL " +
                "BEGIN ALTER DATABASE " + ISOLATED_DB_NAME + " SET SINGLE_USER WITH ROLLBACK IMMEDIATE; " +
                "DROP DATABASE " + ISOLATED_DB_NAME + "; END");
        masterJdbc.execute("CREATE DATABASE " + ISOLATED_DB_NAME);

        DriverManagerDataSource isolatedDataSource = new DriverManagerDataSource();
        isolatedDataSource.setDriverClassName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
        isolatedDataSource.setUrl(ISOLATED_URL);
        isolatedDataSource.setUsername(DB_USER);
        isolatedDataSource.setPassword(DB_PASS);
        isolatedJdbc = new JdbcTemplate(isolatedDataSource);
    }

    @AfterAll
    static void tearDownDatabase() {
        if (masterJdbc != null) {
            try {
                masterJdbc.execute("IF DB_ID('" + ISOLATED_DB_NAME + "') IS NOT NULL " +
                        "BEGIN ALTER DATABASE " + ISOLATED_DB_NAME + " SET SINGLE_USER WITH ROLLBACK IMMEDIATE; " +
                        "DROP DATABASE " + ISOLATED_DB_NAME + "; END");
            } catch (Exception ignored) {
            }
        }
    }

    @Test
    @DisplayName("Verifica migración desde V28 hacia V29 conservando datos previos y habilitando avisos sin employee_id")
    void migrationFromV28ToV29_preservesExistingData_andEnablesUserNotifications() {
        // 1. Migrar hasta V28
        Flyway flywayV28 = Flyway.configure()
                .dataSource(ISOLATED_URL, DB_USER, DB_PASS)
                .locations("classpath:db/migration")
                .target("28")
                .load();
        flywayV28.migrate();

        // 2. Comprobar que en V28 recipient_user_id NO existe y recipient_employee_id es NOT NULL
        Integer colCountV28 = isolatedJdbc.queryForObject("""
                SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
                WHERE TABLE_NAME = 'internal_notifications' AND COLUMN_NAME = 'recipient_user_id';
                """, Integer.class);
        assertThat(colCountV28).isEqualTo(0);

        String nullableEmpIdV28 = isolatedJdbc.queryForObject("""
                SELECT IS_NULLABLE FROM INFORMATION_SCHEMA.COLUMNS
                WHERE TABLE_NAME = 'internal_notifications' AND COLUMN_NAME = 'recipient_employee_id';
                """, String.class);
        assertThat(nullableEmpIdV28).isEqualTo("NO");

        // 3. Crear datos base en V28
        UUID orgId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID adminUserId = UUID.randomUUID();
        UUID policyId = UUID.randomUUID();
        UUID siteId = UUID.randomUUID();
        UUID posId = UUID.randomUUID();
        UUID empId = UUID.randomUUID();
        UUID schedId = UUID.randomUUID();
        UUID pubId = UUID.randomUUID();
        UUID changeSetId = UUID.randomUUID();
        LocalDate weekStart = LocalDate.of(2026, 11, 9);

        isolatedJdbc.update("INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites) " +
                "VALUES (?, ?, 'Org Aislada V29', 'ACTIVA', 'America/Bogota', 10, 1);", orgId, "MIG-V29-" + orgId.toString().substring(0, 8).toUpperCase());

        isolatedJdbc.update("INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, employee_id) " +
                "VALUES (?, ?, 'user@mig.test', 'USER@MIG.TEST', 'User Mig', 'COLABORADOR', NULL);", userId, orgId);

        isolatedJdbc.update("INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, employee_id) " +
                "VALUES (?, ?, 'admin@mig.test', 'ADMIN@MIG.TEST', 'Admin Sin Empleado', 'ADMINISTRADOR', NULL);", adminUserId, orgId);

        isolatedJdbc.update("INSERT INTO planning_policy_versions (id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes, effective_at, created_by_user_id, change_reason, created_at) " +
                "VALUES (?, ?, 1, 660, 2400, SYSUTCDATETIME(), ?, 'Politica V28', SYSUTCDATETIME());", policyId, orgId, userId);
        isolatedJdbc.update("UPDATE organizations SET current_policy_version_id = ? WHERE id = ?;", policyId, orgId);

        isolatedJdbc.update("INSERT INTO sites (id, organization_id, code, name, is_active) VALUES (?, ?, 'SITE-MIG-29', 'Sede Mig 29', 1);", siteId, orgId);
        isolatedJdbc.update("INSERT INTO positions (id, organization_id, code, name, is_active) VALUES (?, ?, 'POS-MIG-29', 'Puesto Mig 29', 1);", posId, orgId);
        isolatedJdbc.update("INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active) VALUES (?, ?, 'EMP-MIG-29', 'Colaborador Mig 29', ?, ?, 1);", empId, orgId, posId, siteId);

        byte[] fp = new byte[32];

        isolatedJdbc.update("INSERT INTO schedules (id, organization_id, site_id, week_start, lock_version, created_at, updated_at) " +
                "VALUES (?, ?, ?, ?, 0, SYSUTCDATETIME(), SYSUTCDATETIME());", schedId, orgId, siteId, java.sql.Date.valueOf(weekStart));

        isolatedJdbc.update("INSERT INTO planning_change_sets (id, organization_id, schedule_id, change_type, actor_user_id, policy_version_id, source_draft_id, reason, empty_schedule_confirmed, validation_fingerprint, validation_schema_version, correlation_id, confirmed_at) " +
                "VALUES (?, ?, ?, 'APROBACION_INTERCAMBIO', ?, ?, NULL, 'Publicacion V28', 0, ?, 1, NEWID(), SYSUTCDATETIME());", changeSetId, orgId, schedId, userId, policyId, fp);

        isolatedJdbc.update("INSERT INTO schedule_publications (id, organization_id, schedule_id, publication_number, previous_publication_id, policy_version_id, timezone_id_snapshot, origin, change_set_id, published_at) " +
                "VALUES (?, ?, ?, 1, NULL, ?, 'America/Bogota', 'INICIAL', ?, SYSUTCDATETIME());", pubId, orgId, schedId, policyId, changeSetId);
        isolatedJdbc.update("UPDATE schedules SET current_publication_id = ? WHERE id = ?;", pubId, schedId);

        // 4. Insertar notificaciones previas en V28:
        // A. Notificación previa de publicación (reference_id = NULL)
        UUID notifPubV26Id = UUID.randomUUID();
        isolatedJdbc.update("""
                INSERT INTO internal_notifications (
                    id, organization_id, recipient_employee_id, title, message, type,
                    schedule_id, week_start, publication_id, publication_number, reference_id, is_read, read_at, created_at
                )
                VALUES (?, ?, ?, 'Horario Publicado V26', 'Aviso de publicación previa', 'HORARIO_PUBLICADO',
                        ?, ?, ?, 1, NULL, 0, NULL, SYSUTCDATETIME());
                """, notifPubV26Id, orgId, empId, schedId, java.sql.Date.valueOf(weekStart), pubId);

        // B. Notificación previa de intercambio para colaborador (reference_id = swapId)
        UUID notifSwapV28Id = UUID.randomUUID();
        UUID swapId = UUID.randomUUID();
        isolatedJdbc.update("""
                INSERT INTO internal_notifications (
                    id, organization_id, recipient_employee_id, title, message, type,
                    schedule_id, week_start, publication_id, publication_number, reference_id, is_read, read_at, created_at
                )
                VALUES (?, ?, ?, 'Propuesta V28', 'Aviso de propuesta de intercambio', 'INTERCAMBIO_SOLICITADO',
                        ?, ?, ?, 1, ?, 0, NULL, SYSUTCDATETIME());
                """, notifSwapV28Id, orgId, empId, schedId, java.sql.Date.valueOf(weekStart), pubId, swapId);

        // 5. EJECUTAR MIGRACIÓN V29
        Flyway flywayV29 = Flyway.configure()
                .dataSource(ISOLATED_URL, DB_USER, DB_PASS)
                .locations("classpath:db/migration")
                .target("29")
                .load();
        flywayV29.migrate();

        // 6. COMPROBACIONES TRAS MIGRACIÓN V29:
        // A. Columnas ahora son nullables y recipient_user_id existe
        Map<String, Object> colMetaEmp = isolatedJdbc.queryForMap("""
                SELECT IS_NULLABLE FROM INFORMATION_SCHEMA.COLUMNS
                WHERE TABLE_NAME = 'internal_notifications' AND COLUMN_NAME = 'recipient_employee_id';
                """);
        assertThat(colMetaEmp.get("IS_NULLABLE")).isEqualTo("YES");

        Map<String, Object> colMetaUser = isolatedJdbc.queryForMap("""
                SELECT COLUMN_NAME, DATA_TYPE, IS_NULLABLE FROM INFORMATION_SCHEMA.COLUMNS
                WHERE TABLE_NAME = 'internal_notifications' AND COLUMN_NAME = 'recipient_user_id';
                """);
        assertThat(colMetaUser.get("COLUMN_NAME")).isEqualTo("recipient_user_id");
        assertThat(colMetaUser.get("DATA_TYPE")).isEqualTo("uniqueidentifier");
        assertThat(colMetaUser.get("IS_NULLABLE")).isEqualTo("YES");

        Map<String, Object> colMetaSched = isolatedJdbc.queryForMap("""
                SELECT IS_NULLABLE FROM INFORMATION_SCHEMA.COLUMNS
                WHERE TABLE_NAME = 'internal_notifications' AND COLUMN_NAME = 'schedule_id';
                """);
        assertThat(colMetaSched.get("IS_NULLABLE")).isEqualTo("YES");

        // B. Los registros preexistentes se CONSERVAN INTACTOS
        Map<String, Object> pubRow = isolatedJdbc.queryForMap("SELECT id, title, recipient_user_id, reference_id FROM internal_notifications WHERE id = ?", notifPubV26Id);
        assertThat(UUID.fromString(pubRow.get("id").toString())).isEqualTo(notifPubV26Id);
        assertThat(pubRow.get("recipient_user_id")).isNull();
        assertThat(pubRow.get("reference_id")).isNull();

        Map<String, Object> swapRow = isolatedJdbc.queryForMap("SELECT id, title, recipient_user_id, reference_id FROM internal_notifications WHERE id = ?", notifSwapV28Id);
        assertThat(UUID.fromString(swapRow.get("id").toString())).isEqualTo(notifSwapV28Id);
        assertThat(swapRow.get("recipient_user_id")).isNull();
        assertThat(UUID.fromString(swapRow.get("reference_id").toString())).isEqualTo(swapId);

        // C. Permite registrar una notificación dirigida a un ADMINISTRADOR sin employee_id
        UUID notifAdminId = UUID.randomUUID();
        UUID reviewSwapId = UUID.randomUUID();
        isolatedJdbc.update("""
                INSERT INTO internal_notifications (
                    id, organization_id, recipient_employee_id, recipient_user_id, title, message, type,
                    schedule_id, week_start, publication_id, publication_number, reference_id, is_read, read_at, created_at
                )
                VALUES (?, ?, NULL, ?, 'Intercambio por revisar', 'Aviso para administrador', 'INTERCAMBIO_ACEPTADO_COMPANERO',
                        ?, ?, ?, 1, ?, 0, NULL, SYSUTCDATETIME());
                """, notifAdminId, orgId, adminUserId, schedId, java.sql.Date.valueOf(weekStart), pubId, reviewSwapId);

        // D. Permite registrar una notificación de solicitud de ausencia sin schedule_id ni publication_id
        UUID notifAbsenceId = UUID.randomUUID();
        UUID absenceId = UUID.randomUUID();
        isolatedJdbc.update("""
                INSERT INTO internal_notifications (
                    id, organization_id, recipient_employee_id, recipient_user_id, title, message, type,
                    schedule_id, week_start, publication_id, publication_number, reference_id, is_read, read_at, created_at
                )
                VALUES (?, ?, NULL, ?, 'Solicitud de ausencia', 'Aviso de ausencia para administrador', 'SOLICITUD_AUSENCIA_CREADA',
                        NULL, NULL, NULL, NULL, ?, 0, NULL, SYSUTCDATETIME());
                """, notifAbsenceId, orgId, adminUserId, absenceId);

        // E. Comprobación de deduplicación:
        // - Intento duplicado con el mismo (organization_id, recipient_user_id, reference_id) debe fallar
        assertThatThrownBy(() -> isolatedJdbc.update("""
                INSERT INTO internal_notifications (
                    id, organization_id, recipient_employee_id, recipient_user_id, title, message, type,
                    schedule_id, week_start, publication_id, publication_number, reference_id, is_read, read_at, created_at
                )
                VALUES (?, ?, NULL, ?, 'Duplicado', 'Msg', 'SOLICITUD_AUSENCIA_CREADA', NULL, NULL, NULL, NULL, ?, 0, NULL, SYSUTCDATETIME());
                """, UUID.randomUUID(), orgId, adminUserId, absenceId))
                .isInstanceOf(Exception.class)
                .hasMessageContaining("uix_internal_notifications_user_ref_dedup");
    }
}
