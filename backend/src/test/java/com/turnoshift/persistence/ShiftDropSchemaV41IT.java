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
 * Pruebas de integración reales contra SQL Server en base de datos aislada (turnoshift_test_b5).
 *
 * <p>Verifica:
 * <ul>
 *   <li>Migración Flyway V41 limpia y correcta.</li>
 *   <li>Ampliación de checks: APROBACION_CESION en planning_change_sets y CESION en schedule_publications.</li>
 *   <li>Inserción y ciclo de vida de cesión válida con postulación, reserva, adjudicación y eventos.</li>
 *   <li>Restricción de unicidad: duplicado de reserva en la misma asignación rechazado.</li>
 *   <li>Integridad foránea compuesta: rechazo estricto de cruces entre sede y cuadrante.</li>
 *   <li>Integridad foránea compuesta: rechazo de asignación ajena al cuadrante.</li>
 *   <li>Integridad foránea compuesta: rechazo de revisión que no corresponde a la asignación en la publicación.</li>
 *   <li>Integridad foránea compuesta: rechazo de postulación ganadora perteneciente a otra solicitud de cesión.</li>
 *   <li>Integridad foránea compuesta: rechazo de reserva con asignación discrepante con la solicitud.</li>
 *   <li>Restricciones CHECK de coherencia de resolución de cesión.</li>
 * </ul>
 */
