package com.turnoshift.attendance.infrastructure.persistence;

import com.turnoshift.attendance.domain.AttendanceRecordBreak;
import com.turnoshift.attendance.domain.exceptions.OpenBreakExistsException;
import com.turnoshift.attendance.domain.ports.AttendanceRecordBreakRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Adaptador JDBC para pausas de asistencia intrajornada en Microsoft SQL Server.
 */
@Repository
public class JdbcAttendanceRecordBreakRepository implements AttendanceRecordBreakRepository {

    private final JdbcTemplate jdbcTemplate;

    private static final RowMapper<AttendanceRecordBreak> BREAK_ROW_MAPPER = (rs, rowNum) -> {
        UUID id = rs.getObject("id", UUID.class);
        UUID orgId = rs.getObject("organization_id", UUID.class);
        UUID recordId = rs.getObject("attendance_record_id", UUID.class);
        UUID empId = rs.getObject("employee_id", UUID.class);
        String breakType = rs.getString("break_type");
        Instant breakIn = toInstant(rs.getObject("break_in_at", OffsetDateTime.class));
        Instant breakOut = toInstant(rs.getObject("break_out_at", OffsetDateTime.class));
        boolean isComputable = rs.getBoolean("is_computable");
        boolean isCancelled = rs.getBoolean("is_cancelled");
        Instant cancelledAt = toInstant(rs.getObject("cancelled_at", OffsetDateTime.class));
        UUID cancelledBy = rs.getObject("cancelled_by_user_id", UUID.class);
        String cancelReason = rs.getString("cancellation_reason");
        Instant origBreakIn = toInstant(rs.getObject("original_break_in_at", OffsetDateTime.class));
        Instant origBreakOut = toInstant(rs.getObject("original_break_out_at", OffsetDateTime.class));
        boolean isCorrected = rs.getBoolean("is_corrected");
        long lockVersion = rs.getLong("lock_version");
        Instant createdAt = toInstant(rs.getObject("created_at", OffsetDateTime.class));
        Instant updatedAt = toInstant(rs.getObject("updated_at", OffsetDateTime.class));

        return new AttendanceRecordBreak(
                id,
                orgId,
                recordId,
                empId,
                breakType,
                breakIn,
                breakOut,
                isComputable,
                isCancelled,
                cancelledAt,
                cancelledBy,
                cancelReason,
                origBreakIn,
                origBreakOut,
                isCorrected,
                lockVersion,
                createdAt,
                updatedAt
        );
    };

    public JdbcAttendanceRecordBreakRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    private static Instant toInstant(OffsetDateTime odt) {
        return odt != null ? odt.toInstant() : null;
    }

