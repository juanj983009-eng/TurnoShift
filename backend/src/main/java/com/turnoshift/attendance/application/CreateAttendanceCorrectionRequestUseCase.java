package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceCorrectionRequest;
import com.turnoshift.attendance.domain.AttendanceCorrectionTargetField;
import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordBreak;
import com.turnoshift.attendance.domain.exceptions.AttendanceBreakNotFoundException;
import com.turnoshift.attendance.domain.exceptions.AttendanceCorrectionRequestConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordChronologyException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotFoundException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotOwnedException;
import com.turnoshift.attendance.domain.exceptions.BreakOutsideAttendanceBoundsException;
import com.turnoshift.attendance.domain.exceptions.InvalidAttendanceCorrectionRequestException;
import com.turnoshift.attendance.domain.ports.AttendanceCorrectionRequestRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordBreakRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordRepository;
import com.turnoshift.notification.application.SupervisorReviewNotificationService;
import com.turnoshift.notification.domain.NotificationType;
import com.turnoshift.team.domain.Employee;
import com.turnoshift.team.domain.EmployeeRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Caso de uso: Crear solicitud de revisión/corrección de asistencia o pausas.
 *
 * <p>Invariantes:
 * <ul>
 *   <li>El colaborador solo puede solicitar correcciones sobre sus propios registros de asistencia.</li>
 *   <li>El registro debe pertenecer a la organización autenticada.</li>
 *   <li>Se debe especificar el campo/operación objetivo (ENTRADA, SALIDA, PAUSA_AGREGAR, PAUSA_INICIO, PAUSA_FIN, PAUSA_ANULAR) y el motivo obligatorio.</li>
 *   <li>Las pausas propuestas deben permanecer dentro de la jornada y no solaparse con otras pausas activas.</li>
 *   <li>No se permite crear una segunda solicitud pendiente sobre la misma marcación/pausa y campo.</li>
 *   <li>Notifica de forma interna e idempotente a administradores y supervisores de la misma empresa.</li>
 * </ul>
 */
@Service
public class CreateAttendanceCorrectionRequestUseCase {

    private final AttendanceCorrectionRequestRepository correctionRepository;
    private final AttendanceRecordRepository attendanceRecordRepository;
    private final AttendanceRecordBreakRepository breakRepository;
    private final EmployeeRepository employeeRepository;
    private final SupervisorReviewNotificationService notificationService;
    private final Clock clock;

    public CreateAttendanceCorrectionRequestUseCase(
            AttendanceCorrectionRequestRepository correctionRepository,
            AttendanceRecordRepository attendanceRecordRepository,
            EmployeeRepository employeeRepository,
            SupervisorReviewNotificationService notificationService
    ) {
        this(correctionRepository, attendanceRecordRepository, null, employeeRepository, notificationService, Clock.systemUTC());
    }

    public CreateAttendanceCorrectionRequestUseCase(
            AttendanceCorrectionRequestRepository correctionRepository,
            AttendanceRecordRepository attendanceRecordRepository,
            EmployeeRepository employeeRepository,
            SupervisorReviewNotificationService notificationService,
            Clock clock
    ) {
        this(correctionRepository, attendanceRecordRepository, null, employeeRepository, notificationService, clock);
    }

