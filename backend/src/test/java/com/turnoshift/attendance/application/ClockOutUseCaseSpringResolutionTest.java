package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordBreak;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.exceptions.OpenBreakExistsException;
import com.turnoshift.attendance.domain.ports.AttendanceRecordBreakRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("Spring Context: Resolución e Inyección de Dependencias en ClockOutUseCase")
class ClockOutUseCaseSpringResolutionTest {

    @Test
    @DisplayName("Debe resolver ClockOutUseCase inyectando explícitamente AttendanceRecordBreakRepository mediante el constructor con @Autowired")
    void shouldResolveClockOutUseCaseBeanInjectingBreakRepository() {
        AttendanceRecordRepository recordRepo = mock(AttendanceRecordRepository.class);
        AttendanceRecordBreakRepository breakRepo = mock(AttendanceRecordBreakRepository.class);
        Clock clock = Clock.systemUTC();

        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(AttendanceRecordRepository.class, () -> recordRepo);
            context.registerBean(AttendanceRecordBreakRepository.class, () -> breakRepo);
            context.registerBean(Clock.class, () -> clock);
            context.register(ClockOutUseCase.class);
            context.refresh();

            ClockOutUseCase useCase = context.getBean(ClockOutUseCase.class);
            assertThat(useCase).isNotNull();

            // Verificar que breakRepo fue inyectado y opera activamente en la ejecución real:
            UUID orgId = UUID.randomUUID();
            UUID employeeId = UUID.randomUUID();
            UUID recordId = UUID.randomUUID();
            UUID breakId = UUID.randomUUID();
            Instant now = Instant.now();

            AttendanceRecord openRecord = new AttendanceRecord(
                    recordId,
                    orgId,
                    employeeId,
                    now.minusSeconds(3600),
                    null,
                    AttendanceRecordStatus.ABIERTA,
                    now.minusSeconds(3600),
                    now.minusSeconds(3600)
            );
            AttendanceRecordBreak openBreak = AttendanceRecordBreak.createOpen(
                    breakId,
                    orgId,
                    recordId,
                    employeeId,
                    "ALMUERZO",
                    true,
                    now.minusSeconds(600),
                    now.minusSeconds(600)
            );

            when(recordRepo.findByIdWithLock(orgId, recordId)).thenReturn(Optional.of(openRecord));
            when(breakRepo.findOpenBreakByRecordId(orgId, recordId)).thenReturn(Optional.of(openBreak));

            // Si el constructor 3-args no se hubiese usado, breakRepo sería nulo y no lanzaría OpenBreakExistsException
            assertThatThrownBy(() -> useCase.execute(orgId, employeeId, recordId))
                    .isInstanceOf(OpenBreakExistsException.class)
                    .satisfies(ex -> {
                        OpenBreakExistsException obe = (OpenBreakExistsException) ex;
                        assertThat(obe.getOpenBreakId()).isEqualTo(breakId);
                    });

            verify(breakRepo).findOpenBreakByRecordId(orgId, recordId);
        }
    }
}
