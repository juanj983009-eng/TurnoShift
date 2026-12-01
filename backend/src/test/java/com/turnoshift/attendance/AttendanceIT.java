package com.turnoshift.attendance;

import com.turnoshift.attendance.application.ApplyAttendanceCorrectionUseCase;
import com.turnoshift.attendance.application.ClockInUseCase;
import com.turnoshift.attendance.application.ClockOutUseCase;
import com.turnoshift.attendance.application.CreateAttendanceCorrectionRequestUseCase;
import com.turnoshift.attendance.application.GetAttendanceHoursReportUseCase;
import com.turnoshift.attendance.application.GetAttendanceRecordCorrectionHistoryUseCase;
import com.turnoshift.attendance.application.GetMyAttendanceCorrectionRequestsUseCase;
import com.turnoshift.attendance.application.GetMyAttendanceRecordsUseCase;
import com.turnoshift.attendance.application.GetMyAttendanceStatusUseCase;
import com.turnoshift.attendance.application.GetOrganizationAttendanceCorrectionRequestsUseCase;
import com.turnoshift.attendance.application.GetOrganizationAttendanceRecordsUseCase;
import com.turnoshift.attendance.application.ReviewAttendanceCorrectionRequestUseCase;
import com.turnoshift.attendance.domain.AttendanceCorrectionRequest;
import com.turnoshift.attendance.domain.AttendanceCorrectionRequestStatus;
import com.turnoshift.attendance.domain.AttendanceCorrectionTargetField;
import com.turnoshift.attendance.domain.AttendanceHoursReport;
import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordCorrectionLog;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.AttendanceRecordWithEmployee;
import com.turnoshift.attendance.domain.AttendanceStatusView;
import com.turnoshift.attendance.domain.exceptions.AttendanceCorrectionRequestConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordChronologyException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotFoundException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotOwnedException;
import com.turnoshift.attendance.domain.exceptions.NoOpenAttendanceRecordException;
import com.turnoshift.attendance.domain.exceptions.OpenAttendanceRecordAlreadyExistsException;
import com.turnoshift.attendance.domain.exceptions.SelfCorrectionApplicationForbiddenException;
import com.turnoshift.attendance.infrastructure.excel.AttendanceExcelExporter;
import com.turnoshift.attendance.infrastructure.idempotency.AttendanceIdempotentCommand;
import com.turnoshift.attendance.infrastructure.persistence.JdbcAttendanceCorrectionRequestRepository;
import com.turnoshift.attendance.infrastructure.persistence.JdbcAttendanceRecordCorrectionLogRepository;
import com.turnoshift.attendance.infrastructure.persistence.JdbcAttendanceRecordRepository;
import com.turnoshift.attendance.infrastructure.web.dto.AttendanceRecordResponse;
import com.turnoshift.notification.domain.InternalNotification;
import com.turnoshift.notification.domain.NotificationType;
import com.turnoshift.notification.infrastructure.persistence.JdbcInternalNotificationRepository;
import com.turnoshift.security.idempotency.BusinessIdempotencyRepository;
import com.turnoshift.security.idempotency.BusinessIdempotencyResult;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
import com.turnoshift.security.idempotency.JdbcBusinessIdempotencyRepository;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("IT: Asistencia Básica - Registro de Entrada/Salida y Consultas (SQL Server Real)")
class AttendanceIT {

    private JdbcTemplate jdbcTemplate;
    private JdbcAttendanceRecordRepository repository;
    private BusinessIdempotencyRepository idempotencyRepository;
    private BusinessIdempotentOperationExecutor idempotentExecutor;
    private ObjectMapper objectMapper;

    private final UUID orgA = UUID.randomUUID();
    private final UUID orgB = UUID.randomUUID();

    private final UUID siteA = UUID.randomUUID();
    private final UUID siteB = UUID.randomUUID();

    private final UUID posA = UUID.randomUUID();
    private final UUID posB = UUID.randomUUID();

    private final UUID emp1A = UUID.randomUUID();
    private final UUID emp2A = UUID.randomUUID();
    private final UUID emp1B = UUID.randomUUID();

    private final UUID user1A = UUID.randomUUID();
    private final UUID user2A = UUID.randomUUID();
    private final UUID userAdminA = UUID.randomUUID();
    private final UUID user1B = UUID.randomUUID();

    private final UUID policyA = UUID.randomUUID();
    private final UUID policyB = UUID.randomUUID();

    private static final String DB_URL = "jdbc:sqlserver://localhost:11433;databaseName=turnoshift_dev;encrypt=false";
    private static final String DB_USER = "sa";
    private static final String DB_PASS = "ST%2EF@97CDL@JRf2XkKupVb";

    @BeforeAll
    static void applyMigrations() {
        Flyway.configure()
                .dataSource(DB_URL, DB_USER, DB_PASS)
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    @BeforeEach
    void setUp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
        dataSource.setUrl(DB_URL);
        dataSource.setUsername(DB_USER);
        dataSource.setPassword(DB_PASS);

        this.jdbcTemplate = new JdbcTemplate(dataSource);
        this.repository = new JdbcAttendanceRecordRepository(jdbcTemplate);
        this.objectMapper = new ObjectMapper();

        this.idempotencyRepository = new JdbcBusinessIdempotencyRepository(jdbcTemplate);
        DataSourceTransactionManager txManager = new DataSourceTransactionManager(dataSource);
        TransactionInterceptor txInterceptor = new TransactionInterceptor(txManager, new AnnotationTransactionAttributeSource());
        BusinessIdempotentOperationExecutor rawExecutor = new BusinessIdempotentOperationExecutor(this.idempotencyRepository, Clock.systemUTC());
        ProxyFactory proxyFactory = new ProxyFactory(rawExecutor);
        proxyFactory.addAdvice(txInterceptor);
        this.idempotentExecutor = (BusinessIdempotentOperationExecutor) proxyFactory.getProxy();

        // Organizaciones aisladas
        jdbcTemplate.update("INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites) " +
                "VALUES (?, ?, 'Org Asistencia A', 'ACTIVA', 'America/Bogota', 10, 1);", orgA, "ATT-A-" + orgA.toString().substring(0, 8).toUpperCase());
        jdbcTemplate.update("INSERT INTO organizations (id, code, display_name, service_status, timezone_id, max_active_employees, max_active_sites) " +
                "VALUES (?, ?, 'Org Asistencia B', 'ACTIVA', 'America/Bogota', 10, 1);", orgB, "ATT-B-" + orgB.toString().substring(0, 8).toUpperCase());

        jdbcTemplate.update("INSERT INTO sites (id, organization_id, code, name, is_active) VALUES (?, ?, 'SITE-A', 'Sede A', 1);", siteA, orgA);
        jdbcTemplate.update("INSERT INTO sites (id, organization_id, code, name, is_active) VALUES (?, ?, 'SITE-B', 'Sede B', 1);", siteB, orgB);

        jdbcTemplate.update("INSERT INTO positions (id, organization_id, code, name, is_active) VALUES (?, ?, 'POS-A', 'Puesto A', 1);", posA, orgA);
        jdbcTemplate.update("INSERT INTO positions (id, organization_id, code, name, is_active) VALUES (?, ?, 'POS-B', 'Puesto B', 1);", posB, orgB);

        jdbcTemplate.update("INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active) " +
                "VALUES (?, ?, 'EMP-1-A', 'Carlos Gómez', ?, ?, 1);", emp1A, orgA, posA, siteA);
        jdbcTemplate.update("INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active) " +
                "VALUES (?, ?, 'EMP-2-A', 'María López', ?, ?, 1);", emp2A, orgA, posA, siteA);
        jdbcTemplate.update("INSERT INTO employees (id, organization_id, code, display_name, position_id, site_id, is_active) " +
                "VALUES (?, ?, 'EMP-1-B', 'Andrés Ortiz', ?, ?, 1);", emp1B, orgB, posB, siteB);

        jdbcTemplate.update("INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, is_active, employee_id) " +
                "VALUES (?, ?, 'colab1a@att.com', 'COLAB1A@ATT.COM', 'Carlos Gómez', 'COLABORADOR', 1, ?);", user1A, orgA, emp1A);
        jdbcTemplate.update("INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, is_active, employee_id) " +
                "VALUES (?, ?, 'colab2a@att.com', 'COLAB2A@ATT.COM', 'María López', 'COLABORADOR', 1, ?);", user2A, orgA, emp2A);
        jdbcTemplate.update("INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, is_active, employee_id) " +
                "VALUES (?, ?, 'admina@att.com', 'ADMINA@ATT.COM', 'Admin A', 'ADMINISTRADOR', 1, NULL);", userAdminA, orgA);
        jdbcTemplate.update("INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, role_code, is_active, employee_id) " +
                "VALUES (?, ?, 'colab1b@att.com', 'COLAB1B@ATT.COM', 'Andrés Ortiz', 'COLABORADOR', 1, ?);", user1B, orgB, emp1B);

        jdbcTemplate.update("INSERT INTO planning_policy_versions (id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes, effective_at, created_by_user_id, change_reason, created_at) " +
                "VALUES (?, ?, 1, 660, 2400, SYSUTCDATETIME(), ?, 'Politica A', SYSUTCDATETIME());", policyA, orgA, userAdminA);
        jdbcTemplate.update("UPDATE organizations SET current_policy_version_id = ? WHERE id = ?;", policyA, orgA);

        jdbcTemplate.update("INSERT INTO planning_policy_versions (id, organization_id, version_number, minimum_rest_minutes, weekly_warning_minutes, effective_at, created_by_user_id, change_reason, created_at) " +
                "VALUES (?, ?, 1, 660, 2400, SYSUTCDATETIME(), ?, 'Politica B', SYSUTCDATETIME());", policyB, orgB, user1B);
        jdbcTemplate.update("UPDATE organizations SET current_policy_version_id = ? WHERE id = ?;", policyB, orgB);
    }

