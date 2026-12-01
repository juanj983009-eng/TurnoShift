package com.turnoshift.shiftdrop.infrastructure.persistence;

import com.turnoshift.shiftdrop.domain.ShiftDropClaim;
import com.turnoshift.shiftdrop.domain.ShiftDropClaimConflictException;
import com.turnoshift.shiftdrop.domain.ShiftDropClaimStatus;
import com.turnoshift.shiftdrop.domain.ShiftDropDomainException;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropClaimRepository;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Adaptador Spring JDBC para persistencia de postulaciones de colaboradores
 * a la bolsa de cobertura de cesiones (Bloque 5 / V41).
 */
@Repository
public class JdbcShiftDropClaimRepository implements ShiftDropClaimRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcShiftDropClaimRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    private static UUID toUuid(String val) {
        return val == null ? null : UUID.fromString(val);
    }

    private static Instant toInstant(ResultSet rs, String col) throws SQLException {
        OffsetDateTime odt = rs.getObject(col, OffsetDateTime.class);
        return odt == null ? null : odt.toInstant();
    }

    private static final RowMapper<ShiftDropClaim> CLAIM_ROW_MAPPER = (rs, rn) -> new ShiftDropClaim(
            toUuid(rs.getString("id")),
            toUuid(rs.getString("organization_id")),
            toUuid(rs.getString("shift_drop_id")),
            toUuid(rs.getString("candidate_employee_id")),
            ShiftDropClaimStatus.valueOf(rs.getString("status")),
            rs.getString("candidate_note"),
            rs.getString("rejection_reason"),
            rs.getLong("lock_version"),
            toInstant(rs, "created_at"),
            toInstant(rs, "updated_at")
    );

    @Override
    public Optional<ShiftDropClaim> findById(UUID organizationId, UUID claimId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(claimId, "claimId no puede ser nulo");

        String sql = """
                SELECT id, organization_id, shift_drop_id, candidate_employee_id,
                       status, candidate_note, rejection_reason, lock_version,
                       created_at, updated_at
                FROM shift_drop_claims
                WHERE organization_id = ? AND id = ?;
                """;

        List<ShiftDropClaim> results = jdbcTemplate.query(sql, CLAIM_ROW_MAPPER, organizationId, claimId);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public Optional<ShiftDropClaim> findPendingByEmployeeAndDrop(UUID organizationId, UUID candidateEmployeeId, UUID dropId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(candidateEmployeeId, "candidateEmployeeId no puede ser nulo");
        Objects.requireNonNull(dropId, "dropId no puede ser nulo");

        String sql = """
                SELECT id, organization_id, shift_drop_id, candidate_employee_id,
                       status, candidate_note, rejection_reason, lock_version,
                       created_at, updated_at
                FROM shift_drop_claims
                WHERE organization_id = ? AND candidate_employee_id = ? AND shift_drop_id = ? AND status = 'PENDIENTE';
                """;

        List<ShiftDropClaim> results = jdbcTemplate.query(sql, CLAIM_ROW_MAPPER, organizationId, candidateEmployeeId, dropId);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public List<ShiftDropClaim> findByShiftDropId(UUID organizationId, UUID dropId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(dropId, "dropId no puede ser nulo");

        String sql = """
                SELECT id, organization_id, shift_drop_id, candidate_employee_id,
                       status, candidate_note, rejection_reason, lock_version,
                       created_at, updated_at
                FROM shift_drop_claims
                WHERE organization_id = ? AND shift_drop_id = ?
                ORDER BY created_at ASC;
                """;

        return jdbcTemplate.query(sql, CLAIM_ROW_MAPPER, organizationId, dropId);
    }

    @Override
    public List<ShiftDropClaim> findByCandidateEmployeeId(UUID organizationId, UUID candidateEmployeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(candidateEmployeeId, "candidateEmployeeId no puede ser nulo");

        String sql = """
                SELECT id, organization_id, shift_drop_id, candidate_employee_id,
                       status, candidate_note, rejection_reason, lock_version,
                       created_at, updated_at
                FROM shift_drop_claims
                WHERE organization_id = ? AND candidate_employee_id = ?
                ORDER BY created_at DESC;
                """;

        return jdbcTemplate.query(sql, CLAIM_ROW_MAPPER, organizationId, candidateEmployeeId);
    }

    @Override
    @Transactional
    public ShiftDropClaim insert(ShiftDropClaim claim) {
        Objects.requireNonNull(claim, "claim no puede ser nulo");

        String sql = """
                INSERT INTO shift_drop_claims (
                    id, organization_id, shift_drop_id, candidate_employee_id,
                    status, candidate_note, rejection_reason, lock_version,
                    created_at, updated_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                """;

        try {
            jdbcTemplate.update(
                    sql,
                    claim.id(),
                    claim.organizationId(),
                    claim.shiftDropId(),
                    claim.candidateEmployeeId(),
                    claim.status().name(),
                    claim.candidateNote(),
                    claim.rejectionReason(),
                    claim.lockVersion(),
                    OffsetDateTime.ofInstant(claim.createdAt(), ZoneOffset.UTC),
                    OffsetDateTime.ofInstant(claim.updatedAt(), ZoneOffset.UTC)
            );

            return findById(claim.organizationId(), claim.id())
                    .orElseThrow(() -> new ShiftDropDomainException("No se pudo recuperar la postulación creada"));

        } catch (DuplicateKeyException e) {
            throw new ShiftDropClaimConflictException(
                    "El colaborador ya tiene una postulación pendiente para esta cesión (RN-042/RN-048)"
            );
        } catch (DataAccessException e) {
            throw new ShiftDropDomainException("Error al registrar postulación de cesión", e);
        }
    }

    @Override
    @Transactional
    public ShiftDropClaim updateStatusWithOptimisticLock(ShiftDropClaim claim) {
        Objects.requireNonNull(claim, "claim no puede ser nulo");

        String sql = """
                UPDATE shift_drop_claims
                SET status = ?,
                    candidate_note = ?,
                    rejection_reason = ?,
                    lock_version = lock_version + 1,
                    updated_at = SYSUTCDATETIME()
                WHERE organization_id = ? AND id = ? AND lock_version = ?;
                """;

        try {
            int rows = jdbcTemplate.update(
                    sql,
                    claim.status().name(),
                    claim.candidateNote(),
                    claim.rejectionReason(),
                    claim.organizationId(),
                    claim.id(),
                    claim.lockVersion() - 1
            );

            if (rows == 0) {
                throw new ShiftDropClaimConflictException(
                        "La postulación fue modificada concurrentemente o no existe (lock_version mismatch)"
                );
            }

            return findById(claim.organizationId(), claim.id())
                    .orElseThrow(() -> new ShiftDropDomainException("No se pudo recuperar la postulación actualizada"));

        } catch (DataAccessException e) {
            throw new ShiftDropDomainException("Error al actualizar estado de la postulación", e);
        }
    }

    @Override
    @Transactional
    public int discardOtherPendingClaims(
            UUID organizationId,
            UUID dropId,
            UUID winningClaimId,
            String rejectionReason,
            Instant now
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(dropId, "dropId no puede ser nulo");
        Objects.requireNonNull(winningClaimId, "winningClaimId no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        String sql = """
                UPDATE shift_drop_claims
                SET status = 'DESCARTADA',
                    rejection_reason = ?,
                    lock_version = lock_version + 1,
                    updated_at = ?
                WHERE organization_id = ? AND shift_drop_id = ? AND status = 'PENDIENTE' AND id <> ?;
                """;

        try {
            return jdbcTemplate.update(
                    sql,
                    rejectionReason,
                    OffsetDateTime.ofInstant(now, ZoneOffset.UTC),
                    organizationId,
                    dropId,
                    winningClaimId
            );
        } catch (DataAccessException e) {
            throw new ShiftDropDomainException("Error al descartar postulaciones pendientes restantes", e);
        }
    }

    @Override
    @Transactional
    public int discardAllPendingClaims(
            UUID organizationId,
            UUID dropId,
            String rejectionReason,
            Instant now
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(dropId, "dropId no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        String sql = """
                UPDATE shift_drop_claims
                SET status = 'DESCARTADA',
                    rejection_reason = ?,
                    lock_version = lock_version + 1,
                    updated_at = ?
                WHERE organization_id = ? AND shift_drop_id = ? AND status = 'PENDIENTE';
                """;

        try {
            return jdbcTemplate.update(
                    sql,
                    rejectionReason,
                    OffsetDateTime.ofInstant(now, ZoneOffset.UTC),
                    organizationId,
                    dropId
            );
        } catch (DataAccessException e) {
            throw new ShiftDropDomainException("Error al descartar todas las postulaciones pendientes", e);
        }
    }
}
