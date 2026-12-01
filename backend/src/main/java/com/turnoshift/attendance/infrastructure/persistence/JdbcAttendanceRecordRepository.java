package com.turnoshift.attendance.infrastructure.persistence;

import com.turnoshift.attendance.domain.AttendanceRecord;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.AttendanceRecordWithEmployee;
import com.turnoshift.attendance.domain.exceptions.AttendanceRecordConflictException;
import com.turnoshift.attendance.domain.exceptions.NoOpenAttendanceRecordException;
import com.turnoshift.attendance.domain.exceptions.OpenAttendanceRecordAlreadyExistsException;
import com.turnoshift.attendance.domain.ports.AttendanceRecordRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Adaptador JDBC para registros de jornada y asistencia en Microsoft SQL Server.
 */
@Repository
public class JdbcAttendanceRecordRepository implements AttendanceRecordRepository {

    private final JdbcTemplate jdbcTemplate;

    private static final RowMapper<AttendanceRecord> RECORD_ROW_MAPPER = (rs, rowNum) -> {
        UUID id = rs.getObject("id", UUID.class);
        UUID orgId = rs.getObject("organization_id", UUID.class);
        UUID empId = rs.getObject("employee_id", UUID.class);
        Instant clockIn = toInstant(rs.getObject("clock_in_at", OffsetDateTime.class));
        Instant clockOut = toInstant(rs.getObject("clock_out_at", OffsetDateTime.class));
        AttendanceRecordStatus status = AttendanceRecordStatus.valueOf(rs.getString("status"));
        Instant createdAt = toInstant(rs.getObject("created_at", OffsetDateTime.class));
        Instant updatedAt = toInstant(rs.getObject("updated_at", OffsetDateTime.class));
        Instant originalClockIn = toInstant(rs.getObject("original_clock_in_at", OffsetDateTime.class));
        Instant originalClockOut = toInstant(rs.getObject("original_clock_out_at", OffsetDateTime.class));
        boolean isCorrected = rs.getBoolean("is_corrected");
        long lockVersion = rs.getLong("lock_version");

        return new AttendanceRecord(
                id,
                orgId,
                empId,
                clockIn,
                clockOut,
                status,
                createdAt,
                updatedAt,
                originalClockIn,
                originalClockOut,
                isCorrected,
                lockVersion
        );
    };

    private static final RowMapper<AttendanceRecordWithEmployee> WITH_EMPLOYEE_ROW_MAPPER = (rs, rowNum) -> {
        UUID id = rs.getObject("id", UUID.class);
        UUID orgId = rs.getObject("organization_id", UUID.class);
        UUID empId = rs.getObject("employee_id", UUID.class);
        String code = rs.getString("employee_code");
        String displayName = rs.getString("employee_display_name");
        Instant clockIn = toInstant(rs.getObject("clock_in_at", OffsetDateTime.class));
        Instant clockOut = toInstant(rs.getObject("clock_out_at", OffsetDateTime.class));
        AttendanceRecordStatus status = AttendanceRecordStatus.valueOf(rs.getString("status"));
        Instant createdAt = toInstant(rs.getObject("created_at", OffsetDateTime.class));
        Instant updatedAt = toInstant(rs.getObject("updated_at", OffsetDateTime.class));
        Instant originalClockIn = toInstant(rs.getObject("original_clock_in_at", OffsetDateTime.class));
        Instant originalClockOut = toInstant(rs.getObject("original_clock_out_at", OffsetDateTime.class));
        boolean isCorrected = rs.getBoolean("is_corrected");
        long lockVersion = rs.getLong("lock_version");

        return new AttendanceRecordWithEmployee(
                id,
                orgId,
                empId,
                code,
                displayName,
                clockIn,
                clockOut,
                status,
                createdAt,
                updatedAt,
                originalClockIn,
                originalClockOut,
                isCorrected,
                lockVersion
        );
    };

    public JdbcAttendanceRecordRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    private static Instant toInstant(OffsetDateTime odt) {
        return odt != null ? odt.toInstant() : null;
    }