    @AfterEach
    void tearDown() {
        if (jdbcTemplate != null) {
            try {
                jdbcTemplate.update("DELETE FROM attendance_record_corrections WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM attendance_correction_requests WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM attendance_records WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM internal_notifications WHERE organization_id IN (?, ?)", orgA, orgB);
                jdbcTemplate.update("DELETE FROM api_operations WHERE organization_id IN (?, ?)", orgA, orgB);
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
    @DisplayName("1. Clock-In registra una jornada abierta con instante UTC generado por servidor")
    void clockIn_createsOpenRecord_withServerUtcInstant() {
        Instant fixedEntry = Instant.parse("2026-11-07T08:00:00Z");
        Clock clock = Clock.fixed(fixedEntry, ZoneId.of("UTC"));
        ClockInUseCase clockInUseCase = new ClockInUseCase(repository, clock);

        AttendanceRecord record = clockInUseCase.execute(orgA, emp1A);

        assertThat(record).isNotNull();
        assertThat(record.organizationId()).isEqualTo(orgA);
        assertThat(record.employeeId()).isEqualTo(emp1A);
        assertThat(record.status()).isEqualTo(AttendanceRecordStatus.ABIERTA);
        assertThat(record.clockInAt()).isEqualTo(fixedEntry);
        assertThat(record.clockOutAt()).isNull();

        Optional<AttendanceRecord> persisted = repository.findOpenByEmployee(orgA, emp1A);
        assertThat(persisted).isPresent();
        assertThat(persisted.get().id()).isEqualTo(record.id());
        assertThat(persisted.get().clockInAt()).isEqualTo(fixedEntry);
    }

    @Test
    @DisplayName("2. Clock-In rechaza abrir una segunda jornada si ya existe una abierta")
    void clockIn_whenAlreadyOpen_throwsOpenAttendanceRecordAlreadyExistsException() {
        Instant fixedEntry = Instant.parse("2026-11-07T08:00:00Z");
        Clock clock = Clock.fixed(fixedEntry, ZoneId.of("UTC"));
        ClockInUseCase clockInUseCase = new ClockInUseCase(repository, clock);

        clockInUseCase.execute(orgA, emp1A);

        assertThatThrownBy(() -> clockInUseCase.execute(orgA, emp1A))
                .isInstanceOf(OpenAttendanceRecordAlreadyExistsException.class)
                .hasMessageContaining("ya cuenta con una jornada de trabajo abierta");
    }

    @Test
    @DisplayName("3. Clock-Out cierra la jornada abierta con instante UTC y estado CERRADA")
    void clockOut_closesOpenRecord_withServerUtcInstant() {
        Instant entryTime = Instant.parse("2026-11-07T08:00:00Z");
        Clock clockEntry = Clock.fixed(entryTime, ZoneId.of("UTC"));
        ClockInUseCase clockInUseCase = new ClockInUseCase(repository, clockEntry);
        AttendanceRecord openRecord = clockInUseCase.execute(orgA, emp1A);

        Instant exitTime = Instant.parse("2026-11-07T16:30:00Z");
        Clock clockExit = Clock.fixed(exitTime, ZoneId.of("UTC"));
        ClockOutUseCase clockOutUseCase = new ClockOutUseCase(repository, clockExit);

        AttendanceRecord closed = clockOutUseCase.execute(orgA, emp1A, openRecord.id());

        assertThat(closed.status()).isEqualTo(AttendanceRecordStatus.CERRADA);
        assertThat(closed.clockInAt()).isEqualTo(entryTime);
        assertThat(closed.clockOutAt()).isEqualTo(exitTime);

        // Ya no debe figurar como abierta
        Optional<AttendanceRecord> openOpt = repository.findOpenByEmployee(orgA, emp1A);
        assertThat(openOpt).isEmpty();

        // Debe constar en registros
        Optional<AttendanceRecord> persisted = repository.findById(orgA, closed.id());
        assertThat(persisted).isPresent();
        assertThat(persisted.get().status()).isEqualTo(AttendanceRecordStatus.CERRADA);
        assertThat(persisted.get().clockOutAt()).isEqualTo(exitTime);
    }

    @Test
    @DisplayName("4. Clock-Out rechaza salida si no hay jornada abierta o si se intenta cerrar dos veces")
    void clockOut_whenNoOpenRecord_throwsNoOpenAttendanceRecordException() {
        Clock clock = Clock.fixed(Instant.parse("2026-11-07T16:30:00Z"), ZoneId.of("UTC"));
        ClockOutUseCase clockOutUseCase = new ClockOutUseCase(repository, clock);

        // Sin entrada previa / ID no existente
        UUID nonExistentId = UUID.randomUUID();
        assertThatThrownBy(() -> clockOutUseCase.execute(orgA, emp1A, nonExistentId))
                .isInstanceOf(AttendanceRecordNotFoundException.class)
                .hasMessageContaining("No se encontró el registro de jornada");

        // Con entrada y salida previa -> segundo intento falla
        AttendanceRecord openRecord = new ClockInUseCase(repository, clock).execute(orgA, emp1A);
        clockOutUseCase.execute(orgA, emp1A, openRecord.id());

        assertThatThrownBy(() -> clockOutUseCase.execute(orgA, emp1A, openRecord.id()))
                .isInstanceOf(NoOpenAttendanceRecordException.class)
                .hasMessageContaining("ya fue cerrada previamente o no se encuentra abierta");
    }

    @Test
    @DisplayName("5. Jornada nocturna que cruza medianoche se registra y conserva correctamente")
    void nightShift_crossingMidnight_isProperlyRecorded() {
        Instant entryNight = Instant.parse("2026-11-07T22:00:00Z");
        Instant exitMorning = Instant.parse("2026-11-08T06:00:00Z");

        ClockInUseCase clockInUseCase = new ClockInUseCase(repository, Clock.fixed(entryNight, ZoneId.of("UTC")));
        AttendanceRecord openRecord = clockInUseCase.execute(orgA, emp1A);

        ClockOutUseCase clockOutUseCase = new ClockOutUseCase(repository, Clock.fixed(exitMorning, ZoneId.of("UTC")));
        AttendanceRecord closedRecord = clockOutUseCase.execute(orgA, emp1A, openRecord.id());

        assertThat(closedRecord.status()).isEqualTo(AttendanceRecordStatus.CERRADA);
        assertThat(closedRecord.clockInAt()).isEqualTo(entryNight);
        assertThat(closedRecord.clockOutAt()).isEqualTo(exitMorning);

        Duration duration = Duration.between(closedRecord.clockInAt(), closedRecord.clockOutAt());
        assertThat(duration.toHours()).isEqualTo(8);

        // Consultar historial
        GetMyAttendanceRecordsUseCase queryUseCase = new GetMyAttendanceRecordsUseCase(repository);
        List<AttendanceRecord> records = queryUseCase.execute(orgA, emp1A, null, null);
        assertThat(records).hasSize(1);
        assertThat(records.get(0).clockInAt()).isEqualTo(entryNight);
        assertThat(records.get(0).clockOutAt()).isEqualTo(exitMorning);
    }

    @Test
    @DisplayName("6. Índice único filtrado en SQL Server rechaza dos jornadas abiertas concurrentes en BD")
    void databaseFilteredIndex_preventsConcurrentDuplicateOpenSessions() {
        Instant t1 = Instant.parse("2026-11-07T09:00:00Z");
        Instant t2 = Instant.parse("2026-11-07T09:01:00Z");

        AttendanceRecord r1 = AttendanceRecord.createOpen(UUID.randomUUID(), orgA, emp1A, t1, t1);
        repository.save(r1);

        // Intentar insertar directamente un segundo registro abierto para el mismo colaborador en BD
        AttendanceRecord r2 = AttendanceRecord.createOpen(UUID.randomUUID(), orgA, emp1A, t2, t2);

        assertThatThrownBy(() -> repository.save(r2))
                .isInstanceOf(OpenAttendanceRecordAlreadyExistsException.class);
    }

    @Test
    @DisplayName("7. Idempotencia y reintentos: la misma clave devuelve el resultado original sin duplicar")
    void idempotency_retriesReplayOriginalResponseWithoutDuplicates() {
        UUID key = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-07T10:00:00Z");
        ClockInUseCase clockInUseCase = new ClockInUseCase(repository, Clock.fixed(now, ZoneId.of("UTC")));

        String payload = AttendanceIdempotentCommand.buildClockInCanonicalPayload(emp1A);
        AttendanceIdempotentCommand command = new AttendanceIdempotentCommand(
                orgA, user1A, key, "POST", "/api/v1/attendance/clock-in", payload, 201, objectMapper
        );

        // Primera llamada
        BusinessIdempotencyResult<AttendanceRecordResponse> result1 = idempotentExecutor.execute(
                command,
                () -> AttendanceRecordResponse.fromDomain(clockInUseCase.execute(orgA, emp1A))
        );
        assertThat(result1).isInstanceOf(BusinessIdempotencyResult.Proceed.class);

        // Reintento idéntico
        BusinessIdempotencyResult<AttendanceRecordResponse> result2 = idempotentExecutor.execute(
                command,
                () -> AttendanceRecordResponse.fromDomain(clockInUseCase.execute(orgA, emp1A))
        );
        assertThat(result2).isInstanceOf(BusinessIdempotencyResult.Replay.class);

        // Confirmar que en la base de datos solo existe 1 registro
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM attendance_records WHERE organization_id = ? AND employee_id = ?",
                Integer.class, orgA, emp1A
        );
        assertThat(count).isEqualTo(1);
    }

    @Test
    @DisplayName("8. Aislamiento estricto multi-tenant en consultas organizacionales")
    void multiTenantIsolation_organizationsCannotSeeEachOthersRecords() {
        Instant t = Instant.parse("2026-11-07T11:00:00Z");
        Clock clock = Clock.fixed(t, ZoneId.of("UTC"));

        ClockInUseCase clockInUseCase = new ClockInUseCase(repository, clock);
        clockInUseCase.execute(orgA, emp1A);
        clockInUseCase.execute(orgB, emp1B);

        GetOrganizationAttendanceRecordsUseCase orgQuery = new GetOrganizationAttendanceRecordsUseCase(repository);

        List<AttendanceRecordWithEmployee> recordsA = orgQuery.execute(orgA, null, null, null, null);
        List<AttendanceRecordWithEmployee> recordsB = orgQuery.execute(orgB, null, null, null, null);

        assertThat(recordsA).hasSize(1);
        assertThat(recordsA.get(0).organizationId()).isEqualTo(orgA);
        assertThat(recordsA.get(0).employeeId()).isEqualTo(emp1A);
        assertThat(recordsA.get(0).employeeCode()).isEqualTo("EMP-1-A");

        assertThat(recordsB).hasSize(1);
        assertThat(recordsB.get(0).organizationId()).isEqualTo(orgB);
        assertThat(recordsB.get(0).employeeId()).isEqualTo(emp1B);
        assertThat(recordsB.get(0).employeeCode()).isEqualTo("EMP-1-B");
    }

    @Test
    @DisplayName("9. GetMyAttendanceStatus refleja correctamente estado ABIERTA, SIN_JORNADA y último registro")
    void myStatus_returnsCorrectStatusAndRecords() {
        GetMyAttendanceStatusUseCase statusUseCase = new GetMyAttendanceStatusUseCase(repository);

        // 1. Inicialmente sin registros
        AttendanceStatusView initial = statusUseCase.execute(orgA, emp1A);
        assertThat(initial.status()).isEqualTo("SIN_JORNADA");
        assertThat(initial.activeRecord()).isNull();
        assertThat(initial.lastRecord()).isNull();

        // 2. Abierta
        Instant entry = Instant.parse("2026-11-07T08:00:00Z");
        AttendanceRecord openRec = new ClockInUseCase(repository, Clock.fixed(entry, ZoneId.of("UTC"))).execute(orgA, emp1A);

        AttendanceStatusView openView = statusUseCase.execute(orgA, emp1A);
        assertThat(openView.status()).isEqualTo("ABIERTA");
        assertThat(openView.activeRecord()).isNotNull();
        assertThat(openView.activeRecord().clockInAt()).isEqualTo(entry);

        // 3. Cerrada
        Instant exit = Instant.parse("2026-11-07T16:00:00Z");
        new ClockOutUseCase(repository, Clock.fixed(exit, ZoneId.of("UTC"))).execute(orgA, emp1A, openRec.id());

        AttendanceStatusView closedView = statusUseCase.execute(orgA, emp1A);
        assertThat(closedView.status()).isEqualTo("SIN_JORNADA");
        assertThat(closedView.activeRecord()).isNull();
        assertThat(closedView.lastRecord()).isNotNull();
        assertThat(closedView.lastRecord().clockOutAt()).isEqualTo(exit);
    }

    @Test
    @DisplayName("10. Dos cierres concurrentes con claves distintas: solo uno triunfa, no sobrescribe clock_out_at y el replay se conserva")
    void concurrentClockOut_withDifferentKeys_onlyOneSucceeds_andReplayIsPreserved() {
        Instant inTime = Instant.parse("2026-11-07T08:00:00Z");
        AttendanceRecord openRec = new ClockInUseCase(repository, Clock.fixed(inTime, ZoneId.of("UTC"))).execute(orgA, emp1A);

        UUID key1 = UUID.randomUUID();
        UUID key2 = UUID.randomUUID();

        Instant outTime1 = Instant.parse("2026-11-07T16:00:00Z");
        Instant outTime2 = Instant.parse("2026-11-07T16:05:00Z");

        ClockOutUseCase clockOutUseCase1 = new ClockOutUseCase(repository, Clock.fixed(outTime1, ZoneId.of("UTC")));
        ClockOutUseCase clockOutUseCase2 = new ClockOutUseCase(repository, Clock.fixed(outTime2, ZoneId.of("UTC")));

        String payload1 = AttendanceIdempotentCommand.buildClockOutCanonicalPayload(emp1A, openRec.id());
        AttendanceIdempotentCommand command1 = new AttendanceIdempotentCommand(
                orgA, user1A, key1, "POST", "/api/v1/attendance/clock-out", payload1, 200, objectMapper
        );

        String payload2 = AttendanceIdempotentCommand.buildClockOutCanonicalPayload(emp1A, openRec.id());
        AttendanceIdempotentCommand command2 = new AttendanceIdempotentCommand(
                orgA, user1A, key2, "POST", "/api/v1/attendance/clock-out", payload2, 200, objectMapper
        );

        // Primer cierre exitoso con key1
        BusinessIdempotencyResult<AttendanceRecordResponse> result1 = idempotentExecutor.execute(
                command1,
                () -> AttendanceRecordResponse.fromDomain(clockOutUseCase1.execute(orgA, emp1A, openRec.id()))
        );
        assertThat(result1).isInstanceOf(BusinessIdempotencyResult.Proceed.class);
        assertThat(((BusinessIdempotencyResult.Proceed<AttendanceRecordResponse>) result1).response().clockOutAt())
                .isEqualTo(outTime1);

        // Segundo cierre con clave distinta key2 -> Falla porque la jornada ya está cerrada condicionalmente
        assertThatThrownBy(() -> idempotentExecutor.execute(
                command2,
                () -> AttendanceRecordResponse.fromDomain(clockOutUseCase2.execute(orgA, emp1A, openRec.id()))
        ))
        .isInstanceOf(NoOpenAttendanceRecordException.class)
        .hasMessageContaining("ya fue cerrada previamente o no se encuentra abierta");

        // Verificar en SQL Server que clock_out_at NO fue sobrescrito con outTime2
        Instant dbClockOut = jdbcTemplate.queryForObject(
                "SELECT clock_out_at FROM attendance_records WHERE organization_id = ? AND employee_id = ?",
                (rs, rowNum) -> rs.getObject(1, java.time.OffsetDateTime.class).toInstant(),
                orgA, emp1A
        );
        assertThat(dbClockOut).as("clock_out_at no debe ser sobrescrito por un segundo cierre").isEqualTo(outTime1);

        // Replay con key1 conserva la respuesta original y no altera la BD
        BusinessIdempotencyResult<AttendanceRecordResponse> replayResult = idempotentExecutor.execute(
                command1,
                () -> AttendanceRecordResponse.fromDomain(clockOutUseCase1.execute(orgA, emp1A, openRec.id()))
        );
        assertThat(replayResult).isInstanceOf(BusinessIdempotencyResult.Replay.class);
        assertThat(((BusinessIdempotencyResult.Replay<AttendanceRecordResponse>) replayResult).response().clockOutAt())
                .isEqualTo(outTime1);
    }

    @Test
    @DisplayName("11. Salida tardía que referencia jornada anterior no cierra una jornada nueva abierta")
    void lateClockOut_targetingPreviousRecord_doesNotCloseNewRecord() {
        Clock clockDay1In = Clock.fixed(Instant.parse("2026-11-06T08:00:00Z"), ZoneId.of("UTC"));
        Clock clockDay1Out = Clock.fixed(Instant.parse("2026-11-06T17:00:00Z"), ZoneId.of("UTC"));

        // Jornada 1: Entrada y salida
        AttendanceRecord shift1 = new ClockInUseCase(repository, clockDay1In).execute(orgA, emp1A);
        new ClockOutUseCase(repository, clockDay1Out).execute(orgA, emp1A, shift1.id());

        // Jornada 2: Nueva entrada al día siguiente
        Instant day2InInstant = Instant.parse("2026-11-07T08:00:00Z");
        Clock clockDay2In = Clock.fixed(day2InInstant, ZoneId.of("UTC"));
        AttendanceRecord shift2 = new ClockInUseCase(repository, clockDay2In).execute(orgA, emp1A);
        assertThat(shift2.status()).isEqualTo(AttendanceRecordStatus.ABIERTA);

        // Petición tardía de clock-out referenciando shift1 (p. ej. pestaña vieja o reintento desfasado)
        Clock clockLateOut = Clock.fixed(Instant.parse("2026-11-07T08:30:00Z"), ZoneId.of("UTC"));
        ClockOutUseCase lateClockOut = new ClockOutUseCase(repository, clockLateOut);

        assertThatThrownBy(() -> lateClockOut.execute(orgA, emp1A, shift1.id()))
                .isInstanceOf(NoOpenAttendanceRecordException.class)
                .hasMessageContaining("ya fue cerrada previamente o no se encuentra abierta");

        // Jornada 2 sigue ABIERTA y sin clock_out_at
        Optional<AttendanceRecord> shift2Fresh = repository.findById(orgA, shift2.id());
        assertThat(shift2Fresh).isPresent();
        assertThat(shift2Fresh.get().status()).isEqualTo(AttendanceRecordStatus.ABIERTA);
        assertThat(shift2Fresh.get().clockOutAt()).isNull();

        // Validar también que referenciar una jornada inexistente arroja AttendanceRecordNotFoundException
        assertThatThrownBy(() -> lateClockOut.execute(orgA, emp1A, UUID.randomUUID()))
                .isInstanceOf(AttendanceRecordNotFoundException.class);
    }

    @Test
    @DisplayName("12. Reintento idempotente de salida con misma clave y jornada repite respuesta; clave reutilizada con jornada distinta es rechazada")
    void idempotentClockOut_sameKeyAndRecordId_returnsReplay_differentRecordId_keyReused() {
        Instant inTime = Instant.parse("2026-11-07T08:00:00Z");
        AttendanceRecord shift = new ClockInUseCase(repository, Clock.fixed(inTime, ZoneId.of("UTC"))).execute(orgA, emp1A);

        UUID idemKey = UUID.randomUUID();
        Instant outTime = Instant.parse("2026-11-07T16:00:00Z");
        ClockOutUseCase clockOutUseCase = new ClockOutUseCase(repository, Clock.fixed(outTime, ZoneId.of("UTC")));

        String payloadShift1 = AttendanceIdempotentCommand.buildClockOutCanonicalPayload(emp1A, shift.id());
        AttendanceIdempotentCommand command1 = new AttendanceIdempotentCommand(
                orgA, user1A, idemKey, "POST", "/api/v1/attendance/clock-out", payloadShift1, 200, objectMapper
        );

        // Primer intento: Proceed
        BusinessIdempotencyResult<AttendanceRecordResponse> result1 = idempotentExecutor.execute(
                command1,
                () -> AttendanceRecordResponse.fromDomain(clockOutUseCase.execute(orgA, emp1A, shift.id()))
        );
        assertThat(result1).isInstanceOf(BusinessIdempotencyResult.Proceed.class);

        // Reintento idéntico con la misma clave e id de jornada: Replay
        BusinessIdempotencyResult<AttendanceRecordResponse> replayResult = idempotentExecutor.execute(
                command1,
                () -> AttendanceRecordResponse.fromDomain(clockOutUseCase.execute(orgA, emp1A, shift.id()))
        );
        assertThat(replayResult).isInstanceOf(BusinessIdempotencyResult.Replay.class);
        assertThat(((BusinessIdempotencyResult.Replay<AttendanceRecordResponse>) replayResult).response().id())
                .isEqualTo(shift.id());

        // Intento de reusar la misma clave para una jornada diferente: KeyReused
        UUID otherRecordId = UUID.randomUUID();
        String payloadOther = AttendanceIdempotentCommand.buildClockOutCanonicalPayload(emp1A, otherRecordId);
        AttendanceIdempotentCommand commandConflict = new AttendanceIdempotentCommand(
                orgA, user1A, idemKey, "POST", "/api/v1/attendance/clock-out", payloadOther, 200, objectMapper
        );

        BusinessIdempotencyResult<AttendanceRecordResponse> conflictResult = idempotentExecutor.execute(
                commandConflict,
                () -> {
                    throw new IllegalStateException("No debe ejecutarse si la clave fue reutilizada con otro payload");
                }
        );
        assertThat(conflictResult).isInstanceOf(BusinessIdempotencyResult.KeyReused.class);
    }

    @Test
    @DisplayName("13. Consulta de estado de operación idempotente respeta aislamiento por usuario y organización")
    void attendanceOperationStatus_strictIsolationBetweenUsersAndOrganizations() {
        UUID idemKey = UUID.randomUUID();
        String payload = AttendanceIdempotentCommand.buildClockInCanonicalPayload(emp1A);
        AttendanceIdempotentCommand command = new AttendanceIdempotentCommand(
                orgA, user1A, idemKey, "POST", "/api/v1/attendance/clock-in", payload, 201, objectMapper
        );

        // Ejecutar operación con user1A en orgA
        ClockInUseCase clockInUseCase = new ClockInUseCase(repository, Clock.fixed(Instant.parse("2026-11-07T08:00:00Z"), ZoneId.of("UTC")));
        idempotentExecutor.execute(command, () -> AttendanceRecordResponse.fromDomain(clockInUseCase.execute(orgA, emp1A)));

        // 1. user1A en orgA puede consultar su operación
        var opOpt = idempotencyRepository.findOperation(orgA, user1A, idemKey);
        assertThat(opOpt).isPresent();
        assertThat(opOpt.get().status()).isEqualTo("COMPLETED");

        // 2. Otro usuario en la misma organización (user2A) NO puede ver la operación
        var otherUserOpt = idempotencyRepository.findOperation(orgA, user2A, idemKey);
        assertThat(otherUserOpt).isEmpty();

        // 3. Usuario de otra organización (orgB, user1B) NO puede ver la operación
        var otherOrgOpt = idempotencyRepository.findOperation(orgB, user1B, idemKey);
        assertThat(otherOrgOpt).isEmpty();

        // 4. Clave inexistente retorna empty
        var nonExistentOpt = idempotencyRepository.findOperation(orgA, user1A, UUID.randomUUID());
        assertThat(nonExistentOpt).isEmpty();
    }

    @Test
    @DisplayName("14. Exportación de asistencia a Excel respeta aislamiento entre organizaciones, filtros y proyección horaria")
    void attendanceExcelExport_strictTenantIsolationAndFilters() throws IOException {
        GetOrganizationAttendanceRecordsUseCase queryUseCase = new GetOrganizationAttendanceRecordsUseCase(repository);
        AttendanceExcelExporter excelExporter = new AttendanceExcelExporter();
        ZoneId orgZone = ZoneId.of("America/Bogota"); // UTC-5

        // Preparar registros en orgA:
        // 1. emp1A en orgA: Jornada cerrada nocturna que cruza medianoche
        // Entrada: 2026-11-07 22:00 Bogota = 2026-11-08 03:00 UTC
        // Salida:  2026-11-08 06:30 Bogota = 2026-11-08 11:30 UTC
        Instant in1A = Instant.parse("2026-11-08T03:00:00Z");
        Instant out1A = Instant.parse("2026-11-08T11:30:00Z");
        AttendanceRecord shift1A = repository.save(AttendanceRecord.createOpen(UUID.randomUUID(), orgA, emp1A, in1A, in1A));
        repository.save(shift1A.withClockOut(out1A, out1A));

        // 2. emp2A en orgA: Jornada abierta (en curso)
        Instant in2A = Instant.parse("2026-11-08T13:00:00Z");
        repository.save(AttendanceRecord.createOpen(UUID.randomUUID(), orgA, emp2A, in2A, in2A));

        // Preparar registro en orgB para comprobar aislamiento estricto:
        Instant in1B = Instant.parse("2026-11-08T14:00:00Z");
        repository.save(AttendanceRecord.createOpen(UUID.randomUUID(), orgB, emp1B, in1B, in1B));

        // ── 1. Consulta sin filtros para orgA: solo debe traer registros de orgA ──
        List<AttendanceRecordWithEmployee> recordsOrgA = queryUseCase.execute(orgA, null, null, null, null);
        assertThat(recordsOrgA).hasSize(2);
        assertThat(recordsOrgA).allMatch(r -> r.organizationId().equals(orgA));
        assertThat(recordsOrgA).noneMatch(r -> r.employeeId().equals(emp1B));

        // ── 2. Consulta con filtro de estado CERRADA en orgA ──
        List<AttendanceRecordWithEmployee> closedOrgA = queryUseCase.execute(orgA, null, null, null, AttendanceRecordStatus.CERRADA);
        assertThat(closedOrgA).hasSize(1);
        assertThat(closedOrgA.get(0).employeeId()).isEqualTo(emp1A);
        assertThat(closedOrgA.get(0).status()).isEqualTo(AttendanceRecordStatus.CERRADA);

        // ── 3. Consulta con filtro de colaborador emp2A en orgA ──
        List<AttendanceRecordWithEmployee> emp2Only = queryUseCase.execute(orgA, emp2A, null, null, null);
        assertThat(emp2Only).hasSize(1);
        assertThat(emp2Only.get(0).employeeId()).isEqualTo(emp2A);
        assertThat(emp2Only.get(0).status()).isEqualTo(AttendanceRecordStatus.ABIERTA);

        // ── 4. Generación y verificación del libro Excel exportado para orgA ──
        byte[] excelBytes = excelExporter.exportAttendanceRecords(
                "Organización Prueba A",
                orgZone,
                "Filtros de prueba",
                recordsOrgA
        );
        assertThat(excelBytes).isNotEmpty();

        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(excelBytes))) {
            Sheet sheet = workbook.getSheet("Registros de Asistencia");
            assertThat(sheet).isNotNull();

            // Encabezado de organización y zona
            assertThat(sheet.getRow(1).getCell(0).getStringCellValue()).contains("Organización Prueba A");
            assertThat(sheet.getRow(2).getCell(0).getStringCellValue()).contains("America/Bogota");

            // Solo 2 filas de datos (filas 7 y 8) + encabezados; ningún registro de orgB
            assertThat(sheet.getRow(7)).isNotNull();
            assertThat(sheet.getRow(8)).isNotNull();
            assertThat(sheet.getRow(9)).isNull();

            // Verificación emp1A (Cerrada, nocturna, cruza medianoche)
            var rowClosed = (sheet.getRow(7).getCell(7).getStringCellValue().equals("CERRADA")) ? sheet.getRow(7) : sheet.getRow(8);
            assertThat(rowClosed.getCell(2).getStringCellValue()).isEqualTo("07/11/2026");
            assertThat(rowClosed.getCell(3).getStringCellValue()).isEqualTo("22:00");
            assertThat(rowClosed.getCell(4).getStringCellValue()).isEqualTo("08/11/2026");
            assertThat(rowClosed.getCell(5).getStringCellValue()).isEqualTo("06:30");
            assertThat(rowClosed.getCell(6).getStringCellValue()).isEqualTo("Sí (+1 día)");
            assertThat(rowClosed.getCell(7).getStringCellValue()).isEqualTo("CERRADA");
            assertThat(rowClosed.getCell(8).getStringCellValue()).isEqualTo("8h 30m");

            // Verificación emp2A (Abierta, en curso, sin salida inventada)
            var rowOpen = (sheet.getRow(7).getCell(7).getStringCellValue().equals("ABIERTA")) ? sheet.getRow(7) : sheet.getRow(8);
            assertThat(rowOpen.getCell(4).getStringCellValue()).isEqualTo("—");
            assertThat(rowOpen.getCell(5).getStringCellValue()).isEqualTo("—");
            assertThat(rowOpen.getCell(6).getStringCellValue()).isEqualTo("—");
            assertThat(rowOpen.getCell(7).getStringCellValue()).isEqualTo("ABIERTA");
            assertThat(rowOpen.getCell(8).getStringCellValue()).isEqualTo("En curso");
        }
    }

