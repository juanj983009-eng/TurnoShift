package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceCorrectionRequest;
import com.turnoshift.attendance.domain.AttendanceCorrectionRequestStatus;
import com.turnoshift.attendance.domain.AttendanceCorrectionTargetField;
import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordCorrectionLog;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.exceptions.AttendanceCorrectionRequestConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordChronologyException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordConflictException;
import com.turnoshift.attendance.domain.exceptions.SelfCorrectionApplicationForbiddenException;
import com.turnoshift.attendance.domain.ports.AttendanceCorrectionRequestRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordCorrectionLogRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordRepository;
import com.turnoshift.notification.domain.InternalNotification;
import com.turnoshift.notification.domain.NotificationType;
import com.turnoshift.notification.domain.ports.InternalNotificationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: ApplyAttendanceCorrectionUseCase - Aplicación autorizada de correcciones")
class ApplyAttendanceCorrectionUseCaseTest {

    @Mock
    private AttendanceCorrectionRequestRepository requestRepository;
    @Mock
    private AttendanceRecordRepository recordRepository;
    @Mock
    private AttendanceRecordCorrectionLogRepository logRepository;
    @Mock
    private InternalNotificationRepository notificationRepository;

    private final Instant fixedNow = Instant.parse("2026-11-08T18:00:00Z");
    private final Clock clock = Clock.fixed(fixedNow, ZoneOffset.UTC);

    private ApplyAttendanceCorrectionUseCase useCase;

