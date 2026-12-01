package com.turnoshift.absence.infrastructure.persistence;

import com.turnoshift.absence.domain.AbsenceRequest;
import com.turnoshift.absence.domain.AbsenceRequestRepository;
import com.turnoshift.absence.domain.AbsenceRequestStatus;
import com.turnoshift.absence.domain.exceptions.AbsenceRequestConflictException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcAbsenceRequestRepository implements AbsenceRequestRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcAbsenceRequestRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    private static final RowMapper<AbsenceRequest> ROW_MAPPER = new RowMapper<>() {
        @Override
        public AbsenceRequest mapRow(ResultSet rs, int rowNum) throws SQLException {
            UUID id = rs.getObject("id", UUID.class);
            UUID orgId = rs.getObject("organization_id", UUID.class);
            UUID empId = rs.getObject("employee_id", UUID.class);

            Instant startsAt = toInstant(rs.getObject("starts_at", OffsetDateTime.class));
            Instant endsAt = toInstant(rs.getObject("ends_at", OffsetDateTime.class));

            String reasonCode = rs.getString("reason_code");
            String explanation = rs.getString("explanation");
            AbsenceRequestStatus status = AbsenceRequestStatus.valueOf(rs.getString("status"));

            UUID unavailId = rs.getObject("unavailability_id", UUID.class);
            UUID reviewedBy = rs.getObject("reviewed_by_user_id", UUID.class);
            Instant reviewedAt = toInstant(rs.getObject("reviewed_at", OffsetDateTime.class));
            String reviewComment = rs.getString("review_comment");

            Instant cancelledAt = toInstant(rs.getObject("cancelled_at", OffsetDateTime.class));

            UUID createdBy = rs.getObject("created_by_user_id", UUID.class);
            Instant createdAt = toInstant(rs.getObject("created_at", OffsetDateTime.class));
            Instant updatedAt = toInstant(rs.getObject("updated_at", OffsetDateTime.class));
            long lockVersion = rs.getLong("lock_version");

            return AbsenceRequest.reconstruct(
                    id, orgId, empId, startsAt, endsAt, reasonCode, explanation,
                    status, unavailId, reviewedBy, reviewedAt, reviewComment,
                    cancelledAt, createdBy, createdAt, updatedAt, lockVersion
            );
        }

        private Instant toInstant(OffsetDateTime odt) {
            return odt != null ? odt.toInstant() : null;
        }
    };

    @Override
    public Optional<AbsenceRequest> findById(UUID organizationId, UUID id) {
        String sql = """
                SELECT organization_id, id, employee_id, starts_at, ends_at, reason_code,
                       explanation, status, unavailability_id, reviewed_by_user_id, reviewed_at,
                       review_comment, cancelled_at, created_by_user_id, created_at, updated_at, lock_version
                FROM absence_requests
                WHERE organization_id = ? AND id = ?
                """;
        List<AbsenceRequest> results = jdbcTemplate.query(sql, ROW_MAPPER, organizationId, id);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public List<AbsenceRequest> findByEmployee(UUID organizationId, UUID employeeId) {
        String sql = """
                SELECT organization_id, id, employee_id, starts_at, ends_at, reason_code,
                       explanation, status, unavailability_id, reviewed_by_user_id, reviewed_at,
                       review_comment, cancelled_at, created_by_user_id, created_at, updated_at, lock_version
                FROM absence_requests
                WHERE organization_id = ? AND employee_id = ?
                ORDER BY created_at DESC
                """;
        return jdbcTemplate.query(sql, ROW_MAPPER, organizationId, employeeId);
    }

    @Override
    public List<AbsenceRequest> findByOrganization(UUID organizationId, AbsenceRequestStatus status, UUID employeeId) {
        StringBuilder sql = new StringBuilder("""
                SELECT organization_id, id, employee_id, starts_at, ends_at, reason_code,
                       explanation, status, unavailability_id, reviewed_by_user_id, reviewed_at,
                       review_comment, cancelled_at, created_by_user_id, created_at, updated_at, lock_version
                FROM absence_requests
                WHERE organization_id = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(organizationId);

        if (status != null) {
            sql.append(" AND status = ?");
            params.add(status.name());
        }

        if (employeeId != null) {
            sql.append(" AND employee_id = ?");
            params.add(employeeId);
        }

        sql.append(" ORDER BY created_at DESC");

        return jdbcTemplate.query(sql.toString(), ROW_MAPPER, params.toArray());
    }

    @Override
    public AbsenceRequest insert(AbsenceRequest r) {
        String sql = """
                INSERT INTO absence_requests (
                    organization_id, id, employee_id, starts_at, ends_at, reason_code,
                    explanation, status, unavailability_id, reviewed_by_user_id, reviewed_at,
                    review_comment, cancelled_at, created_by_user_id, created_at, updated_at, lock_version
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;

        try {
            jdbcTemplate.update(
                    sql,
                    r.getOrganizationId(),
                    r.getId(),
                    r.getEmployeeId(),
                    r.getStartsAt().atOffset(ZoneOffset.UTC),
                    r.getEndsAt().atOffset(ZoneOffset.UTC),
                    r.getReasonCode(),
                    r.getExplanation(),
                    r.getStatus().name(),
                    r.getUnavailabilityId(),
                    r.getReviewedByUserId(),
                    r.getReviewedAt() != null ? r.getReviewedAt().atOffset(ZoneOffset.UTC) : null,
                    r.getReviewComment(),
                    r.getCancelledAt() != null ? r.getCancelledAt().atOffset(ZoneOffset.UTC) : null,
                    r.getCreatedByUserId(),
                    r.getCreatedAt().atOffset(ZoneOffset.UTC),
                    r.getUpdatedAt().atOffset(ZoneOffset.UTC),
                    r.getLockVersion()
            );
            return r;
        } catch (DuplicateKeyException e) {
            throw new AbsenceRequestConflictException("Ya existe una solicitud con ese identificador.");
        }
    }

    @Override
    public AbsenceRequest update(AbsenceRequest r, long expectedLockVersion) {
        String sql = """
                UPDATE absence_requests
                SET status = ?,
                    unavailability_id = ?,
                    reviewed_by_user_id = ?,
                    reviewed_at = ?,
                    review_comment = ?,
                    cancelled_at = ?,
                    updated_at = ?,
                    lock_version = ?
                WHERE organization_id = ? AND id = ? AND lock_version = ?
                """;

        int rows = jdbcTemplate.update(
                sql,
                r.getStatus().name(),
                r.getUnavailabilityId(),
                r.getReviewedByUserId(),
                r.getReviewedAt() != null ? r.getReviewedAt().atOffset(ZoneOffset.UTC) : null,
                r.getReviewComment(),
                r.getCancelledAt() != null ? r.getCancelledAt().atOffset(ZoneOffset.UTC) : null,
                r.getUpdatedAt().atOffset(ZoneOffset.UTC),
                r.getLockVersion(),
                r.getOrganizationId(),
                r.getId(),
                expectedLockVersion
        );

        if (rows == 0) {
            throw new AbsenceRequestConflictException(
                    "Conflicto de concurrencia: la solicitud fue modificada concurrentemente o no se encuentra en la versión esperada."
            );
        }

        return r;
    }
}
