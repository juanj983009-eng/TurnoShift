package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordBreak;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordChronologyException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotFoundException;
import com.turnoshift.attendance.domain.exceptions.InvalidAttendanceBreakTypeException;
import com.turnoshift.attendance.domain.exceptions.NoOpenAttendanceRecordException;
import com.turnoshift.attendance.domain.exceptions.OpenBreakExistsException;
import com.turnoshift.attendance.domain.ports.AttendanceRecordBreakRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordRepository;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakType;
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
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: BreakInUseCase - Inicio de pausa intrajornada")
class BreakInUseCaseTest {

    @Mock
    private AttendanceRecordRepository attendanceRecordRepository;
    @Mock
    private AttendanceRecordBreakRepository breakRepository;
    @Mock
    private OrganizationBreakTypeRepository breakTypeRepository;

    private final Instant fixedNow = Instant.parse("2026-11-10T14:30:00Z");
    private final Clock clock = Clock.fixed(fixedNow, ZoneOffset.UTC);

    private BreakInUseCase useCase;

    private final UUID orgId = UUID.randomUUID();
    private final UUID employeeId = UUID.randomUUID();
    private final UUID recordId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        useCase = new BreakInUseCase(attendanceRecordRepository, breakRepository, breakTypeRepository, clock);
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

    private OrganizationBreakType createActiveBreakType(String code, boolean computable) {
        return new OrganizationBreakType(
                UUID.randomUUID(),
                orgId,
                code,
                "Descanso Operativo",
                computable,
                true,
                true,
                0L,
                fixedNow,
                fixedNow
        );
    }

    @Test
    @DisplayName("Debe iniciar pausa con éxito y guardar snapshot de computabilidad")
    void shouldStartBreakSuccessfullyWithComputableSnapshot() {
        AttendanceRecord openRecord = createOpenRecord();
        OrganizationBreakType activeType = createActiveBreakType("ALMUERZO", true);

        when(attendanceRecordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));
        when(breakRepository.findOpenBreakByRecordId(orgId, recordId)).thenReturn(Optional.empty());
        when(breakTypeRepository.findByCode(orgId, "ALMUERZO")).thenReturn(Optional.of(activeType));
        when(breakRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        AttendanceRecordBreak result = useCase.execute(orgId, employeeId, recordId, "ALMUERZO");

        assertThat(result).isNotNull();
        assertThat(result.organizationId()).isEqualTo(orgId);
        assertThat(result.employeeId()).isEqualTo(employeeId);
        assertThat(result.attendanceRecordId()).isEqualTo(recordId);
        assertThat(result.breakType()).isEqualTo("ALMUERZO");
        assertThat(result.isComputable()).isTrue();
        assertThat(result.breakInAt()).isEqualTo(fixedNow);
        assertThat(result.breakOutAt()).isNull();
        assertThat(result.isOpen()).isTrue();

        ArgumentCaptor<AttendanceRecordBreak> captor = ArgumentCaptor.forClass(AttendanceRecordBreak.class);
        verify(breakRepository).save(captor.capture());
        assertThat(captor.getValue().isComputable()).isTrue();
    }

    @Test
    @DisplayName("Debe lanzar excepción si el registro de jornada no existe")
    void shouldThrowWhenRecordNotFound() {
        when(attendanceRecordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> useCase.execute(orgId, employeeId, recordId, "DESCANSO"))
                .isInstanceOf(AttendanceRecordNotFoundException.class);
    }

    @Test
    @DisplayName("Debe lanzar excepción si el registro pertenece a otro colaborador")
    void shouldThrowWhenRecordNotOwned() {
        AttendanceRecord otherRecord = new AttendanceRecord(
                recordId,
                orgId,
                UUID.randomUUID(), // Otro employeeId
                Instant.parse("2026-11-10T08:00:00Z"),
                null,
                AttendanceRecordStatus.ABIERTA,
                Instant.parse("2026-11-10T08:00:00Z"),
                Instant.parse("2026-11-10T08:00:00Z")
        );
        when(attendanceRecordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(otherRecord));

        assertThatThrownBy(() -> useCase.execute(orgId, employeeId, recordId, "DESCANSO"))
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

        assertThatThrownBy(() -> useCase.execute(orgId, employeeId, recordId, "DESCANSO"))
                .isInstanceOf(NoOpenAttendanceRecordException.class);
    }

