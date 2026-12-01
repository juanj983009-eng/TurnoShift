package com.turnoshift.attendance.domain;

import com.turnoshift.attendance.domain.exceptions.AttendanceRecordChronologyException;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Registro individual de jornada de trabajo en TurnoShift.
 *
 * <p>Representa una sesión de trabajo real física, delimitada por una entrada oficial
 * y una salida oficial en instantes UTC generados por el servidor.
 *
 * <p>Conserva los instantes originales antes de la primera corrección autorizada,
 * manteniendo valores efectivos, indicador de corrección y bloqueo optimista.
 */
public record AttendanceRecord(
        UUID id,
        UUID organizationId,
        UUID employeeId,
        Instant clockInAt,
        Instant clockOutAt,
        AttendanceRecordStatus status,
        Instant createdAt,
        Instant updatedAt,
        Instant originalClockInAt,
        Instant originalClockOutAt,
        boolean isCorrected,
        long lockVersion,
        List<AttendanceRecordBreak> breaks
) {

    public AttendanceRecord(
            UUID id,
            UUID organizationId,
            UUID employeeId,
            Instant clockInAt,
            Instant clockOutAt,
            AttendanceRecordStatus status,
            Instant createdAt,
            Instant updatedAt
    ) {
        this(id, organizationId, employeeId, clockInAt, clockOutAt, status, createdAt, updatedAt, null, null, false, 0L, List.of());
    }

    public AttendanceRecord(
            UUID id,
            UUID organizationId,
            UUID employeeId,
            Instant clockInAt,
            Instant clockOutAt,
            AttendanceRecordStatus status,
            Instant createdAt,
            Instant updatedAt,
            Instant originalClockInAt,
            Instant originalClockOutAt,
            boolean isCorrected,
            long lockVersion
    ) {
        this(id, organizationId, employeeId, clockInAt, clockOutAt, status, createdAt, updatedAt,
                originalClockInAt, originalClockOutAt, isCorrected, lockVersion, List.of());
    }

    public AttendanceRecord {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(clockInAt, "clockInAt no puede ser nulo");
        Objects.requireNonNull(status, "status no puede ser nulo");
        Objects.requireNonNull(createdAt, "createdAt no puede ser nulo");
        Objects.requireNonNull(updatedAt, "updatedAt no puede ser nulo");

        breaks = breaks != null ? List.copyOf(breaks) : List.of();

        if (lockVersion < 0) {
            throw new IllegalArgumentException("lockVersion no puede ser negativo.");
        }

        if (clockOutAt != null && clockOutAt.isBefore(clockInAt)) {
            throw new AttendanceRecordChronologyException(
                    "La hora de salida (" + clockOutAt + ") no puede ser anterior a la hora de entrada (" + clockInAt + ")."
            );
        }
    }

    public static AttendanceRecord createOpen(
            UUID id,
            UUID organizationId,
            UUID employeeId,
            Instant clockInAt,
            Instant createdAt
    ) {
        return new AttendanceRecord(
                id != null ? id : UUID.randomUUID(),
                organizationId,
                employeeId,
                clockInAt,
                null,
                AttendanceRecordStatus.ABIERTA,
                createdAt,
                createdAt,
                null,
                null,
                false,
                0L
        );
    }

    public AttendanceRecord withClockOut(Instant exitTime, Instant modificationTime) {
        if (this.status == AttendanceRecordStatus.CERRADA) {
            throw new IllegalStateException("La jornada ya se encuentra cerrada.");
        }
        Objects.requireNonNull(exitTime, "clockOutAt no puede ser nulo al cerrar la jornada");
        return new AttendanceRecord(
                this.id,
                this.organizationId,
                this.employeeId,
                this.clockInAt,
                exitTime,
                AttendanceRecordStatus.CERRADA,
                this.createdAt,
                modificationTime != null ? modificationTime : exitTime,
                this.originalClockInAt,
                this.originalClockOutAt,
                this.isCorrected,
                this.lockVersion + 1,
                this.breaks
        );
    }

    /**
     * Aplica una corrección autorizada sobre la hora de entrada (clock_in_at).
     * Conserva el instante original registrado antes de la primera corrección sin sustituirlo.
     */
    public AttendanceRecord withClockInCorrection(Instant newClockInAt, Instant modificationTime) {
        Objects.requireNonNull(newClockInAt, "newClockInAt no puede ser nulo al corregir entrada");
        if (this.clockOutAt != null && this.clockOutAt.isBefore(newClockInAt)) {
            throw new AttendanceRecordChronologyException(
                    "La hora de entrada corregida (" + newClockInAt + ") no puede ser posterior a la salida registrada (" + this.clockOutAt + ")."
            );
        }
        Instant preservedOriginalIn = this.originalClockInAt != null ? this.originalClockInAt : this.clockInAt;
        return new AttendanceRecord(
                this.id,
                this.organizationId,
                this.employeeId,
                newClockInAt,
                this.clockOutAt,
                this.status,
                this.createdAt,
                modificationTime != null ? modificationTime : Instant.now(),
                preservedOriginalIn,
                this.originalClockOutAt,
                true,
                this.lockVersion + 1,
                this.breaks
        );
    }

    /**
     * Aplica una corrección autorizada sobre la hora de salida (clock_out_at).
     * Cierra coherentemente la jornada si se encontraba abierta.
     * Conserva el instante original registrado antes de la primera corrección sin sustituirlo.
     */
    public AttendanceRecord withClockOutCorrection(Instant newClockOutAt, Instant modificationTime) {
        Objects.requireNonNull(newClockOutAt, "newClockOutAt no puede ser nulo al corregir salida");
        if (newClockOutAt.isBefore(this.clockInAt)) {
            throw new AttendanceRecordChronologyException(
                    "La hora de salida corregida (" + newClockOutAt + ") no puede ser anterior a la entrada registrada (" + this.clockInAt + ")."
            );
        }
        Instant preservedOriginalOut = this.originalClockOutAt != null
                ? this.originalClockOutAt
                : this.clockOutAt; // Si era ABIERTA, clockOutAt original era null
        return new AttendanceRecord(
                this.id,
                this.organizationId,
                this.employeeId,
                this.clockInAt,
                newClockOutAt,
                AttendanceRecordStatus.CERRADA,
                this.createdAt,
                modificationTime != null ? modificationTime : Instant.now(),
                this.originalClockInAt,
                preservedOriginalOut,
                true,
                this.lockVersion + 1,
                this.breaks
        );
    }

    public AttendanceRecord withBreaks(List<AttendanceRecordBreak> newBreaks) {
        return new AttendanceRecord(
                this.id,
                this.organizationId,
                this.employeeId,
                this.clockInAt,
                this.clockOutAt,
                this.status,
                this.createdAt,
                this.updatedAt,
                this.originalClockInAt,
                this.originalClockOutAt,
                this.isCorrected,
                this.lockVersion,
                newBreaks
        );
    }

    public boolean isOpen() {
        return this.status == AttendanceRecordStatus.ABIERTA;
    }
}
