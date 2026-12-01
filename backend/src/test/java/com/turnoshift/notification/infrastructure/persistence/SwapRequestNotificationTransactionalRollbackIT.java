package com.turnoshift.notification.infrastructure.persistence;

import com.turnoshift.notification.domain.InternalNotification;
import com.turnoshift.notification.domain.NotificationDataAccessException;
import com.turnoshift.notification.domain.ports.InternalNotificationRepository;
import com.turnoshift.organization.infrastructure.JdbcOrganizationConfigurationRepository;
import com.turnoshift.schedule.infrastructure.persistence.JdbcPlanningOperationalLockAdapter;
import com.turnoshift.schedule.infrastructure.persistence.JdbcSchedulePublicationRepository;
import com.turnoshift.schedule.infrastructure.persistence.JdbcScheduleRepository;
import com.turnoshift.swap.application.CreateSwapRequestUseCase;
import com.turnoshift.swap.infrastructure.persistence.JdbcSwapRequestRepository;
import com.turnoshift.team.infrastructure.persistence.JdbcEmployeeUserAccountRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("IT: Creación de Intercambio — Fallo de Notificación y Rollback Transaccional Atómico (SQL Server Real)")
class SwapRequestNotificationTransactionalRollbackIT {

    private JdbcTemplate jdbcTemplate;
    private DataSourceTransactionManager txManager;
    private CreateSwapRequestUseCase transactionalUseCase;
    private ControlledFailingNotificationRepository failingNotificationRepository;

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID userA = UUID.randomUUID();
    private final UUID userB = UUID.randomUUID();
    private final UUID empA = UUID.randomUUID();
    private final UUID empB = UUID.randomUUID();
    private final UUID posId = UUID.randomUUID();
    private final UUID policyId = UUID.randomUUID();
    private final UUID scheduleId = UUID.randomUUID();
    private final UUID pubId = UUID.randomUUID();
    private final UUID assignA = UUID.randomUUID();
    private final UUID assignB = UUID.randomUUID();
    private final UUID revA = UUID.randomUUID();
    private final UUID revB = UUID.randomUUID();
    private final LocalDate weekStart = LocalDate.of(2026, 11, 9);
    private final Instant now = Instant.parse("2026-11-06T10:00:00Z");

