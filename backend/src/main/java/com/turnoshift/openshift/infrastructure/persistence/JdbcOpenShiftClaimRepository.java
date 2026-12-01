package com.turnoshift.openshift.infrastructure.persistence;

import com.turnoshift.openshift.application.OpenShiftClaimView;
import com.turnoshift.openshift.domain.OpenShiftClaim;
import com.turnoshift.openshift.domain.OpenShiftClaimConflictException;
import com.turnoshift.openshift.domain.OpenShiftClaimStatus;
import com.turnoshift.openshift.domain.OpenShiftStatus;
import com.turnoshift.openshift.domain.ports.OpenShiftClaimRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcOpenShiftClaimRepository implements OpenShiftClaimRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcOpenShiftClaimRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    private static UUID toUuid(String val) {
        return val == null ? null : UUID.fromString(val);
    }

    private static Instant toInstant(ResultSet rs, String col) throws SQLException {
        OffsetDateTime odt = rs.getObject(col, OffsetDateTime.class);
        return odt == null ? null : odt.toInstant();
    }

    private static final RowMapper<OpenShiftClaim> CLAIM_ROW_MAPPER = (rs, rn) -> new OpenShiftClaim(
            toUuid(rs.getString("id")),
            toUuid(rs.getString("organization_id")),
            toUuid(rs.getString("open_shift_id")),
            toUuid(rs.getString("employee_id")),
            OpenShiftClaimStatus.valueOf(rs.getString("status")),
            rs.getString("rejection_reason"),
            rs.getString("cancellation_reason"),
            toUuid(rs.getString("applied_change_set_id")),
            rs.getLong("lock_version"),
            toInstant(rs, "created_at"),
            toInstant(rs, "updated_at")
    );

    private static final RowMapper<OpenShiftClaimView> CLAIM_VIEW_ROW_MAPPER = (rs, rn) -> new OpenShiftClaimView(
            toUuid(rs.getString("id")),
            toUuid(rs.getString("organization_id")),
            toUuid(rs.getString("open_shift_id")),
            toUuid(rs.getString("employee_id")),
            OpenShiftClaimStatus.valueOf(rs.getString("status")),
            rs.getString("rejection_reason"),
            rs.getString("cancellation_reason"),
            toUuid(rs.getString("applied_change_set_id")),
            rs.getLong("lock_version"),
            toInstant(rs, "created_at"),
            toInstant(rs, "updated_at"),
            toUuid(rs.getString("schedule_id")),
            toUuid(rs.getString("site_id")),
            rs.getString("site_name"),
            toUuid(rs.getString("position_id")),
            rs.getString("position_name"),
            toInstant(rs, "starts_at"),
            toInstant(rs, "ends_at"),
            rs.getString("shift_note"),
            OpenShiftStatus.valueOf(rs.getString("shift_status"))
    );

    private static final String BASE_VIEW_SELECT = """
            SELECT osc.id,
                   osc.organization_id,
                   osc.open_shift_id,
                   osc.employee_id,
                   osc.status,
                   osc.rejection_reason,
                   osc.cancellation_reason,
                   osc.applied_change_set_id,
                   osc.lock_version,
                   osc.created_at,
                   osc.updated_at,
                   os.schedule_id,
                   os.site_id,
                   s.name AS site_name,
                   os.position_id,
                   p.name AS position_name,
                   os.starts_at,
                   os.ends_at,
                   os.note AS shift_note,
                   os.status AS shift_status
            FROM open_shift_claims osc
            INNER JOIN open_shifts os ON os.organization_id = osc.organization_id AND os.id = osc.open_shift_id
            INNER JOIN sites s ON s.organization_id = os.organization_id AND s.id = os.site_id
            INNER JOIN positions p ON p.organization_id = os.organization_id AND p.id = os.position_id
            """;

    @Override
    public void insert(OpenShiftClaim claim) {
        String sql = """
                INSERT INTO open_shift_claims (
                    id, organization_id, open_shift_id, employee_id, status,
                    rejection_reason, cancellation_reason, applied_change_set_id,
                    lock_version, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;

        try {
            jdbcTemplate.update(
                    sql,
                    claim.id(),
                    claim.organizationId(),
                    claim.openShiftId(),
                    claim.employeeId(),
                    claim.status().name(),
                    claim.rejectionReason(),
                    claim.cancellationReason(),
                    claim.appliedChangeSetId(),
                    claim.lockVersion(),
                    OffsetDateTime.ofInstant(claim.createdAt(), ZoneOffset.UTC),
                    OffsetDateTime.ofInstant(claim.updatedAt(), ZoneOffset.UTC)
            );
        } catch (DuplicateKeyException dke) {
            throw new OpenShiftClaimConflictException("Ya existe una postulación pendiente para este turno.");
        }
    }

    @Override
    public void update(OpenShiftClaim claim) {
        String sql = """
                UPDATE open_shift_claims
                SET status = ?,
                    rejection_reason = ?,
                    cancellation_reason = ?,
                    applied_change_set_id = ?,
                    lock_version = ?,
                    updated_at = ?
                WHERE organization_id = ?
                  AND id = ?
                """;

        jdbcTemplate.update(
                sql,
                claim.status().name(),
                claim.rejectionReason(),
                claim.cancellationReason(),
                claim.appliedChangeSetId(),
                claim.lockVersion(),
                OffsetDateTime.ofInstant(claim.updatedAt(), ZoneOffset.UTC),
                claim.organizationId(),
                claim.id()
        );
    }

    @Override
    public boolean updateStatusWithOptimisticLock(
            UUID organizationId,
            UUID claimId,
            OpenShiftClaimStatus expectedStatus,
            OpenShiftClaimStatus newStatus,
            String cancellationReason,
            String rejectionReason,
            UUID appliedChangeSetId,
            long expectedLockVersion,
            Instant now
    ) {
        String sql = """
                UPDATE open_shift_claims
                SET status = ?,
                    rejection_reason = ?,
                    cancellation_reason = ?,
                    applied_change_set_id = ?,
                    lock_version = lock_version + 1,
                    updated_at = ?
                WHERE organization_id = ?
                  AND id = ?
                  AND status = ?
                  AND lock_version = ?
                """;

        int rows = jdbcTemplate.update(
                sql,
                newStatus.name(),
                rejectionReason,
                cancellationReason,
                appliedChangeSetId,
                OffsetDateTime.ofInstant(now, ZoneOffset.UTC),
                organizationId,
                claimId,
                expectedStatus.name(),
                expectedLockVersion
        );
        return rows > 0;
    }

    @Override
    public Optional<OpenShiftClaim> findById(UUID organizationId, UUID claimId) {
        String sql = """
                SELECT id, organization_id, open_shift_id, employee_id, status,
                       rejection_reason, cancellation_reason, applied_change_set_id,
                       lock_version, created_at, updated_at
                FROM open_shift_claims
                WHERE organization_id = ? AND id = ?
                """;
        List<OpenShiftClaim> results = jdbcTemplate.query(sql, CLAIM_ROW_MAPPER, organizationId, claimId);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public Optional<OpenShiftClaimView> findViewById(UUID organizationId, UUID claimId) {
        String sql = BASE_VIEW_SELECT + " WHERE osc.organization_id = ? AND osc.id = ?";
        List<OpenShiftClaimView> results = jdbcTemplate.query(sql, CLAIM_VIEW_ROW_MAPPER, organizationId, claimId);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public Optional<OpenShiftClaim> findPendingByEmployeeAndShift(UUID organizationId, UUID employeeId, UUID openShiftId) {
        String sql = """
                SELECT id, organization_id, open_shift_id, employee_id, status,
                       rejection_reason, cancellation_reason, applied_change_set_id,
                       lock_version, created_at, updated_at
                FROM open_shift_claims
                WHERE organization_id = ? AND employee_id = ? AND open_shift_id = ? AND status = 'PENDIENTE'
                """;
        List<OpenShiftClaim> results = jdbcTemplate.query(sql, CLAIM_ROW_MAPPER, organizationId, employeeId, openShiftId);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public boolean hasRejectedClaim(UUID organizationId, UUID employeeId, UUID openShiftId) {
        String sql = """
                SELECT COUNT(*)
                FROM open_shift_claims
                WHERE organization_id = ? AND employee_id = ? AND open_shift_id = ? AND status = 'RECHAZADA'
                """;
        Integer count = jdbcTemplate.queryForObject(sql, Integer.class, organizationId, employeeId, openShiftId);
        return count != null && count > 0;
    }

    @Override
    public List<OpenShiftClaimView> findClaimsByEmployee(UUID organizationId, UUID employeeId) {
        String sql = BASE_VIEW_SELECT + " WHERE osc.organization_id = ? AND osc.employee_id = ? ORDER BY osc.created_at DESC";
        return jdbcTemplate.query(sql, CLAIM_VIEW_ROW_MAPPER, organizationId, employeeId);
    }

    @Override
    public List<OpenShiftClaimView> findClaimsByOpenShift(UUID organizationId, UUID openShiftId) {
        String sql = BASE_VIEW_SELECT + " WHERE osc.organization_id = ? AND osc.open_shift_id = ? ORDER BY osc.created_at ASC";
        return jdbcTemplate.query(sql, CLAIM_VIEW_ROW_MAPPER, organizationId, openShiftId);
    }

    @Override
    public int discardOtherPendingClaims(UUID organizationId, UUID openShiftId, UUID winningClaimId, Instant now) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(openShiftId, "openShiftId no puede ser nulo");
        Objects.requireNonNull(winningClaimId, "winningClaimId no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        String sql = """
                UPDATE open_shift_claims
                SET status = 'DESCARTADA',
                    lock_version = lock_version + 1,
                    updated_at = ?
                WHERE organization_id = ?
                  AND open_shift_id = ?
                  AND status = 'PENDIENTE'
                  AND id <> ?
                """;

        return jdbcTemplate.update(
                sql,
                OffsetDateTime.ofInstant(now, ZoneOffset.UTC),
                organizationId,
                openShiftId,
                winningClaimId
        );
    }
}