    @Test
    @DisplayName("Debe rechazar con OpenBreakExistsException si ya existe una pausa abierta en la jornada")
    void shouldThrowWhenOpenBreakAlreadyExists() {
        AttendanceRecord openRecord = createOpenRecord();
        AttendanceRecordBreak existingOpenBreak = AttendanceRecordBreak.createOpen(
                UUID.randomUUID(),
                orgId,
                recordId,
                employeeId,
                "CAFE",
                false,
                Instant.parse("2026-11-10T10:00:00Z"),
                Instant.parse("2026-11-10T10:00:00Z")
        );

        when(attendanceRecordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));
        when(breakRepository.findOpenBreakByRecordId(orgId, recordId)).thenReturn(Optional.of(existingOpenBreak));

        assertThatThrownBy(() -> useCase.execute(orgId, employeeId, recordId, "ALMUERZO"))
                .isInstanceOf(OpenBreakExistsException.class)
                .hasMessageContaining("CAFE");
    }

    @Test
    @DisplayName("Debe rechazar con InvalidAttendanceBreakTypeException si el tipo de pausa no existe en catálogo")
    void shouldThrowWhenBreakTypeNotFound() {
        AttendanceRecord openRecord = createOpenRecord();

        when(attendanceRecordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));
        when(breakRepository.findOpenBreakByRecordId(orgId, recordId)).thenReturn(Optional.empty());
        when(breakTypeRepository.findByCode(orgId, "INEXISTENTE")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> useCase.execute(orgId, employeeId, recordId, "INEXISTENTE"))
                .isInstanceOf(InvalidAttendanceBreakTypeException.class)
                .hasMessageContaining("no existe en el catálogo");
    }

    @Test
    @DisplayName("Debe rechazar con InvalidAttendanceBreakTypeException si el tipo de pausa está inactivo")
    void shouldThrowWhenBreakTypeInactive() {
        AttendanceRecord openRecord = createOpenRecord();
        OrganizationBreakType inactiveType = new OrganizationBreakType(
                UUID.randomUUID(),
                orgId,
                "OBSOLETO",
                "Tipo Antiguo",
                false,
                false,
                false, // Inactivo
                0L,
                fixedNow,
                fixedNow
        );

        when(attendanceRecordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));
        when(breakRepository.findOpenBreakByRecordId(orgId, recordId)).thenReturn(Optional.empty());
        when(breakTypeRepository.findByCode(orgId, "OBSOLETO")).thenReturn(Optional.of(inactiveType));

        assertThatThrownBy(() -> useCase.execute(orgId, employeeId, recordId, "OBSOLETO"))
                .isInstanceOf(InvalidAttendanceBreakTypeException.class)
                .hasMessageContaining("se encuentra inactivo");
    }

    @Test
    @DisplayName("Debe rechazar si la hora de inicio de pausa es anterior a la entrada de la jornada")
    void shouldThrowWhenChronologyInvalid() {
        AttendanceRecord futureRecord = new AttendanceRecord(
                recordId,
                orgId,
                employeeId,
                Instant.parse("2026-11-10T15:00:00Z"), // Entrada después de fixedNow (14:30)
                null,
                AttendanceRecordStatus.ABIERTA,
                Instant.parse("2026-11-10T15:00:00Z"),
                Instant.parse("2026-11-10T15:00:00Z")
        );
        OrganizationBreakType activeType = createActiveBreakType("ALMUERZO", true);

        when(attendanceRecordRepository.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(futureRecord));
        when(breakRepository.findOpenBreakByRecordId(orgId, recordId)).thenReturn(Optional.empty());
        when(breakTypeRepository.findByCode(orgId, "ALMUERZO")).thenReturn(Optional.of(activeType));

        assertThatThrownBy(() -> useCase.execute(orgId, employeeId, recordId, "ALMUERZO"))
                .isInstanceOf(AttendanceRecordChronologyException.class)
                .hasMessageContaining("no puede ser anterior");
    }
}
