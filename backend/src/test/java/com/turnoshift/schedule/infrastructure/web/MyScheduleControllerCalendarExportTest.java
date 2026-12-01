package com.turnoshift.schedule.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.schedule.application.GetMyWeeklyScheduleUseCase;
import com.turnoshift.schedule.application.MyPublishedShiftItem;
import com.turnoshift.schedule.application.MyScheduleStatus;
import com.turnoshift.schedule.application.MyWeeklyScheduleView;
import com.turnoshift.schedule.domain.ports.EmployeeLinkRequiredException;
import com.turnoshift.schedule.infrastructure.icalendar.MyScheduleIcalendarExporter;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: MyScheduleController — Descarga de Horario Personal en iCalendar (.ics)")
class MyScheduleControllerCalendarExportTest {

    @Mock
    private GetMyWeeklyScheduleUseCase getMyWeeklyScheduleUseCase;

    private MyScheduleIcalendarExporter icalendarExporter;
    private MyScheduleController controller;

    private final UUID userId = UUID.randomUUID();
    private final UUID orgId = UUID.randomUUID();
    private final UUID employeeId = UUID.randomUUID();
    private final LocalDate weekStart = LocalDate.of(2026, 11, 9); // Lunes

    @BeforeEach
    void setUp() {
        icalendarExporter = new MyScheduleIcalendarExporter();
        controller = new MyScheduleController(getMyWeeklyScheduleUseCase, icalendarExporter);

        SecurityContext securityContext = SecurityContextHolder.createEmptyContext();
        AuthenticatedIdentity identity = new AuthenticatedIdentity(
                userId,
                orgId,
                "colab@turnoshift.com",
                "Colaborador Test",
                "COLABORADOR",
                employeeId,
                1L,
                "Empresa Demo",
                "America/Bogota"
        );
        Authentication auth = new UsernamePasswordAuthenticationToken(
                identity,
                null,
                List.of(new SimpleGrantedAuthority("ROLE_COLABORADOR"))
        );
        securityContext.setAuthentication(auth);
        SecurityContextHolder.setContext(securityContext);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Descarga exitosa de .ics con 200 OK y cabeceras de adjunto cuando hay turnos personales publicados")
    void downloadMyScheduleIcs_returns200AndAttachment_whenShiftsExist() {
        UUID assignmentId = UUID.randomUUID();
        ZoneId bogota = ZoneId.of("America/Bogota");
        Instant start = ZonedDateTime.of(2026, 11, 9, 8, 0, 0, 0, bogota).toInstant();
        Instant end = ZonedDateTime.of(2026, 11, 9, 16, 0, 0, 0, bogota).toInstant();

        MyPublishedShiftItem shift = new MyPublishedShiftItem(
                assignmentId,
                start,
                end,
                480,
                "Cajero Principal"
        );

        MyWeeklyScheduleView view = new MyWeeklyScheduleView(
                weekStart,
                weekStart.plusDays(7),
                "Sede Central",
                "America/Bogota",
                MyScheduleStatus.PUBLISHED,
                1,
                Instant.now(),
                480,
                List.of(shift)
        );

        when(getMyWeeklyScheduleUseCase.execute(orgId, userId, employeeId, weekStart)).thenReturn(view);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/my/schedule/calendar.ics");
        ResponseEntity<?> response = controller.downloadMyScheduleIcs("2026-11-09", request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE)).isEqualTo("text/calendar; charset=UTF-8");
        assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).isEqualTo("attachment; filename=\"mi-horario-2026-11-09.ics\"");
        assertThat(response.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");

        byte[] body = (byte[]) response.getBody();
        assertThat(body).isNotNull();
        String icsText = new String(body, StandardCharsets.UTF_8);
        assertThat(icsText).contains("BEGIN:VCALENDAR");
        assertThat(icsText).contains("SUMMARY:Turno: Cajero Principal");
        assertThat(icsText).contains("UID:turnoshift-shift-" + assignmentId + "@turnoshift.com");
        assertThat(icsText).contains("END:VCALENDAR");
    }

