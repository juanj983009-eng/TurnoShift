package com.turnoshift.attendance.domain.ports;

import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.AttendanceRecordWithEmployee;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Puerto de persistencia para registros de asistencia.
 * Todas las operaciones requieren explícitamente {@code organizationId} para aislamiento multiempresa.
 */
public interface AttendanceRecordRepository {

    /**
     * Busca la jornada actualmente abierta de un colaborador (clock_out_at IS NULL).
     */
    Optional<AttendanceRecord> findOpenByEmployee(UUID organizationId, UUID employeeId);

    /**
     * Busca un registro por su identificador único dentro de la organización.
     */
    Optional<AttendanceRecord> findById(UUID organizationId, UUID id);

    /**
     * Busca un registro por su identificador único dentro de la organización con bloqueo pesimista
     * para asegurar aislamiento en mutaciones concurrentes.
     */
    default Optional<AttendanceRecord> findByIdWithLock(UUID organizationId, UUID id) {
        return findById(organizationId, id);
    }

    /**
     * Obtiene el último registro de un colaborador (más reciente por clock_in_at).
     */
    Optional<AttendanceRecord> findLatestByEmployee(UUID organizationId, UUID employeeId);

    /**
     * Inserta un nuevo registro o actualiza uno existente.
     */
    AttendanceRecord save(AttendanceRecord record);

    /**
     * Cierra de forma condicional y atómica una jornada en base de datos si y solo si
     * se encuentra actualmente abierta (clock_out_at IS NULL AND status = 'ABIERTA').
     *
     * @return true si la jornada fue actualizada/cerrada exitosamente; false si ya estaba cerrada o no existe.
     */
    boolean closeIfOpen(UUID organizationId, UUID id, Instant clockOutAt, Instant updatedAt);

    /**
     * Actualiza un registro tras aplicar una corrección autorizada, verificando la versión de bloqueo optimista.
     *
     * @throws com.turnoshift.attendance.domain.exceptions.AttendanceRecordConflictException si la versión difiere.
     */
    void updateCorrected(AttendanceRecord record, long expectedLockVersion);

    /**
     * Consulta el historial personal de un colaborador en un rango de instantes.
     */
    List<AttendanceRecord> findByEmployee(UUID organizationId, UUID employeeId, Instant from, Instant to);

    /**
     * Consulta los registros de asistencia de la organización con filtros opcionales.
     */
    List<AttendanceRecordWithEmployee> findByOrganization(
            UUID organizationId,
            UUID employeeId,
            Instant from,
            Instant to,
            AttendanceRecordStatus status
    );
}
