package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceCorrectionRequest;
import com.turnoshift.attendance.domain.AttendanceCorrectionRequestStatus;
import com.turnoshift.attendance.domain.AttendanceCorrectionTargetField;
import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordBreak;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakType;
import com.turnoshift.attendance.domain.exceptions.AttendanceBreakConflictException;
import com.turnoshift.attendance.domain.exceptions.BreakOutsideAttendanceBoundsException;
import com.turnoshift.attendance.domain.exceptions.InvalidAttendanceCorrectionRequestException;
import com.turnoshift.attendance.domain.ports.AttendanceCorrectionRequestRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordBreakRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordCorrectionLogRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordRepository;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakTypeRepository;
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
import java.util.Collections;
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
@DisplayName("Unit: ApplyAttendanceCorrectionUseCase - Pausas intrajornada y auditoría")
class ApplyAttendanceCorrectionWithBreaksTest {

    @Mock
    private AttendanceCorrectionRequestRepository requestRepository;

    @Mock
    private AttendanceRecordRepository recordRepository;

    @Mock
    private AttendanceRecordBreakRepository breakRepository;

    @Mock
    private OrganizationBreakTypeRepository breakTypeRepository;

    @Mock
    private AttendanceRecordCorrectionLogRepository logRepository;

    private ApplyAttendanceCorrectionUseCase useCase;

    private final UUID orgId = UUID.randomUUID();
    private final UUID empId = UUID.randomUUID();
    private final UUID supervisorUserId = UUID.randomUUID();
    private final UUID supervisorEmpId = UUID.randomUUID();
    private final UUID collaboratorUserId = UUID.randomUUID();
    private final UUID recordId = UUID.randomUUID();
    private final UUID requestId = UUID.randomUUID();
    private final UUID breakId = UUID.randomUUID();

    private final Instant now = Instant.parse("2026-11-10T15:00:00Z");
    private final Clock fixedClock = Clock.fixed(now, ZoneOffset.UTC);

    private final Instant shiftStart = Instant.parse("2026-11-10T08:00:00Z");
    private final Instant shiftEnd = Instant.parse("2026-11-10T17:00:00Z");

    @BeforeEach
    void setUp() {
        useCase = new ApplyAttendanceCorrectionUseCase(
                requestRepository,
                recordRepository,
                breakRepository,
                breakTypeRepository,
                logRepository,
                null,
                fixedClock
        );
    }

    private AttendanceRecord createSampleRecord() {
        return new AttendanceRecord(
                recordId,
                orgId,
                empId,
                shiftStart,
                shiftEnd,
                AttendanceRecordStatus.CERRADA,
                shiftStart,
                shiftEnd,
                shiftStart,
                shiftEnd,
                false,
                1L
        );
    }

    @Test
    @DisplayName("PAUSA_AGREGAR: Agrega pausa omitida resolviendo computabilidad desde el catálogo")
    void apply_pausaAgregar_savesBreakWithCatalogComputability() {
        AttendanceRecord record = createSampleRecord();
        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(record));

        Instant breakIn = Instant.parse("2026-11-10T12:00:00Z");
        Instant breakOut = Instant.parse("2026-11-10T13:00:00Z");

        AttendanceCorrectionRequest request = new AttendanceCorrectionRequest(
                requestId,
                orgId,
                empId,
                recordId,
                AttendanceCorrectionTargetField.PAUSA_AGREGAR,
                breakIn,
                "Se olvidó marcar el almuerzo",
                AttendanceCorrectionRequestStatus.PENDIENTE,
                null,
                null,
                null,
                collaboratorUserId,
                now.minusSeconds(3600),
                now.minusSeconds(3600),
                0L,
                null,
                "ALMUERZO",
                breakOut
        );
        when(requestRepository.findByIdWithLock(orgId, requestId)).thenReturn(Optional.of(request));
        when(breakRepository.findByRecordId(orgId, recordId)).thenReturn(Collections.emptyList());

