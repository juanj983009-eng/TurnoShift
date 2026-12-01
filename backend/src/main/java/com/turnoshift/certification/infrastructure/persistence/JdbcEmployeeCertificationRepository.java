package com.turnoshift.certification.infrastructure.persistence;

import com.turnoshift.certification.application.EmployeeCertificationView;
import com.turnoshift.certification.domain.EmployeeCertification;
import com.turnoshift.certification.domain.EmployeeCertificationRepository;
import com.turnoshift.certification.domain.EmployeeCertificationStatus;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Adaptador JDBC para la persistencia de las acreditaciones de colaboradores en SQL Server.
 */
@Repository
public class JdbcEmployeeCertificationRepository implements EmployeeCertificationRepository {

    private final JdbcTemplate jdbcTemplate;

    private static final RowMapper<EmployeeCertificationView> EMPLOYEE_CERTIFICATION_VIEW_ROW_MAPPER = (rs, rowNum) -> {
        UUID id = UUID.fromString(rs.getString("id"));
        UUID orgId = UUID.fromString(rs.getString("organization_id"));
        UUID empId = UUID.fromString(rs.getString("employee_id"));
        UUID certId = UUID.fromString(rs.getString("certification_id"));
        String certCode = rs.getString("cert_code");
        String certName = rs.getString("cert_name");
        LocalDate validFrom = rs.getDate("valid_from").toLocalDate();
        Date validUntilSql = rs.getDate("valid_until");
        LocalDate validUntil = validUntilSql != null ? validUntilSql.toLocalDate() : null;
        EmployeeCertificationStatus status = EmployeeCertificationStatus.valueOf(rs.getString("status"));

        OffsetDateTime revokedAtOdt = rs.getObject("revoked_at", OffsetDateTime.class);
        Instant revokedAt = revokedAtOdt != null ? revokedAtOdt.toInstant() : null;

        String revokedByStr = rs.getString("revoked_by_user_id");
        UUID revokedByUserId = revokedByStr != null ? UUID.fromString(revokedByStr) : null;

        String revocationReason = rs.getString("revocation_reason");
        long lockVersion = rs.getLong("lock_version");
        Instant createdAt = rs.getObject("created_at", OffsetDateTime.class).toInstant();
        Instant updatedAt = rs.getObject("updated_at", OffsetDateTime.class).toInstant();

        return new EmployeeCertificationView(
                id,
                orgId,
                empId,
                certId,
                certCode,
                certName,
                validFrom,
                validUntil,
                status,
                revokedAt,
                revokedByUserId,
                revocationReason,
                lockVersion,
                createdAt,
                updatedAt
        );
    };

    private static final RowMapper<EmployeeCertification> EMPLOYEE_CERTIFICATION_ROW_MAPPER = (rs, rowNum) -> {
        UUID id = UUID.fromString(rs.getString("id"));
        UUID orgId = UUID.fromString(rs.getString("organization_id"));
        UUID empId = UUID.fromString(rs.getString("employee_id"));
        UUID certId = UUID.fromString(rs.getString("certification_id"));
        LocalDate validFrom = rs.getDate("valid_from").toLocalDate();
        Date validUntilSql = rs.getDate("valid_until");
        LocalDate validUntil = validUntilSql != null ? validUntilSql.toLocalDate() : null;
        EmployeeCertificationStatus status = EmployeeCertificationStatus.valueOf(rs.getString("status"));

        OffsetDateTime revokedAtOdt = rs.getObject("revoked_at", OffsetDateTime.class);
        Instant revokedAt = revokedAtOdt != null ? revokedAtOdt.toInstant() : null;

        String revokedByStr = rs.getString("revoked_by_user_id");
        UUID revokedByUserId = revokedByStr != null ? UUID.fromString(revokedByStr) : null;

        String revocationReason = rs.getString("revocation_reason");
        long lockVersion = rs.getLong("lock_version");
        Instant createdAt = rs.getObject("created_at", OffsetDateTime.class).toInstant();
        Instant updatedAt = rs.getObject("updated_at", OffsetDateTime.class).toInstant();

        return EmployeeCertification.reconstruct(
                id,
                orgId,
                empId,
                certId,
                validFrom,
                validUntil,
                status,
                revokedAt,
                revokedByUserId,
                revocationReason,
                lockVersion,
                createdAt,
                updatedAt
        );
    };

    public JdbcEmployeeCertificationRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    @Override
    public Optional<EmployeeCertification> findById(UUID organizationId, UUID id) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(id, "id no puede ser nulo");

