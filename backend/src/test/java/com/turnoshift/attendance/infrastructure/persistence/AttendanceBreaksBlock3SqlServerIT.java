package com.turnoshift.attendance.infrastructure.persistence;

import com.turnoshift.attendance.application.ApplyAttendanceCorrectionUseCase;
import com.turnoshift.attendance.application.ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand;
import com.turnoshift.attendance.application.GetAttendanceHoursReportUseCase;
import com.turnoshift.attendance.domain.AttendanceCorrectionTargetField;
import com.turnoshift.attendance.domain.AttendanceHoursEmployeeSummary;
import com.turnoshift.attendance.domain.AttendanceHoursRecordDetail;
import com.turnoshift.attendance.domain.AttendanceHoursReport;
import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordBreak;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.exceptions.AttendanceBreakConflictException;
import com.turnoshift.attendance.infrastructure.excel.AttendanceExcelExporter;
import com.turnoshift.notification.infrastructure.persistence.JdbcInternalNotificationRepository;
import com.turnoshift.organization.infrastructure.JdbcOrganizationConfigurationRepository;
import com.turnoshift.schedule.application.AddDraftAssignmentUseCase;
import com.turnoshift.schedule.application.CreateScheduleDraftUseCase;
import com.turnoshift.schedule.application.PublishScheduleCommand;
import com.turnoshift.schedule.application.PublishScheduleDraftUseCase;
import com.turnoshift.schedule.application.ScheduleDraftView;
import com.turnoshift.schedule.application.ValidateScheduleDraftUseCase;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.PlannedBreak;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.SchedulePublication;
import com.turnoshift.schedule.domain.validation.ScheduleValidationResult;
import com.turnoshift.schedule.domain.validation.ValidationWarning;
import com.turnoshift.schedule.infrastructure.persistence.JdbcPlanningContextSnapshotAdapter;
import com.turnoshift.schedule.infrastructure.persistence.JdbcPlanningOperationalLockAdapter;
import com.turnoshift.schedule.infrastructure.persistence.JdbcScheduleDraftRepository;
import com.turnoshift.schedule.infrastructure.persistence.JdbcSchedulePublicationRepository;
import com.turnoshift.schedule.infrastructure.persistence.JdbcScheduleRepository;
import com.turnoshift.schedule.infrastructure.persistence.breaktype.JdbcOrganizationBreakTypeRepository;
import com.turnoshift.schedule.infrastructure.web.dto.PlannedBreakDto;
import com.turnoshift.team.infrastructure.JdbcEmployeeRepository;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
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
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Prueba de integración contra Microsoft SQL Server Real en base de datos aislada (turnoshift_test_b3).
 *
 * <p>Verifica:
 * <ol>
 *   <li>Migraciones V1 a V39 aplicadas limpiamente mediante Flyway (incluyendo V37, V38 y V39).</li>
 *   <li>Flujo real de pausas de asistencia:
 *       - Inicio de pausa en UTC con categoría y computabilidad.
 *       - Restricción de base de datos de unicidad (máximo una pausa abierta por jornada activa).
 *       - Cierre conjunto atómico con el mismo instante UTC de servidor.
 *   </li>
 *   <li>Correcciones auditadas de pausas:
 *       - Validación estricta de lock_version (rechazo ante versión desactualizada).
 *       - Anulación de pausa con preservación de evidencia (sin DELETE, sellando is_cancelled=1).
 *   </li>
 *   <li>Reporte de horas y paridad de exportación Excel con Apache POI:
 *       - Cómputo de tiempo bruto, pausas computables, pausas no computables y neto.
 *       - Comparación celda por celda en hojas de resumen y detalle.
 *       - Exclusión estricta de pausas anuladas.
 *   </li>
 *   <li>Pausas planificadas en el ciclo completo de planificación:
 *       - Creación de turno en borrador con pausa planificada mediante AddDraftAssignmentUseCase.
 *       - Persistencia y recarga desde JdbcScheduleDraftRepository.
 *       - Publicación mediante PublishScheduleDraftUseCase con resolución atómica de candado.
 *       - Consulta desde JdbcSchedulePublicationRepository con verificación de atributos en cada etapa.
 *   </li>
 * </ol>
 */