    private final UUID orgId = UUID.randomUUID();
    private final UUID employeeId = UUID.randomUUID();
    private final UUID collaboratorUserId = UUID.randomUUID();
    private final UUID supervisorUserId = UUID.randomUUID();
    private final UUID supervisorEmployeeId = UUID.randomUUID();
    private final UUID recordId = UUID.randomUUID();
    private final UUID requestId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        useCase = new ApplyAttendanceCorrectionUseCase(
                requestRepository,
                recordRepository,
                logRepository,
                notificationRepository,
                clock
        );
    }

    @Test
    @DisplayName("Primera corrección de ENTRADA preserva original_clock_in_at y actualiza hora efectiva")
    void applyClockInCorrection_preservesOriginalClockInAndUpdatesEffective() {
        Instant originalIn = Instant.parse("2026-11-08T08:35:00Z");
        Instant originalOut = Instant.parse("2026-11-08T17:00:00Z");
        Instant newIn = Instant.parse("2026-11-08T08:00:00Z");

        AttendanceRecord initialRecord = new AttendanceRecord(
                recordId, orgId, employeeId, originalIn, originalOut,
                AttendanceRecordStatus.CERRADA, fixedNow.minusSeconds(3600), fixedNow.minusSeconds(3600),
                null, null, false, 0L
        );

        AttendanceCorrectionRequest initialRequest = AttendanceCorrectionRequest.createPending(
                requestId, orgId, employeeId, recordId, AttendanceCorrectionTargetField.ENTRADA,
                newIn, "Llegué a las 08:00 pero falló el escáner", collaboratorUserId, fixedNow.minusSeconds(1800)
        );

        when(requestRepository.findByIdWithLock(orgId, requestId)).thenReturn(Optional.of(initialRequest));
        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(initialRecord));
        when(logRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand command =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgId, requestId, supervisorUserId, supervisorEmployeeId,
                        AttendanceCorrectionTargetField.ENTRADA, newIn, "Aprobado tras revisar cámaras",
                        0L, 0L
                );

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionResult result = useCase.execute(command);

        assertThat(result.record().clockInAt()).isEqualTo(newIn);
        assertThat(result.record().originalClockInAt()).isEqualTo(originalIn);
        assertThat(result.record().originalClockOutAt()).isNull();
        assertThat(result.record().isCorrected()).isTrue();
        assertThat(result.record().lockVersion()).isEqualTo(1L);

        assertThat(result.request().status()).isEqualTo(AttendanceCorrectionRequestStatus.APLICADA);
        assertThat(result.request().reviewedByUserId()).isEqualTo(supervisorUserId);
        assertThat(result.request().reviewComment()).isEqualTo("Aprobado tras revisar cámaras");

        assertThat(result.log().previousValue()).isEqualTo(originalIn);
        assertThat(result.log().newValue()).isEqualTo(newIn);
        assertThat(result.log().targetField()).isEqualTo(AttendanceCorrectionTargetField.ENTRADA);
        assertThat(result.log().appliedByUserId()).isEqualTo(supervisorUserId);

        verify(recordRepository).updateCorrected(any(), eq(0L));
        verify(requestRepository).save(any());
        verify(logRepository).save(any());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<InternalNotification>> captor = ArgumentCaptor.forClass(List.class);
        verify(notificationRepository).saveAllIdempotent(captor.capture());
        List<InternalNotification> notifs = captor.getValue();
        assertThat(notifs).hasSize(1);
        InternalNotification notif = notifs.get(0);
        assertThat(notif.organizationId()).isEqualTo(orgId);
        assertThat(notif.recipientEmployeeId()).isEqualTo(employeeId);
        assertThat(notif.type()).isEqualTo(NotificationType.SOLICITUD_CORRECCION_ASISTENCIA_APLICADA);
        assertThat(notif.referenceId()).isEqualTo(requestId);
        assertThat(notif.title()).isEqualTo("Corrección de asistencia aplicada");
        assertThat(notif.message()).contains("entrada");
        assertThat(notif.message()).doesNotContain("Llegué a las 08:00 pero falló el escáner");
        assertThat(notif.message()).doesNotContain("Aprobado tras revisar cámaras");
    }

    @Test
    @DisplayName("Segunda corrección no sobreescribe original_clock_in_at registrado en la primera")
    void subsequentCorrection_preservesOriginalClockInWithoutOverwriting() {
        Instant originalIn = Instant.parse("2026-11-08T08:35:00Z");
        Instant firstCorrectedIn = Instant.parse("2026-11-08T08:05:00Z");
        Instant secondCorrectedIn = Instant.parse("2026-11-08T08:00:00Z");

        AttendanceRecord alreadyCorrectedRecord = new AttendanceRecord(
                recordId, orgId, employeeId, firstCorrectedIn, Instant.parse("2026-11-08T17:00:00Z"),
                AttendanceRecordStatus.CERRADA, fixedNow.minusSeconds(3600), fixedNow.minusSeconds(1800),
                originalIn, null, true, 1L
        );

        AttendanceCorrectionRequest secondRequest = AttendanceCorrectionRequest.createPending(
                requestId, orgId, employeeId, recordId, AttendanceCorrectionTargetField.ENTRADA,
                secondCorrectedIn, "Ajuste adicional", collaboratorUserId, fixedNow.minusSeconds(900)
        );

        when(requestRepository.findByIdWithLock(orgId, requestId)).thenReturn(Optional.of(secondRequest));
        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(alreadyCorrectedRecord));
        when(logRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand command =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgId, requestId, supervisorUserId, supervisorEmployeeId,
                        AttendanceCorrectionTargetField.ENTRADA, secondCorrectedIn, "Segundo ajuste verificado",
                        1L, 0L
                );

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionResult result = useCase.execute(command);

        // Invariante clave: originalClockInAt sigue siendo originalIn (08:35), NO firstCorrectedIn (08:05)
        assertThat(result.record().clockInAt()).isEqualTo(secondCorrectedIn);
        assertThat(result.record().originalClockInAt()).isEqualTo(originalIn);
        assertThat(result.record().lockVersion()).isEqualTo(2L);
        assertThat(result.log().previousValue()).isEqualTo(firstCorrectedIn);
        assertThat(result.log().newValue()).isEqualTo(secondCorrectedIn);
    }

    @Test
    @DisplayName("Corregir la SALIDA de una jornada ABIERTA la cierra coherentemente con estado CERRADA")
    void applyClockOutCorrection_openShift_closesShiftCoherently() {
        Instant inTime = Instant.parse("2026-11-08T08:00:00Z");
        Instant outTime = Instant.parse("2026-11-08T16:30:00Z");

        AttendanceRecord openRecord = new AttendanceRecord(
                recordId, orgId, employeeId, inTime, null,
                AttendanceRecordStatus.ABIERTA, fixedNow.minusSeconds(7200), fixedNow.minusSeconds(7200),
                null, null, false, 0L
        );

        AttendanceCorrectionRequest request = AttendanceCorrectionRequest.createPending(
                requestId, orgId, employeeId, recordId, AttendanceCorrectionTargetField.SALIDA,
                outTime, "Olvidé marcar salida al retirarme", collaboratorUserId, fixedNow.minusSeconds(3600)
        );

        when(requestRepository.findByIdWithLock(orgId, requestId)).thenReturn(Optional.of(request));
        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));
        when(logRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand command =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgId, requestId, supervisorUserId, supervisorEmployeeId,
                        AttendanceCorrectionTargetField.SALIDA, outTime, "Cierre autorizado por supervisor",
                        0L, 0L
                );

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionResult result = useCase.execute(command);

        assertThat(result.record().status()).isEqualTo(AttendanceRecordStatus.CERRADA);
        assertThat(result.record().clockOutAt()).isEqualTo(outTime);
        assertThat(result.record().originalClockOutAt()).isNull(); // no había salida previa
        assertThat(result.record().isCorrected()).isTrue();
        assertThat(result.log().previousValue()).isNull();
        assertThat(result.log().newValue()).isEqualTo(outTime);
    }

    @Test
    @DisplayName("Falla si la salida corregida es anterior a la entrada registrada")
    void applyClockOutCorrection_beforeClockIn_throwsChronologyException() {
        Instant inTime = Instant.parse("2026-11-08T08:00:00Z");
        Instant invalidOut = Instant.parse("2026-11-08T07:59:00Z");

        AttendanceRecord record = new AttendanceRecord(
                recordId, orgId, employeeId, inTime, null,
                AttendanceRecordStatus.ABIERTA, fixedNow.minusSeconds(7200), fixedNow.minusSeconds(7200),
                null, null, false, 0L
        );

        AttendanceCorrectionRequest request = AttendanceCorrectionRequest.createPending(
                requestId, orgId, employeeId, recordId, AttendanceCorrectionTargetField.SALIDA,
                invalidOut, "Error de tipeo", collaboratorUserId, fixedNow.minusSeconds(3600)
        );

        when(requestRepository.findByIdWithLock(orgId, requestId)).thenReturn(Optional.of(request));
        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(record));

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand command =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgId, requestId, supervisorUserId, supervisorEmployeeId,
                        AttendanceCorrectionTargetField.SALIDA, invalidOut, "Aprobación errónea",
                        0L, 0L
                );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(AttendanceRecordChronologyException.class)
                .hasMessageContaining("no puede ser anterior a la entrada registrada");
    }

    @Test
    @DisplayName("Falla si la entrada corregida es posterior a la salida registrada")
    void applyClockInCorrection_afterClockOut_throwsChronologyException() {
        Instant inTime = Instant.parse("2026-11-08T08:00:00Z");
        Instant outTime = Instant.parse("2026-11-08T17:00:00Z");
        Instant invalidIn = Instant.parse("2026-11-08T17:01:00Z");

        AttendanceRecord record = new AttendanceRecord(
                recordId, orgId, employeeId, inTime, outTime,
                AttendanceRecordStatus.CERRADA, fixedNow.minusSeconds(7200), fixedNow.minusSeconds(7200),
                null, null, false, 0L
        );

        AttendanceCorrectionRequest request = AttendanceCorrectionRequest.createPending(
                requestId, orgId, employeeId, recordId, AttendanceCorrectionTargetField.ENTRADA,
                invalidIn, "Error", collaboratorUserId, fixedNow.minusSeconds(3600)
        );

        when(requestRepository.findByIdWithLock(orgId, requestId)).thenReturn(Optional.of(request));
        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(record));

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand command =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgId, requestId, supervisorUserId, supervisorEmployeeId,
                        AttendanceCorrectionTargetField.ENTRADA, invalidIn, "Motivo",
                        0L, 0L
                );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(AttendanceRecordChronologyException.class)
                .hasMessageContaining("no puede ser posterior a la salida registrada");
    }

    @Test
    @DisplayName("Falla si la marcación corregida está en el futuro respecto al reloj del servidor")
    void applyCorrection_inFuture_throwsChronologyException() {
        Instant futureInstant = fixedNow.plusSeconds(120);

        AttendanceRecord record = new AttendanceRecord(
                recordId, orgId, employeeId, Instant.parse("2026-11-08T08:00:00Z"), null,
                AttendanceRecordStatus.ABIERTA, fixedNow.minusSeconds(7200), fixedNow.minusSeconds(7200),
                null, null, false, 0L
        );

        AttendanceCorrectionRequest request = AttendanceCorrectionRequest.createPending(
                requestId, orgId, employeeId, recordId, AttendanceCorrectionTargetField.SALIDA,
                futureInstant, "Salida futura", collaboratorUserId, fixedNow.minusSeconds(3600)
        );

        when(requestRepository.findByIdWithLock(orgId, requestId)).thenReturn(Optional.of(request));
        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(record));

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand command =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgId, requestId, supervisorUserId, supervisorEmployeeId,
                        AttendanceCorrectionTargetField.SALIDA, futureInstant, "Salida programada",
                        0L, 0L
                );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(AttendanceRecordChronologyException.class)
                .hasMessageContaining("No se permite registrar una marcación efectiva en el futuro");
    }

    @Test
    @DisplayName("Impide que un supervisor aplique su propia solicitud por userId")
    void applyCorrection_selfApplicationByUserId_throwsForbidden() {
        AttendanceCorrectionRequest request = AttendanceCorrectionRequest.createPending(
                requestId, orgId, employeeId, recordId, AttendanceCorrectionTargetField.ENTRADA,
                Instant.parse("2026-11-08T08:00:00Z"), "Olvidé marcar", collaboratorUserId, fixedNow.minusSeconds(3600)
        );

        when(requestRepository.findByIdWithLock(orgId, requestId)).thenReturn(Optional.of(request));

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand command =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgId, requestId, collaboratorUserId, supervisorEmployeeId,
                        AttendanceCorrectionTargetField.ENTRADA, Instant.parse("2026-11-08T08:00:00Z"), "Auto aprobación",
                        0L, 0L
                );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(SelfCorrectionApplicationForbiddenException.class)
                .hasMessageContaining("no puede aplicar correcciones sobre su propia solicitud");
    }

    @Test
    @DisplayName("Impide que un supervisor aplique su propia solicitud por employeeId")
    void applyCorrection_selfApplicationByEmployeeId_throwsForbidden() {
        AttendanceCorrectionRequest request = AttendanceCorrectionRequest.createPending(
                requestId, orgId, employeeId, recordId, AttendanceCorrectionTargetField.ENTRADA,
                Instant.parse("2026-11-08T08:00:00Z"), "Olvidé marcar", collaboratorUserId, fixedNow.minusSeconds(3600)
        );

        when(requestRepository.findByIdWithLock(orgId, requestId)).thenReturn(Optional.of(request));

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand command =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgId, requestId, supervisorUserId, employeeId, // mismo employeeId que la solicitud
                        AttendanceCorrectionTargetField.ENTRADA, Instant.parse("2026-11-08T08:00:00Z"), "Auto aprobación",
                        0L, 0L
                );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(SelfCorrectionApplicationForbiddenException.class)
                .hasMessageContaining("no puede aplicar correcciones sobre su propia solicitud");
    }

    @Test
    @DisplayName("Falla con conflicto si la versión de bloqueo del registro no coincide (concurrencia optimista)")
    void applyCorrection_recordLockVersionMismatch_throwsConflict() {
        AttendanceRecord record = new AttendanceRecord(
                recordId, orgId, employeeId, Instant.parse("2026-11-08T08:00:00Z"), null,
                AttendanceRecordStatus.ABIERTA, fixedNow.minusSeconds(7200), fixedNow.minusSeconds(7200),
                null, null, false, 2L // versión real es 2L
        );

        AttendanceCorrectionRequest request = AttendanceCorrectionRequest.createPending(
                requestId, orgId, employeeId, recordId, AttendanceCorrectionTargetField.ENTRADA,
                Instant.parse("2026-11-08T07:55:00Z"), "Ajuste", collaboratorUserId, fixedNow.minusSeconds(3600)
        );

        when(requestRepository.findByIdWithLock(orgId, requestId)).thenReturn(Optional.of(request));
        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(record));

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand command =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgId, requestId, supervisorUserId, supervisorEmployeeId,
                        AttendanceCorrectionTargetField.ENTRADA, Instant.parse("2026-11-08T07:55:00Z"), "Aprobado",
                        0L, // versión esperada es 0L (mismatch!)
                        0L
                );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(AttendanceRecordConflictException.class)
                .hasMessageContaining("ha sido modificado concurrentemente");
    }

    @Test
    @DisplayName("Falla con conflicto si la solicitud ya fue aplicada previamente")
    void applyCorrection_alreadyAppliedRequest_throwsConflict() {
        AttendanceCorrectionRequest appliedRequest = AttendanceCorrectionRequest.createPending(
                requestId, orgId, employeeId, recordId, AttendanceCorrectionTargetField.ENTRADA,
                Instant.parse("2026-11-08T08:00:00Z"), "Olvidé marcar", collaboratorUserId, fixedNow.minusSeconds(3600)
        ).markApplied(supervisorUserId, fixedNow.minusSeconds(100), "Ya aplicada");

        when(requestRepository.findByIdWithLock(orgId, requestId)).thenReturn(Optional.of(appliedRequest));

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand command =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgId, requestId, supervisorUserId, supervisorEmployeeId,
                        AttendanceCorrectionTargetField.ENTRADA, Instant.parse("2026-11-08T08:00:00Z"), "Reaplicar",
                        0L, 1L
                );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(AttendanceCorrectionRequestConflictException.class)
                .hasMessageContaining("Solo se pueden aplicar correcciones sobre solicitudes en estado PENDIENTE o REVISADA");
    }
}