    @Test
    @DisplayName("15. Solicitudes de corrección: propiedad de registro, aislamiento, concurrencia y no mutación de jornada")
    void attendanceCorrectionRequests_fullCycleAndInvariants() {
        JdbcAttendanceCorrectionRequestRepository correctionRepo = new JdbcAttendanceCorrectionRequestRepository(jdbcTemplate);
        CreateAttendanceCorrectionRequestUseCase createUseCase = new CreateAttendanceCorrectionRequestUseCase(
                correctionRepo, repository, null, null, Clock.systemUTC()
        );
        ReviewAttendanceCorrectionRequestUseCase reviewUseCase = new ReviewAttendanceCorrectionRequestUseCase(
                correctionRepo, Clock.systemUTC()
        );
        GetMyAttendanceCorrectionRequestsUseCase getMyUseCase = new GetMyAttendanceCorrectionRequestsUseCase(correctionRepo);
        GetOrganizationAttendanceCorrectionRequestsUseCase getOrgUseCase = new GetOrganizationAttendanceCorrectionRequestsUseCase(correctionRepo);

        // Crear una jornada para emp1A en orgA
        Instant originalClockIn = Instant.parse("2026-11-08T08:00:00Z");
        Instant originalClockOut = Instant.parse("2026-11-08T17:00:00Z");
        AttendanceRecord shift1A = repository.save(AttendanceRecord.createOpen(UUID.randomUUID(), orgA, emp1A, originalClockIn, originalClockIn));
        shift1A = repository.save(shift1A.withClockOut(originalClockOut, originalClockOut));

        // Crear una jornada para emp1B en orgB
        Instant in1B = Instant.parse("2026-11-08T09:00:00Z");
        AttendanceRecord shift1B = repository.save(AttendanceRecord.createOpen(UUID.randomUUID(), orgB, emp1B, in1B, in1B));

        // ── 1. Propiedad del registro: emp1A no puede solicitar corrección sobre shift1B (otra org) ni otro emp ──
        final UUID shift1BId = shift1B.id();
        assertThatThrownBy(() -> createUseCase.execute(
                orgA, emp1A, shift1BId, AttendanceCorrectionTargetField.ENTRADA, null, "Error", user1A
        )).isInstanceOf(com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotFoundException.class);

        // Crear una jornada para emp2A en orgA y comprobar que emp1A no puede solicitar revisión sobre ella
        AttendanceRecord shift2A = repository.save(AttendanceRecord.createOpen(UUID.randomUUID(), orgA, emp2A, in1B, in1B));
        final UUID shift2AId = shift2A.id();
        assertThatThrownBy(() -> createUseCase.execute(
                orgA, emp1A, shift2AId, AttendanceCorrectionTargetField.ENTRADA, null, "Error", user1A
        )).isInstanceOf(AttendanceRecordNotOwnedException.class)
          .hasMessageContaining("no le pertenece");

        // ── 2. Creación exitosa de solicitud para emp1A en orgA ──
        Instant proposedIn = Instant.parse("2026-11-08T07:45:00Z");
        AttendanceCorrectionRequest req1 = createUseCase.execute(
                orgA, emp1A, shift1A.id(), AttendanceCorrectionTargetField.ENTRADA, proposedIn, "Marcación tardía por reloj biométrico", user1A
        );
        assertThat(req1).isNotNull();
        assertThat(req1.status()).isEqualTo(AttendanceCorrectionRequestStatus.PENDIENTE);
        assertThat(req1.proposedDateTime()).isEqualTo(proposedIn);

        // ── 3. Concurrencia / Duplicados: no se permite una 2da solicitud PENDIENTE para el mismo campo ──
        final UUID shift1AId = shift1A.id();
        assertThatThrownBy(() -> createUseCase.execute(
                orgA, emp1A, shift1AId, AttendanceCorrectionTargetField.ENTRADA, null, "Segundo intento", user1A
        )).isInstanceOf(AttendanceCorrectionRequestConflictException.class)
          .hasMessageContaining("Ya existe una solicitud pendiente");

        // Sí se permite una solicitud pendiente para el OTRO campo (SALIDA)
        AttendanceCorrectionRequest reqOut = createUseCase.execute(
                orgA, emp1A, shift1A.id(), AttendanceCorrectionTargetField.SALIDA, null, "Revisar salida", user1A
        );
        assertThat(reqOut).isNotNull();

        // ── 4. Consulta personal (getMyRequests) y de organización (getOrgRequests) con aislamiento ──
        var myRequests = getMyUseCase.execute(orgA, emp1A);
        assertThat(myRequests).hasSize(2);
        assertThat(myRequests).allMatch(r -> r.employeeId().equals(emp1A));

        var orgARequests = getOrgUseCase.execute(orgA, null, AttendanceCorrectionRequestStatus.PENDIENTE);
        assertThat(orgARequests).hasSize(2);

        // En orgB no debe existir ninguna solicitud
        var orgBRequests = getOrgUseCase.execute(orgB, null, null);
        assertThat(orgBRequests).isEmpty();

        // ── 5. Revisión y Regla de No Mutación de la Jornada (RN) ──
        AttendanceCorrectionRequest reviewed = reviewUseCase.execute(
                orgA, req1.id(), userAdminA, true, "Revisado y verificado"
        );
        assertThat(reviewed.status()).isEqualTo(AttendanceCorrectionRequestStatus.REVISADA);
        assertThat(reviewed.reviewedByUserId()).isEqualTo(userAdminA);
        assertThat(reviewed.reviewComment()).isEqualTo("Revisado y verificado");

        // Invariante crucial: el registro de asistencia subyacente NO muta sus instantes de entrada/salida
        AttendanceRecord shiftAfterReview = repository.findById(orgA, shift1A.id()).orElseThrow();
        assertThat(shiftAfterReview.clockInAt()).isEqualTo(originalClockIn);
        assertThat(shiftAfterReview.clockOutAt()).isEqualTo(originalClockOut);
        assertThat(shiftAfterReview.status()).isEqualTo(AttendanceRecordStatus.CERRADA);

        // ── 6. Transición de estado terminal: no se puede volver a revisar o rechazar ──
        final UUID req1Id = req1.id();
        assertThatThrownBy(() -> reviewUseCase.execute(
                orgA, req1Id, userAdminA, false, "Intento rechazar lo ya revisado"
        )).isInstanceOf(AttendanceCorrectionRequestConflictException.class)
          .hasMessageContaining("ya fue procesada");

        // Rechazo del segundo requerimiento (reqOut)
        AttendanceCorrectionRequest rejected = reviewUseCase.execute(
                orgA, reqOut.id(), userAdminA, false, "Salida coincide con torniquete"
        );
        assertThat(rejected.status()).isEqualTo(AttendanceCorrectionRequestStatus.RECHAZADA);
        assertThat(rejected.reviewComment()).isEqualTo("Salida coincide con torniquete");
    }