    @Override
    public Optional<AttendanceRecord> findOpenByEmployee(UUID organizationId, UUID employeeId) {
        String sql = """
                SELECT id, organization_id, employee_id, clock_in_at, clock_out_at, status, created_at, updated_at,
                       original_clock_in_at, original_clock_out_at, is_corrected, lock_version
                FROM attendance_records
                WHERE organization_id = ? AND employee_id = ? AND clock_out_at IS NULL
                """;
        List<AttendanceRecord> results = jdbcTemplate.query(sql, RECORD_ROW_MAPPER, organizationId, employeeId);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public Optional<AttendanceRecord> findById(UUID organizationId, UUID id) {
        String sql = """
                SELECT id, organization_id, employee_id, clock_in_at, clock_out_at, status, created_at, updated_at,
                       original_clock_in_at, original_clock_out_at, is_corrected, lock_version
                FROM attendance_records
                WHERE organization_id = ? AND id = ?
                """;
        List<AttendanceRecord> results = jdbcTemplate.query(sql, RECORD_ROW_MAPPER, organizationId, id);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public Optional<AttendanceRecord> findByIdWithLock(UUID organizationId, UUID id) {
        String sql = """
                SELECT id, organization_id, employee_id, clock_in_at, clock_out_at, status, created_at, updated_at,
                       original_clock_in_at, original_clock_out_at, is_corrected, lock_version
                FROM attendance_records WITH (UPDLOCK, HOLDLOCK)
                WHERE organization_id = ? AND id = ?
                """;
        List<AttendanceRecord> results = jdbcTemplate.query(sql, RECORD_ROW_MAPPER, organizationId, id);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public Optional<AttendanceRecord> findLatestByEmployee(UUID organizationId, UUID employeeId) {
        String sql = """
                SELECT TOP 1 id, organization_id, employee_id, clock_in_at, clock_out_at, status, created_at, updated_at,
                             original_clock_in_at, original_clock_out_at, is_corrected, lock_version
                FROM attendance_records
                WHERE organization_id = ? AND employee_id = ?
                ORDER BY clock_in_at DESC
                """;
        List<AttendanceRecord> results = jdbcTemplate.query(sql, RECORD_ROW_MAPPER, organizationId, employeeId);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public boolean closeIfOpen(UUID organizationId, UUID id, Instant clockOutAt, Instant updatedAt) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(clockOutAt, "clockOutAt no puede ser nulo");

        String sql = """
                UPDATE attendance_records
                SET clock_out_at = ?,
                    status = 'CERRADA',
                    updated_at = ?,
                    lock_version = lock_version + 1
                WHERE organization_id = ?
                  AND id = ?
                  AND clock_out_at IS NULL
                  AND status = 'ABIERTA'
                  AND clock_in_at <= ?
                """;

        int rows = jdbcTemplate.update(
                sql,
                clockOutAt.atOffset(ZoneOffset.UTC),
                (updatedAt != null ? updatedAt : clockOutAt).atOffset(ZoneOffset.UTC),
                organizationId,
                id,
                clockOutAt.atOffset(ZoneOffset.UTC)
        );
        return rows > 0;
    }

    @Override
    public AttendanceRecord save(AttendanceRecord record) {
        Objects.requireNonNull(record, "record no puede ser nulo");

        if (record.status() == AttendanceRecordStatus.CERRADA) {
            boolean closed = closeIfOpen(
                    record.organizationId(),
                    record.id(),
                    record.clockOutAt(),
                    record.updatedAt()
            );
            if (!closed) {
                throw new NoOpenAttendanceRecordException(
                        "La jornada ya se encuentra cerrada por otra solicitud o no existe."
                );
            }
            return record;
        }

        String insertSql = """
                INSERT INTO attendance_records (
                    organization_id, id, employee_id, clock_in_at, clock_out_at, status, created_at, updated_at,
                    original_clock_in_at, original_clock_out_at, is_corrected, lock_version
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;

        try {
            jdbcTemplate.update(
                    insertSql,
                    record.organizationId(),
                    record.id(),
                    record.employeeId(),
                    record.clockInAt().atOffset(ZoneOffset.UTC),
                    record.clockOutAt() != null ? record.clockOutAt().atOffset(ZoneOffset.UTC) : null,
                    record.status().name(),
                    record.createdAt().atOffset(ZoneOffset.UTC),
                    record.updatedAt().atOffset(ZoneOffset.UTC),
                    record.originalClockInAt() != null ? record.originalClockInAt().atOffset(ZoneOffset.UTC) : null,
                    record.originalClockOutAt() != null ? record.originalClockOutAt().atOffset(ZoneOffset.UTC) : null,
                    record.isCorrected(),
                    record.lockVersion()
            );
            return record;
        } catch (DataIntegrityViolationException e) {
            throw new OpenAttendanceRecordAlreadyExistsException(
                    "El colaborador ya cuenta con una jornada de trabajo abierta o existe conflicto de concurrencia."
            );
        }
    }

    @Override
    public void updateCorrected(AttendanceRecord record, long expectedLockVersion) {
        Objects.requireNonNull(record, "record no puede ser nulo");

        String sql = """
                UPDATE attendance_records
                SET clock_in_at = ?,
                    clock_out_at = ?,
                    status = ?,
                    original_clock_in_at = ?,
                    original_clock_out_at = ?,
                    is_corrected = 1,
                    updated_at = ?,
                    lock_version = ?
                WHERE organization_id = ?
                  AND id = ?
                  AND lock_version = ?
                """;

        int rows = jdbcTemplate.update(
                sql,
                record.clockInAt().atOffset(ZoneOffset.UTC),
                record.clockOutAt() != null ? record.clockOutAt().atOffset(ZoneOffset.UTC) : null,
                record.status().name(),
                record.originalClockInAt() != null ? record.originalClockInAt().atOffset(ZoneOffset.UTC) : null,
                record.originalClockOutAt() != null ? record.originalClockOutAt().atOffset(ZoneOffset.UTC) : null,
                record.updatedAt().atOffset(ZoneOffset.UTC),
                record.lockVersion(),
                record.organizationId(),
                record.id(),
                expectedLockVersion
        );

        if (rows == 0) {
            throw new AttendanceRecordConflictException(
                    "El registro de asistencia ha sido modificado concurrentemente (versión esperada: "
                            + expectedLockVersion + ") o ya no existe."
            );
        }
    }

    @Override
    public List<AttendanceRecord> findByEmployee(UUID organizationId, UUID employeeId, Instant from, Instant to) {
        StringBuilder sql = new StringBuilder("""
                SELECT id, organization_id, employee_id, clock_in_at, clock_out_at, status, created_at, updated_at,
                       original_clock_in_at, original_clock_out_at, is_corrected, lock_version
                FROM attendance_records
                WHERE organization_id = ? AND employee_id = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(organizationId);
        params.add(employeeId);

        if (from != null) {
            sql.append(" AND clock_in_at >= ?");
            params.add(from.atOffset(ZoneOffset.UTC));
        }

        if (to != null) {
            sql.append(" AND clock_in_at <= ?");
            params.add(to.atOffset(ZoneOffset.UTC));
        }

        sql.append(" ORDER BY clock_in_at DESC");

        return jdbcTemplate.query(sql.toString(), RECORD_ROW_MAPPER, params.toArray());
    }

    @Override
    public List<AttendanceRecordWithEmployee> findByOrganization(
            UUID organizationId,
            UUID employeeId,
            Instant from,
            Instant to,
            AttendanceRecordStatus status
    ) {
        StringBuilder sql = new StringBuilder("""
                SELECT
                    ar.id,
                    ar.organization_id,
                    ar.employee_id,
                    ar.clock_in_at,
                    ar.clock_out_at,
                    ar.status,
                    ar.created_at,
                    ar.updated_at,
                    ar.original_clock_in_at,
                    ar.original_clock_out_at,
                    ar.is_corrected,
                    ar.lock_version,
                    e.code AS employee_code,
                    e.display_name AS employee_display_name
                FROM attendance_records ar
                JOIN employees e ON e.organization_id = ar.organization_id AND e.id = ar.employee_id
                WHERE ar.organization_id = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(organizationId);

        if (employeeId != null) {
            sql.append(" AND ar.employee_id = ?");
            params.add(employeeId);
        }

        if (from != null) {
            // Recupera jornadas que intersectan el rango (incluso si comenzaron antes de 'from')
            sql.append(" AND (ar.clock_out_at IS NULL OR ar.clock_out_at > ?)");
            params.add(from.atOffset(ZoneOffset.UTC));
        }

        if (to != null) {
            sql.append(" AND ar.clock_in_at < ?");
            params.add(to.atOffset(ZoneOffset.UTC));
        }

        if (status != null) {
            sql.append(" AND ar.status = ?");
            params.add(status.name());
        }

        sql.append(" ORDER BY ar.clock_in_at DESC");

        return jdbcTemplate.query(sql.toString(), WITH_EMPLOYEE_ROW_MAPPER, params.toArray());
    }
}
