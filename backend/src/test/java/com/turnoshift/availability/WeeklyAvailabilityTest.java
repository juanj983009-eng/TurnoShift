package com.turnoshift.availability;

import com.turnoshift.availability.application.GetWeeklyAvailabilityUseCase;
import com.turnoshift.availability.application.UpdateWeeklyAvailabilityUseCase;
import com.turnoshift.availability.domain.InvalidAvailabilityException;
import com.turnoshift.availability.domain.WeeklyAvailabilityRepository;
import com.turnoshift.availability.domain.WeeklyAvailabilitySlot;
import com.turnoshift.availability.domain.WeeklyAvailabilitySlotCommand;
import com.turnoshift.availability.infrastructure.web.WeeklyAvailabilityController;
import com.turnoshift.availability.infrastructure.web.dto.UpdateWeeklyAvailabilityRequest;
import com.turnoshift.availability.infrastructure.web.dto.WeeklyAvailabilitySlotDto;
import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.schedule.domain.ports.EmployeeLinkRequiredException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Pruebas Unitarias del Módulo de Disponibilidad Recurrente Semanal")
class WeeklyAvailabilityTest {

    private UUID organizationId;
    private UUID employeeId;
    private UUID userId;
    private InMemoryWeeklyAvailabilityRepository repository;
    private GetWeeklyAvailabilityUseCase getUseCase;
    private UpdateWeeklyAvailabilityUseCase updateUseCase;
    private WeeklyAvailabilityController controller;

    @BeforeEach
    void setUp() {
        organizationId = UUID.randomUUID();
        employeeId = UUID.randomUUID();
        userId = UUID.randomUUID();
        repository = new InMemoryWeeklyAvailabilityRepository();
        getUseCase = new GetWeeklyAvailabilityUseCase(repository);
        updateUseCase = new UpdateWeeklyAvailabilityUseCase(repository);
        controller = new WeeklyAvailabilityController(getUseCase, updateUseCase);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void mockAuthentication(UUID orgId, UUID usrId, UUID empId, String role) {
        AuthenticatedIdentity identity = new AuthenticatedIdentity(
                usrId,
                orgId,
                "colaborador@ejemplo.com",
                "Colaborador Prueba",
                role,
                empId,
                1L,
                "Organización Demo",
                "America/Bogota"
        );
        TestingAuthenticationToken auth = new TestingAuthenticationToken(identity, null, List.of(() -> "ROLE_" + role));
        auth.setAuthenticated(true);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(auth);
        SecurityContextHolder.setContext(context);
    }

    // =========================================================================
    // 1. Validaciones del Modelo de Dominio
    // =========================================================================

    @Test
    @DisplayName("Franja de disponibilidad válida se crea correctamente")
    void slotValido() {
        UUID id = UUID.randomUUID();
        WeeklyAvailabilitySlot slot = new WeeklyAvailabilitySlot(
                id, organizationId, employeeId, 1, LocalTime.of(8, 0), LocalTime.of(16, 0)
        );

        assertThat(slot.id()).isEqualTo(id);
        assertThat(slot.dayOfWeek()).isEqualTo(1);
        assertThat(slot.startTime()).isEqualTo(LocalTime.of(8, 0));
        assertThat(slot.endTime()).isEqualTo(LocalTime.of(16, 0));
    }

    @Test
    @DisplayName("Día de la semana menor a 1 o mayor a 7 es rechazado")
    void diaInvalidoRechazado() {
        assertThatThrownBy(() -> new WeeklyAvailabilitySlot(
                UUID.randomUUID(), organizationId, employeeId, 0, LocalTime.of(8, 0), LocalTime.of(16, 0)
        )).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> new WeeklyAvailabilitySlot(
                UUID.randomUUID(), organizationId, employeeId, 8, LocalTime.of(8, 0), LocalTime.of(16, 0)
        )).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("startTime igual o posterior a endTime es rechazado")
    void horarioInvertidoRechazado() {
        assertThatThrownBy(() -> new WeeklyAvailabilitySlot(
                UUID.randomUUID(), organizationId, employeeId, 1, LocalTime.of(16, 0), LocalTime.of(8, 0)
        )).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> new WeeklyAvailabilitySlot(
                UUID.randomUUID(), organizationId, employeeId, 1, LocalTime.of(8, 0), LocalTime.of(8, 0)
        )).isInstanceOf(IllegalArgumentException.class);
    }

    // =========================================================================
    // 2. Casos de Uso
    // =========================================================================

    @Test
    @DisplayName("UpdateWeeklyAvailabilityUseCase reemplaza todas las franjas atómicamente")
    void actualizarFranjasExitoso() {
        List<WeeklyAvailabilitySlotCommand> commands = List.of(
                new WeeklyAvailabilitySlotCommand(1, LocalTime.of(8, 0), LocalTime.of(14, 0)),
                new WeeklyAvailabilitySlotCommand(3, LocalTime.of(10, 0), LocalTime.of(18, 0))
        );

        List<WeeklyAvailabilitySlot> resultado = updateUseCase.execute(organizationId, employeeId, commands);

        assertThat(resultado).hasSize(2);
        assertThat(resultado.get(0).dayOfWeek()).isEqualTo(1);
        assertThat(resultado.get(1).dayOfWeek()).isEqualTo(3);
    }

