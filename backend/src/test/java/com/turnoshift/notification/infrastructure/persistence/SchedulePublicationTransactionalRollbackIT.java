package com.turnoshift.notification.infrastructure.persistence;

import com.turnoshift.notification.application.SchedulePublicationNotificationService;
import com.turnoshift.notification.domain.InternalNotification;
import com.turnoshift.notification.domain.ports.InternalNotificationRepository;
import com.turnoshift.notification.domain.NotificationDataAccessException;
import com.turnoshift.organization.infrastructure.JdbcOrganizationConfigurationRepository;
import com.turnoshift.schedule.application.PublishScheduleCommand;
import com.turnoshift.schedule.application.PublishScheduleDraftUseCase;
import com.turnoshift.schedule.application.ValidateScheduleDraftUseCase;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.DraftStatus;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.SchedulePublication;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.domain.validation.ScheduleValidationResult;
import com.turnoshift.schedule.infrastructure.persistence.JdbcPlanningContextSnapshotAdapter;
import com.turnoshift.schedule.infrastructure.persistence.JdbcPlanningOperationalLockAdapter;
import com.turnoshift.schedule.infrastructure.persistence.JdbcScheduleDraftRepository;
import com.turnoshift.schedule.infrastructure.persistence.JdbcSchedulePublicationRepository;
import com.turnoshift.schedule.infrastructure.persistence.JdbcScheduleRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("IT: Rollback Transaccional Atómico — Caso de uso real de publicación y fallo controlado de notificaciones (SQL Server Real)")
class SchedulePublicationTransactionalRollbackIT {

    private JdbcTemplate jdbcTemplate;
    private DataSourceTransactionManager txManager;
    private PublishScheduleDraftUseCase transactionalUseCase;
    private ValidateScheduleDraftUseCase validateUseCase;
    private ControlledFailingNotificationRepository failingNotificationRepository;
    private JdbcScheduleDraftRepository draftRepository;

    // Identificadores completamente aislados para la prueba (no colisionan con DEMO-2026 ni BETA-2026)
    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID posId = UUID.randomUUID();
    private final UUID empId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID policyId = UUID.randomUUID();
    private final UUID scheduleId = UUID.randomUUID();
    private final ZoneId zoneId = ZoneId.of("America/Bogota");
    private final LocalDate weekStart = LocalDate.of(2026, 11, 9); // Lunes

    @BeforeEach
    void setUp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
        dataSource.setUrl("jdbc:sqlserver://localhost:11433;databaseName=turnoshift_dev;encrypt=false");
        dataSource.setUsername("sa");
        dataSource.setPassword("ST%2EF@97CDL@JRf2XkKupVb");

        this.jdbcTemplate = new JdbcTemplate(dataSource);
        this.txManager = new DataSourceTransactionManager(dataSource);

        // 1. Repositorios y adaptadores reales contra SQL Server
        NamedParameterJdbcTemplate namedJdbcTemplate = new NamedParameterJdbcTemplate(this.jdbcTemplate);
        JdbcPlanningOperationalLockAdapter operationalLockAdapter = new JdbcPlanningOperationalLockAdapter(this.jdbcTemplate);
        this.draftRepository = new JdbcScheduleDraftRepository(this.jdbcTemplate);
        JdbcScheduleRepository scheduleRepository = new JdbcScheduleRepository(this.jdbcTemplate);
        JdbcSchedulePublicationRepository publicationRepository = new JdbcSchedulePublicationRepository(this.jdbcTemplate);
        JdbcPlanningContextSnapshotAdapter snapshotAdapter = new JdbcPlanningContextSnapshotAdapter(namedJdbcTemplate);
        JdbcOrganizationConfigurationRepository orgConfigRepo = new JdbcOrganizationConfigurationRepository(this.jdbcTemplate);
        Clock clock = Clock.systemUTC();

        // 2. Repositorio de notificaciones con capacidad de simulación de fallo controlado
        JdbcInternalNotificationRepository realNotificationRepository = new JdbcInternalNotificationRepository(this.jdbcTemplate);
        this.failingNotificationRepository = new ControlledFailingNotificationRepository(realNotificationRepository);
        SchedulePublicationNotificationService notificationService = new SchedulePublicationNotificationService(this.failingNotificationRepository);

