package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceCorrectionRequest;
import com.turnoshift.attendance.domain.AttendanceCorrectionTargetField;
import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordBreak;
import com.turnoshift.attendance.domain.AttendanceRecordCorrectionLog;
import com.turnoshift.attendance.domain.exceptions.AttendanceBreakConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceBreakNotFoundException;
import com.turnoshift.attendance.domain.exceptions.AttendanceCorrectionRequestConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceCorrectionRequestNotFoundException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordChronologyException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordNotFoundException;
import com.turnoshift.attendance.domain.exceptions.BreakOutsideAttendanceBoundsException;
import com.turnoshift.attendance.domain.exceptions.InvalidAttendanceCorrectionRequestException;
import com.turnoshift.attendance.domain.exceptions.SelfCorrectionApplicationForbiddenException;
import com.turnoshift.attendance.domain.ports.AttendanceCorrectionRequestRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordBreakRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordCorrectionLogRepository;
import com.turnoshift.attendance.domain.ports.AttendanceRecordRepository;
import com.turnoshift.notification.domain.InternalNotification;
import com.turnoshift.notification.domain.NotificationType;
import com.turnoshift.notification.domain.ports.InternalNotificationRepository;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakType;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakTypeRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso: Aplicar formalmente una corrección de asistencia sobre una jornada laboral o sus pausas.
 *
 * <p>Reglas y garantías:
 * <ul>
 *   <li>Ejecuta la actualización del registro/pausa, del estado de la solicitud y el registro de historial en una sola transacción atómica.</li>
 *   <li>Conserva los instantes originales antes de la primera corrección sin sobreescritura posterior.</li>
 *   <li>La anulación de pausa no borra evidencia (DELETE prohibido); sella {@code is_cancelled = 1} con autor y motivo.</li>
 *   <li>Valida cronología: salida no anterior a entrada y ninguna marcación en el futuro.</li>
 *   <li>Valida que las pausas permanezcan dentro de los límites de la jornada y no se solapen con otras pausas activas.</li>
 *   <li>Rechaza correcciones de entrada o salida de jornada si dejan pausas activas fuera de los nuevos límites (BREAK_OUTSIDE_ATTENDANCE_BOUNDS).</li>
 *   <li>Control de concurrencia optimista sobre solicitud, jornada y pausa (evita sobreescritura silenciosa).</li>
 *   <li>Impide que un responsable aplique su propia solicitud.</li>
 * </ul>
 */
@Service
public class ApplyAttendanceCorrectionUseCase {

    private final AttendanceCorrectionRequestRepository requestRepository;
    private final AttendanceRecordRepository recordRepository;
    private final AttendanceRecordBreakRepository breakRepository;
    private final OrganizationBreakTypeRepository breakTypeRepository;
    private final AttendanceRecordCorrectionLogRepository logRepository;
    private final InternalNotificationRepository notificationRepository;
    private final Clock clock;

    public record ApplyAttendanceCorrectionCommand(
            UUID organizationId,
            UUID requestId,
            UUID appliedByUserId,
            UUID appliedByEmployeeId,
            AttendanceCorrectionTargetField targetField,
            Instant newInstant,
            String reason,
            long expectedRecordLockVersion,
            long expectedRequestLockVersion,
            UUID attendanceBreakId,
            Long expectedBreakLockVersion,
            Instant newBreakEnd,
            String breakType
    ) {
        public ApplyAttendanceCorrectionCommand(
                UUID organizationId,
                UUID requestId,
                UUID appliedByUserId,
                UUID appliedByEmployeeId,
                AttendanceCorrectionTargetField targetField,
                Instant newInstant,
                String reason,
                long expectedRecordLockVersion,
                long expectedRequestLockVersion
        ) {
            this(
                    organizationId,
                    requestId,
                    appliedByUserId,
                    appliedByEmployeeId,
                    targetField,
                    newInstant,
                    reason,
                    expectedRecordLockVersion,
                    expectedRequestLockVersion,
                    null,
                    null,
                    null,
                    null
            );
        }
    }

