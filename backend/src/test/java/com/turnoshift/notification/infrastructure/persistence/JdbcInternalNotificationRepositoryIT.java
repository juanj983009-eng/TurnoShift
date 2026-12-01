package com.turnoshift.notification.infrastructure.persistence;

import com.turnoshift.notification.domain.InternalNotification;
import com.turnoshift.notification.domain.NotificationType;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("IT: JdbcInternalNotificationRepository — Idempotencia, Privacidad y Rollback Transaccional (SQL Server Real)")
class JdbcInternalNotificationRepositoryIT {

    private JdbcTemplate jdbcTemplate;
    private DataSourceTransactionManager txManager;
    private JdbcInternalNotificationRepository repository;

    // Identificadores completamente aislados para la prueba (no colisionan con DEMO-2026 ni BETA-2026)
    private final UUID orgA = UUID.randomUUID();
    private final UUID orgB = UUID.randomUUID();
    private final UUID userA = UUID.randomUUID();
    private final UUID userB = UUID.randomUUID();
    private final UUID siteA = UUID.randomUUID();
    private final UUID siteB = UUID.randomUUID();
    private final UUID posA = UUID.randomUUID();
    private final UUID posB = UUID.randomUUID();
    private final UUID emp1 = UUID.randomUUID();
    private final UUID emp2 = UUID.randomUUID();
    private final UUID empB1 = UUID.randomUUID();
    private final UUID policyA = UUID.randomUUID();
    private final UUID policyB = UUID.randomUUID();
    private final List<UUID> createdPubIds = new ArrayList<>();
    private final AtomicInteger weekOffsetCounter = new AtomicInteger(0);