    @BeforeAll
    static void ensureMigrations() {
        Flyway.configure()
                .dataSource("jdbc:sqlserver://localhost:11433;databaseName=turnoshift_dev;encrypt=false", "sa", "ST%2EF@97CDL@JRf2XkKupVb")
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    @BeforeEach
    void setUp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
        dataSource.setUrl("jdbc:sqlserver://localhost:11433;databaseName=turnoshift_dev;encrypt=false");
        dataSource.setUsername("sa");
        dataSource.setPassword("ST%2EF@97CDL@JRf2XkKupVb");

        this.jdbcTemplate = new JdbcTemplate(dataSource);
        this.txManager = new DataSourceTransactionManager(dataSource);

        JdbcSwapRequestRepository swapRequestRepository = new JdbcSwapRequestRepository(this.jdbcTemplate);
        JdbcSchedulePublicationRepository publicationRepository = new JdbcSchedulePublicationRepository(this.jdbcTemplate);
        JdbcScheduleRepository scheduleRepository = new JdbcScheduleRepository(this.jdbcTemplate);
        JdbcOrganizationConfigurationRepository orgConfigRepo = new JdbcOrganizationConfigurationRepository(this.jdbcTemplate);
        JdbcEmployeeUserAccountRepository userAccountRepo = new JdbcEmployeeUserAccountRepository(this.jdbcTemplate);
        JdbcPlanningOperationalLockAdapter operationalLockAdapter = new JdbcPlanningOperationalLockAdapter(this.jdbcTemplate);

        JdbcInternalNotificationRepository realNotificationRepository = new JdbcInternalNotificationRepository(this.jdbcTemplate);
        this.failingNotificationRepository = new ControlledFailingNotificationRepository(realNotificationRepository);

        CreateSwapRequestUseCase rawUseCase = new CreateSwapRequestUseCase(
                swapRequestRepository,
                publicationRepository,
                scheduleRepository,
                orgConfigRepo,
                userAccountRepo,
                operationalLockAdapter,
                Clock.fixed(now, ZoneId.of("UTC")),
                failingNotificationRepository
        );

        TransactionInterceptor txInterceptor = new TransactionInterceptor(
                this.txManager,
                new AnnotationTransactionAttributeSource()
        );
        ProxyFactory proxyFactory = new ProxyFactory(rawUseCase);
        proxyFactory.addAdvice(txInterceptor);
        this.transactionalUseCase = (CreateSwapRequestUseCase) proxyFactory.getProxy();

        // Estructura aislada de datos en SQL Server
        jdbcTemplate.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org Swap Rollback Test', 'ACTIVA', 'America/Bogota', 10, 1);
                """, orgId, "SWAP-RB-" + orgId.toString().substring(0, 8).toUpperCase());

        jdbcTemplate.update("INSERT INTO sites (id, organization_id, code, name, is_active) VALUES (?, ?, 'SITE-SWAP-RB', 'Sede Swap RB', 1);", siteId, orgId);
        jdbcTemplate.update("INSERT INTO positions (id, organization_id, code, name, is_active) VALUES (?, ?, 'POS-SWAP-RB', 'Puesto Swap RB', 1);", posId, orgId);
        jdbcTemplate.update("INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active) VALUES (?, ?, 'EMP-A', 'Ana', ?, ?, 1);", empA, orgId, posId, siteId);
        jdbcTemplate.update("INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active) VALUES (?, ?, 'EMP-B', 'Beto', ?, ?, 1);", empB, orgId, posId, siteId);

        jdbcTemplate.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, employee_id)
                VALUES (?, ?, ?, ?, 'User A', 'COLABORADOR', ?);
                """, userA, orgId, "usera-" + orgId + "@test.com", "USERA-" + orgId + "@TEST.COM", empA);

