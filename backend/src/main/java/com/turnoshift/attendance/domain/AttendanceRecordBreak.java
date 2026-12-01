package com.turnoshift.attendance.domain;

import com.turnoshift.attendance.domain.exceptions.AttendanceRecordChronologyException;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Registro de una pausa intrajornada real vinculada a una jornada de asistencia física.
 *
 * <p>Conserva los instantes exactos en UTC generados por el servidor sin redondeos arbitrarios
 * y el snapshot inmutable de computabilidad determinado por la organización en el momento de inicio.
 */
public record AttendanceRecordBreak(
        UUID id,
        UUID organizationId,
        UUID attendanceRecordId,
        UUID employeeId,
        String breakType,
        Instant breakInAt,
        Instant breakOutAt,
        boolean isComputable,
        boolean isCancelled,
        Instant cancelledAt,
        UUID cancelledByUserId,
        String cancellationReason,
        Instant originalBreakInAt,
        Instant originalBreakOutAt,
        boolean isCorrected,
        long lockVersion,
        Instant createdAt,
        Instant updatedAt
) {
    public AttendanceRecordBreak(
            UUID id,
            UUID organizationId,
            UUID attendanceRecordId,
            UUID employeeId,
            String breakType,
            Instant breakInAt,
            Instant breakOutAt,
            boolean isComputable,
            Instant createdAt,
            Instant updatedAt
    ) {
        this(
                id != null ? id : UUID.randomUUID(),
                organizationId,
                attendanceRecordId,
                employeeId,
                breakType,
                breakInAt,
                breakOutAt,
                isComputable,
                false,
                null,
                null,
                null,
                null,
                null,
                false,
                0L,
                createdAt != null ? createdAt : breakInAt,
                updatedAt != null ? updatedAt : breakInAt
        );
    }

    public AttendanceRecordBreak {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(attendanceRecordId, "attendanceRecordId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(breakType, "breakType no puede ser nulo");
        Objects.requireNonNull(breakInAt, "breakInAt no puede ser nulo");
        Objects.requireNonNull(createdAt, "createdAt no puede ser nulo");
        Objects.requireNonNull(updatedAt, "updatedAt no puede ser nulo");

        if (lockVersion < 0) {
            throw new IllegalArgumentException("lockVersion no puede ser negativo.");
        }

        if (breakOutAt != null && breakOutAt.isBefore(breakInAt)) {
            throw new AttendanceRecordChronologyException(
                    "La hora de fin de pausa (" + breakOutAt + ") no puede ser anterior al inicio (" + breakInAt + ")."
            );
        }
    }

    public static AttendanceRecordBreak createOpen(
            UUID id,
            UUID organizationId,
            UUID attendanceRecordId,
            UUID employeeId,
            String breakType,
            boolean isComputable,
            Instant breakInAt,
            Instant createdAt
    ) {
        return new AttendanceRecordBreak(
                id != null ? id : UUID.randomUUID(),
                organizationId,
                attendanceRecordId,
                employeeId,
                breakType,
                breakInAt,
                null,
                isComputable,
                createdAt != null ? createdAt : breakInAt,
                createdAt != null ? createdAt : breakInAt
        );
    }

    public boolean isOpen() {
        return this.breakOutAt == null && !this.isCancelled;
    }

    public int durationMinutes() {
        if (breakOutAt == null) {
            return 0;
        }
        return (int) Duration.between(breakInAt, breakOutAt).toMinutes();
    }

    public static AttendanceRecordBreak createOmitted(
            UUID id,
            UUID organizationId,
            UUID attendanceRecordId,
            UUID employeeId,
            String breakType,
            boolean isComputable,
            Instant breakInAt,
            Instant breakOutAt,
            Instant createdAt
    ) {
        Objects.requireNonNull(breakInAt, "breakInAt no puede ser nulo");
        Objects.requireNonNull(breakOutAt, "breakOutAt no puede ser nulo");
        if (breakOutAt.isBefore(breakInAt)) {
            throw new AttendanceRecordChronologyException(
                    "El fin de la pausa (" + breakOutAt + ") no puede ser anterior al inicio (" + breakInAt + ")."
            );
        }
        Instant effCreatedAt = createdAt != null ? createdAt : breakInAt;
        return new AttendanceRecordBreak(
                id != null ? id : UUID.randomUUID(),
                organizationId,
                attendanceRecordId,
                employeeId,
                breakType,
                breakInAt,
                breakOutAt,
                isComputable,
                false,
                null,
                null,
                null,
                null,
                null,
                true,
                0L,
                effCreatedAt,
                effCreatedAt
        );
    }

    public AttendanceRecordBreak withBreakOut(Instant outAt, Instant modificationTime) {
        if (!isOpen()) {
            throw new IllegalStateException("La pausa ya se encuentra finalizada o anulada.");
        }
        Objects.requireNonNull(outAt, "breakOutAt no puede ser nulo al finalizar la pausa");
        if (outAt.isBefore(this.breakInAt)) {
            throw new AttendanceRecordChronologyException(
                    "La hora de fin de pausa (" + outAt + ") no puede ser anterior al inicio (" + this.breakInAt + ")."
            );
        }
        return new AttendanceRecordBreak(
                this.id,
                this.organizationId,
                this.attendanceRecordId,
                this.employeeId,
                this.breakType,
                this.breakInAt,
                outAt,
                this.isComputable,
                this.isCancelled,
                this.cancelledAt,
                this.cancelledByUserId,
                this.cancellationReason,
                this.originalBreakInAt,
                this.originalBreakOutAt,
                this.isCorrected,
                this.lockVersion + 1,
                this.createdAt,
                modificationTime != null ? modificationTime : outAt
        );
    }

    public AttendanceRecordBreak withBreakInCorrection(Instant newBreakIn, Instant modificationTime) {
        if (this.isCancelled) {
            throw new IllegalStateException("No se puede corregir una pausa que ha sido anulada.");
        }
        Objects.requireNonNull(newBreakIn, "newBreakIn no puede ser nulo al corregir inicio");
        if (this.breakOutAt != null && newBreakIn.isAfter(this.breakOutAt)) {
            throw new AttendanceRecordChronologyException(
                    "La nueva hora de inicio de pausa (" + newBreakIn + ") no puede ser posterior al fin (" + this.breakOutAt + ")."
            );
        }
        Instant effModTime = modificationTime != null ? modificationTime : newBreakIn;
        Instant origIn = this.originalBreakInAt != null ? this.originalBreakInAt : this.breakInAt;
        return new AttendanceRecordBreak(
                this.id,
                this.organizationId,
                this.attendanceRecordId,
                this.employeeId,
                this.breakType,
                newBreakIn,
                this.breakOutAt,
                this.isComputable,
                this.isCancelled,
                this.cancelledAt,
                this.cancelledByUserId,
                this.cancellationReason,
                origIn,
                this.originalBreakOutAt,
                true,
                this.lockVersion + 1,
                this.createdAt,
                effModTime
        );
    }

    public AttendanceRecordBreak withBreakOutCorrection(Instant newBreakOut, Instant modificationTime) {
        if (this.isCancelled) {
            throw new IllegalStateException("No se puede corregir una pausa que ha sido anulada.");
        }
        Objects.requireNonNull(newBreakOut, "newBreakOut no puede ser nulo al corregir fin");
        if (newBreakOut.isBefore(this.breakInAt)) {
            throw new AttendanceRecordChronologyException(
                    "La nueva hora de fin de pausa (" + newBreakOut + ") no puede ser anterior al inicio (" + this.breakInAt + ")."
            );
        }
        Instant effModTime = modificationTime != null ? modificationTime : newBreakOut;
        Instant origOut = this.originalBreakOutAt != null ? this.originalBreakOutAt : this.breakOutAt;
        return new AttendanceRecordBreak(
                this.id,
                this.organizationId,
                this.attendanceRecordId,
                this.employeeId,
                this.breakType,
                this.breakInAt,
                newBreakOut,
                this.isComputable,
                this.isCancelled,
                this.cancelledAt,
                this.cancelledByUserId,
                this.cancellationReason,
                this.originalBreakInAt,
                origOut,
                true,
                this.lockVersion + 1,
                this.createdAt,
                effModTime
        );
    }

    public AttendanceRecordBreak withCancellation(UUID cancelledByUserId, String cancellationReason, Instant modificationTime) {
        if (this.isCancelled) {
            throw new IllegalStateException("La pausa ya se encuentra anulada previamente.");
        }
        Objects.requireNonNull(cancelledByUserId, "cancelledByUserId no puede ser nulo al anular");
        if (cancellationReason == null || cancellationReason.trim().length() < 3) {
            throw new IllegalArgumentException("El motivo de anulación es obligatorio (mínimo 3 caracteres).");
        }
        Instant effModTime = modificationTime != null ? modificationTime : Instant.now();
        return new AttendanceRecordBreak(
                this.id,
                this.organizationId,
                this.attendanceRecordId,
                this.employeeId,
                this.breakType,
                this.breakInAt,
                this.breakOutAt,
                this.isComputable,
                true,
                effModTime,
                cancelledByUserId,
                cancellationReason.trim(),
                this.originalBreakInAt,
                this.originalBreakOutAt,
                this.isCorrected,
                this.lockVersion + 1,
                this.createdAt,
                effModTime
        );
    }
}
