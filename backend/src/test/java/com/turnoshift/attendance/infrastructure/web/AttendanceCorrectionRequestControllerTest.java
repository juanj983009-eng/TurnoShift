package com.turnoshift.attendance.infrastructure.web;

import com.turnoshift.attendance.application.ApplyAttendanceCorrectionUseCase;
import com.turnoshift.attendance.application.CreateAttendanceCorrectionRequestUseCase;
import com.turnoshift.attendance.application.GetAttendanceRecordByIdUseCase;
import com.turnoshift.attendance.application.GetAttendanceRecordCorrectionHistoryUseCase;
import com.turnoshift.attendance.application.GetMyAttendanceCorrectionRequestsUseCase;
import com.turnoshift.attendance.application.GetOrganizationAttendanceCorrectionRequestsUseCase;
import com.turnoshift.attendance.application.ReviewAttendanceCorrectionRequestUseCase;
import com.turnoshift.attendance.domain.AttendanceCorrectionRequest;
import com.turnoshift.attendance.domain.AttendanceCorrectionRequestStatus;
import com.turnoshift.attendance.domain.AttendanceCorrectionRequestWithDetails;
import com.turnoshift.attendance.domain.AttendanceCorrectionTargetField;
import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordBreak;
import com.turnoshift.attendance.domain.AttendanceRecordCorrectionLog;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.exceptions.AttendanceCorrectionRequestConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotFoundException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotOwnedException;
import com.turnoshift.attendance.domain.exceptions.SelfCorrectionApplicationForbiddenException;
import com.turnoshift.attendance.infrastructure.web.dto.AttendanceCorrectionRequestResponse;
import com.turnoshift.attendance.infrastructure.web.dto.CreateAttendanceCorrectionRequestDto;
import com.turnoshift.identity.domain.AuthenticatedIdentity;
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

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: AttendanceCorrectionRequestController - Solicitudes de Corrección de Asistencia")
class AttendanceCorrectionRequestControllerTest {

