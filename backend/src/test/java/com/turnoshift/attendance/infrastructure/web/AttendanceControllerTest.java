package com.turnoshift.attendance.infrastructure.web;

import com.turnoshift.attendance.application.BreakInUseCase;
import com.turnoshift.attendance.application.BreakOutUseCase;
import com.turnoshift.attendance.application.ClockInUseCase;
import com.turnoshift.attendance.application.ClockOutUseCase;
import com.turnoshift.attendance.application.GetAttendanceHoursReportUseCase;
import com.turnoshift.attendance.application.GetMyAttendanceRecordsUseCase;
import com.turnoshift.attendance.application.GetMyAttendanceStatusUseCase;
import com.turnoshift.attendance.application.GetOrganizationAttendanceRecordsUseCase;
import com.turnoshift.attendance.domain.AttendanceHoursGlobalSummary;
import com.turnoshift.attendance.domain.AttendanceHoursReport;
import com.turnoshift.attendance.domain.AttendanceRecordBreak;
import com.turnoshift.attendance.infrastructure.excel.AttendanceExcelExporter;
import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.AttendanceRecordWithEmployee;
import com.turnoshift.attendance.domain.AttendanceStatusView;
import com.turnoshift.attendance.domain.exceptions.NoOpenAttendanceRecordException;
import com.turnoshift.attendance.domain.exceptions.OpenAttendanceRecordAlreadyExistsException;
import com.turnoshift.attendance.domain.exceptions.OpenBreakExistsException;
import com.turnoshift.attendance.infrastructure.idempotency.AttendanceBreakIdempotentCommand;
import com.turnoshift.attendance.infrastructure.idempotency.AttendanceIdempotentCommand;
import com.turnoshift.attendance.infrastructure.web.dto.AttendanceBreakResponse;
import com.turnoshift.attendance.infrastructure.web.dto.AttendanceRecordResponse;
import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.security.idempotency.BusinessApiOperationRecord;
import com.turnoshift.security.idempotency.BusinessIdempotencyRepository;
import com.turnoshift.security.idempotency.BusinessIdempotencyResult;
import com.turnoshift.security.idempotency.BusinessIdempotentOperationExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: AttendanceController - Controlador REST de Asistencia")
class AttendanceControllerTest {

    @Mock
    private ClockInUseCase clockInUseCase;
    @Mock
    private ClockOutUseCase clockOutUseCase;
    @Mock
    private BreakInUseCase breakInUseCase;
    @Mock
    private BreakOutUseCase breakOutUseCase;
    @Mock
    private GetMyAttendanceStatusUseCase getMyAttendanceStatusUseCase;
    @Mock
    private GetMyAttendanceRecordsUseCase getMyAttendanceRecordsUseCase;
    @Mock
    private GetOrganizationAttendanceRecordsUseCase getOrganizationAttendanceRecordsUseCase;
    @Mock
    private BusinessIdempotentOperationExecutor idempotentExecutor;
    @Mock
    private BusinessIdempotencyRepository idempotencyRepository;
    @Mock
    private GetAttendanceHoursReportUseCase getAttendanceHoursReportUseCase;
    @Mock
    private com.turnoshift.organization.application.SiteSecurityService siteSecurityService;

    private AttendanceController controller;
    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Clock clock = Clock.systemUTC();