    @Test
    @DisplayName("Retorna 409 Conflict cuando la semana aún no ha sido publicada oficialmente")
    void downloadMyScheduleIcs_returns409_whenScheduleNotPublished() {
        MyWeeklyScheduleView view = new MyWeeklyScheduleView(
                weekStart,
                weekStart.plusDays(7),
                "Sede Central",
                "America/Bogota",
                MyScheduleStatus.UNPUBLISHED,
                null,
                null,
                0,
                List.of()
        );

        when(getMyWeeklyScheduleUseCase.execute(orgId, userId, employeeId, weekStart)).thenReturn(view);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/my/schedule/calendar.ics");
        ResponseEntity<?> response = controller.downloadMyScheduleIcs("2026-11-09", request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ProblemDetailDto problem = (ProblemDetailDto) response.getBody();
        assertThat(problem).isNotNull();
        assertThat(problem.code()).isEqualTo("NO_PUBLISHED_SCHEDULE");
        assertThat(problem.title()).isEqualTo("Sin horario publicado");
        assertThat(problem.detail()).contains("No existe un horario publicado para la semana seleccionada");
    }

    @Test
    @DisplayName("Retorna 409 Conflict cuando la semana está publicada pero el colaborador no tiene turnos")
    void downloadMyScheduleIcs_returns409_whenNoAssignedShifts() {
        MyWeeklyScheduleView view = new MyWeeklyScheduleView(
                weekStart,
                weekStart.plusDays(7),
                "Sede Central",
                "America/Bogota",
                MyScheduleStatus.PUBLISHED_EMPTY,
                1,
                Instant.now(),
                0,
                List.of()
        );

        when(getMyWeeklyScheduleUseCase.execute(orgId, userId, employeeId, weekStart)).thenReturn(view);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/my/schedule/calendar.ics");
        ResponseEntity<?> response = controller.downloadMyScheduleIcs("2026-11-09", request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ProblemDetailDto problem = (ProblemDetailDto) response.getBody();
        assertThat(problem).isNotNull();
        assertThat(problem.code()).isEqualTo("NO_ASSIGNED_SHIFTS");
        assertThat(problem.title()).isEqualTo("Sin turnos asignados");
        assertThat(problem.detail()).contains("No tienes turnos programados");
    }

    @Test
    @DisplayName("Garantiza aislamiento estricto: consulta usando el employeeId del colaborador autenticado")
    void downloadMyScheduleIcs_enforcesCollaboratorIsolation() {
        ZoneId bogota = ZoneId.of("America/Bogota");
        Instant start = ZonedDateTime.of(2026, 11, 9, 8, 0, 0, 0, bogota).toInstant();
        Instant end = ZonedDateTime.of(2026, 11, 9, 16, 0, 0, 0, bogota).toInstant();

        MyPublishedShiftItem shift = new MyPublishedShiftItem(
                UUID.randomUUID(),
                start,
                end,
                480,
                "Enfermero"
        );

        MyWeeklyScheduleView view = new MyWeeklyScheduleView(
                weekStart,
                weekStart.plusDays(7),
                "Hospital",
                "America/Bogota",
                MyScheduleStatus.PUBLISHED,
                1,
                Instant.now(),
                480,
                List.of(shift)
        );

        when(getMyWeeklyScheduleUseCase.execute(orgId, userId, employeeId, weekStart)).thenReturn(view);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/my/schedule/calendar.ics");
        controller.downloadMyScheduleIcs("2026-11-09", request);

        // Verifica que la invocación utiliza estrictamente el employeeId del contexto autenticado
        verify(getMyWeeklyScheduleUseCase).execute(orgId, userId, employeeId, weekStart);
    }

    @Test
    @DisplayName("Retorna 401 Unauthorized si la petición no cuenta con sesión autenticada")
    void downloadMyScheduleIcs_returns401_whenNoSession() {
        SecurityContextHolder.clearContext();

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/my/schedule/calendar.ics");
        ResponseEntity<?> response = controller.downloadMyScheduleIcs("2026-11-09", request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        ProblemDetailDto problem = (ProblemDetailDto) response.getBody();
        assertThat(problem).isNotNull();
        assertThat(problem.code()).isEqualTo("SESSION_REQUIRED");
    }

    @Test
    @DisplayName("Lanza 403 Forbidden EmployeeLinkRequiredException si el usuario no tiene colaborador vinculado")
    void downloadMyScheduleIcs_throws403_whenUserHasNoEmployeeLink() {
        SecurityContext securityContext = SecurityContextHolder.createEmptyContext();
        AuthenticatedIdentity identityWithoutEmployee = new AuthenticatedIdentity(
                userId,
                orgId,
                "admin@turnoshift.com",
                "Admin Sin Empleado",
                "ADMINISTRADOR",
                null, // Sin colaborador vinculado
                1L,
                "Empresa Demo",
                "America/Bogota"
        );
        securityContext.setAuthentication(new UsernamePasswordAuthenticationToken(identityWithoutEmployee, null));
        SecurityContextHolder.setContext(securityContext);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/my/schedule/calendar.ics");
        assertThatThrownBy(() -> controller.downloadMyScheduleIcs("2026-11-09", request))
                .isInstanceOf(EmployeeLinkRequiredException.class)
                .hasMessageContaining("Se requiere un colaborador vinculado");
    }

    @Test
    @DisplayName("Retorna 400 Bad Request si la fecha de semana no corresponde a un lunes")
    void downloadMyScheduleIcs_returns400_whenWeekStartIsNotMonday() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/my/schedule/calendar.ics");
        // 2026-11-10 es martes
        ResponseEntity<?> response = controller.downloadMyScheduleIcs("2026-11-10", request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ProblemDetailDto problem = (ProblemDetailDto) response.getBody();
        assertThat(problem).isNotNull();
        assertThat(problem.code()).isEqualTo("INVALID_SCHEDULE_WEEK_START");
    }
}
