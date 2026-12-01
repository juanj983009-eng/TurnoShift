package com.turnoshift.notification.infrastructure.persistence;

import com.turnoshift.absence.application.CreateAbsenceRequestUseCase;
import com.turnoshift.absence.domain.AbsenceRequest;
import com.turnoshift.absence.domain.AbsenceRequestRepository;
import com.turnoshift.absence.infrastructure.persistence.JdbcAbsenceRequestRepository;
import com.turnoshift.notification.application.GetMyNotificationsUseCase;
import com.turnoshift.notification.application.SupervisorReviewNotificationService;
import com.turnoshift.notification.domain.InternalNotification;
import com.turnoshift.notification.domain.NotificationDataAccessException;
import com.turnoshift.notification.domain.NotificationType;
import com.turnoshift.notification.domain.ports.InternalNotificationRepository;
import com.turnoshift.unavailability.domain.EmployeeValidationPort;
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
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("IT: Notificaciones Internas para Supervisores y Administradores (SQL Server Real)")
class SupervisorNotificationIT {

    private JdbcTemplate jdbcTemplate;
    private DataSourceTransactionManager txManager;
    private JdbcInternalNotificationRepository notificationRepo;
    private SupervisorReviewNotificationService supervisorNotificationService;
    private AbsenceRequestRepository absenceRequestRepository;
    private EmployeeValidationPort employeeValidationPort;

    private final UUID orgA = UUID.randomUUID();
    private final UUID orgB = UUID.randomUUID();

    // Usuarios Org A
    private final UUID adminNoEmpA = UUID.randomUUID(); // Admin sin employee_id
    private final UUID supervisorWithEmpA = UUID.randomUUID(); // Supervisor con employee_id
    private final UUID colab1A = UUID.randomUUID();
    private final UUID colab2A = UUID.randomUUID();

    // Usuarios Org B
    private final UUID adminB = UUID.randomUUID();

    // Empleados, Sedes, Puestos
    private final UUID siteA = UUID.randomUUID();
    private final UUID posA = UUID.randomUUID();
    private final UUID empSupA = UUID.randomUUID();
    private final UUID emp1A = UUID.randomUUID();
    private final UUID emp2A = UUID.randomUUID();

    private final UUID siteB = UUID.randomUUID();
    private final UUID posB = UUID.randomUUID();
    private final UUID empB = UUID.randomUUID();

    private final UUID policyA = UUID.randomUUID();
    private final UUID policyB = UUID.randomUUID();

    private final Instant now = Instant.parse("2026-11-06T12:00:00Z");
    private final Clock fixedClock = Clock.fixed(now, ZoneId.of("UTC"));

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

        this.notificationRepo = new JdbcInternalNotificationRepository(jdbcTemplate);
        this.supervisorNotificationService = new SupervisorReviewNotificationService(notificationRepo);

        this.absenceRequestRepository = new JdbcAbsenceRequestRepository(jdbcTemplate);
        this.employeeValidationPort = (orgId, employeeId) -> true;

        // Estructura de prueba aislada para Org A y Org B
        jdbcTemplate.update("INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites) " +
                "VALUES (?, ?, 'Org A Notif IT', 'ACTIVA', 'America/Bogota', 10, 1);", orgA, "NOTIF-A-" + orgA.toString().substring(0, 8).toUpperCase());
        jdbcTemplate.update("INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites) " +
                "VALUES (?, ?, 'Org B Notif IT', 'ACTIVA', 'America/Bogota', 10, 1);", orgB, "NOTIF-B-" + orgB.toString().substring(0, 8).toUpperCase());

        jdbcTemplate.update("INSERT INTO sites (id, organization_id, code, name, is_active) VALUES (?, ?, 'SITE-A', 'Sede A', 1);", siteA, orgA);
        jdbcTemplate.update("INSERT INTO sites (id, organization_id, code, name, is_active) VALUES (?, ?, 'SITE-B', 'Sede B', 1);", siteB, orgB);