    @Test
    @DisplayName("16. Aplicación autorizada de correcciones: mutación atómica, preservación inmutable del original, cierre coherente de jornada abierta, auditoría e idempotencia")
    void attendanceCorrectionApplication_fullIntegrationCycle() {
        JdbcAttendanceCorrectionRequestRepository correctionRepo = new JdbcAttendanceCorrectionRequestRepository(jdbcTemplate);
        JdbcAttendanceRecordCorrectionLogRepository logRepo = new JdbcAttendanceRecordCorrectionLogRepository(jdbcTemplate);

        Instant fixedNow = Instant.parse("2026-11-08T18:00:00Z");
        Clock fixedClock = Clock.fixed(fixedNow, ZoneOffset.UTC);

        ApplyAttendanceCorrectionUseCase applyUseCase = new ApplyAttendanceCorrectionUseCase(
                correctionRepo, repository, logRepo, fixedClock
        );
        GetAttendanceRecordCorrectionHistoryUseCase historyUseCase = new GetAttendanceRecordCorrectionHistoryUseCase(
                repository, logRepo
        );

        // ── 1. Crear una jornada cerrada inicial para emp1A en orgA: 08:30 a 17:00 ──
        Instant origIn = Instant.parse("2026-11-08T08:30:00Z");
        Instant origOut = Instant.parse("2026-11-08T17:00:00Z");
        AttendanceRecord shift1 = repository.save(AttendanceRecord.createOpen(UUID.randomUUID(), orgA, emp1A, origIn, origIn));
        shift1 = repository.save(shift1.withClockOut(origOut, origOut));

        // ── 2. Crear solicitud de corrección de ENTRADA por parte del colaborador user1A: 08:00 ──
        Instant proposedIn = Instant.parse("2026-11-08T08:00:00Z");
        AttendanceCorrectionRequest req1 = AttendanceCorrectionRequest.createPending(
                UUID.randomUUID(), orgA, emp1A, shift1.id(), AttendanceCorrectionTargetField.ENTRADA,
                proposedIn, "Llegué 08:00 pero el lector no reconoció la tarjeta", user1A, origOut
        );
        correctionRepo.save(req1);

        // ── 3. Regla: Un supervisor no puede auto-aplicarse correcciones ──
        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand selfApplyCommand =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgA, req1.id(), user1A, emp1A,
                        AttendanceCorrectionTargetField.ENTRADA, proposedIn, "Auto aprobación",
                        shift1.lockVersion(), req1.lockVersion()
                );
        assertThatThrownBy(() -> applyUseCase.execute(selfApplyCommand))
                .isInstanceOf(SelfCorrectionApplicationForbiddenException.class)
                .hasMessageContaining("no puede aplicar correcciones sobre su propia solicitud");

