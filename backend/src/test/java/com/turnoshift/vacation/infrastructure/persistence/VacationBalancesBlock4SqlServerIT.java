package com.turnoshift.vacation.infrastructure.persistence;

import com.turnoshift.vacation.domain.EmployeeVacationBalance;
import com.turnoshift.vacation.domain.VacationBalanceTransaction;
import com.turnoshift.vacation.domain.VacationRequestBreakdown;
import com.turnoshift.vacation.domain.VacationTransactionType;
import com.turnoshift.vacation.domain.exceptions.DuplicateVacationBalanceException;
import com.turnoshift.vacation.domain.exceptions.InsufficientVacationBalanceException;
import com.turnoshift.vacation.domain.exceptions.VacationBalanceOptimisticLockException;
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
import org.springframework.dao.DataAccessException;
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
import java.time.Instant;
import java.util.List;
import java.util.Optional;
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
 * Pruebas de integración reales contra SQL Server en base de datos aislada (turnoshift_test_b4).
 *
 * <p>Cubre:
 * <ul>
 *   <li>Migración Flyway V40 limpia y compatible hacia atrás.</li>
 *   <li>Restricción de unicidad: una sola bolsa por organización, colaborador y año.</li>
 *   <li>Restricciones de dominio: rechazo de importes negativos y prevención de sobregiro (no overdraft).</li>
 *   <li>Integridad foránea compuesta: rechazo estricto de cruces de colaborador en desgloses y ledger.</li>
 *   <li>Lectura pesimista con bloqueo (UPDLOCK): exigencia de transacción activa y orden ascendente por año.</li>
 *   <li>Concurrencia real: bloqueo pesimista efectivo entre transacciones concurrentes.</li>
 *   <li>Historial append-only: conservación de saldos resultantes en el libro mayor.</li>
 *   <li>Control de concurrencia optimista (lock_version).</li>
 * </ul>
 */