        jdbcTemplate.update("INSERT INTO positions (id, organization_id, code, name, is_active) VALUES (?, ?, 'POS-A', 'Puesto A', 1);", posA, orgA);
        jdbcTemplate.update("INSERT INTO positions (id, organization_id, code, name, is_active) VALUES (?, ?, 'POS-B', 'Puesto B', 1);", posB, orgB);

        jdbcTemplate.update("INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active) VALUES (?, ?, 'EMP-SUP-A', 'Supervisor A', ?, ?, 1);", empSupA, orgA, posA, siteA);
        jdbcTemplate.update("INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active) VALUES (?, ?, 'EMP-1-A', 'Colaborador 1 A', ?, ?, 1);", emp1A, orgA, posA, siteA);
        jdbcTemplate.update("INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active) VALUES (?, ?, 'EMP-2-A', 'Colaborador 2 A', ?, ?, 1);", emp2A, orgA, posA, siteA);
        jdbcTemplate.update("INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active) VALUES (?, ?, 'EMP-B', 'Colaborador B', ?, ?, 1);", empB, orgB, posB, siteB);

        // Usuarios Org A: Admin (sin employee_id), Supervisor (con employee_id), Colaboradores
        jdbcTemplate.update("INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, is_active, employee_id) " +
                "VALUES (?, ?, 'adminA@test.com', 'ADMINA@TEST.COM', 'Admin A', 'ADMINISTRADOR', 1, NULL);", adminNoEmpA, orgA);
        jdbcTemplate.update("INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, is_active, employee_id) " +
                "VALUES (?, ?, 'supA@test.com', 'SUPA@TEST.COM', 'Supervisor A', 'SUPERVISOR', 1, ?);", supervisorWithEmpA, orgA, empSupA);
        jdbcTemplate.update("INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, is_active, employee_id) " +
                "VALUES (?, ?, 'colab1A@test.com', 'COLAB1A@TEST.COM', 'Colaborador 1 A', 'COLABORADOR', 1, ?);", colab1A, orgA, emp1A);
        jdbcTemplate.update("INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, is_active, employee_id) " +
                "VALUES (?, ?, 'colab2A@test.com', 'COLAB2A@TEST.COM', 'Colaborador 2 A', 'COLABORADOR', 1, ?);", colab2A, orgA, emp2A);

        // Usuario Org B: Admin B
        jdbcTemplate.update("INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, is_active, employee_id) " +
                "VALUES (?, ?, 'adminB@test.com', 'ADMINB@TEST.COM', 'Admin B', 'ADMINISTRADOR', 1, NULL);", adminB, orgB);

        // Políticas
        jdbcTemplate.update("INSERT INTO planning_policy_versions (id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes, effective_at, created_by_user_id, change_reason, created_at) " +
                "VALUES (?, ?, 1, 660, 2400, SYSUTCDATETIME(), ?, 'Politica A', SYSUTCDATETIME());", policyA, orgA, adminNoEmpA);
        jdbcTemplate.update("UPDATE organizations SET current_policy_version_id = ? WHERE id = ?;", policyA, orgA);

