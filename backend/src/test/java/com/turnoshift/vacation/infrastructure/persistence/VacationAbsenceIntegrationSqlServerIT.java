package com.turnoshift.vacation.infrastructure.persistence;

import com.turnoshift.absence.application.ApproveAbsenceRequestUseCase;
import com.turnoshift.absence.application.CancelAbsenceRequestUseCase;
import com.turnoshift.absence.application.CreateAbsenceRequestUseCase;
import com.turnoshift.absence.application.RejectAbsenceRequestUseCase;
import com.turnoshift.absence.domain.AbsenceRequest;
import com.turnoshift.absence.domain.AbsenceRequestStatus;
import com.turnoshift.absence.domain.exceptions.AbsenceRequestConflictException;
import com.turnoshift.absence.infrastructure.persistence.JdbcAbsenceRequestRepository;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.infrastructure.JdbcOrganizationConfigurationRepository;
import com.turnoshift.schedule.domain.ports.PublishedAssignmentConflictException;
import com.turnoshift.schedule.infrastructure.persistence.JdbcPlanningOperationalLockAdapter;
import com.turnoshift.schedule.infrastructure.persistence.JdbcPublishedAssignmentCommitmentAdapter;
import com.turnoshift.unavailability.application.CreateUnavailabilityUseCase;
import com.turnoshift.unavailability.domain.EmployeeUnavailability;
import com.turnoshift.unavailability.domain.EmployeeUnavailabilityRepository;
import com.turnoshift.unavailability.domain.EmployeeValidationPort;
import com.turnoshift.unavailability.domain.OrganizationTimezonePort;
import com.turnoshift.unavailability.domain.UnavailabilityReason;
import com.turnoshift.unavailability.infrastructure.adapter.OrganizationTimezoneAdapter;
import com.turnoshift.unavailability.infrastructure.persistence.JdbcEmployeeUnavailabilityRepository;
import com.turnoshift.vacation.application.AdjustVacationBalanceUseCase;
import com.turnoshift.vacation.application.AssignVacationBalanceUseCase;
import com.turnoshift.vacation.domain.EmployeeVacationBalance;
import com.turnoshift.vacation.domain.VacationBalanceTransaction;
import com.turnoshift.vacation.domain.VacationPeriodSplitEngine;
import com.turnoshift.vacation.domain.VacationRequestBreakdown;
import com.turnoshift.vacation.domain.VacationTransactionType;
import com.turnoshift.vacation.domain.exceptions.InsufficientVacationBalanceException;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pruebas de integración de Entrega 4.2 contra SQL Server en turnoshift_test_b4.
 *
 * <p>Cubre:
 * <ul>
 *   <li>Cruce de año y rollback atómico completo si falta bolsa o saldo.</li>
 *   <li>Reserva concurrente evitando sobregiro mediante bloqueo pesimista ordenado.</li>
 *   <li>Liberación de reserva en rechazo y en cancelación (exactamente una vez).</li>
 *   <li>Aprobación bloqueada por turno publicado en conflicto (conserva estado PENDIENTE y reserva).</li>
 *   <li>Aprobación exitosa con traspaso a days_used, registro en ledger e indisponibilidad creada.</li>
 * </ul>
 */