@DisplayName("IT Real SQL Server: Bloque 4 (V40) — Bolsas de Vacaciones, Desglose, Ledger y Concurrencia Pesimista")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class VacationBalancesBlock4SqlServerIT {

    private static final String TEST_DB_NAME = "turnoshift_test_b4";
    private static String dbUrl;
    private static String dbUser;
    private static String dbPass;
    private static JdbcTemplate jdbcTemplate;
    private static DataSourceTransactionManager transactionManager;
    private static TransactionTemplate transactionTemplate;

    // Repositorios reales
    private JdbcEmployeeVacationBalanceRepository balanceRepository;
    private JdbcVacationBalanceTransactionRepository transactionRepository;
    private JdbcVacationRequestBreakdownRepository breakdownRepository;

    // Entidades padre aisladas
    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID posId = UUID.randomUUID();
    private final UUID adminUserId = UUID.randomUUID();
    private final UUID empId1 = UUID.randomUUID();
    private final UUID empId2 = UUID.randomUUID();

    private final Instant baseTime = Instant.parse("2026-11-12T10:00:00Z");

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

        // Crear base de datos aislada turnoshift_test_b4 si no existe aún conectando a master
        String masterUrl = "jdbc:sqlserver://localhost:11433;databaseName=master;encrypt=false";
        try (Connection conn = DriverManager.getConnection(masterUrl, dbUser, dbPass);
             Statement stmt = conn.createStatement()) {
            stmt.execute("IF DB_ID('" + TEST_DB_NAME + "') IS NULL CREATE DATABASE " + TEST_DB_NAME + ";");
        }

        dbUrl = "jdbc:sqlserver://localhost:11433;databaseName=" + TEST_DB_NAME + ";encrypt=false";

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
                .as("El esquema debe estar al menos en la versión 40")
                .isGreaterThanOrEqualTo(40);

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

        // Crear datos padre para las pruebas
        jdbcTemplate.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org Aislada Bloque 4', 'ACTIVA', 'America/Bogota', 20, 1);
                """, orgId, "ORG-" + orgId.toString().substring(0, 8).toUpperCase());

        jdbcTemplate.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, employee_id)
                VALUES (?, ?, ?, ?, 'Admin Bloque 4', 'ADMINISTRADOR', NULL);
                """, adminUserId, orgId, "admin." + adminUserId.toString().substring(0, 8) + "@isolated.b4", "ADMIN." + adminUserId.toString().substring(0, 8) + "@ISOLATED.B4");

        jdbcTemplate.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Sede Central B4', 1);
                """, siteId, orgId, "SITE-" + siteId.toString().substring(0, 8).toUpperCase());

        jdbcTemplate.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Puesto B4', 1);
                """, posId, orgId, "POS-" + posId.toString().substring(0, 8).toUpperCase());

        jdbcTemplate.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Colaborador A', ?, ?, 1);
                """, empId1, orgId, "EMP-A-" + empId1.toString().substring(0, 6).toUpperCase(), posId, siteId);

        jdbcTemplate.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Colaborador B', ?, ?, 1);
                """, empId2, orgId, "EMP-B-" + empId2.toString().substring(0, 6).toUpperCase(), posId, siteId);
    }

    @AfterEach
    void cleanTestData() {
        if (jdbcTemplate != null) {
            verifyTestDatabaseSafety();

            jdbcTemplate.update("DELETE FROM vacation_balance_transactions WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM absence_request_vacation_breakdowns WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM absence_requests WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM employee_vacation_balances WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM employees WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM positions WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM sites WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM app_users WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM organizations WHERE id = ?", orgId);
        }
    }

    private UUID createAbsenceRequest(UUID employeeId, Instant start, Instant end, String reason) {
        UUID reqId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO absence_requests (
                    id, organization_id, employee_id, starts_at, ends_at, reason_code, explanation,
                    status, created_by_user_id, created_at, updated_at, lock_version
                ) VALUES (?, ?, ?, ?, ?, ?, 'Solicitud Test IT', 'PENDIENTE', ?, SYSUTCDATETIME(), SYSUTCDATETIME(), 0);
                """, reqId, orgId, employeeId,
                start.atOffset(java.time.ZoneOffset.UTC),
                end.atOffset(java.time.ZoneOffset.UTC),
                reason, adminUserId);
        return reqId;
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // TESTS
    // ─────────────────────────────────────────────────────────────────────────────

    @Test
    @Order(1)
    @DisplayName("01. Flyway V40 se aplica limpiamente y crea las tablas del Bloque 4")
    void test01_flywayMigrationAppliedSuccessfully() {
        Integer balanceTableCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = 'employee_vacation_balances'",
                Integer.class
        );
        Integer breakdownsTableCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = 'absence_request_vacation_breakdowns'",
                Integer.class
        );
        Integer transactionsTableCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = 'vacation_balance_transactions'",
                Integer.class
        );

        assertThat(balanceTableCount).isEqualTo(1);
        assertThat(breakdownsTableCount).isEqualTo(1);
        assertThat(transactionsTableCount).isEqualTo(1);
    }

    @Test
    @Order(2)
    @DisplayName("02. Unicidad: rechaza duplicar bolsa para misma organización, colaborador y año")
    void test02_singleBalancePerOrganizationEmployeeAndYearConstraint() {
        EmployeeVacationBalance balance1 = EmployeeVacationBalance.create(
                orgId, empId1, 2026, BigDecimal.valueOf(30), "Bolsa 2026", adminUserId, baseTime
        );
        balanceRepository.insert(balance1);

        EmployeeVacationBalance balance2 = EmployeeVacationBalance.create(
                orgId, empId1, 2026, BigDecimal.valueOf(15), "Bolsa duplicada 2026", adminUserId, baseTime
        );

        assertThatThrownBy(() -> balanceRepository.insert(balance2))
                .isInstanceOf(DuplicateVacationBalanceException.class)
                .hasMessageContaining("Ya existe una bolsa de vacaciones");

        // En cambio, para un año diferente (2027) sí debe permitirlo
        EmployeeVacationBalance balance2027 = EmployeeVacationBalance.create(
                orgId, empId1, 2027, BigDecimal.valueOf(30), "Bolsa 2027", adminUserId, baseTime
        );
        EmployeeVacationBalance inserted2027 = balanceRepository.insert(balance2027);
        assertThat(inserted2027.getPeriodYear()).isEqualTo(2027);
    }

    @Test
    @Order(3)
    @DisplayName("03. Restricciones: rechaza importes negativos y previene sobregiro (no overdraft)")
    void test03_nonNegativeAndOverdraftConstraints() {
        // 1. Inserción directa en BD con días asignados negativos debe fallar por CHECK
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO employee_vacation_balances (
                    id, organization_id, employee_id, period_year, total_days_allocated,
                    days_used, days_pending_approval, created_by_user_id, updated_by_user_id
                ) VALUES (NEWID(), ?, ?, 2026, -5.00, 0.00, 0.00, ?, ?);
                """, orgId, empId1, adminUserId, adminUserId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("chk_vacation_balances_allocated_non_negative");

        // 2. Inserción válida de bolsa con 10 días
        EmployeeVacationBalance balance = EmployeeVacationBalance.create(
                orgId, empId1, 2026, BigDecimal.valueOf(10), "Bolsa 10 días", adminUserId, baseTime
        );
        balanceRepository.insert(balance);

        // 3. Intento de actualizar en BD violando la barrera anti-sobregiro: used(8) + pending(5) = 13 > 10
        assertThatThrownBy(() -> jdbcTemplate.update("""
                UPDATE employee_vacation_balances
                SET days_used = 8.00, days_pending_approval = 5.00
                WHERE organization_id = ? AND id = ?;
                """, orgId, balance.getId()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("chk_vacation_balances_no_overdraft");

        // 4. Verificación en dominio: no se puede reservar más de lo disponible
        EmployeeVacationBalance domainBal = balanceRepository.findById(orgId, balance.getId()).orElseThrow();
        assertThat(domainBal.getAvailableDays()).isEqualByComparingTo("10.00");

        assertThatThrownBy(() -> domainBal.reserve(BigDecimal.valueOf(12), adminUserId, baseTime))
                .isInstanceOf(InsufficientVacationBalanceException.class)
                .hasMessageContaining("Saldo insuficiente para reservar");
    }

    @Test
    @Order(4)
    @DisplayName("04. Integridad Foránea Compuesta: el desglose rechaza cruces de colaborador (Solicitud Colab A con Bolsa Colab B)")
    void test04_crossEmployeeBreakdownRejection() {
        // Bolsa 2026 del Colaborador A
        EmployeeVacationBalance balanceA = EmployeeVacationBalance.create(
                orgId, empId1, 2026, BigDecimal.valueOf(30), "Bolsa Colab A", adminUserId, baseTime
        );
        balanceRepository.insert(balanceA);

        // Bolsa 2026 del Colaborador B
        EmployeeVacationBalance balanceB = EmployeeVacationBalance.create(
                orgId, empId2, 2026, BigDecimal.valueOf(30), "Bolsa Colab B", adminUserId, baseTime
        );
        balanceRepository.insert(balanceB);

        // Solicitud de ausencia del Colaborador A
        Instant start = Instant.parse("2026-12-01T08:00:00Z");
        Instant end = Instant.parse("2026-12-10T17:00:00Z");
        UUID requestA = createAbsenceRequest(empId1, start, end, "VACACIONES");

        // Intento de desglose vinculando Solicitud del Colab A con Bolsa del Colab B
        // Caso I: Si se coloca employee_id = Colab A, la FK a employee_vacation_balances falla (Colab A no posee la bolsa B)
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO absence_request_vacation_breakdowns (
                    organization_id, absence_request_id, employee_id, vacation_balance_id, period_year, days_requested
                ) VALUES (?, ?, ?, ?, 2026, 5.00);
                """, orgId, requestA, empId1, balanceB.getId()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("fk_breakdowns_vacation_balance_emp");

        // Caso II: Si se coloca employee_id = Colab B, la FK a absence_requests falla (Colab B no posee la solicitud A)
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO absence_request_vacation_breakdowns (
                    organization_id, absence_request_id, employee_id, vacation_balance_id, period_year, days_requested
                ) VALUES (?, ?, ?, ?, 2026, 5.00);
                """, orgId, requestA, empId2, balanceB.getId()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("fk_breakdowns_absence_request_emp");

        // Caso Legítimo: Solicitud Colab A con Bolsa Colab A vinculados con empId1
        VacationRequestBreakdown legitBreakdown = VacationRequestBreakdown.of(
                orgId, requestA, empId1, balanceA.getId(), 2026, BigDecimal.valueOf(5)
        );
        breakdownRepository.insert(legitBreakdown);

        List<VacationRequestBreakdown> list = breakdownRepository.findByAbsenceRequest(orgId, requestA);
        assertThat(list).hasSize(1);
        assertThat(list.get(0).getDaysRequested()).isEqualByComparingTo("5.00");
    }

    @Test
    @Order(5)
    @DisplayName("05. Integridad Foránea Compuesta: el ledger rechaza cruces de colaborador (Bolsa Colab A con Solicitud Colab B)")
    void test05_crossEmployeeTransactionRejection() {
        // Bolsa Colab A
        EmployeeVacationBalance balanceA = EmployeeVacationBalance.create(
                orgId, empId1, 2026, BigDecimal.valueOf(30), "Bolsa A", adminUserId, baseTime
        );
        balanceRepository.insert(balanceA);

        // Solicitud del Colaborador B
        Instant start = Instant.parse("2026-12-01T08:00:00Z");
        Instant end = Instant.parse("2026-12-10T17:00:00Z");
        UUID requestB = createAbsenceRequest(empId2, start, end, "VACACIONES");

        // Intento de asentar un movimiento en el ledger para Colab A referenciando la solicitud del Colab B
        // Debe fallar con violación de fk_vacation_tx_absence_request_emp
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO vacation_balance_transactions (
                    id, organization_id, employee_id, vacation_balance_id, period_year,
                    absence_request_id, transaction_type, amount, balance_after_allocated,
                    balance_after_used, balance_after_pending, balance_after_available,
                    notes, created_by_user_id, created_at
                ) VALUES (NEWID(), ?, ?, ?, 2026, ?, 'RESERVA_SOLICITUD', 5.00, 30.00, 0.00, 5.00, 25.00,
                          'Intento fraudulento', ?, SYSUTCDATETIME());
                """, orgId, empId1, balanceA.getId(), requestB, adminUserId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("fk_vacation_tx_absence_request_emp");
    }

    @Test
    @Order(6)
    @DisplayName("06. Lectura con bloqueo pesimista: exige estrictamente una transacción Spring activa")
    void test06_lockingRequiresActiveTransaction() {
        // Llamada directa sin transacción activa debe arrojar IllegalStateException
        assertThatThrownBy(() -> balanceRepository.findByEmployeeAndYearWithLock(orgId, empId1, 2026))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("requiere una transacción Spring activa");

        assertThatThrownBy(() -> balanceRepository.findByEmployeeAndYearsWithLock(orgId, empId1, List.of(2026, 2027)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("requiere una transacción Spring activa");
    }

    @Test
    @Order(7)
    @DisplayName("07. Lectura multi-período: bloquea y retorna las bolsas en orden ascendente estricto por año")
    void test07_lockOrderingAscendingYears() {
        balanceRepository.insert(EmployeeVacationBalance.create(orgId, empId1, 2028, BigDecimal.valueOf(30), null, adminUserId, baseTime));
        balanceRepository.insert(EmployeeVacationBalance.create(orgId, empId1, 2026, BigDecimal.valueOf(30), null, adminUserId, baseTime));
        balanceRepository.insert(EmployeeVacationBalance.create(orgId, empId1, 2027, BigDecimal.valueOf(30), null, adminUserId, baseTime));

        transactionTemplate.execute(status -> {
            // Se pasan los años en desorden: [2028, 2026, 2027]
            List<EmployeeVacationBalance> locked = balanceRepository.findByEmployeeAndYearsWithLock(
                    orgId, empId1, List.of(2028, 2026, 2027)
            );

            assertThat(locked).hasSize(3);
            assertThat(locked.get(0).getPeriodYear()).isEqualTo(2026);
            assertThat(locked.get(1).getPeriodYear()).isEqualTo(2027);
            assertThat(locked.get(2).getPeriodYear()).isEqualTo(2028);

            return null;
        });
    }

    @Test
    @Order(8)
    @DisplayName("08. Concurrencia real: bloqueo pesimista UPDLOCK/ROWLOCK serializa transacciones concurrentes")
    void test08_concurrentTransactionsLockingAndPessimisticBlocking() throws Exception {
        EmployeeVacationBalance initial = EmployeeVacationBalance.create(
                orgId, empId1, 2026, BigDecimal.valueOf(10), "Concurrencia", adminUserId, baseTime
        );
        balanceRepository.insert(initial);

        CountDownLatch t1LockAcquired = new CountDownLatch(1);
        CountDownLatch t2AttemptStarted = new CountDownLatch(1);
        CountDownLatch t1CanCommit = new CountDownLatch(1);
        CountDownLatch t2Finished = new CountDownLatch(1);

        AtomicBoolean t2ReadBeforeT1Commit = new AtomicBoolean(false);
        AtomicReference<BigDecimal> t2ReadAvailable = new AtomicReference<>();

        // Hilo 1: Abre transacción, toma bloqueo pesimista sobre el saldo 2026, y retiene el bloqueo
        Thread thread1 = new Thread(() -> {
            transactionTemplate.execute(status -> {
                EmployeeVacationBalance b = balanceRepository.findByEmployeeAndYearWithLock(orgId, empId1, 2026).orElseThrow();
                t1LockAcquired.countDown();

                // Esperar a que el Hilo 2 intente leer
                try {
                    t2AttemptStarted.await(5, TimeUnit.SECONDS);
                    // Mantener la transacción activa durante un breve lapso para comprobar el bloqueo
                    Thread.sleep(300);
                    t1CanCommit.await(5, TimeUnit.SECONDS);

                    // Hilo 1 reserva 4 días y actualiza antes de hacer commit
                    b.reserve(BigDecimal.valueOf(4), adminUserId, Instant.now());
                    balanceRepository.update(b, 0L);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
                return null;
            });
        });

        // Hilo 2: Intenta leer el mismo saldo con bloqueo pesimista
        Thread thread2 = new Thread(() -> {
            try {
                t1LockAcquired.await(5, TimeUnit.SECONDS);
                t2AttemptStarted.countDown();

                transactionTemplate.execute(status -> {
                    // Si el bloqueo de Hilo 1 está activo, esta llamada esperará a que Hilo 1 haga commit
                    EmployeeVacationBalance b2 = balanceRepository.findByEmployeeAndYearWithLock(orgId, empId1, 2026).orElseThrow();
                    t2ReadAvailable.set(b2.getAvailableDays());
                    return null;
                });
            } catch (Exception e) {
                throw new RuntimeException(e);
            } finally {
                t2Finished.countDown();
            }
        });

        thread1.start();
        thread2.start();

        // Esperar a que Hilo 1 tenga el bloqueo y Hilo 2 empiece a competir
        t1LockAcquired.await(5, TimeUnit.SECONDS);
        t2AttemptStarted.await(5, TimeUnit.SECONDS);

        // Hilo 2 no debería haber terminado aún porque Hilo 1 no ha hecho commit
        boolean finishedPrematurely = t2Finished.await(150, TimeUnit.MILLISECONDS);
        assertThat(finishedPrematurely).as("Hilo 2 debe estar bloqueado esperando que Hilo 1 libere el lock").isFalse();

        // Permitir que Hilo 1 actualice y termine
        t1CanCommit.countDown();

        thread1.join(5000);
        thread2.join(5000);

        // Hilo 2 leyó el saldo post-commit de Hilo 1: 10 - 4 = 6 días disponibles
        assertThat(t2ReadAvailable.get()).isEqualByComparingTo("6.00");
    }

    @Test
    @Order(9)
    @DisplayName("09. Libro mayor inmutable: historial append-only conserva exactamente los saldos resultantes")
    void test09_transactionLedgerAppendOnlyAndConservesResultingBalances() {
        EmployeeVacationBalance balance = EmployeeVacationBalance.create(
                orgId, empId1, 2026, BigDecimal.valueOf(30), "Inicial", adminUserId, baseTime
        );
        EmployeeVacationBalance inserted = balanceRepository.insert(balance);

        // Movimiento 1: Asignación Inicial (+30 días)
        VacationBalanceTransaction tx1 = VacationBalanceTransaction.create(
                orgId, empId1, inserted.getId(), 2026, null,
                VacationTransactionType.ASIGNACION_INICIAL,
                BigDecimal.valueOf(30), inserted, "Asignación anual de convenio", adminUserId, baseTime
        );
        transactionRepository.insert(tx1);

        // Movimiento 2: Reserva por Solicitud (-5 días disponibles)
        UUID reqId = createAbsenceRequest(empId1, Instant.parse("2026-07-01T08:00:00Z"), Instant.parse("2026-07-05T17:00:00Z"), "VACACIONES");
        inserted.reserve(BigDecimal.valueOf(5), adminUserId, baseTime.plusSeconds(3600));
        balanceRepository.update(inserted, 0L);

        VacationBalanceTransaction tx2 = VacationBalanceTransaction.create(
                orgId, empId1, inserted.getId(), 2026, reqId,
                VacationTransactionType.RESERVA_SOLICITUD,
                BigDecimal.valueOf(5), inserted, "Reserva solicitud julio", adminUserId, baseTime.plusSeconds(3600)
        );
        transactionRepository.insert(tx2);

        // Movimiento 3: Aprobación / Consumo (-5 pendientes, +5 usados)
        inserted.consumeReservation(BigDecimal.valueOf(5), adminUserId, baseTime.plusSeconds(7200));
        balanceRepository.update(inserted, 1L);

        VacationBalanceTransaction tx3 = VacationBalanceTransaction.create(
                orgId, empId1, inserted.getId(), 2026, reqId,
                VacationTransactionType.CONSUMO_APROBACION,
                BigDecimal.valueOf(5), inserted, "Aprobación solicitud julio", adminUserId, baseTime.plusSeconds(7200)
        );
        transactionRepository.insert(tx3);

        // Consultar historial completo
        List<VacationBalanceTransaction> history = transactionRepository.findByBalance(orgId, inserted.getId());
        assertThat(history).hasSize(3);

        // Orden cronológico descendente
        VacationBalanceTransaction latest = history.get(0);
        assertThat(latest.getTransactionType()).isEqualTo(VacationTransactionType.CONSUMO_APROBACION);
        assertThat(latest.getBalanceAfterAllocated()).isEqualByComparingTo("30.00");
        assertThat(latest.getBalanceAfterUsed()).isEqualByComparingTo("5.00");
        assertThat(latest.getBalanceAfterPending()).isEqualByComparingTo("0.00");
        assertThat(latest.getBalanceAfterAvailable()).isEqualByComparingTo("25.00");

        VacationBalanceTransaction middle = history.get(1);
        assertThat(middle.getTransactionType()).isEqualTo(VacationTransactionType.RESERVA_SOLICITUD);
        assertThat(middle.getBalanceAfterPending()).isEqualByComparingTo("5.00");
        assertThat(middle.getBalanceAfterAvailable()).isEqualByComparingTo("25.00");

        VacationBalanceTransaction first = history.get(2);
        assertThat(first.getTransactionType()).isEqualTo(VacationTransactionType.ASIGNACION_INICIAL);
        assertThat(first.getBalanceAfterAllocated()).isEqualByComparingTo("30.00");
        assertThat(first.getBalanceAfterAvailable()).isEqualByComparingTo("30.00");
    }

    @Test
    @Order(10)
    @DisplayName("10. Concurrencia optimista: rechaza actualización con lock_version desactualizado")
    void test10_optimisticLockVersionCheck() {
        EmployeeVacationBalance balance = EmployeeVacationBalance.create(
                orgId, empId1, 2026, BigDecimal.valueOf(20), "Optimistic Lock Test", adminUserId, baseTime
        );
        EmployeeVacationBalance inserted = balanceRepository.insert(balance);

        // Versión actual es 0. Se actualiza exitosamente esperando 0 -> pasa a versión 1
        inserted.allocateAdditionalDays(BigDecimal.valueOf(5), adminUserId, baseTime.plusSeconds(10));
        EmployeeVacationBalance updated = balanceRepository.update(inserted, 0L);
        assertThat(updated.getLockVersion()).isEqualTo(1L);

        // Intentar actualizar nuevamente enviando la versión desfasada 0L
        assertThatThrownBy(() -> balanceRepository.update(updated, 0L))
                .isInstanceOf(VacationBalanceOptimisticLockException.class)
                .hasMessageContaining("Conflicto de concurrencia optimista");
    }
}