        // El catálogo backend determina que ALMUERZO no es computable
        OrganizationBreakType lunchType = OrganizationBreakType.create(
                orgId, "ALMUERZO", "Almuerzo regular", false, false
        );
        when(breakTypeRepository.findByCode(orgId, "ALMUERZO")).thenReturn(Optional.of(lunchType));

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand command =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgId,
                        requestId,
                        supervisorUserId,
                        supervisorEmpId,
                        AttendanceCorrectionTargetField.PAUSA_AGREGAR,
                        breakIn,
                        "Aprobado según bitácora de portería",
                        1L,
                        0L,
                        null,
                        null,
                        breakOut,
                        "ALMUERZO"
                );

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionResult result = useCase.execute(command);

        assertThat(result.request().status()).isEqualTo(AttendanceCorrectionRequestStatus.APLICADA);

        ArgumentCaptor<AttendanceRecordBreak> breakCaptor = ArgumentCaptor.forClass(AttendanceRecordBreak.class);
        verify(breakRepository).save(breakCaptor.capture());
        AttendanceRecordBreak savedBreak = breakCaptor.getValue();

        assertThat(savedBreak.breakType()).isEqualTo("ALMUERZO");
        assertThat(savedBreak.breakInAt()).isEqualTo(breakIn);
        assertThat(savedBreak.breakOutAt()).isEqualTo(breakOut);
        assertThat(savedBreak.isComputable()).isFalse(); // Resuelto por el catálogo backend
        assertThat(savedBreak.isCorrected()).isTrue();
    }

    @Test
    @DisplayName("PAUSA_ANULAR: Preserva el registro inmutable marcándolo como anulado (no elimina evidencia)")
    void apply_pausaAnular_marksCancelledWithoutDeletingRow() {
        AttendanceRecord record = createSampleRecord();
        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(record));

        Instant breakIn = Instant.parse("2026-11-10T10:00:00Z");
        Instant breakOut = Instant.parse("2026-11-10T10:15:00Z");

        AttendanceRecordBreak existingBreak = new AttendanceRecordBreak(
                breakId, orgId, recordId, empId, "DESCANSO",
                breakIn, breakOut, true, false, null, null, null, null, null, false, 0L, breakIn, breakOut
        );
        when(breakRepository.findByIdWithLock(orgId, breakId)).thenReturn(Optional.of(existingBreak));
        when(breakRepository.updateCorrected(any(), eq(0L))).thenReturn(true);

        AttendanceCorrectionRequest request = new AttendanceCorrectionRequest(
                requestId,
                orgId,
                empId,
                recordId,
                AttendanceCorrectionTargetField.PAUSA_ANULAR,
                null,
                "Marcación de pausa duplicada por error",
                AttendanceCorrectionRequestStatus.PENDIENTE,
                null,
                null,
                null,
                collaboratorUserId,
                now.minusSeconds(3600),
                now.minusSeconds(3600),
                0L,
                breakId,
                "DESCANSO",
                null
        );
        when(requestRepository.findByIdWithLock(orgId, requestId)).thenReturn(Optional.of(request));

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand command =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgId,
                        requestId,
                        supervisorUserId,
                        supervisorEmpId,
                        AttendanceCorrectionTargetField.PAUSA_ANULAR,
                        null,
                        "Verificado que fue marcación accidental",
                        1L,
                        0L,
                        breakId,
                        0L,
                        null,
                        "DESCANSO"
                );

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionResult result = useCase.execute(command);

        assertThat(result.request().status()).isEqualTo(AttendanceCorrectionRequestStatus.APLICADA);

        ArgumentCaptor<AttendanceRecordBreak> breakCaptor = ArgumentCaptor.forClass(AttendanceRecordBreak.class);
        verify(breakRepository).updateCorrected(breakCaptor.capture(), eq(0L));
        AttendanceRecordBreak cancelledBreak = breakCaptor.getValue();

        assertThat(cancelledBreak.isCancelled()).isTrue();
        assertThat(cancelledBreak.cancelledAt()).isEqualTo(now);
        assertThat(cancelledBreak.cancelledByUserId()).isEqualTo(supervisorUserId);
        assertThat(cancelledBreak.cancellationReason()).isEqualTo("Verificado que fue marcación accidental");
    }

    @Test
    @DisplayName("Invariante temporal: Rechaza mover la salida a una hora que deje pausas activas fuera de límites")
    void apply_shiftExitBeforeBreak_throwsBreakOutsideAttendanceBounds() {
        AttendanceRecord record = createSampleRecord();
        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(record));

        Instant breakIn = Instant.parse("2026-11-10T14:00:00Z");
        Instant breakOut = Instant.parse("2026-11-10T15:00:00Z");

        AttendanceRecordBreak existingBreak = new AttendanceRecordBreak(
                breakId, orgId, recordId, empId, "ALMUERZO",
                breakIn, breakOut, false, false, null, null, null, null, null, false, 0L, breakIn, breakOut
        );
        when(breakRepository.findByRecordId(orgId, recordId)).thenReturn(List.of(existingBreak));

        // Se solicita cambiar la SALIDA a las 13:30 (antes del fin del almuerzo que es a las 15:00)
        Instant newShiftExit = Instant.parse("2026-11-10T13:30:00Z");

        AttendanceCorrectionRequest request = new AttendanceCorrectionRequest(
                requestId,
                orgId,
                empId,
                recordId,
                AttendanceCorrectionTargetField.SALIDA,
                newShiftExit,
                "Salí antes por permiso",
                AttendanceCorrectionRequestStatus.PENDIENTE,
                null,
                null,
                null,
                collaboratorUserId,
                now.minusSeconds(3600),
                now.minusSeconds(3600),
                0L
        );
        when(requestRepository.findByIdWithLock(orgId, requestId)).thenReturn(Optional.of(request));

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand command =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgId,
                        requestId,
                        supervisorUserId,
                        supervisorEmpId,
                        AttendanceCorrectionTargetField.SALIDA,
                        newShiftExit,
                        "Autorizado",
                        1L,
                        0L
                );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(BreakOutsideAttendanceBoundsException.class)
                .hasMessageContaining("dejaría la pausa")
                .hasMessageContaining("fuera de los límites");
    }

    @Test
    @DisplayName("Concurrencia optimista: Falla con AttendanceBreakConflictException si la pausa fue modificada")
    void apply_breakLockConflict_throwsAttendanceBreakConflictException() {
        AttendanceRecord record = createSampleRecord();
        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(record));

        Instant breakIn = Instant.parse("2026-11-10T10:00:00Z");
        Instant breakOut = Instant.parse("2026-11-10T10:15:00Z");

        AttendanceRecordBreak existingBreak = new AttendanceRecordBreak(
                breakId, orgId, recordId, empId, "DESCANSO",
                breakIn, breakOut, true, false, null, null, null, null, null, false, 0L, breakIn, breakOut
        );
        when(breakRepository.findByIdWithLock(orgId, breakId)).thenReturn(Optional.of(existingBreak));
        // Simular que otra transacción actualizó la versión (retorna false)
        when(breakRepository.updateCorrected(any(), eq(0L))).thenReturn(false);

        AttendanceCorrectionRequest request = new AttendanceCorrectionRequest(
                requestId,
                orgId,
                empId,
                recordId,
                AttendanceCorrectionTargetField.PAUSA_ANULAR,
                null,
                "Anulación",
                AttendanceCorrectionRequestStatus.PENDIENTE,
                null,
                null,
                null,
                collaboratorUserId,
                now.minusSeconds(3600),
                now.minusSeconds(3600),
                0L,
                breakId,
                "DESCANSO",
                null
        );
        when(requestRepository.findByIdWithLock(orgId, requestId)).thenReturn(Optional.of(request));

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand command =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgId,
                        requestId,
                        supervisorUserId,
                        supervisorEmpId,
                        AttendanceCorrectionTargetField.PAUSA_ANULAR,
                        null,
                        "Anulación aprobada",
                        1L,
                        0L,
                        breakId,
                        0L,
                        null,
                        "DESCANSO"
                );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(AttendanceBreakConflictException.class)
                .hasMessageContaining("concurrencia");
    }

    @Test
    @DisplayName("Solapamiento: Rechaza agregar una pausa que se solape con otra existente activa")
    void apply_pausaAgregar_overlappingWithExistingBreak_throwsInvalidAttendanceCorrectionRequestException() {
        AttendanceRecord record = createSampleRecord();
        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(record));

        Instant break1In = Instant.parse("2026-11-10T12:00:00Z");
        Instant break1Out = Instant.parse("2026-11-10T13:00:00Z");

        AttendanceRecordBreak existingBreak = new AttendanceRecordBreak(
                breakId, orgId, recordId, empId, "ALMUERZO",
                break1In, break1Out, false, false, null, null, null, null, null, false, 0L, break1In, break1Out
        );
        when(breakRepository.findByRecordId(orgId, recordId)).thenReturn(List.of(existingBreak));

        // Intento de agregar pausa entre 12:30 y 13:30 (se solapa con [12:00, 13:00])
        Instant newBreakIn = Instant.parse("2026-11-10T12:30:00Z");
        Instant newBreakOut = Instant.parse("2026-11-10T13:30:00Z");

        AttendanceCorrectionRequest request = new AttendanceCorrectionRequest(
                requestId,
                orgId,
                empId,
                recordId,
                AttendanceCorrectionTargetField.PAUSA_AGREGAR,
                newBreakIn,
                "Intento solapado",
                AttendanceCorrectionRequestStatus.PENDIENTE,
                null,
                null,
                null,
                collaboratorUserId,
                now.minusSeconds(3600),
                now.minusSeconds(3600),
                0L,
                null,
                "DESCANSO",
                newBreakOut
        );
        when(requestRepository.findByIdWithLock(orgId, requestId)).thenReturn(Optional.of(request));

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand command =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgId,
                        requestId,
                        supervisorUserId,
                        supervisorEmpId,
                        AttendanceCorrectionTargetField.PAUSA_AGREGAR,
                        newBreakIn,
                        "Aprobado",
                        1L,
                        0L,
                        null,
                        null,
                        newBreakOut,
                        "DESCANSO"
                );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(InvalidAttendanceCorrectionRequestException.class)
                .hasMessageContaining("solapa con una pausa existente");
    }

    @Test
    @DisplayName("PAUSA_ANULAR: Rechaza si expectedBreakLockVersion está ausente")
    void apply_pausaAnular_missingBreakLockVersion_throwsInvalidAttendanceCorrectionRequestException() {
        AttendanceRecord record = createSampleRecord();
        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(record));

        Instant breakIn = Instant.parse("2026-11-10T10:00:00Z");
        Instant breakOut = Instant.parse("2026-11-10T10:15:00Z");

        AttendanceRecordBreak existingBreak = new AttendanceRecordBreak(
                breakId, orgId, recordId, empId, "DESCANSO",
                breakIn, breakOut, true, false, null, null, null, null, null, false, 2L, breakIn, breakOut
        );
        when(breakRepository.findByIdWithLock(orgId, breakId)).thenReturn(Optional.of(existingBreak));

        AttendanceCorrectionRequest request = new AttendanceCorrectionRequest(
                requestId,
                orgId,
                empId,
                recordId,
                AttendanceCorrectionTargetField.PAUSA_ANULAR,
                null,
                "Anulación",
                AttendanceCorrectionRequestStatus.PENDIENTE,
                null,
                null,
                null,
                collaboratorUserId,
                now.minusSeconds(3600),
                now.minusSeconds(3600),
                0L,
                breakId,
                "DESCANSO",
                null
        );
        when(requestRepository.findByIdWithLock(orgId, requestId)).thenReturn(Optional.of(request));

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand command =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgId,
                        requestId,
                        supervisorUserId,
                        supervisorEmpId,
                        AttendanceCorrectionTargetField.PAUSA_ANULAR,
                        null,
                        "Anulación aprobada",
                        1L,
                        0L,
                        breakId,
                        null, // expectedBreakLockVersion ausente
                        null,
                        "DESCANSO"
                );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(InvalidAttendanceCorrectionRequestException.class)
                .hasMessageContaining("expectedBreakLockVersion");
    }

    @Test
    @DisplayName("PAUSA_ANULAR: Rechaza si expectedBreakLockVersion está desactualizada (conflicto de concurrencia)")
    void apply_pausaAnular_outdatedBreakLockVersion_throwsAttendanceBreakConflictException() {
        AttendanceRecord record = createSampleRecord();
        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(record));

        Instant breakIn = Instant.parse("2026-11-10T10:00:00Z");
        Instant breakOut = Instant.parse("2026-11-10T10:15:00Z");

        // Versión real en base de datos es 2L
        AttendanceRecordBreak existingBreak = new AttendanceRecordBreak(
                breakId, orgId, recordId, empId, "DESCANSO",
                breakIn, breakOut, true, false, null, null, null, null, null, false, 2L, breakIn, breakOut
        );
        when(breakRepository.findByIdWithLock(orgId, breakId)).thenReturn(Optional.of(existingBreak));

        AttendanceCorrectionRequest request = new AttendanceCorrectionRequest(
                requestId,
                orgId,
                empId,
                recordId,
                AttendanceCorrectionTargetField.PAUSA_ANULAR,
                null,
                "Anulación",
                AttendanceCorrectionRequestStatus.PENDIENTE,
                null,
                null,
                null,
                collaboratorUserId,
                now.minusSeconds(3600),
                now.minusSeconds(3600),
                0L,
                breakId,
                "DESCANSO",
                null
        );
        when(requestRepository.findByIdWithLock(orgId, requestId)).thenReturn(Optional.of(request));

        // El comando envía versión 1L (desactualizada respecto a 2L)
        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand command =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgId,
                        requestId,
                        supervisorUserId,
                        supervisorEmpId,
                        AttendanceCorrectionTargetField.PAUSA_ANULAR,
                        null,
                        "Anulación aprobada",
                        1L,
                        0L,
                        breakId,
                        1L, // desactualizada
                        null,
                        "DESCANSO"
                );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(AttendanceBreakConflictException.class)
                .hasMessageContaining("concurrentemente");
    }

    @Test
    @DisplayName("PAUSA_INICIO: Rechaza si expectedBreakLockVersion está ausente")
    void apply_pausaInicio_missingBreakLockVersion_throwsInvalidAttendanceCorrectionRequestException() {
        AttendanceRecord record = createSampleRecord();
        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(record));

        Instant breakIn = Instant.parse("2026-11-10T10:00:00Z");
        Instant breakOut = Instant.parse("2026-11-10T10:15:00Z");

        AttendanceRecordBreak existingBreak = new AttendanceRecordBreak(
                breakId, orgId, recordId, empId, "DESCANSO",
                breakIn, breakOut, true, false, null, null, null, null, null, false, 0L, breakIn, breakOut
        );
        when(breakRepository.findByIdWithLock(orgId, breakId)).thenReturn(Optional.of(existingBreak));

        Instant newBreakIn = Instant.parse("2026-11-10T10:05:00Z");
        AttendanceCorrectionRequest request = new AttendanceCorrectionRequest(
                requestId,
                orgId,
                empId,
                recordId,
                AttendanceCorrectionTargetField.PAUSA_INICIO,
                newBreakIn,
                "Corrección inicio",
                AttendanceCorrectionRequestStatus.PENDIENTE,
                null,
                null,
                null,
                collaboratorUserId,
                now.minusSeconds(3600),
                now.minusSeconds(3600),
                0L,
                breakId,
                "DESCANSO",
                null
        );
        when(requestRepository.findByIdWithLock(orgId, requestId)).thenReturn(Optional.of(request));

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand command =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgId,
                        requestId,
                        supervisorUserId,
                        supervisorEmpId,
                        AttendanceCorrectionTargetField.PAUSA_INICIO,
                        newBreakIn,
                        "Aprobado inicio",
                        1L,
                        0L,
                        breakId,
                        null, // expectedBreakLockVersion ausente
                        null,
                        "DESCANSO"
                );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(InvalidAttendanceCorrectionRequestException.class)
                .hasMessageContaining("expectedBreakLockVersion");
    }

    @Test
    @DisplayName("PAUSA_FIN: Rechaza si expectedBreakLockVersion está ausente")
    void apply_pausaFin_missingBreakLockVersion_throwsInvalidAttendanceCorrectionRequestException() {
        AttendanceRecord record = createSampleRecord();
        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(record));

        Instant breakIn = Instant.parse("2026-11-10T10:00:00Z");
        Instant breakOut = Instant.parse("2026-11-10T10:15:00Z");

        AttendanceRecordBreak existingBreak = new AttendanceRecordBreak(
                breakId, orgId, recordId, empId, "DESCANSO",
                breakIn, breakOut, true, false, null, null, null, null, null, false, 0L, breakIn, breakOut
        );
        when(breakRepository.findByIdWithLock(orgId, breakId)).thenReturn(Optional.of(existingBreak));

        Instant newBreakOut = Instant.parse("2026-11-10T10:20:00Z");
        AttendanceCorrectionRequest request = new AttendanceCorrectionRequest(
                requestId,
                orgId,
                empId,
                recordId,
                AttendanceCorrectionTargetField.PAUSA_FIN,
                newBreakOut,
                "Corrección fin",
                AttendanceCorrectionRequestStatus.PENDIENTE,
                null,
                null,
                null,
                collaboratorUserId,
                now.minusSeconds(3600),
                now.minusSeconds(3600),
                0L,
                breakId,
                "DESCANSO",
                null
        );
        when(requestRepository.findByIdWithLock(orgId, requestId)).thenReturn(Optional.of(request));

        ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand command =
                new ApplyAttendanceCorrectionUseCase.ApplyAttendanceCorrectionCommand(
                        orgId,
                        requestId,
                        supervisorUserId,
                        supervisorEmpId,
                        AttendanceCorrectionTargetField.PAUSA_FIN,
                        newBreakOut,
                        "Aprobado fin",
                        1L,
                        0L,
                        breakId,
                        null, // expectedBreakLockVersion ausente
                        null,
                        "DESCANSO"
                );

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(InvalidAttendanceCorrectionRequestException.class)
                .hasMessageContaining("expectedBreakLockVersion");
    }
}

