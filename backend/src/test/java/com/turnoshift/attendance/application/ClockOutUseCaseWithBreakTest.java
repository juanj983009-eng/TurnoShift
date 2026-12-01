package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordBreak;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.exceptions.AttendanceBreakConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceBreakNotFoundException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordChronologyException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordConflictException;
import com.turnoshift.attendance.domain.exceptions.NoOpenBreakException;
import com.turnoshift.attendance.domain.exceptions.OpenBreakExistsException;
import com.turnoshift.attendance.domain.ports.AttendanceRecordBreakRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: ClockOutUseCase con Pausas Intrajornada")
class ClockOutUseCaseWithBreakTest {

    @Mock
    private AttendanceRecordRepository recordRepository;
    @Mock
    private AttendanceRecordBreakRepository breakRepository;

    private final Instant shiftStart = Instant.parse("2026-11-10T08:00:00Z");
    private final Instant breakInTime = Instant.parse("2026-11-10T14:00:00Z");
    private final Instant fixedNow = Instant.parse("2026-11-10T16:00:00Z");
    private final Clock clock = Clock.fixed(fixedNow, ZoneOffset.UTC);

    private ClockOutUseCase useCase;

    private final UUID orgId = UUID.randomUUID();
    private final UUID employeeId = UUID.randomUUID();
    private final UUID recordId = UUID.randomUUID();
    private final UUID breakId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        useCase = new ClockOutUseCase(recordRepository, breakRepository, clock);
    }

    private AttendanceRecord createOpenRecord() {
        return new AttendanceRecord(
                recordId,
                orgId,
                employeeId,
                shiftStart,
                null,
                AttendanceRecordStatus.ABIERTA,
                shiftStart,
                shiftStart
        );
    }

    private AttendanceRecordBreak createOpenBreak() {
        return AttendanceRecordBreak.createOpen(
                breakId,
                orgId,
                recordId,
                employeeId,
                "ALMUERZO",
                true,
                breakInTime,
                breakInTime
        );
    }

    @Test
    @DisplayName("Debe rechazar salida normal con OpenBreakExistsException si hay una pausa abierta")
    void shouldRejectNormalClockOutWhenBreakIsOpen() {
        AttendanceRecord openRecord = createOpenRecord();
        AttendanceRecordBreak openBreak = createOpenBreak();

        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));
        when(breakRepository.findOpenBreakByRecordId(orgId, recordId)).thenReturn(Optional.of(openBreak));

        assertThatThrownBy(() -> useCase.execute(orgId, employeeId, recordId))
                .isInstanceOf(OpenBreakExistsException.class)
                .satisfies(ex -> {
                    OpenBreakExistsException obe = (OpenBreakExistsException) ex;
                    assertThat(obe.getOpenBreakId()).isEqualTo(breakId);
                    assertThat(obe.getOpenBreakType()).isEqualTo("ALMUERZO");
                    assertThat(obe.getOpenBreakInAt()).isEqualTo(breakInTime);
                    assertThat(obe.getOpenBreakLockVersion()).isEqualTo(0L);
                });
    }

    @Test
    @DisplayName("Debe ejecutar salida compuesta cerrando pausa y jornada con el mismo instante exacto del servidor")
    void shouldPerformCompoundExitClosingBreakAndShiftAtSameInstant() {
        AttendanceRecord openRecord = createOpenRecord();
        AttendanceRecordBreak openBreak = createOpenBreak();

        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));
        when(breakRepository.findByIdWithLock(orgId, breakId)).thenReturn(Optional.of(openBreak));
        when(breakRepository.closeBreakIfOpen(eq(orgId), eq(breakId), eq(fixedNow), eq(fixedNow), eq(0L))).thenReturn(true);
        when(recordRepository.closeIfOpen(eq(orgId), eq(recordId), eq(fixedNow), eq(fixedNow))).thenReturn(true);

        AttendanceRecord result = useCase.execute(
                orgId,
                employeeId,
                recordId,
                0L,
                true,
                breakId,
                0L
        );

        assertThat(result).isNotNull();
        assertThat(result.clockOutAt()).isEqualTo(fixedNow);
        assertThat(result.status()).isEqualTo(AttendanceRecordStatus.CERRADA);

        verify(breakRepository).closeBreakIfOpen(orgId, breakId, fixedNow, fixedNow, 0L);
        verify(recordRepository).closeIfOpen(orgId, recordId, fixedNow, fixedNow);
    }

    @Test
    @DisplayName("Debe rechazar salida compuesta si faltan datos obligatorios (breakId, recordLockVersion o breakLockVersion)")
    void shouldThrowWhenCompoundExitLacksMandatoryFields() {
        // Falta attendanceBreakId
        assertThatThrownBy(() -> useCase.execute(
                orgId,
                employeeId,
                recordId,
                0L,
                true,
                null,
                0L
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("attendanceBreakId");

        // Falta expectedRecordLockVersion
        assertThatThrownBy(() -> useCase.execute(
                orgId,
                employeeId,
                recordId,
                null,
                true,
                breakId,
                0L
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("expectedRecordLockVersion");

        // Falta expectedBreakLockVersion
        assertThatThrownBy(() -> useCase.execute(
                orgId,
                employeeId,
                recordId,
                0L,
                true,
                breakId,
                null
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("expectedBreakLockVersion");

        verify(recordRepository, never()).closeIfOpen(any(), any(), any(), any());
        verify(breakRepository, never()).closeBreakIfOpen(any(), any(), any(), any(), anyLong());
    }

    @Test
    @DisplayName("Debe rechazar salida compuesta con conflicto si la versión de la jornada está desactualizada")
    void shouldThrowConflictWhenRecordLockVersionIsOutdated() {
        AttendanceRecord openRecord = createOpenRecord(); // lockVersion es 0L

        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));

        assertThatThrownBy(() -> useCase.execute(
                orgId,
                employeeId,
                recordId,
                1L, // Versión esperada desactualizada (1L vs 0L)
                true,
                breakId,
                0L
        )).isInstanceOf(AttendanceRecordConflictException.class)
                .hasMessageContaining("no coincide con la versión esperada");

        verify(breakRepository, never()).closeBreakIfOpen(any(), any(), any(), any(), anyLong());
        verify(recordRepository, never()).closeIfOpen(any(), any(), any(), any());
    }

    @Test
    @DisplayName("Debe rechazar salida compuesta si la pausa identificada ya terminó (no convierte en salida normal)")
    void shouldThrowNoOpenBreakExceptionWhenIdentifiedBreakIsAlreadyClosed() {
        AttendanceRecord openRecord = createOpenRecord();
        Instant breakOutTime = breakInTime.plus(Duration.ofMinutes(30));
        AttendanceRecordBreak closedBreak = new AttendanceRecordBreak(
                breakId,
                orgId,
                recordId,
                employeeId,
                "ALMUERZO",
                breakInTime,
                breakOutTime,
                true,
                breakInTime,
                breakOutTime
        );

        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));
        when(breakRepository.findByIdWithLock(orgId, breakId)).thenReturn(Optional.of(closedBreak));

        assertThatThrownBy(() -> useCase.execute(
                orgId,
                employeeId,
                recordId,
                0L,
                true,
                breakId,
                0L
        )).isInstanceOf(NoOpenBreakException.class)
                .hasMessageContaining("ya se encuentra finalizada o anulada");

        // Verificación estricta: NO debe convertir la petición silenciosamente en una salida normal
        verify(breakRepository, never()).closeBreakIfOpen(any(), any(), any(), any(), anyLong());
        verify(recordRepository, never()).closeIfOpen(any(), any(), any(), any());
    }

    @Test
    @DisplayName("Debe rechazar salida compuesta con conflicto si la versión de la pausa está desactualizada")
    void shouldThrowConflictWhenBreakLockVersionIsOutdated() {
        AttendanceRecord openRecord = createOpenRecord();
        AttendanceRecordBreak openBreak = createOpenBreak(); // lockVersion es 0L

        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));
        when(breakRepository.findByIdWithLock(orgId, breakId)).thenReturn(Optional.of(openBreak));

        assertThatThrownBy(() -> useCase.execute(
                orgId,
                employeeId,
                recordId,
                0L,
                true,
                breakId,
                5L // Versión desactualizada
        )).isInstanceOf(AttendanceBreakConflictException.class)
                .hasMessageContaining("no coincide con la versión esperada");

        verify(breakRepository, never()).closeBreakIfOpen(any(), any(), any(), any(), anyLong());
        verify(recordRepository, never()).closeIfOpen(any(), any(), any(), any());
    }

    @Test
    @DisplayName("Debe rechazar salida compuesta si la pausa no existe o pertenece a otra jornada")
    void shouldThrowWhenCompoundExitSpecifiedWrongBreakId() {
        AttendanceRecord openRecord = createOpenRecord();
        UUID wrongBreakId = UUID.randomUUID();

        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));
        when(breakRepository.findByIdWithLock(orgId, wrongBreakId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> useCase.execute(
                orgId,
                employeeId,
                recordId,
                0L,
                true,
                wrongBreakId,
                0L
        )).isInstanceOf(AttendanceBreakNotFoundException.class)
                .hasMessageContaining("No se encontró la pausa con ID");
    }

    @Test
    @DisplayName("Debe rechazar salida compuesta si la pausa pertenece a otro colaborador u otra jornada")
    void shouldThrowWhenCompoundExitBreakBelongsToAnotherRecordOrEmployee() {
        AttendanceRecord openRecord = createOpenRecord();
        UUID otherRecordId = UUID.randomUUID();
        AttendanceRecordBreak alienBreak = AttendanceRecordBreak.createOpen(
                breakId,
                orgId,
                otherRecordId,
                employeeId,
                "ALMUERZO",
                true,
                breakInTime,
                breakInTime
        );

        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));
        when(breakRepository.findByIdWithLock(orgId, breakId)).thenReturn(Optional.of(alienBreak));

        assertThatThrownBy(() -> useCase.execute(
                orgId,
                employeeId,
                recordId,
                0L,
                true,
                breakId,
                0L
        )).isInstanceOf(AttendanceBreakNotFoundException.class)
                .hasMessageContaining("no pertenece a la jornada indicada");
    }

    @Test
    @DisplayName("Debe rechazar salida compuesta si la hora del servidor es anterior al inicio de la pausa")
    void shouldThrowWhenClockOutIsBeforeBreakIn() {
        AttendanceRecord openRecord = createOpenRecord();
        Instant futureBreakIn = Instant.parse("2026-11-10T16:30:00Z"); // fixedNow es 16:00:00Z
        AttendanceRecordBreak openBreak = AttendanceRecordBreak.createOpen(
                breakId,
                orgId,
                recordId,
                employeeId,
                "ALMUERZO",
                true,
                futureBreakIn,
                futureBreakIn
        );

        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));
        when(breakRepository.findByIdWithLock(orgId, breakId)).thenReturn(Optional.of(openBreak));

        assertThatThrownBy(() -> useCase.execute(
                orgId,
                employeeId,
                recordId,
                0L,
                true,
                breakId,
                0L
        )).isInstanceOf(AttendanceRecordChronologyException.class)
                .hasMessageContaining("no puede ser anterior al inicio de la pausa abierta");
    }

    @Test
    @DisplayName("Debe rechazar salida compuesta con conflicto si falla el lock concurrente de la pausa")
    void shouldThrowConflictWhenBreakConcurrencyFailsDuringCompoundExit() {
        AttendanceRecord openRecord = createOpenRecord();
        AttendanceRecordBreak openBreak = createOpenBreak();

        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));
        when(breakRepository.findByIdWithLock(orgId, breakId)).thenReturn(Optional.of(openBreak));
        when(breakRepository.closeBreakIfOpen(eq(orgId), eq(breakId), eq(fixedNow), eq(fixedNow), eq(0L))).thenReturn(false);

        assertThatThrownBy(() -> useCase.execute(
                orgId,
                employeeId,
                recordId,
                0L,
                true,
                breakId,
                0L
        )).isInstanceOf(AttendanceBreakConflictException.class)
                .hasMessageContaining("modificación concurrente");
    }

    @Test
    @DisplayName("Debe permitir salida normal cuando no existe ninguna pausa abierta")
    void shouldSucceedNormalClockOutWhenNoOpenBreakExists() {
        AttendanceRecord openRecord = createOpenRecord();

        when(recordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));
        when(breakRepository.findOpenBreakByRecordId(orgId, recordId)).thenReturn(Optional.empty());
        when(recordRepository.closeIfOpen(eq(orgId), eq(recordId), eq(fixedNow), eq(fixedNow))).thenReturn(true);

        AttendanceRecord result = useCase.execute(orgId, employeeId, recordId);

        assertThat(result).isNotNull();
        assertThat(result.clockOutAt()).isEqualTo(fixedNow);
        assertThat(result.status()).isEqualTo(AttendanceRecordStatus.CERRADA);

        verify(recordRepository).closeIfOpen(orgId, recordId, fixedNow, fixedNow);
    }
}