@DisplayName("IT Real SQL Server: Bloque 3 (V37-V39) — Pausas, Concurrencia, Correcciones, Reporte Excel y Planificación")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AttendanceBreaksBlock3SqlServerIT {

    private static final String TEST_DB_NAME = "turnoshift_test_b3";
    private static String dbUrl;
    private static String dbUser;
    private static String dbPass;
    private static JdbcTemplate jdbcTemplate;

    // Repositorios reales
    private JdbcAttendanceRecordRepository recordRepository;
    private JdbcAttendanceRecordBreakRepository breakRepository;
    private JdbcAttendanceCorrectionRequestRepository requestRepository;
    private JdbcAttendanceRecordCorrectionLogRepository logRepository;
    private JdbcOrganizationBreakTypeRepository breakTypeRepository;
    private JdbcInternalNotificationRepository notificationRepository;
    private JdbcEmployeeRepository employeeRepository;

    // Entidades padre aisladas
    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID adminUserId = UUID.randomUUID();
    private final UUID supervisorUserId = UUID.randomUUID();
    private final UUID empId = UUID.randomUUID();
    private final UUID posId = UUID.randomUUID();
    private final UUID breakTypeId = UUID.randomUUID();

    private final ZoneId zoneBogota = ZoneId.of("America/Bogota");
    private final Instant baseTime = Instant.parse("2026-11-12T08:00:00Z");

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
                    "Configure la variable de entorno TURNOSHIFT_DB_PASSWORD o defina MSSQL_SA_PASSWORD en infra/.env.dev."
            );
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
        String currentVersion = flyway.info().current() != null ? flyway.info().current().getVersion().getVersion() : result.targetSchemaVersion;
        assertThat(Integer.parseInt(currentVersion))
                .as("El esquema debe estar al menos en la versión 39")
                .isGreaterThanOrEqualTo(39);

        DriverManagerDataSource dataSource = new DriverManagerDataSource(dbUrl, dbUser, dbPass);
        dataSource.setDriverClassName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
        jdbcTemplate = new JdbcTemplate(dataSource);

        // Verificación de seguridad inmediata antes de cualquier interacción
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

        recordRepository = new JdbcAttendanceRecordRepository(jdbcTemplate);
        breakRepository = new JdbcAttendanceRecordBreakRepository(jdbcTemplate);
        requestRepository = new JdbcAttendanceCorrectionRequestRepository(jdbcTemplate);
        logRepository = new JdbcAttendanceRecordCorrectionLogRepository(jdbcTemplate);
        breakTypeRepository = new JdbcOrganizationBreakTypeRepository(jdbcTemplate);
        notificationRepository = new JdbcInternalNotificationRepository(jdbcTemplate);
        employeeRepository = new JdbcEmployeeRepository(jdbcTemplate);

        // Crear datos padre aislados
        jdbcTemplate.update("""
                INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites)
                VALUES (?, ?, 'Org Aislada Bloque 3', 'ACTIVA', 'America/Bogota', 20, 1);
                """, orgId, "ORG-" + orgId.toString().substring(0, 8).toUpperCase());

        jdbcTemplate.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, employee_id)
                VALUES (?, ?, ?, ?, 'Admin IT', 'ADMINISTRADOR', NULL);
                """, adminUserId, orgId, "admin." + adminUserId.toString().substring(0, 8) + "@isolated.test", "ADMIN." + adminUserId.toString().substring(0, 8) + "@ISOLATED.TEST");

        jdbcTemplate.update("""
                INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, employee_id)
                VALUES (?, ?, ?, ?, 'Supervisor IT', 'SUPERVISOR', NULL);
                """, supervisorUserId, orgId, "sup." + supervisorUserId.toString().substring(0, 8) + "@isolated.test", "SUP." + supervisorUserId.toString().substring(0, 8) + "@ISOLATED.TEST");

        jdbcTemplate.update("""
                INSERT INTO sites (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Sede Central IT', 1);
                """, siteId, orgId, "SITE-" + siteId.toString().substring(0, 8).toUpperCase());

        jdbcTemplate.update("""
                INSERT INTO positions (id, organization_id, code, name, is_active)
                VALUES (?, ?, ?, 'Operador IT', 1);
                """, posId, orgId, "POS-" + posId.toString().substring(0, 8).toUpperCase());

        jdbcTemplate.update("""
                INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active)
                VALUES (?, ?, ?, 'Colaborador Test IT', ?, ?, 1);
                """, empId, orgId, "EMP-" + empId.toString().substring(0, 8).toUpperCase(), posId, siteId);

        // Crear tipo de pausa configurable en V37
        jdbcTemplate.update("""
                INSERT INTO organization_break_types (id, organization_id, code, name, is_computable, reduces_coverage_default, is_active, lock_version)
                VALUES (?, ?, 'DESCANSO_ALMUERZO', 'Almuerzo 45 min', 0, 1, 1, 0);
                """, breakTypeId, orgId);
    }

    @AfterEach
    void cleanTestData() {
        if (jdbcTemplate != null) {
            verifyTestDatabaseSafety();

            jdbcTemplate.update("UPDATE schedule_drafts SET status = 'BORRADOR', result_publication_id = NULL WHERE organization_id = ?", orgId);
            jdbcTemplate.update("UPDATE schedules SET current_publication_id = NULL WHERE organization_id = ?", orgId);
            jdbcTemplate.update("UPDATE organizations SET current_policy_version_id = NULL WHERE id = ?", orgId);

            jdbcTemplate.update("DELETE FROM publication_assignments WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM schedule_publications WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM planning_warning_acknowledgements WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM planning_change_sets WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM assignment_revision_breaks WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM assignment_revisions WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM assignments WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM draft_assignment_breaks WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM draft_assignments WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM schedule_drafts WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM planning_policy_versions WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM schedules WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM attendance_record_corrections WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM attendance_correction_requests WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM attendance_record_breaks WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM attendance_records WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM internal_notifications WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM organization_break_types WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM employees WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM positions WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM sites WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM app_users WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM organizations WHERE id = ?", orgId);
        }
    }

    @Test
    @Order(1)
    @DisplayName("Pausas: Iniciar pausa, restricción única rechaza doble pausa abierta, y finalizarla")
    void testPauseLifecycleAndSingleOpenBreakConstraint() {
        UUID recordId = UUID.randomUUID();
        Instant clockIn = baseTime;

        // 1. Crear jornada abierta
        jdbcTemplate.update("""
                INSERT INTO attendance_records (id, organization_id, employee_id, clock_in_at, clock_out_at, status, lock_version)
                VALUES (?, ?, ?, ?, NULL, 'ABIERTA', 0);
                """, recordId, orgId, empId, OffsetDateTime.ofInstant(clockIn, ZoneOffset.UTC));

        // 2. Iniciar primera pausa
        UUID breakId1 = UUID.randomUUID();
        Instant break1In = clockIn.plus(2, ChronoUnit.HOURS);
        AttendanceRecordBreak break1 = new AttendanceRecordBreak(
                breakId1,
                orgId,
                recordId,
                empId,
                "DESCANSO_ALMUERZO",
                break1In,
                null,
                false, // no computable
                false,
                null,
                null,
                null,
                null,
                null,
                false,
                0L,
                Instant.now(),
                Instant.now()
        );
        breakRepository.save(break1);

        // Verificar que la pausa está abierta en BD con lock_version = 0
        Optional<AttendanceRecordBreak> loaded = breakRepository.findById(orgId, breakId1);
        assertThat(loaded).isPresent();
        assertThat(loaded.get().lockVersion()).isEqualTo(0L);
        assertThat(loaded.get().breakOutAt()).isNull();

        // 3. Intentar iniciar una segunda pausa abierta en la misma jornada: debe violar uix_attendance_record_breaks_single_open
        UUID breakId2 = UUID.randomUUID();
        Instant break2In = clockIn.plus(3, ChronoUnit.HOURS);
        AttendanceRecordBreak break2 = new AttendanceRecordBreak(
                breakId2,
                orgId,
                recordId,
                empId,
                "DESCANSO_ALMUERZO",
                break2In,
                null,
                false,
                false,
                null,
                null,
                null,
                null,
                null,
                false,
                0L,
                Instant.now(),
                Instant.now()
        );

        assertThatThrownBy(() -> breakRepository.save(break2))
                .as("La base de datos debe rechazar una segunda pausa abierta simultánea")
                .isInstanceOf(com.turnoshift.attendance.domain.exceptions.OpenBreakExistsException.class);

        // 4. Finalizar la primera pausa
        Instant break1Out = break1In.plus(45, ChronoUnit.MINUTES);
        boolean closedOk = breakRepository.closeBreakIfOpen(orgId, breakId1, break1Out, Instant.now(), 0L);
        assertThat(closedOk).isTrue();

        Optional<AttendanceRecordBreak> reloaded = breakRepository.findById(orgId, breakId1);
        assertThat(reloaded).isPresent();
        assertThat(reloaded.get().breakOutAt()).isEqualTo(break1Out);
        assertThat(reloaded.get().lockVersion()).isEqualTo(1L);

        // 5. Ahora que la primera está cerrada, se puede abrir otra pausa sin error
        breakRepository.save(break2);
        Optional<AttendanceRecordBreak> loaded2 = breakRepository.findById(orgId, breakId2);
        assertThat(loaded2).isPresent();
        assertThat(loaded2.get().isOpen()).isTrue();
    }

    @Test
    @Order(2)
    @DisplayName("Cierre conjunto atómico: Jornada y pausa se cierran en la misma transacción")
    void testAtomicClosureOfRecordAndBreak() {
        UUID recordId = UUID.randomUUID();
        UUID breakId = UUID.randomUUID();
        Instant clockIn = baseTime;
        Instant breakIn = clockIn.plus(3, ChronoUnit.HOURS);
        Instant sameServerInstant = clockIn.plus(8, ChronoUnit.HOURS);

        // Crear jornada abierta
        jdbcTemplate.update("""
                INSERT INTO attendance_records (id, organization_id, employee_id, clock_in_at, clock_out_at, status, lock_version)
                VALUES (?, ?, ?, ?, NULL, 'ABIERTA', 0);
                """, recordId, orgId, empId, OffsetDateTime.ofInstant(clockIn, ZoneOffset.UTC));

        // Crear pausa abierta
        jdbcTemplate.update("""
                INSERT INTO attendance_record_breaks (id, organization_id, attendance_record_id, employee_id, break_type, break_in_at, break_out_at, is_computable, is_cancelled, lock_version)
                VALUES (?, ?, ?, ?, 'DESCANSO_ALMUERZO', ?, NULL, 0, 0, 0);
                """, breakId, orgId, recordId, empId, OffsetDateTime.ofInstant(breakIn, ZoneOffset.UTC));

        // Realizar cierre conjunto simulando la transacción de ClockOutUseCase
        AttendanceRecord lockedRecord = recordRepository.findByIdWithLock(orgId, recordId).orElseThrow();
        AttendanceRecordBreak lockedBreak = breakRepository.findByIdWithLock(orgId, breakId).orElseThrow();

        assertThat(lockedRecord.lockVersion()).isEqualTo(0L);
        assertThat(lockedBreak.lockVersion()).isEqualTo(0L);

        AttendanceRecord closedRecord = lockedRecord.withClockOut(sameServerInstant, sameServerInstant);
        AttendanceRecordBreak closedBreak = lockedBreak.withBreakOut(sameServerInstant, sameServerInstant);

        recordRepository.save(closedRecord);
        breakRepository.updateCorrected(closedBreak, 0L);

        // Verificar que ambos quedaron cerrados con el mismo instante exacto
        AttendanceRecord verifyRecord = recordRepository.findById(orgId, recordId).orElseThrow();
        AttendanceRecordBreak verifyBreak = breakRepository.findById(orgId, breakId).orElseThrow();

        assertThat(verifyRecord.clockOutAt()).isEqualTo(sameServerInstant);
        assertThat(verifyRecord.status()).isEqualTo(AttendanceRecordStatus.CERRADA);
        assertThat(verifyRecord.lockVersion()).isEqualTo(1L);

        assertThat(verifyBreak.breakOutAt()).isEqualTo(sameServerInstant);
        assertThat(verifyBreak.isOpen()).isFalse();
        assertThat(verifyBreak.lockVersion()).isEqualTo(1L);
    }

    @Test
    @Order(3)
    @DisplayName("Correcciones auditadas de pausas: Control de concurrencia y preservación de evidencia")
    void testAuditedBreakCorrectionAndEvidencePreservation() {
        UUID recordId = UUID.randomUUID();
        UUID breakId = UUID.randomUUID();
        Instant clockIn = baseTime;
        Instant breakIn = clockIn.plus(2, ChronoUnit.HOURS);
        Instant breakOut = clockIn.plus(2, ChronoUnit.HOURS).plus(30, ChronoUnit.MINUTES);
        Instant clockOut = clockIn.plus(8, ChronoUnit.HOURS);

        // 1. Crear jornada cerrada
        jdbcTemplate.update("""
                INSERT INTO attendance_records (id, organization_id, employee_id, clock_in_at, clock_out_at, status, lock_version)
                VALUES (?, ?, ?, ?, ?, 'CERRADA', 0);
                """, recordId, orgId, empId, OffsetDateTime.ofInstant(clockIn, ZoneOffset.UTC), OffsetDateTime.ofInstant(clockOut, ZoneOffset.UTC));

        // 2. Crear pausa cerrada con lock_version = 0
        jdbcTemplate.update("""
                INSERT INTO attendance_record_breaks (id, organization_id, attendance_record_id, employee_id, break_type, break_in_at, break_out_at, is_computable, is_cancelled, lock_version)
                VALUES (?, ?, ?, ?, 'DESCANSO_ALMUERZO', ?, ?, 0, 0, 0);
                """, breakId, orgId, recordId, empId, OffsetDateTime.ofInstant(breakIn, ZoneOffset.UTC), OffsetDateTime.ofInstant(breakOut, ZoneOffset.UTC));

        // 3. Crear solicitud de corrección para anular la pausa (PAUSA_ANULAR)
        UUID requestId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO attendance_correction_requests (id, organization_id, employee_id, attendance_record_id, attendance_break_id, target_field, proposed_datetime, reason, status, created_by_user_id, lock_version)
                VALUES (?, ?, ?, ?, ?, 'PAUSA_ANULAR', NULL, 'Pausa registrada por error en turno incorrecto', 'PENDIENTE', ?, 0);
                """, requestId, orgId, empId, recordId, breakId, adminUserId);

        ApplyAttendanceCorrectionUseCase applyUseCase = new ApplyAttendanceCorrectionUseCase(
                requestRepository,
                recordRepository,
                breakRepository,
                breakTypeRepository,
                logRepository,
                notificationRepository,
                Clock.fixed(clockOut.plus(1, ChronoUnit.HOURS), ZoneOffset.UTC)
        );

        // 4. Intentar aplicar con expectedBreakLockVersion desactualizado (esperaba 5 pero está en 0) -> debe lanzar conflicto
        ApplyAttendanceCorrectionCommand conflictCommand = new ApplyAttendanceCorrectionCommand(
                orgId,
                requestId,
                supervisorUserId,
                null,
                AttendanceCorrectionTargetField.PAUSA_ANULAR,
                null,
                "Aprobado por supervisor",
                0L,
                0L,
                breakId,
                5L, // versión desactualizada
                null,
                null
        );

        assertThatThrownBy(() -> applyUseCase.execute(conflictCommand))
                .as("Debe rechazar si la versión de la pausa está desactualizada")
                .isInstanceOf(AttendanceBreakConflictException.class);

        // 5. Aplicar con versión esperada auténtica (0L)
        ApplyAttendanceCorrectionCommand validCommand = new ApplyAttendanceCorrectionCommand(
                orgId,
                requestId,
                supervisorUserId,
                null,
                AttendanceCorrectionTargetField.PAUSA_ANULAR,
                null,
                "Aprobado por supervisor",
                0L,
                0L,
                breakId,
                0L, // versión correcta
                null,
                null
        );

        applyUseCase.execute(validCommand);

        // 6. Verificar que la pausa NO se eliminó (evidencia preservada con DELETE prohibido)
        Optional<AttendanceRecordBreak> preservedBreak = breakRepository.findById(orgId, breakId);
        assertThat(preservedBreak).isPresent();
        assertThat(preservedBreak.get().isCancelled()).isTrue();
        assertThat(preservedBreak.get().cancelledByUserId()).isEqualTo(supervisorUserId);
        assertThat(preservedBreak.get().cancellationReason()).isEqualTo("Aprobado por supervisor");
        assertThat(preservedBreak.get().cancelledAt()).isNotNull();
        assertThat(preservedBreak.get().lockVersion()).isEqualTo(1L);

        // 7. Verificar log inmutable de auditoría en attendance_record_corrections
        Integer logCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM attendance_record_corrections WHERE organization_id = ? AND attendance_break_id = ?",
                Integer.class,
                orgId,
                breakId
        );
        assertThat(logCount).isEqualTo(1);
    }

    @Test
    @Order(4)
    @DisplayName("Reportes y Excel: Paridad estricta entre reporte y celdas XLSX de resumen y detalle, excluyendo pausas anuladas")
    void testAttendanceHoursReportAndExcelParity() throws Exception {
        UUID recordId = UUID.randomUUID();
        // Jornada: 08:00 a 17:00 (9 horas = 540 minutos brutos = 32400s)
        Instant clockIn = baseTime;
        Instant clockOut = baseTime.plus(9, ChronoUnit.HOURS);

        jdbcTemplate.update("""
                INSERT INTO attendance_records (id, organization_id, employee_id, clock_in_at, clock_out_at, status, lock_version)
                VALUES (?, ?, ?, ?, ?, 'CERRADA', 0);
                """, recordId, orgId, empId, OffsetDateTime.ofInstant(clockIn, ZoneOffset.UTC), OffsetDateTime.ofInstant(clockOut, ZoneOffset.UTC));

        // Pausa 1: Computable 15 min (10:00 - 10:15)
        UUID breakCompId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO attendance_record_breaks (id, organization_id, attendance_record_id, employee_id, break_type, break_in_at, break_out_at, is_computable, is_cancelled, lock_version)
                VALUES (?, ?, ?, ?, 'PAUSA_ACTIVA', ?, ?, 1, 0, 0);
                """, breakCompId, orgId, recordId, empId,
                OffsetDateTime.ofInstant(clockIn.plus(2, ChronoUnit.HOURS), ZoneOffset.UTC),
                OffsetDateTime.ofInstant(clockIn.plus(2, ChronoUnit.HOURS).plus(15, ChronoUnit.MINUTES), ZoneOffset.UTC));

        // Pausa 2: No computable 60 min (13:00 - 14:00)
        UUID breakNoCompId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO attendance_record_breaks (id, organization_id, attendance_record_id, employee_id, break_type, break_in_at, break_out_at, is_computable, is_cancelled, lock_version)
                VALUES (?, ?, ?, ?, 'ALMUERZO', ?, ?, 0, 0, 0);
                """, breakNoCompId, orgId, recordId, empId,
                OffsetDateTime.ofInstant(clockIn.plus(5, ChronoUnit.HOURS), ZoneOffset.UTC),
                OffsetDateTime.ofInstant(clockIn.plus(6, ChronoUnit.HOURS), ZoneOffset.UTC));

        // Pausa 3: Anulada (30 min: 15:00 - 15:30) — no debe computarse ni alterar totales
        UUID breakAnuladaId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO attendance_record_breaks (id, organization_id, attendance_record_id, employee_id, break_type, break_in_at, break_out_at, is_computable, is_cancelled, cancelled_at, cancelled_by_user_id, cancellation_reason, lock_version)
                VALUES (?, ?, ?, ?, 'ERROR', ?, ?, 0, 1, SYSUTCDATETIME(), ?, 'Pausa anulada por error', 1);
                """, breakAnuladaId, orgId, recordId, empId,
                OffsetDateTime.ofInstant(clockIn.plus(7, ChronoUnit.HOURS), ZoneOffset.UTC),
                OffsetDateTime.ofInstant(clockIn.plus(7, ChronoUnit.HOURS).plus(30, ChronoUnit.MINUTES), ZoneOffset.UTC),
                supervisorUserId);

        GetAttendanceHoursReportUseCase reportUseCase = new GetAttendanceHoursReportUseCase(
                recordRepository,
                breakRepository,
                employeeRepository
        );

        LocalDate startDate = LocalDate.of(2026, 11, 12);
        LocalDate endDate = LocalDate.of(2026, 11, 12);

        AttendanceHoursReport report = reportUseCase.execute(orgId, startDate, endDate, null, zoneBogota);

        assertThat(report.items()).hasSize(1);
        AttendanceHoursEmployeeSummary empSummary = report.items().get(0);

        // Bruto: 9h = 540m = 32400s
        assertThat(empSummary.grossDurationSeconds()).isEqualTo(540 * 60L);
        // Pausas computables: 15m = 900s
        assertThat(empSummary.computableBreakSeconds()).isEqualTo(15 * 60L);
        // Pausas no computables: 60m = 3600s (excluye estrictamente los 30 min de la pausa anulada)
        assertThat(empSummary.nonComputableBreakSeconds()).isEqualTo(60 * 60L);
        // Neto: bruto - pausas no computables = 540 - 60 = 480m = 28800s (8 horas)
        assertThat(empSummary.totalDurationSeconds()).isEqualTo(480 * 60L);

        // Exportar a Excel
        AttendanceExcelExporter excelExporter = new AttendanceExcelExporter();
        byte[] excelBytes = excelExporter.exportHoursReport("Org Aislada Bloque 3", zoneBogota, report);

        assertThat(excelBytes).isNotNull();
        assertThat(excelBytes.length).isGreaterThan(1000);

        // Comprobación de paridad celda por celda mediante Apache POI
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(excelBytes))) {
            // 1. Hoja "Resumen de Horas"
            Sheet sheetSummary = workbook.getSheet("Resumen de Horas");
            assertThat(sheetSummary).as("La hoja 'Resumen de Horas' debe existir").isNotNull();

            // Fila 7: Fila de datos del colaborador
            Row empRow = sheetSummary.getRow(7);
            assertThat(empRow).as("La fila de datos del colaborador debe existir en el resumen").isNotNull();
            assertThat(empRow.getCell(5).getStringCellValue())
                    .as("Bruto en resumen debe coincidir")
                    .isEqualTo(empSummary.grossDurationFormatted());
            assertThat(empRow.getCell(6).getStringCellValue())
                    .as("Pausas computables en resumen debe coincidir")
                    .isEqualTo(empSummary.computableBreakFormatted());
            assertThat(empRow.getCell(7).getStringCellValue())
                    .as("Pausas no computables en resumen debe coincidir (y excluir pausa anulada)")
                    .isEqualTo(empSummary.nonComputableBreakFormatted());
            assertThat(empRow.getCell(8).getStringCellValue())
                    .as("Neto en resumen debe coincidir")
                    .isEqualTo(empSummary.totalDurationFormatted());

            // Fila 8: Fila de totales del resumen
            Row totalsRow = sheetSummary.getRow(8);
            assertThat(totalsRow).as("La fila de totales debe existir en el resumen").isNotNull();
            assertThat(totalsRow.getCell(5).getStringCellValue())
                    .as("Total Bruto en resumen debe coincidir")
                    .isEqualTo(report.summary().totalGrossDurationFormatted());
            assertThat(totalsRow.getCell(6).getStringCellValue())
                    .as("Total Pausas computables en resumen debe coincidir")
                    .isEqualTo(report.summary().totalComputableBreakFormatted());
            assertThat(totalsRow.getCell(7).getStringCellValue())
                    .as("Total Pausas no computables en resumen debe coincidir")
                    .isEqualTo(report.summary().totalNonComputableBreakFormatted());
            assertThat(totalsRow.getCell(8).getStringCellValue())
                    .as("Total Neto en resumen debe coincidir")
                    .isEqualTo(report.summary().totalDurationFormatted());

            // 2. Hoja "Detalle de Jornadas"
            Sheet sheetDetail = workbook.getSheet("Detalle de Jornadas");
            assertThat(sheetDetail).as("La hoja 'Detalle de Jornadas' debe existir").isNotNull();

            AttendanceHoursRecordDetail recDetail = empSummary.records().get(0);
            Row detailRow = sheetDetail.getRow(1);
            assertThat(detailRow).as("La primera jornada debe existir en la fila 1 del detalle").isNotNull();
            assertThat(detailRow.getCell(8).getStringCellValue())
                    .as("Bruto en detalle debe coincidir")
                    .isEqualTo(recDetail.grossDurationFormatted());
            assertThat(detailRow.getCell(9).getStringCellValue())
                    .as("Pausas computables en detalle debe coincidir")
                    .isEqualTo(recDetail.computableBreakFormatted());
            assertThat(detailRow.getCell(10).getStringCellValue())
                    .as("Pausas no computables en detalle debe coincidir (y excluir pausa anulada)")
                    .isEqualTo(recDetail.nonComputableBreakFormatted());
            assertThat(detailRow.getCell(11).getStringCellValue())
                    .as("Neto en detalle debe coincidir")
                    .isEqualTo(recDetail.effectiveDurationFormatted());

            // Verificación explícita de exclusión de pausa anulada:
            // Si la pausa anulada de 30 min se hubiera contado, sumaría "1h 30m" en lugar de "1h"
            assertThat(empSummary.nonComputableBreakFormatted()).isEqualTo("1h");
            assertThat(empRow.getCell(7).getStringCellValue()).isEqualTo("1h");
            assertThat(totalsRow.getCell(7).getStringCellValue()).isEqualTo("1h");
            assertThat(detailRow.getCell(10).getStringCellValue()).isEqualTo("1h");
        }
    }

    @Test
    @Order(5)
    @DisplayName("Pausas planificadas: Guardar en borrador, recargar, publicar y consultar turno publicado con preservación íntegra")
    void testPlannedBreaksLifecycleFromDraftToPublication() {
        // 1. Configurar política de planificación activa para la organización
        UUID policyId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO planning_policy_versions (
                    id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes,
                    effective_at, created_by_user_id, change_reason, created_at
                ) VALUES (?, ?, 1, 660, 2400, SYSUTCDATETIME(), ?, 'Politica Bloque 3 IT', SYSUTCDATETIME());
                """, policyId, orgId, adminUserId);

        jdbcTemplate.update("UPDATE organizations SET current_policy_version_id = ? WHERE id = ?", policyId, orgId);

        // Repositorios y adaptadores reales
        JdbcScheduleRepository scheduleRepository = new JdbcScheduleRepository(jdbcTemplate);
        JdbcScheduleDraftRepository draftRepository = new JdbcScheduleDraftRepository(jdbcTemplate);
        JdbcSchedulePublicationRepository publicationRepository = new JdbcSchedulePublicationRepository(jdbcTemplate);
        JdbcOrganizationConfigurationRepository orgConfigRepository = new JdbcOrganizationConfigurationRepository(jdbcTemplate);
        JdbcPlanningOperationalLockAdapter lockAdapter = new JdbcPlanningOperationalLockAdapter(jdbcTemplate);
        NamedParameterJdbcTemplate namedJdbcTemplate = new NamedParameterJdbcTemplate(jdbcTemplate);
        JdbcPlanningContextSnapshotAdapter snapshotAdapter = new JdbcPlanningContextSnapshotAdapter(namedJdbcTemplate);

        LocalDate weekStart = LocalDate.of(2026, 11, 16); // Lunes
        Instant nowClock = Instant.parse("2026-11-15T12:00:00Z"); // Domingo anterior
        Clock clock = Clock.fixed(nowClock, ZoneOffset.UTC);

        DataSourceTransactionManager txManager = new DataSourceTransactionManager(jdbcTemplate.getDataSource());
        TransactionTemplate txTemplate = new TransactionTemplate(txManager);

        // 2. Crear borrador inicial con CreateScheduleDraftUseCase
        CreateScheduleDraftUseCase createDraftUseCase = new CreateScheduleDraftUseCase(
                scheduleRepository,
                draftRepository,
                publicationRepository,
                orgConfigRepository,
                lockAdapter,
                clock
        );

        ScheduleDraftView initialDraft = txTemplate.execute(status ->
                createDraftUseCase.execute(orgId, siteId, adminUserId, weekStart, false)
        );
        assertThat(initialDraft).isNotNull();
        UUID draftId = initialDraft.id();
        assertThat(initialDraft.assignments()).isEmpty();

        // 3. Añadir asignación con pausa planificada mediante AddDraftAssignmentUseCase
        AddDraftAssignmentUseCase addAssignmentUseCase = new AddDraftAssignmentUseCase(
                draftRepository,
                scheduleRepository,
                orgConfigRepository,
                clock,
                breakTypeRepository
        );

        // Turno: Lunes 08:00 a 17:00 en Bogotá (UTC-5) -> 13:00 a 22:00 UTC
        Instant shiftStart = Instant.parse("2026-11-16T13:00:00Z");
        Instant shiftEnd = Instant.parse("2026-11-16T22:00:00Z");

        // Pausa planificada: 12:00 a 12:45 en Bogotá -> 17:00 a 17:45 UTC
        Instant breakStart = Instant.parse("2026-11-16T17:00:00Z");
        Instant breakEnd = Instant.parse("2026-11-16T17:45:00Z");

        PlannedBreakDto plannedBreakDto = new PlannedBreakDto(
                UUID.randomUUID(),
                "DESCANSO_ALMUERZO",
                breakStart,
                breakEnd,
                null,
                null
        );

        ScheduleDraftView updatedDraftView = txTemplate.execute(status ->
                addAssignmentUseCase.execute(
                        orgId,
                        draftId,
                        adminUserId,
                        empId,
                        posId,
                        shiftStart,
                        shiftEnd,
                        initialDraft.lockVersion(),
                        List.of(plannedBreakDto)
                )
        );

        assertThat(updatedDraftView).isNotNull();
        assertThat(updatedDraftView.assignments()).hasSize(1);

        // 4. Recargar el borrador desde JdbcScheduleDraftRepository y verificar preservación íntegra
        ScheduleDraft reloadedDraft = draftRepository.findById(orgId, draftId).orElseThrow();
        assertThat(reloadedDraft.assignments()).hasSize(1);
        DraftAssignment draftAssignment = reloadedDraft.assignments().get(0);
        assertThat(draftAssignment.plannedBreaks()).hasSize(1);

        PlannedBreak draftBreak = draftAssignment.plannedBreaks().get(0);
        assertThat(draftBreak.breakType()).as("Categoría preservada en borrador").isEqualTo("DESCANSO_ALMUERZO");
        assertThat(draftBreak.breakStart()).as("Inicio preservado en borrador").isEqualTo(breakStart);
        assertThat(draftBreak.breakEnd()).as("Fin preservado en borrador").isEqualTo(breakEnd);
        assertThat(draftBreak.isComputable()).as("Computabilidad resuelta y preservada en borrador").isFalse();
        assertThat(draftBreak.reducesCoverage()).as("Reducción de cobertura preservada en borrador").isTrue();

        // 5. Validar y Publicar mediante ValidateScheduleDraftUseCase y PublishScheduleDraftUseCase
        ValidateScheduleDraftUseCase validateUseCase = new ValidateScheduleDraftUseCase(
                draftRepository,
                scheduleRepository,
                snapshotAdapter,
                orgConfigRepository,
                clock
        );
        ScheduleValidationResult valResult = validateUseCase.execute(orgId, draftId);
        assertThat(valResult.canPublish()).as("Borrador debe ser válido para publicación").isTrue();

        PublishScheduleDraftUseCase publishUseCase = new PublishScheduleDraftUseCase(
                lockAdapter,
                draftRepository,
                scheduleRepository,
                publicationRepository,
                snapshotAdapter,
                orgConfigRepository,
                clock
        );

        Set<String> warningAcks = valResult.warnings().stream()
                .map(ValidationWarning::warningFingerprintHex)
                .collect(Collectors.toSet());

        PublishScheduleCommand pubCommand = new PublishScheduleCommand(
                orgId,
                draftId,
                adminUserId,
                reloadedDraft.lockVersion(),
                valResult.validationFingerprintHex(),
                false,
                warningAcks,
                "Publicación de prueba con pausas planificadas",
                UUID.randomUUID(),
                Set.of(siteId),
                true
        );

        // La publicación exige candado exclusivo sp_getapplock en transacción activa
        SchedulePublication publication = txTemplate.execute(status -> publishUseCase.execute(pubCommand));
        assertThat(publication).isNotNull();

        // 6. Consultar los turnos publicados mediante JdbcSchedulePublicationRepository y verificar preservación íntegra
        List<PublishedShiftRecord> publishedShifts = publicationRepository.findPublishedShiftsByPublicationId(orgId, publication.id());
        assertThat(publishedShifts).hasSize(1);

        PublishedShiftRecord publishedShift = publishedShifts.get(0);
        assertThat(publishedShift.plannedBreaks()).as("El turno publicado debe contener la pausa planificada").hasSize(1);

        PlannedBreak publishedBreak = publishedShift.plannedBreaks().get(0);
        assertThat(publishedBreak.breakType()).as("Categoría preservada en publicación").isEqualTo("DESCANSO_ALMUERZO");
        assertThat(publishedBreak.breakStart()).as("Inicio preservado en publicación").isEqualTo(breakStart);
        assertThat(publishedBreak.breakEnd()).as("Fin preservado en publicación").isEqualTo(breakEnd);
        assertThat(publishedBreak.isComputable()).as("Computabilidad preservada en publicación").isFalse();
        assertThat(publishedBreak.reducesCoverage()).as("Reducción de cobertura preservada en publicación").isTrue();
    }
}
