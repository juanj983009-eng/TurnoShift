package com.turnoshift.schedule.infrastructure.persistence.breaktype;

import com.turnoshift.schedule.domain.breaktype.OrganizationBreakType;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakTypeCodeAlreadyExistsException;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakTypeNotFoundException;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakTypeOptimisticLockException;
import com.turnoshift.schedule.domain.breaktype.OrganizationBreakTypeRepository;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcOrganizationBreakTypeRepository implements OrganizationBreakTypeRepository {

    private final JdbcTemplate jdbcTemplate;

    private static final RowMapper<OrganizationBreakType> ROW_MAPPER = (rs, rowNum) -> new OrganizationBreakType(
            UUID.fromString(rs.getString("id")),
            UUID.fromString(rs.getString("organization_id")),
            rs.getString("code"),
            rs.getString("name"),
            rs.getBoolean("is_computable"),
            rs.getBoolean("reduces_coverage_default"),
            rs.getBoolean("is_active"),
            rs.getLong("lock_version"),
            toInstant(rs, "created_at"),
            toInstant(rs, "updated_at")
    );

    public JdbcOrganizationBreakTypeRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    @Override
    public List<OrganizationBreakType> findAll(UUID organizationId, Boolean activeOnly) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");

        StringBuilder sql = new StringBuilder("""
                SELECT id, organization_id, code, name, is_computable, reduces_coverage_default,
                       is_active, lock_version, created_at, updated_at
                FROM organization_break_types
                WHERE organization_id = ?
                """);

        List<Object> params = new ArrayList<>();
        params.add(organizationId);

        if (activeOnly != null) {
            sql.append(" AND is_active = ?");
            params.add(activeOnly ? 1 : 0);
        }

        sql.append(" ORDER BY name");

        return jdbcTemplate.query(sql.toString(), ROW_MAPPER, params.toArray());
    }

    @Override
    public Optional<OrganizationBreakType> findById(UUID organizationId, UUID id) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(id, "id no puede ser nulo");

        String sql = """
                SELECT id, organization_id, code, name, is_computable, reduces_coverage_default,
                       is_active, lock_version, created_at, updated_at
                FROM organization_break_types
                WHERE organization_id = ? AND id = ?;
                """;

        List<OrganizationBreakType> results = jdbcTemplate.query(sql, ROW_MAPPER, organizationId, id);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public Optional<OrganizationBreakType> findByCode(UUID organizationId, String code) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(code, "code no puede ser nulo");

        String sql = """
                SELECT id, organization_id, code, name, is_computable, reduces_coverage_default,
                       is_active, lock_version, created_at, updated_at
                FROM organization_break_types
                WHERE organization_id = ? AND code = ?;
                """;

        List<OrganizationBreakType> results = jdbcTemplate.query(sql, ROW_MAPPER, organizationId, code.trim().toUpperCase());
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    @Transactional
    public OrganizationBreakType create(OrganizationBreakType breakType) {
        Objects.requireNonNull(breakType, "breakType no puede ser nulo");

        String sql = """
                SET NOCOUNT ON;
                INSERT INTO organization_break_types (
                    id, organization_id, code, name, is_computable, reduces_coverage_default,
                    is_active, lock_version, created_at, updated_at
                )
                OUTPUT inserted.id, inserted.organization_id, inserted.code, inserted.name,
                       inserted.is_computable, inserted.reduces_coverage_default,
                       inserted.is_active, inserted.lock_version, inserted.created_at, inserted.updated_at
                VALUES (?, ?, ?, ?, ?, ?, ?, 0, SYSUTCDATETIME(), SYSUTCDATETIME());
                """;

        try {
            List<OrganizationBreakType> list = jdbcTemplate.query(
                    sql,
                    ROW_MAPPER,
                    breakType.id(),
                    breakType.organizationId(),
                    breakType.code(),
                    breakType.name(),
                    breakType.isComputable() ? 1 : 0,
                    breakType.reducesCoverageDefault() ? 1 : 0,
                    breakType.isActive() ? 1 : 0
            );
            if (list.isEmpty()) {
                throw new IllegalStateException("No se pudo obtener el tipo de pausa creado");
            }
            return list.get(0);
        } catch (DuplicateKeyException e) {
            throw new OrganizationBreakTypeCodeAlreadyExistsException(
                    "Ya existe un tipo de pausa con el código '" + breakType.code() + "' en la organización."
            );
        }
    }

    @Override
    @Transactional
    public OrganizationBreakType update(OrganizationBreakType breakType, long expectedLockVersion) {
        Objects.requireNonNull(breakType, "breakType no puede ser nulo");

        String updateSql = """
                UPDATE organization_break_types
                SET name = ?,
                    is_computable = ?,
                    reduces_coverage_default = ?,
                    lock_version = lock_version + 1,
                    updated_at = SYSUTCDATETIME()
                WHERE organization_id = ? AND id = ? AND lock_version = ?;
                """;

        int rows = jdbcTemplate.update(
                updateSql,
                breakType.name(),
                breakType.isComputable() ? 1 : 0,
                breakType.reducesCoverageDefault() ? 1 : 0,
                breakType.organizationId(),
                breakType.id(),
                expectedLockVersion
        );

        if (rows == 0) {
            checkUpdateFailure(breakType.organizationId(), breakType.id(), expectedLockVersion);
        }

        return findById(breakType.organizationId(), breakType.id())
                .orElseThrow(() -> new OrganizationBreakTypeNotFoundException("Tipo de pausa no encontrado"));
    }

    @Override
    @Transactional
    public OrganizationBreakType changeStatus(UUID organizationId, UUID id, boolean isActive, long expectedLockVersion) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(id, "id no puede ser nulo");

        String updateSql = """
                UPDATE organization_break_types
                SET is_active = ?,
                    lock_version = lock_version + 1,
                    updated_at = SYSUTCDATETIME()
                WHERE organization_id = ? AND id = ? AND lock_version = ?;
                """;

        int rows = jdbcTemplate.update(
                updateSql,
                isActive ? 1 : 0,
                organizationId,
                id,
                expectedLockVersion
        );

        if (rows == 0) {
            checkUpdateFailure(organizationId, id, expectedLockVersion);
        }

        return findById(organizationId, id)
                .orElseThrow(() -> new OrganizationBreakTypeNotFoundException("Tipo de pausa no encontrado"));
    }

    private void checkUpdateFailure(UUID organizationId, UUID id, long expectedLockVersion) {
        String checkSql = "SELECT lock_version FROM organization_break_types WHERE organization_id = ? AND id = ?;";
        List<Long> versions = jdbcTemplate.query(checkSql, (rs, rn) -> rs.getLong("lock_version"), organizationId, id);
        if (versions.isEmpty()) {
            throw new OrganizationBreakTypeNotFoundException("Tipo de pausa no encontrado: " + id);
        } else {
            throw new OrganizationBreakTypeOptimisticLockException(
                    String.format("Conflicto de concurrencia: versión esperada %d, actual %d", expectedLockVersion, versions.get(0))
            );
        }
    }

    private static Instant toInstant(ResultSet rs, String columnLabel) throws SQLException {
        Object obj = rs.getObject(columnLabel);
        if (obj == null) {
            return null;
        }
        if (obj instanceof OffsetDateTime odt) {
            return odt.toInstant();
        }
        if (obj instanceof java.sql.Timestamp ts) {
            return ts.toInstant();
        }
        try {
            OffsetDateTime odt = rs.getObject(columnLabel, OffsetDateTime.class);
            if (odt != null) {
                return odt.toInstant();
            }
        } catch (Exception ignored) {
        }
        java.sql.Timestamp ts = rs.getTimestamp(columnLabel);
        return ts != null ? ts.toInstant() : null;
    }
}
