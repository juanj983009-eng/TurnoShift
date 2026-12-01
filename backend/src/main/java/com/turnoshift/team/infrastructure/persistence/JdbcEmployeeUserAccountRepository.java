package com.turnoshift.team.infrastructure.persistence;

import com.turnoshift.team.domain.EmployeeUserAccount;
import com.turnoshift.team.domain.EmployeeUserAccountRepository;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcEmployeeUserAccountRepository implements EmployeeUserAccountRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcEmployeeUserAccountRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    private static final String SELECT_EMPLOYEE_TARGET_SQL = """
            SELECT id, organization_id, code, display_name, is_active, lock_version
            FROM employees WITH (UPDLOCK, HOLDLOCK)
            WHERE organization_id = ? AND id = ?
            """;

    private static final String SELECT_BY_EMPLOYEE_ID_SQL = """
            SELECT id, organization_id, employee_id, email, normalized_email, role_code,
                   is_active, (CASE WHEN password_hash IS NOT NULL THEN 1 ELSE 0 END) AS has_password_set,
                   lock_version, created_at, updated_at
            FROM app_users WITH (UPDLOCK, HOLDLOCK)
            WHERE organization_id = ? AND employee_id = ?
            """;

    private static final String EXISTS_BY_NORMALIZED_EMAIL_SQL = """
            SELECT COUNT(*)
            FROM app_users WITH (UPDLOCK, HOLDLOCK)
            WHERE organization_id = ? AND normalized_email = ?
            """;

    private static final String INSERT_ACCOUNT_SQL = """
            INSERT INTO app_users (
                organization_id, id, email, normalized_email, display_name,
                password_hash, role_code, is_active, employee_id, must_change_password,
                auth_version, lock_version, created_at, updated_at
            ) VALUES (
                ?, ?, ?, ?, ?,
                NULL, ?, 1, ?, 0,
                0, 0, ?, ?
            )
            """;

    @Override
    public Optional<EmployeeTarget> findEmployeeTarget(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        List<EmployeeTarget> list = jdbcTemplate.query(
                SELECT_EMPLOYEE_TARGET_SQL,
                (rs, rowNum) -> new EmployeeTarget(
                        rs.getObject("id", UUID.class),
                        rs.getObject("organization_id", UUID.class),
                        rs.getString("code"),
                        rs.getString("display_name"),
                        rs.getBoolean("is_active"),
                        rs.getLong("lock_version")
                ),
                organizationId,
                employeeId
        );

        return list.isEmpty() ? Optional.empty() : Optional.of(list.getFirst());
    }

    @Override
    public Optional<EmployeeUserAccount> findByEmployeeId(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        List<EmployeeUserAccount> list = jdbcTemplate.query(
                SELECT_BY_EMPLOYEE_ID_SQL,
                new EmployeeUserAccountRowMapper(),
                organizationId,
                employeeId
        );

        return list.isEmpty() ? Optional.empty() : Optional.of(list.getFirst());
    }

    @Override
    public boolean existsByNormalizedEmail(UUID organizationId, String normalizedEmail) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(normalizedEmail, "normalizedEmail no puede ser nulo");

        Integer count = jdbcTemplate.queryForObject(
                EXISTS_BY_NORMALIZED_EMAIL_SQL,
                Integer.class,
                organizationId,
                normalizedEmail
        );
        return count != null && count > 0;
    }

    @Override
    public EmployeeUserAccount createAccount(
            UUID organizationId,
            UUID employeeId,
            String email,
            String normalizedEmail,
            String displayName,
            String roleCode,
            Instant now
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(email, "email no puede ser nulo");
        Objects.requireNonNull(normalizedEmail, "normalizedEmail no puede ser nulo");
        Objects.requireNonNull(displayName, "displayName no puede ser nulo");
        Objects.requireNonNull(roleCode, "roleCode no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        UUID newUserId = UUID.randomUUID();
        OffsetDateTime offsetNow = now.atOffset(java.time.ZoneOffset.UTC);

        jdbcTemplate.update(
                INSERT_ACCOUNT_SQL,
                organizationId,
                newUserId,
                email,
                normalizedEmail,
                displayName,
                roleCode,
                employeeId,
                offsetNow,
                offsetNow
        );

        return new EmployeeUserAccount(
                newUserId,
                organizationId,
                employeeId,
                email,
                normalizedEmail,
                roleCode,
                true,
                false,
                0L,
                now,
                now
        );
    }

    private static class EmployeeUserAccountRowMapper implements RowMapper<EmployeeUserAccount> {
        @Override
        public EmployeeUserAccount mapRow(ResultSet rs, int rowNum) throws SQLException {
            OffsetDateTime createdAtOffset = rs.getObject("created_at", OffsetDateTime.class);
            OffsetDateTime updatedAtOffset = rs.getObject("updated_at", OffsetDateTime.class);

            Instant createdAt = createdAtOffset != null ? createdAtOffset.toInstant() : Instant.EPOCH;
            Instant updatedAt = updatedAtOffset != null ? updatedAtOffset.toInstant() : Instant.EPOCH;

            return new EmployeeUserAccount(
                    rs.getObject("id", UUID.class),
                    rs.getObject("organization_id", UUID.class),
                    rs.getObject("employee_id", UUID.class),
                    rs.getString("email"),
                    rs.getString("normalized_email"),
                    rs.getString("role_code"),
                    rs.getBoolean("is_active"),
                    rs.getInt("has_password_set") == 1,
                    rs.getLong("lock_version"),
                    createdAt,
                    updatedAt
            );
        }
    }
}
