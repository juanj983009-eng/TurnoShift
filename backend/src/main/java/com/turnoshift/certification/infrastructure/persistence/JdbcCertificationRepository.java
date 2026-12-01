package com.turnoshift.certification.infrastructure.persistence;

import com.turnoshift.certification.domain.Certification;
import com.turnoshift.certification.domain.CertificationCodeAlreadyExistsException;
import com.turnoshift.certification.domain.CertificationRepository;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Adaptador JDBC para la persistencia del catálogo de certificaciones en SQL Server.
 */
@Repository
public class JdbcCertificationRepository implements CertificationRepository {

    private final JdbcTemplate jdbcTemplate;

    private static final RowMapper<Certification> CERTIFICATION_ROW_MAPPER = (rs, rowNum) -> {
        UUID id = UUID.fromString(rs.getString("id"));
        UUID orgId = UUID.fromString(rs.getString("organization_id"));
        String code = rs.getString("code");
        String name = rs.getString("name");
        String description = rs.getString("description");
        boolean isActive = rs.getBoolean("is_active");
        long lockVersion = rs.getLong("lock_version");
        Instant createdAt = rs.getObject("created_at", OffsetDateTime.class).toInstant();
        Instant updatedAt = rs.getObject("updated_at", OffsetDateTime.class).toInstant();

        return Certification.reconstruct(
                id,
                orgId,
                code,
                name,
                description,
                isActive,
                lockVersion,
                createdAt,
                updatedAt
        );
    };

    public JdbcCertificationRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    @Override
    public Optional<Certification> findById(UUID organizationId, UUID certificationId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(certificationId, "certificationId no puede ser nulo");

        String sql = """
                SELECT id, organization_id, code, name, description, is_active, lock_version, created_at, updated_at
                FROM certifications
                WHERE organization_id = ? AND id = ?
                """;
        try {
            List<Certification> results = jdbcTemplate.query(sql, CERTIFICATION_ROW_MAPPER, organizationId, certificationId);
            return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
        } catch (DataAccessException e) {
            throw new CertificationDataAccessException(e);
        }
    }

    @Override
    public Optional<Certification> findByCode(UUID organizationId, String code) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(code, "code no puede ser nulo");

        String sql = """
                SELECT id, organization_id, code, name, description, is_active, lock_version, created_at, updated_at
                FROM certifications
                WHERE organization_id = ? AND code = ?
                """;
        try {
            List<Certification> results = jdbcTemplate.query(sql, CERTIFICATION_ROW_MAPPER, organizationId, code);
            return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
        } catch (DataAccessException e) {
            throw new CertificationDataAccessException(e);
        }
    }

    @Override
    public List<Certification> findAll(UUID organizationId, Boolean activeFilter) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");

        try {
            if (activeFilter == null) {
                String sql = """
                        SELECT id, organization_id, code, name, description, is_active, lock_version, created_at, updated_at
                        FROM certifications
                        WHERE organization_id = ?
                        ORDER BY code ASC
                        """;
                return jdbcTemplate.query(sql, CERTIFICATION_ROW_MAPPER, organizationId);
            } else {
                String sql = """
                        SELECT id, organization_id, code, name, description, is_active, lock_version, created_at, updated_at
                        FROM certifications
                        WHERE organization_id = ? AND is_active = ?
                        ORDER BY code ASC
                        """;
                return jdbcTemplate.query(sql, CERTIFICATION_ROW_MAPPER, organizationId, activeFilter);
            }
        } catch (DataAccessException e) {
            throw new CertificationDataAccessException(e);
        }
    }

    @Override
    public List<Certification> findByIds(UUID organizationId, Set<UUID> certificationIds) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        if (certificationIds == null || certificationIds.isEmpty()) {
            return List.of();
        }

        String inSql = String.join(",", Collections.nCopies(certificationIds.size(), "?"));
        String sql = """
                SELECT id, organization_id, code, name, description, is_active, lock_version, created_at, updated_at
                FROM certifications
                WHERE organization_id = ?
                  AND id IN (%s)
                ORDER BY code ASC
                """.formatted(inSql);

        Object[] params = new Object[1 + certificationIds.size()];
        params[0] = organizationId;
        int idx = 1;
        for (UUID id : certificationIds) {
            params[idx++] = id;
        }

        try {
            return jdbcTemplate.query(sql, CERTIFICATION_ROW_MAPPER, params);
        } catch (DataAccessException e) {
            throw new CertificationDataAccessException(e);
        }
    }

    @Override
    public void insert(Certification certification) {
        Objects.requireNonNull(certification, "certification no puede ser nulo");

        String sql = """
                INSERT INTO certifications (
                    id, organization_id, code, name, description, is_active, lock_version, created_at, updated_at
                ) VALUES (
                    ?, ?, ?, ?, ?, ?, ?, ?, ?
                )
                """;
        try {
            jdbcTemplate.update(
                    sql,
                    certification.id(),
                    certification.organizationId(),
                    certification.code(),
                    certification.name(),
                    certification.description(),
                    certification.isActive(),
                    certification.lockVersion(),
                    OffsetDateTime.ofInstant(certification.createdAt(), ZoneOffset.UTC),
                    OffsetDateTime.ofInstant(certification.updatedAt(), ZoneOffset.UTC)
            );
        } catch (DataAccessException e) {
            if (isUniqueCodeViolation(e)) {
                throw new CertificationCodeAlreadyExistsException(certification.code());
            }
            throw new CertificationDataAccessException(e);
        }
    }

    @Override
    public Optional<Certification> update(Certification certification, long expectedLockVersion) {
        Objects.requireNonNull(certification, "certification no puede ser nulo");

        String sql = """
                SET NOCOUNT ON;
                UPDATE certifications
                SET name = ?,
                    description = ?,
                    is_active = ?,
                    lock_version = ?,
                    updated_at = SYSUTCDATETIME()
                OUTPUT inserted.id,
                       inserted.organization_id,
                       inserted.code,
                       inserted.name,
                       inserted.description,
                       inserted.is_active,
                       inserted.lock_version,
                       inserted.created_at,
                       inserted.updated_at
                WHERE organization_id = ?
                  AND id = ?
                  AND lock_version = ?;
                """;
        try {
            List<Certification> results = jdbcTemplate.query(
                    sql,
                    CERTIFICATION_ROW_MAPPER,
                    certification.name(),
                    certification.description(),
                    certification.isActive(),
                    certification.lockVersion(),
                    certification.organizationId(),
                    certification.id(),
                    expectedLockVersion
            );
            return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
        } catch (DataAccessException e) {
            throw new CertificationDataAccessException(e);
        }
    }

    private boolean isUniqueCodeViolation(DataAccessException e) {
        Throwable current = e;
        while (current != null) {
            String msg = current.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase(Locale.ROOT);
                if (lower.contains("uq_certifications_org_code") || lower.contains("uix_certifications_org_code")) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }
}