    public record ApplyAttendanceCorrectionResult(
            AttendanceCorrectionRequest request,
            AttendanceRecord record,
            AttendanceRecordCorrectionLog log
    ) {}

    public ApplyAttendanceCorrectionUseCase(
            AttendanceCorrectionRequestRepository requestRepository,
            AttendanceRecordRepository recordRepository,
            AttendanceRecordCorrectionLogRepository logRepository
    ) {
        this(requestRepository, recordRepository, null, null, logRepository, null, Clock.systemUTC());
    }

    public ApplyAttendanceCorrectionUseCase(
            AttendanceCorrectionRequestRepository requestRepository,
            AttendanceRecordRepository recordRepository,
            AttendanceRecordCorrectionLogRepository logRepository,
            Clock clock
    ) {
        this(requestRepository, recordRepository, null, null, logRepository, null, clock);
    }

    public ApplyAttendanceCorrectionUseCase(
            AttendanceCorrectionRequestRepository requestRepository,
            AttendanceRecordRepository recordRepository,
            AttendanceRecordCorrectionLogRepository logRepository,
            InternalNotificationRepository notificationRepository,
            Clock clock
    ) {
        this(requestRepository, recordRepository, null, null, logRepository, notificationRepository, clock);
    }

    @Autowired
    public ApplyAttendanceCorrectionUseCase(
            AttendanceCorrectionRequestRepository requestRepository,
            AttendanceRecordRepository recordRepository,
            AttendanceRecordBreakRepository breakRepository,
            OrganizationBreakTypeRepository breakTypeRepository,
            AttendanceRecordCorrectionLogRepository logRepository,
            InternalNotificationRepository notificationRepository,
            Clock clock
    ) {
        this.requestRepository = Objects.requireNonNull(requestRepository, "requestRepository no puede ser nulo");
        this.recordRepository = Objects.requireNonNull(recordRepository, "recordRepository no puede ser nulo");
        this.breakRepository = breakRepository;
        this.breakTypeRepository = breakTypeRepository;
        this.logRepository = Objects.requireNonNull(logRepository, "logRepository no puede ser nulo");
        this.notificationRepository = notificationRepository;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Transactional
    public ApplyAttendanceCorrectionResult execute(ApplyAttendanceCorrectionCommand command) {
        Objects.requireNonNull(command, "command no puede ser nulo");
        Objects.requireNonNull(command.organizationId(), "organizationId no puede ser nulo");
        Objects.requireNonNull(command.requestId(), "requestId no puede ser nulo");
        Objects.requireNonNull(command.appliedByUserId(), "appliedByUserId no puede ser nulo");
        Objects.requireNonNull(command.targetField(), "targetField no puede ser nulo");

        String trimmedReason = command.reason() != null ? command.reason().trim() : "";
        if (trimmedReason.length() < 3) {
            throw new IllegalArgumentException("El motivo de aplicación de la corrección debe contener al menos 3 caracteres.");
        }
        if (trimmedReason.length() > 500) {
            throw new IllegalArgumentException("El motivo de aplicación no puede exceder los 500 caracteres.");
        }

        // 1. Obtener solicitud con bloqueo
        AttendanceCorrectionRequest request = requestRepository.findByIdWithLock(command.organizationId(), command.requestId())
                .orElseThrow(() -> new AttendanceCorrectionRequestNotFoundException("Solicitud de corrección no encontrada."));

        // 2. Validar estado de la solicitud
        if (!request.status().canBeApplied()) {
            throw new AttendanceCorrectionRequestConflictException(
                    "Solo se pueden aplicar correcciones sobre solicitudes en estado PENDIENTE o REVISADA (estado actual: " + request.status() + ")."
            );
        }

        // 3. Impedir que el responsable aplique su propia solicitud
        if (request.createdByUserId().equals(command.appliedByUserId())
                || (command.appliedByEmployeeId() != null && request.employeeId().equals(command.appliedByEmployeeId()))) {
            throw new SelfCorrectionApplicationForbiddenException(
                    "Un supervisor o administrador no puede aplicar correcciones sobre su propia solicitud de asistencia."
            );
        }

        // 4. Concurrencia optimista en solicitud
        if (request.lockVersion() != command.expectedRequestLockVersion()) {
            throw new AttendanceCorrectionRequestConflictException(
                    "La solicitud de corrección ha sido modificada concurrentemente. Por favor, recarga los datos."
            );
        }

        // 5. Coincidencia de campo objetivo
        if (request.targetField() != command.targetField()) {
            throw new InvalidAttendanceCorrectionRequestException(
                    "El campo a corregir (" + command.targetField() + ") no coincide con el campo objetivo de la solicitud (" + request.targetField() + ")."
            );
        }

        // 6. Obtener jornada de asistencia con bloqueo
        AttendanceRecord record = recordRepository.findByIdWithLock(command.organizationId(), request.attendanceRecordId())
                .orElseThrow(() -> new AttendanceRecordNotFoundException("Registro de asistencia no encontrado."));

        // 7. Concurrencia optimista en jornada
        if (record.lockVersion() != command.expectedRecordLockVersion()) {
            throw new AttendanceRecordConflictException(
                    "El registro de asistencia ha sido modificado concurrentemente (versión esperada: "
                            + command.expectedRecordLockVersion() + ", actual: " + record.lockVersion() + "). Por favor, recarga los valores."
            );
        }

        Instant now = clock.instant();

        if (command.targetField().isPauseCorrection()) {
            return applyPauseCorrection(command, request, record, now, trimmedReason);
        } else {
            return applyShiftPunchCorrection(command, request, record, now, trimmedReason);
        }
    }

    private ApplyAttendanceCorrectionResult applyShiftPunchCorrection(
            ApplyAttendanceCorrectionCommand command,
            AttendanceCorrectionRequest request,
            AttendanceRecord record,
            Instant now,
            String trimmedReason
    ) {
        Objects.requireNonNull(command.newInstant(), "newInstant no puede ser nulo para corrección de jornada");

        if (command.newInstant().isAfter(now)) {
            throw new AttendanceRecordChronologyException(
                    "No se permite registrar una marcación efectiva en el futuro (" + command.newInstant() + ")."
            );
        }

        List<AttendanceRecordBreak> activeBreaks = breakRepository != null
                ? breakRepository.findByRecordId(command.organizationId(), record.id())
                        .stream().filter(b -> !b.isCancelled()).toList()
                : List.of();

        Instant previousValue;
        AttendanceRecord updatedRecord;

        if (command.targetField() == AttendanceCorrectionTargetField.ENTRADA) {
            previousValue = record.clockInAt();
            if (record.clockOutAt() != null && record.clockOutAt().isBefore(command.newInstant())) {
                throw new AttendanceRecordChronologyException(
                        "La hora de entrada corregida (" + command.newInstant() + ") no puede ser posterior a la salida registrada (" + record.clockOutAt() + ")."
                );
            }

            // Validar que la nueva entrada no sea posterior a ninguna pausa activa
            for (AttendanceRecordBreak b : activeBreaks) {
                if (command.newInstant().isAfter(b.breakInAt())) {
                    throw new BreakOutsideAttendanceBoundsException(
                            "La hora de entrada corregida (" + command.newInstant()
                                    + ") dejaría la pausa iniciada a las " + b.breakInAt() + " fuera de los límites de la jornada."
                    );
                }
            }

            updatedRecord = record.withClockInCorrection(command.newInstant(), now);
        } else {
            previousValue = record.clockOutAt();
            if (command.newInstant().isBefore(record.clockInAt())) {
                throw new AttendanceRecordChronologyException(
                        "La hora de salida corregida (" + command.newInstant() + ") no puede ser anterior a la entrada registrada (" + record.clockInAt() + ")."
                );
            }

            // Validar que la nueva salida no sea anterior a ninguna pausa activa
            for (AttendanceRecordBreak b : activeBreaks) {
                Instant breakEnd = b.breakOutAt() != null ? b.breakOutAt() : b.breakInAt();
                if (command.newInstant().isBefore(breakEnd)) {
                    throw new BreakOutsideAttendanceBoundsException(
                            "La hora de salida corregida (" + command.newInstant()
                                    + ") dejaría la pausa que finaliza a las " + breakEnd + " fuera de los límites de la jornada."
                    );
                }
            }

            updatedRecord = record.withClockOutCorrection(command.newInstant(), now);
        }

        AttendanceCorrectionRequest updatedRequest = request.markApplied(command.appliedByUserId(), now, trimmedReason);

        AttendanceRecordCorrectionLog log = new AttendanceRecordCorrectionLog(
                UUID.randomUUID(),
                command.organizationId(),
                record.employeeId(),
                record.id(),
                request.id(),
                command.targetField(),
                previousValue,
                command.newInstant(),
                command.appliedByUserId(),
                null,
                now,
                trimmedReason,
                null,
                null,
                null
        );

        recordRepository.updateCorrected(updatedRecord, command.expectedRecordLockVersion());
        requestRepository.save(updatedRequest);
        AttendanceRecordCorrectionLog savedLog = logRepository.save(log);

        sendNotification(command, updatedRequest, now);

        return new ApplyAttendanceCorrectionResult(updatedRequest, updatedRecord, savedLog);
    }

    private ApplyAttendanceCorrectionResult applyPauseCorrection(
            ApplyAttendanceCorrectionCommand command,
            AttendanceCorrectionRequest request,
            AttendanceRecord record,
            Instant now,
            String trimmedReason
    ) {
        if (breakRepository == null) {
            throw new IllegalStateException("El repositorio de pausas no se encuentra configurado para aplicar correcciones de pausa.");
        }

        List<AttendanceRecordBreak> existingBreaks = breakRepository.findByRecordId(command.organizationId(), record.id());

        AttendanceRecordBreak affectedBreak;
        AttendanceRecordCorrectionLog log;

        switch (command.targetField()) {
            case PAUSA_AGREGAR -> {
                Instant start = command.newInstant() != null ? command.newInstant() : request.proposedDateTime();
                Instant end = command.newBreakEnd() != null ? command.newBreakEnd() : request.proposedBreakEnd();
                String type = command.breakType() != null ? command.breakType() : request.breakType();

                if (start == null || end == null) {
                    throw new InvalidAttendanceCorrectionRequestException("Inicio y fin son obligatorios para agregar una pausa omitida.");
                }
                if (type == null || type.isBlank()) {
                    throw new InvalidAttendanceCorrectionRequestException("El tipo de pausa es obligatorio para agregar una pausa omitida.");
                }
                if (start.isAfter(now) || end.isAfter(now)) {
                    throw new AttendanceRecordChronologyException("Las horas de la pausa no pueden ser posteriores al instante actual.");
                }
                if (end.isBefore(start)) {
                    throw new InvalidAttendanceCorrectionRequestException("El fin de la pausa no puede ser anterior al inicio.");
                }
                if (start.isBefore(record.clockInAt())) {
                    throw new BreakOutsideAttendanceBoundsException("La pausa omitida no puede iniciar antes de la entrada de la jornada (" + record.clockInAt() + ").");
                }
                if (record.clockOutAt() != null && end.isAfter(record.clockOutAt())) {
                    throw new BreakOutsideAttendanceBoundsException("La pausa omitida no puede finalizar después de la salida de la jornada (" + record.clockOutAt() + ").");
                }

                // Validar no solapamiento
                for (AttendanceRecordBreak b : existingBreaks) {
                    if (!b.isCancelled() && b.breakOutAt() != null) {
                        if (intervalsOverlap(start, end, b.breakInAt(), b.breakOutAt())) {
                            throw new InvalidAttendanceCorrectionRequestException("La pausa omitida se solapa con una pausa existente en la jornada.");
                        }
                    }
                }

                boolean isComputable = resolveBreakComputability(command.organizationId(), type);

                affectedBreak = AttendanceRecordBreak.createOmitted(
                        UUID.randomUUID(),
                        command.organizationId(),
                        record.id(),
                        record.employeeId(),
                        type,
                        isComputable,
                        start,
                        end,
                        now
                );

                breakRepository.save(affectedBreak);

                log = new AttendanceRecordCorrectionLog(
                        UUID.randomUUID(),
                        command.organizationId(),
                        record.employeeId(),
                        record.id(),
                        request.id(),
                        command.targetField(),
                        null,
                        start,
                        command.appliedByUserId(),
                        null,
                        now,
                        trimmedReason,
                        affectedBreak.id(),
                        null,
                        end
                );
            }

            case PAUSA_INICIO -> {
                UUID breakId = command.attendanceBreakId() != null ? command.attendanceBreakId() : request.attendanceBreakId();
                if (breakId == null) {
                    throw new InvalidAttendanceCorrectionRequestException("Debe identificar la pausa a corregir.");
                }

                AttendanceRecordBreak targetBreak = breakRepository.findByIdWithLock(command.organizationId(), breakId)
                        .orElseThrow(() -> new AttendanceBreakNotFoundException("Pausa de asistencia no encontrada con ID: " + breakId));

                if (!targetBreak.attendanceRecordId().equals(record.id()) || !targetBreak.employeeId().equals(record.employeeId())) {
                    throw new AttendanceBreakNotFoundException("La pausa indicada no pertenece a esta jornada.");
                }
                if (targetBreak.isCancelled()) {
                    throw new InvalidAttendanceCorrectionRequestException("No se puede corregir una pausa anulada.");
                }
                if (command.expectedBreakLockVersion() == null) {
                    throw new InvalidAttendanceCorrectionRequestException("La versión esperada de la pausa (expectedBreakLockVersion) es obligatoria.");
                }
                if (targetBreak.lockVersion() != command.expectedBreakLockVersion()) {
                    throw new AttendanceBreakConflictException("La pausa ha sido modificada concurrentemente. Por favor, recarga los datos.");
                }

                Instant newBreakIn = command.newInstant() != null ? command.newInstant() : request.proposedDateTime();
                if (newBreakIn == null) {
                    throw new InvalidAttendanceCorrectionRequestException("La nueva hora de inicio de pausa es obligatoria.");
                }
                if (newBreakIn.isAfter(now)) {
                    throw new AttendanceRecordChronologyException("El nuevo inicio de pausa no puede ser posterior al instante actual.");
                }
                if (newBreakIn.isBefore(record.clockInAt())) {
                    throw new BreakOutsideAttendanceBoundsException("El nuevo inicio de pausa no puede ser anterior a la entrada de la jornada.");
                }
                if (targetBreak.breakOutAt() != null && newBreakIn.isAfter(targetBreak.breakOutAt())) {
                    throw new AttendanceRecordChronologyException("El nuevo inicio no puede ser posterior al fin de la pausa (" + targetBreak.breakOutAt() + ").");
                }

                // Validar solapamiento con otras pausas
                for (AttendanceRecordBreak b : existingBreaks) {
                    if (!b.id().equals(breakId) && !b.isCancelled() && b.breakOutAt() != null) {
                        Instant effectiveEnd = targetBreak.breakOutAt() != null ? targetBreak.breakOutAt() : newBreakIn;
                        if (intervalsOverlap(newBreakIn, effectiveEnd, b.breakInAt(), b.breakOutAt())) {
                            throw new InvalidAttendanceCorrectionRequestException("El nuevo intervalo de inicio se solapa con otra pausa existente.");
                        }
                    }
                }

                affectedBreak = targetBreak.withBreakInCorrection(newBreakIn, now);
                boolean updated = breakRepository.updateCorrected(affectedBreak, targetBreak.lockVersion());
                if (!updated) {
                    throw new AttendanceBreakConflictException("No se pudo actualizar la pausa por concurrencia.");
                }

                log = new AttendanceRecordCorrectionLog(
                        UUID.randomUUID(),
                        command.organizationId(),
                        record.employeeId(),
                        record.id(),
                        request.id(),
                        command.targetField(),
                        targetBreak.breakInAt(),
                        newBreakIn,
                        command.appliedByUserId(),
                        null,
                        now,
                        trimmedReason,
                        targetBreak.id(),
                        targetBreak.breakOutAt(),
                        targetBreak.breakOutAt()
                );
            }

            case PAUSA_FIN -> {
                UUID breakId = command.attendanceBreakId() != null ? command.attendanceBreakId() : request.attendanceBreakId();
                if (breakId == null) {
                    throw new InvalidAttendanceCorrectionRequestException("Debe identificar la pausa a corregir.");
                }

                AttendanceRecordBreak targetBreak = breakRepository.findByIdWithLock(command.organizationId(), breakId)
                        .orElseThrow(() -> new AttendanceBreakNotFoundException("Pausa de asistencia no encontrada con ID: " + breakId));

                if (!targetBreak.attendanceRecordId().equals(record.id()) || !targetBreak.employeeId().equals(record.employeeId())) {
                    throw new AttendanceBreakNotFoundException("La pausa indicada no pertenece a esta jornada.");
                }
                if (targetBreak.isCancelled()) {
                    throw new InvalidAttendanceCorrectionRequestException("No se puede corregir una pausa anulada.");
                }
                if (command.expectedBreakLockVersion() == null) {
                    throw new InvalidAttendanceCorrectionRequestException("La versión esperada de la pausa (expectedBreakLockVersion) es obligatoria.");
                }
                if (targetBreak.lockVersion() != command.expectedBreakLockVersion()) {
                    throw new AttendanceBreakConflictException("La pausa ha sido modificada concurrentemente. Por favor, recarga los datos.");
                }

                Instant newBreakOut = command.newInstant() != null ? command.newInstant() : request.proposedDateTime();
                if (newBreakOut == null) {
                    throw new InvalidAttendanceCorrectionRequestException("La nueva hora de fin de pausa es obligatoria.");
                }
                if (newBreakOut.isAfter(now)) {
                    throw new AttendanceRecordChronologyException("El nuevo fin de pausa no puede ser posterior al instante actual.");
                }
                if (newBreakOut.isBefore(targetBreak.breakInAt())) {
                    throw new AttendanceRecordChronologyException("El nuevo fin de pausa no puede ser anterior a su inicio (" + targetBreak.breakInAt() + ").");
                }
                if (record.clockOutAt() != null && newBreakOut.isAfter(record.clockOutAt())) {
                    throw new BreakOutsideAttendanceBoundsException("El nuevo fin de pausa no puede ser posterior a la salida de la jornada (" + record.clockOutAt() + ").");
                }

                // Validar solapamiento con otras pausas
                for (AttendanceRecordBreak b : existingBreaks) {
                    if (!b.id().equals(breakId) && !b.isCancelled() && b.breakOutAt() != null) {
                        if (intervalsOverlap(targetBreak.breakInAt(), newBreakOut, b.breakInAt(), b.breakOutAt())) {
                            throw new InvalidAttendanceCorrectionRequestException("El nuevo intervalo de fin se solapa con otra pausa existente.");
                        }
                    }
                }

                affectedBreak = targetBreak.withBreakOutCorrection(newBreakOut, now);
                boolean updated = breakRepository.updateCorrected(affectedBreak, targetBreak.lockVersion());
                if (!updated) {
                    throw new AttendanceBreakConflictException("No se pudo actualizar la pausa por concurrencia.");
                }

                log = new AttendanceRecordCorrectionLog(
                        UUID.randomUUID(),
                        command.organizationId(),
                        record.employeeId(),
                        record.id(),
                        request.id(),
                        command.targetField(),
                        targetBreak.breakOutAt(),
                        newBreakOut,
                        command.appliedByUserId(),
                        null,
                        now,
                        trimmedReason,
                        targetBreak.id(),
                        null,
                        null
                );
            }

            case PAUSA_ANULAR -> {
                UUID breakId = command.attendanceBreakId() != null ? command.attendanceBreakId() : request.attendanceBreakId();
                if (breakId == null) {
                    throw new InvalidAttendanceCorrectionRequestException("Debe identificar la pausa a anular.");
                }

                AttendanceRecordBreak targetBreak = breakRepository.findByIdWithLock(command.organizationId(), breakId)
                        .orElseThrow(() -> new AttendanceBreakNotFoundException("Pausa de asistencia no encontrada con ID: " + breakId));

                if (!targetBreak.attendanceRecordId().equals(record.id()) || !targetBreak.employeeId().equals(record.employeeId())) {
                    throw new AttendanceBreakNotFoundException("La pausa indicada no pertenece a esta jornada.");
                }
                if (targetBreak.isCancelled()) {
                    throw new InvalidAttendanceCorrectionRequestException("La pausa ya se encuentra anulada previamente.");
                }
                if (command.expectedBreakLockVersion() == null) {
                    throw new InvalidAttendanceCorrectionRequestException("La versión esperada de la pausa (expectedBreakLockVersion) es obligatoria.");
                }
                if (targetBreak.lockVersion() != command.expectedBreakLockVersion()) {
                    throw new AttendanceBreakConflictException("La pausa ha sido modificada concurrentemente. Por favor, recarga los datos.");
                }

                affectedBreak = targetBreak.withCancellation(command.appliedByUserId(), trimmedReason, now);
                boolean updated = breakRepository.updateCorrected(affectedBreak, targetBreak.lockVersion());
                if (!updated) {
                    throw new AttendanceBreakConflictException("No se pudo anular la pausa por concurrencia.");
                }

                log = new AttendanceRecordCorrectionLog(
                        UUID.randomUUID(),
                        command.organizationId(),
                        record.employeeId(),
                        record.id(),
                        request.id(),
                        command.targetField(),
                        targetBreak.breakInAt(),
                        now,
                        command.appliedByUserId(),
                        null,
                        now,
                        trimmedReason,
                        targetBreak.id(),
                        targetBreak.breakOutAt(),
                        null
                );
            }

            default -> throw new IllegalArgumentException("Operación de pausa no soportada: " + command.targetField());
        }

        AttendanceCorrectionRequest updatedRequest = request.markApplied(command.appliedByUserId(), now, trimmedReason);
        requestRepository.save(updatedRequest);
        AttendanceRecordCorrectionLog savedLog = logRepository.save(log);

        sendNotification(command, updatedRequest, now);

        return new ApplyAttendanceCorrectionResult(updatedRequest, record, savedLog);
    }

    private boolean resolveBreakComputability(UUID organizationId, String breakType) {
        if (breakTypeRepository != null && breakType != null) {
            var typeOpt = breakTypeRepository.findByCode(organizationId, breakType);
            if (typeOpt.isPresent()) {
                return typeOpt.get().isComputable();
            }
        }
        if (breakType == null) return false;
        String normalized = breakType.trim().toUpperCase();
        return normalized.contains("REMUNERADO") || normalized.contains("OPERATIVA");
    }

    private static boolean intervalsOverlap(Instant startA, Instant endA, Instant startB, Instant endB) {
        Instant maxStart = startA.isAfter(startB) ? startA : startB;
        Instant minEnd = endA.isBefore(endB) ? endA : endB;
        return maxStart.isBefore(minEnd);
    }

    private void sendNotification(ApplyAttendanceCorrectionCommand command, AttendanceCorrectionRequest updatedRequest, Instant now) {
        if (notificationRepository != null) {
            String fieldLabel = switch (command.targetField()) {
                case ENTRADA -> "entrada";
                case SALIDA -> "salida";
                case PAUSA_AGREGAR -> "pausa omitida agregada";
                case PAUSA_INICIO -> "inicio de pausa modificado";
                case PAUSA_FIN -> "fin de pausa modificado";
                case PAUSA_ANULAR -> "pausa anulada";
            };
            String title = "Corrección de asistencia aplicada";
            String message = "Se ha aplicado formalmente una corrección sobre: " + fieldLabel + ". Tu registro de asistencia ha sido actualizado.";

            InternalNotification notification = InternalNotification.createForEmployeeRequest(
                    command.organizationId(),
                    updatedRequest.employeeId(),
                    title,
                    message,
                    NotificationType.SOLICITUD_CORRECCION_ASISTENCIA_APLICADA,
                    updatedRequest.id(),
                    now
            );
            notificationRepository.saveAllIdempotent(List.of(notification));
        }
    }
}