    @Override
    public Optional<AttendanceRecordBreak> findOpenBreakByRecordId(UUID organizationId, UUID attendanceRecordId) {
        String sql = """
                SELECT id, organization_id, attendance_record_id, employee_id, break_type, break_in_at, break_out_at,
                       is_computable, is_cancelled, cancelled_at, cancelled_by_user_id, cancellation_reason,
                       original_break_in_at, original_break_out_at, is_corrected, lock_version, created_at, updated_at
                FROM attendance_record_breaks
                WHERE organization_id = ? AND attendance_record_id = ? AND break_out_at IS NULL AND is_cancelled = 0
                """;
        List<AttendanceRecordBreak> results = jdbcTemplate.query(sql, BREAK_ROW_MAPPER, organizationId, attendanceRecordId);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public Optional<AttendanceRecordBreak> findById(UUID organizationId, UUID id) {
        String sql = """
                SELECT id, organization_id, attendance_record_id, employee_id, break_type, break_in_at, break_out_at,
                       is_computable, is_cancelled, cancelled_at, cancelled_by_user_id, cancellation_reason,
                       original_break_in_at, original_break_out_at, is_corrected, lock_version, created_at, updated_at
                FROM attendance_record_breaks
                WHERE organization_id = ? AND id = ?
                """;
        List<AttendanceRecordBreak> results = jdbcTemplate.query(sql, BREAK_ROW_MAPPER, organizationId, id);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public Optional<AttendanceRecordBreak> findByIdWithLock(UUID organizationId, UUID id) {
        String sql = """
                SELECT id, organization_id, attendance_record_id, employee_id, break_type, break_in_at, break_out_at,
                       is_computable, is_cancelled, cancelled_at, cancelled_by_user_id, cancellation_reason,
                       original_break_in_at, original_break_out_at, is_corrected, lock_version, created_at, updated_at
                FROM attendance_record_breaks WITH (UPDLOCK, HOLDLOCK)
                WHERE organization_id = ? AND id = ?
                """;
        List<AttendanceRecordBreak> results = jdbcTemplate.query(sql, BREAK_ROW_MAPPER, organizationId, id);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public List<AttendanceRecordBreak> findByRecordId(UUID organizationId, UUID attendanceRecordId) {
        String sql = """
                SELECT id, organization_id, attendance_record_id, employee_id, break_type, break_in_at, break_out_at,
                       is_computable, is_cancelled, cancelled_at, cancelled_by_user_id, cancellation_reason,
                       original_break_in_at, original_break_out_at, is_corrected, lock_version, created_at, updated_at
                FROM attendance_record_breaks
                WHERE organization_id = ? AND attendance_record_id = ?
                ORDER BY break_in_at ASC
                """;
        return jdbcTemplate.query(sql, BREAK_ROW_MAPPER, organizationId, attendanceRecordId);
    }

    @Override
    public AttendanceRecordBreak save(AttendanceRecordBreak b) {
        Objects.requireNonNull(b, "breakRecord no puede ser nulo");

        String sql = """
                INSERT INTO attendance_record_breaks (
                    organization_id, id, attendance_record_id, employee_id,
                    break_type, break_in_at, break_out_at, is_computable,
                    is_cancelled, cancelled_at, cancelled_by_user_id, cancellation_reason,
                    original_break_in_at, original_break_out_at, is_corrected, lock_version,
                    created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;

        try {
            jdbcTemplate.update(
                    sql,
                    b.organizationId(),
                    b.id(),
                    b.attendanceRecordId(),
                    b.employeeId(),
                    b.breakType(),
                    b.breakInAt().atOffset(ZoneOffset.UTC),
                    b.breakOutAt() != null ? b.breakOutAt().atOffset(ZoneOffset.UTC) : null,
                    b.isComputable() ? 1 : 0,
                    b.isCancelled() ? 1 : 0,
                    b.cancelledAt() != null ? b.cancelledAt().atOffset(ZoneOffset.UTC) : null,
                    b.cancelledByUserId(),
                    b.cancellationReason(),
                    b.originalBreakInAt() != null ? b.originalBreakInAt().atOffset(ZoneOffset.UTC) : null,
                    b.originalBreakOutAt() != null ? b.originalBreakOutAt().atOffset(ZoneOffset.UTC) : null,
                    b.isCorrected() ? 1 : 0,
                    b.lockVersion(),
                    b.createdAt().atOffset(ZoneOffset.UTC),
                    b.updatedAt().atOffset(ZoneOffset.UTC)
            );
            return b;
        } catch (DataIntegrityViolationException ex) {
            if (ex.getMessage() != null && ex.getMessage().contains("uix_attendance_record_breaks_single_open")) {
                throw new OpenBreakExistsException(
                        "Ya existe una pausa abierta en curso para esta jornada laboral."
                );
            }
            throw ex;
        }
    }

    @Override
    public boolean closeBreakIfOpen(
            UUID organizationId,
            UUID breakId,
            Instant breakOutAt,
            Instant updatedAt,
            Long expectedLockVersion
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(breakId, "breakId no puede ser nulo");
        Objects.requireNonNull(breakOutAt, "breakOutAt no puede ser nulo");

        StringBuilder sql = new StringBuilder("""
                UPDATE attendance_record_breaks
                SET break_out_at = ?,
                    updated_at = ?,
                    lock_version = lock_version + 1
                WHERE organization_id = ?
                  AND id = ?
                  AND break_out_at IS NULL
                  AND is_cancelled = 0
                  AND break_in_at <= ?
                """);

        if (expectedLockVersion != null) {
            sql.append(" AND lock_version = ?");
            int rows = jdbcTemplate.update(
                    sql.toString(),
                    breakOutAt.atOffset(ZoneOffset.UTC),
                    (updatedAt != null ? updatedAt : breakOutAt).atOffset(ZoneOffset.UTC),
                    organizationId,
                    breakId,
                    breakOutAt.atOffset(ZoneOffset.UTC),
                    expectedLockVersion
            );
            return rows > 0;
        } else {
            int rows = jdbcTemplate.update(
                    sql.toString(),
                    breakOutAt.atOffset(ZoneOffset.UTC),
                    (updatedAt != null ? updatedAt : breakOutAt).atOffset(ZoneOffset.UTC),
                    organizationId,
                    breakId,
                    breakOutAt.atOffset(ZoneOffset.UTC)
            );
            return rows > 0;
        }
    }

    @Override
    public boolean updateCorrected(AttendanceRecordBreak b, Long expectedLockVersion) {
        Objects.requireNonNull(b, "breakRecord no puede ser nulo");
        StringBuilder sql = new StringBuilder("""
                UPDATE attendance_record_breaks
                SET break_in_at = ?,
                    break_out_at = ?,
                    original_break_in_at = ?,
                    original_break_out_at = ?,
                    is_corrected = ?,
                    is_cancelled = ?,
                    cancelled_at = ?,
                    cancelled_by_user_id = ?,
                    cancellation_reason = ?,
                    updated_at = ?,
                    lock_version = ?
                WHERE organization_id = ?
                  AND id = ?
                """);

        if (expectedLockVersion != null) {
            sql.append(" AND lock_version = ?");
            int rows = jdbcTemplate.update(
                    sql.toString(),
                    b.breakInAt().atOffset(ZoneOffset.UTC),
                    b.breakOutAt() != null ? b.breakOutAt().atOffset(ZoneOffset.UTC) : null,
                    b.originalBreakInAt() != null ? b.originalBreakInAt().atOffset(ZoneOffset.UTC) : null,
                    b.originalBreakOutAt() != null ? b.originalBreakOutAt().atOffset(ZoneOffset.UTC) : null,
                    b.isCorrected() ? 1 : 0,
                    b.isCancelled() ? 1 : 0,
                    b.cancelledAt() != null ? b.cancelledAt().atOffset(ZoneOffset.UTC) : null,
                    b.cancelledByUserId(),
                    b.cancellationReason(),
                    b.updatedAt().atOffset(ZoneOffset.UTC),
                    b.lockVersion(),
                    b.organizationId(),
                    b.id(),
                    expectedLockVersion
            );
            return rows > 0;
        } else {
            int rows = jdbcTemplate.update(
                    sql.toString(),
                    b.breakInAt().atOffset(ZoneOffset.UTC),
                    b.breakOutAt() != null ? b.breakOutAt().atOffset(ZoneOffset.UTC) : null,
                    b.originalBreakInAt() != null ? b.originalBreakInAt().atOffset(ZoneOffset.UTC) : null,
                    b.originalBreakOutAt() != null ? b.originalBreakOutAt().atOffset(ZoneOffset.UTC) : null,
                    b.isCorrected() ? 1 : 0,
                    b.isCancelled() ? 1 : 0,
                    b.cancelledAt() != null ? b.cancelledAt().atOffset(ZoneOffset.UTC) : null,
                    b.cancelledByUserId(),
                    b.cancellationReason(),
                    b.updatedAt().atOffset(ZoneOffset.UTC),
                    b.lockVersion(),
                    b.organizationId(),
                    b.id()
            );
            return rows > 0;
        }
    }

    @Override
    public List<AttendanceRecordBreak> findByRecordIds(UUID organizationId, List<UUID> recordIds) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        if (recordIds == null || recordIds.isEmpty()) {
            return List.of();
        }

        String placeholders = String.join(",", recordIds.stream().map(id -> "?").toList());
        String sql = """
                SELECT id, organization_id, attendance_record_id, employee_id, break_type, break_in_at, break_out_at,
                       is_computable, is_cancelled, cancelled_at, cancelled_by_user_id, cancellation_reason,
                       original_break_in_at, original_break_out_at, is_corrected, lock_version, created_at, updated_at
                FROM attendance_record_breaks
                WHERE organization_id = ? AND attendance_record_id IN (%s)
                ORDER BY attendance_record_id, break_in_at ASC
                """.formatted(placeholders);

        List<Object> params = new java.util.ArrayList<>();
        params.add(organizationId);
        params.addAll(recordIds);

        return jdbcTemplate.query(sql, BREAK_ROW_MAPPER, params.toArray());
    }
}