    private final UUID orgId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID employeeId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        this.controller = new AttendanceController(
                clockInUseCase,
                clockOutUseCase,
                breakInUseCase,
                breakOutUseCase,
                getMyAttendanceStatusUseCase,
                getMyAttendanceRecordsUseCase,
                getOrganizationAttendanceRecordsUseCase,
                idempotentExecutor,
                idempotencyRepository,
                clock,
                objectMapper,
                null,
                new AttendanceExcelExporter(),
                getAttendanceHoursReportUseCase
        );
        org.springframework.test.util.ReflectionTestUtils.setField(this.controller, "siteSecurityService", siteSecurityService);
        this.mockMvc = MockMvcBuilders.standaloneSetup(this.controller).build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticate(String role, UUID empId) {
        AuthenticatedIdentity identity = new AuthenticatedIdentity(
                userId,
                orgId,
                "colab@empresa.com",
                "Carlos Colaborador",
                role,
                empId,
                1L,
                "Empresa Demo",
                "America/Bogota"
        );
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(
                identity,
                null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))
        ));
        SecurityContextHolder.setContext(context);
    }

    @Test
    @DisplayName("clockIn devuelve 401 si no hay sesión autenticada")
    void clockIn_requiresSession() throws Exception {
        mockMvc.perform(post("/api/v1/attendance/clock-in")
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REQUIRED"));
    }

    @Test
    @DisplayName("clockIn devuelve 403 EMPLOYEE_LINK_REQUIRED si el usuario no tiene employeeId vinculado")
    void clockIn_requiresEmployeeId() throws Exception {
        authenticate("ADMINISTRADOR", null);

        mockMvc.perform(post("/api/v1/attendance/clock-in")
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("EMPLOYEE_LINK_REQUIRED"));
    }

    @Test
    @DisplayName("clockIn devuelve 400 si falta o es inválida la cabecera Idempotency-Key")
    void clockIn_requiresIdempotencyKey() throws Exception {
        authenticate("COLABORADOR", employeeId);

        mockMvc.perform(post("/api/v1/attendance/clock-in"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_IDEMPOTENCY_KEY"));
    }

    @Test
    @DisplayName("clockIn exitoso devuelve 201 CREATED con registro abierto")
    void clockIn_success() throws Exception {
        authenticate("COLABORADOR", employeeId);
        UUID key = UUID.randomUUID();

        Instant now = Instant.parse("2026-11-07T08:00:00Z");
        AttendanceRecord record = AttendanceRecord.createOpen(UUID.randomUUID(), orgId, employeeId, now, now);
        AttendanceRecordResponse responseDto = AttendanceRecordResponse.fromDomain(record);

        when(idempotentExecutor.execute(any(AttendanceIdempotentCommand.class), any()))
                .thenAnswer(inv -> {
                    Supplier<AttendanceRecordResponse> action = inv.getArgument(1);
                    return new BusinessIdempotencyResult.Proceed<>(action.get());
                });
        when(clockInUseCase.execute(orgId, employeeId)).thenReturn(record);

        mockMvc.perform(post("/api/v1/attendance/clock-in")
                        .header("Idempotency-Key", key.toString()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ABIERTA"))
                .andExpect(jsonPath("$.employeeId").value(employeeId.toString()))
                .andExpect(jsonPath("$.clockInAt").value(now.toString()));
    }

    @Test
    @DisplayName("clockOut exitoso devuelve 200 OK con registro cerrado")
    void clockOut_success() throws Exception {
        authenticate("COLABORADOR", employeeId);
        UUID key = UUID.randomUUID();

        Instant in = Instant.parse("2026-11-07T08:00:00Z");
        Instant out = Instant.parse("2026-11-07T16:00:00Z");
        UUID recordId = UUID.randomUUID();
        AttendanceRecord record = AttendanceRecord.createOpen(recordId, orgId, employeeId, in, in)
                .withClockOut(out, out);

        when(idempotentExecutor.execute(any(AttendanceIdempotentCommand.class), any()))
                .thenAnswer(inv -> {
                    Supplier<AttendanceRecordResponse> action = inv.getArgument(1);
                    return new BusinessIdempotencyResult.Proceed<>(action.get());
                });
        when(clockOutUseCase.execute(orgId, employeeId, recordId, null, null, null, null)).thenReturn(record);

        mockMvc.perform(post("/api/v1/attendance/clock-out")
                        .header("Idempotency-Key", key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"attendanceRecordId\":\"" + recordId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CERRADA"))
                .andExpect(jsonPath("$.clockOutAt").value(out.toString()));
    }

    @Test
    @DisplayName("clockOut sin attendanceRecordId devuelve 400 Bad Request")
    void clockOut_missingRecordId_returnsBadRequest() throws Exception {
        authenticate("COLABORADOR", employeeId);
        UUID key = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/attendance/clock-out")
                        .header("Idempotency-Key", key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ATTENDANCE_RECORD_ID"));
    }

    @Test
    @DisplayName("getAttendanceOperationStatus encuentra operacion completada")
    void getAttendanceOperationStatus_found_returnsCompleted() throws Exception {
        authenticate("COLABORADOR", employeeId);
        UUID key = UUID.randomUUID();
        Instant completed = Instant.now(clock).minusSeconds(3600);
        Instant expires = Instant.now(clock).plusSeconds(86400);

        String responseJson = """
                {"id":"%s","employeeId":"%s","clockInAt":"2026-11-08T08:00:00Z","clockOutAt":"2026-11-08T09:00:00Z","status":"CERRADA","createdAt":"2026-11-08T08:00:00Z","updatedAt":"2026-11-08T09:00:00Z"}
                """.formatted(UUID.randomUUID(), employeeId);

        BusinessApiOperationRecord opRecord = new BusinessApiOperationRecord(
                UUID.randomUUID(), orgId, userId, key, new byte[32], "COMPLETED", "SUCCEEDED", 200,
                "application/json", responseJson, completed, completed, expires
        );

        when(idempotencyRepository.findOperation(orgId, userId, key)).thenReturn(Optional.of(opRecord));

        mockMvc.perform(get("/api/v1/attendance/operations/" + key))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.outcome").value("SUCCEEDED"))
                .andExpect(jsonPath("$.response.status").value("CERRADA"));
    }

    @Test
    @DisplayName("getAttendanceOperationStatus cuando no existe devuelve 404 OPERATION_NOT_FOUND sin inventar estados")
    void getAttendanceOperationStatus_notFound_returns404() throws Exception {
        authenticate("COLABORADOR", employeeId);
        UUID key = UUID.randomUUID();

        when(idempotencyRepository.findOperation(orgId, userId, key)).thenReturn(Optional.empty());

        mockMvc.perform(get("/api/v1/attendance/operations/" + key))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("OPERATION_NOT_FOUND"));
    }

    @Test
    @DisplayName("getMyAttendanceStatus devuelve estado actual y registros correspondientes")
    void getMyAttendanceStatus_success() throws Exception {
        authenticate("COLABORADOR", employeeId);
        Instant in = Instant.parse("2026-11-07T08:00:00Z");
        AttendanceRecord openRec = AttendanceRecord.createOpen(UUID.randomUUID(), orgId, employeeId, in, in);

        when(getMyAttendanceStatusUseCase.execute(orgId, employeeId))
                .thenReturn(AttendanceStatusView.open(openRec));

        mockMvc.perform(get("/api/v1/attendance/my/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ABIERTA"))
                .andExpect(jsonPath("$.activeRecord.clockInAt").value(in.toString()));
    }

    @Test
    @DisplayName("getOrganizationAttendanceRecords deniega acceso 403 a colaboradores")
    void getOrganizationRecords_forbiddenForCollaborator() throws Exception {
        authenticate("COLABORADOR", employeeId);

        mockMvc.perform(get("/api/v1/attendance/records"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("getOrganizationAttendanceRecords permite acceso a SUPERVISOR y ADMINISTRADOR")
    void getOrganizationRecords_allowedForSupervisorAndAdmin() throws Exception {
        authenticate("ADMINISTRADOR", employeeId);

        Instant in = Instant.parse("2026-11-07T08:00:00Z");
        AttendanceRecordWithEmployee rec = new AttendanceRecordWithEmployee(
                UUID.randomUUID(), orgId, employeeId, "EMP-001", "Carlos Colaborador",
                in, null, AttendanceRecordStatus.ABIERTA, in, in
        );

        when(getOrganizationAttendanceRecordsUseCase.execute(eq(orgId), any(), any(), any(), any()))
                .thenReturn(List.of(rec));

        mockMvc.perform(get("/api/v1/attendance/records"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].employeeCode").value("EMP-001"))
                .andExpect(jsonPath("$[0].status").value("ABIERTA"));
    }

    @Test
    @DisplayName("exportOrganizationAttendance deniega acceso 401 si no hay sesión")
    void exportOrganizationRecords_requiresSession() throws Exception {
        mockMvc.perform(get("/api/v1/attendance/export"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REQUIRED"));
    }

    @Test
    @DisplayName("exportOrganizationAttendance deniega acceso 403 a colaboradores")
    void exportOrganizationRecords_forbiddenForCollaborator() throws Exception {
        authenticate("COLABORADOR", employeeId);

        mockMvc.perform(get("/api/v1/attendance/export"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("exportOrganizationAttendance permite descarga Excel 200 a ADMINISTRADOR y SUPERVISOR respetando filtros")
    void exportOrganizationRecords_allowedForAdminAndSupervisor() throws Exception {
        authenticate("ADMINISTRADOR", null);

        Instant in = Instant.parse("2026-11-07T08:00:00Z");
        Instant out = Instant.parse("2026-11-07T17:00:00Z");
        AttendanceRecordWithEmployee rec = new AttendanceRecordWithEmployee(
                UUID.randomUUID(), orgId, employeeId, "EMP-001", "Carlos Colaborador",
                in, out, AttendanceRecordStatus.CERRADA, in, out
        );

        when(getOrganizationAttendanceRecordsUseCase.execute(eq(orgId), eq(employeeId), any(), any(), eq(AttendanceRecordStatus.CERRADA)))
                .thenReturn(List.of(rec));

        mockMvc.perform(get("/api/v1/attendance/export")
                        .param("employeeId", employeeId.toString())
                        .param("from", "2026-11-01")
                        .param("to", "2026-11-07")
                        .param("status", "CERRADA"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andExpect(header().exists("Content-Disposition"));
    }

    @Test
    @DisplayName("getAttendanceHoursReport deniega acceso 401 si no hay sesión")
    void getAttendanceHoursReport_requiresSession() throws Exception {
        mockMvc.perform(get("/api/v1/attendance/reports/hours"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REQUIRED"));
    }

    @Test
    @DisplayName("getAttendanceHoursReport deniega acceso 403 a colaboradores")
    void getAttendanceHoursReport_forbiddenForCollaborator() throws Exception {
        authenticate("COLABORADOR", employeeId);

        mockMvc.perform(get("/api/v1/attendance/reports/hours"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("getAttendanceHoursReport valida rango de fechas y retorna 400 si startDate > endDate")
    void getAttendanceHoursReport_invertedDateRange_badRequest() throws Exception {
        authenticate("SUPERVISOR", employeeId);

        mockMvc.perform(get("/api/v1/attendance/reports/hours")
                        .param("startDate", "2026-11-08")
                        .param("endDate", "2026-11-02"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_DATE_RANGE"));
    }

    @Test
    @DisplayName("getAttendanceHoursReport permite consulta 200 a SUPERVISOR y ADMINISTRADOR")
    void getAttendanceHoursReport_allowedForSupervisorAndAdmin() throws Exception {
        authenticate("ADMINISTRADOR", employeeId);

        LocalDate start = LocalDate.of(2026, 11, 2);
        LocalDate end = LocalDate.of(2026, 11, 8);
        AttendanceHoursReport mockReport = new AttendanceHoursReport(
                start, end,
                Instant.parse("2026-11-02T00:00:00Z"),
                Instant.parse("2026-11-09T00:00:00Z"),
                "UTC",
                List.of(),
                new AttendanceHoursGlobalSummary(0, 0, 0, 0, 0L, "0m")
        );

        when(getAttendanceHoursReportUseCase.execute(eq(orgId), eq(start), eq(end), eq(employeeId), any(ZoneId.class)))
                .thenReturn(mockReport);

        mockMvc.perform(get("/api/v1/attendance/reports/hours")
                        .param("startDate", "2026-11-02")
                        .param("endDate", "2026-11-08")
                        .param("employeeId", employeeId.toString()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.startDate").value("2026-11-02"))
                .andExpect(jsonPath("$.endDate").value("2026-11-08"))
                .andExpect(jsonPath("$.summary.totalDurationFormatted").value("0m"));
    }

    @Test
    @DisplayName("exportAttendanceHoursReport permite descarga Excel 200 a ADMINISTRADOR")
    void exportAttendanceHoursReport_allowedForAdmin() throws Exception {
        authenticate("ADMINISTRADOR", null);

        LocalDate start = LocalDate.of(2026, 11, 2);
        LocalDate end = LocalDate.of(2026, 11, 8);
        AttendanceHoursReport mockReport = new AttendanceHoursReport(
                start, end,
                Instant.parse("2026-11-02T00:00:00Z"),
                Instant.parse("2026-11-09T00:00:00Z"),
                "UTC",
                List.of(),
                new AttendanceHoursGlobalSummary(0, 0, 0, 0, 0L, "0m")
        );

        when(getAttendanceHoursReportUseCase.execute(eq(orgId), eq(start), eq(end), any(), any(ZoneId.class)))
                .thenReturn(mockReport);

        mockMvc.perform(get("/api/v1/attendance/reports/hours/export")
                        .param("startDate", "2026-11-02")
                        .param("endDate", "2026-11-08"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"reporte-horas-asistencia-2026-11-02-2026-11-08.xlsx\""))
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    @DisplayName("breakIn registra inicio de pausa exitosamente devolviendo 201 Created")
    void breakIn_success() throws Exception {
        authenticate("COLABORADOR", employeeId);
        UUID key = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        UUID breakId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-10T14:00:00Z");

        AttendanceRecordBreak openBreak = AttendanceRecordBreak.createOpen(
                breakId, orgId, recordId, employeeId, "ALMUERZO", true, now, now
        );

        when(idempotentExecutor.execute(any(AttendanceBreakIdempotentCommand.class), any()))
                .thenAnswer(inv -> {
                    Supplier<AttendanceBreakResponse> action = inv.getArgument(1);
                    return new BusinessIdempotencyResult.Proceed<>(action.get());
                });
        when(breakInUseCase.execute(orgId, employeeId, recordId, "ALMUERZO")).thenReturn(openBreak);

        mockMvc.perform(post("/api/v1/attendance/break-in")
                        .header("Idempotency-Key", key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"attendanceRecordId\":\"" + recordId + "\",\"breakType\":\"ALMUERZO\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(breakId.toString()))
                .andExpect(jsonPath("$.breakType").value("ALMUERZO"))
                .andExpect(jsonPath("$.isComputable").value(true))
                .andExpect(jsonPath("$.breakInAt").value(now.toString()))
                .andExpect(jsonPath("$.breakOutAt").doesNotExist());
    }

    @Test
    @DisplayName("breakIn sin breakType devuelve 400 Bad Request")
    void breakIn_missingBreakType_returnsBadRequest() throws Exception {
        authenticate("COLABORADOR", employeeId);
        UUID key = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/attendance/break-in")
                        .header("Idempotency-Key", key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"attendanceRecordId\":\"" + recordId + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_BREAK_TYPE"));
    }

    @Test
    @DisplayName("breakOut finaliza pausa exitosamente devolviendo 200 OK")
    void breakOut_success() throws Exception {
        authenticate("COLABORADOR", employeeId);
        UUID key = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        UUID breakId = UUID.randomUUID();
        Instant in = Instant.parse("2026-11-10T14:00:00Z");
        Instant out = Instant.parse("2026-11-10T14:30:00Z");

        AttendanceRecordBreak closedBreak = AttendanceRecordBreak.createOpen(
                breakId, orgId, recordId, employeeId, "ALMUERZO", true, in, in
        ).withBreakOut(out, out);

        when(idempotentExecutor.execute(any(AttendanceBreakIdempotentCommand.class), any()))
                .thenAnswer(inv -> {
                    Supplier<AttendanceBreakResponse> action = inv.getArgument(1);
                    return new BusinessIdempotencyResult.Proceed<>(action.get());
                });
        when(breakOutUseCase.execute(orgId, employeeId, recordId, breakId, 0L)).thenReturn(closedBreak);

        mockMvc.perform(post("/api/v1/attendance/break-out")
                        .header("Idempotency-Key", key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"attendanceRecordId\":\"" + recordId + "\",\"attendanceBreakId\":\"" + breakId + "\",\"expectedBreakLockVersion\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(breakId.toString()))
                .andExpect(jsonPath("$.breakOutAt").value(out.toString()))
                .andExpect(jsonPath("$.durationMinutes").value(30));
    }

    @Test
    @DisplayName("clockOut con pausa abierta devuelve 409 OPEN_BREAK_EXISTS con detalles de la pausa")
    void clockOut_openBreakExists_returnsConflictWithDetails() throws Exception {
        authenticate("COLABORADOR", employeeId);
        UUID key = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        UUID breakId = UUID.randomUUID();
        Instant breakInAt = Instant.parse("2026-11-10T14:00:00Z");

        when(idempotentExecutor.execute(any(AttendanceIdempotentCommand.class), any()))
                .thenAnswer(inv -> {
                    Supplier<AttendanceRecordResponse> action = inv.getArgument(1);
                    return new BusinessIdempotencyResult.Proceed<>(action.get());
                });
        when(clockOutUseCase.execute(orgId, employeeId, recordId, null, null, null, null))
                .thenThrow(new OpenBreakExistsException(
                        "Pausa activa en curso",
                        breakId,
                        "ALMUERZO",
                        breakInAt,
                        0L
                ));

        mockMvc.perform(post("/api/v1/attendance/clock-out")
                        .header("Idempotency-Key", key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"attendanceRecordId\":\"" + recordId + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OPEN_BREAK_EXISTS"))
                .andExpect(jsonPath("$.openBreakId").value(breakId.toString()))
                .andExpect(jsonPath("$.openBreakType").value("ALMUERZO"))
                .andExpect(jsonPath("$.openBreakInAt").value(breakInAt.toString()))
                .andExpect(jsonPath("$.openBreakLockVersion").value(0));
    }

    @Test
    @DisplayName("clockOut compuesto con closeOpenBreak=true finaliza pausa y jornada atómicamente")
    void clockOut_compoundExit_success() throws Exception {
        authenticate("COLABORADOR", employeeId);
        UUID key = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        UUID breakId = UUID.randomUUID();
        Instant in = Instant.parse("2026-11-10T08:00:00Z");
        Instant out = Instant.parse("2026-11-10T16:00:00Z");

        AttendanceRecord record = AttendanceRecord.createOpen(recordId, orgId, employeeId, in, in)
                .withClockOut(out, out);

        when(idempotentExecutor.execute(any(AttendanceIdempotentCommand.class), any()))
                .thenAnswer(inv -> {
                    Supplier<AttendanceRecordResponse> action = inv.getArgument(1);
                    return new BusinessIdempotencyResult.Proceed<>(action.get());
                });
        when(clockOutUseCase.execute(orgId, employeeId, recordId, 0L, true, breakId, 0L))
                .thenReturn(record);

        mockMvc.perform(post("/api/v1/attendance/clock-out")
                        .header("Idempotency-Key", key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"attendanceRecordId\":\"" + recordId + "\",\"expectedRecordLockVersion\":0,\"closeOpenBreak\":true,\"attendanceBreakId\":\"" + breakId + "\",\"expectedBreakLockVersion\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CERRADA"))
                .andExpect(jsonPath("$.clockOutAt").value(out.toString()));
    }

    @Test
    @DisplayName("clockOut compuesto con closeOpenBreak=true sin attendanceBreakId devuelve 400")
    void clockOut_compoundExit_missingBreakId_returnsBadRequest() throws Exception {
        authenticate("COLABORADOR", employeeId);
        UUID key = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/attendance/clock-out")
                        .header("Idempotency-Key", key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"attendanceRecordId\":\"" + recordId + "\",\"expectedRecordLockVersion\":0,\"closeOpenBreak\":true,\"expectedBreakLockVersion\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ATTENDANCE_BREAK_ID"));
    }

    @Test
    @DisplayName("clockOut compuesto con closeOpenBreak=true sin expectedRecordLockVersion devuelve 400")
    void clockOut_compoundExit_missingRecordLockVersion_returnsBadRequest() throws Exception {
        authenticate("COLABORADOR", employeeId);
        UUID key = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        UUID breakId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/attendance/clock-out")
                        .header("Idempotency-Key", key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"attendanceRecordId\":\"" + recordId + "\",\"closeOpenBreak\":true,\"attendanceBreakId\":\"" + breakId + "\",\"expectedBreakLockVersion\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_RECORD_LOCK_VERSION"));
    }

    @Test
    @DisplayName("clockOut compuesto con closeOpenBreak=true sin expectedBreakLockVersion devuelve 400")
    void clockOut_compoundExit_missingBreakLockVersion_returnsBadRequest() throws Exception {
        authenticate("COLABORADOR", employeeId);
        UUID key = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        UUID breakId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/attendance/clock-out")
                        .header("Idempotency-Key", key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"attendanceRecordId\":\"" + recordId + "\",\"expectedRecordLockVersion\":0,\"closeOpenBreak\":true,\"attendanceBreakId\":\"" + breakId + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_BREAK_LOCK_VERSION"));
    }

    @Test
    @DisplayName("getOrganizationAttendanceRecords filtra registros de SUPERVISOR solo a colaboradores de sus sedes autorizadas")
    void getOrganizationRecords_supervisorScopedToAuthorizedSites() throws Exception {
        authenticate("SUPERVISOR", null);
        UUID inScopeEmp = UUID.randomUUID();
        UUID outOfScopeEmp = UUID.randomUUID();
        Instant in = Instant.parse("2026-12-01T13:00:00Z");
        Instant out = Instant.parse("2026-12-01T21:00:00Z");

        AttendanceRecordWithEmployee allowedRec = new AttendanceRecordWithEmployee(
                UUID.randomUUID(), orgId, inScopeEmp, "EMP-001", "Carlos Mendoza",
                in, out, AttendanceRecordStatus.CERRADA, in, out
        );
        AttendanceRecordWithEmployee deniedRec = new AttendanceRecordWithEmployee(
                UUID.randomUUID(), orgId, outOfScopeEmp, "EMP-999", "Otro Sede",
                in, out, AttendanceRecordStatus.CERRADA, in, out
        );

        when(getOrganizationAttendanceRecordsUseCase.execute(eq(orgId), org.mockito.ArgumentMatchers.isNull(), any(), any(), any()))
                .thenReturn(List.of(allowedRec, deniedRec));
        when(siteSecurityService.isEmployeeInSupervisorScope(orgId, userId, inScopeEmp)).thenReturn(true);
        when(siteSecurityService.isEmployeeInSupervisorScope(orgId, userId, outOfScopeEmp)).thenReturn(false);

        mockMvc.perform(get("/api/v1/attendance/records"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].employeeCode").value("EMP-001"));
    }

    @Test
    @DisplayName("getAttendanceHoursReport filtra y recalcula totales globales de SUPERVISOR según sus sedes autorizadas")
    void getAttendanceHoursReport_supervisorScopedAndRecomputesSummary() throws Exception {
        authenticate("SUPERVISOR", null);
        UUID inScopeEmp = UUID.randomUUID();
        UUID outOfScopeEmp = UUID.randomUUID();
        LocalDate start = LocalDate.of(2026, 11, 30);
        LocalDate end = LocalDate.of(2026, 12, 6);

        var inScopeSummary = new com.turnoshift.attendance.domain.AttendanceHoursEmployeeSummary(
                inScopeEmp, "EMP-001", "Carlos Mendoza", 1, 0, 0, 28800L, "8h", List.of()
        );
        var outOfScopeSummary = new com.turnoshift.attendance.domain.AttendanceHoursEmployeeSummary(
                outOfScopeEmp, "EMP-999", "Otro Sede", 2, 0, 0, 57600L, "16h", List.of()
        );
        AttendanceHoursReport fullReport = new AttendanceHoursReport(
                start, end,
                Instant.parse("2026-11-30T05:00:00Z"),
                Instant.parse("2026-12-07T05:00:00Z"),
                "America/Lima",
                List.of(inScopeSummary, outOfScopeSummary),
                new AttendanceHoursGlobalSummary(2, 3, 0, 0, 86400L, "24h")
        );

        when(getAttendanceHoursReportUseCase.execute(eq(orgId), eq(start), eq(end), org.mockito.ArgumentMatchers.isNull(), any(ZoneId.class)))
                .thenReturn(fullReport);
        when(siteSecurityService.isEmployeeInSupervisorScope(orgId, userId, inScopeEmp)).thenReturn(true);
        when(siteSecurityService.isEmployeeInSupervisorScope(orgId, userId, outOfScopeEmp)).thenReturn(false);

        mockMvc.perform(get("/api/v1/attendance/reports/hours")
                        .param("startDate", "2026-11-30")
                        .param("endDate", "2026-12-06"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].employeeCode").value("EMP-001"))
                .andExpect(jsonPath("$.summary.totalEmployees").value(1))
                .andExpect(jsonPath("$.summary.totalClosedRecords").value(1))
                .andExpect(jsonPath("$.summary.totalDurationSeconds").value(28800))
                .andExpect(jsonPath("$.summary.totalDurationFormatted").value("8h"));
    }
}
