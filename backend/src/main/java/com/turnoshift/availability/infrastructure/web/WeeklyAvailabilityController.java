package com.turnoshift.availability.infrastructure.web;

import com.turnoshift.availability.application.GetWeeklyAvailabilityUseCase;
import com.turnoshift.availability.application.UpdateWeeklyAvailabilityUseCase;
import com.turnoshift.availability.domain.InvalidAvailabilityException;
import com.turnoshift.availability.domain.WeeklyAvailabilitySlot;
import com.turnoshift.availability.domain.WeeklyAvailabilitySlotCommand;
import com.turnoshift.availability.infrastructure.web.dto.UpdateWeeklyAvailabilityRequest;
import com.turnoshift.availability.infrastructure.web.dto.WeeklyAvailabilityResponse;
import com.turnoshift.availability.infrastructure.web.dto.WeeklyAvailabilitySlotDto;
import com.turnoshift.identity.domain.AuthenticatedIdentity;
import com.turnoshift.schedule.domain.ports.EmployeeLinkRequiredException;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Controlador REST para la gestión de disponibilidad habitual semanal (patrón recurrente).
 */
@RestController
public class WeeklyAvailabilityController {

    private static final MediaType PROBLEM_JSON_MEDIA_TYPE =
            MediaType.parseMediaType("application/problem+json;charset=UTF-8");

    private final GetWeeklyAvailabilityUseCase getWeeklyAvailabilityUseCase;
    private final UpdateWeeklyAvailabilityUseCase updateWeeklyAvailabilityUseCase;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public WeeklyAvailabilityController(
            GetWeeklyAvailabilityUseCase getWeeklyAvailabilityUseCase,
            UpdateWeeklyAvailabilityUseCase updateWeeklyAvailabilityUseCase
    ) {
        this.getWeeklyAvailabilityUseCase = Objects.requireNonNull(getWeeklyAvailabilityUseCase, "getWeeklyAvailabilityUseCase no puede ser nulo");
        this.updateWeeklyAvailabilityUseCase = Objects.requireNonNull(updateWeeklyAvailabilityUseCase, "updateWeeklyAvailabilityUseCase no puede ser nulo");
    }

    /**
     * Consulta la disponibilidad habitual semanal del colaborador autenticado.
     */
    @GetMapping("/api/v1/me/weekly-availability")
    public ResponseEntity<?> getMyWeeklyAvailability(HttpServletRequest httpRequest) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();
        if (identity.employeeId() == null) {
            throw new EmployeeLinkRequiredException("Se requiere un colaborador vinculado a la cuenta para consultar disponibilidad habitual.");
        }

        List<WeeklyAvailabilitySlot> slots = getWeeklyAvailabilityUseCase.execute(identity.organizationId(), identity.employeeId());
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(WeeklyAvailabilityResponse.from(identity.employeeId(), slots));
    }

    /**
     * Registra o actualiza la disponibilidad habitual semanal del colaborador autenticado.
     */
    @PutMapping("/api/v1/me/weekly-availability")
    public ResponseEntity<?> updateMyWeeklyAvailability(
            @RequestBody UpdateWeeklyAvailabilityRequest request,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();
        if (identity.employeeId() == null) {
            throw new EmployeeLinkRequiredException("Se requiere un colaborador vinculado a la cuenta para modificar disponibilidad habitual.");
        }

        if (request == null || request.slots() == null) {
            return validationFailedResponse(httpRequest, "El cuerpo de la solicitud y el campo 'slots' son obligatorios.");
        }

        List<WeeklyAvailabilitySlotCommand> commands = new ArrayList<>();

        for (WeeklyAvailabilitySlotDto slotDto : request.slots()) {
            if (slotDto == null) {
                return validationFailedResponse(httpRequest, "Las franjas horarias no pueden ser nulas.");
            }
            if (slotDto.dayOfWeek() < 1 || slotDto.dayOfWeek() > 7) {
                return validationFailedResponse(httpRequest, "El día de la semana debe estar entre 1 (Lunes) y 7 (Domingo). Valor recibido: " + slotDto.dayOfWeek());
            }
            if (slotDto.startTime() == null || slotDto.startTime().isBlank() || slotDto.endTime() == null || slotDto.endTime().isBlank()) {
                return validationFailedResponse(httpRequest, "Las horas de inicio y fin son obligatorias para el día " + slotDto.dayOfWeek() + ".");
            }

            LocalTime start;
            LocalTime end;
            try {
                start = LocalTime.parse(slotDto.startTime().trim());
                end = LocalTime.parse(slotDto.endTime().trim());
            } catch (DateTimeParseException e) {
                return validationFailedResponse(httpRequest, "Formato de hora inválido en día " + slotDto.dayOfWeek() + ". Debe ser HH:mm.");
            }

            if (!start.isBefore(end)) {
                return validationFailedResponse(httpRequest, "La hora de inicio (" + start + ") debe ser anterior a la hora de fin (" + end + ") en el día " + slotDto.dayOfWeek() + ".");
            }

            commands.add(new WeeklyAvailabilitySlotCommand(slotDto.dayOfWeek(), start, end));
        }

        List<WeeklyAvailabilitySlot> updatedSlots = updateWeeklyAvailabilityUseCase.execute(
                identity.organizationId(),
                identity.employeeId(),
                commands
        );

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(WeeklyAvailabilityResponse.from(identity.employeeId(), updatedSlots));
    }

    /**
     * Consulta la disponibilidad habitual semanal de un colaborador específico (para planificación).
     */
    @GetMapping("/api/v1/employees/{employeeId}/weekly-availability")
    public ResponseEntity<?> getEmployeeWeeklyAvailability(
            @PathVariable("employeeId") UUID employeeId,
            HttpServletRequest httpRequest
    ) {
        Optional<AuthenticatedIdentity> identityOpt = getAuthenticatedIdentity();
        if (identityOpt.isEmpty()) {
            return sessionRequiredResponse(httpRequest);
        }
        AuthenticatedIdentity identity = identityOpt.get();

        List<WeeklyAvailabilitySlot> slots = getWeeklyAvailabilityUseCase.execute(identity.organizationId(), employeeId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(WeeklyAvailabilityResponse.from(employeeId, slots));
    }

    // =========================================================================
    // Manejo de Excepciones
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

    @ExceptionHandler(InvalidAvailabilityException.class)
    public ResponseEntity<ProblemDetailDto> handleInvalidAvailability(HttpServletRequest request, InvalidAvailabilityException ex) {
        return validationFailedResponse(request, ex.getMessage());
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

    private ResponseEntity<ProblemDetailDto> validationFailedResponse(HttpServletRequest request, String detail) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new ProblemDetailDto(
                        "/problems/validation-failed",
                        "Error de validación",
                        HttpStatus.BAD_REQUEST.value(),
                        detail,
                        request.getRequestURI(),
                        "VALIDATION_FAILED",
                        UUID.randomUUID().toString(),
                        List.of()
                ));
    }

    private ResponseEntity<ProblemDetailDto> sessionRequiredResponse(HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .contentType(PROBLEM_JSON_MEDIA_TYPE)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new ProblemDetailDto(
                        "/problems/session-required",
                        "Sesión requerida",
                        HttpStatus.UNAUTHORIZED.value(),
                        "Para acceder a este recurso debe iniciar sesión.",
                        request.getRequestURI(),
                        "SESSION_REQUIRED",
                        UUID.randomUUID().toString(),
                        List.of()
                ));
    }
}
