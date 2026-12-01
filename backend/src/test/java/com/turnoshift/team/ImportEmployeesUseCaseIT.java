package com.turnoshift.team;

import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.team.application.ChangePositionStatusUseCase;
import com.turnoshift.team.application.CreateEmployeeUseCase;
import com.turnoshift.team.application.ImportEmployeesCommand;
import com.turnoshift.team.application.ImportEmployeesUseCase;
import com.turnoshift.team.domain.Employee;
import com.turnoshift.team.domain.EmployeeLicenseLimitExceededException;
import com.turnoshift.team.domain.EmployeeRepository;
import com.turnoshift.team.domain.ImportBatchResult;
import com.turnoshift.team.domain.ImportValidationException;
import com.turnoshift.team.domain.Position;
import com.turnoshift.team.domain.PositionRepository;
import com.turnoshift.team.infrastructure.EmployeeDataAccessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mssqlserver.MSSQLServerContainer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Testcontainers
@DisplayName("IT: Importación atómica de colaboradores con SQL Server real")
class ImportEmployeesUseCaseIT {

    @Container
    static final MSSQLServerContainer SQL_SERVER =
            new MSSQLServerContainer("mcr.microsoft.com/mssql/server:2022-CU16-ubuntu-22.04")
                    .acceptLicense();