@DisplayName("IT Real SQL Server: Entrega 4.2 — Integración de Saldo de Vacaciones con Ausencias")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class VacationAbsenceIntegrationSqlServerIT {

    private static final String TEST_DB_NAME = "turnoshift_test_b4";
    private static String dbUrl;
    private static String dbUser;
    private static String dbPass;
    private static JdbcTemplate jdbcTemplate;
    private static DataSourceTransactionManager transactionManager;
    private static TransactionTemplate transactionTemplate;

    // Repositorios y adaptadores
    private JdbcEmployeeVacationBalanceRepository balanceRepository;
    private JdbcVacationBalanceTransactionRepository transactionRepository;
    private JdbcVacationRequestBreakdownRepository breakdownRepository;
    private JdbcAbsenceRequestRepository absenceRepository;
    private JdbcEmployeeUnavailabilityRepository unavailabilityRepository;
    private JdbcPlanningOperationalLockAdapter planningOperationalLockPort;
    private JdbcPublishedAssignmentCommitmentAdapter publishedAssignmentCommitmentQueryPort;
    private OrganizationTimezonePort organizationTimezonePort;
    private EmployeeValidationPort employeeValidationPort;
    private VacationPeriodSplitEngine vacationPeriodSplitEngine;

    // Casos de uso
    private AssignVacationBalanceUseCase assignVacationBalanceUseCase;
    private AdjustVacationBalanceUseCase adjustVacationBalanceUseCase;
    private CreateAbsenceRequestUseCase createAbsenceRequestUseCase;
    private ApproveAbsenceRequestUseCase approveAbsenceRequestUseCase;
    private RejectAbsenceRequestUseCase rejectAbsenceRequestUseCase;
    private CancelAbsenceRequestUseCase cancelAbsenceRequestUseCase;

    // Entidades padre
    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID posId = UUID.randomUUID();
    private final UUID adminUserId = UUID.randomUUID();
    private final UUID userEmp1Id = UUID.randomUUID();
    private final UUID empId1 = UUID.randomUUID();
    private final UUID empId2 = UUID.randomUUID();

    // Fecha base en mayo de 2026 para que todas las ausencias simuladas de 2026 sean futuras
    private final Instant baseTime = Instant.parse("2026-05-01T10:00:00Z");
    private final Clock clock = Clock.fixed(baseTime, ZoneOffset.UTC);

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
            throw new IllegalStateException(
                    "No se encontró la credencial de conexión a SQL Server. " +
                    "Configure TURNOSHIFT_DB_PASSWORD o defina MSSQL_SA_PASSWORD en infra/.env.dev."
            );
        }

        String masterUrl = "jdbc:sqlserver://localhost:11433;databaseName=master;encrypt=false";
        try (Connection conn = DriverManager.getConnection(masterUrl, dbUser, dbPass);
             Statement stmt = conn.createStatement()) {
            stmt.execute("IF DB_ID('" + TEST_DB_NAME + "') IS NULL CREATE DATABASE " + TEST_DB_NAME + ";");
        }

        dbUrl = "jdbc:sqlserver://localhost:11433;databaseName=" + TEST_DB_NAME + ";encrypt=false";

        Flyway flyway = Flyway.configure()
                .dataSource(dbUrl, dbUser, dbPass)
                .locations("classpath:db/migration")
                .cleanDisabled(true)
                .load();

        MigrateResult result = flyway.migrate();
        assertThat(result.success).as("Flyway migrate debe ser exitoso").isTrue();

        DriverManagerDataSource dataSource = new DriverManagerDataSource(dbUrl, dbUser, dbPass);
        dataSource.setDriverClassName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
        jdbcTemplate = new JdbcTemplate(dataSource);
        transactionManager = new DataSourceTransactionManager(dataSource);
        transactionTemplate = new TransactionTemplate(transactionManager);

        verifyTestDatabaseSafety();
    }

    private static void verifyTestDatabaseSafety() {
        if (jdbcTemplate != null) {
            String currentDb = jdbcTemplate.queryForObject("SELECT DB_NAME()", String.class);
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

        balanceRepository = new JdbcEmployeeVacationBalanceRepository(jdbcTemplate);
        transactionRepository = new JdbcVacationBalanceTransactionRepository(jdbcTemplate);
        breakdownRepository = new JdbcVacationRequestBreakdownRepository(jdbcTemplate);
        absenceRepository = new JdbcAbsenceRequestRepository(jdbcTemplate);
        unavailabilityRepository = new JdbcEmployeeUnavailabilityRepository(jdbcTemplate);
        planningOperationalLockPort = new JdbcPlanningOperationalLockAdapter(jdbcTemplate);
        publishedAssignmentCommitmentQueryPort = new JdbcPublishedAssignmentCommitmentAdapter(jdbcTemplate, clock);
        OrganizationConfigurationRepository orgConfigRepo = new JdbcOrganizationConfigurationRepository(jdbcTemplate);
        organizationTimezonePort = new OrganizationTimezoneAdapter(orgConfigRepo);
        employeeValidationPort = (oId, eId) -> {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM employees WHERE organization_id = ? AND id = ? AND is_active = 1",
                    Integer.class, oId, eId
            );
            return count != null && count > 0;
        };
        vacationPeriodSplitEngine = new VacationPeriodSplitEngine();

        assignVacationBalanceUseCase = new AssignVacationBalanceUseCase(
                balanceRepository,
                transactionRepository,
                employeeValidationPort,
                clock
        );

        adjustVacationBalanceUseCase = new AdjustVacationBalanceUseCase(
                balanceRepository,
                transactionRepository,
                clock
        );

        createAbsenceRequestUseCase = new CreateAbsenceRequestUseCase(
                absenceRepository,
                employeeValidationPort,
                clock,
                null,
                balanceRepository,
                transactionRepository,
                breakdownRepository,
                vacationPeriodSplitEngine,
                organizationTimezonePort
        );

        CreateUnavailabilityUseCase createUnavailabilityUseCase = new CreateUnavailabilityUseCase(
                unavailabilityRepository,
                employeeValidationPort,
                planningOperationalLockPort,
                publishedAssignmentCommitmentQueryPort,
                clock
        );

        approveAbsenceRequestUseCase = new ApproveAbsenceRequestUseCase(
                absenceRepository,
                createUnavailabilityUseCase,
                clock,
                balanceRepository,
                transactionRepository,
                breakdownRepository
        );

        rejectAbsenceRequestUseCase = new RejectAbsenceRequestUseCase(
                absenceRepository,
                clock,
                balanceRepository,
                transactionRepository,
                breakdownRepository
        );

        cancelAbsenceRequestUseCase = new CancelAbsenceRequestUseCase(
                absenceRepository,
                clock,
                balanceRepository,
                transactionRepository,
                breakdownRepository
        );

        // Crear datos base
        jdbcTemplate.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org Aislada B4 IT', 'ACTIVA', 'America/Bogota', 20, 1);
                """, orgId, "ORG-" + orgId.toString().substring(0, 8).toUpperCase());

        jdbcTemplate.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, employee_id)
                VALUES (?, ?, ?, ?, 'Admin B4 IT', 'ADMINISTRADOR', NULL);
                """, adminUserId, orgId, "admin." + adminUserId.toString().substring(0, 8) + "@isolated.b4", "ADMIN." + adminUserId.toString().substring(0, 8) + "@ISOLATED.B4");

        jdbcTemplate.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Sede B4 IT', 1);
                """, siteId, orgId, "SITE-" + siteId.toString().substring(0, 8).toUpperCase());

        jdbcTemplate.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Puesto B4 IT', 1);
                """, posId, orgId, "POS-" + posId.toString().substring(0, 8).toUpperCase());

        jdbcTemplate.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Colaborador A', ?, ?, 1);
                """, empId1, orgId, "EMP-A-" + empId1.toString().substring(0, 6).toUpperCase(), posId, siteId);

        jdbcTemplate.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Colaborador B', ?, ?, 1);
                """, empId2, orgId, "EMP-B-" + empId2.toString().substring(0, 6).toUpperCase(), posId, siteId);

        // Usuario para el colaborador A (autor de solicitudes)
        jdbcTemplate.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, employee_id)
                VALUES (?, ?, ?, ?, 'Colaborador A User', 'COLABORADOR', ?);
                """, userEmp1Id, orgId, "colab.a." + userEmp1Id.toString().substring(0, 8) + "@isolated.b4", "COLAB.A." + userEmp1Id.toString().substring(0, 8) + "@ISOLATED.B4", empId1);
    }

    @AfterEach
    void cleanTestData() {
        if (jdbcTemplate != null) {
            verifyTestDatabaseSafety();

            // 1. Ausencias y dependientes
            jdbcTemplate.update("DELETE FROM vacation_balance_transactions WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM absence_request_vacation_breakdowns WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM absence_requests WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM employee_unavailabilities WHERE organization_id = ?", orgId);

            // 2. Planificación
            jdbcTemplate.update("DELETE FROM publication_assignments WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM assignment_revisions WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM assignments WHERE organization_id = ?", orgId);
            jdbcTemplate.update("UPDATE schedules SET current_publication_id = NULL WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM schedule_publications WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM planning_change_sets WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM schedule_drafts WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM schedules WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM planning_policy_versions WHERE organization_id = ?", orgId);

            // 3. Bolsas
            jdbcTemplate.update("DELETE FROM employee_vacation_balances WHERE organization_id = ?", orgId);

            // 4. Usuarios antes que empleados (por FK fk_app_users_employee)
            jdbcTemplate.update("DELETE FROM app_users WHERE organization_id = ?", orgId);

            // 5. Empleados y entidades padre
            jdbcTemplate.update("DELETE FROM employees WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM positions WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM sites WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM organizations WHERE id = ?", orgId);
        }
    }

    @Test
    @Order(1)
    @DisplayName("01. Cruce de año: particiona días por año, y ante falta de bolsa revierte toda la transacción atómicamente")
    void test01_crossYearReservation_atomicRollbackWhenBalanceMissing() {
        // Asignar bolsa únicamente para 2026 (15 días), sin bolsa para 2027
        transactionTemplate.execute(status -> {
            assignVacationBalanceUseCase.execute(orgId, empId1, 2026, BigDecimal.valueOf(15), "Bolsa 2026", adminUserId);
            return null;
        });

        // Solicitud que cruza el año: del 28 de diciembre de 2026 al 3 de enero de 2027 (inclusivo en America/Bogota)
        // 2026-12-28 00:00 America/Bogota = 2026-12-28T05:00:00Z
        // 2027-01-03 23:59:59 America/Bogota -> planificación termina 2027-01-04T05:00:00Z
        Instant startsAt = Instant.parse("2026-12-28T05:00:00Z");
        Instant endsAt = Instant.parse("2027-01-04T05:00:00Z");

        // Intentar registrar la solicitud en una transacción
        assertThatThrownBy(() -> {
            transactionTemplate.execute(status -> {
                return createAbsenceRequestUseCase.execute(
                        orgId, empId1, startsAt, endsAt, "VACACIONES", "Vacaciones Fin de Año", userEmp1Id
                );
            });
        }).isInstanceOf(InsufficientVacationBalanceException.class)
          .hasMessageContaining("No existe bolsa de vacaciones para el período 2027");

        // Verificar ROLLBACK COMPLETO: el saldo 2026 debe permanecer intacto (0 pendientes, 15 disponibles)
        EmployeeVacationBalance bal2026 = balanceRepository.findByEmployeeAndYear(orgId, empId1, 2026).orElseThrow();
        assertThat(bal2026.getDaysPendingApproval()).isEqualByComparingTo("0.00");
        assertThat(bal2026.getAvailableDays()).isEqualByComparingTo("15.00");

        // No debe haber solicitudes ni desgloses registrados
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM absence_requests WHERE organization_id = ?", Integer.class, orgId
        )).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM absence_request_vacation_breakdowns WHERE organization_id = ?", Integer.class, orgId
        )).isZero();

        // Ahora asignamos la bolsa de 2027 (15 días)
        transactionTemplate.execute(status -> {
            assignVacationBalanceUseCase.execute(orgId, empId1, 2027, BigDecimal.valueOf(15), "Bolsa 2027", adminUserId);
            return null;
        });

        // Registrar la solicitud nuevamente en una transacción
        AbsenceRequest req = transactionTemplate.execute(status -> {
            return createAbsenceRequestUseCase.execute(
                    orgId, empId1, startsAt, endsAt, "VACACIONES", "Vacaciones Fin de Año", userEmp1Id
            );
        });

        assertThat(req).isNotNull();
        assertThat(req.getStatus()).isEqualTo(AbsenceRequestStatus.PENDIENTE);

        // Verificar saldos actualizados:
        // 2026: 28, 29, 30, 31 de diciembre = 4 días
        // 2027: 1, 2, 3 de enero = 3 días
        EmployeeVacationBalance bal2026After = balanceRepository.findByEmployeeAndYear(orgId, empId1, 2026).orElseThrow();
        assertThat(bal2026After.getDaysPendingApproval()).isEqualByComparingTo("4.00");
        assertThat(bal2026After.getAvailableDays()).isEqualByComparingTo("11.00");

        EmployeeVacationBalance bal2027After = balanceRepository.findByEmployeeAndYear(orgId, empId1, 2027).orElseThrow();
        assertThat(bal2027After.getDaysPendingApproval()).isEqualByComparingTo("3.00");
        assertThat(bal2027After.getAvailableDays()).isEqualByComparingTo("12.00");

        // Verificar desglose persistido en base de datos
        List<VacationRequestBreakdown> breakdowns = breakdownRepository.findByAbsenceRequest(orgId, req.getId());
        assertThat(breakdowns).hasSize(2);
        assertThat(breakdowns.stream().filter(b -> b.getPeriodYear() == 2026).findFirst().orElseThrow().getDaysRequested())
                .isEqualByComparingTo("4.00");
        assertThat(breakdowns.stream().filter(b -> b.getPeriodYear() == 2027).findFirst().orElseThrow().getDaysRequested())
                .isEqualByComparingTo("3.00");

        // Verificar 2 movimientos de RESERVA_SOLICITUD en el libro mayor
        List<VacationBalanceTransaction> txs = transactionRepository.findByAbsenceRequest(orgId, req.getId());
        assertThat(txs).hasSize(2);
        assertThat(txs).allMatch(t -> t.getTransactionType() == VacationTransactionType.RESERVA_SOLICITUD);
    }

    @Test
    @Order(2)
    @DisplayName("02. Concurrencia real: dos solicitudes simultáneas que exceden el saldo disponible impiden el sobregiro")
    void test02_concurrentReservation_preventsOverdraft() throws Exception {
        // Asignar bolsa con 5 días en 2026
        transactionTemplate.execute(status -> {
            assignVacationBalanceUseCase.execute(orgId, empId1, 2026, BigDecimal.valueOf(5), "Bolsa 5 días", adminUserId);
            return null;
        });

        // 2 solicitudes que requieren 4 días cada una:
        // Solicitud 1: 1 a 4 de junio (4 días)
        // Solicitud 2: 1 a 4 de julio (4 días)
        // Solo 5 disponibles: una debe tener éxito y la otra debe fallar por saldo insuficiente
        Instant req1Start = Instant.parse("2026-06-01T05:00:00Z");
        Instant req1End = Instant.parse("2026-06-05T05:00:00Z");

        Instant req2Start = Instant.parse("2026-07-01T05:00:00Z");
        Instant req2End = Instant.parse("2026-07-05T05:00:00Z");

        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch finishGate = new CountDownLatch(2);

        AtomicBoolean thread1Success = new AtomicBoolean(false);
        AtomicBoolean thread2Success = new AtomicBoolean(false);
        AtomicReference<Throwable> thread1Error = new AtomicReference<>();
        AtomicReference<Throwable> thread2Error = new AtomicReference<>();

        Thread t1 = new Thread(() -> {
            try {
                startGate.await();
                transactionTemplate.execute(status -> {
                    createAbsenceRequestUseCase.execute(orgId, empId1, req1Start, req1End, "VACACIONES", "Semana 1", userEmp1Id);
                    return null;
                });
                thread1Success.set(true);
            } catch (Throwable e) {
                thread1Error.set(e);
            } finally {
                finishGate.countDown();
            }
        });

        Thread t2 = new Thread(() -> {
            try {
                startGate.await();
                transactionTemplate.execute(status -> {
                    createAbsenceRequestUseCase.execute(orgId, empId1, req2Start, req2End, "VACACIONES", "Semana 2", userEmp1Id);
                    return null;
                });
                thread2Success.set(true);
            } catch (Throwable e) {
                thread2Error.set(e);
            } finally {
                finishGate.countDown();
            }
        });

        t1.start();
        t2.start();
        startGate.countDown();

        boolean completedInTime = finishGate.await(10, TimeUnit.SECONDS);
        assertThat(completedInTime).as("Ambos hilos deben finalizar en menos de 10 segundos").isTrue();

        t1.join(1000);
        t2.join(1000);

        // Exactamente un hilo debe tener éxito y el otro debe fallar
        assertThat(thread1Success.get() ^ thread2Success.get())
                .as("Exactamente una solicitud concurrente debe tener éxito y la otra fallar")
                .isTrue();

        Throwable failedError = thread1Success.get() ? thread2Error.get() : thread1Error.get();
        assertThat(failedError).isNotNull();
        if (failedError.getCause() != null) {
            assertThat(failedError).hasRootCauseInstanceOf(InsufficientVacationBalanceException.class);
        } else {
            assertThat(failedError).isInstanceOf(InsufficientVacationBalanceException.class);
        }
        assertThat(failedError.getMessage()).contains("Saldo insuficiente");

        // Estado final en la base de datos: 4 reservados, 1 disponible (¡sin sobregiro!)
        EmployeeVacationBalance balance = balanceRepository.findByEmployeeAndYear(orgId, empId1, 2026).orElseThrow();
        assertThat(balance.getTotalDaysAllocated()).isEqualByComparingTo("5.00");
        assertThat(balance.getDaysPendingApproval()).isEqualByComparingTo("4.00");
        assertThat(balance.getDaysUsed()).isEqualByComparingTo("0.00");
        assertThat(balance.getAvailableDays()).isEqualByComparingTo("1.00");

        // Solo 1 solicitud registrada en estado PENDIENTE
        List<AbsenceRequest> requests = absenceRepository.findByEmployee(orgId, empId1);
        assertThat(requests).hasSize(1);
        assertThat(requests.getFirst().getStatus()).isEqualTo(AbsenceRequestStatus.PENDIENTE);
    }

    @Test
    @Order(3)
    @DisplayName("03. Liberación de saldo: al rechazar o cancelar, libera la reserva exactamente una vez y registra el libro mayor")
    void test03_releaseOnRejectAndCancel() {
        // 1. Asignar bolsa de 15 días para 2026
        transactionTemplate.execute(status -> {
            assignVacationBalanceUseCase.execute(orgId, empId1, 2026, BigDecimal.valueOf(15), "Bolsa 15 días", adminUserId);
            return null;
        });

        // 2. Crear solicitud por 5 días: del 1 al 5 de junio
        Instant req1Start = Instant.parse("2026-06-01T05:00:00Z");
        Instant req1End = Instant.parse("2026-06-06T05:00:00Z");

        AbsenceRequest req1 = transactionTemplate.execute(status -> {
            return createAbsenceRequestUseCase.execute(orgId, empId1, req1Start, req1End, "VACACIONES", "Viaje", userEmp1Id);
        });

        // Saldo tras reserva: 5 pendientes, 10 disponibles
        EmployeeVacationBalance balAfterReq = balanceRepository.findByEmployeeAndYear(orgId, empId1, 2026).orElseThrow();
        assertThat(balAfterReq.getDaysPendingApproval()).isEqualByComparingTo("5.00");
        assertThat(balAfterReq.getAvailableDays()).isEqualByComparingTo("10.00");

        // 3. Supervisor rechaza la solicitud
        transactionTemplate.execute(status -> {
            rejectAbsenceRequestUseCase.execute(orgId, req1.getId(), "No es posible conceder en esa fecha", adminUserId);
            return null;
        });

        // Saldo tras rechazo: 0 pendientes, 15 disponibles
        EmployeeVacationBalance balAfterReject = balanceRepository.findByEmployeeAndYear(orgId, empId1, 2026).orElseThrow();
        assertThat(balAfterReject.getDaysPendingApproval()).isEqualByComparingTo("0.00");
        assertThat(balAfterReject.getAvailableDays()).isEqualByComparingTo("15.00");

        // Solicitud en estado RECHAZADA
        AbsenceRequest req1Reloaded = absenceRepository.findById(orgId, req1.getId()).orElseThrow();
        assertThat(req1Reloaded.getStatus()).isEqualTo(AbsenceRequestStatus.RECHAZADA);

        // Movimiento de liberación registrado en el libro mayor (filtrando por tipo de movimiento)
        List<VacationBalanceTransaction> txsReject = transactionRepository.findByAbsenceRequest(orgId, req1.getId());
        assertThat(txsReject).hasSize(2); // RESERVA_SOLICITUD y LIBERACION_RECHAZO
        VacationBalanceTransaction rejectTx = txsReject.stream()
                .filter(t -> t.getTransactionType() == VacationTransactionType.LIBERACION_RECHAZO)
                .findFirst()
                .orElseThrow();
        assertThat(rejectTx.getAmount()).isEqualByComparingTo("5.00");
        assertThat(rejectTx.getBalanceAfterPending()).isEqualByComparingTo("0.00");
        assertThat(rejectTx.getBalanceAfterAvailable()).isEqualByComparingTo("15.00");

        // Intentar rechazar de nuevo falla por estado
        assertThatThrownBy(() -> {
            transactionTemplate.execute(status -> {
                rejectAbsenceRequestUseCase.execute(orgId, req1.getId(), "Segundo rechazo", adminUserId);
                return null;
            });
        }).isInstanceOf(AbsenceRequestConflictException.class);

        // 4. Crear segunda solicitud por 3 días: del 10 al 12 de julio
        Instant req2Start = Instant.parse("2026-07-10T05:00:00Z");
        Instant req2End = Instant.parse("2026-07-13T05:00:00Z");

        AbsenceRequest req2 = transactionTemplate.execute(status -> {
            return createAbsenceRequestUseCase.execute(orgId, empId1, req2Start, req2End, "VACACIONES", "Escapada", userEmp1Id);
        });

        // Colaborador cancela su propia solicitud
        transactionTemplate.execute(status -> {
            cancelAbsenceRequestUseCase.execute(orgId, req2.getId(), empId1);
            return null;
        });

        // Saldo tras cancelación: 0 pendientes, 15 disponibles
        EmployeeVacationBalance balAfterCancel = balanceRepository.findByEmployeeAndYear(orgId, empId1, 2026).orElseThrow();
        assertThat(balAfterCancel.getDaysPendingApproval()).isEqualByComparingTo("0.00");
        assertThat(balAfterCancel.getAvailableDays()).isEqualByComparingTo("15.00");

        // Solicitud en estado CANCELADA
        AbsenceRequest req2Reloaded = absenceRepository.findById(orgId, req2.getId()).orElseThrow();
        assertThat(req2Reloaded.getStatus()).isEqualTo(AbsenceRequestStatus.CANCELADA);

        // Movimiento de liberación por cancelación en el libro mayor
        List<VacationBalanceTransaction> txsCancel = transactionRepository.findByAbsenceRequest(orgId, req2.getId());
        assertThat(txsCancel).hasSize(2);
        VacationBalanceTransaction cancelTx = txsCancel.stream()
                .filter(t -> t.getTransactionType() == VacationTransactionType.LIBERACION_CANCELACION)
                .findFirst()
                .orElseThrow();
        assertThat(cancelTx.getAmount()).isEqualByComparingTo("3.00");
    }

    @Test
    @Order(4)
    @DisplayName("04. Aprobación bloqueada por turno publicado: conserva la solicitud en PENDIENTE y su saldo reservado intacto")
    void test04_approvalBlockedByPublishedShift_preservesPendingAndReservation() {
        // Asignar bolsa de 15 días
        transactionTemplate.execute(status -> {
            assignVacationBalanceUseCase.execute(orgId, empId1, 2026, BigDecimal.valueOf(15), "Bolsa 15 días", adminUserId);
            return null;
        });

        // Solicitud del 10 al 14 de agosto de 2026 (5 días)
        // 2026-08-10 es lunes
        Instant reqStart = Instant.parse("2026-08-10T05:00:00Z");
        Instant reqEnd = Instant.parse("2026-08-15T05:00:00Z");

        AbsenceRequest req = transactionTemplate.execute(status -> {
            return createAbsenceRequestUseCase.execute(orgId, empId1, reqStart, reqEnd, "VACACIONES", "Vacaciones agosto", userEmp1Id);
        });

        // Saldo: 5 reservados, 10 disponibles
        EmployeeVacationBalance balBefore = balanceRepository.findByEmployeeAndYear(orgId, empId1, 2026).orElseThrow();
        assertThat(balBefore.getDaysPendingApproval()).isEqualByComparingTo("5.00");

        // Crear publicación de turno oficial que solapa: turno publicado el 12 de agosto de 08:00 a 16:00
        Instant shiftStart = Instant.parse("2026-08-12T13:00:00Z"); // 08:00 hora local
        Instant shiftEnd = Instant.parse("2026-08-12T21:00:00Z");   // 16:00 hora local
        createPublishedShift(empId1, "2026-08-10", shiftStart, shiftEnd);

        // Intentar aprobar la solicitud dentro de una transacción
        assertThatThrownBy(() -> {
            transactionTemplate.execute(status -> {
                approveAbsenceRequestUseCase.execute(orgId, req.getId(), "Aprobación con conflicto", adminUserId);
                return null;
            });
        }).isInstanceOf(PublishedAssignmentConflictException.class)
          .hasMessageContaining("turnos ya publicados");

        // Comprobación crítica: La solicitud DEBE permanecer en estado PENDIENTE
        AbsenceRequest reqReloaded = absenceRepository.findById(orgId, req.getId()).orElseThrow();
        assertThat(reqReloaded.getStatus()).isEqualTo(AbsenceRequestStatus.PENDIENTE);
        assertThat(reqReloaded.getUnavailabilityId()).isNull();

        // Comprobación crítica: El saldo reservado DEBE permanecer intacto (5 pendientes, 0 usados, 10 disponibles)
        EmployeeVacationBalance balAfter = balanceRepository.findByEmployeeAndYear(orgId, empId1, 2026).orElseThrow();
        assertThat(balAfter.getDaysPendingApproval()).isEqualByComparingTo("5.00");
        assertThat(balAfter.getDaysUsed()).isEqualByComparingTo("0.00");
        assertThat(balAfter.getAvailableDays()).isEqualByComparingTo("10.00");

        // No se debe haber insertado ninguna indisponibilidad
        List<EmployeeUnavailability> unavails = unavailabilityRepository.findByEmployee(orgId, empId1, false);
        assertThat(unavails).isEmpty();
    }

    @Test
    @Order(5)
    @DisplayName("05. Aprobación exitosa: mueve saldo a days_used, asienta en el libro mayor y crea indisponibilidad VACACIONES")
    void test05_approvalSuccess_createsUnavailabilityAndConsumesReservation() {
        // Asignar bolsa de 15 días
        transactionTemplate.execute(status -> {
            assignVacationBalanceUseCase.execute(orgId, empId1, 2026, BigDecimal.valueOf(15), "Bolsa 15 días", adminUserId);
            return null;
        });

        // Solicitud sin conflicto: 7 al 11 de septiembre de 2026 (5 días)
        Instant reqStart = Instant.parse("2026-09-07T05:00:00Z");
        Instant reqEnd = Instant.parse("2026-09-12T05:00:00Z");

        AbsenceRequest req = transactionTemplate.execute(status -> {
            return createAbsenceRequestUseCase.execute(orgId, empId1, reqStart, reqEnd, "VACACIONES", "Vacaciones septiembre", userEmp1Id);
        });

        // Aprobar la solicitud dentro de la transacción
        AbsenceRequest approvedReq = transactionTemplate.execute(status -> {
            return approveAbsenceRequestUseCase.execute(orgId, req.getId(), "Aprobadas correctamente", adminUserId);
        });

        assertThat(approvedReq.getStatus()).isEqualTo(AbsenceRequestStatus.APROBADA);
        assertThat(approvedReq.getUnavailabilityId()).isNotNull();

        // Saldo: 0 pendientes, 5 usados, 10 disponibles
        EmployeeVacationBalance balAfter = balanceRepository.findByEmployeeAndYear(orgId, empId1, 2026).orElseThrow();
        assertThat(balAfter.getDaysPendingApproval()).isEqualByComparingTo("0.00");
        assertThat(balAfter.getDaysUsed()).isEqualByComparingTo("5.00");
        assertThat(balAfter.getAvailableDays()).isEqualByComparingTo("10.00");

        // Movimiento CONSUMO_APROBACION en el libro mayor
        List<VacationBalanceTransaction> txs = transactionRepository.findByAbsenceRequest(orgId, req.getId());
        assertThat(txs).hasSize(2);
        VacationBalanceTransaction consumeTx = txs.stream()
                .filter(t -> t.getTransactionType() == VacationTransactionType.CONSUMO_APROBACION)
                .findFirst()
                .orElseThrow();
        assertThat(consumeTx.getAmount()).isEqualByComparingTo("5.00");
        assertThat(consumeTx.getBalanceAfterUsed()).isEqualByComparingTo("5.00");
        assertThat(consumeTx.getBalanceAfterPending()).isEqualByComparingTo("0.00");
        assertThat(consumeTx.getBalanceAfterAvailable()).isEqualByComparingTo("10.00");

        // Indisponibilidad VACACIONES creada en la base de datos vinculada a la ausencia
        EmployeeUnavailability unavail = unavailabilityRepository.findById(orgId, approvedReq.getUnavailabilityId()).orElseThrow();
        assertThat(unavail.reason()).contains(UnavailabilityReason.VACACIONES);
        assertThat(unavail.interval().startsAt()).isEqualTo(reqStart);
        assertThat(unavail.interval().endsAt()).isEqualTo(reqEnd);
        assertThat(unavail.isActive()).isTrue();
    }

    // --- Métodos auxiliares para la creación de turnos publicados en SQL Server ---

    private void createPublishedShift(UUID employeeId, String mondayWeekStart, Instant shiftStart, Instant shiftEnd) {
        UUID policyId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO planning_policy_versions (
                    id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes,
                    created_by_user_id, change_reason
                )
                VALUES (?, ?, 1, 660, 2400, ?, 'Politica inicial IT');
                """, policyId, orgId, adminUserId);

        UUID scheduleId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO schedules (id, organization_id, site_id, week_start, current_publication_id)
                VALUES (?, ?, ?, ?, NULL);
                """, scheduleId, orgId, siteId, mondayWeekStart);

        UUID draftId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO schedule_drafts (
                    id, organization_id, schedule_id, base_publication_id, status, result_publication_id, created_by_user_id
                )
                VALUES (?, ?, ?, NULL, 'BORRADOR', NULL, ?);
                """, draftId, orgId, scheduleId, adminUserId);

        UUID changeSetId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO planning_change_sets (
                    id, organization_id, schedule_id, change_type, actor_user_id, policy_version_id,
                    source_draft_id, reason, empty_schedule_confirmed, validation_fingerprint
                )
                VALUES (?, ?, ?, 'PUBLICACION_BORRADOR', ?, ?, ?, NULL, 0, 0x01);
                """, changeSetId, orgId, scheduleId, adminUserId, policyId, draftId);

        UUID pubId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO schedule_publications (
                    id, organization_id, schedule_id, publication_number, previous_publication_id,
                    policy_version_id, timezone_id_snapshot, origin, change_set_id
                )
                VALUES (?, ?, ?, 1, NULL, ?, 'America/Bogota', 'INICIAL', ?);
                """, pubId, orgId, scheduleId, policyId, changeSetId);

        jdbcTemplate.update("""
                UPDATE schedules SET current_publication_id = ? WHERE organization_id = ? AND id = ?;
                """, pubId, orgId, scheduleId);

        UUID assignId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO assignments (id, organization_id, schedule_id) VALUES (?, ?, ?);
                """, assignId, orgId, scheduleId);

        UUID revId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO assignment_revisions (
                    id, organization_id, schedule_id, assignment_id, revision_number,
                    employee_id, position_id, starts_at, ends_at,
                    employee_name_snapshot, position_name_snapshot, created_by_user_id
                )
                VALUES (?, ?, ?, ?, 1, ?, ?, ?, ?, 'Colaborador A', 'Puesto B4 IT', ?);
                """, revId, orgId, scheduleId, assignId, employeeId, posId,
                OffsetDateTime.ofInstant(shiftStart, ZoneOffset.UTC),
                OffsetDateTime.ofInstant(shiftEnd, ZoneOffset.UTC),
                adminUserId);

        jdbcTemplate.update("""
                INSERT INTO publication_assignments (organization_id, schedule_id, publication_id, assignment_id, assignment_revision_id)
                VALUES (?, ?, ?, ?, ?);
                """, orgId, scheduleId, pubId, assignId, revId);
    }
}
