package com.turnoshift.team.application;

import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.PublishedAssignmentCommitmentQueryPort;
import com.turnoshift.schedule.domain.ports.PublishedAssignmentConflictException;
import com.turnoshift.team.domain.DeactivationPreview;
import com.turnoshift.team.domain.Employee;
import com.turnoshift.team.domain.EmployeeNotFoundException;
import com.turnoshift.team.domain.EmployeeOptimisticLockException;
import com.turnoshift.team.domain.EmployeeRepository;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: DeactivateEmployeeUseCase y Preview")
class DeactivateEmployeeUseCaseTest {

    @Mock
    private EmployeeRepository employeeRepository;

    @Mock
    private PlanningOperationalLockPort planningOperationalLockPort;

    @Mock
    private PublishedAssignmentCommitmentQueryPort publishedAssignmentCommitmentQueryPort;

    private Clock clock;
    private DeactivateEmployeeUseCase useCase;

    private final UUID orgId = UUID.randomUUID();
    private final UUID empId = UUID.randomUUID();
    private final UUID posId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-09-16T12:00:00Z");

    @BeforeEach
    void setUp() {
        clock = Clock.fixed(now, ZoneOffset.UTC);
        useCase = new DeactivateEmployeeUseCase(
                employeeRepository,
                planningOperationalLockPort,
                publishedAssignmentCommitmentQueryPort,
                clock
        );
    }

    @Test
    @DisplayName("Falla si el empleado no existe")
    void empleadoNoExiste() {
        when(employeeRepository.findById(orgId, empId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> useCase.execute(orgId, empId, 0L))
                .isInstanceOf(EmployeeNotFoundException.class);
    }

    @Test
    @DisplayName("Falla si la versión esperada no coincide")
    void versionObsoleta() {
        Employee existing = new Employee(empId, orgId, "EMP-01", "Nombre", posId, siteId, true, 2L, now, now);
        when(employeeRepository.findById(orgId, empId)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> useCase.execute(orgId, empId, 1L))
                .isInstanceOf(EmployeeOptimisticLockException.class);
    }

    @Test
    @DisplayName("Si ya está inactivo y la versión esperada es correcta, retorna no-op sin modificar")
    void noOpValido() {
        Employee existing = new Employee(empId, orgId, "EMP-01", "Nombre", posId, siteId, false, 2L, now, now);
        when(employeeRepository.findById(orgId, empId)).thenReturn(Optional.of(existing));

        Employee result = useCase.execute(orgId, empId, 2L);

        assertThat(result).isEqualTo(existing);
        verify(employeeRepository, never()).update(any(), any(Long.class));
    }

    @Test
    @DisplayName("Desactivación exitosa: no toma lock de licencia y actualiza a inactivo")
    void desactivacionExitosa() {
        Employee existing = new Employee(empId, orgId, "EMP-01", "Nombre", posId, siteId, true, 0L, now, now);
        Employee deactivated = existing.changeStatus(false, now);

        when(employeeRepository.findById(orgId, empId)).thenReturn(Optional.of(existing));
        when(employeeRepository.update(any(), eq(0L))).thenReturn(Optional.of(deactivated));

        Employee result = useCase.execute(orgId, empId, 0L);

        assertThat(result.isActive()).isFalse();
        verify(planningOperationalLockPort).acquirePlanningLock(orgId);
        verify(employeeRepository, never()).acquireOrganizationLicenseLock(any());
        verify(employeeRepository).update(any(), eq(0L));
    }

    @Test
    @DisplayName("Desactivación bloqueada si tiene turnos publicados futuros")
    void desactivacionBloqueadaPorTurnosPublicadosFuturos() {
        Employee existing = new Employee(empId, orgId, "EMP-01", "Nombre", posId, siteId, true, 0L, now, now);
        when(employeeRepository.findById(orgId, empId)).thenReturn(Optional.of(existing));
        when(publishedAssignmentCommitmentQueryPort.hasFuturePublishedAssignmentsForEmployee(orgId, empId, now)).thenReturn(true);

        assertThatThrownBy(() -> useCase.execute(orgId, empId, 0L))
                .isInstanceOf(PublishedAssignmentConflictException.class)
                .hasMessageContaining("turnos publicados vigentes");

        verify(planningOperationalLockPort).acquirePlanningLock(orgId);
        verify(employeeRepository, never()).update(any(), any(Long.class));
    }

    @Test
    @DisplayName("Preview de desactivación devuelve canDeactivate=true y blockers vacío cuando no hay turnos")
    void previewDesactivacion() {
        Employee existing = new Employee(empId, orgId, "EMP-01", "Ana Gomez", posId, siteId, true, 0L, now, now);
        when(employeeRepository.findById(orgId, empId)).thenReturn(Optional.of(existing));
        when(publishedAssignmentCommitmentQueryPort.hasFuturePublishedAssignmentsForEmployee(orgId, empId, now)).thenReturn(false);

        DeactivationPreview preview = useCase.preview(orgId, empId);

        assertThat(preview.employeeId()).isEqualTo(empId);
        assertThat(preview.displayName()).isEqualTo("Ana Gomez");
        assertThat(preview.canDeactivate()).isTrue();
        assertThat(preview.blockers()).isEmpty();
    }

    @Test
    @DisplayName("Preview de desactivación incluye advertencia de bloqueo si tiene turnos publicados futuros")
    void previewDesactivacionConBloqueo() {
        Employee existing = new Employee(empId, orgId, "EMP-01", "Ana Gomez", posId, siteId, true, 0L, now, now);
        when(employeeRepository.findById(orgId, empId)).thenReturn(Optional.of(existing));
        when(publishedAssignmentCommitmentQueryPort.hasFuturePublishedAssignmentsForEmployee(orgId, empId, now)).thenReturn(true);

        DeactivationPreview preview = useCase.preview(orgId, empId);

        assertThat(preview.employeeId()).isEqualTo(empId);
        assertThat(preview.canDeactivate()).isFalse();
        assertThat(preview.blockers()).hasSize(1);
        assertThat(preview.blockers().get(0)).contains("turnos publicados vigentes");
    }
}