    @DynamicPropertySource
    static void configurarDataSource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", SQL_SERVER::getJdbcUrl);
        registry.add("spring.datasource.username", SQL_SERVER::getUsername);
        registry.add("spring.datasource.password", SQL_SERVER::getPassword);
        registry.add("spring.datasource.driver-class-name",
                () -> "com.microsoft.sqlserver.jdbc.SQLServerDriver");
    }

    @Autowired
    private ImportEmployeesUseCase importEmployeesUseCase;

    @Autowired
    private ChangePositionStatusUseCase changePositionStatusUseCase;

    @Autowired
    private CreateEmployeeUseCase createEmployeeUseCase;

    @Autowired
    private PositionRepository positionRepository;

    @Autowired
    private EmployeeRepository employeeRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbc;

    // =========================================================================
    // Helpers de inicialización de datos de prueba
    // =========================================================================

    private UUID insertarOrganizacion(String code, int maxEmployees) {
        UUID orgId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id,
                    max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org Test', 'ACTIVA', 'America/Bogota', ?, 1)
                """, orgId, code, maxEmployees);
        return orgId;
    }

    private UUID insertarSede(UUID orgId, String code, boolean isActive) {
        UUID siteId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Sede Test', ?)
                """, siteId, orgId, code, isActive ? 1 : 0);
        return siteId;
    }

    private UUID insertarPuesto(UUID orgId, String code, boolean isActive) {
        UUID posId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Puesto Test', ?)
                """, posId, orgId, code, isActive ? 1 : 0);
        return posId;
    }

    // =========================================================================
    // 1. Inserción válida y conteo correcto
    // =========================================================================

    @Test
    @DisplayName("Inserción válida persiste colaboradores con conteo correcto y relaciones resueltas")
    void insertarLoteValidoYConteoCorrecto() {
        UUID orgId = insertarOrganizacion("ORG-IMP-01", 10);
        insertarSede(orgId, "SITE-01", true);
        insertarPuesto(orgId, "POS-MED", true);

        List<ImportEmployeesCommand.ImportEmployeeItem> items = List.of(
                new ImportEmployeesCommand.ImportEmployeeItem(2, "EMP-001", "Carlos Mendoza", "POS-MED"),
                new ImportEmployeesCommand.ImportEmployeeItem(3, "EMP-002", "Ana Gomez", "POS-MED")
        );
        ImportEmployeesCommand command = new ImportEmployeesCommand(orgId, items);

        ImportBatchResult result = importEmployeesUseCase.execute(command);

        assertThat(result.importedCount()).isEqualTo(2);

        Integer totalEnBd = jdbc.queryForObject(
                "SELECT COUNT(*) FROM employees WHERE organization_id = ?",
                Integer.class,
                orgId
        );
        assertThat(totalEnBd).isEqualTo(2);
    }

    // =========================================================================
    // 2. Lote de 500 elementos con capacidad suficiente
    // =========================================================================

    @Test
    @DisplayName("Lote de 500 elementos se persiste atómicamente cuando hay capacidad suficiente")
    void insertarLoteDe500ElementosConCapacidadSuficiente() {
        UUID orgId = insertarOrganizacion("ORG-IMP-500", 600);
        insertarSede(orgId, "SITE-500", true);
        insertarPuesto(orgId, "POS-GEN", true);

        List<ImportEmployeesCommand.ImportEmployeeItem> items = new ArrayList<>(500);
        for (int i = 1; i <= 500; i++) {
            items.add(new ImportEmployeesCommand.ImportEmployeeItem(
                    i + 1,
                    String.format("EMP-%04d", i),
                    "Colaborador " + i,
                    "POS-GEN"
            ));
        }
        ImportEmployeesCommand command = new ImportEmployeesCommand(orgId, items);

        ImportBatchResult result = importEmployeesUseCase.execute(command);

        assertThat(result.importedCount()).isEqualTo(500);

        Integer totalEnBd = jdbc.queryForObject(
                "SELECT COUNT(*) FROM employees WHERE organization_id = ?",
                Integer.class,
                orgId
        );
        assertThat(totalEnBd).isEqualTo(500);
    }

    // =========================================================================
    // 3. Dos organizaciones con códigos iguales sin mezclar información
    // =========================================================================

    @Test
    @DisplayName("Dos organizaciones pueden importar los mismos códigos de colaborador y puesto sin interferencia")
    void aislamientoMultiTenantDosOrganizacionesConMismosCodigos() {
        UUID orgA = insertarOrganizacion("ORG-TENANT-A", 10);
        insertarSede(orgA, "SITE-A", true);
        insertarPuesto(orgA, "COMUN-01", true);

        UUID orgB = insertarOrganizacion("ORG-TENANT-B", 10);
        insertarSede(orgB, "SITE-B", true);
        insertarPuesto(orgB, "COMUN-01", true);

        List<ImportEmployeesCommand.ImportEmployeeItem> itemsA = List.of(
                new ImportEmployeesCommand.ImportEmployeeItem(2, "EMP-COMUN", "Empleado Tenant A", "COMUN-01")
        );
        List<ImportEmployeesCommand.ImportEmployeeItem> itemsB = List.of(
                new ImportEmployeesCommand.ImportEmployeeItem(2, "EMP-COMUN", "Empleado Tenant B", "COMUN-01")
        );

        ImportBatchResult resultA = importEmployeesUseCase.execute(new ImportEmployeesCommand(orgA, itemsA));
        ImportBatchResult resultB = importEmployeesUseCase.execute(new ImportEmployeesCommand(orgB, itemsB));

        assertThat(resultA.importedCount()).isEqualTo(1);
        assertThat(resultB.importedCount()).isEqualTo(1);

        String nameA = jdbc.queryForObject(
                "SELECT display_name FROM employees WHERE organization_id = ? AND code = 'EMP-COMUN'",
                String.class, orgA);
        String nameB = jdbc.queryForObject(
                "SELECT display_name FROM employees WHERE organization_id = ? AND code = 'EMP-COMUN'",
                String.class, orgB);

        assertThat(nameA).isEqualTo("Empleado Tenant A");
        assertThat(nameB).isEqualTo("Empleado Tenant B");
    }

    // =========================================================================
    // 4. Rechazo de puesto perteneciente a otra empresa
    // =========================================================================

    @Test
    @DisplayName("Puesto perteneciente a otra organización es rechazado como no encontrado")
    void rechazoPuestoPertenecienteExclusivamenteAOtraEmpresa() {
        UUID orgA = insertarOrganizacion("ORG-EXCL-A", 10);
        insertarSede(orgA, "SITE-A", true);
        insertarPuesto(orgA, "POS-EXCL-A", true);

        UUID orgB = insertarOrganizacion("ORG-EXCL-B", 10);
        insertarSede(orgB, "SITE-B", true);

        List<ImportEmployeesCommand.ImportEmployeeItem> items = List.of(
                new ImportEmployeesCommand.ImportEmployeeItem(2, "EMP-001", "Carlos Mendoza", "POS-EXCL-A")
        );
        ImportEmployeesCommand command = new ImportEmployeesCommand(orgB, items);

        assertThatThrownBy(() -> importEmployeesUseCase.execute(command))
                .isInstanceOf(ImportValidationException.class)
                .satisfies(ex -> {
                    ImportValidationException ive = (ImportValidationException) ex;
                    assertThat(ive.errors()).anyMatch(e ->
                            e.row() == 2 &&
                                    "codigo_puesto".equals(e.column()) &&
                                    "POSITION_NOT_FOUND".equals(e.code())
                    );
                });

        Integer countB = jdbc.queryForObject(
                "SELECT COUNT(*) FROM employees WHERE organization_id = ?",
                Integer.class, orgB);
        assertThat(countB).isEqualTo(0);
    }

    // =========================================================================
    // 5. Fallo después de al menos una inserción REAL y rollback completo
    // =========================================================================

    @Test
    @DisplayName("Fallo tras una inserción real revierte el 100% de los colaboradores persistidos")
    void falloDespuesDeInsercionRealYRollbackCompleto() {
        UUID orgId = insertarOrganizacion("ORG-ROLLBACK", 10);
        insertarSede(orgId, "SITE-RB", true);
        insertarPuesto(orgId, "POS-RB", true);

        // Añadir una restricción de comprobación en SQL Server para provocar fallo deliberado en el segundo elemento
        jdbc.execute("ALTER TABLE employees ADD CONSTRAINT chk_test_deliberate_fail CHECK (code <> 'FAIL-ON-THIS-CODE')");

        try {
            List<ImportEmployeesCommand.ImportEmployeeItem> items = List.of(
                    new ImportEmployeesCommand.ImportEmployeeItem(2, "EMP-VALID-1", "Primer Colaborador", "POS-RB"),
                    new ImportEmployeesCommand.ImportEmployeeItem(3, "FAIL-ON-THIS-CODE", "Segundo Colaborador", "POS-RB")
            );
            ImportEmployeesCommand command = new ImportEmployeesCommand(orgId, items);

            assertThatThrownBy(() -> importEmployeesUseCase.execute(command))
                    .isInstanceOf(EmployeeDataAccessException.class)
                    .hasCauseInstanceOf(DataAccessException.class);

        } finally {
            jdbc.execute("ALTER TABLE employees DROP CONSTRAINT chk_test_deliberate_fail");
        }

        // Comprobar desde una consulta posterior que 0 filas quedaron persistidas
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM employees WHERE organization_id = ?",
                Integer.class, orgId);
        assertThat(count).isEqualTo(0);
    }

    // =========================================================================
    // 6. Dos importaciones concurrentes compitiendo por el cupo
    // =========================================================================

    @Test
    @DisplayName("Dos importaciones concurrentes compitiendo por cupo limitado nunca exceden la capacidad")
    void dosImportacionesConcurrentesCompitiendoPorCupo() throws Exception {
        // Capacidad: 15 colaboradores
        UUID orgId = insertarOrganizacion("ORG-CONC-CAP", 15);
        insertarSede(orgId, "SITE-CONC", true);
        insertarPuesto(orgId, "POS-CONC", true);

        // Cada lote pide 10 colaboradores (total 20 > 15)
        List<ImportEmployeesCommand.ImportEmployeeItem> itemsA = new ArrayList<>();
        List<ImportEmployeesCommand.ImportEmployeeItem> itemsB = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            itemsA.add(new ImportEmployeesCommand.ImportEmployeeItem(i + 1, "EMPA-" + i, "Colaborador A" + i, "POS-CONC"));
            itemsB.add(new ImportEmployeesCommand.ImportEmployeeItem(i + 1, "EMPB-" + i, "Colaborador B" + i, "POS-CONC"));
        }

        CountDownLatch startSignal = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Future<ImportBatchResult> futureA = executor.submit(() -> {
                startSignal.await();
                return importEmployeesUseCase.execute(new ImportEmployeesCommand(orgId, itemsA));
            });

            Future<ImportBatchResult> futureB = executor.submit(() -> {
                startSignal.await();
                return importEmployeesUseCase.execute(new ImportEmployeesCommand(orgId, itemsB));
            });

            startSignal.countDown(); // Disparar concurrentemente

            AtomicInteger successes = new AtomicInteger(0);
            AtomicInteger capacityErrors = new AtomicInteger(0);

            try {
                futureA.get(10, TimeUnit.SECONDS);
                successes.incrementAndGet();
            } catch (ExecutionException e) {
                if (e.getCause() instanceof EmployeeLicenseLimitExceededException) {
                    capacityErrors.incrementAndGet();
                } else {
                    throw new AssertionError("Fallo inesperado en futureA", e);
                }
            }

            try {
                futureB.get(10, TimeUnit.SECONDS);
                successes.incrementAndGet();
            } catch (ExecutionException e) {
                if (e.getCause() instanceof EmployeeLicenseLimitExceededException) {
                    capacityErrors.incrementAndGet();
                } else {
                    throw new AssertionError("Fallo inesperado en futureB", e);
                }
            }

            assertThat(successes.get()).isEqualTo(1);
            assertThat(capacityErrors.get()).isEqualTo(1);

            Integer totalEnBd = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM employees WHERE organization_id = ?",
                    Integer.class, orgId);
            assertThat(totalEnBd).isEqualTo(10); // Exactamente 10, nunca supera el límite de 15

        } finally {
            executor.shutdown();
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        }
    }

    // =========================================================================
    // 7. Desactivación de puesto antes de resolverlo (Escenario A)
    // =========================================================================

    @Test
    @DisplayName("Desactivación confirmada de puesto antes de resolverlo provoca POSITION_INACTIVE y cero inserciones")
    void desactivacionConfirmadaAntesDeResolverPuestoProvocaPositionInactiveYCeroInserciones() {
        UUID orgId = insertarOrganizacion("ORG-DEACT-PREV", 10);
        insertarSede(orgId, "SITE-DP", true);
        UUID posId = insertarPuesto(orgId, "POS-TO-DEACT", true);

        // 1. Confirmar la desactivación previa del puesto
        Position deactivated = changePositionStatusUseCase.execute(orgId, posId, false, 0L);
        assertThat(deactivated.isActive()).isFalse();

        // 2. Ejecutar la importación que referencia dicho puesto
        List<ImportEmployeesCommand.ImportEmployeeItem> items = List.of(
                new ImportEmployeesCommand.ImportEmployeeItem(2, "EMP-INACT-01", "Colaborador Puesto Inactivo", "POS-TO-DEACT")
        );
        ImportEmployeesCommand command = new ImportEmployeesCommand(orgId, items);

        assertThatThrownBy(() -> importEmployeesUseCase.execute(command))
                .isInstanceOf(ImportValidationException.class)
                .satisfies(ex -> {
                    ImportValidationException ive = (ImportValidationException) ex;
                    assertThat(ive.errors()).anyMatch(e ->
                            e.row() == 2 &&
                                    "codigo_puesto".equals(e.column()) &&
                                    "POSITION_INACTIVE".equals(e.code())
                    );
                });

        // 3. Verificar estado de la base de datos: 0 colaboradores insertados y puesto inactivo
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM employees WHERE organization_id = ?",
                Integer.class, orgId);
        assertThat(count).isEqualTo(0);

        Boolean posActiveInDb = jdbc.queryForObject(
                "SELECT is_active FROM positions WHERE id = ?",
                Boolean.class, posId);
        assertThat(posActiveInDb).isFalse();
    }

    // =========================================================================
    // 8. Importación retiene bloqueo de puesto impidiendo mutación concurrente (Escenario B)
    // =========================================================================

    @Test
    @DisplayName("Importación que retiene bloqueo de puesto impide que actualización concurrente lo modifique hasta finalizar transacción")
    void importacionRetieneBloqueoDePuestoEImpideModificacionConcurrenteHastaFinalizarTransaccion() throws Exception {
        UUID orgId = insertarOrganizacion("ORG-LOCK-POS", 20);
        insertarSede(orgId, "SITE-LOCK", true);
        UUID posId = insertarPuesto(orgId, "POS-LOCKED", true);

        List<ImportEmployeesCommand.ImportEmployeeItem> items = List.of(
                new ImportEmployeesCommand.ImportEmployeeItem(2, "EMP-LCK-01", "Colaborador Bloqueo 1", "POS-LOCKED"),
                new ImportEmployeesCommand.ImportEmployeeItem(3, "EMP-LCK-02", "Colaborador Bloqueo 2", "POS-LOCKED")
        );
        ImportEmployeesCommand command = new ImportEmployeesCommand(orgId, items);

        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        CountDownLatch importHoldingLockLatch = new CountDownLatch(1);
        CountDownLatch allowImportToCommitLatch = new CountDownLatch(1);
        CountDownLatch deactSpidReadyLatch = new CountDownLatch(1);

        AtomicInteger importSpidRef = new AtomicInteger();
        AtomicInteger deactSpidRef = new AtomicInteger();

        try {
            // Hilo 1: Importación dentro de transacción explícita abierta por TransactionTemplate
            Future<ImportBatchResult> futureImport = executor.submit(() ->
                    txTemplate.execute(status -> {
                        // Capturar @@SPID en la misma conexión vinculada a esta transacción
                        int spid = jdbc.queryForObject("SELECT @@SPID", Integer.class);
                        importSpidRef.set(spid);

                        ImportBatchResult result = importEmployeesUseCase.execute(command);
                        // 1. Notificar al hilo 2 que el puesto está bloqueado con UPDLOCK, HOLDLOCK y los empleados insertados
                        importHoldingLockLatch.countDown();
                        try {
                            // Mantener la transacción abierta hasta verificar en SQL Server la espera del Hilo 2
                            if (!allowImportToCommitLatch.await(10, TimeUnit.SECONDS)) {
                                throw new IllegalStateException("Timeout esperando señal para commit de importación");
                            }
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new RuntimeException(e);
                        }
                        return result;
                    })
            );

            // Hilo 2: Intenta desactivar el puesto dentro de su propia transacción real mientras el Hilo 1 retiene el bloqueo
            Future<Position> futureDeactivate = executor.submit(() -> {
                // Esperar a que el Hilo 1 ya haya adquirido UPDLOCK, HOLDLOCK sobre el puesto
                if (!importHoldingLockLatch.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Timeout esperando que importación adquiera bloqueo");
                }
                return txTemplate.execute(status -> {
                    // Capturar @@SPID en la misma conexión vinculada a la transacción de desactivación
                    int spid = jdbc.queryForObject("SELECT @@SPID", Integer.class);
                    deactSpidRef.set(spid);
                    deactSpidReadyLatch.countDown();

                    // Esta invocación alcanza SQL Server en esta misma conexión/transacción
                    // y se suspenderá en UPDATE positions hasta que el Hilo 1 haga commit
                    return changePositionStatusUseCase.execute(orgId, posId, false, 0L);
                });
            });

            // Esperar que el Hilo 2 haya iniciado su transacción y capturado su @@SPID
            if (!deactSpidReadyLatch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timeout esperando captura de SPID de desactivación");
            }

            int importSpid = importSpidRef.get();
            int deactSpid = deactSpidRef.get();

            assertThat(importSpid).as("SPID de importación debe ser positivo").isGreaterThan(0);
            assertThat(deactSpid).as("SPID de desactivación debe ser positivo").isGreaterThan(0);
            assertThat(deactSpid).as("Las dos operaciones deben ejecutarse en conexiones/sesiones distintas")
                    .isNotEqualTo(importSpid);

            // 2. Comprobar mediante sys.dm_exec_requests que:
            //    - la sesión de desactivación (deactSpid) es la que espera;
            //    - su blocking_session_id corresponde a la sesión de importación (importSpid);
            //    - la espera es de tipo bloqueo (wait_type LIKE 'LCK_%').
            boolean lockRelationObserved = false;
            String observedWaitType = null;
            long deadline = System.currentTimeMillis() + 5000;
            while (System.currentTimeMillis() < deadline) {
                List<Map<String, Object>> rows = jdbc.queryForList(
                        """
                        SELECT wait_type, blocking_session_id, status
                        FROM sys.dm_exec_requests
                        WHERE session_id = ?
                        """,
                        deactSpid
                );
                if (rows.isEmpty()) {
                    rows = jdbc.queryForList(
                            """
                            SELECT wait_type, blocking_session_id, 'suspended' AS status
                            FROM sys.dm_os_waiting_tasks
                            WHERE session_id = ?
                            """,
                            deactSpid
                    );
                }
                if (!rows.isEmpty()) {
                    Map<String, Object> req = rows.get(0);
                    Number blockingSpid = (Number) req.get("blocking_session_id");
                    String waitType = (String) req.get("wait_type");

                    if (blockingSpid != null && blockingSpid.intValue() == importSpid
                            && waitType != null && waitType.startsWith("LCK_")) {
                        lockRelationObserved = true;
                        observedWaitType = waitType;
                        break;
                    }
                }
                LockSupport.parkNanos(10_000_000L); // pausa acotada de 10ms entre inspecciones del DMV
            }

            assertThat(lockRelationObserved)
                    .as("sys.dm_exec_requests debe registrar que la sesión de desactivación (" + deactSpid
                            + ") está bloqueada por la sesión de importación (" + importSpid + ")")
                    .isTrue();

            assertThat(observedWaitType)
                    .as("El tipo de espera en SQL Server debe ser de bloqueo (LCK_*)")
                    .startsWith("LCK_");

            assertThat(futureDeactivate.isDone())
                    .as("La tarea de desactivación no debe haber terminado mientras la importación mantiene abierta su transacción")
                    .isFalse();

            // 3. Tras comprobar la relación exacta de bloqueo en SQL Server, permitimos al Hilo 1 confirmar su transacción
            allowImportToCommitLatch.countDown();

            // 4. Ambos Futures deben completarse exitosamente y en tiempos acotados
            ImportBatchResult importResult = futureImport.get(10, TimeUnit.SECONDS);
            Position deactResult = futureDeactivate.get(10, TimeUnit.SECONDS);

            assertThat(importResult.importedCount()).isEqualTo(2);
            assertThat(deactResult.isActive()).isFalse();
            assertThat(deactResult.lockVersion()).isEqualTo(1L);

            // Verificación del estado final de la base de datos
            Integer employeesCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM employees WHERE organization_id = ?",
                    Integer.class, orgId);
            assertThat(employeesCount).isEqualTo(2);

            Boolean finalPosActive = jdbc.queryForObject(
                    "SELECT is_active FROM positions WHERE id = ?",
                    Boolean.class, posId);
            assertThat(finalPosActive).isFalse();

        } finally {
            executor.shutdown();
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        }
    }

    // =========================================================================
    // 9. Competencia concurrente por cupo entre importación y alta individual
    // =========================================================================

    @Test
    @DisplayName("Competencia concurrente por cupo entre importación y alta individual bajo transacciones reales")
    void competenciaConcurrentePorCupoEntreImportacionYAltaIndividual() throws Exception {
        // Capacidad máxima de 10 colaboradores
        UUID orgId = insertarOrganizacion("ORG-CONC-ALTA", 10);
        UUID siteId = insertarSede(orgId, "SITE-ALTA", true);
        UUID posId = insertarPuesto(orgId, "POS-ALTA", true);

        // Pre-insertar 9 colaboradores activos: queda exactamente 1 cupo disponible
        for (int i = 1; i <= 9; i++) {
            jdbc.update("""
                    INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id,
                        is_active, lock_version, created_at, updated_at)
                    VALUES (?, ?, ?, 'Existente', ?, ?, 1, 0, SYSUTCDATETIME(), SYSUTCDATETIME())
                    """, UUID.randomUUID(), orgId, "EMP-PRE-" + i, posId, siteId);
        }

        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch startSignal = new CountDownLatch(1);

        // Operación 1: Importación de 1 colaborador (requiere 1 cupo)
        List<ImportEmployeesCommand.ImportEmployeeItem> items = List.of(
                new ImportEmployeesCommand.ImportEmployeeItem(2, "EMP-IMP-LAST", "Importado Ultimo", "POS-ALTA")
        );
        Future<ImportBatchResult> futureImport = executor.submit(() -> {
            startSignal.await();
            return importEmployeesUseCase.execute(new ImportEmployeesCommand(orgId, items));
        });

        // Operación 2: Alta individual mediante CreateEmployeeUseCase bajo transacción real (requiere 1 cupo)
        Future<Employee> futureCreate = executor.submit(() -> {
            startSignal.await();
            return txTemplate.execute(status ->
                    createEmployeeUseCase.execute(orgId, "EMP-CRT-LAST", "Creado Ultimo", posId)
            );
        });

        try {
            startSignal.countDown(); // Disparo coordinado

            AtomicInteger successes = new AtomicInteger(0);
            AtomicInteger licenseExceeded = new AtomicInteger(0);

            try {
                futureImport.get(10, TimeUnit.SECONDS);
                successes.incrementAndGet();
            } catch (ExecutionException e) {
                if (e.getCause() instanceof EmployeeLicenseLimitExceededException) {
                    licenseExceeded.incrementAndGet();
                } else {
                    throw new AssertionError("Fallo inesperado en importación concurrente", e);
                }
            }

            try {
                futureCreate.get(10, TimeUnit.SECONDS);
                successes.incrementAndGet();
            } catch (ExecutionException e) {
                if (e.getCause() instanceof EmployeeLicenseLimitExceededException) {
                    licenseExceeded.incrementAndGet();
                } else {
                    throw new AssertionError("Fallo inesperado en alta individual concurrente", e);
                }
            }

            // Exactamente 1 operación tuvo éxito y la otra fue rechazada por límite de licencia
            assertThat(successes.get()).isEqualTo(1);
            assertThat(licenseExceeded.get()).isEqualTo(1);

            // Verificación estricta del total en base de datos: exactamente 10, jamás sobrecupo
            Integer totalFinal = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM employees WHERE organization_id = ? AND is_active = 1",
                    Integer.class, orgId);
            assertThat(totalFinal).isEqualTo(10);

        } finally {
            executor.shutdown();
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        }
    }

    // =========================================================================
    // 10. acquireOrganizationLicenseLock liberado tras COMMIT y ROLLBACK
    // =========================================================================

    @Test
    @DisplayName("acquireOrganizationLicenseLock se libera tras COMMIT permitiendo que otra transacción lo adquiera")
    void adquisicionDeLicenciaTrasCommitPermiteAdquisicionPorOtroPropietario() {
        UUID orgId = insertarOrganizacion("ORG-LCK-CMT", 10);
        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);

        // Transacción 1: adquiere el bloqueo y hace commit
        txTemplate.execute(status -> {
            employeeRepository.acquireOrganizationLicenseLock(orgId);
            return true;
        });

        // Transacción 2: otro propietario/transacción debe poder adquirir el mismo recurso inmediatamente
        Boolean adquirido = txTemplate.execute(status -> {
            employeeRepository.acquireOrganizationLicenseLock(orgId);
            return true;
        });

        assertThat(adquirido).isTrue();
    }

    @Test
    @DisplayName("acquireOrganizationLicenseLock se libera tras ROLLBACK permitiendo que otra transacción lo adquiera")
    void adquisicionDeLicenciaTrasRollbackPermiteAdquisicionPorOtroPropietario() {
        UUID orgId = insertarOrganizacion("ORG-LCK-RBK", 10);
        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);

        // Transacción 1: adquiere el bloqueo y provoca un rollback deliberado
        assertThatThrownBy(() ->
                txTemplate.execute(status -> {
                    employeeRepository.acquireOrganizationLicenseLock(orgId);
                    throw new RuntimeException("Rollback provocado deliberadamente");
                })
        ).isInstanceOf(RuntimeException.class).hasMessageContaining("Rollback provocado deliberadamente");

        // Transacción 2: tras el rollback, el candado fue liberado y otra transacción lo adquiere con éxito
        Boolean adquirido = txTemplate.execute(status -> {
            employeeRepository.acquireOrganizationLicenseLock(orgId);
            return true;
        });

        assertThat(adquirido).isTrue();
    }
}
