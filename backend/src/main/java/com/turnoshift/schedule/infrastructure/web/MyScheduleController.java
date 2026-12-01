package com.turnoshift.schedule.infrastructure.web;

import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.schedule.application.GetMyWeeklyScheduleUseCase;
import com.turnoshift.schedule.application.MyScheduleStatus;
import com.turnoshift.schedule.application.MyWeeklyScheduleView;
import com.turnoshift.schedule.domain.ScheduleDataAccessException;
import com.turnoshift.schedule.domain.ScheduleDomainException;
import com.turnoshift.schedule.domain.ports.EmployeeLinkRequiredException;
import com.turnoshift.schedule.domain.ports.InvalidScheduleWeekStartException;
import com.turnoshift.schedule.infrastructure.icalendar.MyScheduleIcalendarExporter;
import com.turnoshift.schedule.infrastructure.web.dto.MyWeeklyScheduleResponse;
import com.turnoshift.security.SecurityProblemHandlers.ProblemDetailDto;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Controlador REST para la consulta personal de horarios semanales publicados (I3.1-c).
 *
 * <p>Aplica aislamiento multi-tenant estricto y resolución segura del colaborador:
 * {@code employeeId} se obtiene obligatoriamente del {@link AuthenticatedIdentity}
 * de la sesión autenticada en el SecurityContext, nunca de un parámetro manipulable por el cliente.
 */