@DisplayName("IT Real SQL Server: Bloque 5 (V41) — Cesión Unilateral, Bolsa de Cobertura y Claves Compuestas")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ShiftDropSchemaV41IT {

    private static final String TEST_DB_NAME = "turnoshift_test_b5";
    private static String dbUrl;
    private static String dbUser;
    private static String dbPass;
    private static JdbcTemplate jdbc;

    // Fixtures de prueba por test
    private UUID orgId;
    private UUID siteAId;
    private UUID siteBId;
    private UUID posId;
    private UUID titularEmpId;
    private UUID candidateEmpId;
    private UUID authorUserId;
    private UUID policyVersionId;
    private UUID scheduleId;
    private UUID assignmentId;
    private UUID revisionId;
    private UUID publicationId;
    private UUID changeSetId;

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

        // Crear base de datos aislada turnoshift_test_b5 conectando a master
        String masterUrl = "jdbc:sqlserver://127.0.0.1:11433;databaseName=master;encrypt=false";
        try (Connection conn = DriverManager.getConnection(masterUrl, dbUser, dbPass);
             Statement stmt = conn.createStatement()) {
            stmt.execute("IF DB_ID('" + TEST_DB_NAME + "') IS NULL CREATE DATABASE " + TEST_DB_NAME + ";");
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
                .as("El esquema debe estar al menos en la versión 41")
                .isGreaterThanOrEqualTo(41);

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
        titularEmpId = UUID.randomUUID();
        candidateEmpId = UUID.randomUUID();
        authorUserId = UUID.randomUUID();
        policyVersionId = UUID.randomUUID();
        scheduleId = UUID.randomUUID();
        assignmentId = UUID.randomUUID();
        revisionId = UUID.randomUUID();
        publicationId = UUID.randomUUID();
        changeSetId = UUID.randomUUID();

        // 1. Organismo
        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org B5 Test', 'ACTIVA', 'America/Bogota', 50, 10);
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
                VALUES (?, ?, ?, 'Ana Titular', ?, ?, 1);
                """, titularEmpId, orgId, "EMP-TITULAR-" + orgId.toString().substring(0, 6).toUpperCase(), posId, siteAId);

        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Carlos Candidato', ?, ?, 1);
                """, candidateEmpId, orgId, "EMP-CANDIDATO-" + orgId.toString().substring(0, 6).toUpperCase(), posId, siteAId);

        String email = "admin." + orgId.toString().substring(0, 8) + "@test.com";
        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, password_hash, role_code, is_active, employee_id)
                VALUES (?, ?, ?, ?, 'Admin Test', 'hash_test', 'ADMINISTRADOR', 1, ?);
                """, authorUserId, orgId, email, email.toLowerCase(), titularEmpId);

        // 5. Política operativa
        jdbc.update("""
                INSERT INTO planning_policy_versions (
                    id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes,
                    created_by_user_id, change_reason
                ) VALUES (
                    ?, ?, 1, 660, 2400, ?, 'Version inicial de prueba'
                );
                """, policyVersionId, orgId, authorUserId);

        jdbc.update("""
                UPDATE organizations SET current_policy_version_id = ? WHERE id = ?;
                """, policyVersionId, orgId);

        // 6. Horario Semanal (Site A, Lunes)
        LocalDate weekStart = LocalDate.of(2026, 11, 23);
        jdbc.update("""
                INSERT INTO schedules (id, organization_id, site_id, week_start, lock_version)
                VALUES (?, ?, ?, ?, 0);
                """, scheduleId, orgId, siteAId, java.sql.Date.valueOf(weekStart));

        // 7. Borrador, Change set y Publicación inicial
        UUID draftId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO schedule_drafts (id, organization_id, schedule_id, created_by_user_id)
                VALUES (?, ?, ?, ?);
                """, draftId, orgId, scheduleId, authorUserId);

        jdbc.update("""
                INSERT INTO planning_change_sets (
                    id, organization_id, schedule_id, change_type, actor_user_id, policy_version_id,
                    source_draft_id, empty_schedule_confirmed, validation_fingerprint, validation_schema_version, correlation_id
                ) VALUES (
                    ?, ?, ?, 'PUBLICACION_BORRADOR', ?, ?, ?, 0, ?, 1, ?
                );
                """, changeSetId, orgId, scheduleId, authorUserId, policyVersionId, draftId, new byte[32], UUID.randomUUID());

        jdbc.update("""
                INSERT INTO schedule_publications (
                    id, organization_id, schedule_id, publication_number, previous_publication_id,
                    policy_version_id, timezone_id_snapshot, origin, change_set_id
                ) VALUES (
                    ?, ?, ?, 1, NULL, ?, 'America/Bogota', 'INICIAL', ?
                );
                """, publicationId, orgId, scheduleId, policyVersionId, changeSetId);

        jdbc.update("""
                UPDATE schedules SET current_publication_id = ? WHERE id = ?;
                """, publicationId, scheduleId);

        // 8. Asignación y Revisión Inicial
        jdbc.update("""
                INSERT INTO assignments (id, organization_id, schedule_id)
                VALUES (?, ?, ?);
                """, assignmentId, orgId, scheduleId);

        OffsetDateTime startsAt = OffsetDateTime.of(2026, 11, 23, 8, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime endsAt = OffsetDateTime.of(2026, 11, 23, 16, 0, 0, 0, ZoneOffset.UTC);

        jdbc.update("""
                INSERT INTO assignment_revisions (
                    id, organization_id, schedule_id, assignment_id, revision_number, employee_id,
                    position_id, starts_at, ends_at, employee_name_snapshot, position_name_snapshot,
                    created_by_user_id
                ) VALUES (
                    ?, ?, ?, ?, 1, ?, ?, ?, ?, 'Ana Titular', 'Cajero Polivalente', ?
                );
                """, revisionId, orgId, scheduleId, assignmentId, titularEmpId, posId, startsAt, endsAt, authorUserId);

        // 9. Enlace en publication_assignments
        jdbc.update("""
                INSERT INTO publication_assignments (
                    organization_id, schedule_id, publication_id, assignment_id, assignment_revision_id
                ) VALUES (
                    ?, ?, ?, ?, ?
                );
                """, orgId, scheduleId, publicationId, assignmentId, revisionId);
    }

    @Test
    @Order(1)
    @DisplayName("1. Cesión válida: creación, postulación, reserva, eventos y resolución atómica")
    void testValidShiftDropLifecycle() {
        UUID dropId = UUID.randomUUID();
        UUID claimId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime startsAt = OffsetDateTime.of(2026, 11, 23, 8, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime endsAt = OffsetDateTime.of(2026, 11, 23, 16, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime expiresAt = startsAt;

        // 1. Crear solicitud de cesión en DISPONIBLE_EN_BOLSA
        int insertedDrop = jdbc.update("""
                INSERT INTO shift_drop_requests (
                    id, organization_id, schedule_id, site_id, assignment_id, source_publication_id,
                    source_revision_id, titular_employee_id, position_id, starts_at, ends_at, status,
                    reason_note, expires_at
                ) VALUES (
                    ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'DISPONIBLE_EN_BOLSA', 'Motivo personal', ?
                );
                """, dropId, orgId, scheduleId, siteAId, assignmentId, publicationId, revisionId, titularEmpId, posId, startsAt, endsAt, expiresAt);
        assertThat(insertedDrop).isEqualTo(1);

        // 2. Crear reserva exclusiva de asignación
        int insertedRes = jdbc.update("""
                INSERT INTO shift_drop_reservations (organization_id, assignment_id, shift_drop_id)
                VALUES (?, ?, ?);
                """, orgId, assignmentId, dropId);
        assertThat(insertedRes).isEqualTo(1);

        // 3. Crear postulación en PENDIENTE
        int insertedClaim = jdbc.update("""
                INSERT INTO shift_drop_claims (
                    id, organization_id, shift_drop_id, candidate_employee_id, status, candidate_note
                ) VALUES (
                    ?, ?, ?, ?, 'PENDIENTE', 'Disponible para cubrir'
                );
                """, claimId, orgId, dropId, candidateEmpId);
        assertThat(insertedClaim).isEqualTo(1);

        // 4. Registrar evento de auditoría
        int insertedEvent = jdbc.update("""
                INSERT INTO shift_drop_events (
                    id, organization_id, shift_drop_id, sequence_number, previous_status, new_status,
                    actor_type, actor_user_id, correlation_id
                ) VALUES (
                    ?, ?, ?, 1, NULL, 'DISPONIBLE_EN_BOLSA', 'USER', ?, ?
                );
                """, eventId, orgId, dropId, authorUserId, UUID.randomUUID());
        assertThat(insertedEvent).isEqualTo(1);

        // 5. Crear ChangeSet con tipo APROBACION_CESION
        UUID approvalChangeSetId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO planning_change_sets (
                    id, organization_id, schedule_id, change_type, actor_user_id, policy_version_id,
                    empty_schedule_confirmed, validation_fingerprint, validation_schema_version, correlation_id
                ) VALUES (
                    ?, ?, ?, 'APROBACION_CESION', ?, ?, 0, ?, 1, ?
                );
                """, approvalChangeSetId, orgId, scheduleId, authorUserId, policyVersionId, new byte[32], UUID.randomUUID());

        // 6. Crear publicación con origen CESION
        UUID approvalPubId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO schedule_publications (
                    id, organization_id, schedule_id, publication_number, previous_publication_id,
                    policy_version_id, timezone_id_snapshot, origin, change_set_id
                ) VALUES (
                    ?, ?, ?, 2, ?, ?, 'America/Bogota', 'CESION', ?
                );
                """, approvalPubId, orgId, scheduleId, publicationId, policyVersionId, approvalChangeSetId);

        // 7. Adjudicar y resolver cesión a APROBADA
        jdbc.update("UPDATE shift_drop_claims SET status = 'APROBADA' WHERE id = ?;", claimId);

        int updatedDrop = jdbc.update("""
                UPDATE shift_drop_requests
                SET status = 'APROBADA',
                    resolved_at = SYSUTCDATETIME(),
                    adjudicated_claim_id = ?,
                    applied_change_set_id = ?,
                    lock_version = lock_version + 1
                WHERE id = ?;
                """, claimId, approvalChangeSetId, dropId);
        assertThat(updatedDrop).isEqualTo(1);

        // 8. Liberar reserva
        int deletedRes = jdbc.update("DELETE FROM shift_drop_reservations WHERE organization_id = ? AND shift_drop_id = ?;", orgId, dropId);
        assertThat(deletedRes).isEqualTo(1);
    }

    @Test
    @Order(2)
    @DisplayName("2. Unicidad: no se permite duplicar la reserva en la misma asignación")
    void testDuplicateReservationRejected() {
        UUID drop1Id = UUID.randomUUID();
        UUID drop2Id = UUID.randomUUID();
        OffsetDateTime startsAt = OffsetDateTime.of(2026, 11, 23, 8, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime endsAt = OffsetDateTime.of(2026, 11, 23, 16, 0, 0, 0, ZoneOffset.UTC);

        // Crear Drop 1
        jdbc.update("""
                INSERT INTO shift_drop_requests (
                    id, organization_id, schedule_id, site_id, assignment_id, source_publication_id,
                    source_revision_id, titular_employee_id, position_id, starts_at, ends_at, status, expires_at
                ) VALUES (
                    ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'DISPONIBLE_EN_BOLSA', ?
                );
                """, drop1Id, orgId, scheduleId, siteAId, assignmentId, publicationId, revisionId, titularEmpId, posId, startsAt, endsAt, startsAt);

        // Reservar asignación para Drop 1
        jdbc.update("""
                INSERT INTO shift_drop_reservations (organization_id, assignment_id, shift_drop_id)
                VALUES (?, ?, ?);
                """, orgId, assignmentId, drop1Id);

        // Intentar reservar la MISMA asignación para Drop 2 (debe fallar por pk_shift_drop_reservations)
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO shift_drop_reservations (organization_id, assignment_id, shift_drop_id)
                VALUES (?, ?, ?);
                """, orgId, assignmentId, drop2Id))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @Order(3)
    @DisplayName("3. Clave compuesta: rechaza cesión con sede que no pertenece al cuadrante")
    void testCrossReferenceScheduleSiteRejected() {
        UUID dropId = UUID.randomUUID();
        OffsetDateTime startsAt = OffsetDateTime.of(2026, 11, 23, 8, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime endsAt = OffsetDateTime.of(2026, 11, 23, 16, 0, 0, 0, ZoneOffset.UTC);

        // scheduleId pertenece a siteAId. Intentar pasar siteBId debe fallar por fk_shift_drop_schedule_site
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO shift_drop_requests (
                    id, organization_id, schedule_id, site_id, assignment_id, source_publication_id,
                    source_revision_id, titular_employee_id, position_id, starts_at, ends_at, status, expires_at
                ) VALUES (
                    ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'DISPONIBLE_EN_BOLSA', ?
                );
                """, dropId, orgId, scheduleId, siteBId, assignmentId, publicationId, revisionId, titularEmpId, posId, startsAt, endsAt, startsAt))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @Order(4)
    @DisplayName("4. Clave compuesta: rechaza cesión con asignación de otro cuadrante")
    void testCrossReferenceScheduleAssignmentRejected() {
        UUID schedule2Id = UUID.randomUUID();
        UUID dropId = UUID.randomUUID();
        LocalDate weekStart2 = LocalDate.of(2026, 11, 30);
        OffsetDateTime startsAt = OffsetDateTime.of(2026, 11, 30, 8, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime endsAt = OffsetDateTime.of(2026, 11, 30, 16, 0, 0, 0, ZoneOffset.UTC);

        // Crear Schedule 2 en Site A
        jdbc.update("""
                INSERT INTO schedules (id, organization_id, site_id, week_start, lock_version)
                VALUES (?, ?, ?, ?, 0);
                """, schedule2Id, orgId, siteAId, java.sql.Date.valueOf(weekStart2));

        // Intentar registrar cesión en schedule2Id con assignmentId (que pertenece a scheduleId)
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO shift_drop_requests (
                    id, organization_id, schedule_id, site_id, assignment_id, source_publication_id,
                    source_revision_id, titular_employee_id, position_id, starts_at, ends_at, status, expires_at
                ) VALUES (
                    ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'DISPONIBLE_EN_BOLSA', ?
                );
                """, dropId, orgId, schedule2Id, siteAId, assignmentId, publicationId, revisionId, titularEmpId, posId, startsAt, endsAt, startsAt))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @Order(5)
    @DisplayName("5. Clave compuesta: rechaza revisión que no corresponde a la asignación en la publicación")
    void testCrossReferencePublicationAssignmentRevisionRejected() {
        UUID alienRevisionId = UUID.randomUUID();
        UUID dropId = UUID.randomUUID();
        OffsetDateTime startsAt = OffsetDateTime.of(2026, 11, 23, 8, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime endsAt = OffsetDateTime.of(2026, 11, 23, 16, 0, 0, 0, ZoneOffset.UTC);

        // Crear una revisión ajena en assignment_revisions
        jdbc.update("""
                INSERT INTO assignment_revisions (
                    id, organization_id, schedule_id, assignment_id, revision_number, employee_id,
                    position_id, starts_at, ends_at, employee_name_snapshot, position_name_snapshot,
                    created_by_user_id
                ) VALUES (
                    ?, ?, ?, ?, 2, ?, ?, ?, ?, 'Ana Titular', 'Cajero Polivalente', ?
                );
                """, alienRevisionId, orgId, scheduleId, assignmentId, titularEmpId, posId, startsAt, endsAt, authorUserId);

        // Intentar registrar cesión con alienRevisionId en publicationId (no está en publication_assignments)
        // Debe fallar por fk_shift_drop_pub_assignment_rev
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO shift_drop_requests (
                    id, organization_id, schedule_id, site_id, assignment_id, source_publication_id,
                    source_revision_id, titular_employee_id, position_id, starts_at, ends_at, status, expires_at
                ) VALUES (
                    ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'DISPONIBLE_EN_BOLSA', ?
                );
                """, dropId, orgId, scheduleId, siteAId, assignmentId, publicationId, alienRevisionId, titularEmpId, posId, startsAt, endsAt, startsAt))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @Order(6)
    @DisplayName("6. Clave compuesta: rechaza postulación ganadora perteneciente a otra solicitud")
    void testCrossReferenceAdjudicatedClaimFromDifferentDropRejected() {
        UUID drop1Id = UUID.randomUUID();
        UUID drop2Id = UUID.randomUUID();
        UUID claim2Id = UUID.randomUUID();
        OffsetDateTime startsAt = OffsetDateTime.of(2026, 11, 23, 8, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime endsAt = OffsetDateTime.of(2026, 11, 23, 16, 0, 0, 0, ZoneOffset.UTC);

        // Crear Drop 1
        jdbc.update("""
                INSERT INTO shift_drop_requests (
                    id, organization_id, schedule_id, site_id, assignment_id, source_publication_id,
                    source_revision_id, titular_employee_id, position_id, starts_at, ends_at, status, expires_at
                ) VALUES (
                    ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'DISPONIBLE_EN_BOLSA', ?
                );
                """, drop1Id, orgId, scheduleId, siteAId, assignmentId, publicationId, revisionId, titularEmpId, posId, startsAt, endsAt, startsAt);

        // Crear una segunda asignación y revisión para Drop 2
        UUID assignment2Id = UUID.randomUUID();
        UUID revision2Id = UUID.randomUUID();
        jdbc.update("INSERT INTO assignments (id, organization_id, schedule_id) VALUES (?, ?, ?);", assignment2Id, orgId, scheduleId);
        jdbc.update("""
                INSERT INTO assignment_revisions (
                    id, organization_id, schedule_id, assignment_id, revision_number, employee_id,
                    position_id, starts_at, ends_at, employee_name_snapshot, position_name_snapshot, created_by_user_id
                ) VALUES (?, ?, ?, ?, 1, ?, ?, ?, ?, 'Ana Titular', 'Cajero Polivalente', ?);
                """, revision2Id, orgId, scheduleId, assignment2Id, titularEmpId, posId, startsAt, endsAt, authorUserId);
        jdbc.update("""
                INSERT INTO publication_assignments (organization_id, schedule_id, publication_id, assignment_id, assignment_revision_id)
                VALUES (?, ?, ?, ?, ?);
                """, orgId, scheduleId, publicationId, assignment2Id, revision2Id);

        // Crear Drop 2
        jdbc.update("""
                INSERT INTO shift_drop_requests (
                    id, organization_id, schedule_id, site_id, assignment_id, source_publication_id,
                    source_revision_id, titular_employee_id, position_id, starts_at, ends_at, status, expires_at
                ) VALUES (
                    ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'DISPONIBLE_EN_BOLSA', ?
                );
                """, drop2Id, orgId, scheduleId, siteAId, assignment2Id, publicationId, revision2Id, titularEmpId, posId, startsAt, endsAt, startsAt);

        // Crear claim2Id perteneciente estrictamente a Drop 2
        jdbc.update("""
                INSERT INTO shift_drop_claims (
                    id, organization_id, shift_drop_id, candidate_employee_id, status, candidate_note
                ) VALUES (
                    ?, ?, ?, ?, 'PENDIENTE', 'Nota claim 2'
                );
                """, claim2Id, orgId, drop2Id, candidateEmpId);

        // Intentar adjudicar Drop 1 con claim2Id (perteneciente a Drop 2)
        // Debe fallar por fk_shift_drop_adjudicated_claim
        assertThatThrownBy(() -> jdbc.update("""
                UPDATE shift_drop_requests
                SET status = 'APROBADA',
                    resolved_at = SYSUTCDATETIME(),
                    adjudicated_claim_id = ?,
                    applied_change_set_id = ?
                WHERE id = ?;
                """, claim2Id, changeSetId, drop1Id))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @Order(7)
    @DisplayName("7. Clave compuesta: rechaza reserva con asignación discrepante con la solicitud")
    void testCrossReferenceReservationAssignmentMismatchRejected() {
        UUID dropId = UUID.randomUUID();
        UUID alienAssignmentId = UUID.randomUUID();
        OffsetDateTime startsAt = OffsetDateTime.of(2026, 11, 23, 8, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime endsAt = OffsetDateTime.of(2026, 11, 23, 16, 0, 0, 0, ZoneOffset.UTC);

        // Crear Drop para assignmentId
        jdbc.update("""
                INSERT INTO shift_drop_requests (
                    id, organization_id, schedule_id, site_id, assignment_id, source_publication_id,
                    source_revision_id, titular_employee_id, position_id, starts_at, ends_at, status, expires_at
                ) VALUES (
                    ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'DISPONIBLE_EN_BOLSA', ?
                );
                """, dropId, orgId, scheduleId, siteAId, assignmentId, publicationId, revisionId, titularEmpId, posId, startsAt, endsAt, startsAt);

        // Crear otra asignación
        jdbc.update("INSERT INTO assignments (id, organization_id, schedule_id) VALUES (?, ?, ?);", alienAssignmentId, orgId, scheduleId);

        // Intentar insertar reserva para dropId pero indicando alienAssignmentId
        // Debe fallar por fk_shift_drop_res_drop_assignment
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO shift_drop_reservations (organization_id, assignment_id, shift_drop_id)
                VALUES (?, ?, ?);
                """, orgId, alienAssignmentId, dropId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @Order(8)
    @DisplayName("8. Restricciones CHECK: coherencia de resolución de cesión")
    void testResolutionCheckConstraints() {
        UUID dropId = UUID.randomUUID();
        OffsetDateTime startsAt = OffsetDateTime.of(2026, 11, 23, 8, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime endsAt = OffsetDateTime.of(2026, 11, 23, 16, 0, 0, 0, ZoneOffset.UTC);

        // 1. DISPONIBLE_EN_BOLSA no puede tener resolved_at
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO shift_drop_requests (
                    id, organization_id, schedule_id, site_id, assignment_id, source_publication_id,
                    source_revision_id, titular_employee_id, position_id, starts_at, ends_at, status, expires_at, resolved_at
                ) VALUES (
                    ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'DISPONIBLE_EN_BOLSA', ?, SYSUTCDATETIME()
                );
                """, dropId, orgId, scheduleId, siteAId, assignmentId, publicationId, revisionId, titularEmpId, posId, startsAt, endsAt, startsAt))
                .isInstanceOf(DataIntegrityViolationException.class);

        // 2. APROBADA no puede tener adjudicated_claim_id NULL
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO shift_drop_requests (
                    id, organization_id, schedule_id, site_id, assignment_id, source_publication_id,
                    source_revision_id, titular_employee_id, position_id, starts_at, ends_at, status, expires_at, resolved_at, applied_change_set_id
                ) VALUES (
                    ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'APROBADA', ?, SYSUTCDATETIME(), ?
                );
                """, dropId, orgId, scheduleId, siteAId, assignmentId, publicationId, revisionId, titularEmpId, posId, startsAt, endsAt, startsAt, changeSetId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