        jdbcTemplate.update("INSERT INTO planning_policy_versions (id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes, effective_at, created_by_user_id, change_reason, created_at) " +
                "VALUES (?, ?, 1, 660, 2400, SYSUTCDATETIME(), ?, 'Politica B', SYSUTCDATETIME());", policyB, orgB, adminB);
        jdbcTemplate.update("UPDATE organizations SET current_policy_version_id = ? WHERE id = ?;", policyB, orgB);
    }

    @AfterEach
    void tearDown() {
        if (jdbcTemplate != null) {
            try {
                jdbcTemplate.update("DELETE FROM open_shift_claims WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM open_shifts WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM absence_requests WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM swap_events WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM swap_assignment_reservations WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM swap_requests WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM internal_notifications WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM publication_assignments WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM assignment_revisions WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM assignments WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("UPDATE schedules SET current_publication_id = NULL WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM schedule_publications WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM planning_change_sets WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM schedules WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("UPDATE organizations SET current_policy_version_id = NULL WHERE id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM planning_policy_versions WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM app_users WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM employees WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM positions WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM sites WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM organizations WHERE id IN (?, ?)", orgA, orgB);
            } catch (Exception ignored) {
            }
        }
    }

    @Test
    @DisplayName("1. Destinatarios y Aislamiento: Notifica a Administrador y Supervisor sin colisionar con Colaboradores ni Org B")
    void testDestinatariosAislamientoYDeduplicacion() {
        UUID referenceId = UUID.randomUUID();

        // Emitir notificación de revisión
        supervisorNotificationService.notifyReviewers(
                orgA,
                NotificationType.SOLICITUD_AUSENCIA_CREADA,
                referenceId,
                "Nueva solicitud de ausencia",
                "Un colaborador ha solicitado una ausencia que requiere tu revisión.",
                Set.of(),
                null,
                null,
                null,
                null,
                now
        );

        // A. Admin sin employee_id en Org A recibe exactamente 1 notificación
        List<InternalNotification> adminNotifs = notificationRepo.findByRecipient(orgA, adminNoEmpA, null, false);
        assertThat(adminNotifs).hasSize(1);
        assertThat(adminNotifs.get(0).recipientUserId()).isEqualTo(adminNoEmpA);
        assertThat(adminNotifs.get(0).recipientEmployeeId()).isNull();
        assertThat(adminNotifs.get(0).type()).isEqualTo(NotificationType.SOLICITUD_AUSENCIA_CREADA);

        // B. Supervisor con employee_id en Org A recibe exactamente 1 notificación
        List<InternalNotification> supNotifs = notificationRepo.findByRecipient(orgA, supervisorWithEmpA, empSupA, false);
        assertThat(supNotifs).hasSize(1);
        assertThat(supNotifs.get(0).recipientUserId()).isEqualTo(supervisorWithEmpA);

        // C. Colaboradores de Org A NO reciben notificación de revisión
        List<InternalNotification> colab1Notifs = notificationRepo.findByRecipient(orgA, colab1A, emp1A, false);
        assertThat(colab1Notifs).isEmpty();

        // D. Administrador de Org B NO recibe notificación (aislamiento estricto)
        List<InternalNotification> adminBNotifs = notificationRepo.findByRecipient(orgB, adminB, null, false);
        assertThat(adminBNotifs).isEmpty();

        // E. Deduplicación ante reintentos: llamar nuevamente notifyReviewers no duplica
        supervisorNotificationService.notifyReviewers(
                orgA,
                NotificationType.SOLICITUD_AUSENCIA_CREADA,
                referenceId,
                "Reintento",
                "Mensaje reintento",
                Set.of(),
                null,
                null,
                null,
                null,
                now
        );
        assertThat(notificationRepo.findByRecipient(orgA, adminNoEmpA, null, false)).hasSize(1);
        assertThat(notificationRepo.findByRecipient(orgA, supervisorWithEmpA, empSupA, false)).hasSize(1);
    }

    @Test
    @DisplayName("2. Restricción de autoaprobación (RN-039): Excluye a participantes de la notificación de intercambio")
    void testRestriccionAutoaprobacionIntercambio() {
        UUID swapId = UUID.randomUUID();

        // Supervisor A es el solicitante o participante del intercambio
        supervisorNotificationService.notifyReviewers(
                orgA,
                NotificationType.INTERCAMBIO_ACEPTADO_COMPANERO,
                swapId,
                "Intercambio aceptado",
                "Requiere revisión",
                Set.of(supervisorWithEmpA), // Supervisor A excluido por RN-039
                null,
                null,
                null,
                null,
                now
        );

        // Admin A (que no es participante) recibe la notificación
        List<InternalNotification> adminNotifs = notificationRepo.findByRecipient(orgA, adminNoEmpA, null, false);
        assertThat(adminNotifs).hasSize(1);

        // Supervisor A (que participó) NO recibe la notificación
        List<InternalNotification> supNotifs = notificationRepo.findByRecipient(orgA, supervisorWithEmpA, empSupA, false);
        assertThat(supNotifs).isEmpty();
    }

    @Test
    @DisplayName("3. Rollback Transaccional en Solicitud de Ausencia: Si falla la notificación, no se guarda la solicitud")
    void testRollbackEnCreacionDeAusencia() {
        FailingNotificationRepository failingRepo = new FailingNotificationRepository(notificationRepo);
        SupervisorReviewNotificationService failingNotificationService = new SupervisorReviewNotificationService(failingRepo);

        CreateAbsenceRequestUseCase rawUseCase = new CreateAbsenceRequestUseCase(
                absenceRequestRepository,
                employeeValidationPort,
                fixedClock,
                failingNotificationService
        );

        TransactionInterceptor txInterceptor = new TransactionInterceptor(txManager, new AnnotationTransactionAttributeSource());
        ProxyFactory proxyFactory = new ProxyFactory(rawUseCase);
        proxyFactory.addAdvice(txInterceptor);
        CreateAbsenceRequestUseCase transactionalUseCase = (CreateAbsenceRequestUseCase) proxyFactory.getProxy();

        failingRepo.setShouldFail(true);

        Instant startsAt = now.plus(Duration.ofDays(1));
        Instant endsAt = now.plus(Duration.ofDays(2));

        assertThatThrownBy(() -> transactionalUseCase.execute(
                orgA, emp1A, startsAt, endsAt, "VACACIONES", "Vacaciones privadas", colab1A
        ))
        .isInstanceOf(NotificationDataAccessException.class)
        .hasMessageContaining("Fallo controlado");

        // En SQL Server: ni solicitud de ausencia ni notificación deben existir
        Integer absenceCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM absence_requests WHERE organization_id = ?",
                Integer.class, orgA
        );
        assertThat(absenceCount).as("La solicitud de ausencia debe haberse revertido").isEqualTo(0);

        Integer notifCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM internal_notifications WHERE organization_id = ?",
                Integer.class, orgA
        );
        assertThat(notifCount).as("No deben quedar notificaciones huérfanas tras el rollback").isEqualTo(0);
    }

    private static class FailingNotificationRepository implements InternalNotificationRepository {
        private final InternalNotificationRepository delegate;
        private volatile boolean shouldFail = false;

        FailingNotificationRepository(InternalNotificationRepository delegate) {
            this.delegate = delegate;
        }

        void setShouldFail(boolean shouldFail) {
            this.shouldFail = shouldFail;
        }

        @Override
        public void saveAllIdempotent(List<InternalNotification> notifications) {
            if (shouldFail) {
                throw new NotificationDataAccessException(
                        "Fallo controlado al guardar notificaciones de revisión",
                        new RuntimeException("Simulated SQL Server connection failure")
                );
            }
            delegate.saveAllIdempotent(notifications);
        }

        @Override
        public List<InternalNotification> findByRecipient(UUID organizationId, UUID userId, UUID employeeId, boolean unreadOnly) {
            return delegate.findByRecipient(organizationId, userId, employeeId, unreadOnly);
        }

        @Override
        public int countUnread(UUID organizationId, UUID userId, UUID employeeId) {
            return delegate.countUnread(organizationId, userId, employeeId);
        }

        @Override
        public boolean markAsRead(UUID organizationId, UUID userId, UUID employeeId, UUID notificationId, Instant readAt) {
            return delegate.markAsRead(organizationId, userId, employeeId, notificationId, readAt);
        }

        @Override
        public int markAllAsRead(UUID organizationId, UUID userId, UUID employeeId, Instant readAt) {
            return delegate.markAllAsRead(organizationId, userId, employeeId, readAt);
        }

        @Override
        public Optional<InternalNotification> findById(UUID organizationId, UUID userId, UUID employeeId, UUID notificationId) {
            return delegate.findById(organizationId, userId, employeeId, notificationId);
        }

        @Override
        public List<ReviewerRecipient> findActiveReviewers(UUID organizationId) {
            return delegate.findActiveReviewers(organizationId);
        }
    }
}
