package com.turnoshift.persistence;

import com.turnoshift.shiftdrop.domain.InvalidShiftDropActionException;
import com.turnoshift.shiftdrop.domain.ShiftDropClaim;
import com.turnoshift.shiftdrop.domain.ShiftDropClaimConflictException;
import com.turnoshift.shiftdrop.domain.ShiftDropClaimStatus;
import com.turnoshift.shiftdrop.domain.ShiftDropConflictException;
import com.turnoshift.shiftdrop.domain.ShiftDropEvent;
import com.turnoshift.shiftdrop.domain.ShiftDropRequest;
import com.turnoshift.shiftdrop.domain.ShiftDropReservation;
import com.turnoshift.shiftdrop.domain.ShiftDropReservationConflictException;
import com.turnoshift.shiftdrop.domain.ShiftDropStatus;
import com.turnoshift.shiftdrop.infrastructure.persistence.JdbcShiftDropClaimRepository;
import com.turnoshift.shiftdrop.infrastructure.persistence.JdbcShiftDropRequestRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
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
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pruebas de integración focalizadas de persistencia Spring JDBC en SQL Server real (turnoshift_test_b5).
 * Entrega 5.2 — Bloque 5: Cesión Unilateral y Bolsa de Cobertura.
 *
 * <p>Cubre:
 * <ul>
 *   <li>Escritura y recarga atómica de solicitudes de cesión, reservas y eventos.</li>
 *   <li>Gestión y ciclo de vida de postulaciones con descarte en lote de postulaciones pendientes.</li>
 *   <li>Conflicto de versión optimista (lock_version) en actualizaciones de solicitudes.</li>
 *   <li>Conflicto de versión optimista en actualizaciones de postulaciones.</li>
 *   <li>Aislamiento estricto multi-tenant entre organizaciones independientes.</li>
 *   <li>Validación de invariantes de dominio y transiciones terminales.</li>
 * </ul>
 */