        // 3. Caso de uso real de publicación
        PublishScheduleDraftUseCase rawUseCase = new PublishScheduleDraftUseCase(
                operationalLockAdapter,
                this.draftRepository,
                scheduleRepository,
                publicationRepository,
                snapshotAdapter,
                orgConfigRepo,
                clock,
                notificationService
        );

        // 4. Caso de uso de validación para calcular la huella determinista
        this.validateUseCase = new ValidateScheduleDraftUseCase(
                this.draftRepository,
                scheduleRepository,
                snapshotAdapter,
                orgConfigRepo,
                clock
        );

        // 5. Proxy transaccional oficial de Spring Framework (@Transactional)
        TransactionInterceptor txInterceptor = new TransactionInterceptor(
                this.txManager,
                new AnnotationTransactionAttributeSource()
        );
        ProxyFactory proxyFactory = new ProxyFactory(rawUseCase);
        proxyFactory.addAdvice(txInterceptor);
        this.transactionalUseCase = (PublishScheduleDraftUseCase) proxyFactory.getProxy();

        // 6. Estructura de datos aislada en SQL Server
        // A. Organización
        jdbcTemplate.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org Rollback Test', 'ACTIVA', 'America/Bogota', 10, 1);
                """, orgId, "ROLLBACK-" + orgId.toString().substring(0, 8).toUpperCase());

        // B. Usuario Administrador
        jdbcTemplate.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, employee_id)
                VALUES (?, ?, ?, ?, 'Admin Test', 'ADMINISTRADOR', NULL);
                """, userId, orgId, "admin-" + orgId + "@test.com", "ADMIN-" + orgId + "@TEST.COM");

        // C. Versión de política operativa
        jdbcTemplate.update("""
                INSERT INTO planning_policy_versions (
                    id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes,
                    effective_at, created_by_user_id, change_reason, created_at
                ) VALUES (?, ?, 1, 660, 2400, SYSUTCDATETIME(), ?, 'Politica IT Rollback', SYSUTCDATETIME());
                """, policyId, orgId, userId);
        jdbcTemplate.update("UPDATE organizations SET current_policy_version_id = ? WHERE id = ?;", policyId, orgId);

        // D. Sede
        jdbcTemplate.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, 'SITE-RB', 'Sede Rollback Test', 1);
                """, siteId, orgId);

        // E. Puesto
        jdbcTemplate.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, 'POS-RB', 'Puesto Rollback Test', 1);
                """, posId, orgId);

        // F. Empleado
        jdbcTemplate.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, 'EMP-RB', 'Colaborador Notif Test', ?, ?, 1);
                """, empId, orgId, posId, siteId);

        // G. Horario (Schedule)
        jdbcTemplate.update("""
                INSERT INTO schedules (id, organization_id, site_id, week_start, lock_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, 0, SYSUTCDATETIME(), SYSUTCDATETIME());
                """, scheduleId, orgId, siteId, weekStart.toString());
    }

    @AfterEach
    void tearDown() {
        try {
            jdbcTemplate.update("UPDATE schedule_drafts SET status = 'BORRADOR', result_publication_id = NULL WHERE organization_id = ?", orgId);
            jdbcTemplate.update("UPDATE schedules SET current_publication_id = NULL WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM internal_notifications WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM publication_assignments WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM schedule_publications WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM planning_warning_acknowledgements WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM planning_change_sets WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM assignment_revisions WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM assignments WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM draft_assignments WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM schedule_drafts WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM schedules WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM employees WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM positions WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM sites WHERE organization_id = ?", orgId);
            jdbcTemplate.update("UPDATE organizations SET current_policy_version_id = NULL WHERE id = ?", orgId);
            jdbcTemplate.update("DELETE FROM planning_policy_versions WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM app_users WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM organizations WHERE id = ?", orgId);
        } catch (Exception e) {
            System.err.println("Error en tearDown de IT: " + e.getMessage());
        }
    }

    @Test
    @DisplayName("Fallo controlado al guardar notificación revierte atómicamente la publicación, change set y estado de borrador")
    void publishSchedule_whenNotificationSaveFails_entireTransactionRollsBackInSqlServer() {
        // 1. Preparar borrador inicial con 1 asignación para el empleado (08:00 a 16:00 del lunes)
        UUID draftId = UUID.randomUUID();
        Instant shiftStart = weekStart.atTime(8, 0).atZone(zoneId).toInstant();
        Instant shiftEnd = weekStart.atTime(16, 0).atZone(zoneId).toInstant();
        DraftAssignment da = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, draftId,
                null, null, empId, posId,
                ShiftInterval.of(shiftStart, shiftEnd),
                Instant.now(), Instant.now()
        );
        ScheduleDraft draft = ScheduleDraft.initial(draftId, orgId, scheduleId, userId, List.of(da));
        ScheduleDraft createdDraft = draftRepository.createDraft(draft);

        // 2. Validar en caliente para obtener la huella determinista
        ScheduleValidationResult valResult = validateUseCase.execute(orgId, createdDraft.id());
        assertThat(valResult.canPublish()).isTrue();

        // 3. Configurar fallo controlado en la persistencia de la notificación
        failingNotificationRepository.setShouldFail(true);

        PublishScheduleCommand cmd = new PublishScheduleCommand(
                orgId,
                createdDraft.id(),
                userId,
                createdDraft.lockVersion(),
                valResult.validationFingerprintHex(),
                false,
                java.util.Set.of(),
                "Publicación con fallo de notificación para prueba de rollback",
                UUID.randomUUID()
        );

        // 4. Ejecutar el caso de uso real a través del proxy transaccional de Spring
        // Debe lanzar NotificationDataAccessException indicando el fallo en el guardado del aviso
        assertThatThrownBy(() -> transactionalUseCase.execute(cmd))
                .isInstanceOf(NotificationDataAccessException.class)
                .hasMessageContaining("Fallo controlado al guardar notificaciones de publicación");

        // 5. Verificaciones directas en SQL Server Real tras el rollback:
        // A. No debe existir ninguna publicación creada
        Integer pubCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM schedule_publications WHERE organization_id = ?",
                Integer.class, orgId
        );
        assertThat(pubCount).as("La publicación debe haber sido revertida por rollback").isEqualTo(0);

        // B. No debe existir ningún registro de change set
        Integer changeSetCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM planning_change_sets WHERE organization_id = ?",
                Integer.class, orgId
        );
        assertThat(changeSetCount).as("El change set debe haber sido revertido por rollback").isEqualTo(0);

        // C. No debe existir ninguna asignación ni revisión confirmada
        Integer assignCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM assignments WHERE organization_id = ?",
                Integer.class, orgId
        );
        assertThat(assignCount).as("Las asignaciones deben haber sido revertidas").isEqualTo(0);

        Integer revCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM assignment_revisions WHERE organization_id = ?",
                Integer.class, orgId
        );
        assertThat(revCount).as("Las revisiones deben haber sido revertidas").isEqualTo(0);

        // D. No debe existir ninguna notificación guardada
        Integer notifCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM internal_notifications WHERE organization_id = ?",
                Integer.class, orgId
        );
        assertThat(notifCount).as("Las notificaciones deben ser 0").isEqualTo(0);

        // E. El borrador en schedule_drafts debe continuar en estado BORRADOR y sin result_publication_id
        String draftStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM schedule_drafts WHERE id = ?",
                String.class, createdDraft.id()
        );
        assertThat(draftStatus).as("El borrador debe continuar como BORRADOR").isEqualTo(DraftStatus.BORRADOR.name());

        UUID resultPubId = jdbcTemplate.queryForObject(
                "SELECT result_publication_id FROM schedule_drafts WHERE id = ?",
                UUID.class, createdDraft.id()
        );
        assertThat(resultPubId).as("result_publication_id debe continuar NULL").isNull();

        // F. El cuadrante en schedules debe continuar con current_publication_id NULL y lock_version = 0
        UUID currentPubId = jdbcTemplate.queryForObject(
                "SELECT current_publication_id FROM schedules WHERE id = ?",
                UUID.class, scheduleId
        );
        assertThat(currentPubId).as("current_publication_id debe continuar NULL").isNull();

        Integer schedLockVer = jdbcTemplate.queryForObject(
                "SELECT lock_version FROM schedules WHERE id = ?",
                Integer.class, scheduleId
        );
        assertThat(schedLockVer).as("lock_version de schedule debe continuar en 0").isEqualTo(0);
    }

    @Test
    @DisplayName("Caso control: Cuando la persistencia de la notificación es exitosa, se confirman atómicamente publicación y aviso")
    void publishSchedule_whenNotificationSaveSucceeds_entireTransactionCommitsInSqlServer() {
        // 1. Preparar borrador inicial con 1 asignación
        UUID draftId = UUID.randomUUID();
        Instant shiftStart = weekStart.atTime(8, 0).atZone(zoneId).toInstant();
        Instant shiftEnd = weekStart.atTime(16, 0).atZone(zoneId).toInstant();
        DraftAssignment da = new DraftAssignment(
                UUID.randomUUID(), orgId, scheduleId, draftId,
                null, null, empId, posId,
                ShiftInterval.of(shiftStart, shiftEnd),
                Instant.now(), Instant.now()
        );
        ScheduleDraft draft = ScheduleDraft.initial(draftId, orgId, scheduleId, userId, List.of(da));
        ScheduleDraft createdDraft = draftRepository.createDraft(draft);

        ScheduleValidationResult valResult = validateUseCase.execute(orgId, createdDraft.id());
        assertThat(valResult.canPublish()).isTrue();

        // 2. Persistencia normal (sin fallo)
        failingNotificationRepository.setShouldFail(false);

        PublishScheduleCommand cmd = new PublishScheduleCommand(
                orgId,
                createdDraft.id(),
                userId,
                createdDraft.lockVersion(),
                valResult.validationFingerprintHex(),
                false,
                java.util.Set.of(),
                "Publicación exitosa control",
                UUID.randomUUID()
        );

        // 3. Ejecutar caso de uso real
        SchedulePublication pub = transactionalUseCase.execute(cmd);
        assertThat(pub).isNotNull();
        assertThat(pub.publicationNumber()).isEqualTo(1);

        // 4. Verificaciones en SQL Server Real: todo confirmado atómicamente
        Integer pubCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM schedule_publications WHERE organization_id = ? AND id = ?",
                Integer.class, orgId, pub.id()
        );
        assertThat(pubCount).isEqualTo(1);

        Integer notifCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM internal_notifications WHERE organization_id = ? AND publication_id = ? AND recipient_employee_id = ?",
                Integer.class, orgId, pub.id(), empId
        );
        assertThat(notifCount).isEqualTo(1);

        String draftStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM schedule_drafts WHERE id = ?",
                String.class, createdDraft.id()
        );
        assertThat(draftStatus).isEqualTo(DraftStatus.PUBLICADO.name());

        UUID currentPubId = jdbcTemplate.queryForObject(
                "SELECT current_publication_id FROM schedules WHERE id = ?",
                UUID.class, scheduleId
        );
        assertThat(currentPubId).isEqualTo(pub.id());
    }

    /**
     * Decorador controlado sobre InternalNotificationRepository para forzar fallos de persistencia
     * en el momento exacto en que la notificación se guarda dentro de la transacción de publicación.
     */
    private static class ControlledFailingNotificationRepository implements InternalNotificationRepository {
        private final InternalNotificationRepository delegate;
        private volatile boolean shouldFail = false;

        ControlledFailingNotificationRepository(InternalNotificationRepository delegate) {
            this.delegate = delegate;
        }

        void setShouldFail(boolean shouldFail) {
            this.shouldFail = shouldFail;
        }

        @Override
        public void saveAllIdempotent(List<InternalNotification> notifications) {
            if (shouldFail) {
                throw new NotificationDataAccessException(
                        "Fallo controlado al guardar notificaciones de publicación",
                        new RuntimeException("Simulated technical persistence exception in SQL Server")
                );
            }
            delegate.saveAllIdempotent(notifications);
        }

        @Override
        public List<InternalNotification> findByRecipient(UUID organizationId, UUID recipientEmployeeId, boolean unreadOnly) {
            return delegate.findByRecipient(organizationId, recipientEmployeeId, unreadOnly);
        }

        @Override
        public int countUnread(UUID organizationId, UUID recipientEmployeeId) {
            return delegate.countUnread(organizationId, recipientEmployeeId);
        }

        @Override
        public boolean markAsRead(UUID organizationId, UUID recipientEmployeeId, UUID notificationId, Instant readAt) {
            return delegate.markAsRead(organizationId, recipientEmployeeId, notificationId, readAt);
        }

        @Override
        public int markAllAsRead(UUID organizationId, UUID recipientEmployeeId, Instant readAt) {
            return delegate.markAllAsRead(organizationId, recipientEmployeeId, readAt);
        }

        @Override
        public Optional<InternalNotification> findById(UUID organizationId, UUID recipientEmployeeId, UUID notificationId) {
            return delegate.findById(organizationId, recipientEmployeeId, notificationId);
        }

        @Override
        public List<ReviewerRecipient> findActiveReviewers(UUID organizationId) {
            return delegate.findActiveReviewers(organizationId);
        }
    }
}
