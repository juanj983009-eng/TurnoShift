package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordBreak;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.exceptions.AttendanceBreakConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceBreakNotFoundException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordChronologyException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotFoundException;
import com.turnoshift.attendance.domain.exceptions.NoOpenAttendanceRecordException;
import com.turnoshift.attendance.domain.exceptions.NoOpenBreakException;
import com.turnoshift.attendance.domain.ports.AttendanceRecordBreakRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: BreakOutUseCase - Fin de pausa intrajornada")
class BreakOutUseCaseTest {

    @Mock
    private AttendanceRecordRepository attendanceRecordRepository;
    @Mock
    private AttendanceRecordBreakRepository breakRepository;

    private final Instant breakInTime = Instant.parse("2026-11-10T14:00:00Z");
    private final Instant fixedNow = Instant.parse("2026-11-10T14:30:00Z");
    private final Clock clock = Clock.fixed(fixedNow, ZoneOffset.UTC);

    private BreakOutUseCase useCase;

    private final UUID orgId = UUID.randomUUID();
    private final UUID employeeId = UUID.randomUUID();
    private final UUID recordId = UUID.randomUUID();
    private final UUID breakId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        useCase = new BreakOutUseCase(attendanceRecordRepository, breakRepository, clock);
    }

    private AttendanceRecord createOpenRecord() {
        return new AttendanceRecord(
                recordId,
                orgId,
                employeeId,
                Instant.parse("2026-11-10T08:00:00Z"),
                null,
                AttendanceRecordStatus.ABIERTA,
                Instant.parse("2026-11-10T08:00:00Z"),
                Instant.parse("2026-11-10T08:00:00Z")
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
    @DisplayName("Debe finalizar pausa con éxito conservando instantes exactos del servidor")
    void shouldEndBreakSuccessfully() {
        AttendanceRecord openRecord = createOpenRecord();
        AttendanceRecordBreak openBreak = createOpenBreak();

        when(attendanceRecordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));
        when(breakRepository.findByIdWithLock(orgId, breakId)).thenReturn(Optional.of(openBreak));
        when(breakRepository.closeBreakIfOpen(eq(orgId), eq(breakId), eq(fixedNow), eq(fixedNow), eq(0L))).thenReturn(true);

        AttendanceRecordBreak result = useCase.execute(orgId, employeeId, recordId, breakId, 0L);

        assertThat(result).isNotNull();
        assertThat(result.id()).isEqualTo(breakId);
        assertThat(result.breakOutAt()).isEqualTo(fixedNow);
        assertThat(result.isOpen()).isFalse();
        assertThat(result.durationMinutes()).isEqualTo(30);

        verify(breakRepository).closeBreakIfOpen(orgId, breakId, fixedNow, fixedNow, 0L);
    }

    @Test
    @DisplayName("Debe lanzar excepción si el registro de jornada no existe")
    void shouldThrowWhenRecordNotFound() {
        when(attendanceRecordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> useCase.execute(orgId, employeeId, recordId, breakId, 0L))
                .isInstanceOf(AttendanceRecordNotFoundException.class)
                .hasMessageContaining(recordId.toString());
    }

    @Test
    @DisplayName("Debe lanzar excepción si la jornada pertenece a otro colaborador")
    void shouldThrowWhenRecordBelongsToAnotherEmployee() {
        UUID otherEmployeeId = UUID.randomUUID();
        AttendanceRecord otherRecord = new AttendanceRecord(
                recordId,
                orgId,
                otherEmployeeId,
                Instant.parse("2026-11-10T08:00:00Z"),
                null,
                AttendanceRecordStatus.ABIERTA,
                Instant.parse("2026-11-10T08:00:00Z"),
                Instant.parse("2026-11-10T08:00:00Z")
        );

        when(attendanceRecordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(otherRecord));

        assertThatThrownBy(() -> useCase.execute(orgId, employeeId, recordId, breakId, 0L))
                .isInstanceOf(AttendanceRecordNotFoundException.class);
    }

    @Test
    @DisplayName("Debe lanzar excepción si la jornada ya fue cerrada")
    void shouldThrowWhenRecordAlreadyClosed() {
        AttendanceRecord closedRecord = new AttendanceRecord(
                recordId,
                orgId,
                employeeId,
                Instant.parse("2026-11-10T08:00:00Z"),
                Instant.parse("2026-11-10T16:00:00Z"),
                AttendanceRecordStatus.CERRADA,
                Instant.parse("2026-11-10T08:00:00Z"),
                Instant.parse("2026-11-10T16:00:00Z")
        );

        when(attendanceRecordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(closedRecord));

        assertThatThrownBy(() -> useCase.execute(orgId, employeeId, recordId, breakId, 0L))
                .isInstanceOf(NoOpenAttendanceRecordException.class)
                .hasMessageContaining("cerrada previamente");
    }

    @Test
    @DisplayName("Debe lanzar excepción si la pausa no existe")
    void shouldThrowWhenBreakNotFound() {
        AttendanceRecord openRecord = createOpenRecord();

        when(attendanceRecordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));
        when(breakRepository.findByIdWithLock(orgId, breakId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> useCase.execute(orgId, employeeId, recordId, breakId, 0L))
                .isInstanceOf(AttendanceBreakNotFoundException.class)
                .hasMessageContaining(breakId.toString());
    }

    @Test
    @DisplayName("Debe lanzar excepción si la pausa no pertenece a la jornada indicada")
    void shouldThrowWhenBreakBelongsToAnotherRecord() {
        AttendanceRecord openRecord = createOpenRecord();
        UUID anotherRecordId = UUID.randomUUID();
        AttendanceRecordBreak foreignBreak = AttendanceRecordBreak.createOpen(
                breakId,
                orgId,
                anotherRecordId,
                employeeId,
                "ALMUERZO",
                true,
                breakInTime,
                breakInTime
        );

        when(attendanceRecordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));
        when(breakRepository.findByIdWithLock(orgId, breakId)).thenReturn(Optional.of(foreignBreak));

        assertThatThrownBy(() -> useCase.execute(orgId, employeeId, recordId, breakId, 0L))
                .isInstanceOf(AttendanceBreakNotFoundException.class)
                .hasMessageContaining("no pertenece a la jornada");
    }

    @Test
    @DisplayName("Debe lanzar excepción si la pausa ya está finalizada")
    void shouldThrowWhenBreakAlreadyClosed() {
        AttendanceRecord openRecord = createOpenRecord();
        AttendanceRecordBreak closedBreak = createOpenBreak().withBreakOut(
                Instant.parse("2026-11-10T14:15:00Z"),
                Instant.parse("2026-11-10T14:15:00Z")
        );

        when(attendanceRecordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));
        when(breakRepository.findByIdWithLock(orgId, breakId)).thenReturn(Optional.of(closedBreak));

        assertThatThrownBy(() -> useCase.execute(orgId, employeeId, recordId, breakId, 0L))
                .isInstanceOf(NoOpenBreakException.class)
                .hasMessageContaining("ya se encuentra finalizada");
    }

    @Test
    @DisplayName("Debe lanzar excepción cronológica si breakOut es anterior a breakIn")
    void shouldThrowWhenBreakOutBeforeBreakIn() {
        AttendanceRecord openRecord = createOpenRecord();
        Instant futureBreakIn = Instant.parse("2026-11-10T15:00:00Z"); // fixedNow es 14:30:00Z
        AttendanceRecordBreak breakWithFutureIn = AttendanceRecordBreak.createOpen(
                breakId,
                orgId,
                recordId,
                employeeId,
                "ALMUERZO",
                true,
                futureBreakIn,
                futureBreakIn
        );

        when(attendanceRecordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));
        when(breakRepository.findByIdWithLock(orgId, breakId)).thenReturn(Optional.of(breakWithFutureIn));

        assertThatThrownBy(() -> useCase.execute(orgId, employeeId, recordId, breakId, 0L))
                .isInstanceOf(AttendanceRecordChronologyException.class)
                .hasMessageContaining("no puede ser anterior al inicio");
    }

    @Test
    @DisplayName("Debe lanzar excepción de conflicto ante concurrencia u optimistic lock failure")
    void shouldThrowConflictWhenOptimisticLockFails() {
        AttendanceRecord openRecord = createOpenRecord();
        AttendanceRecordBreak openBreak = createOpenBreak();

        when(attendanceRecordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));
        when(breakRepository.findByIdWithLock(orgId, breakId)).thenReturn(Optional.of(openBreak));
        when(breakRepository.closeBreakIfOpen(eq(orgId), eq(breakId), eq(fixedNow), eq(fixedNow), eq(0L))).thenReturn(false);

        assertThatThrownBy(() -> useCase.execute(orgId, employeeId, recordId, breakId, 0L))
                .isInstanceOf(AttendanceBreakConflictException.class)
                .hasMessageContaining("modificación concurrente");
    }
}