        // ── 4. Aplicación formal por parte del administrador userAdminA ──
        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand applyCmd1 =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgA, req1.id(), userAdminA, null,
                        AttendanceCorrectionTargetField.ENTRADA, proposedIn, "Verificado con bitácora de portería",
                        shift1.lockVersion(), req1.lockVersion()
                );
        applyUseCase.execute(applyCmd1);

        // Verificar en base de datos:
        // Jornada actualizada con clock_in_at = 08:00, original_clock_in_at = 08:30, is_corrected = true
        AttendanceRecord recordAfterApply1 = repository.findById(orgA, shift1.id()).orElseThrow();
        assertThat(recordAfterApply1.clockInAt()).isEqualTo(proposedIn);
        assertThat(recordAfterApply1.originalClockInAt()).isEqualTo(origIn);
        assertThat(recordAfterApply1.originalClockOutAt()).isNull();
        assertThat(recordAfterApply1.isCorrected()).isTrue();
        assertThat(recordAfterApply1.lockVersion()).isEqualTo(2L);

        // Solicitud en estado APLICADA
        AttendanceCorrectionRequest reqAfterApply1 = correctionRepo.findById(orgA, req1.id()).orElseThrow();
        assertThat(reqAfterApply1.status()).isEqualTo(AttendanceCorrectionRequestStatus.APLICADA);
        assertThat(reqAfterApply1.reviewedByUserId()).isEqualTo(userAdminA);
        assertThat(reqAfterApply1.reviewComment()).isEqualTo("Verificado con bitácora de portería");

        // Historial inmutable contiene la entrada
        List<AttendanceRecordCorrectionLog> history1 = historyUseCase.execute(orgA, shift1.id(), null, true);
        assertThat(history1).hasSize(1);
        assertThat(history1.get(0).targetField()).isEqualTo(AttendanceCorrectionTargetField.ENTRADA);
        assertThat(history1.get(0).previousValue()).isEqualTo(origIn);
        assertThat(history1.get(0).newValue()).isEqualTo(proposedIn);
        assertThat(history1.get(0).appliedByUserId()).isEqualTo(userAdminA);

        // ── 5. Segunda corrección sobre la misma jornada: Preservación del original ──
        Instant secondCorrectedIn = Instant.parse("2026-11-08T07:55:00Z");
        AttendanceCorrectionRequest req2 = AttendanceCorrectionRequest.createPending(
                UUID.randomUUID(), orgA, emp1A, shift1.id(), AttendanceCorrectionTargetField.ENTRADA,
                secondCorrectedIn, "Ajuste adicional de minutos", user1A, fixedNow.minusSeconds(100)
        );
        correctionRepo.save(req2);

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand applyCmd2 =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgA, req2.id(), userAdminA, null,
                        AttendanceCorrectionTargetField.ENTRADA, secondCorrectedIn, "Segundo ajuste verificado",
                        recordAfterApply1.lockVersion(), req2.lockVersion()
                );
        applyUseCase.execute(applyCmd2);

        AttendanceRecord recordAfterApply2 = repository.findById(orgA, shift1.id()).orElseThrow();
        assertThat(recordAfterApply2.clockInAt()).isEqualTo(secondCorrectedIn);
        // INVARIANTE: original_clock_in_at SIGUE SIENDO el valor pre-corrección inicial (08:30)
        assertThat(recordAfterApply2.originalClockInAt()).isEqualTo(origIn);
        assertThat(recordAfterApply2.lockVersion()).isEqualTo(3L);

        List<AttendanceRecordCorrectionLog> history2 = historyUseCase.execute(orgA, shift1.id(), emp1A, false);
        assertThat(history2).hasSize(2);

        // ── 6. Jornada ABIERTA: corregir la SALIDA cierra coherentemente la jornada ──
        Instant openIn = Instant.parse("2026-11-08T09:00:00Z");
        AttendanceRecord openRecord = repository.save(AttendanceRecord.createOpen(UUID.randomUUID(), orgA, emp2A, openIn, openIn));
        assertThat(openRecord.status()).isEqualTo(AttendanceRecordStatus.ABIERTA);
        assertThat(openRecord.clockOutAt()).isNull();

        Instant outTime = Instant.parse("2026-11-08T18:00:00Z");
        AttendanceCorrectionRequest reqOpen = AttendanceCorrectionRequest.createPending(
                UUID.randomUUID(), orgA, emp2A, openRecord.id(), AttendanceCorrectionTargetField.SALIDA,
                outTime, "Olvidé marcar la salida", user2A, fixedNow.minusSeconds(50)
        );
        correctionRepo.save(reqOpen);

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand applyOpenCmd =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgA, reqOpen.id(), userAdminA, null,
                        AttendanceCorrectionTargetField.SALIDA, outTime, "Cierre formal de jornada abierta",
                        openRecord.lockVersion(), reqOpen.lockVersion()
                );
        applyUseCase.execute(applyOpenCmd);

        AttendanceRecord recordClosed = repository.findById(orgA, openRecord.id()).orElseThrow();
        assertThat(recordClosed.status()).isEqualTo(AttendanceRecordStatus.CERRADA);
        assertThat(recordClosed.clockOutAt()).isEqualTo(outTime);
        assertThat(recordClosed.originalClockOutAt()).isNull();
        assertThat(recordClosed.isCorrected()).isTrue();

        // No quedan jornadas abiertas para emp2A
        assertThat(repository.findOpenByEmployee(orgA, emp2A)).isEmpty();
    }

    @Test
    @DisplayName("17. Coordinación entre salida normal y corrección de entrada: versiones compartidas, no reapertura, prevención de cronología inválida y preservación de reintentos idempotentes")
    void clockOutAndEntryCorrectionCoordination_invariants() {
        JdbcAttendanceCorrectionRequestRepository correctionRepo = new JdbcAttendanceCorrectionRequestRepository(jdbcTemplate);
        JdbcAttendanceRecordCorrectionLogRepository logRepo = new JdbcAttendanceRecordCorrectionLogRepository(jdbcTemplate);

        Instant initialIn = Instant.parse("2026-11-08T08:00:00Z");
        Instant correctedIn = Instant.parse("2026-11-08T08:30:00Z");
        Instant normalOut = Instant.parse("2026-11-08T17:00:00Z");
        Clock fixedClockNow = Clock.fixed(Instant.parse("2026-11-08T19:00:00Z"), ZoneOffset.UTC);

        ApplyAttendanceCorrectionUseCase applyUseCase = new ApplyAttendanceCorrectionUseCase(
                correctionRepo, repository, logRepo, fixedClockNow
        );
        ClockOutUseCase clockOutUseCase = new ClockOutUseCase(
                repository, Clock.fixed(normalOut, ZoneOffset.UTC)
        );

        // ── 1. Crear una jornada ABIERTA inicial (08:00, lockVersion = 0) ──
        AttendanceRecord openRecord = repository.save(
                AttendanceRecord.createOpen(UUID.randomUUID(), orgA, emp1A, initialIn, initialIn)
        );
        assertThat(openRecord.lockVersion()).isEqualTo(0L);
        assertThat(openRecord.status()).isEqualTo(AttendanceRecordStatus.ABIERTA);

        // ── 2. Crear y aplicar corrección de ENTRADA (08:00 -> 08:30, lockVersion pasa a 1) ──
        AttendanceCorrectionRequest reqEntry = AttendanceCorrectionRequest.createPending(
                UUID.randomUUID(), orgA, emp1A, openRecord.id(), AttendanceCorrectionTargetField.ENTRADA,
                correctedIn, "Llegada demorada por transporte", user1A, initialIn.plusSeconds(3600)
        );
        correctionRepo.save(reqEntry);

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand applyCmd =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgA, reqEntry.id(), userAdminA, null,
                        AttendanceCorrectionTargetField.ENTRADA, correctedIn, "Aprobado",
                        openRecord.lockVersion(), reqEntry.lockVersion()
                );
        applyUseCase.execute(applyCmd);

        AttendanceRecord recordAfterCorrection = repository.findById(orgA, openRecord.id()).orElseThrow();
        assertThat(recordAfterCorrection.clockInAt()).isEqualTo(correctedIn);
        assertThat(recordAfterCorrection.originalClockInAt()).isEqualTo(initialIn);
        assertThat(recordAfterCorrection.lockVersion()).isEqualTo(1L);
        assertThat(recordAfterCorrection.status()).isEqualTo(AttendanceRecordStatus.ABIERTA);

        // ── 3. Salida normal concurrente o posterior sobre la jornada con entrada corregida ──
        // Debe leer la entrada actualizada (08:30), cerrar la jornada (17:00), e incrementar lockVersion a 2
        AttendanceRecord closedRecord = clockOutUseCase.execute(orgA, emp1A, openRecord.id());
        assertThat(closedRecord.status()).isEqualTo(AttendanceRecordStatus.CERRADA);
        assertThat(closedRecord.clockOutAt()).isEqualTo(normalOut);
        assertThat(closedRecord.clockInAt()).isEqualTo(correctedIn);
        assertThat(closedRecord.lockVersion()).isEqualTo(2L);

        AttendanceRecord dbRecordAfterClose = repository.findById(orgA, openRecord.id()).orElseThrow();
        assertThat(dbRecordAfterClose.status()).isEqualTo(AttendanceRecordStatus.CERRADA);
        assertThat(dbRecordAfterClose.clockOutAt()).isEqualTo(normalOut);
        assertThat(dbRecordAfterClose.lockVersion()).isEqualTo(2L);

        // ── 4. Intento desactualizado de aplicar corrección sobre la jornada ya cerrada:
        // Una corrección preparada antes del cierre normal (con expectedRecordLockVersion = 1) debe ser rechazada (409)
        // La jornada NO debe reabrirse ni perder su clock_out_at
        AttendanceCorrectionRequest staleReq = AttendanceCorrectionRequest.createPending(
                UUID.randomUUID(), orgA, emp1A, openRecord.id(), AttendanceCorrectionTargetField.ENTRADA,
                Instant.parse("2026-11-08T08:15:00Z"), "Intento tardío", user1A, initialIn.plusSeconds(7200)
        );
        correctionRepo.save(staleReq);

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand staleApplyCmd =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgA, staleReq.id(), userAdminA, null,
                        AttendanceCorrectionTargetField.ENTRADA, Instant.parse("2026-11-08T08:15:00Z"), "Stale apply",
                        1L, staleReq.lockVersion() // Usa versión 1 desactualizada (la actual es 2)
                );
        assertThatThrownBy(() -> applyUseCase.execute(staleApplyCmd))
                .isInstanceOf(AttendanceRecordConflictException.class)
                .hasMessageContaining("El registro de asistencia ha sido modificado concurrentemente");

        // Verificar que la salida normal NO se perdió y la jornada sigue cerrada
        AttendanceRecord intactRecord = repository.findById(orgA, openRecord.id()).orElseThrow();
        assertThat(intactRecord.status()).isEqualTo(AttendanceRecordStatus.CERRADA);
        assertThat(intactRecord.clockOutAt()).isEqualTo(normalOut);
        assertThat(intactRecord.lockVersion()).isEqualTo(2L);

        // ── 5. Prevención de cronología inválida: Salida normal con hora anterior a entrada corregida ──
        AttendanceRecord openRecord2 = repository.save(
                AttendanceRecord.createOpen(UUID.randomUUID(), orgA, emp2A, initialIn, initialIn)
        );
        Instant pushedAheadIn = Instant.parse("2026-11-08T10:00:00Z");
        AttendanceCorrectionRequest reqPushedAhead = AttendanceCorrectionRequest.createPending(
                UUID.randomUUID(), orgA, emp2A, openRecord2.id(), AttendanceCorrectionTargetField.ENTRADA,
                pushedAheadIn, "Ajuste de hora de ingreso", user2A, initialIn.plusSeconds(3600)
        );
        correctionRepo.save(reqPushedAhead);

        applyUseCase.execute(new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                orgA, reqPushedAhead.id(), userAdminA, null,
                AttendanceCorrectionTargetField.ENTRADA, pushedAheadIn, "Entrada a las 10:00",
                openRecord2.lockVersion(), reqPushedAhead.lockVersion()
        ));

        // Intentar salida a las 09:30 (anterior a la entrada corregida de las 10:00)
        ClockOutUseCase invalidClockOutUseCase = new ClockOutUseCase(
                repository, Clock.fixed(Instant.parse("2026-11-08T09:30:00Z"), ZoneOffset.UTC)
        );
        assertThatThrownBy(() -> invalidClockOutUseCase.execute(orgA, emp2A, openRecord2.id()))
                .isInstanceOf(AttendanceRecordChronologyException.class)
                .hasMessageContaining("no puede ser anterior a la hora de entrada");

        // Verificar en DB que la jornada 2 sigue abierta y no se guardó cronología inválida
        AttendanceRecord dbRecord2 = repository.findById(orgA, openRecord2.id()).orElseThrow();
        assertThat(dbRecord2.status()).isEqualTo(AttendanceRecordStatus.ABIERTA);
        assertThat(dbRecord2.clockOutAt()).isNull();

        // ── 6. Preservación de reintentos idempotentes para salida ──
        // Para la jornada cerrada exitosamente (dbRecordAfterClose):
        UUID idemKey = UUID.randomUUID();
        String payload = AttendanceIdempotentCommand.buildClockOutCanonicalPayload(emp1A, openRecord.id());

        AttendanceIdempotentCommand command = new AttendanceIdempotentCommand(
                orgA, user1A, idemKey, "POST", "/api/v1/attendance/clock-out", payload, 200, objectMapper
        );

        // Primer intento registrado en idempotencia
        BusinessIdempotencyResult<AttendanceRecordResponse> firstAttempt = idempotentExecutor.execute(
                command,
                () -> AttendanceRecordResponse.fromDomain(dbRecordAfterClose)
        );
        assertThat(firstAttempt).isInstanceOf(BusinessIdempotencyResult.Proceed.class);

        // Reintento idéntico con la misma clave debe devolver REPLAY sin alterar versión ni BD
        BusinessIdempotencyResult<AttendanceRecordResponse> replayAttempt = idempotentExecutor.execute(
                command,
                () -> {
                    throw new AssertionError("La operación no debe reejecutarse en un replay");
                }
        );
        assertThat(replayAttempt).isInstanceOf(BusinessIdempotencyResult.Replay.class);
        AttendanceRecordResponse replayResponse = ((BusinessIdempotencyResult.Replay<AttendanceRecordResponse>) replayAttempt).response();
        assertThat(replayResponse.id()).isEqualTo(openRecord.id());
        assertThat(replayResponse.status()).isEqualTo("CERRADA");
        assertThat(replayResponse.clockOutAt()).isEqualTo(normalOut.toString());
    }

    @Test
    @DisplayName("18. Notificaciones de corrección al colaborador: destinatario único, separación de eventos (REVISADA, RECHAZADA, APLICADA), deduplicación, rollback y aislamiento multiempresa")
    void attendanceCorrectionNotifications_recipient_eventSeparation_dedup_rollback_and_isolation() {
        JdbcAttendanceCorrectionRequestRepository correctionRepo = new JdbcAttendanceCorrectionRequestRepository(jdbcTemplate);
        JdbcAttendanceRecordCorrectionLogRepository logRepo = new JdbcAttendanceRecordCorrectionLogRepository(jdbcTemplate);
        JdbcInternalNotificationRepository notifRepo = new JdbcInternalNotificationRepository(jdbcTemplate);

        Instant fixedNow = Instant.parse("2026-11-08T18:00:00Z");
        Clock fixedClock = Clock.fixed(fixedNow, ZoneOffset.UTC);

        // Crear casos de uso con soporte transaccional de notificaciones
        // Se envuelven con ProxyFactory + TransactionInterceptor para verificar rollback atómico
        DataSourceTransactionManager txManager = new DataSourceTransactionManager(jdbcTemplate.getDataSource());
        TransactionInterceptor txInterceptor = new TransactionInterceptor(txManager, new AnnotationTransactionAttributeSource());

        ReviewAttendanceCorrectionRequestUseCase rawReviewUseCase = new ReviewAttendanceCorrectionRequestUseCase(
                correctionRepo, notifRepo, fixedClock
        );
        ProxyFactory reviewProxyFactory = new ProxyFactory(rawReviewUseCase);
        reviewProxyFactory.addAdvice(txInterceptor);
        ReviewAttendanceCorrectionRequestUseCase reviewUseCase = (ReviewAttendanceCorrectionRequestUseCase) reviewProxyFactory.getProxy();

        ApplyAttendanceCorrectionUseCase rawApplyUseCase = new ApplyAttendanceCorrectionUseCase(
                correctionRepo, repository, logRepo, notifRepo, fixedClock
        );
        ProxyFactory applyProxyFactory = new ProxyFactory(rawApplyUseCase);
        applyProxyFactory.addAdvice(txInterceptor);
        ApplyAttendanceCorrectionUseCase applyUseCase = (ApplyAttendanceCorrectionUseCase) applyProxyFactory.getProxy();

        // ── 1. Preparar jornada y solicitud para emp1A en orgA ──
        Instant shiftIn = Instant.parse("2026-11-08T08:00:00Z");
        AttendanceRecord record1 = repository.save(
                AttendanceRecord.createOpen(UUID.randomUUID(), orgA, emp1A, shiftIn, shiftIn)
        );

        String privateReason = "Cita médica privada y tráfico extraordinario";
        Instant proposedIn = Instant.parse("2026-11-08T08:30:00Z");
        AttendanceCorrectionRequest req1 = AttendanceCorrectionRequest.createPending(
                UUID.randomUUID(), orgA, emp1A, record1.id(), AttendanceCorrectionTargetField.ENTRADA,
                proposedIn, privateReason, user1A, shiftIn.plusSeconds(1800)
        );
        correctionRepo.save(req1);

        // ── 2. Evento 1: Marcar como REVISADA por supervisor ──
        String reviewerComment = "Cotejado con supervisor de turno";
        reviewUseCase.execute(orgA, req1.id(), userAdminA, true, reviewerComment);

        // Verificar notificación para emp1A:
        List<InternalNotification> notifsEmp1A = notifRepo.findByRecipient(orgA, null, emp1A, false);
        assertThat(notifsEmp1A).hasSize(1);
        InternalNotification notifReviewed = notifsEmp1A.get(0);
        assertThat(notifReviewed.type()).isEqualTo(NotificationType.SOLICITUD_CORRECCION_ASISTENCIA_REVISADA);
        assertThat(notifReviewed.recipientEmployeeId()).isEqualTo(emp1A);
        assertThat(notifReviewed.organizationId()).isEqualTo(orgA);
        assertThat(notifReviewed.referenceId()).isEqualTo(req1.id());
        assertThat(notifReviewed.title()).isEqualTo("Solicitud de revisión revisada");
        // Distingue claramente: REVISADA no modificó la marcación
        assertThat(notifReviewed.message()).contains("revisada por un responsable");
        // Privacidad estricta: NO contiene motivo privado ni comentario del responsable
        assertThat(notifReviewed.message()).doesNotContain(privateReason);
        assertThat(notifReviewed.message()).doesNotContain(reviewerComment);

        // Destinatario único: emp2A y colaboradores de orgB NO tienen notificaciones
        assertThat(notifRepo.findByRecipient(orgA, null, emp2A, false)).isEmpty();
        assertThat(notifRepo.findByRecipient(orgB, null, emp1B, false)).isEmpty();

        // ── 3. Evento 2: Misma solicitud req1 pasa a APLICADA ──
        // La migración V33 y el repositorio deben permitir que la misma solicitud genere APLICADA sin colisión
        applyUseCase.execute(new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                orgA, req1.id(), userAdminA, null,
                AttendanceCorrectionTargetField.ENTRADA, proposedIn, "Aplicación autorizada formal",
                record1.lockVersion(), 1L // versión de req1 tras ser REVISADA es 1
        ));

        // emp1A ahora tiene 2 notificaciones para req1: una REVISADA y una APLICADA
        List<InternalNotification> notifsAfterApply = notifRepo.findByRecipient(orgA, null, emp1A, false);
        assertThat(notifsAfterApply).hasSize(2);

        InternalNotification notifApplied = notifsAfterApply.stream()
                .filter(n -> n.type() == NotificationType.SOLICITUD_CORRECCION_ASISTENCIA_APLICADA)
                .findFirst().orElseThrow();
        assertThat(notifApplied.title()).isEqualTo("Corrección de asistencia aplicada");
        assertThat(notifApplied.message()).contains("Se ha aplicado una corrección efectiva a tu marcación");
        assertThat(notifApplied.message()).doesNotContain("Aplicación autorizada formal");
        assertThat(notifApplied.message()).doesNotContain(privateReason);

        // ── 4. Deduplicación ante reintentos idempotentes ──
        // Reintentar guardar la misma notificación de APLICADA no genera duplicados
        notifRepo.saveAllIdempotent(List.of(notifApplied));
        assertThat(notifRepo.findByRecipient(orgA, null, emp1A, false)).hasSize(2);

        // ── 5. Evento 3: Solicitud RECHAZADA ──
        // Cerrar record1 para emp1A antes de crear una nueva jornada
        repository.save(record1.withClockOut(shiftIn.plusSeconds(32400), shiftIn.plusSeconds(32400)));

        AttendanceRecord record2 = repository.save(
                AttendanceRecord.createOpen(UUID.randomUUID(), orgA, emp1A, shiftIn.plusSeconds(86400), shiftIn.plusSeconds(86400))
        );
        AttendanceCorrectionRequest req2 = AttendanceCorrectionRequest.createPending(
                UUID.randomUUID(), orgA, emp1A, record2.id(), AttendanceCorrectionTargetField.SALIDA,
                null, "Motivo confidencial", user1A, shiftIn.plusSeconds(90000)
        );
        correctionRepo.save(req2);

        reviewUseCase.execute(orgA, req2.id(), userAdminA, false, "Comentario interno de rechazo");

        List<InternalNotification> notifsWithRejection = notifRepo.findByRecipient(orgA, null, emp1A, false);
        assertThat(notifsWithRejection).hasSize(3);
        InternalNotification notifRejected = notifsWithRejection.stream()
                .filter(n -> n.type() == NotificationType.SOLICITUD_CORRECCION_ASISTENCIA_RECHAZADA)
                .findFirst().orElseThrow();
        assertThat(notifRejected.title()).isEqualTo("Solicitud de revisión rechazada");
        assertThat(notifRejected.message()).contains("rechazada");
        assertThat(notifRejected.message()).doesNotContain("Motivo confidencial");
        assertThat(notifRejected.message()).doesNotContain("Comentario interno de rechazo");

        // ── 6. Rollback atómico: un fallo en la transacción no debe dejar notificación huérfana ──
        AttendanceRecord record3 = repository.save(
                AttendanceRecord.createOpen(UUID.randomUUID(), orgA, emp2A, shiftIn, shiftIn)
        );
        AttendanceCorrectionRequest req3 = AttendanceCorrectionRequest.createPending(
                UUID.randomUUID(), orgA, emp2A, record3.id(), AttendanceCorrectionTargetField.ENTRADA,
                null, "Ajuste", user2A, shiftIn.plusSeconds(1800)
        );
        correctionRepo.save(req3);

        int countBeforeFail = notifRepo.findByRecipient(orgA, null, emp2A, false).size();
        assertThat(countBeforeFail).isEqualTo(0);

        // Intentar aplicar corrección con versión desactualizada para forzar AttendanceRecordConflictException
        assertThatThrownBy(() -> applyUseCase.execute(new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                orgA, req3.id(), userAdminA, null,
                AttendanceCorrectionTargetField.ENTRADA, proposedIn, "Motivo válido",
                999L, req3.lockVersion() // lockVersion inexistente provoca conflicto
        ))).isInstanceOf(AttendanceRecordConflictException.class);

        // Verificar que no se guardó ninguna notificación para emp2A
        assertThat(notifRepo.findByRecipient(orgA, null, emp2A, false)).isEmpty();

        // ── 7. Aislamiento multiempresa estricto ──
        // orgB no ve notificaciones de orgA aunque consulte con emp1A
        assertThat(notifRepo.findByRecipient(orgB, null, emp1A, false)).isEmpty();
    }

    @Test
    @DisplayName("19. Reporte operativo de horas por colaborador: límites de rango local, nocturnas que cruzan medianoche, separación de abiertas, correcciones efectivas, coincidencia con Excel y aislamiento multiempresa")
    void attendanceHoursReport_boundaries_nightShifts_openShifts_and_excelMatching() throws Exception {
        GetAttendanceHoursReportUseCase reportUseCase = new GetAttendanceHoursReportUseCase(repository);
        AttendanceExcelExporter excelExporter = new AttendanceExcelExporter();

        ZoneId zoneBogota = ZoneId.of("America/Bogota"); // UTC-5
        LocalDate startDate = LocalDate.of(2026, 11, 2); // Lunes
        LocalDate endDate = LocalDate.of(2026, 11, 8);   // Domingo

        // ── 1. Preparar jornadas en orgA ──
        // Jornada 1 (emp1A): Nocturna que inicia el domingo 01/11 a las 22:00 Bogota (03:00Z del 02/11)
        // y finaliza el lunes 02/11 a las 06:00 Bogota (11:00Z del 02/11).
        // Rango inicia el 02/11 a las 00:00 Bogota (05:00Z).
        // Intersección con rango: 05:00Z a 11:00Z = 6 horas (21,600s).
        Instant shift1In = Instant.parse("2026-11-02T03:00:00Z");
        Instant shift1Out = Instant.parse("2026-11-02T11:00:00Z");
        AttendanceRecord rec1 = repository.save(
                AttendanceRecord.createOpen(UUID.randomUUID(), orgA, emp1A, shift1In, shift1In)
        );
        repository.save(rec1.withClockOut(shift1Out, shift1Out));

        // Jornada 2 (emp1A): Jornada diurna normal dentro del rango, corregida
        // Miércoles 04/11 08:00 Bogota (13:00Z) a 16:30 Bogota (21:30Z) = 8h 30m (30,600s).
        Instant shift2In = Instant.parse("2026-11-04T13:00:00Z");
        Instant shift2Out = Instant.parse("2026-11-04T21:30:00Z");
        AttendanceRecord rec2 = repository.save(
                AttendanceRecord.createOpen(UUID.randomUUID(), orgA, emp1A, shift2In, shift2In)
        );
        AttendanceRecord closedRec2 = repository.save(rec2.withClockOut(shift2Out, shift2Out));
        // Marcar como corregida actualizando registro corregido
        repository.updateCorrected(closedRec2.withClockInCorrection(shift2In, shift2In), closedRec2.lockVersion());

        // Jornada 3 (emp2A): Jornada abierta en curso (sin salida)
        // Viernes 06/11 09:00 Bogota (14:00Z)
        Instant shift3In = Instant.parse("2026-11-06T14:00:00Z");
        repository.save(
                AttendanceRecord.createOpen(UUID.randomUUID(), orgA, emp2A, shift3In, shift3In)
        );

        // ── 2. Preparar jornada en orgB para verificar aislamiento multiempresa ──
        Instant shiftBIn = Instant.parse("2026-11-05T13:00:00Z");
        Instant shiftBOut = Instant.parse("2026-11-05T22:00:00Z");
        AttendanceRecord recB = repository.save(
                AttendanceRecord.createOpen(UUID.randomUUID(), orgB, emp1B, shiftBIn, shiftBIn)
        );
        repository.save(recB.withClockOut(shiftBOut, shiftBOut));

        // ── 3. Ejecutar caso de uso para orgA ──
        AttendanceHoursReport reportA = reportUseCase.execute(orgA, startDate, endDate, null, zoneBogota);

        // Aislamiento: orgB NO aparece en el reporte de orgA
        assertThat(reportA.items()).noneMatch(item -> item.employeeId().equals(emp1B));
        assertThat(reportA.summary().totalEmployees()).isEqualTo(2);

        // Totales globales en orgA:
        // Cerradas: 2 (shift1 y shift2)
        // Abiertas: 1 (shift3)
        // Corregidas: 1 (shift2)
        // Duración: 21,600s (shift1) + 30,600s (shift2) = 52,200s (14h 30m)
        assertThat(reportA.summary().totalClosedRecords()).isEqualTo(2);
        assertThat(reportA.summary().totalOpenRecords()).isEqualTo(1);
        assertThat(reportA.summary().totalCorrectedRecords()).isEqualTo(1);
        assertThat(reportA.summary().totalDurationSeconds()).isEqualTo(52200L);
        assertThat(reportA.summary().totalDurationFormatted()).isEqualTo("14h 30m");

        // Detalle emp1A:
        var summaryEmp1 = reportA.items().stream()
                .filter(i -> i.employeeId().equals(emp1A))
                .findFirst().orElseThrow();
        assertThat(summaryEmp1.closedRecordsCount()).isEqualTo(2);
        assertThat(summaryEmp1.openRecordsCount()).isEqualTo(0);
        assertThat(summaryEmp1.correctedRecordsCount()).isEqualTo(1);
        assertThat(summaryEmp1.totalDurationSeconds()).isEqualTo(52200L);
        assertThat(summaryEmp1.totalDurationFormatted()).isEqualTo("14h 30m");
        assertThat(summaryEmp1.records()).hasSize(2);

        // Shift 1 cruzó el límite inferior del rango
        var shift1Detail = summaryEmp1.records().stream()
                .filter(r -> r.recordId().equals(rec1.id()))
                .findFirst().orElseThrow();
        assertThat(shift1Detail.crossesBoundary()).isTrue();
        assertThat(shift1Detail.effectiveDurationSeconds()).isEqualTo(21600L);
        assertThat(shift1Detail.effectiveDurationFormatted()).isEqualTo("6h");

        // Shift 2 corregido
        var shift2Detail = summaryEmp1.records().stream()
                .filter(r -> r.recordId().equals(rec2.id()))
                .findFirst().orElseThrow();
        assertThat(shift2Detail.isCorrected()).isTrue();
        assertThat(shift2Detail.crossesBoundary()).isFalse();
        assertThat(shift2Detail.effectiveDurationSeconds()).isEqualTo(30600L);
        assertThat(shift2Detail.effectiveDurationFormatted()).isEqualTo("8h 30m");

        // Detalle emp2A (jornada abierta separada):
        var summaryEmp2 = reportA.items().stream()
                .filter(i -> i.employeeId().equals(emp2A))
                .findFirst().orElseThrow();
        assertThat(summaryEmp2.closedRecordsCount()).isEqualTo(0);
        assertThat(summaryEmp2.openRecordsCount()).isEqualTo(1);
        assertThat(summaryEmp2.totalDurationSeconds()).isEqualTo(0L);
        assertThat(summaryEmp2.totalDurationFormatted()).isEqualTo("0m");
        var shift3Detail = summaryEmp2.records().get(0);
        assertThat(shift3Detail.status()).isEqualTo(AttendanceRecordStatus.ABIERTA);
        assertThat(shift3Detail.effectiveDurationSeconds()).isNull();
        assertThat(shift3Detail.effectiveDurationFormatted()).isEqualTo("-");

        // ── 4. Filtro por colaborador específico ──
        AttendanceHoursReport filteredReport = reportUseCase.execute(orgA, startDate, endDate, emp1A, zoneBogota);
        assertThat(filteredReport.summary().totalEmployees()).isEqualTo(1);
        assertThat(filteredReport.items()).hasSize(1);
        assertThat(filteredReport.items().get(0).employeeId()).isEqualTo(emp1A);

        // ── 5. Exportación a Excel: verificar correspondencia exacta de métricas ──
        byte[] excelBytes = excelExporter.exportHoursReport("Org Asistencia A", zoneBogota, reportA);
        assertThat(excelBytes).isNotNull().isNotEmpty();

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excelBytes))) {
            Sheet sheetSummary = wb.getSheet("Resumen de Horas");
            assertThat(sheetSummary).isNotNull();

            // Verificar fila de totales en Sheet 1
            // 7 filas de encabezado (0..6), 2 colaboradores (filas 7 y 8), Fila 9 = Totales
            org.apache.poi.ss.usermodel.Row totalsRow = sheetSummary.getRow(9);
            assertThat(totalsRow).isNotNull();
            assertThat(totalsRow.getCell(0).getStringCellValue()).isEqualTo("TOTAL");
            assertThat(totalsRow.getCell(2).getNumericCellValue()).isEqualTo(2.0); // Cerradas
            assertThat(totalsRow.getCell(3).getNumericCellValue()).isEqualTo(1.0); // Abiertas
            assertThat(totalsRow.getCell(4).getNumericCellValue()).isEqualTo(1.0); // Corregidas
            assertThat(totalsRow.getCell(5).getStringCellValue()).isEqualTo("14h 30m"); // Duración

            // Sheet 2: Detalle de Jornadas
            Sheet sheetDetail = wb.getSheet("Detalle de Jornadas");
            assertThat(sheetDetail).isNotNull();
            // Fila 0 encabezados, filas 1, 2, 3 son las 3 jornadas
            assertThat(sheetDetail.getRow(1)).isNotNull();
            assertThat(sheetDetail.getRow(2)).isNotNull();
            assertThat(sheetDetail.getRow(3)).isNotNull();
        }

        // ── 6. Aislamiento multiempresa: orgB obtiene únicamente sus propios datos ──
        AttendanceHoursReport reportB = reportUseCase.execute(orgB, startDate, endDate, null, zoneBogota);
        assertThat(reportB.summary().totalEmployees()).isEqualTo(1);
        assertThat(reportB.items().get(0).employeeId()).isEqualTo(emp1B);
        assertThat(reportB.summary().totalClosedRecords()).isEqualTo(1);
        assertThat(reportB.summary().totalDurationSeconds()).isEqualTo(32400L); // 9h
        assertThat(reportB.summary().totalDurationFormatted()).isEqualTo("9h");
    }
}
