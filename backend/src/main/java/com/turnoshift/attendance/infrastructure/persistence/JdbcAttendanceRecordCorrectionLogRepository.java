package com.turnoshift.attendance.infrastructure.persistence;

import com.turnoshift.attendance.domain.AttendanceCorrectionTargetField;
import com.turnoshift.attendance.domain.AttendanceRecordCorrectionLog;
import com.turnoshift.attendance.domain.ports.AttendanceRecordCorrectionLogRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Adaptador JDBC para el historial inmutable de correcciones aplicadas a registros de asistencia.
 */
@Repository
public class JdbcAttendanceRecordCorrectionLogRepository implements AttendanceRecordCorrectionLogRepository {

    private final JdbcTemplate jdbcTemplate;

    private static final RowMapper<AttendanceRecordCorrectionLog> LOG_ROW_MAPPER = (rs, rowNum) -> {
        UUID id = rs.getObject("id", UUID.class);
        UUID orgId = rs.getObject("organization_id", UUID.class);
        UUID empId = rs.getObject("employee_id", UUID.class);
        UUID recordId = rs.getObject("attendance_record_id", UUID.class);
        UUID requestId = rs.getObject("correction_request_id", UUID.class);
        AttendanceCorrectionTargetField targetField = AttendanceCorrectionTargetField.valueOf(rs.getString("target_field"));
        Instant previousValue = toInstant(rs.getObject("previous_value", OffsetDateTime.class));
        Instant newValue = toInstant(rs.getObject("new_value", OffsetDateTime.class));
        UUID appliedByUserId = rs.getObject("applied_by_user_id", UUID.class);
        String appliedByDisplayName = rs.getString("applied_by_display_name");
        Instant appliedAt = toInstant(rs.getObject("applied_at", OffsetDateTime.class));
        String reason = rs.getString("reason");
        UUID breakId = rs.getObject("attendance_break_id", UUID.class);
        Instant previousEndValue = toInstant(rs.getObject("previous_end_value", OffsetDateTime.class));
        Instant newEndValue = toInstant(rs.getObject("new_end_value", OffsetDateTime.class));

        return new AttendanceRecordCorrectionLog(
                id,
                orgId,
                empId,
                recordId,
                requestId,
                targetField,
                previousValue,
                newValue,
                appliedByUserId,
                appliedByDisplayName,
                appliedAt,
                reason,
                breakId,
                previousEndValue,
                newEndValue
        );
    };

    public JdbcAttendanceRecordCorrectionLogRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    private static Instant toInstant(OffsetDateTime odt) {
        return odt != null ? odt.toInstant() : null;
    }

    @Override
    public AttendanceRecordCorrectionLog save(AttendanceRecordCorrectionLog log) {
        Objects.requireNonNull(log, "log no puede ser nulo");

        String sql = """
                INSERT INTO attendance_record_corrections (
                    organization_id, id, employee_id, attendance_record_id, correction_request_id,
                    target_field, previous_value, new_value, applied_by_user_id, applied_at, reason,
                    attendance_break_id, previous_end_value, new_end_value
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;

        jdbcTemplate.update(
                sql,
                log.organizationId(),
                log.id(),
                log.employeeId(),
                log.attendanceRecordId(),
                log.correctionRequestId(),
                log.targetField().name(),
                log.previousValue() != null ? log.previousValue().atOffset(ZoneOffset.UTC) : null,
                log.newValue() != null ? log.newValue().atOffset(ZoneOffset.UTC) : null,
                log.appliedByUserId(),
                log.appliedAt().atOffset(ZoneOffset.UTC),
                log.reason(),
                log.attendanceBreakId(),
                log.previousEndValue() != null ? log.previousEndValue().atOffset(ZoneOffset.UTC) : null,
                log.newEndValue() != null ? log.newEndValue().atOffset(ZoneOffset.UTC) : null
        );

        return log;
    }

    @Override
    public List<AttendanceRecordCorrectionLog> findByRecordId(UUID organizationId, UUID attendanceRecordId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(attendanceRecordId, "attendanceRecordId no puede ser nulo");

        String sql = """
                SELECT c.id, c.organization_id, c.employee_id, c.attendance_record_id,
                       c.correction_request_id, c.target_field, c.previous_value, c.new_value,
                       c.applied_by_user_id, u.display_name AS applied_by_display_name,
                       c.applied_at, c.reason,
                       c.attendance_break_id, c.previous_end_value, c.new_end_value
                FROM attendance_record_corrections c
                LEFT JOIN app_users u ON u.organization_id = c.organization_id AND u.id = c.applied_by_user_id
                WHERE c.organization_id = ? AND c.attendance_record_id = ?
                ORDER BY c.applied_at ASC
                """;

        return jdbcTemplate.query(sql, LOG_ROW_MAPPER, organizationId, attendanceRecordId);
    }
}
