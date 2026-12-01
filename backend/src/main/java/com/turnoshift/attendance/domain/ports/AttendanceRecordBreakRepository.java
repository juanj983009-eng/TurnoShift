package com.turnoshift.attendance.domain.ports;

import com.turnoshift.attendance.domain.AttendanceRecordBreak;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Puerto de persistencia para pausas de asistencia intrajornada (attendance_record_breaks).
 * Todas las operaciones exigen explícitamente {@code organizationId} para aislamiento multiempresa.
 */
public interface AttendanceRecordBreakRepository {

    /**
     * Busca la pausa actualmente abierta de una jornada (break_out_at IS NULL AND is_cancelled = 0).
     */
    Optional<AttendanceRecordBreak> findOpenBreakByRecordId(UUID organizationId, UUID attendanceRecordId);

    /**
     * Busca una pausa por su identificador único dentro de la organización.
     */
    Optional<AttendanceRecordBreak> findById(UUID organizationId, UUID id);

    /**
     * Busca una pausa por su identificador único con bloqueo pesimista.
     */
    default Optional<AttendanceRecordBreak> findByIdWithLock(UUID organizationId, UUID id) {
        return findById(organizationId, id);
    }

    /**
     * Obtiene todas las pausas de una jornada ordenadas cronológicamente por break_in_at.
     */
    List<AttendanceRecordBreak> findByRecordId(UUID organizationId, UUID attendanceRecordId);

    /**
     * Guarda una nueva pausa en el repositorio.
     */
    AttendanceRecordBreak save(AttendanceRecordBreak breakRecord);

    /**
     * Finaliza de forma condicional y atómica una pausa si y solo si se encuentra abierta.
     * Si {@code expectedLockVersion} no es nulo, valida la versión de concurrencia optimista.
     *
     * @return true si la fila fue actualizada; false si ya estaba cerrada o hubo conflicto de versión.
     */
    boolean closeBreakIfOpen(
            UUID organizationId,
            UUID breakId,
            Instant breakOutAt,
            Instant updatedAt,
            Long expectedLockVersion
    );

    /**
     * Actualiza una pausa de asistencia modificada formalmente (inicio, fin o anulación)
     * bajo control de concurrencia optimista con {@code expectedLockVersion}.
     *
     * @return true si la fila fue actualizada; false si hubo conflicto de versión o no existe.
     */
    boolean updateCorrected(AttendanceRecordBreak breakRecord, Long expectedLockVersion);

    /**
     * Obtiene todas las pausas de múltiples jornadas ordenadas por jornada e inicio de pausa.
     */
    List<AttendanceRecordBreak> findByRecordIds(UUID organizationId, List<UUID> recordIds);
}