        String sql = """
                SELECT id, organization_id, employee_id, certification_id, valid_from, valid_until,
                       status, revoked_at, revoked_by_user_id, revocation_reason, lock_version, created_at, updated_at
                FROM employee_certifications
                WHERE organization_id = ? AND id = ?
                """;
        try {
            List<EmployeeCertification> results = jdbcTemplate.query(sql, EMPLOYEE_CERTIFICATION_ROW_MAPPER, organizationId, id);
            return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
        } catch (DataAccessException e) {
            throw new CertificationDataAccessException(e);
        }
    }

    @Override
    public List<EmployeeCertification> findByEmployeeId(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        String sql = """
                SELECT id, organization_id, employee_id, certification_id, valid_from, valid_until,
                       status, revoked_at, revoked_by_user_id, revocation_reason, lock_version, created_at, updated_at
                FROM employee_certifications
                WHERE organization_id = ? AND employee_id = ?
                ORDER BY valid_from DESC, created_at DESC
                """;
        try {
            return jdbcTemplate.query(sql, EMPLOYEE_CERTIFICATION_ROW_MAPPER, organizationId, employeeId);
        } catch (DataAccessException e) {
            throw new CertificationDataAccessException(e);
        }
    }

    @Override
    public List<EmployeeCertification> findActiveByEmployeeId(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        String sql = """
                SELECT id, organization_id, employee_id, certification_id, valid_from, valid_until,
                       status, revoked_at, revoked_by_user_id, revocation_reason, lock_version, created_at, updated_at
                FROM employee_certifications
                WHERE organization_id = ? AND employee_id = ? AND status = 'ACTIVE'
                ORDER BY valid_from ASC
                """;
        try {
            return jdbcTemplate.query(sql, EMPLOYEE_CERTIFICATION_ROW_MAPPER, organizationId, employeeId);
        } catch (DataAccessException e) {
            throw new CertificationDataAccessException(e);
        }
    }

    @Override
    public List<EmployeeCertification> findActiveByEmployeeAndCertification(UUID organizationId, UUID employeeId, UUID certificationId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(certificationId, "certificationId no puede ser nulo");

        String sql = """
                SELECT id, organization_id, employee_id, certification_id, valid_from, valid_until,
                       status, revoked_at, revoked_by_user_id, revocation_reason, lock_version, created_at, updated_at
                FROM employee_certifications
                WHERE organization_id = ? AND employee_id = ? AND certification_id = ? AND status = 'ACTIVE'
                ORDER BY valid_from ASC
                """;
        try {
            return jdbcTemplate.query(sql, EMPLOYEE_CERTIFICATION_ROW_MAPPER, organizationId, employeeId, certificationId);
        } catch (DataAccessException e) {
            throw new CertificationDataAccessException(e);
        }
    }

    @Override
    public Map<UUID, List<EmployeeCertification>> findActiveByEmployeeIds(UUID organizationId, Set<UUID> employeeIds) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        if (employeeIds == null || employeeIds.isEmpty()) {
            return Map.of();
        }

        String inSql = String.join(",", Collections.nCopies(employeeIds.size(), "?"));
        String sql = """
                SELECT id, organization_id, employee_id, certification_id, valid_from, valid_until,
                       status, revoked_at, revoked_by_user_id, revocation_reason, lock_version, created_at, updated_at
                FROM employee_certifications
                WHERE organization_id = ?
                  AND status = 'ACTIVE'
                  AND employee_id IN (%s)
                ORDER BY valid_from ASC
                """.formatted(inSql);

        Object[] params = new Object[1 + employeeIds.size()];
        params[0] = organizationId;
        int idx = 1;
        for (UUID id : employeeIds) {
            params[idx++] = id;
        }

        try {
            Map<UUID, List<EmployeeCertification>> result = new HashMap<>();
            jdbcTemplate.query(sql, rs -> {
                EmployeeCertification ec = EMPLOYEE_CERTIFICATION_ROW_MAPPER.mapRow(rs, 0);
                if (ec != null) {
                    result.computeIfAbsent(ec.employeeId(), k -> new ArrayList<>()).add(ec);
                }
            }, params);
            return result;
        } catch (DataAccessException e) {
            throw new CertificationDataAccessException(e);
        }
    }

    @Override
    public void insert(EmployeeCertification ec) {
        Objects.requireNonNull(ec, "employeeCertification no puede ser nulo");

        String sql = """
                INSERT INTO employee_certifications (
                    id, organization_id, employee_id, certification_id, valid_from, valid_until,
                    status, revoked_at, revoked_by_user_id, revocation_reason, lock_version, created_at, updated_at
                ) VALUES (
                    ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?
                )
                """;
        try {
            jdbcTemplate.update(
                    sql,
                    ec.id(),
                    ec.organizationId(),
                    ec.employeeId(),
                    ec.certificationId(),
                    Date.valueOf(ec.validFrom()),
                    ec.validUntil() != null ? Date.valueOf(ec.validUntil()) : null,
                    ec.status().name(),
                    ec.revokedAt() != null ? OffsetDateTime.ofInstant(ec.revokedAt(), ZoneOffset.UTC) : null,
                    ec.revokedByUserId(),
                    ec.revocationReason(),
                    ec.lockVersion(),
                    OffsetDateTime.ofInstant(ec.createdAt(), ZoneOffset.UTC),
                    OffsetDateTime.ofInstant(ec.updatedAt(), ZoneOffset.UTC)
            );
        } catch (DataAccessException e) {
            throw new CertificationDataAccessException(e);
        }
    }

    @Override
    public Optional<EmployeeCertification> update(EmployeeCertification ec, long expectedLockVersion) {
        Objects.requireNonNull(ec, "employeeCertification no puede ser nulo");

        String sql = """
                SET NOCOUNT ON;
                UPDATE employee_certifications
                SET valid_from = ?,
                    valid_until = ?,
                    status = ?,
                    revoked_at = ?,
                    revoked_by_user_id = ?,
                    revocation_reason = ?,
                    lock_version = ?,
                    updated_at = SYSUTCDATETIME()
                OUTPUT inserted.id,
                       inserted.organization_id,
                       inserted.employee_id,
                       inserted.certification_id,
                       inserted.valid_from,
                       inserted.valid_until,
                       inserted.status,
                       inserted.revoked_at,
                       inserted.revoked_by_user_id,
                       inserted.revocation_reason,
                       inserted.lock_version,
                       inserted.created_at,
                       inserted.updated_at
                WHERE organization_id = ?
                  AND id = ?
                  AND lock_version = ?;
                """;
        try {
            List<EmployeeCertification> results = jdbcTemplate.query(
                    sql,
                    EMPLOYEE_CERTIFICATION_ROW_MAPPER,
                    Date.valueOf(ec.validFrom()),
                    ec.validUntil() != null ? Date.valueOf(ec.validUntil()) : null,
                    ec.status().name(),
                    ec.revokedAt() != null ? OffsetDateTime.ofInstant(ec.revokedAt(), ZoneOffset.UTC) : null,
                    ec.revokedByUserId(),
                    ec.revocationReason(),
                    ec.lockVersion(),
                    ec.organizationId(),
                    ec.id(),
                    expectedLockVersion
            );
            return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
        } catch (DataAccessException e) {
            throw new CertificationDataAccessException(e);
        }
    }

    @Override
    public Optional<EmployeeCertificationView> findViewByIdEnriched(UUID organizationId, UUID employeeId, UUID id) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(id, "id no puede ser nulo");

        String sql = """
                SELECT ec.id, ec.organization_id, ec.employee_id, ec.certification_id,
                       c.code AS cert_code, c.name AS cert_name,
                       ec.valid_from, ec.valid_until, ec.status,
                       ec.revoked_at, ec.revoked_by_user_id, ec.revocation_reason,
                       ec.lock_version, ec.created_at, ec.updated_at
                FROM employee_certifications ec
                INNER JOIN certifications c
                   ON ec.organization_id = c.organization_id
                  AND ec.certification_id = c.id
                WHERE ec.organization_id = ? AND ec.employee_id = ? AND ec.id = ?
                """;
        try {
            List<EmployeeCertificationView> results = jdbcTemplate.query(
                    sql, EMPLOYEE_CERTIFICATION_VIEW_ROW_MAPPER, organizationId, employeeId, id
            );
            return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
        } catch (DataAccessException e) {
            throw new CertificationDataAccessException(e);
        }
    }

    @Override
    public List<EmployeeCertificationView> findViewsByEmployeeId(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        String sql = """
                SELECT ec.id, ec.organization_id, ec.employee_id, ec.certification_id,
                       c.code AS cert_code, c.name AS cert_name,
                       ec.valid_from, ec.valid_until, ec.status,
                       ec.revoked_at, ec.revoked_by_user_id, ec.revocation_reason,
                       ec.lock_version, ec.created_at, ec.updated_at
                FROM employee_certifications ec
                INNER JOIN certifications c
                   ON ec.organization_id = c.organization_id
                  AND ec.certification_id = c.id
                WHERE ec.organization_id = ? AND ec.employee_id = ?
                ORDER BY ec.valid_from DESC, ec.created_at DESC
                """;
        try {
            return jdbcTemplate.query(sql, EMPLOYEE_CERTIFICATION_VIEW_ROW_MAPPER, organizationId, employeeId);
        } catch (DataAccessException e) {
            throw new CertificationDataAccessException(e);
        }
    }
}
