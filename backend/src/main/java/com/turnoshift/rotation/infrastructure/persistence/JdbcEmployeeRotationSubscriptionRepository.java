package com.turnoshift.rotation.infrastructure.persistence;

import com.turnoshift.rotation.domain.EmployeeRotationSubscription;
import com.turnoshift.rotation.domain.EmployeeRotationSubscriptionRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcEmployeeRotationSubscriptionRepository implements EmployeeRotationSubscriptionRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcEmployeeRotationSubscriptionRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    private static final RowMapper<EmployeeRotationSubscription> SUBSCRIPTION_ROW_MAPPER = (rs, rowNum) -> {
        Date anchorDateSql = rs.getDate("anchor_date");
        Date validFromSql = rs.getDate("valid_from");
        Date validUntilSql = rs.getDate("valid_until");

        return new EmployeeRotationSubscription(
                toUuid(rs.getString("id")),
                toUuid(rs.getString("organization_id")),
                toUuid(rs.getString("site_id")),
                toUuid(rs.getString("employee_id")),
                toUuid(rs.getString("pattern_id")),
                anchorDateSql != null ? anchorDateSql.toLocalDate() : null,
                rs.getInt("phase_offset_days"),
                validFromSql != null ? validFromSql.toLocalDate() : null,
                validUntilSql != null ? validUntilSql.toLocalDate() : null,
                toUuid(rs.getString("custom_position_id")),
                rs.getBoolean("is_active"),
                toUuid(rs.getString("created_by_user_id")),
                toInstant(rs, "created_at"),
                toInstant(rs, "updated_at")
        );
    };

    @Override
    @Transactional
    public EmployeeRotationSubscription save(EmployeeRotationSubscription subscription) {
        Objects.requireNonNull(subscription, "subscription no puede ser nulo");

        String sql = """
                INSERT INTO employee_rotation_subscriptions (
                    id, organization_id, site_id, employee_id, pattern_id,
                    anchor_date, phase_offset_days, valid_from, valid_until,
                    custom_position_id, is_active, created_by_user_id,
                    created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, SYSUTCDATETIME(), SYSUTCDATETIME());
                """;

        jdbcTemplate.update(
                sql,
                subscription.id(),
                subscription.organizationId(),
                subscription.siteId(),
                subscription.employeeId(),
                subscription.patternId(),
                Date.valueOf(subscription.anchorDate()),
                subscription.phaseOffsetDays(),
                Date.valueOf(subscription.validFrom()),
                subscription.validUntil() != null ? Date.valueOf(subscription.validUntil()) : null,
                subscription.customPositionId(),
                subscription.isActive() ? 1 : 0,
                subscription.createdByUserId()
        );

        return findById(subscription.organizationId(), subscription.id())
                .orElse(subscription);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<EmployeeRotationSubscription> findById(UUID organizationId, UUID id) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(id, "id no puede ser nulo");

        String sql = """
                SELECT id, organization_id, site_id, employee_id, pattern_id,
                       anchor_date, phase_offset_days, valid_from, valid_until,
                       custom_position_id, is_active, created_by_user_id,
                       created_at, updated_at
                FROM employee_rotation_subscriptions
                WHERE organization_id = ? AND id = ?;
                """;

        List<EmployeeRotationSubscription> list = jdbcTemplate.query(sql, SUBSCRIPTION_ROW_MAPPER, organizationId, id);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    @Override
    @Transactional(readOnly = true)
    public List<EmployeeRotationSubscription> findBySite(UUID organizationId, UUID siteId, boolean activeOnly) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");

        String sql = """
                SELECT id, organization_id, site_id, employee_id, pattern_id,
                       anchor_date, phase_offset_days, valid_from, valid_until,
                       custom_position_id, is_active, created_by_user_id,
                       created_at, updated_at
                FROM employee_rotation_subscriptions
                WHERE organization_id = ? AND site_id = ?
                """ + (activeOnly ? " AND is_active = 1" : "") + " ORDER BY valid_from, employee_id;";

        return jdbcTemplate.query(sql, SUBSCRIPTION_ROW_MAPPER, organizationId, siteId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<EmployeeRotationSubscription> findActiveBySiteAndDateRange(
            UUID organizationId,
            UUID siteId,
            LocalDate startDate,
            LocalDate endDate
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(startDate, "startDate no puede ser nulo");
        Objects.requireNonNull(endDate, "endDate no puede ser nulo");

        String sql = """
                SELECT id, organization_id, site_id, employee_id, pattern_id,
                       anchor_date, phase_offset_days, valid_from, valid_until,
                       custom_position_id, is_active, created_by_user_id,
                       created_at, updated_at
                FROM employee_rotation_subscriptions
                WHERE organization_id = ?
                  AND site_id = ?
                  AND is_active = 1
                  AND valid_from <= ?
                  AND (valid_until IS NULL OR valid_until >= ?)
                ORDER BY valid_from, employee_id;
                """;

        return jdbcTemplate.query(
                sql,
                SUBSCRIPTION_ROW_MAPPER,
                organizationId,
                siteId,
                Date.valueOf(endDate),
                Date.valueOf(startDate)
        );
    }

    @Override
    @Transactional(readOnly = true)
    public List<EmployeeRotationSubscription> findActiveByEmployee(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        String sql = """
                SELECT id, organization_id, site_id, employee_id, pattern_id,
                       anchor_date, phase_offset_days, valid_from, valid_until,
                       custom_position_id, is_active, created_by_user_id,
                       created_at, updated_at
                FROM employee_rotation_subscriptions
                WHERE organization_id = ?
                  AND employee_id = ?
                  AND is_active = 1
                ORDER BY valid_from;
                """;

        return jdbcTemplate.query(sql, SUBSCRIPTION_ROW_MAPPER, organizationId, employeeId);
    }

    @Override
    @Transactional
    public void delete(UUID organizationId, UUID id) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(id, "id no puede ser nulo");

        String sql = "DELETE FROM employee_rotation_subscriptions WHERE organization_id = ? AND id = ?;";
        jdbcTemplate.update(sql, organizationId, id);
    }

    private static UUID toUuid(String val) {
        return val != null ? UUID.fromString(val) : null;
    }

    private static Instant toInstant(ResultSet rs, String columnLabel) throws SQLException {
        Object obj = rs.getObject(columnLabel);
        if (obj == null) return null;
        if (obj instanceof OffsetDateTime odt) return odt.toInstant();
        if (obj instanceof java.sql.Timestamp ts) return ts.toInstant();
        try {
            OffsetDateTime odt = rs.getObject(columnLabel, OffsetDateTime.class);
            if (odt != null) return odt.toInstant();
        } catch (Exception ignored) {}
        java.sql.Timestamp ts = rs.getTimestamp(columnLabel);
        return ts != null ? ts.toInstant() : null;
    }
}