    @Test
    @DisplayName("UpdateWeeklyAvailabilityUseCase permite múltiples franjas en el mismo día")
    void multiplesFranjasMismoDiaPermitidas() {
        List<WeeklyAvailabilitySlotCommand> commands = List.of(
                new WeeklyAvailabilitySlotCommand(1, LocalTime.of(8, 0), LocalTime.of(12, 0)),
                new WeeklyAvailabilitySlotCommand(1, LocalTime.of(14, 0), LocalTime.of(18, 0)),
                new WeeklyAvailabilitySlotCommand(2, LocalTime.of(9, 0), LocalTime.of(17, 0))
        );

        List<WeeklyAvailabilitySlot> resultado = updateUseCase.execute(organizationId, employeeId, commands);

        assertThat(resultado).hasSize(3);
        assertThat(resultado.get(0).dayOfWeek()).isEqualTo(1);
        assertThat(resultado.get(0).startTime()).isEqualTo(LocalTime.of(8, 0));
        assertThat(resultado.get(0).endTime()).isEqualTo(LocalTime.of(12, 0));

        assertThat(resultado.get(1).dayOfWeek()).isEqualTo(1);
        assertThat(resultado.get(1).startTime()).isEqualTo(LocalTime.of(14, 0));
        assertThat(resultado.get(1).endTime()).isEqualTo(LocalTime.of(18, 0));

        assertThat(resultado.get(2).dayOfWeek()).isEqualTo(2);
    }

    @Test
    @DisplayName("UpdateWeeklyAvailabilityUseCase rechaza franjas solapadas en el mismo día")
    void franjasSolapadasMismoDiaRechazadas() {
        List<WeeklyAvailabilitySlotCommand> commands = List.of(
                new WeeklyAvailabilitySlotCommand(1, LocalTime.of(8, 0), LocalTime.of(14, 0)),
                new WeeklyAvailabilitySlotCommand(1, LocalTime.of(12, 0), LocalTime.of(18, 0))
        );

        assertThatThrownBy(() -> updateUseCase.execute(organizationId, employeeId, commands))
                .isInstanceOf(InvalidAvailabilityException.class)
                .hasMessageContaining("se solapan: 08:00-14:00 y 12:00-18:00");
    }

    // =========================================================================
    // 3. Controlador REST
    // =========================================================================

    @Test
    @DisplayName("getMyWeeklyAvailability requiere colaborador vinculado")
    void consultaRequiereColaboradorVinculado() {
        mockAuthentication(organizationId, userId, null, "COLABORADOR");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/me/weekly-availability");

        assertThatThrownBy(() -> controller.getMyWeeklyAvailability(request))
                .isInstanceOf(EmployeeLinkRequiredException.class);
    }

    @Test
    @DisplayName("updateMyWeeklyAvailability guarda y devuelve las franjas del colaborador")
    void actualizacionViaController() {
        mockAuthentication(organizationId, userId, employeeId, "COLABORADOR");
        MockHttpServletRequest request = new MockHttpServletRequest("PUT", "/api/v1/me/weekly-availability");

        UpdateWeeklyAvailabilityRequest body = new UpdateWeeklyAvailabilityRequest(List.of(
                new WeeklyAvailabilitySlotDto(1, "09:00", "17:00"),
                new WeeklyAvailabilitySlotDto(2, "09:00", "17:00")
        ));

        ResponseEntity<?> response = controller.updateMyWeeklyAvailability(body, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    @DisplayName("getEmployeeWeeklyAvailability devuelve franjas del colaborador para planificación")
    void consultaPorSupervisor() {
        mockAuthentication(organizationId, userId, null, "SUPERVISOR");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/employees/" + employeeId + "/weekly-availability");

        // Pre-poblar disponibilidad
        updateUseCase.execute(organizationId, employeeId, List.of(
                new WeeklyAvailabilitySlotCommand(5, LocalTime.of(12, 0), LocalTime.of(20, 0))
        ));

        ResponseEntity<?> response = controller.getEmployeeWeeklyAvailability(employeeId, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    // =========================================================================
    // Repositorio En Memoria para Pruebas Aisladas
    // =========================================================================

    private static class InMemoryWeeklyAvailabilityRepository implements WeeklyAvailabilityRepository {
        private final List<WeeklyAvailabilitySlot> storage = new ArrayList<>();

        @Override
        public List<WeeklyAvailabilitySlot> findByEmployee(UUID orgId, UUID empId) {
            return storage.stream()
                    .filter(s -> s.organizationId().equals(orgId) && s.employeeId().equals(empId))
                    .sorted((a, b) -> {
                        int dayCmp = Integer.compare(a.dayOfWeek(), b.dayOfWeek());
                        return dayCmp != 0 ? dayCmp : a.startTime().compareTo(b.startTime());
                    })
                    .toList();
        }

        @Override
        public void replaceSlots(UUID orgId, UUID empId, List<WeeklyAvailabilitySlotCommand> slots) {
            storage.removeIf(s -> s.organizationId().equals(orgId) && s.employeeId().equals(empId));
            for (WeeklyAvailabilitySlotCommand cmd : slots) {
                storage.add(new WeeklyAvailabilitySlot(
                        UUID.randomUUID(), orgId, empId, cmd.dayOfWeek(), cmd.startTime(), cmd.endTime()
                ));
            }
        }
    }
}