    @Autowired
    public CreateAttendanceCorrectionRequestUseCase(
            AttendanceCorrectionRequestRepository correctionRepository,
            AttendanceRecordRepository attendanceRecordRepository,
            AttendanceRecordBreakRepository breakRepository,
            EmployeeRepository employeeRepository,
            SupervisorReviewNotificationService notificationService,
            Clock clock
    ) {
        this.correctionRepository = Objects.requireNonNull(correctionRepository, "correctionRepository no puede ser nulo");
        this.attendanceRecordRepository = Objects.requireNonNull(attendanceRecordRepository, "attendanceRecordRepository no puede ser nulo");
        this.breakRepository = breakRepository;
        this.employeeRepository = employeeRepository;
        this.notificationService = notificationService;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Transactional
    public AttendanceCorrectionRequest execute(
            UUID organizationId,
            UUID employeeId,
            UUID attendanceRecordId,
            AttendanceCorrectionTargetField targetField,
            Instant proposedDateTime,
            String reason,
            UUID createdByUserId
    ) {
        return execute(
                organizationId,
                employeeId,
                attendanceRecordId,
                targetField,
                proposedDateTime,
                reason,
                createdByUserId,
                null,
                null,
                null
        );
    }

    @Transactional
    public AttendanceCorrectionRequest execute(
            UUID organizationId,
            UUID employeeId,
            UUID attendanceRecordId,
            AttendanceCorrectionTargetField targetField,
            Instant proposedDateTime,
            String reason,
            UUID createdByUserId,
            UUID attendanceBreakId,
            String breakType,
            Instant proposedBreakEnd
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(attendanceRecordId, "attendanceRecordId no puede ser nulo");
        Objects.requireNonNull(targetField, "targetField no puede ser nulo");
        Objects.requireNonNull(createdByUserId, "createdByUserId no puede ser nulo");

        if (reason == null || reason.isBlank()) {
            throw new InvalidAttendanceCorrectionRequestException("El motivo de la solicitud es obligatorio.");
        }

        // 1. Verificar existencia y pertenencia del registro de asistencia
        AttendanceRecord record = attendanceRecordRepository.findById(organizationId, attendanceRecordId)
                .orElseThrow(() -> new AttendanceRecordNotFoundException("Registro de asistencia no encontrado."));

        if (!record.employeeId().equals(employeeId)) {
            throw new AttendanceRecordNotOwnedException(
                    "El colaborador no puede solicitar la revisión de un registro de asistencia que no le pertenece."
            );
        }

        Instant now = clock.instant();

        // 2. Validaciones específicas según el tipo de corrección
        if (targetField.isPauseCorrection()) {
            validatePauseCorrection(organizationId, employeeId, record, targetField, proposedDateTime, proposedBreakEnd, breakType, attendanceBreakId, now);

            // Verificar duplicados pendientes para pausa
            if (correctionRepository.existsPendingForRecordBreakAndField(organizationId, attendanceRecordId, attendanceBreakId, targetField)) {
                throw new AttendanceCorrectionRequestConflictException(
                        "Ya existe una solicitud pendiente de revisión para la pausa (" + targetField + ") de esta jornada."
                );
            }
        } else {
            // ENTRADA o SALIDA
            if (proposedDateTime != null && proposedDateTime.isAfter(now)) {
                throw new AttendanceRecordChronologyException(
                        "La fecha y hora propuesta (" + proposedDateTime + ") no puede ser posterior al instante actual."
                );
            }

            if (correctionRepository.existsPendingForRecordBreakAndField(organizationId, attendanceRecordId, null, targetField)) {
                throw new AttendanceCorrectionRequestConflictException(
                        "Ya existe una solicitud pendiente de revisión para la marcación de " + targetField + " de esta jornada."
                );
            }
        }

        AttendanceCorrectionRequest request = AttendanceCorrectionRequest.createPending(
                UUID.randomUUID(),
                organizationId,
                employeeId,
                attendanceRecordId,
                targetField,
                proposedDateTime,
                reason,
                createdByUserId,
                now,
                attendanceBreakId,
                breakType,
                proposedBreakEnd
        );

        AttendanceCorrectionRequest saved = correctionRepository.save(request);

        // 3. Notificación interna a supervisores y administradores
        if (notificationService != null) {
            String empName = "Un colaborador";
            if (employeeRepository != null) {
                empName = employeeRepository.findById(organizationId, employeeId)
                        .map(Employee::displayName)
                        .orElse("Un colaborador");
            }

            String fieldLabel = switch (targetField) {
                case ENTRADA -> "entrada";
                case SALIDA -> "salida";
                case PAUSA_AGREGAR -> "agregar pausa omitida";
                case PAUSA_INICIO -> "modificación de inicio de pausa";
                case PAUSA_FIN -> "modificación de fin de pausa";
                case PAUSA_ANULAR -> "anulación de pausa";
            };

            String title = "Solicitud de revisión de asistencia";
            String message = empName + " ha solicitado la revisión de: " + fieldLabel + ".";

            try {
                notificationService.notifyReviewers(
                        organizationId,
                        NotificationType.SOLICITUD_CORRECCION_ASISTENCIA_CREADA,
                        saved.id(),
                        title,
                        message,
                        Set.of(createdByUserId),
                        null,
                        null,
                        null,
                        null,
                        now
                );
            } catch (Exception ignored) {
                // Notificaciones son un canal complementario
            }
        }

        return saved;
    }

    private void validatePauseCorrection(
            UUID organizationId,
            UUID employeeId,
            AttendanceRecord record,
            AttendanceCorrectionTargetField targetField,
            Instant proposedDateTime,
            Instant proposedBreakEnd,
            String breakType,
            UUID attendanceBreakId,
            Instant now
    ) {
        List<AttendanceRecordBreak> existingBreaks = breakRepository != null
                ? breakRepository.findByRecordId(organizationId, record.id())
                : List.of();

        if (targetField == AttendanceCorrectionTargetField.PAUSA_AGREGAR) {
            if (breakType == null || breakType.isBlank()) {
                throw new InvalidAttendanceCorrectionRequestException("El tipo de pausa es obligatorio para agregar una pausa omitida.");
            }
            if (proposedDateTime == null || proposedBreakEnd == null) {
                throw new InvalidAttendanceCorrectionRequestException("Debe ingresar la hora de inicio y fin para la pausa omitida.");
            }
            if (proposedDateTime.isAfter(now) || proposedBreakEnd.isAfter(now)) {
                throw new AttendanceRecordChronologyException("Las horas propuestas de la pausa no pueden ser posteriores al instante actual.");
            }
            if (proposedBreakEnd.isBefore(proposedDateTime)) {
                throw new InvalidAttendanceCorrectionRequestException("La hora de fin de pausa no puede ser anterior al inicio.");
            }
            if (proposedDateTime.isBefore(record.clockInAt())) {
                throw new BreakOutsideAttendanceBoundsException("La pausa no puede iniciar antes de la entrada de la jornada (" + record.clockInAt() + ").");
            }
            if (record.clockOutAt() != null && proposedBreakEnd.isAfter(record.clockOutAt())) {
                throw new BreakOutsideAttendanceBoundsException("La pausa no puede finalizar después de la salida de la jornada (" + record.clockOutAt() + ").");
            }

            // Validar solapamientos con pausas activas
            for (AttendanceRecordBreak b : existingBreaks) {
                if (!b.isCancelled() && b.breakOutAt() != null) {
                    if (intervalsOverlap(proposedDateTime, proposedBreakEnd, b.breakInAt(), b.breakOutAt())) {
                        throw new InvalidAttendanceCorrectionRequestException(
                                "La pausa propuesta se solapa con una pausa existente (" + b.breakType() + ": " + b.breakInAt() + " a " + b.breakOutAt() + ")."
                        );
                    }
                }
            }
        } else {
            // PAUSA_INICIO, PAUSA_FIN, PAUSA_ANULAR
            if (attendanceBreakId == null) {
                throw new InvalidAttendanceCorrectionRequestException("Debe identificar la pausa sobre la cual solicita la corrección.");
            }

            AttendanceRecordBreak existingBreak = null;
            if (breakRepository != null) {
                existingBreak = breakRepository.findById(organizationId, attendanceBreakId)
                        .orElseThrow(() -> new AttendanceBreakNotFoundException("Pausa de asistencia no encontrada con ID: " + attendanceBreakId));
                if (!existingBreak.attendanceRecordId().equals(record.id()) || !existingBreak.employeeId().equals(employeeId)) {
                    throw new AttendanceBreakNotFoundException("La pausa indicada no pertenece a esta jornada de asistencia.");
                }
                if (existingBreak.isCancelled()) {
                    throw new InvalidAttendanceCorrectionRequestException("No se puede solicitar corrección sobre una pausa que ya fue anulada.");
                }
            }

            if (targetField == AttendanceCorrectionTargetField.PAUSA_INICIO) {
                if (proposedDateTime == null) {
                    throw new InvalidAttendanceCorrectionRequestException("Debe indicar la nueva hora de inicio de la pausa.");
                }
                if (proposedDateTime.isAfter(now)) {
                    throw new AttendanceRecordChronologyException("La hora propuesta de inicio no puede ser posterior al instante actual.");
                }
                if (proposedDateTime.isBefore(record.clockInAt())) {
                    throw new BreakOutsideAttendanceBoundsException("La pausa no puede iniciar antes de la entrada de la jornada (" + record.clockInAt() + ").");
                }
                if (existingBreak != null && existingBreak.breakOutAt() != null) {
                    if (proposedDateTime.isAfter(existingBreak.breakOutAt())) {
                        throw new AttendanceRecordChronologyException("El inicio corregido no puede ser posterior al fin de la pausa (" + existingBreak.breakOutAt() + ").");
                    }
                    for (AttendanceRecordBreak other : existingBreaks) {
                        if (!other.id().equals(attendanceBreakId) && !other.isCancelled() && other.breakOutAt() != null) {
                            if (intervalsOverlap(proposedDateTime, existingBreak.breakOutAt(), other.breakInAt(), other.breakOutAt())) {
                                throw new InvalidAttendanceCorrectionRequestException("El nuevo intervalo de pausa se solapa con otra pausa existente.");
                            }
                        }
                    }
                }
            } else if (targetField == AttendanceCorrectionTargetField.PAUSA_FIN) {
                if (proposedDateTime == null) {
                    throw new InvalidAttendanceCorrectionRequestException("Debe indicar la nueva hora de fin de la pausa.");
                }
                if (proposedDateTime.isAfter(now)) {
                    throw new AttendanceRecordChronologyException("La hora propuesta de fin no puede ser posterior al instante actual.");
                }
                if (record.clockOutAt() != null && proposedDateTime.isAfter(record.clockOutAt())) {
                    throw new BreakOutsideAttendanceBoundsException("La pausa no puede finalizar después de la salida de la jornada (" + record.clockOutAt() + ").");
                }
                if (existingBreak != null) {
                    if (proposedDateTime.isBefore(existingBreak.breakInAt())) {
                        throw new AttendanceRecordChronologyException("El fin corregido no puede ser anterior al inicio de la pausa (" + existingBreak.breakInAt() + ").");
                    }
                    for (AttendanceRecordBreak other : existingBreaks) {
                        if (!other.id().equals(attendanceBreakId) && !other.isCancelled() && other.breakOutAt() != null) {
                            if (intervalsOverlap(existingBreak.breakInAt(), proposedDateTime, other.breakInAt(), other.breakOutAt())) {
                                throw new InvalidAttendanceCorrectionRequestException("El nuevo intervalo de pausa se solapa con otra pausa existente.");
                            }
                        }
                    }
                }
            }
        }
    }

    private static boolean intervalsOverlap(Instant startA, Instant endA, Instant startB, Instant endB) {
        Instant maxStart = startA.isAfter(startB) ? startA : startB;
        Instant minEnd = endA.isBefore(endB) ? endA : endB;
        return maxStart.isBefore(minEnd);
    }
}