@RestController
public class MyScheduleController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json;charset=UTF-8");

    private final GetMyWeeklyScheduleUseCase getMyWeeklyScheduleUseCase;
    private final MyScheduleIcalendarExporter icalendarExporter;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public MyScheduleController(GetMyWeeklyScheduleUseCase getMyWeeklyScheduleUseCase) {
        this(getMyWeeklyScheduleUseCase, new MyScheduleIcalendarExporter());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public MyScheduleController(
            GetMyWeeklyScheduleUseCase getMyWeeklyScheduleUseCase,
            MyScheduleIcalendarExporter icalendarExporter
    ) {
        this.getMyWeeklyScheduleUseCase = Objects.requireNonNull(getMyWeeklyScheduleUseCase, "getMyWeeklyScheduleUseCase no puede ser nulo");
        this.icalendarExporter = Objects.requireNonNull(icalendarExporter, "icalendarExporter no puede ser nulo");
    }

    /**
     * Consulta el horario semanal publicado para el colaborador autenticado.
     *
     * @param weekStartParam fecha de inicio de semana (formato YYYY-MM-DD, lunes)
     * @param httpRequest    petición HTTP para contexto del ProblemDetail
     * @return 200 OK con el horario personal o Problem Details en caso de error
     */
    @GetMapping("/api/v1/my/schedule")
    public ResponseEntity<?> getMyWeeklySchedule(
            @RequestParam(name = "weekStart", required = false) String weekStartParam,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (identity.employeeId() == null) {
            throw new EmployeeLinkRequiredException(
                    "Se requiere un colaborador vinculado a la cuenta para consultar el horario personal (HTTP 403)"
            );
        }

        if (weekStartParam == null || weekStartParam.isBlank()) {
            return validationFailedResponse(httpRequest, "El parámetro 'weekStart' es obligatorio.");
        }

        LocalDate weekStart;
        try {
            weekStart = LocalDate.parse(weekStartParam.trim());
        } catch (DateTimeParseException e) {
            return validationFailedResponse(httpRequest, "El parámetro 'weekStart' debe tener el formato YYYY-MM-DD.");
        }

        if (weekStart.getDayOfWeek() != DayOfWeek.MONDAY) {
            return invalidWeekStartResponse(httpRequest, "La semana de planificación debe iniciar obligatoriamente en lunes. Fecha recibida: " + weekStart);
        }

        MyWeeklyScheduleView view = getMyWeeklyScheduleUseCase.execute(
                identity.organizationId(),
                identity.userId(),
                identity.employeeId(),
                weekStart
        );

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(MyWeeklyScheduleResponse.from(view));
    }

    /**
     * Descarga el horario personal de la semana publicada en formato iCalendar (.ics).
     *
     * @param weekStartParam fecha de inicio de semana (formato YYYY-MM-DD, lunes)
     * @param httpRequest    petición HTTP para contexto del ProblemDetail
     * @return 200 OK con el archivo .ics o Problem Details (400, 401, 403, 409)
     */
    @GetMapping(value = {"/api/v1/my/schedule/calendar.ics", "/api/v1/my/schedule/export.ics"})
    public ResponseEntity<?> downloadMyScheduleIcs(
            @RequestParam(name = "weekStart", required = false) String weekStartParam,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        if (identity.employeeId() == null) {
            throw new EmployeeLinkRequiredException(
                    "Se requiere un colaborador vinculado a la cuenta para consultar el horario personal (HTTP 403)"
            );
        }

        if (weekStartParam == null || weekStartParam.isBlank()) {
            return validationFailedResponse(httpRequest, "El parámetro 'weekStart' es obligatorio.");
        }

        LocalDate weekStart;
        try {
            weekStart = LocalDate.parse(weekStartParam.trim());
        } catch (DateTimeParseException e) {
            return validationFailedResponse(httpRequest, "El parámetro 'weekStart' debe tener el formato YYYY-MM-DD.");
        }

        if (weekStart.getDayOfWeek() != DayOfWeek.MONDAY) {
            return invalidWeekStartResponse(httpRequest, "La semana de planificación debe iniciar obligatoriamente en lunes. Fecha recibida: " + weekStart);
        }

        MyWeeklyScheduleView view = getMyWeeklyScheduleUseCase.execute(
                identity.organizationId(),
                identity.userId(),
                identity.employeeId(),
                weekStart
        );

        // Si la semana no está publicada, evitar generar eventos ficticios y responder conflicto
        if (view.scheduleStatus() == MyScheduleStatus.UNPUBLISHED) {
            return buildProblemResponse(
                    HttpStatus.CONFLICT,
                    "/problems/no-published-schedule",
                    "Sin horario publicado",
                    "No existe un horario publicado para la semana seleccionada. La exportación solo está disponible para horarios oficiales publicados.",
                    "NO_PUBLISHED_SCHEDULE",
                    httpRequest
            );
        }

        // Si no tiene turnos personales asignados, informar claramente y evitar generar eventos ficticios
        if (view.scheduleStatus() == MyScheduleStatus.PUBLISHED_EMPTY || view.shifts().isEmpty()) {
            return buildProblemResponse(
                    HttpStatus.CONFLICT,
                    "/problems/no-assigned-shifts",
                    "Sin turnos asignados",
                    "No tienes turnos programados en la publicación oficial de esta semana.",
                    "NO_ASSIGNED_SHIFTS",
                    httpRequest
            );
        }

        byte[] icsBytes = icalendarExporter.export(view);
        String filename = String.format("mi-horario-%s.ics", weekStart);

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, "text/calendar; charset=UTF-8")
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(icsBytes);
    }

    // =========================================================================
    // Manejo de Excepciones (RFC 9457 Problem Details)
    // =========================================================================

    @ExceptionHandler(EmployeeLinkRequiredException.class)
    public ResponseEntity<ProblemDetailDto> handleEmployeeLinkRequired(HttpServletRequest request, EmployeeLinkRequiredException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new ProblemDetailDto(
                        "/problems/employee-link-required",
                        "Colaborador vinculado requerido",
                        HttpStatus.FORBIDDEN.value(),
                        ex.getMessage(),
                        request.getRequestURI(),
                        "EMPLOYEE_LINK_REQUIRED",
                        UUID.randomUUID().toString(),
                        List.of()
                ));
    }

    @ExceptionHandler(InvalidScheduleWeekStartException.class)
    public ResponseEntity<ProblemDetailDto> handleInvalidWeekStart(HttpServletRequest request, InvalidScheduleWeekStartException ex) {
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "/problems/invalid-schedule-week-start", "Semana inválida", ex.getMessage(), "INVALID_SCHEDULE_WEEK_START", request);
    }

    @ExceptionHandler(ScheduleDataAccessException.class)
    public ResponseEntity<ProblemDetailDto> handleDataAccessException(HttpServletRequest request, ScheduleDataAccessException ex) {
        return buildProblemResponse(HttpStatus.SERVICE_UNAVAILABLE, "/problems/service-unavailable", "Servicio no disponible", "El servicio no está disponible temporalmente. Intente más tarde.", "SERVICE_UNAVAILABLE", request);
    }

    @ExceptionHandler(ScheduleDomainException.class)
    public ResponseEntity<ProblemDetailDto> handleScheduleDomainException(HttpServletRequest request, ScheduleDomainException ex) {
        return buildProblemResponse(HttpStatus.CONFLICT, "/problems/conflict", "Conflicto en la consulta de horario", ex.getMessage(), "CONFLICT", request);
    }

    // =========================================================================
    // Auxiliares
    // =========================================================================

    private Optional<AuthenticatedIdentity> getAuthenticatedIdentity() {
        Authentication auth = securityContextHolderStrategy.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedIdentity identity) {
            return Optional.of(identity);
        }
        return Optional.empty();
    }

    private ResponseEntity<ProblemDetailDto> buildProblemResponse(
            HttpStatus status, String type, String title, String detail, String code, HttpServletRequest request
    ) {
        return ResponseEntity.status(status)
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new ProblemDetailDto(
                        type,
                        title,
                        status.value(),
                        detail,
                        request.getRequestURI(),
                        code,
                        UUID.randomUUID().toString(),
                        List.of()
                ));
    }

    private ResponseEntity<ProblemDetailDto> validationFailedResponse(HttpServletRequest request, String detail) {
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "/problems/validation-failed", "Error de validación", detail, "VALIDATION_FAILED", request);
    }

    private ResponseEntity<ProblemDetailDto> invalidWeekStartResponse(HttpServletRequest request, String detail) {
        return buildProblemResponse(HttpStatus.BAD_REQUEST, "/problems/invalid-schedule-week-start", "Semana inválida", detail, "INVALID_SCHEDULE_WEEK_START", request);
    }

    private ResponseEntity<ProblemDetailDto> sessionRequiredResponse(HttpServletRequest request) {
        return buildProblemResponse(HttpStatus.UNAUTHORIZED, "/problems/session-required", "Sesión requerida", "Para acceder a este recurso debe iniciar sesión.", "SESSION_REQUIRED", request);
    }
}
