package com.turnoshift.notification.infrastructure.persistence;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("IT: Migración V28 en Base Aislada — Conservación de Datos Previos V27 y Habilitación de Nuevas Notificaciones")
class V28MigrationPreservesExistingDataIT {

    private static final String MASTER_URL = "jdbc:sqlserver://localhost:11433;databaseName=master;encrypt=false";
    private static final String ISOLATED_DB_NAME = "turnoshift_v28_isolated_test";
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

        // Crear base de datos completamente aislada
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
    @DisplayName("Verifica migración desde V27 con notificación existente hacia V28 en base aislada")
    void migrationFromV27ToV28_preservesExistingNotifications_andEnablesNewSwapNotifications() {
        // 1. Ejecutar Flyway hasta versión 27 únicamente
        Flyway flywayV27 = Flyway.configure()
                .dataSource(ISOLATED_URL, DB_USER, DB_PASS)
                .locations("classpath:db/migration")
                .target("27")
                .load();
        flywayV27.migrate();

        // 2. Comprobar que en V27 NO existe la columna reference_id
        Integer colCountV27 = isolatedJdbc.queryForObject("""
                SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
                WHERE TABLE_NAME = 'internal_notifications' AND COLUMN_NAME = 'reference_id';
                """, Integer.class);
        assertThat(colCountV27).as("En V27 la columna reference_id no debe existir").isEqualTo(0);

        // 3. Crear datos base aislados en V27
        UUID orgId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID policyId = UUID.randomUUID();
        UUID siteId = UUID.randomUUID();
        UUID posId = UUID.randomUUID();
        UUID empId = UUID.randomUUID();
        UUID schedId = UUID.randomUUID();
        UUID pubId = UUID.randomUUID();
        UUID changeSetId = UUID.randomUUID();
        LocalDate weekStart = LocalDate.of(2026, 11, 9);

        isolatedJdbc.update("INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites) " +
                "VALUES (?, ?, 'Org Aislada V28', 'ACTIVA', 'America/Bogota', 10, 1);", orgId, "MIG-V28-" + orgId.toString().substring(0, 8).toUpperCase());

        isolatedJdbc.update("INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, employee_id) " +
                "VALUES (?, ?, 'admin@mig.test', 'ADMIN@MIG.TEST', 'Admin Mig', 'ADMINISTRADOR', NULL);", userId, orgId);

        isolatedJdbc.update("INSERT INTO planning_policy_versions (id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes, effective_at, created_by_user_id, change_reason, created_at) " +
                "VALUES (?, ?, 1, 660, 2400, SYSUTCDATETIME(), ?, 'Politica V27', SYSUTCDATETIME());", policyId, orgId, userId);
        isolatedJdbc.update("UPDATE organizations SET current_policy_version_id = ? WHERE id = ?;", policyId, orgId);

        isolatedJdbc.update("INSERT INTO sites (id, organization_id, code, name, is_active) VALUES (?, ?, 'SITE-MIG', 'Sede Mig', 1);", siteId, orgId);
        isolatedJdbc.update("INSERT INTO positions (id, organization_id, code, name, is_active) VALUES (?, ?, 'POS-MIG', 'Puesto Mig', 1);", posId, orgId);
        isolatedJdbc.update("INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active) VALUES (?, ?, 'EMP-MIG', 'Colaborador Mig', ?, ?, 1);", empId, orgId, posId, siteId);

        byte[] fp = new byte[32];

        isolatedJdbc.update("INSERT INTO schedules (id, organization_id, site_id, week_start, lock_version, created_at, updated_at) " +
                "VALUES (?, ?, ?, ?, 0, SYSUTCDATETIME(), SYSUTCDATETIME());", schedId, orgId, siteId, java.sql.Date.valueOf(weekStart));

        isolatedJdbc.update("INSERT INTO planning_change_sets (id, organization_id, schedule_id, change_type, actor_user_id, policy_version_id, source_draft_id, reason, empty_schedule_confirmed, validation_fingerprint, validation_schema_version, correlation_id, confirmed_at) " +
                "VALUES (?, ?, ?, 'APROBACION_INTERCAMBIO', ?, ?, NULL, 'Publicacion V27', 0, ?, 1, NEWID(), SYSUTCDATETIME());", changeSetId, orgId, schedId, userId, policyId, fp);

        isolatedJdbc.update("INSERT INTO schedule_publications (id, organization_id, schedule_id, publication_number, previous_publication_id, policy_version_id, timezone_id_snapshot, origin, change_set_id, published_at) " +
                "VALUES (?, ?, ?, 1, NULL, ?, 'America/Bogota', 'INICIAL', ?, SYSUTCDATETIME());", pubId, orgId, schedId, policyId, changeSetId);

        isolatedJdbc.update("UPDATE schedules SET current_publication_id = ? WHERE id = ?;", pubId, schedId);

        // 4. INSERTAR NOTIFICACIÓN PREVIA BAJO EL ESQUEMA V27 (antes de aplicar V28)
        UUID preExistingNotifId = UUID.randomUUID();
        isolatedJdbc.update("""
                INSERT INTO internal_notifications (
                    id, organization_id, recipient_employee_id, title, message, type,
                    schedule_id, week_start, publication_id, publication_number, is_read, read_at, created_at
                )
                VALUES (?, ?, ?, 'Horario Publicado V27', 'Aviso generado antes de la migración V28', 'HORARIO_PUBLICADO',
                        ?, ?, ?, 1, 0, NULL, SYSUTCDATETIME());
                """, preExistingNotifId, orgId, empId, schedId, java.sql.Date.valueOf(weekStart), pubId);

        // Confirmar que existe en V27
        Integer countBeforeV28 = isolatedJdbc.queryForObject(
                "SELECT COUNT(*) FROM internal_notifications WHERE id = ?", Integer.class, preExistingNotifId
        );
        assertThat(countBeforeV28).isEqualTo(1);

        // 5. EJECUTAR MIGRACIÓN V28
        Flyway flywayV28 = Flyway.configure()
                .dataSource(ISOLATED_URL, DB_USER, DB_PASS)
                .locations("classpath:db/migration")
                .target("28")
                .load();
        flywayV28.migrate();

        // 6. COMPROBACIÓN POST-MIGRACIÓN V28:
        // A. La columna reference_id ahora existe y es nullable
        Map<String, Object> colMeta = isolatedJdbc.queryForMap("""
                SELECT COLUMN_NAME, DATA_TYPE, IS_NULLABLE
                FROM INFORMATION_SCHEMA.COLUMNS
                WHERE TABLE_NAME = 'internal_notifications' AND COLUMN_NAME = 'reference_id';
                """);
        assertThat(colMeta.get("COLUMN_NAME")).isEqualTo("reference_id");
        assertThat(colMeta.get("DATA_TYPE")).isEqualTo("uniqueidentifier");
        assertThat(colMeta.get("IS_NULLABLE")).isEqualTo("YES");

        // B. La notificación preexistente se CONSERVÓ INTACTA con reference_id = NULL
        Map<String, Object> preExistingRow = isolatedJdbc.queryForMap("""
                SELECT id, title, message, type, publication_id, reference_id, is_read
                FROM internal_notifications
                WHERE id = ?;
                """, preExistingNotifId);
        assertThat(UUID.fromString(preExistingRow.get("id").toString())).isEqualTo(preExistingNotifId);
        assertThat(preExistingRow.get("title")).isEqualTo("Horario Publicado V27");
        assertThat(preExistingRow.get("message")).isEqualTo("Aviso generado antes de la migración V28");
        assertThat(preExistingRow.get("type")).isEqualTo("HORARIO_PUBLICADO");
        assertThat(preExistingRow.get("reference_id")).isNull();
        assertThat((Boolean) preExistingRow.get("is_read")).isFalse();

        // C. Permite registrar una NUEVA notificación de propuesta de intercambio en la misma semana/publicación
        UUID swapNotifId = UUID.randomUUID();
        UUID swapId = UUID.randomUUID();
        isolatedJdbc.update("""
                INSERT INTO internal_notifications (
                    id, organization_id, recipient_employee_id, title, message, type,
                    schedule_id, week_start, publication_id, publication_number, reference_id, is_read, read_at, created_at
                )
                VALUES (?, ?, ?, 'Propuesta de intercambio de turno', 'Mensaje de intercambio', 'INTERCAMBIO_SOLICITADO',
                        ?, ?, ?, 1, ?, 0, NULL, SYSUTCDATETIME());
                """, swapNotifId, orgId, empId, schedId, java.sql.Date.valueOf(weekStart), pubId, swapId);

        // Ambas notificaciones coexisten en la misma publicación y destinatario
        Integer totalNotifs = isolatedJdbc.queryForObject(
                "SELECT COUNT(*) FROM internal_notifications WHERE organization_id = ? AND recipient_employee_id = ?;",
                Integer.class, orgId, empId
        );
        assertThat(totalNotifs).as("Coexisten notificación previa de publicación y nueva propuesta de intercambio").isEqualTo(2);

        // D. Verificación de los índices filtrados únicos de deduplicación en SQL Server:
        // - Intento duplicado de publicación (reference_id IS NULL) debe fallar por uix_internal_notifications_pub_dedup
        assertThatThrownBy(() -> isolatedJdbc.update("""
                INSERT INTO internal_notifications (
                    id, organization_id, recipient_employee_id, title, message, type,
                    schedule_id, week_start, publication_id, publication_number, reference_id, is_read, read_at, created_at
                )
                VALUES (?, ?, ?, 'Pub Duplicada', 'Msg', 'HORARIO_PUBLICADO', ?, ?, ?, 1, NULL, 0, NULL, SYSUTCDATETIME());
                """, UUID.randomUUID(), orgId, empId, schedId, java.sql.Date.valueOf(weekStart), pubId))
                .isInstanceOf(Exception.class)
                .hasMessageContaining("uix_internal_notifications_pub_dedup");

        // - Intento duplicado de propuesta de intercambio (mismo reference_id) debe fallar por uix_internal_notifications_ref_dedup
        assertThatThrownBy(() -> isolatedJdbc.update("""
                INSERT INTO internal_notifications (
                    id, organization_id, recipient_employee_id, title, message, type,
                    schedule_id, week_start, publication_id, publication_number, reference_id, is_read, read_at, created_at
                )
                VALUES (?, ?, ?, 'Swap Duplicado', 'Msg', 'INTERCAMBIO_SOLICITADO', ?, ?, ?, 1, ?, 0, NULL, SYSUTCDATETIME());
                """, UUID.randomUUID(), orgId, empId, schedId, java.sql.Date.valueOf(weekStart), pubId, swapId))
                .isInstanceOf(Exception.class)
                .hasMessageContaining("uix_internal_notifications_ref_dedup");
    }
}
