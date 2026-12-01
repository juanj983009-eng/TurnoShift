package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceCorrectionRequest;
import com.turnoshift.attendance.domain.AttendanceCorrectionTargetField;
import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.exceptions.AttendanceCorrectionRequestConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotFoundException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotOwnedException;
import com.turnoshift.attendance.domain.ports.AttendanceCorrectionRequestRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordRepository;
import com.turnoshift.notification.application.SupervisorReviewNotificationService;
import com.turnoshift.notification.domain.NotificationType;
import com.turnoshift.team.domain.Employee;
import com.turnoshift.team.domain.EmployeeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: CreateAttendanceCorrectionRequestUseCase - Creación y Reglas de Propiedad")
class CreateAttendanceCorrectionRequestUseCaseTest {

    @Mock
    private AttendanceCorrectionRequestRepository correctionRepository;
    @Mock
    private AttendanceRecordRepository attendanceRecordRepository;
    @Mock
    private EmployeeRepository employeeRepository;
    @Mock
    private SupervisorReviewNotificationService notificationService;

    private CreateAttendanceCorrectionRequestUseCase useCase;

    private final UUID orgId = UUID.randomUUID();
    private final UUID empId = UUID.randomUUID();
    private final UUID otherEmpId = UUID.randomUUID();
    private final UUID recordId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-11-08T10:00:00Z");

    @BeforeEach
    void setUp() {
        useCase = new CreateAttendanceCorrectionRequestUseCase(
                correctionRepository,
                attendanceRecordRepository,
                employeeRepository,
                notificationService,
                Clock.fixed(now, ZoneId.of("UTC"))
        );
    }

    @Test
    @DisplayName("Lanza AttendanceRecordNotOwnedException si el registro pertenece a otro colaborador")
    void create_whenRecordNotOwned_throwsException() {
        AttendanceRecord otherRecord = new AttendanceRecord(
                recordId, orgId, otherEmpId, now.minusSeconds(3600), null, AttendanceRecordStatus.ABIERTA, now, now
        );
        when(attendanceRecordRepository.findById(orgId, recordId)).thenReturn(Optional.of(otherRecord));

        assertThatThrownBy(() -> useCase.execute(
                orgId, empId, recordId, AttendanceCorrectionTargetField.ENTRADA, null, "Olvido", userId
        )).isInstanceOf(AttendanceRecordNotOwnedException.class)
          .hasMessageContaining("no le pertenece");
    }

    @Test
    @DisplayName("Lanza AttendanceRecordNotFoundException si el registro no existe")
    void create_whenRecordNotFound_throwsException() {
        when(attendanceRecordRepository.findById(orgId, recordId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> useCase.execute(
                orgId, empId, recordId, AttendanceCorrectionTargetField.ENTRADA, null, "Olvido", userId
        )).isInstanceOf(AttendanceRecordNotFoundException.class);
    }

    @Test
    @DisplayName("Lanza AttendanceCorrectionRequestConflictException si ya existe una solicitud pendiente")
    void create_whenDuplicatePending_throwsException() {
        AttendanceRecord record = new AttendanceRecord(
                recordId, orgId, empId, now.minusSeconds(3600), null, AttendanceRecordStatus.ABIERTA, now, now
        );
        when(attendanceRecordRepository.findById(orgId, recordId)).thenReturn(Optional.of(record));
        when(correctionRepository.existsPendingForRecordBreakAndField(orgId, recordId, null, AttendanceCorrectionTargetField.ENTRADA))
                .thenReturn(true);

        assertThatThrownBy(() -> useCase.execute(
                orgId, empId, recordId, AttendanceCorrectionTargetField.ENTRADA, null, "Olvido", userId
        )).isInstanceOf(AttendanceCorrectionRequestConflictException.class)
          .hasMessageContaining("Ya existe una solicitud pendiente");
    }

    @Test
    @DisplayName("Crea exitosamente la solicitud, guarda en repositorio y notifica internamente a supervisores")
    void create_success_savesAndNotifies() {
        AttendanceRecord record = new AttendanceRecord(
                recordId, orgId, empId, now.minusSeconds(3600), null, AttendanceRecordStatus.ABIERTA, now, now
        );
        when(attendanceRecordRepository.findById(orgId, recordId)).thenReturn(Optional.of(record));
        when(correctionRepository.existsPendingForRecordBreakAndField(orgId, recordId, null, AttendanceCorrectionTargetField.ENTRADA))
                .thenReturn(false);

        when(correctionRepository.save(any(AttendanceCorrectionRequest.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        when(employeeRepository.findById(orgId, empId)).thenReturn(Optional.of(
                new Employee(empId, orgId, "EMP-001", "Carlos Gómez", UUID.randomUUID(), UUID.randomUUID(), true, 0L, now, now)
        ));

        Instant proposed = now.minusSeconds(1800);
        AttendanceCorrectionRequest result = useCase.execute(
                orgId, empId, recordId, AttendanceCorrectionTargetField.ENTRADA, proposed, "Marqué tarde por problema de red", userId
        );

        assertThat(result).isNotNull();
        assertThat(result.status().name()).isEqualTo("PENDIENTE");
        assertThat(result.targetField()).isEqualTo(AttendanceCorrectionTargetField.ENTRADA);
        assertThat(result.proposedDateTime()).isEqualTo(proposed);
        assertThat(result.reason()).isEqualTo("Marqué tarde por problema de red");

        // Verificar notificación
        verify(notificationService).notifyReviewers(
                eq(orgId),
                eq(NotificationType.SOLICITUD_CORRECCION_ASISTENCIA_CREADA),
                eq(result.id()),
                eq("Solicitud de revisión de asistencia"),
                eq("Carlos Gómez ha solicitado la revisión de: entrada."),
                any(),
                eq(null), eq(null), eq(null), eq(null),
                eq(now)
        );
    }
}
