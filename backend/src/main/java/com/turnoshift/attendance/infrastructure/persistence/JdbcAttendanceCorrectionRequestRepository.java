package com.turnoshift.attendance.infrastructure.persistence;

import com.turnoshift.attendance.domain.AttendanceCorrectionRequest;
import com.turnoshift.attendance.domain.AttendanceCorrectionRequestStatus;
import com.turnoshift.attendance.domain.AttendanceCorrectionRequestWithDetails;
import com.turnoshift.attendance.domain.AttendanceCorrectionTargetField;
import com.turnoshift.attendance.domain.AttendanceRecordStatus;
import com.turnoshift.attendance.domain.exceptions.AttendanceCorrectionRequestConflictException;
import com.turnoshift.attendance.domain.ports.AttendanceCorrectionRequestRepository;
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
 * Adaptador JDBC para solicitudes de revisión/corrección de asistencia en SQL Server.
 */
@Repository
public class JdbcAttendanceCorrectionRequestRepository implements AttendanceCorrectionRequestRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcAttendanceCorrectionRequestRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    private static final RowMapper<AttendanceCorrectionRequest> ROW_MAPPER = (rs, rowNum) -> {
        UUID id = rs.getObject("id", UUID.class);
        UUID orgId = rs.getObject("organization_id", UUID.class);
        UUID empId = rs.getObject("employee_id", UUID.class);
        UUID recordId = rs.getObject("attendance_record_id", UUID.class);
        AttendanceCorrectionTargetField targetField = AttendanceCorrectionTargetField.valueOf(rs.getString("target_field"));
        Instant proposedDateTime = toInstant(rs.getObject("proposed_datetime", OffsetDateTime.class));
        String reason = rs.getString("reason");
        AttendanceCorrectionRequestStatus status = AttendanceCorrectionRequestStatus.valueOf(rs.getString("status"));
        UUID reviewedByUserId = rs.getObject("reviewed_by_user_id", UUID.class);
        Instant reviewedAt = toInstant(rs.getObject("reviewed_at", OffsetDateTime.class));
        String reviewComment = rs.getString("review_comment");
        UUID createdByUserId = rs.getObject("created_by_user_id", UUID.class);
        Instant createdAt = toInstant(rs.getObject("created_at", OffsetDateTime.class));
        Instant updatedAt = toInstant(rs.getObject("updated_at", OffsetDateTime.class));
        long lockVersion = rs.getLong("lock_version");
        UUID breakId = rs.getObject("attendance_break_id", UUID.class);
        String breakType = rs.getString("break_type");
        Instant proposedBreakEnd = toInstant(rs.getObject("proposed_break_end", OffsetDateTime.class));

