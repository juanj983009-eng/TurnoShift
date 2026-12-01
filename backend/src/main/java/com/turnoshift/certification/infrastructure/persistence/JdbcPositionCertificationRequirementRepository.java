package com.turnoshift.certification.infrastructure.persistence;

import com.turnoshift.certification.domain.PositionCertificationRequirement;
import com.turnoshift.certification.domain.PositionCertificationRequirementRepository;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Adaptador JDBC para la persistencia de los requisitos de certificación por puesto.
 */
@Repository
public class JdbcPositionCertificationRequirementRepository implements PositionCertificationRequirementRepository {

    private final JdbcTemplate jdbcTemplate;

    private static final RowMapper<PositionCertificationRequirement> REQUIREMENT_ROW_MAPPER = (rs, rowNum) -> {
        UUID orgId = UUID.fromString(rs.getString("organization_id"));
        UUID posId = UUID.fromString(rs.getString("position_id"));
        UUID certId = UUID.fromString(rs.getString("certification_id"));
        Instant createdAt = rs.getObject("created_at", OffsetDateTime.class).toInstant();
        UUID createdBy = UUID.fromString(rs.getString("created_by_user_id"));

        return PositionCertificationRequirement.create(orgId, posId, certId, createdBy, createdAt);
    };

    public JdbcPositionCertificationRequirementRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    @Override
    public List<PositionCertificationRequirement> findByPositionId(UUID organizationId, UUID positionId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(positionId, "positionId no puede ser nulo");

        String sql = """
                SELECT organization_id, position_id, certification_id, created_at, created_by_user_id
                FROM position_certification_requirements
                WHERE organization_id = ? AND position_id = ?
                ORDER BY created_at ASC
                """;
        try {
            return jdbcTemplate.query(sql, REQUIREMENT_ROW_MAPPER, organizationId, positionId);
        } catch (DataAccessException e) {
            throw new CertificationDataAccessException(e);
        }
    }

    @Override
    public Map<UUID, Set<UUID>> findRequirementsByPositionIds(UUID organizationId, Set<UUID> positionIds) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        if (positionIds == null || positionIds.isEmpty()) {
            return Map.of();
        }

        String inSql = String.join(",", Collections.nCopies(positionIds.size(), "?"));
        String sql = """
                SELECT position_id, certification_id
                FROM position_certification_requirements
                WHERE organization_id = ?
                  AND position_id IN (%s)
                """.formatted(inSql);

        Object[] params = new Object[1 + positionIds.size()];
        params[0] = organizationId;
        int idx = 1;
        for (UUID id : positionIds) {
            params[idx++] = id;
        }

        try {
            Map<UUID, Set<UUID>> result = new HashMap<>();
            jdbcTemplate.query(sql, rs -> {
                UUID posId = UUID.fromString(rs.getString("position_id"));
                UUID certId = UUID.fromString(rs.getString("certification_id"));
                result.computeIfAbsent(posId, k -> new HashSet<>()).add(certId);
            }, params);
            return result;
        } catch (DataAccessException e) {
            throw new CertificationDataAccessException(e);
        }
    }

    @Override
    public List<UUID> findPositionIdsByCertificationId(UUID organizationId, UUID certificationId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(certificationId, "certificationId no puede ser nulo");

        String sql = """
                SELECT position_id
                FROM position_certification_requirements
                WHERE organization_id = ? AND certification_id = ?
                ORDER BY position_id ASC
                """;
        try {
            return jdbcTemplate.query(sql, (rs, rowNum) -> UUID.fromString(rs.getString("position_id")), organizationId, certificationId);
        } catch (DataAccessException e) {
            throw new CertificationDataAccessException(e);
        }
    }

    @Override
    public void addRequirement(PositionCertificationRequirement requirement) {
        Objects.requireNonNull(requirement, "requirement no puede ser nulo");

        String sql = """
                INSERT INTO position_certification_requirements (
                    organization_id, position_id, certification_id, created_at, created_by_user_id
                ) VALUES (
                    ?, ?, ?, ?, ?
                )
                """;
        try {
            jdbcTemplate.update(
                    sql,
                    requirement.organizationId(),
                    requirement.positionId(),
                    requirement.certificationId(),
                    OffsetDateTime.ofInstant(requirement.createdAt(), ZoneOffset.UTC),
                    requirement.createdByUserId()
            );
        } catch (DataAccessException e) {
            throw new CertificationDataAccessException(e);
        }
    }

    @Override
    public void removeRequirement(UUID organizationId, UUID positionId, UUID certificationId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(positionId, "positionId no puede ser nulo");
        Objects.requireNonNull(certificationId, "certificationId no puede ser nulo");

        String sql = """
                DELETE FROM position_certification_requirements
                WHERE organization_id = ? AND position_id = ? AND certification_id = ?
                """;
        try {
            jdbcTemplate.update(sql, organizationId, positionId, certificationId);
        } catch (DataAccessException e) {
            throw new CertificationDataAccessException(e);
        }
    }

    @Override
    public void replaceRequirements(UUID organizationId, UUID positionId, Set<UUID> certificationIds, UUID userId, Instant now) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(positionId, "positionId no puede ser nulo");
        Objects.requireNonNull(userId, "userId no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        try {
            jdbcTemplate.update(
                    "DELETE FROM position_certification_requirements WHERE organization_id = ? AND position_id = ?",
                    organizationId,
                    positionId
            );

            if (certificationIds != null && !certificationIds.isEmpty()) {
                String insertSql = """
                        INSERT INTO position_certification_requirements (
                            organization_id, position_id, certification_id, created_at, created_by_user_id
                        ) VALUES (
                            ?, ?, ?, ?, ?
                        )
                        """;
                for (UUID certId : certificationIds) {
                    jdbcTemplate.update(
                            insertSql,
                            organizationId,
                            positionId,
                            certId,
                            OffsetDateTime.ofInstant(now, ZoneOffset.UTC),
                            userId
                    );
                }
            }
        } catch (DataAccessException e) {
            throw new CertificationDataAccessException(e);
        }
    }
}