    @BeforeAll
    static void ensureMigrations() {
        Flyway.configure()
                .dataSource("jdbc:sqlserver://localhost:11433;databaseName=turnoshift_dev;encrypt=false", "sa", "ST%2EF@97CDL@JRf2XkKupVb")
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    @BeforeEach
    void setUp() throws Exception {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
        dataSource.setUrl("jdbc:sqlserver://localhost:11433;databaseName=turnoshift_dev;encrypt=false");
        dataSource.setUsername("sa");
        dataSource.setPassword("ST%2EF@97CDL@JRf2XkKupVb");

        this.jdbcTemplate = new JdbcTemplate(dataSource);
        this.txManager = new DataSourceTransactionManager(dataSource);
        this.repository = new JdbcInternalNotificationRepository(jdbcTemplate);

        // 1. Organizaciones aisladas
        jdbcTemplate.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org Test A', 'ACTIVA', 'America/Bogota', 10, 1);
                """, orgA, "TEST-A-" + orgA.toString().substring(0, 8).toUpperCase());

        jdbcTemplate.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org Test B', 'ACTIVA', 'America/Bogota', 10, 1);
                """, orgB, "TEST-B-" + orgB.toString().substring(0, 8).toUpperCase());

        // 2. Usuarios
        jdbcTemplate.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, employee_id)
                VALUES (?, ?, 'testa@test.com', 'testa@test.com', 'Admin A', 'ADMINISTRADOR', NULL);
                """, userA, orgA);

        jdbcTemplate.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, employee_id)
                VALUES (?, ?, 'testb@test.com', 'testb@test.com', 'Admin B', 'ADMINISTRADOR', NULL);
                """, userB, orgB);

        // 3. Políticas
        jdbcTemplate.update("""
                INSERT INTO planning_policy_versions (id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes, effective_at, created_by_user_id, change_reason, created_at)
                VALUES (?, ?, 1, 660, 2400, SYSUTCDATETIME(), ?, 'Politica Test A', SYSUTCDATETIME());
                """, policyA, orgA, userA);

        jdbcTemplate.update("""
                INSERT INTO planning_policy_versions (id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes, effective_at, created_by_user_id, change_reason, created_at)
                VALUES (?, ?, 1, 660, 2400, SYSUTCDATETIME(), ?, 'Politica Test B', SYSUTCDATETIME());
                """, policyB, orgB, userB);

        // 4. Sedes y Puestos
        jdbcTemplate.update("INSERT INTO sites (id, organization_id, code, name, is_active) VALUES (?, ?, 'SITE-A', 'Sede A', 1);", siteA, orgA);
        jdbcTemplate.update("INSERT INTO sites (id, organization_id, code, name, is_active) VALUES (?, ?, 'SITE-B', 'Sede B', 1);", siteB, orgB);

        jdbcTemplate.update("INSERT INTO positions (id, organization_id, code, name, is_active) VALUES (?, ?, 'POS-A', 'Puesto A', 1);", posA, orgA);
        jdbcTemplate.update("INSERT INTO positions (id, organization_id, code, name, is_active) VALUES (?, ?, 'POS-B', 'Puesto B', 1);", posB, orgB);

        // 5. Empleados
        jdbcTemplate.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, 'EMP-1', 'Colaborador Uno', ?, ?, 1);
                """, emp1, orgA, posA, siteA);

        jdbcTemplate.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, 'EMP-2', 'Colaborador Dos', ?, ?, 1);
                """, emp2, orgA, posA, siteA);

        jdbcTemplate.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, 'EMP-B1', 'Colaborador B Uno', ?, ?, 1);
                """, empB1, orgB, posB, siteB);
    }

    @AfterEach
    void tearDown() {
        // Limpieza estricta en orden inverso de claves foráneas
        try {
            jdbcTemplate.update("DELETE FROM internal_notifications WHERE organization_id IN (?, ?)", orgA, orgB);
            jdbcTemplate.update("DELETE FROM schedule_publications WHERE organization_id IN (?, ?)", orgA, orgB);
            jdbcTemplate.update("DELETE FROM planning_change_sets WHERE organization_id IN (?, ?)", orgA, orgB);
            jdbcTemplate.update("DELETE FROM schedules WHERE organization_id IN (?, ?)", orgA, orgB);
            jdbcTemplate.update("DELETE FROM employees WHERE organization_id IN (?, ?)", orgA, orgB);
            jdbcTemplate.update("DELETE FROM positions WHERE organization_id IN (?, ?)", orgA, orgB);
            jdbcTemplate.update("DELETE FROM sites WHERE organization_id IN (?, ?)", orgA, orgB);
            jdbcTemplate.update("DELETE FROM planning_policy_versions WHERE organization_id IN (?, ?)", orgA, orgB);
            jdbcTemplate.update("DELETE FROM app_users WHERE organization_id IN (?, ?)", orgA, orgB);
            jdbcTemplate.update("DELETE FROM organizations WHERE id IN (?, ?)", orgA, orgB);
        } catch (Exception e) {
            System.err.println("Error en tearDown de IT: " + e.getMessage());
        }
    }

    private static class TestPublicationInfo {
        final UUID scheduleId;
        final UUID publicationId;
        final LocalDate weekStart;

        TestPublicationInfo(UUID scheduleId, UUID publicationId, LocalDate weekStart) {
            this.scheduleId = scheduleId;
            this.publicationId = publicationId;
            this.weekStart = weekStart;
        }
    }

    private TestPublicationInfo createTestPublication(UUID org, UUID site, UUID user, UUID policy) {
        LocalDate weekStart = LocalDate.of(2026, 1, 5).plusWeeks(weekOffsetCounter.getAndIncrement());
        UUID schedId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO schedules (id, organization_id, site_id, week_start, lock_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, 0, SYSUTCDATETIME(), SYSUTCDATETIME());
                """, schedId, org, site, weekStart.toString());

        UUID changeSetId = UUID.randomUUID();
        byte[] fp = "dummy-fp".getBytes(StandardCharsets.UTF_8);
        jdbcTemplate.update("""
                INSERT INTO planning_change_sets (id, organization_id, schedule_id, change_type, actor_user_id, policy_version_id, source_draft_id, reason, empty_schedule_confirmed, validation_fingerprint, validation_schema_version, correlation_id, confirmed_at)
                VALUES (?, ?, ?, 'APROBACION_INTERCAMBIO', ?, ?, NULL, 'Motivo', 0, ?, 1, NEWID(), SYSUTCDATETIME());
                """, changeSetId, org, schedId, user, policy, fp);

        UUID pubId = UUID.randomUUID();
        createdPubIds.add(pubId);
        jdbcTemplate.update("""
                INSERT INTO schedule_publications (id, organization_id, schedule_id, publication_number, previous_publication_id, policy_version_id, timezone_id_snapshot, origin, change_set_id, published_at)
                VALUES (?, ?, ?, 1, NULL, ?, 'America/Bogota', 'INICIAL', ?, SYSUTCDATETIME());
                """, pubId, org, schedId, policy, changeSetId);

        return new TestPublicationInfo(schedId, pubId, weekStart);
    }

    @Test
    @DisplayName("Idempotencia y cobertura de tipos: saveAllIdempotent deduplica reintentos para los tipos de publicación")
    void saveAllIdempotent_deduplicatesRetries_acrossAllNotificationTypes() {
        LocalDate week = LocalDate.of(2026, 11, 9);
        Instant now = Instant.parse("2026-11-06T15:00:00Z");

        NotificationType[] types = {
                NotificationType.HORARIO_PUBLICADO,
                NotificationType.HORARIO_MODIFICADO,
                NotificationType.TURNO_ABIERTO_ADJUDICADO,
                NotificationType.INTERCAMBIO_APROBADO
        };

        for (NotificationType type : types) {
            TestPublicationInfo pubInfo = createTestPublication(orgA, siteA, userA, policyA);
            UUID notifId1 = UUID.randomUUID();
            UUID notifId2 = UUID.randomUUID();

            InternalNotification n1 = new InternalNotification(
                    notifId1, orgA, emp1, "Título " + type, "Mensaje de prueba", type,
                    pubInfo.scheduleId, pubInfo.weekStart, pubInfo.publicationId, 1, false, null, now
            );

            // 1. Primera inserción
            repository.saveAllIdempotent(List.of(n1));

            // 2. Reintento idempotente con nuevo ID de notificación pero misma publicación y empleado
            InternalNotification nDuplicate = new InternalNotification(
                    notifId2, orgA, emp1, "Título duplicado", "Mensaje", type,
                    pubInfo.scheduleId, pubInfo.weekStart, pubInfo.publicationId, 1, false, null, now
            );
            repository.saveAllIdempotent(List.of(nDuplicate));

            // 3. Comprobación en SQL Server real: exactamente 1 registro para esta publicación y empleado
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM internal_notifications WHERE organization_id = ? AND publication_id = ? AND recipient_employee_id = ?",
                    Integer.class,
                    orgA, pubInfo.publicationId, emp1
            );
            assertThat(count).as("Deduplicación para tipo " + type).isEqualTo(1);

            // 4. Verificación de lectura con el tipo exacto
            List<InternalNotification> list = repository.findByRecipient(orgA, emp1, false);
            assertThat(list).anyMatch(item -> item.type() == type && item.publicationId().equals(pubInfo.publicationId));
        }
    }

    @Test
    @DisplayName("V28: Conserva notificaciones anteriores de publicación y permite nuevas solicitudes de intercambio en la misma semana")
    void v28_conservesPreviousNotifications_andAllowsNewSwapNotifications() {
        LocalDate week = LocalDate.of(2026, 11, 9);
        Instant now = Instant.parse("2026-11-06T15:00:00Z");
        TestPublicationInfo pubInfo = createTestPublication(orgA, siteA, userA, policyA);

        // 1. Notificación previa de publicación general (V26: reference_id IS NULL)
        UUID notifPubId = UUID.randomUUID();
        InternalNotification pubNotif = new InternalNotification(
                notifPubId, orgA, emp1, "Horario Publicado", "Tu horario fue publicado",
                NotificationType.HORARIO_PUBLICADO,
                pubInfo.scheduleId, pubInfo.weekStart, pubInfo.publicationId, 1, false, null, now
        );
        repository.saveAllIdempotent(List.of(pubNotif));

        // 2. Primera propuesta de intercambio para el mismo colaborador y semana (reference_id = swapId1)
        UUID swapId1 = UUID.randomUUID();
        InternalNotification swapNotif1 = InternalNotification.createForRequest(
                orgA, emp1, "Propuesta de intercambio de turno", "Mensaje 1",
                NotificationType.INTERCAMBIO_SOLICITADO,
                pubInfo.scheduleId, pubInfo.weekStart, pubInfo.publicationId, 1, swapId1, now.plusSeconds(60)
        );
        repository.saveAllIdempotent(List.of(swapNotif1));

        // 3. Segunda propuesta de intercambio distinta para la misma semana (reference_id = swapId2)
        UUID swapId2 = UUID.randomUUID();
        InternalNotification swapNotif2 = InternalNotification.createForRequest(
                orgA, emp1, "Propuesta de intercambio de turno", "Mensaje 2",
                NotificationType.INTERCAMBIO_SOLICITADO,
                pubInfo.scheduleId, pubInfo.weekStart, pubInfo.publicationId, 1, swapId2, now.plusSeconds(120)
        );
        repository.saveAllIdempotent(List.of(swapNotif2));

        // 4. Reintento idempotente de la primera propuesta con diferente notificationId pero mismo swapId1
        InternalNotification swapNotif1Retry = InternalNotification.createForRequest(
                orgA, emp1, "Propuesta reintentada", "Mensaje reintento",
                NotificationType.INTERCAMBIO_SOLICITADO,
                pubInfo.scheduleId, pubInfo.weekStart, pubInfo.publicationId, 1, swapId1, now.plusSeconds(180)
        );
        repository.saveAllIdempotent(List.of(swapNotif1Retry));

        // Verificaciones en SQL Server real:
        // A. La notificación anterior de publicación se conserva intacta
        Integer pubCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM internal_notifications WHERE organization_id = ? AND publication_id = ? AND recipient_employee_id = ? AND reference_id IS NULL",
                Integer.class, orgA, pubInfo.publicationId, emp1
        );
        assertThat(pubCount).as("Notificación previa de publicación conservada").isEqualTo(1);

        // B. Ambas propuestas de intercambio coexisten en la misma publicación
        Integer swap1Count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM internal_notifications WHERE organization_id = ? AND recipient_employee_id = ? AND reference_id = ?",
                Integer.class, orgA, emp1, swapId1
        );
        assertThat(swap1Count).as("Swap 1 persistido exactamente una vez (deduplicado ante reintentos)").isEqualTo(1);

        Integer swap2Count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM internal_notifications WHERE organization_id = ? AND recipient_employee_id = ? AND reference_id = ?",
                Integer.class, orgA, emp1, swapId2
        );
        assertThat(swap2Count).as("Swap 2 permitido en la misma publicación").isEqualTo(1);

        // C. Consulta del colaborador devuelve las 3 notificaciones
        List<InternalNotification> allEmp1Notifs = repository.findByRecipient(orgA, emp1, false);
        assertThat(allEmp1Notifs).hasSize(3);
    }

    @Test
    @DisplayName("Privacidad por usuario y organización: ningún colaborador accede a notificaciones ajenas")
    void userPrivacy_isolatedByOrganizationAndEmployee() {
        LocalDate week = LocalDate.of(2026, 11, 9);
        Instant now = Instant.parse("2026-11-06T15:00:00Z");

        TestPublicationInfo pubA = createTestPublication(orgA, siteA, userA, policyA);
        TestPublicationInfo pubB = createTestPublication(orgB, siteB, userB, policyB);

        UUID notifA1 = UUID.randomUUID();
        UUID notifA2 = UUID.randomUUID();
        UUID notifB1 = UUID.randomUUID();

        // Notificación para Emp1 en OrgA
        InternalNotification nA1 = new InternalNotification(
                notifA1, orgA, emp1, "Horario Emp1 OrgA", "Msg", NotificationType.HORARIO_PUBLICADO,
                pubA.scheduleId, pubA.weekStart, pubA.publicationId, 1, false, null, now
        );
        // Notificación para Emp2 en OrgA
        InternalNotification nA2 = new InternalNotification(
                notifA2, orgA, emp2, "Horario Emp2 OrgA", "Msg", NotificationType.HORARIO_PUBLICADO,
                pubA.scheduleId, pubA.weekStart, pubA.publicationId, 1, false, null, now
        );
        // Notificación para EmpB1 en OrgB
        InternalNotification nB1 = new InternalNotification(
                notifB1, orgB, empB1, "Horario EmpB1 OrgB", "Msg", NotificationType.HORARIO_PUBLICADO,
                pubB.scheduleId, pubB.weekStart, pubB.publicationId, 1, false, null, now
        );

        repository.saveAllIdempotent(List.of(nA1, nA2, nB1));

        // 1. Consulta para Emp1 en OrgA sólo ve sus notificaciones de OrgA
        List<InternalNotification> emp1OrgANotifs = repository.findByRecipient(orgA, emp1, false);
        assertThat(emp1OrgANotifs).hasSize(1);
        assertThat(emp1OrgANotifs.get(0).id()).isEqualTo(notifA1);

        // 2. Conteo de no leídas estricto por empleado y organización
        assertThat(repository.countUnread(orgA, emp1)).isEqualTo(1);
        assertThat(repository.countUnread(orgA, emp2)).isEqualTo(1);
        assertThat(repository.countUnread(orgB, empB1)).isEqualTo(1);

        // 3. Emp2 intenta marcar la notificación de Emp1: retorna false y no la modifica
        boolean markedWrongEmp = repository.markAsRead(orgA, emp2, notifA1, Instant.now());
        assertThat(markedWrongEmp).isFalse();

        Optional<InternalNotification> stillUnread = repository.findById(orgA, emp1, notifA1);
        assertThat(stillUnread).isPresent();
        assertThat(stillUnread.get().isRead()).isFalse();

        // 4. Intento con otra organización: retorna false
        boolean markedWrongOrg = repository.markAsRead(orgB, empB1, notifA1, Instant.now());
        assertThat(markedWrongOrg).isFalse();

        // 5. Emp1 marca su propia notificación: éxito
        boolean markedCorrect = repository.markAsRead(orgA, emp1, notifA1, Instant.now());
        assertThat(markedCorrect).isTrue();
        assertThat(repository.countUnread(orgA, emp1)).isEqualTo(0);
        // Emp2 en OrgA sigue teniendo 1 no leída
        assertThat(repository.countUnread(orgA, emp2)).isEqualTo(1);
    }

    @Test
    @DisplayName("Fallo controlado de persistencia y Rollback Transaccional: la transacción revierte todos los cambios atómicamente")
    void transactionRollback_whenPersistenceFails_revertsAllChanges() {
        LocalDate week = LocalDate.of(2026, 11, 9);
        Instant now = Instant.parse("2026-11-06T15:00:00Z");
        TestPublicationInfo pubA = createTestPublication(orgA, siteA, userA, policyA);
        UUID notifId = UUID.randomUUID();

        InternalNotification notification = new InternalNotification(
                notifId, orgA, emp1, "Aviso Transaccional", "Mensaje",
                NotificationType.HORARIO_PUBLICADO, pubA.scheduleId, pubA.weekStart, pubA.publicationId, 1, false, null, now
        );

        TransactionTemplate txTemplate = new TransactionTemplate(txManager);

        // Ejecutamos dentro de una transacción que falla intencionalmente tras guardar
        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status -> {
            repository.saveAllIdempotent(List.of(notification));

            // Verificamos que DENTRO de la transacción el registro existe
            Integer countInsideTx = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM internal_notifications WHERE organization_id = ? AND id = ?",
                    Integer.class, orgA, notifId
            );
            assertThat(countInsideTx).isEqualTo(1);

            // Simulamos fallo técnico o de persistencia que fuerza rollback de la transacción
            throw new RuntimeException("Simulated controlled failure causing transactional rollback");
        }))
        .isInstanceOf(RuntimeException.class)
        .hasMessageContaining("Simulated controlled failure");

        // FUERA de la transacción, tras el rollback, el registro NO debe existir en SQL Server real
        Integer countAfterRollback = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM internal_notifications WHERE organization_id = ? AND id = ?",
                Integer.class, orgA, notifId
        );
        assertThat(countAfterRollback)
                .as("El registro debe haber sido deshecho por el rollback transaccional")
                .isEqualTo(0);
    }
}