@DisplayName("IT Real SQL Server: Bloque 5 (5.2) — Puertos y Persistencia JDBC de Cesión y Postulaciones")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ShiftDropPersistenceSqlServerIT {

    private static final String TEST_DB_NAME = "turnoshift_test_b5";
    private static JdbcTemplate jdbc;
    private static JdbcShiftDropRequestRepository dropRepo;
    private static JdbcShiftDropClaimRepository claimRepo;

    // Fixtures de prueba por test
    private UUID orgId;
    private UUID siteAId;
    private UUID siteBId;
    private UUID posId;
    private UUID titularEmpId;
    private UUID candidateEmpId;
    private UUID candidate2EmpId;
    private UUID authorUserId;
    private UUID policyVersionId;
    private UUID scheduleId;
    private UUID assignmentId;
    private UUID revisionId;
    private UUID publicationId;
    private UUID changeSetId;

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
        dropRepo = new JdbcShiftDropRequestRepository(jdbc);
        claimRepo = new JdbcShiftDropClaimRepository(jdbc);
    }

    @BeforeEach
    void setUpTestData() {
        orgId = UUID.randomUUID();
        siteAId = UUID.randomUUID();
        siteBId = UUID.randomUUID();
        posId = UUID.randomUUID();
        titularEmpId = UUID.randomUUID();
        candidateEmpId = UUID.randomUUID();
        candidate2EmpId = UUID.randomUUID();
        authorUserId = UUID.randomUUID();
        policyVersionId = UUID.randomUUID();
        scheduleId = UUID.randomUUID();
        assignmentId = UUID.randomUUID();
        revisionId = UUID.randomUUID();
        publicationId = UUID.randomUUID();
        changeSetId = UUID.randomUUID();

        setUpOrganizationFixture(orgId, siteAId, siteBId, posId, titularEmpId, candidateEmpId, candidate2EmpId,
                authorUserId, policyVersionId, scheduleId, assignmentId, revisionId, publicationId, changeSetId);
    }

    private void setUpOrganizationFixture(
            UUID oId, UUID sAId, UUID sBId, UUID pId, UUID tEmpId, UUID cEmpId, UUID c2EmpId,
            UUID aUserId, UUID polVerId, UUID schId, UUID aId, UUID revId, UUID pubId, UUID csId
    ) {
        // 1. Organismo
        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org B5 Persistence Test', 'ACTIVA', 'America/Bogota', 50, 10);
                """, oId, "ORG-" + oId.toString().substring(0, 8).toUpperCase());

        // 2. Sedes A y B
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, 'SITE-A', 'Sede Centro', 1);
                """, sAId, oId);

        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, 'SITE-B', 'Sede Norte', 1);
                """, sBId, oId);

        // 3. Puesto
        jdbc.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, 'CAJERO', 'Cajero Polivalente', 1);
                """, pId, oId);

        // 4. Colaboradores y Usuario
        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Ana Titular', ?, ?, 1);
                """, tEmpId, oId, "EMP-TITULAR-" + oId.toString().substring(0, 6).toUpperCase(), pId, sAId);

        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Carlos Candidato', ?, ?, 1);
                """, cEmpId, oId, "EMP-CANDIDATO-" + oId.toString().substring(0, 6).toUpperCase(), pId, sAId);

        if (c2EmpId != null) {
            jdbc.update("""
                    INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                    VALUES (?, ?, ?, 'Diana Candidata', ?, ?, 1);
                    """, c2EmpId, oId, "EMP-CAND-2-" + oId.toString().substring(0, 6).toUpperCase(), pId, sAId);
        }

        String email = "admin." + oId.toString().substring(0, 8) + "@test.com";
        jdbc.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, password_hash, role_code, is_active, employee_id)
                VALUES (?, ?, ?, ?, 'Admin Test', 'hash_test', 'ADMINISTRADOR', 1, ?);
                """, aUserId, oId, email, email.toLowerCase(), tEmpId);

        // 5. Política operativa
        jdbc.update("""
                INSERT INTO planning_policy_versions (
                    id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes,
                    created_by_user_id, change_reason
                ) VALUES (
                    ?, ?, 1, 660, 2400, ?, 'Version inicial de prueba'
                );
                """, polVerId, oId, aUserId);

        jdbc.update("""
                UPDATE organizations SET current_policy_version_id = ? WHERE id = ?;
                """, polVerId, oId);

        // 6. Horario Semanal (Site A, Lunes)
        LocalDate weekStart = LocalDate.of(2026, 11, 23);
        jdbc.update("""
                INSERT INTO schedules (id, organization_id, site_id, week_start, lock_version)
                VALUES (?, ?, ?, ?, 0);
                """, schId, oId, sAId, java.sql.Date.valueOf(weekStart));

        // 7. Borrador, Change set y Publicación inicial
        UUID draftId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO schedule_drafts (id, organization_id, schedule_id, created_by_user_id)
                VALUES (?, ?, ?, ?);
                """, draftId, oId, schId, aUserId);

        jdbc.update("""
                INSERT INTO planning_change_sets (
                    id, organization_id, schedule_id, change_type, actor_user_id, policy_version_id,
                    source_draft_id, empty_schedule_confirmed, validation_fingerprint, validation_schema_version, correlation_id
                ) VALUES (
                    ?, ?, ?, 'PUBLICACION_BORRADOR', ?, ?, ?, 0, ?, 1, ?
                );
                """, csId, oId, schId, aUserId, polVerId, draftId, new byte[32], UUID.randomUUID());

        jdbc.update("""
                INSERT INTO schedule_publications (
                    id, organization_id, schedule_id, publication_number, previous_publication_id,
                    policy_version_id, timezone_id_snapshot, origin, change_set_id
                ) VALUES (
                    ?, ?, ?, 1, NULL, ?, 'America/Bogota', 'INICIAL', ?
                );
                """, pubId, oId, schId, polVerId, csId);

        jdbc.update("""
                UPDATE schedules SET current_publication_id = ? WHERE id = ?;
                """, pubId, schId);

        // 8. Asignación y Revisión Inicial
        jdbc.update("""
                INSERT INTO assignments (id, organization_id, schedule_id)
                VALUES (?, ?, ?);
                """, aId, oId, schId);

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
                """, revId, oId, schId, aId, tEmpId, pId, startsAt, endsAt, aUserId);

        // 9. Enlace en publication_assignments
        jdbc.update("""
                INSERT INTO publication_assignments (
                    organization_id, schedule_id, publication_id, assignment_id, assignment_revision_id
                ) VALUES (
                    ?, ?, ?, ?, ?
                );
                """, oId, schId, pubId, aId, revId);
    }

    @Test
    @Order(1)
    @DisplayName("1. Escritura y recarga atómica de cesión, reserva y evento inicial")
    void testCreateAndReloadShiftDropAtomic() {
        UUID dropId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-20T10:00:00Z");
        Instant startsAt = Instant.parse("2026-11-23T08:00:00Z");
        Instant endsAt = Instant.parse("2026-11-23T16:00:00Z");
        Instant expiresAt = startsAt;

        ShiftDropRequest request = ShiftDropRequest.create(
                dropId, orgId, scheduleId, siteAId, assignmentId, publicationId, revisionId,
                titularEmpId, posId, startsAt, endsAt, "Motivo personal de cesión", expiresAt, now
        );

        ShiftDropReservation reservation = new ShiftDropReservation(orgId, assignmentId, dropId, now);

        ShiftDropEvent event = new ShiftDropEvent(
                UUID.randomUUID(), orgId, dropId, 1, null, ShiftDropStatus.DISPONIBLE_EN_BOLSA,
                "USER", authorUserId, null, "CREATE", "Solicitud inicial de cesión",
                UUID.randomUUID(), now
        );

        ShiftDropRequest persisted = dropRepo.createShiftDropAtomic(request, reservation, event);

        assertThat(persisted).isNotNull();
        assertThat(persisted.id()).isEqualTo(dropId);
        assertThat(persisted.organizationId()).isEqualTo(orgId);
        assertThat(persisted.status()).isEqualTo(ShiftDropStatus.DISPONIBLE_EN_BOLSA);
        assertThat(persisted.lockVersion()).isEqualTo(0L);
        assertThat(persisted.reasonNote()).isEqualTo("Motivo personal de cesión");

        // Verificación de recarga vía findById
        Optional<ShiftDropRequest> reloaded = dropRepo.findById(orgId, dropId);
        assertThat(reloaded).isPresent();
        assertThat(reloaded.get().titularEmployeeId()).isEqualTo(titularEmpId);
        assertThat(reloaded.get().positionId()).isEqualTo(posId);
        assertThat(reloaded.get().startsAt()).isEqualTo(startsAt);
        assertThat(reloaded.get().endsAt()).isEqualTo(endsAt);

        // Verificación de reserva
        assertThat(dropRepo.isAssignmentReserved(orgId, assignmentId)).isTrue();
        Optional<ShiftDropReservation> resOpt = dropRepo.findReservationByAssignment(orgId, assignmentId);
        assertThat(resOpt).isPresent();
        assertThat(resOpt.get().shiftDropId()).isEqualTo(dropId);

        // Verificación de eventos de auditoría
        List<ShiftDropEvent> events = dropRepo.findEventsByDropId(orgId, dropId);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).sequenceNumber()).isEqualTo(1);
        assertThat(events.get(0).newStatus()).isEqualTo(ShiftDropStatus.DISPONIBLE_EN_BOLSA);
        assertThat(dropRepo.getNextEventSequenceNumber(orgId, dropId)).isEqualTo(2);

        // Verificación de consulta findByTitularEmployee
        List<ShiftDropRequest> titularDrops = dropRepo.findByTitularEmployee(orgId, titularEmpId);
        assertThat(titularDrops).hasSize(1);
        assertThat(titularDrops.get(0).id()).isEqualTo(dropId);

        // Verificación de consulta findAvailableInPool
        List<ShiftDropRequest> poolDrops = dropRepo.findAvailableInPool(orgId, siteAId, now);
        assertThat(poolDrops).hasSize(1);
        assertThat(poolDrops.get(0).id()).isEqualTo(dropId);
    }

    @Test
    @Order(2)
    @DisplayName("2. Conflicto de reserva duplicada en la misma asignación lanza ShiftDropReservationConflictException")
    void testDuplicateReservationThrowsConflict() {
        UUID dropId1 = UUID.randomUUID();
        UUID dropId2 = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-20T10:00:00Z");
        Instant startsAt = Instant.parse("2026-11-23T08:00:00Z");
        Instant endsAt = Instant.parse("2026-11-23T16:00:00Z");

        ShiftDropRequest request1 = ShiftDropRequest.create(
                dropId1, orgId, scheduleId, siteAId, assignmentId, publicationId, revisionId,
                titularEmpId, posId, startsAt, endsAt, "Primera cesión", startsAt, now
        );
        ShiftDropReservation reservation1 = new ShiftDropReservation(orgId, assignmentId, dropId1, now);
        ShiftDropEvent event1 = new ShiftDropEvent(
                UUID.randomUUID(), orgId, dropId1, 1, null, ShiftDropStatus.DISPONIBLE_EN_BOLSA,
                "USER", authorUserId, null, "CREATE", "Primera cesión", UUID.randomUUID(), now
        );
        dropRepo.createShiftDropAtomic(request1, reservation1, event1);

        ShiftDropRequest request2 = ShiftDropRequest.create(
                dropId2, orgId, scheduleId, siteAId, assignmentId, publicationId, revisionId,
                titularEmpId, posId, startsAt, endsAt, "Segunda cesión conflictiva", startsAt, now
        );
        ShiftDropReservation reservation2 = new ShiftDropReservation(orgId, assignmentId, dropId2, now);
        ShiftDropEvent event2 = new ShiftDropEvent(
                UUID.randomUUID(), orgId, dropId2, 1, null, ShiftDropStatus.DISPONIBLE_EN_BOLSA,
                "USER", authorUserId, null, "CREATE", "Segunda cesión conflictiva", UUID.randomUUID(), now
        );

        assertThatThrownBy(() -> dropRepo.createShiftDropAtomic(request2, reservation2, event2))
                .isInstanceOf(ShiftDropReservationConflictException.class);
    }

    @Test
    @Order(3)
    @DisplayName("3. Ciclo de vida de postulaciones: inserción, consulta, descarte en lote y retiro voluntario")
    void testShiftDropClaimsLifecycleAndBatchDiscard() {
        UUID dropId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-20T10:00:00Z");
        Instant startsAt = Instant.parse("2026-11-23T08:00:00Z");
        Instant endsAt = Instant.parse("2026-11-23T16:00:00Z");

        ShiftDropRequest request = ShiftDropRequest.create(
                dropId, orgId, scheduleId, siteAId, assignmentId, publicationId, revisionId,
                titularEmpId, posId, startsAt, endsAt, "Cesión para postulación", startsAt, now
        );
        dropRepo.createShiftDropAtomic(
                request,
                new ShiftDropReservation(orgId, assignmentId, dropId, now),
                new ShiftDropEvent(UUID.randomUUID(), orgId, dropId, 1, null, ShiftDropStatus.DISPONIBLE_EN_BOLSA,
                        "USER", authorUserId, null, "CREATE", "Inicial", UUID.randomUUID(), now)
        );

        // 1. Insertar Postulación de Carlos (Candidato 1)
        UUID claim1Id = UUID.randomUUID();
        ShiftDropClaim claim1 = ShiftDropClaim.create(claim1Id, orgId, dropId, candidateEmpId, "Disponible para cubrir", now);
        ShiftDropClaim persistedClaim1 = claimRepo.insert(claim1);
        assertThat(persistedClaim1.status()).isEqualTo(ShiftDropClaimStatus.PENDIENTE);
        assertThat(persistedClaim1.lockVersion()).isEqualTo(0L);

        // 2. Insertar Postulación de Diana (Candidato 2)
        UUID claim2Id = UUID.randomUUID();
        ShiftDropClaim claim2 = ShiftDropClaim.create(claim2Id, orgId, dropId, candidate2EmpId, "Puedo doblar turno", now);
        ShiftDropClaim persistedClaim2 = claimRepo.insert(claim2);
        assertThat(persistedClaim2.status()).isEqualTo(ShiftDropClaimStatus.PENDIENTE);

        // 3. Consulta de postulaciones por cesión
        List<ShiftDropClaim> claims = claimRepo.findByShiftDropId(orgId, dropId);
        assertThat(claims).hasSize(2);

        // 4. Intento de postulación duplicada para el mismo candidato lanza ShiftDropClaimConflictException
        ShiftDropClaim duplicateClaim = ShiftDropClaim.create(UUID.randomUUID(), orgId, dropId, candidateEmpId, "Postulación repetida", now);
        assertThatThrownBy(() -> claimRepo.insert(duplicateClaim))
                .isInstanceOf(ShiftDropClaimConflictException.class);

        // 5. Adjudicación y Aprobación de la postulación ganadora (claim1)
        Instant approvalTime = Instant.parse("2026-11-21T09:00:00Z");
        ShiftDropClaim approvedClaim1 = persistedClaim1.approve(approvalTime);
        ShiftDropClaim updatedClaim1 = claimRepo.updateStatusWithOptimisticLock(approvedClaim1);
        assertThat(updatedClaim1.status()).isEqualTo(ShiftDropClaimStatus.APROBADA);
        assertThat(updatedClaim1.lockVersion()).isEqualTo(1L);

        // 6. Descarte en lote de postulaciones no ganadoras
        int discardedCount = claimRepo.discardOtherPendingClaims(
                orgId, dropId, claim1Id, "Adjudicado a Carlos Candidato", approvalTime
        );
        assertThat(discardedCount).isEqualTo(1);

        Optional<ShiftDropClaim> reloadedClaim2 = claimRepo.findById(orgId, claim2Id);
        assertThat(reloadedClaim2).isPresent();
        assertThat(reloadedClaim2.get().status()).isEqualTo(ShiftDropClaimStatus.DESCARTADA);
        assertThat(reloadedClaim2.get().rejectionReason()).isEqualTo("Adjudicado a Carlos Candidato");
        assertThat(reloadedClaim2.get().lockVersion()).isEqualTo(1L);

        // 7. Retiro voluntario (cancelación) de postulación
        UUID extraEmpId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Elena Extra', ?, ?, 1);
                """, extraEmpId, orgId, "EMP-EXTRA-" + orgId.toString().substring(0, 6).toUpperCase(), posId, siteAId);

        UUID claim3Id = UUID.randomUUID();
        ShiftDropClaim claim3 = ShiftDropClaim.create(claim3Id, orgId, dropId, extraEmpId, "Postulo pero luego cancelo", now);
        claimRepo.insert(claim3);

        ShiftDropClaim cancelledClaim3 = claim3.cancel(approvalTime);
        ShiftDropClaim updatedClaim3 = claimRepo.updateStatusWithOptimisticLock(cancelledClaim3);
        assertThat(updatedClaim3.status()).isEqualTo(ShiftDropClaimStatus.CANCELADA);
        assertThat(updatedClaim3.lockVersion()).isEqualTo(1L);
    }

    @Test
    @Order(4)
    @DisplayName("4. Conflicto de versión optimista en actualización de solicitud lanza ShiftDropConflictException")
    void testOptimisticLockConflictOnShiftDropUpdate() {
        UUID dropId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-20T10:00:00Z");
        Instant startsAt = Instant.parse("2026-11-23T08:00:00Z");
        Instant endsAt = Instant.parse("2026-11-23T16:00:00Z");

        ShiftDropRequest request = ShiftDropRequest.create(
                dropId, orgId, scheduleId, siteAId, assignmentId, publicationId, revisionId,
                titularEmpId, posId, startsAt, endsAt, "Cesión para test de concurrencia", startsAt, now
        );
        dropRepo.createShiftDropAtomic(
                request,
                new ShiftDropReservation(orgId, assignmentId, dropId, now),
                new ShiftDropEvent(UUID.randomUUID(), orgId, dropId, 1, null, ShiftDropStatus.DISPONIBLE_EN_BOLSA,
                        "USER", authorUserId, null, "CREATE", "Inicial", UUID.randomUUID(), now)
        );

        // Hilo A obtiene la versión 0 y retira la cesión
        ShiftDropRequest dropVersion0A = dropRepo.findById(orgId, dropId).orElseThrow();
        Instant withdrawTime = Instant.parse("2026-11-21T10:00:00Z");
        ShiftDropRequest withdrawn = dropVersion0A.withdraw("Titular retira voluntariamente", withdrawTime);

        ShiftDropEvent withdrawEvent = new ShiftDropEvent(
                UUID.randomUUID(), orgId, dropId, 2, ShiftDropStatus.DISPONIBLE_EN_BOLSA,
                ShiftDropStatus.RETIRADA, "USER", authorUserId, null, "WITHDRAW",
                "Titular retira voluntariamente", UUID.randomUUID(), withdrawTime
        );

        ShiftDropRequest updated = dropRepo.updateStatusWithOptimisticLock(withdrawn, true, withdrawEvent);
        assertThat(updated.status()).isEqualTo(ShiftDropStatus.RETIRADA);
        assertThat(updated.lockVersion()).isEqualTo(1L);

        // La reserva debió liberarse
        assertThat(dropRepo.isAssignmentReserved(orgId, assignmentId)).isFalse();

        // Hilo B concurrente intenta rechazar usando la versión desactualizada (lock_version 0)
        ShiftDropRequest dropVersion0B = dropVersion0A; // Conserva lockVersion 0
        ShiftDropRequest rejectedConflict = dropVersion0B.reject("Rechazado por supervisor concurrente", withdrawTime);

        ShiftDropEvent rejectEvent = new ShiftDropEvent(
                UUID.randomUUID(), orgId, dropId, 3, ShiftDropStatus.DISPONIBLE_EN_BOLSA,
                ShiftDropStatus.RECHAZADA, "USER", authorUserId, null, "REJECT",
                "Rechazo tardío", UUID.randomUUID(), withdrawTime
        );

        assertThatThrownBy(() -> dropRepo.updateStatusWithOptimisticLock(rejectedConflict, false, rejectEvent))
                .isInstanceOf(ShiftDropConflictException.class)
                .hasMessageContaining("lock_version mismatch");
    }

    @Test
    @Order(5)
    @DisplayName("5. Conflicto de versión optimista en actualización de postulación lanza ShiftDropClaimConflictException")
    void testOptimisticLockConflictOnShiftDropClaimUpdate() {
        UUID dropId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-20T10:00:00Z");
        Instant startsAt = Instant.parse("2026-11-23T08:00:00Z");
        Instant endsAt = Instant.parse("2026-11-23T16:00:00Z");

        ShiftDropRequest request = ShiftDropRequest.create(
                dropId, orgId, scheduleId, siteAId, assignmentId, publicationId, revisionId,
                titularEmpId, posId, startsAt, endsAt, "Cesión para postulación concurrente", startsAt, now
        );
        dropRepo.createShiftDropAtomic(
                request,
                new ShiftDropReservation(orgId, assignmentId, dropId, now),
                new ShiftDropEvent(UUID.randomUUID(), orgId, dropId, 1, null, ShiftDropStatus.DISPONIBLE_EN_BOLSA,
                        "USER", authorUserId, null, "CREATE", "Inicial", UUID.randomUUID(), now)
        );

        UUID claimId = UUID.randomUUID();
        ShiftDropClaim claim = ShiftDropClaim.create(claimId, orgId, dropId, candidateEmpId, "Postulación inicial", now);
        claimRepo.insert(claim);

        // Hilo A actualiza (rechaza)
        ShiftDropClaim claimA = claimRepo.findById(orgId, claimId).orElseThrow();
        ShiftDropClaim rejectedClaim = claimA.reject("No cumple perfil", now);
        claimRepo.updateStatusWithOptimisticLock(rejectedClaim);

        // Hilo B concurrente intenta cancelar la versión antigua (lock_version 0)
        ShiftDropClaim claimBStale = claimA;
        ShiftDropClaim cancelledStale = claimBStale.cancel(now);

        assertThatThrownBy(() -> claimRepo.updateStatusWithOptimisticLock(cancelledStale))
                .isInstanceOf(ShiftDropClaimConflictException.class)
                .hasMessageContaining("lock_version mismatch");
    }

    @Test
    @Order(6)
    @DisplayName("6. Aislamiento Multi-Tenant estricto entre organizaciones independientes")
    void testMultiTenantIsolation() {
        UUID dropAId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-20T10:00:00Z");
        Instant startsAt = Instant.parse("2026-11-23T08:00:00Z");
        Instant endsAt = Instant.parse("2026-11-23T16:00:00Z");

        ShiftDropRequest requestA = ShiftDropRequest.create(
                dropAId, orgId, scheduleId, siteAId, assignmentId, publicationId, revisionId,
                titularEmpId, posId, startsAt, endsAt, "Cesión Org A", startsAt, now
        );
        dropRepo.createShiftDropAtomic(
                requestA,
                new ShiftDropReservation(orgId, assignmentId, dropAId, now),
                new ShiftDropEvent(UUID.randomUUID(), orgId, dropAId, 1, null, ShiftDropStatus.DISPONIBLE_EN_BOLSA,
                        "USER", authorUserId, null, "CREATE", "Org A", UUID.randomUUID(), now)
        );

        UUID claimAId = UUID.randomUUID();
        ShiftDropClaim claimA = ShiftDropClaim.create(claimAId, orgId, dropAId, candidateEmpId, "Postulación Org A", now);
        claimRepo.insert(claimA);

        // Crear Organización B completamente independiente
        UUID orgBId = UUID.randomUUID();
        UUID siteB1Id = UUID.randomUUID();
        UUID siteB2Id = UUID.randomUUID();
        UUID posBId = UUID.randomUUID();
        UUID titularBId = UUID.randomUUID();
        UUID candidateBId = UUID.randomUUID();
        UUID authorUserBId = UUID.randomUUID();
        UUID policyVerBId = UUID.randomUUID();
        UUID scheduleBId = UUID.randomUUID();
        UUID assignmentBId = UUID.randomUUID();
        UUID revisionBId = UUID.randomUUID();
        UUID publicationBId = UUID.randomUUID();
        UUID changeSetBId = UUID.randomUUID();

        setUpOrganizationFixture(orgBId, siteB1Id, siteB2Id, posBId, titularBId, candidateBId, null,
                authorUserBId, policyVerBId, scheduleBId, assignmentBId, revisionBId, publicationBId, changeSetBId);

        // Aserciones de aislamiento cruzado: Org B NO debe ver ni modificar entidades de Org A
        assertThat(dropRepo.findById(orgBId, dropAId)).isEmpty();
        assertThat(dropRepo.findByTitularEmployee(orgBId, titularEmpId)).isEmpty();
        assertThat(dropRepo.findAvailableInPool(orgBId, siteAId, now)).isEmpty();
        assertThat(dropRepo.findAllByOrganization(orgBId, null)).isEmpty();
        assertThat(dropRepo.isAssignmentReserved(orgBId, assignmentId)).isFalse();
        assertThat(dropRepo.findReservationByAssignment(orgBId, assignmentId)).isEmpty();
        assertThat(dropRepo.findEventsByDropId(orgBId, dropAId)).isEmpty();

        assertThat(claimRepo.findById(orgBId, claimAId)).isEmpty();
        assertThat(claimRepo.findByShiftDropId(orgBId, dropAId)).isEmpty();
        assertThat(claimRepo.findByCandidateEmployeeId(orgBId, candidateEmpId)).isEmpty();
        assertThat(claimRepo.findPendingByEmployeeAndDrop(orgBId, candidateEmpId, dropAId)).isEmpty();

        // Intento de actualización de Org A usando Org B como contexto lanza conflicto
        ShiftDropRequest forgedDropB = new ShiftDropRequest(
                dropAId, orgBId, scheduleId, siteAId, assignmentId, publicationId, revisionId,
                titularEmpId, posId, startsAt, endsAt, ShiftDropStatus.RETIRADA, "Intento ilegítimo",
                startsAt, now, "Retiro cruzado", null, null, 1L, now, now
        );
        ShiftDropEvent forgedEvent = new ShiftDropEvent(
                UUID.randomUUID(), orgBId, dropAId, 2, ShiftDropStatus.DISPONIBLE_EN_BOLSA,
                ShiftDropStatus.RETIRADA, "USER", authorUserBId, null, "WITHDRAW",
                "Ilegítimo", UUID.randomUUID(), now
        );

        assertThatThrownBy(() -> dropRepo.updateStatusWithOptimisticLock(forgedDropB, false, forgedEvent))
                .isInstanceOf(ShiftDropConflictException.class);
    }

    @Test
    @Order(7)
    @DisplayName("7. Invariantes de dominio, coherencia de resolución y transiciones terminales")
    void testDomainInvariantsAndTerminalStateTransitions() {
        UUID dropId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-20T10:00:00Z");
        Instant startsAt = Instant.parse("2026-11-23T08:00:00Z");
        Instant endsAt = Instant.parse("2026-11-23T16:00:00Z");

        // Invariante 1: startsAt debe ser anterior a endsAt
        assertThatThrownBy(() -> ShiftDropRequest.create(
                dropId, orgId, scheduleId, siteAId, assignmentId, publicationId, revisionId,
                titularEmpId, posId, endsAt, startsAt, "Invertido", startsAt, now
        )).isInstanceOf(ShiftDropConflictException.class)
                .hasMessageContaining("startsAt debe ser anterior a endsAt");

        // Invariante 2: duración mínima 15 min y máxima 960 min
        Instant shortEnds = startsAt.plusSeconds(600); // 10 minutos
        assertThatThrownBy(() -> ShiftDropRequest.create(
                dropId, orgId, scheduleId, siteAId, assignmentId, publicationId, revisionId,
                titularEmpId, posId, startsAt, shortEnds, "Muy corto", startsAt, now
        )).isInstanceOf(ShiftDropConflictException.class)
                .hasMessageContaining("entre 15 y 960 minutos");

        // Invariante 3: DISPONIBLE_EN_BOLSA no puede tener resolvedAt
        assertThatThrownBy(() -> new ShiftDropRequest(
                dropId, orgId, scheduleId, siteAId, assignmentId, publicationId, revisionId,
                titularEmpId, posId, startsAt, endsAt, ShiftDropStatus.DISPONIBLE_EN_BOLSA,
                null, startsAt, now, null, null, null, 0L, now, now
        )).isInstanceOf(ShiftDropConflictException.class)
                .hasMessageContaining("DISPONIBLE_EN_BOLSA no puede tener resolvedAt");

        // Invariante 4: APROBADA debe tener resolvedAt, appliedChangeSetId y adjudicatedClaimId
        assertThatThrownBy(() -> new ShiftDropRequest(
                dropId, orgId, scheduleId, siteAId, assignmentId, publicationId, revisionId,
                titularEmpId, posId, startsAt, endsAt, ShiftDropStatus.APROBADA,
                null, startsAt, now, "Aprobado", null, UUID.randomUUID(), 1L, now, now
        )).isInstanceOf(ShiftDropConflictException.class)
                .hasMessageContaining("APROBADA debe tener resolvedAt, appliedChangeSetId y adjudicatedClaimId");

        // Transiciones terminales en ShiftDropRequest: una vez RETIRADA no admite approve, reject ni withdraw
        ShiftDropRequest activeDrop = ShiftDropRequest.create(
                dropId, orgId, scheduleId, siteAId, assignmentId, publicationId, revisionId,
                titularEmpId, posId, startsAt, endsAt, "Activa", startsAt, now
        );
        ShiftDropRequest withdrawnDrop = activeDrop.withdraw("Retirada", now);

        assertThatThrownBy(() -> withdrawnDrop.approve(UUID.randomUUID(), UUID.randomUUID(), "Aprobar retirada", now))
                .isInstanceOf(InvalidShiftDropActionException.class);

        assertThatThrownBy(() -> withdrawnDrop.reject("Rechazar retirada", now))
                .isInstanceOf(InvalidShiftDropActionException.class);

        assertThatThrownBy(() -> withdrawnDrop.withdraw("Re-retirar", now))
                .isInstanceOf(InvalidShiftDropActionException.class);

        // Transiciones terminales en ShiftDropClaim: una vez CANCELADA no admite approve ni reject
        ShiftDropClaim activeClaim = ShiftDropClaim.create(UUID.randomUUID(), orgId, dropId, candidateEmpId, "Activa", now);
        ShiftDropClaim cancelledClaim = activeClaim.cancel(now);

        assertThatThrownBy(() -> cancelledClaim.approve(now))
                .isInstanceOf(InvalidShiftDropActionException.class);

        assertThatThrownBy(() -> cancelledClaim.reject("Rechazar cancelada", now))
                .isInstanceOf(InvalidShiftDropActionException.class);
    }
}