        jdbcTemplate.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, employee_id)
                VALUES (?, ?, ?, ?, 'User B', 'COLABORADOR', ?);
                """, userB, orgId, "userb-" + orgId + "@test.com", "USERB-" + orgId + "@TEST.COM", empB);

        jdbcTemplate.update("""
                INSERT INTO planning_policy_versions (
                    id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes,
                    effective_at, created_by_user_id, change_reason, created_at
                ) VALUES (?, ?, 1, 660, 2400, SYSUTCDATETIME(), ?, 'Politica Swap IT', SYSUTCDATETIME());
                """, policyId, orgId, userA);
        jdbcTemplate.update("UPDATE organizations SET current_policy_version_id = ? WHERE id = ?;", policyId, orgId);

        byte[] fp = new byte[32];

        // Schedule y publicación vigente con dos turnos asignados a Ana y Beto
        jdbcTemplate.update("""
                INSERT INTO schedules (id, organization_id, site_id, week_start, lock_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, 1, SYSUTCDATETIME(), SYSUTCDATETIME());
                """, scheduleId, orgId, siteId, java.sql.Date.valueOf(weekStart));

        UUID changeSetId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO planning_change_sets (id, organization_id, schedule_id, change_type, actor_user_id, policy_version_id, source_draft_id, reason, empty_schedule_confirmed, validation_fingerprint, validation_schema_version, correlation_id, confirmed_at)
                VALUES (?, ?, ?, 'APROBACION_INTERCAMBIO', ?, ?, NULL, 'Publicacion Swap IT', 0, ?, 1, NEWID(), SYSUTCDATETIME());
                """, changeSetId, orgId, scheduleId, userA, policyId, fp);

        jdbcTemplate.update("""
                INSERT INTO schedule_publications (id, organization_id, schedule_id, publication_number, previous_publication_id, policy_version_id, timezone_id_snapshot, origin, change_set_id, published_at)
                VALUES (?, ?, ?, 1, NULL, ?, 'America/Bogota', 'INICIAL', ?, SYSUTCDATETIME());
                """, pubId, orgId, scheduleId, policyId, changeSetId);

        jdbcTemplate.update("UPDATE schedules SET current_publication_id = ? WHERE id = ?;", pubId, scheduleId);

        Instant startA = now.plus(Duration.ofHours(24));
        Instant endA = now.plus(Duration.ofHours(32));
        Instant startB = now.plus(Duration.ofHours(48));
        Instant endB = now.plus(Duration.ofHours(56));

        jdbcTemplate.update("""
                INSERT INTO assignments (id, organization_id, schedule_id, created_at)
                VALUES (?, ?, ?, SYSUTCDATETIME());
                """, assignA, orgId, scheduleId);
        jdbcTemplate.update("""
                INSERT INTO assignment_revisions (
                    id, organization_id, schedule_id, assignment_id, revision_number,
                    employee_id, position_id, starts_at, ends_at, employee_name_snapshot,
                    position_name_snapshot, created_by_user_id, created_at
                )
                VALUES (?, ?, ?, ?, 1, ?, ?, ?, ?, 'Ana', 'Puesto Swap RB', ?, SYSUTCDATETIME());
                """, revA, orgId, scheduleId, assignA, empA, posId,
                java.time.OffsetDateTime.ofInstant(startA, java.time.ZoneOffset.UTC),
                java.time.OffsetDateTime.ofInstant(endA, java.time.ZoneOffset.UTC),
                userA);

        jdbcTemplate.update("""
                INSERT INTO assignments (id, organization_id, schedule_id, created_at)
                VALUES (?, ?, ?, SYSUTCDATETIME());
                """, assignB, orgId, scheduleId);
        jdbcTemplate.update("""
                INSERT INTO assignment_revisions (
                    id, organization_id, schedule_id, assignment_id, revision_number,
                    employee_id, position_id, starts_at, ends_at, employee_name_snapshot,
                    position_name_snapshot, created_by_user_id, created_at
                )
                VALUES (?, ?, ?, ?, 1, ?, ?, ?, ?, 'Beto', 'Puesto Swap RB', ?, SYSUTCDATETIME());
                """, revB, orgId, scheduleId, assignB, empB, posId,
                java.time.OffsetDateTime.ofInstant(startB, java.time.ZoneOffset.UTC),
                java.time.OffsetDateTime.ofInstant(endB, java.time.ZoneOffset.UTC),
                userA);

        jdbcTemplate.update("""
                INSERT INTO publication_assignments (organization_id, schedule_id, publication_id, assignment_id, assignment_revision_id)
                VALUES (?, ?, ?, ?, ?);
                """, orgId, scheduleId, pubId, assignA, revA);
        jdbcTemplate.update("""
                INSERT INTO publication_assignments (organization_id, schedule_id, publication_id, assignment_id, assignment_revision_id)
                VALUES (?, ?, ?, ?, ?);
                """, orgId, scheduleId, pubId, assignB, revB);
    }

    @AfterEach
    void tearDown() {
        if (jdbcTemplate != null) {
            try {
                jdbcTemplate.update("DELETE FROM swap_events WHERE organization_id = ?", orgId);
                jdbcTemplate.update("DELETE FROM swap_assignment_reservations WHERE organization_id = ?", orgId);
                jdbcTemplate.update("DELETE FROM swap_requests WHERE organization_id = ?", orgId);
                jdbcTemplate.update("DELETE FROM internal_notifications WHERE organization_id = ?", orgId);
                jdbcTemplate.update("DELETE FROM publication_assignments WHERE organization_id = ?", orgId);
                jdbcTemplate.update("DELETE FROM assignment_revisions WHERE organization_id = ?", orgId);
                jdbcTemplate.update("DELETE FROM assignments WHERE organization_id = ?", orgId);
                jdbcTemplate.update("UPDATE schedules SET current_publication_id = NULL WHERE organization_id = ?", orgId);
                jdbcTemplate.update("DELETE FROM schedule_publications WHERE organization_id = ?", orgId);
                jdbcTemplate.update("DELETE FROM planning_change_sets WHERE organization_id = ?", orgId);
                jdbcTemplate.update("DELETE FROM schedules WHERE organization_id = ?", orgId);
                jdbcTemplate.update("UPDATE organizations SET current_policy_version_id = NULL WHERE id = ?", orgId);
                jdbcTemplate.update("DELETE FROM planning_policy_versions WHERE organization_id = ?", orgId);
                jdbcTemplate.update("DELETE FROM app_users WHERE organization_id = ?", orgId);
                jdbcTemplate.update("DELETE FROM employees WHERE organization_id = ?", orgId);
                jdbcTemplate.update("DELETE FROM positions WHERE organization_id = ?", orgId);
                jdbcTemplate.update("DELETE FROM sites WHERE organization_id = ?", orgId);
                jdbcTemplate.update("DELETE FROM organizations WHERE id = ?", orgId);
            } catch (Exception ignored) {
            }
        }
    }

    @Test
    @DisplayName("Rollback Transaccional Atómico: Si falla la notificación, ni el intercambio ni la notificación quedan en SQL Server")
    void transactionRollback_whenNotificationPersistenceFails_leavesNeitherSwapNorNotification() {
        failingNotificationRepository.setShouldFail(true);

        UUID correlationId = UUID.randomUUID();

        assertThatThrownBy(() -> transactionalUseCase.execute(
                orgId, userA, empA, assignA, revA, assignB, revB, correlationId
        ))
        .isInstanceOf(NotificationDataAccessException.class)
        .hasMessageContaining("Fallo controlado al guardar notificaciones");

        // Verificación en SQL Server real:
        // Ningún registro de la transacción debe persistir tras el rollback completo
        Integer swapCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM swap_requests WHERE organization_id = ?",
                Integer.class, orgId
        );
        assertThat(swapCount).as("swap_requests no debe contener registros tras rollback").isEqualTo(0);

        Integer reservationCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM swap_assignment_reservations WHERE organization_id = ?",
                Integer.class, orgId
        );
        assertThat(reservationCount).as("swap_assignment_reservations no debe contener reservas tras rollback").isEqualTo(0);

        Integer eventCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM swap_events WHERE organization_id = ?",
                Integer.class, orgId
        );
        assertThat(eventCount).as("swap_events no debe contener eventos tras rollback").isEqualTo(0);

        Integer notifCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM internal_notifications WHERE organization_id = ?",
                Integer.class, orgId
        );
        assertThat(notifCount).as("internal_notifications no debe contener avisos huérfanos tras rollback").isEqualTo(0);
    }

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
                        "Fallo controlado al guardar notificaciones de propuesta de intercambio",
                        new RuntimeException("Simulated SQL Server connection failure")
                );
            }
            delegate.saveAllIdempotent(notifications);
        }

        @Override
        public List<InternalNotification> findByRecipient(UUID organizationId, UUID employeeId, boolean unreadOnly) {
            return delegate.findByRecipient(organizationId, employeeId, unreadOnly);
        }

        @Override
        public int countUnread(UUID organizationId, UUID employeeId) {
            return delegate.countUnread(organizationId, employeeId);
        }

        @Override
        public boolean markAsRead(UUID organizationId, UUID employeeId, UUID notificationId, Instant readAt) {
            return delegate.markAsRead(organizationId, employeeId, notificationId, readAt);
        }

        @Override
        public int markAllAsRead(UUID organizationId, UUID employeeId, Instant readAt) {
            return delegate.markAllAsRead(organizationId, employeeId, readAt);
        }

        @Override
        public Optional<InternalNotification> findById(UUID organizationId, UUID employeeId, UUID notificationId) {
            return delegate.findById(organizationId, employeeId, notificationId);
        }

        @Override
        public List<ReviewerRecipient> findActiveReviewers(UUID organizationId) {
            return delegate.findActiveReviewers(organizationId);
        }
    }
}
