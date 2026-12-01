package com.turnoshift.persistence;

import com.turnoshift.identity.infrastructure.security.Argon2PasswordService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.io.File;
import java.io.FileWriter;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Properties;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SetupBlock5VerificationFixtureTest {

    private static final String TEST_DB_NAME = "turnoshift_test_b5";

    @Test
    void setupIsolatedVerificationFixture() throws Exception {
        String dbUser = System.getenv("TURNOSHIFT_DB_USER");
        if (dbUser == null || dbUser.isBlank()) {
            dbUser = "sa";
        }
        String dbPass = System.getenv("TURNOSHIFT_DB_PASSWORD");
        if (dbPass == null || dbPass.isBlank()) {
            dbPass = System.getenv("MSSQL_SA_PASSWORD");
        }
        if (dbPass == null || dbPass.isBlank()) {
            java.nio.file.Path envPath = java.nio.file.Path.of("../infra/.env.dev");
            if (!java.nio.file.Files.exists(envPath)) {
                envPath = java.nio.file.Path.of("infra/.env.dev");
            }
            if (java.nio.file.Files.exists(envPath)) {
                String content = java.nio.file.Files.readString(envPath);
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("MSSQL_SA_PASSWORD=(.+)").matcher(content);
                if (m.find()) {
                    dbPass = m.group(1).trim();
                }
            }
        }
        if (dbPass == null || dbPass.isBlank()) {
            File propFile = new File("src/test/resources/application-test.properties");
            if (propFile.exists()) {
                Properties props = new Properties();
                try (InputStream is = Files.newInputStream(propFile.toPath())) {
                    props.load(is);
                    dbPass = props.getProperty("spring.datasource.password");
                }
            }
        }
        assertNotNull(dbPass, "No se encontró credencial sa para SQL Server");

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

        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        // Contraseña segura para pruebas aisladas
        String testPassword = System.getenv("TURNOSHIFT_TEST_PASSWORD");
        if (testPassword == null || testPassword.isBlank()) {
            testPassword = "PasswordSegura2026!";
        }

        Argon2PasswordService passwordService = new Argon2PasswordService();
        String passwordHash = passwordService.codificar(testPassword);

        // Identificadores únicos para este entorno de verificación
        UUID orgId = UUID.randomUUID();
        String orgCode = "B5-VERIF-" + orgId.toString().substring(0, 4).toUpperCase();
        UUID siteId = UUID.randomUUID();
        UUID posId = UUID.randomUUID();

        UUID titularEmpId = UUID.randomUUID();
        UUID candidateEmpId = UUID.randomUUID();
        UUID supervisorEmpId = UUID.randomUUID();

        UUID titularUserId = UUID.randomUUID();
        UUID candidateUserId = UUID.randomUUID();
        UUID supervisorUserId = UUID.randomUUID();

        UUID policyVersionId = UUID.randomUUID();
        UUID scheduleId = UUID.randomUUID();
        UUID publicationId = UUID.randomUUID();
        UUID assignment1Id = UUID.randomUUID();
        UUID revision1Id = UUID.randomUUID();
        UUID assignment2Id = UUID.randomUUID();
        UUID revision2Id = UUID.randomUUID();

        // 1. Organización aislada
        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'TurnoShift B5 Verification Org', 'ACTIVA', 'America/Bogota', 50, 10);
                """, orgId, orgCode);

        // 2. Sede
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active, is_primary)
                VALUES (?, ?, 'SITE-B5-A', 'Sede Central B5', 1, 1);
                """, siteId, orgId);

        // 3. Puesto
        jdbc.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, 'CAJERO-B5', 'Cajero Polivalente', 1);
                """, posId, orgId);

        // 4. Empleados
        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, 'EMP-TIT-B5', 'Ana Titular B5', ?, ?, 1);
                """, titularEmpId, orgId, posId, siteId);

        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, 'EMP-CAND-B5', 'Carlos Postulante B5', ?, ?, 1);
                """, candidateEmpId, orgId, posId, siteId);

        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, 'EMP-SUP-B5', 'Sofia Supervisora B5', ?, ?, 1);
                """, supervisorEmpId, orgId, posId, siteId);

        // 5. Usuarios vinculados con hash Argon2 válido
        String titularEmail = "titular." + orgId.toString().substring(0, 6) + "@turnoshift.local";
        String candidateEmail = "postulante." + orgId.toString().substring(0, 6) + "@turnoshift.local";
        String supervisorEmail = "supervisor." + orgId.toString().substring(0, 6) + "@turnoshift.local";

        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, password_hash, role_code, is_active, employee_id, auth_version)
                VALUES (?, ?, ?, ?, 'Ana Titular B5', ?, 'COLABORADOR', 1, ?, 1);
                """, titularUserId, orgId, titularEmail, titularEmail.toLowerCase(), passwordHash, titularEmpId);

        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, password_hash, role_code, is_active, employee_id, auth_version)
                VALUES (?, ?, ?, ?, 'Carlos Postulante B5', ?, 'COLABORADOR', 1, ?, 1);
                """, candidateUserId, orgId, candidateEmail, candidateEmail.toLowerCase(), passwordHash, candidateEmpId);

        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, password_hash, role_code, is_active, employee_id, auth_version)
                VALUES (?, ?, ?, ?, 'Sofia Supervisora B5', ?, 'SUPERVISOR', 1, ?, 1);
                """, supervisorUserId, orgId, supervisorEmail, supervisorEmail.toLowerCase(), passwordHash, supervisorEmpId);

        // 6. Autorización del supervisor a la sede
        jdbc.update("""
                INSERT INTO supervisor_site_scopes (organization_id, user_id, site_id, assigned_at, assigned_by_user_id)
                VALUES (?, ?, ?, SYSDATETIMEOFFSET(), ?);
                """, orgId, supervisorUserId, siteId, supervisorUserId);

        // 7. Política activa
        jdbc.update("""
                INSERT INTO planning_policy_versions (
                    id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes,
                    created_by_user_id, change_reason
                ) VALUES (
                    ?, ?, 1, 660, 2400, ?, 'Politica inicial b5 browser test'
                );
                """, policyVersionId, orgId, supervisorUserId);

        jdbc.update("UPDATE organizations SET current_policy_version_id = ? WHERE id = ?;", policyVersionId, orgId);

        // 8. Horario semanal (Semana del 23 de Noviembre de 2026)
        LocalDate weekStart = LocalDate.of(2026, 11, 23);
        jdbc.update("""
                INSERT INTO schedules (id, organization_id, site_id, week_start, lock_version)
                VALUES (?, ?, ?, ?, 0);
                """, scheduleId, orgId, siteId, java.sql.Date.valueOf(weekStart));

        UUID draftId = UUID.randomUUID();
        UUID changeSetId = UUID.randomUUID();

        jdbc.update("""
                INSERT INTO schedule_drafts (id, organization_id, schedule_id, created_by_user_id)
                VALUES (?, ?, ?, ?);
                """, draftId, orgId, scheduleId, supervisorUserId);

        jdbc.update("""
                INSERT INTO planning_change_sets (
                    id, organization_id, schedule_id, change_type, actor_user_id, policy_version_id,
                    source_draft_id, empty_schedule_confirmed, validation_fingerprint, validation_schema_version, correlation_id
                ) VALUES (
                    ?, ?, ?, 'PUBLICACION_BORRADOR', ?, ?, ?, 0, ?, 1, ?
                );
                """, changeSetId, orgId, scheduleId, supervisorUserId, policyVersionId, draftId, new byte[32], UUID.randomUUID());

        jdbc.update("""
                INSERT INTO schedule_publications (
                    id, organization_id, schedule_id, publication_number, previous_publication_id,
                    policy_version_id, timezone_id_snapshot, origin, change_set_id
                ) VALUES (
                    ?, ?, ?, 1, NULL, ?, 'America/Bogota', 'INICIAL', ?
                );
                """, publicationId, orgId, scheduleId, policyVersionId, changeSetId);

        jdbc.update("UPDATE schedules SET current_publication_id = ? WHERE id = ?;", publicationId, scheduleId);

        // 9. Asignación 1 (Titular): Lunes 23 Nov 08:00 - 16:00 UTC con 1 pausa planificada (12:00 a 12:30)
        OffsetDateTime a1Start = OffsetDateTime.of(2026, 11, 23, 8, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime a1End = OffsetDateTime.of(2026, 11, 23, 16, 0, 0, 0, ZoneOffset.UTC);

        jdbc.update("""
                INSERT INTO assignments (id, organization_id, schedule_id)
                VALUES (?, ?, ?);
                """, assignment1Id, orgId, scheduleId);

        jdbc.update("""
                INSERT INTO assignment_revisions (
                    id, organization_id, schedule_id, assignment_id, revision_number, employee_id,
                    position_id, starts_at, ends_at, employee_name_snapshot, position_name_snapshot,
                    created_by_user_id
                ) VALUES (
                    ?, ?, ?, ?, 1, ?, ?, ?, ?, 'Ana Titular B5', 'Cajero Polivalente', ?
                );
                """, revision1Id, orgId, scheduleId, assignment1Id, titularEmpId, posId, a1Start, a1End, supervisorUserId);

        jdbc.update("""
                INSERT INTO publication_assignments (organization_id, schedule_id, publication_id, assignment_id, assignment_revision_id)
                VALUES (?, ?, ?, ?, ?);
                """, orgId, scheduleId, publicationId, assignment1Id, revision1Id);

        // Pausa planificada para Asignación 1: 12:00 a 12:30 (30 min)
        OffsetDateTime b1Start = OffsetDateTime.of(2026, 11, 23, 12, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime b1End = OffsetDateTime.of(2026, 11, 23, 12, 30, 0, 0, ZoneOffset.UTC);
        jdbc.update("""
                INSERT INTO assignment_revision_breaks (
                    id, organization_id, assignment_revision_id, break_type, break_start, break_end, is_computable, reduces_coverage
                ) VALUES (
                    NEWID(), ?, ?, 'DESCANSO_PRINCIPAL', ?, ?, 1, 1
                );
                """, orgId, revision1Id, b1Start, b1End);

        // Asignación 2 (Postulante): Martes 24 Nov 08:00 - 16:00 UTC (sin conflicto de descanso ni solapamiento)
        OffsetDateTime a2Start = OffsetDateTime.of(2026, 11, 24, 8, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime a2End = OffsetDateTime.of(2026, 11, 24, 16, 0, 0, 0, ZoneOffset.UTC);

        jdbc.update("""
                INSERT INTO assignments (id, organization_id, schedule_id)
                VALUES (?, ?, ?);
                """, assignment2Id, orgId, scheduleId);

        jdbc.update("""
                INSERT INTO assignment_revisions (
                    id, organization_id, schedule_id, assignment_id, revision_number, employee_id,
                    position_id, starts_at, ends_at, employee_name_snapshot, position_name_snapshot,
                    created_by_user_id
                ) VALUES (
                    ?, ?, ?, ?, 1, ?, ?, ?, ?, 'Carlos Postulante B5', 'Cajero Polivalente', ?
                );
                """, revision2Id, orgId, scheduleId, assignment2Id, candidateEmpId, posId, a2Start, a2End, supervisorUserId);

        jdbc.update("""
                INSERT INTO publication_assignments (organization_id, schedule_id, publication_id, assignment_id, assignment_revision_id)
                VALUES (?, ?, ?, ?, ?);
                """, orgId, scheduleId, publicationId, assignment2Id, revision2Id);

        // Escribir metadatos a archivo seguro en target para consumo de la prueba
        File targetDir = new File("target");
        if (!targetDir.exists()) {
            targetDir.mkdirs();
        }
        String json = String.format("""
                {
                  "organizationCode": "%s",
                  "organizationId": "%s",
                  "siteId": "%s",
                  "titularEmail": "%s",
                  "candidateEmail": "%s",
                  "supervisorEmail": "%s",
                  "assignmentId": "%s",
                  "scheduleId": "%s",
                  "weekStart": "%s"
                }
                """, orgCode, orgId, siteId, titularEmail, candidateEmail, supervisorEmail, assignment1Id, scheduleId, weekStart);

        Files.writeString(Paths.get("target/b5_browser_fixture.json"), json);
        assertTrue(new File("target/b5_browser_fixture.json").exists());
    }
}