    @Mock
    private CreateAttendanceCorrectionRequestUseCase createUseCase;
    @Mock
    private GetMyAttendanceCorrectionRequestsUseCase getMyRequestsUseCase;
    @Mock
    private GetOrganizationAttendanceCorrectionRequestsUseCase getOrgRequestsUseCase;
    @Mock
    private ReviewAttendanceCorrectionRequestUseCase reviewUseCase;
    @Mock
    private ApplyAttendanceCorrectionUseCase applyUseCase;
    @Mock
    private GetAttendanceRecordCorrectionHistoryUseCase getHistoryUseCase;
    @Mock
    private GetAttendanceRecordByIdUseCase getRecordByIdUseCase;
    @Mock
    private BusinessIdempotentOperationExecutor idempotentExecutor;

    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final UUID orgId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID employeeId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        AttendanceCorrectionRequestController controller = new AttendanceCorrectionRequestController(
                createUseCase,
                getMyRequestsUseCase,
                getOrgRequestsUseCase,
                reviewUseCase,
                applyUseCase,
                getHistoryUseCase,
                getRecordByIdUseCase,
                idempotentExecutor,
                objectMapper
        );
        this.mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticate(String role, UUID empId) {
        AuthenticatedIdentity identity = new AuthenticatedIdentity(
                userId,
                orgId,
                "user@turnoshift.com",
                "Usuario Prueba",
                role,
                empId,
                1L,
                "Organización Demo",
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
    @DisplayName("Crear solicitud requiere sesión (401)")
    void createRequest_requiresSession() throws Exception {
        mockMvc.perform(post("/api/v1/attendance/correction-requests")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"attendanceRecordId\":\"" + UUID.randomUUID() + "\",\"targetField\":\"ENTRADA\",\"reason\":\"Olvido\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REQUIRED"));
    }

    @Test
    @DisplayName("Crear solicitud requiere empleado vinculado (403 EMPLOYEE_LINK_REQUIRED)")
    void createRequest_requiresEmployeeLink() throws Exception {
        authenticate("ADMINISTRADOR", null);

        mockMvc.perform(post("/api/v1/attendance/correction-requests")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"attendanceRecordId\":\"" + UUID.randomUUID() + "\",\"targetField\":\"ENTRADA\",\"reason\":\"Olvido\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("EMPLOYEE_LINK_REQUIRED"));
    }

    @Test
    @DisplayName("Crear solicitud requiere Idempotency-Key válida (400)")
    void createRequest_requiresIdempotencyKey() throws Exception {
        authenticate("COLABORADOR", employeeId);

        mockMvc.perform(post("/api/v1/attendance/correction-requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"attendanceRecordId\":\"" + UUID.randomUUID() + "\",\"targetField\":\"ENTRADA\",\"reason\":\"Olvido\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_IDEMPOTENCY_KEY"));
    }

    @Test
    @DisplayName("Crear solicitud exitosa retorna 201 CREATED")
    @SuppressWarnings("unchecked")
    void createRequest_success() throws Exception {
        authenticate("COLABORADOR", employeeId);
        UUID recordId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-08T10:00:00Z");

        AttendanceCorrectionRequest req = AttendanceCorrectionRequest.createPending(
                requestId, orgId, employeeId, recordId, AttendanceCorrectionTargetField.ENTRADA,
                now, "Olvidé marcar entrada", userId, now
        );
        AttendanceCorrectionRequestResponse resp = AttendanceCorrectionRequestResponse.fromDomain(req);

        when(idempotentExecutor.execute(any(), any(Supplier.class)))
                .thenReturn(new BusinessIdempotencyResult.Proceed<>(resp));

        CreateAttendanceCorrectionRequestDto dto = new CreateAttendanceCorrectionRequestDto(
                recordId, "ENTRADA", "2026-11-08T05:00:00Z", "Olvidé marcar entrada"
        );

        mockMvc.perform(post("/api/v1/attendance/correction-requests")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dto)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(requestId.toString()))
                .andExpect(jsonPath("$.status").value("PENDIENTE"))
                .andExpect(jsonPath("$.targetField").value("ENTRADA"));
    }

    @Test
    @DisplayName("Consultar solicitudes de la organización deniega acceso 403 a colaboradores")
    void getOrgRequests_forbiddenForCollaborator() throws Exception {
        authenticate("COLABORADOR", employeeId);

        mockMvc.perform(get("/api/v1/attendance/correction-requests"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("Consultar solicitudes de la organización permite acceso a SUPERVISOR y ADMINISTRADOR")
    void getOrgRequests_allowedForSupervisor() throws Exception {
        authenticate("SUPERVISOR", employeeId);

        AttendanceCorrectionRequestWithDetails detail = new AttendanceCorrectionRequestWithDetails(
                UUID.randomUUID(), orgId, employeeId, "EMP-001", "Carlos Colaborador",
                UUID.randomUUID(), Instant.now(), null, null,
                AttendanceCorrectionTargetField.SALIDA, null, "Error al marcar",
                AttendanceCorrectionRequestStatus.PENDIENTE, null, null, null, null,
                userId, Instant.now(), Instant.now(), 0L
        );

        when(getOrgRequestsUseCase.execute(eq(orgId), any(), any()))
                .thenReturn(List.of(detail));

        mockMvc.perform(get("/api/v1/attendance/correction-requests"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].employeeCode").value("EMP-001"))
                .andExpect(jsonPath("$[0].status").value("PENDIENTE"));
    }

    @Test
    @DisplayName("Marcar como revisada deniega acceso 403 a colaboradores")
    void markReviewed_forbiddenForCollaborator() throws Exception {
        authenticate("COLABORADOR", employeeId);

        mockMvc.perform(post("/api/v1/attendance/correction-requests/" + UUID.randomUUID() + "/review")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"Verificado\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("Marcar como revisada exitosa para SUPERVISOR")
    void markReviewed_allowedForSupervisor() throws Exception {
        authenticate("SUPERVISOR", null);
        UUID reqId = UUID.randomUUID();

        Instant now = Instant.parse("2026-11-08T10:00:00Z");
        AttendanceCorrectionRequest req = AttendanceCorrectionRequest.createPending(
                reqId, orgId, employeeId, UUID.randomUUID(), AttendanceCorrectionTargetField.ENTRADA,
                now, "Olvidé marcar entrada", userId, now
        ).markReviewed(userId, now, "Verificado con cámara");

        when(reviewUseCase.execute(eq(orgId), eq(reqId), eq(userId), eq(true), eq("Verificado con cámara")))
                .thenReturn(req);

        mockMvc.perform(post("/api/v1/attendance/correction-requests/" + reqId + "/review")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"Verificado con cámara\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REVISADA"))
                .andExpect(jsonPath("$.reviewComment").value("Verificado con cámara"));
    }

    @Test
    @DisplayName("Marcar como rechazada exitosa para ADMINISTRADOR")
    void markRejected_allowedForAdmin() throws Exception {
        authenticate("ADMINISTRADOR", null);
        UUID reqId = UUID.randomUUID();

        Instant now = Instant.parse("2026-11-08T10:00:00Z");
        AttendanceCorrectionRequest req = AttendanceCorrectionRequest.createPending(
                reqId, orgId, employeeId, UUID.randomUUID(), AttendanceCorrectionTargetField.SALIDA,
                now, "Salida incorrecta", userId, now
        ).markRejected(userId, now, "No procede según registro de acceso");

        when(reviewUseCase.execute(eq(orgId), eq(reqId), eq(userId), eq(false), eq("No procede según registro de acceso")))
                .thenReturn(req);

        mockMvc.perform(post("/api/v1/attendance/correction-requests/" + reqId + "/reject")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"No procede según registro de acceso\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RECHAZADA"))
                .andExpect(jsonPath("$.reviewComment").value("No procede según registro de acceso"));
    }

    @Test
    @DisplayName("Aplicar corrección deniega acceso 403 a colaboradores")
    void applyCorrection_forbiddenForCollaborator() throws Exception {
        authenticate("COLABORADOR", employeeId);
        UUID reqId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/attendance/correction-requests/" + reqId + "/apply")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "targetField": "ENTRADA",
                                  "newInstant": "2026-11-08T08:00:00Z",
                                  "reason": "Corrección aprobada",
                                  "expectedRecordLockVersion": 0,
                                  "expectedRequestLockVersion": 0
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("Aplicar corrección exitosa para SUPERVISOR")
    void applyCorrection_successForSupervisor() throws Exception {
        authenticate("SUPERVISOR", null);
        UUID reqId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-08T10:00:00Z");
        Instant newIn = Instant.parse("2026-11-08T08:00:00Z");

        when(idempotentExecutor.execute(any(), any())).thenAnswer(inv -> {
            Supplier<?> supplier = inv.getArgument(1);
            return new BusinessIdempotencyResult.Proceed<>(supplier.get());
        });

        AttendanceCorrectionRequest req = AttendanceCorrectionRequest.createPending(
                reqId, orgId, employeeId, recordId, AttendanceCorrectionTargetField.ENTRADA,
                newIn, "Olvidé marcar", UUID.randomUUID(), now
        ).markApplied(userId, now, "Corrección aplicada por supervisor");

        AttendanceRecord record = new AttendanceRecord(
                recordId, orgId, employeeId, newIn, null, AttendanceRecordStatus.ABIERTA,
                now, now, Instant.parse("2026-11-08T08:30:00Z"), null, true, 1L
        );

        AttendanceRecordCorrectionLog log = new AttendanceRecordCorrectionLog(
                UUID.randomUUID(), orgId, employeeId, recordId, reqId,
                AttendanceCorrectionTargetField.ENTRADA, Instant.parse("2026-11-08T08:30:00Z"),
                newIn, userId, "Supervisor Turno", now, "Corrección aplicada por supervisor"
        );

        when(applyUseCase.execute(any())).thenReturn(
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionResult(req, record, log)
        );

        mockMvc.perform(post("/api/v1/attendance/correction-requests/" + reqId + "/apply")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "targetField": "ENTRADA",
                                  "newInstant": "2026-11-08T08:00:00Z",
                                  "reason": "Corrección aplicada por supervisor",
                                  "expectedRecordLockVersion": 0,
                                  "expectedRequestLockVersion": 0
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.request.status").value("APLICADA"))
                .andExpect(jsonPath("$.record.isCorrected").value(true))
                .andExpect(jsonPath("$.log.targetField").value("ENTRADA"));
    }

    @Test
    @DisplayName("Aplicar corrección falla con 403 si el supervisor intenta aplicar su propia solicitud")
    void applyCorrection_forbiddenSelfApplication() throws Exception {
        authenticate("SUPERVISOR", null);
        UUID reqId = UUID.randomUUID();

        when(idempotentExecutor.execute(any(), any())).thenAnswer(inv -> {
            Supplier<?> supplier = inv.getArgument(1);
            return new BusinessIdempotencyResult.Proceed<>(supplier.get());
        });

        when(applyUseCase.execute(any())).thenThrow(
                new SelfCorrectionApplicationForbiddenException("Un supervisor o administrador no puede aplicar correcciones sobre su propia solicitud.")
        );

        mockMvc.perform(post("/api/v1/attendance/correction-requests/" + reqId + "/apply")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "targetField": "ENTRADA",
                                  "newInstant": "2026-11-08T08:00:00Z",
                                  "reason": "Intento de auto corrección",
                                  "expectedRecordLockVersion": 0,
                                  "expectedRequestLockVersion": 0
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN_SELF_APPLICATION"));
    }

    @Test
    @DisplayName("Aplicar corrección falla con 409 si hay conflicto en la versión del registro")
    void applyCorrection_conflictRecordLockVersion() throws Exception {
        authenticate("ADMINISTRADOR", null);
        UUID reqId = UUID.randomUUID();

        when(idempotentExecutor.execute(any(), any())).thenAnswer(inv -> {
            Supplier<?> supplier = inv.getArgument(1);
            return new BusinessIdempotencyResult.Proceed<>(supplier.get());
        });

        when(applyUseCase.execute(any())).thenThrow(
                new AttendanceRecordConflictException("El registro de asistencia ha sido modificado concurrentemente.")
        );

        mockMvc.perform(post("/api/v1/attendance/correction-requests/" + reqId + "/apply")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "targetField": "SALIDA",
                                  "newInstant": "2026-11-08T17:00:00Z",
                                  "reason": "Salida ajustada",
                                  "expectedRecordLockVersion": 0,
                                  "expectedRequestLockVersion": 0
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RECORD_LOCK_CONFLICT"));
    }

    @Test
    @DisplayName("Consultar historial de correcciones de una jornada permitido para SUPERVISOR")
    void getRecordCorrections_allowedForSupervisor() throws Exception {
        authenticate("SUPERVISOR", null);
        UUID recordId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-08T10:00:00Z");

        AttendanceRecordCorrectionLog log = new AttendanceRecordCorrectionLog(
                UUID.randomUUID(), orgId, employeeId, recordId, UUID.randomUUID(),
                AttendanceCorrectionTargetField.SALIDA, Instant.parse("2026-11-08T16:00:00Z"),
                Instant.parse("2026-11-08T17:00:00Z"), userId, "Supervisor Turno",
                now, "Ajuste de marcación"
        );

        when(getHistoryUseCase.execute(eq(orgId), eq(recordId), any(), eq(true)))
                .thenReturn(List.of(log));

        mockMvc.perform(get("/api/v1/attendance/records/" + recordId + "/corrections"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].targetField").value("SALIDA"))
                .andExpect(jsonPath("$[0].reason").value("Ajuste de marcación"))
                .andExpect(jsonPath("$[0].appliedByDisplayName").value("Supervisor Turno"));
    }

    @Test
    @DisplayName("Consultar historial de correcciones deniega 403 si la jornada no pertenece al colaborador")
    void getRecordCorrections_forbiddenNotOwned() throws Exception {
        authenticate("COLABORADOR", employeeId);
        UUID recordId = UUID.randomUUID();

        when(getHistoryUseCase.execute(eq(orgId), eq(recordId), eq(employeeId), eq(false)))
                .thenThrow(new AttendanceRecordNotOwnedException("No tienes permiso para consultar el historial de una jornada ajena."));

        mockMvc.perform(get("/api/v1/attendance/records/" + recordId + "/corrections"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RECORD_NOT_OWNED"));
    }

    @Test
    @DisplayName("Aplicar PAUSA_ANULAR rechaza con 400 si falta expectedBreakLockVersion")
    void applyCorrection_pausaAnular_missingBreakLockVersion_returnsBadRequest() throws Exception {
        authenticate("SUPERVISOR", null);
        UUID reqId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/attendance/correction-requests/" + reqId + "/apply")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "targetField": "PAUSA_ANULAR",
                                  "reason": "Anulación de pausa duplicada",
                                  "expectedRecordLockVersion": 1,
                                  "expectedRequestLockVersion": 0,
                                  "attendanceBreakId": "11111111-1111-1111-1111-111111111111"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CORRECTION_REQUEST"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("expectedBreakLockVersion")));
    }

    @Test
    @DisplayName("Consultar jornada por ID retorna jornada con pausas y versiones optimistas")
    void getAttendanceRecordById_allowedForSupervisor_returnsRecordWithBreaks() throws Exception {
        authenticate("SUPERVISOR", null);
        UUID recordId = UUID.randomUUID();
        Instant clockIn = Instant.parse("2026-11-08T08:00:00Z");
        Instant clockOut = Instant.parse("2026-11-08T17:00:00Z");

        UUID breakId = UUID.randomUUID();
        AttendanceRecordBreak brk = new AttendanceRecordBreak(
                breakId, orgId, recordId, employeeId, "DESCANSO",
                Instant.parse("2026-11-08T10:00:00Z"), Instant.parse("2026-11-08T10:15:00Z"),
                true, false, null, null, null, null, null, false, 3L, clockIn, clockOut
        );

        AttendanceRecord record = new AttendanceRecord(
                recordId, orgId, employeeId, clockIn, clockOut,
                AttendanceRecordStatus.CERRADA, clockIn, clockOut,
                clockIn, clockOut, false, 2L, List.of(brk)
        );

        when(getRecordByIdUseCase.execute(eq(orgId), eq(recordId), any(), eq(true)))
                .thenReturn(record);

        mockMvc.perform(get("/api/v1/attendance/records/" + recordId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(recordId.toString()))
                .andExpect(jsonPath("$.lockVersion").value(2))
                .andExpect(jsonPath("$.breaks[0].id").value(breakId.toString()))
                .andExpect(jsonPath("$.breaks[0].lockVersion").value(3))
                .andExpect(jsonPath("$.breaks[0].breakType").value("DESCANSO"));
    }

    @Test
    @DisplayName("Consultar jornada por ID retorna 404 si el registro no existe")
    void getAttendanceRecordById_notFound_returns404() throws Exception {
        authenticate("SUPERVISOR", null);
        UUID recordId = UUID.randomUUID();

        when(getRecordByIdUseCase.execute(eq(orgId), eq(recordId), any(), eq(true)))
                .thenThrow(new AttendanceRecordNotFoundException("Registro de asistencia no encontrado con ID: " + recordId));

        mockMvc.perform(get("/api/v1/attendance/records/" + recordId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ATTENDANCE_RECORD_NOT_FOUND"));
    }
}