        return new AttendanceCorrectionRequest(
                id,
                orgId,
                empId,
                recordId,
                targetField,
                proposedDateTime,
                reason,
                status,
                reviewedByUserId,
                reviewedAt,
                reviewComment,
                createdByUserId,
                createdAt,
                updatedAt,
                lockVersion,
                breakId,
                breakType,
                proposedBreakEnd
        );
    };

    private static final RowMapper<AttendanceCorrectionRequestWithDetails> DETAILS_ROW_MAPPER = (rs, rowNum) -> {
        UUID id = rs.getObject("id", UUID.class);
        UUID orgId = rs.getObject("organization_id", UUID.class);
        UUID empId = rs.getObject("employee_id", UUID.class);
        String employeeCode = rs.getString("employee_code");
        String employeeDisplayName = rs.getString("employee_display_name");
        UUID recordId = rs.getObject("attendance_record_id", UUID.class);
        Instant recordClockIn = toInstant(rs.getObject("record_clock_in_at", OffsetDateTime.class));
        Instant recordClockOut = toInstant(rs.getObject("record_clock_out_at", OffsetDateTime.class));
        AttendanceRecordStatus recordStatus = rs.getString("record_status") != null
                ? AttendanceRecordStatus.valueOf(rs.getString("record_status"))
                : null;
        AttendanceCorrectionTargetField targetField = AttendanceCorrectionTargetField.valueOf(rs.getString("target_field"));
        Instant proposedDateTime = toInstant(rs.getObject("proposed_datetime", OffsetDateTime.class));
        String reason = rs.getString("reason");
        AttendanceCorrectionRequestStatus status = AttendanceCorrectionRequestStatus.valueOf(rs.getString("status"));
        UUID reviewedByUserId = rs.getObject("reviewed_by_user_id", UUID.class);
        String reviewerDisplayName = rs.getString("reviewer_display_name");
        Instant reviewedAt = toInstant(rs.getObject("reviewed_at", OffsetDateTime.class));
        String reviewComment = rs.getString("review_comment");
        UUID createdByUserId = rs.getObject("created_by_user_id", UUID.class);
        Instant createdAt = toInstant(rs.getObject("created_at", OffsetDateTime.class));
        Instant updatedAt = toInstant(rs.getObject("updated_at", OffsetDateTime.class));
        long lockVersion = rs.getLong("lock_version");
        UUID breakId = rs.getObject("attendance_break_id", UUID.class);
        String breakType = rs.getString("break_type");
        Instant proposedBreakEnd = toInstant(rs.getObject("proposed_break_end", OffsetDateTime.class));
        Instant currentBreakInAt = toInstant(rs.getObject("current_break_in_at", OffsetDateTime.class));
        Instant currentBreakOutAt = toInstant(rs.getObject("current_break_out_at", OffsetDateTime.class));

        return new AttendanceCorrectionRequestWithDetails(
                id,
                orgId,
                empId,
                employeeCode,
                employeeDisplayName,
                recordId,
                recordClockIn,
                recordClockOut,
                recordStatus,
                targetField,
                proposedDateTime,
                reason,
                status,
                reviewedByUserId,
                reviewerDisplayName,
                reviewedAt,
                reviewComment,
                createdByUserId,
                createdAt,
                updatedAt,
                lockVersion,
                breakId,
                breakType,
                proposedBreakEnd,
                currentBreakInAt,
                currentBreakOutAt
        );
    };

    @Override
    public AttendanceCorrectionRequest save(AttendanceCorrectionRequest r) {
        String countSql = "SELECT COUNT(*) FROM attendance_correction_requests WHERE organization_id = ? AND id = ?";
        Integer count = jdbcTemplate.queryForObject(countSql, Integer.class, r.organizationId(), r.id());

        if (count != null && count > 0) {
            String updateSql = """
                    UPDATE attendance_correction_requests
                    SET status = ?,
                        reviewed_by_user_id = ?,
                        reviewed_at = ?,
                        review_comment = ?,
                        updated_at = ?,
                        lock_version = ?
                    WHERE organization_id = ? AND id = ? AND lock_version = ?
                    """;

            int affected = jdbcTemplate.update(
                    updateSql,
                    r.status().name(),
                    r.reviewedByUserId(),
                    r.reviewedAt() != null ? r.reviewedAt().atOffset(ZoneOffset.UTC) : null,
                    r.reviewComment(),
                    r.updatedAt().atOffset(ZoneOffset.UTC),
                    r.lockVersion(),
                    r.organizationId(),
                    r.id(),
                    r.lockVersion() - 1 // previous version
            );

            if (affected == 0) {
                throw new AttendanceCorrectionRequestConflictException(
                        "La solicitud de corrección ya fue procesada o modificada por otro usuario (conflicto de versión)."
                );
            }
            return r;
        } else {
            String insertSql = """
                    INSERT INTO attendance_correction_requests (
                        organization_id, id, employee_id, attendance_record_id,
                        target_field, proposed_datetime, reason, status,
                        reviewed_by_user_id, reviewed_at, review_comment,
                        created_by_user_id, created_at, updated_at, lock_version,
                        attendance_break_id, break_type, proposed_break_end
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """;

            try {
                jdbcTemplate.update(
                        insertSql,
                        r.organizationId(),
                        r.id(),
                        r.employeeId(),
                        r.attendanceRecordId(),
                        r.targetField().name(),
                        r.proposedDateTime() != null ? r.proposedDateTime().atOffset(ZoneOffset.UTC) : null,
                        r.reason(),
                        r.status().name(),
                        r.reviewedByUserId(),
                        r.reviewedAt() != null ? r.reviewedAt().atOffset(ZoneOffset.UTC) : null,
                        r.reviewComment(),
                        r.createdByUserId(),
                        r.createdAt().atOffset(ZoneOffset.UTC),
                        r.updatedAt().atOffset(ZoneOffset.UTC),
                        r.lockVersion(),
                        r.attendanceBreakId(),
                        r.breakType(),
                        r.proposedBreakEnd() != null ? r.proposedBreakEnd().atOffset(ZoneOffset.UTC) : null
                );
                return r;
            } catch (DataIntegrityViolationException e) {
                if (e.getMessage() != null && (e.getMessage().contains("uix_attendance_correction_pending")
                        || e.getMessage().contains("uix_attendance_correction_record_pending")
                        || e.getMessage().contains("uix_attendance_correction_break_pending"))) {
                    throw new AttendanceCorrectionRequestConflictException(
                            "Ya existe una solicitud pendiente de revisión para esta marcación o pausa (" + r.targetField() + ")."
                    );
                }
                throw new AttendanceCorrectionRequestConflictException(
                        "No se pudo registrar la solicitud por conflicto de datos o identificador duplicado."
                );
            }
        }
    }

    @Override
    public Optional<AttendanceCorrectionRequest> findById(UUID organizationId, UUID id) {
        String sql = """
                SELECT id, organization_id, employee_id, attendance_record_id,
                       target_field, proposed_datetime, reason, status,
                       reviewed_by_user_id, reviewed_at, review_comment,
                       created_by_user_id, created_at, updated_at, lock_version,
                       attendance_break_id, break_type, proposed_break_end
                FROM attendance_correction_requests
                WHERE organization_id = ? AND id = ?
                """;
        List<AttendanceCorrectionRequest> results = jdbcTemplate.query(sql, ROW_MAPPER, organizationId, id);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public Optional<AttendanceCorrectionRequest> findByIdWithLock(UUID organizationId, UUID id) {
        String sql = """
                SELECT id, organization_id, employee_id, attendance_record_id,
                       target_field, proposed_datetime, reason, status,
                       reviewed_by_user_id, reviewed_at, review_comment,
                       created_by_user_id, created_at, updated_at, lock_version,
                       attendance_break_id, break_type, proposed_break_end
                FROM attendance_correction_requests WITH (UPDLOCK, HOLDLOCK)
                WHERE organization_id = ? AND id = ?
                """;
        List<AttendanceCorrectionRequest> results = jdbcTemplate.query(sql, ROW_MAPPER, organizationId, id);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public List<AttendanceCorrectionRequestWithDetails> findByEmployee(UUID organizationId, UUID employeeId) {
        String sql = """
                SELECT
                    acr.id,
                    acr.organization_id,
                    acr.employee_id,
                    e.code AS employee_code,
                    e.display_name AS employee_display_name,
                    acr.attendance_record_id,
                    ar.clock_in_at AS record_clock_in_at,
                    ar.clock_out_at AS record_clock_out_at,
                    ar.status AS record_status,
                    acr.target_field,
                    acr.proposed_datetime,
                    acr.reason,
                    acr.status,
                    acr.reviewed_by_user_id,
                    u_rev.display_name AS reviewer_display_name,
                    acr.reviewed_at,
                    acr.review_comment,
                    acr.created_by_user_id,
                    acr.created_at,
                    acr.updated_at,
                    acr.lock_version,
                    acr.attendance_break_id,
                    acr.break_type,
                    acr.proposed_break_end,
                    arb.break_in_at AS current_break_in_at,
                    arb.break_out_at AS current_break_out_at
                FROM attendance_correction_requests acr
                JOIN employees e ON e.organization_id = acr.organization_id AND e.id = acr.employee_id
                JOIN attendance_records ar ON ar.organization_id = acr.organization_id AND ar.id = acr.attendance_record_id
                LEFT JOIN attendance_record_breaks arb ON arb.organization_id = acr.organization_id AND arb.id = acr.attendance_break_id
                LEFT JOIN app_users u_rev ON u_rev.organization_id = acr.organization_id AND u_rev.id = acr.reviewed_by_user_id
                WHERE acr.organization_id = ? AND acr.employee_id = ?
                ORDER BY acr.created_at DESC
                """;

        return jdbcTemplate.query(sql, DETAILS_ROW_MAPPER, organizationId, employeeId);
    }

    @Override
    public List<AttendanceCorrectionRequestWithDetails> findByOrganization(
            UUID organizationId,
            UUID employeeId,
            AttendanceCorrectionRequestStatus status
    ) {
        StringBuilder sql = new StringBuilder("""
                SELECT
                    acr.id,
                    acr.organization_id,
                    acr.employee_id,
                    e.code AS employee_code,
                    e.display_name AS employee_display_name,
                    acr.attendance_record_id,
                    ar.clock_in_at AS record_clock_in_at,
                    ar.clock_out_at AS record_clock_out_at,
                    ar.status AS record_status,
                    acr.target_field,
                    acr.proposed_datetime,
                    acr.reason,
                    acr.status,
                    acr.reviewed_by_user_id,
                    u_rev.display_name AS reviewer_display_name,
                    acr.reviewed_at,
                    acr.review_comment,
                    acr.created_by_user_id,
                    acr.created_at,
                    acr.updated_at,
                    acr.lock_version,
                    acr.attendance_break_id,
                    acr.break_type,
                    acr.proposed_break_end,
                    arb.break_in_at AS current_break_in_at,
                    arb.break_out_at AS current_break_out_at
                FROM attendance_correction_requests acr
                JOIN employees e ON e.organization_id = acr.organization_id AND e.id = acr.employee_id
                JOIN attendance_records ar ON ar.organization_id = acr.organization_id AND ar.id = acr.attendance_record_id
                LEFT JOIN attendance_record_breaks arb ON arb.organization_id = acr.organization_id AND arb.id = acr.attendance_break_id
                LEFT JOIN app_users u_rev ON u_rev.organization_id = acr.organization_id AND u_rev.id = acr.reviewed_by_user_id
                WHERE acr.organization_id = ?
                """);

        List<Object> params = new ArrayList<>();
        params.add(organizationId);

        if (employeeId != null) {
            sql.append(" AND acr.employee_id = ?");
            params.add(employeeId);
        }

        if (status != null) {
            sql.append(" AND acr.status = ?");
            params.add(status.name());
        }

        sql.append(" ORDER BY acr.created_at DESC");

        return jdbcTemplate.query(sql.toString(), DETAILS_ROW_MAPPER, params.toArray());
    }

    @Override
    public boolean existsPendingForRecordAndField(
            UUID organizationId,
            UUID attendanceRecordId,
            AttendanceCorrectionTargetField targetField
    ) {
        String sql = """
                SELECT COUNT(*) FROM attendance_correction_requests
                WHERE organization_id = ?
                  AND attendance_record_id = ?
                  AND target_field = ?
                  AND status = 'PENDIENTE'
                """;
        Integer count = jdbcTemplate.queryForObject(sql, Integer.class, organizationId, attendanceRecordId, targetField.name());
        return count != null && count > 0;
    }

    @Override
    public boolean existsPendingForRecordBreakAndField(
            UUID organizationId,
            UUID attendanceRecordId,
            UUID attendanceBreakId,
            AttendanceCorrectionTargetField targetField
    ) {
        if (attendanceBreakId == null) {
            String sql = """
                    SELECT COUNT(*) FROM attendance_correction_requests
                    WHERE organization_id = ?
                      AND attendance_record_id = ?
                      AND attendance_break_id IS NULL
                      AND target_field = ?
                      AND status = 'PENDIENTE'
                    """;
            Integer count = jdbcTemplate.queryForObject(sql, Integer.class, organizationId, attendanceRecordId, targetField.name());
            return count != null && count > 0;
        } else {
            String sql = """
                    SELECT COUNT(*) FROM attendance_correction_requests
                    WHERE organization_id = ?
                      AND attendance_record_id = ?
                      AND attendance_break_id = ?
                      AND target_field = ?
                      AND status = 'PENDIENTE'
                    """;
            Integer count = jdbcTemplate.queryForObject(sql, Integer.class, organizationId, attendanceRecordId, attendanceBreakId, targetField.name());
            return count != null && count > 0;
        }
    }

    private static Instant toInstant(OffsetDateTime odt) {
        return odt != null ? odt.toInstant() : null;
    }
}
