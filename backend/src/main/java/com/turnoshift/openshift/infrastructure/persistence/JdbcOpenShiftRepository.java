package com.turnoshift.openshift.infrastructure.persistence;

import com.turnoshift.openshift.application.OpenShiftView;
import com.turnoshift.openshift.domain.OpenShift;
import com.turnoshift.openshift.domain.OpenShiftStatus;
import com.turnoshift.openshift.domain.ports.OpenShiftRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcOpenShiftRepository implements OpenShiftRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcOpenShiftRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    private static UUID toUuid(String val) {
        return val == null ? null : UUID.fromString(val);
    }

    private static Instant toInstant(ResultSet rs, String col) throws SQLException {
        OffsetDateTime odt = rs.getObject(col, OffsetDateTime.class);
        return odt == null ? null : odt.toInstant();
    }

    private static final RowMapper<OpenShift> OPEN_SHIFT_ROW_MAPPER = (rs, rn) -> new OpenShift(
            toUuid(rs.getString("id")),
            toUuid(rs.getString("organization_id")),
            toUuid(rs.getString("schedule_id")),
            toUuid(rs.getString("site_id")),
            toUuid(rs.getString("position_id")),
            toInstant(rs, "starts_at"),
            toInstant(rs, "ends_at"),
            OpenShiftStatus.valueOf(rs.getString("status")),
            rs.getString("note"),
            toUuid(rs.getString("created_by_user_id")),
            rs.getLong("lock_version"),
            toInstant(rs, "created_at"),
            toInstant(rs, "updated_at")
    );

    private static final RowMapper<OpenShiftView> OPEN_SHIFT_VIEW_ROW_MAPPER = (rs, rn) -> new OpenShiftView(
            toUuid(rs.getString("id")),
            toUuid(rs.getString("organization_id")),
            toUuid(rs.getString("schedule_id")),
            toUuid(rs.getString("site_id")),
            rs.getString("site_name"),
            toUuid(rs.getString("position_id")),
            rs.getString("position_code"),
            rs.getString("position_name"),
            toInstant(rs, "starts_at"),
            toInstant(rs, "ends_at"),
            rs.getLong("duration_minutes"),
            OpenShiftStatus.valueOf(rs.getString("status")),
            rs.getString("note"),
            toUuid(rs.getString("created_by_user_id")),
            rs.getString("created_by_user_name"),
            rs.getLong("lock_version"),
            toInstant(rs, "created_at"),
            toInstant(rs, "updated_at")
    );

    private static final String BASE_VIEW_SELECT = """
            SELECT os.id,
                   os.organization_id,
                   os.schedule_id,
                   os.site_id,
                   s.name AS site_name,
                   os.position_id,
                   p.code AS position_code,
                   p.name AS position_name,
                   os.starts_at,
                   os.ends_at,
                   DATEDIFF(MINUTE, os.starts_at, os.ends_at) AS duration_minutes,
                   os.status,
                   os.note,
                   os.created_by_user_id,
                   u.display_name AS created_by_user_name,
                   os.lock_version,
                   os.created_at,
                   os.updated_at
            FROM open_shifts os
            INNER JOIN sites s ON s.organization_id = os.organization_id AND s.id = os.site_id
            INNER JOIN positions p ON p.organization_id = os.organization_id AND p.id = os.position_id
            LEFT JOIN app_users u ON u.organization_id = os.organization_id AND u.id = os.created_by_user_id
            """;

    @Override
    public void insert(OpenShift openShift) {
        Objects.requireNonNull(openShift, "openShift no puede ser nulo");

        String sql = """
                INSERT INTO open_shifts (
                    id, organization_id, schedule_id, site_id, position_id,
                    starts_at, ends_at, status, note, created_by_user_id,
                    lock_version, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;

        jdbcTemplate.update(
                sql,
                openShift.id(),
                openShift.organizationId(),
                openShift.scheduleId(),
                openShift.siteId(),
                openShift.positionId(),
                OffsetDateTime.ofInstant(openShift.startsAt(), ZoneOffset.UTC),
                OffsetDateTime.ofInstant(openShift.endsAt(), ZoneOffset.UTC),
                openShift.status().name(),
                openShift.note(),
                openShift.createdByUserId(),
                openShift.lockVersion(),
                OffsetDateTime.ofInstant(openShift.createdAt(), ZoneOffset.UTC),
                OffsetDateTime.ofInstant(openShift.updatedAt(), ZoneOffset.UTC)
        );
    }

    @Override
    public Optional<OpenShift> findById(UUID organizationId, UUID id) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(id, "id no puede ser nulo");

        String sql = """
                SELECT id, organization_id, schedule_id, site_id, position_id,
                       starts_at, ends_at, status, note, created_by_user_id,
                       lock_version, created_at, updated_at
                FROM open_shifts
                WHERE organization_id = ? AND id = ?
                """;

        List<OpenShift> results = jdbcTemplate.query(sql, OPEN_SHIFT_ROW_MAPPER, organizationId, id);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public Optional<OpenShiftView> findViewById(UUID organizationId, UUID id) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(id, "id no puede ser nulo");

        String sql = BASE_VIEW_SELECT + " WHERE os.organization_id = ? AND os.id = ?";
        List<OpenShiftView> results = jdbcTemplate.query(sql, OPEN_SHIFT_VIEW_ROW_MAPPER, organizationId, id);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public List<OpenShiftView> findBySchedule(UUID organizationId, UUID scheduleId, OpenShiftStatus statusFilter) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(scheduleId, "scheduleId no puede ser nulo");

        if (statusFilter != null) {
            String sql = BASE_VIEW_SELECT + """
                    WHERE os.organization_id = ? AND os.schedule_id = ? AND os.status = ?
                    ORDER BY os.starts_at ASC
                    """;
            return jdbcTemplate.query(sql, OPEN_SHIFT_VIEW_ROW_MAPPER, organizationId, scheduleId, statusFilter.name());
        }

        String sql = BASE_VIEW_SELECT + """
                WHERE os.organization_id = ? AND os.schedule_id = ?
                ORDER BY os.starts_at ASC
                """;
        return jdbcTemplate.query(sql, OPEN_SHIFT_VIEW_ROW_MAPPER, organizationId, scheduleId);
    }

    @Override
    public List<OpenShiftView> findAllByOrganization(UUID organizationId, OpenShiftStatus statusFilter) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");

        if (statusFilter != null) {
            String sql = BASE_VIEW_SELECT + """
                    WHERE os.organization_id = ? AND os.status = ?
                    ORDER BY os.starts_at ASC
                    """;
            return jdbcTemplate.query(sql, OPEN_SHIFT_VIEW_ROW_MAPPER, organizationId, statusFilter.name());
        }

        String sql = BASE_VIEW_SELECT + """
                WHERE os.organization_id = ?
                ORDER BY os.starts_at ASC
                """;
        return jdbcTemplate.query(sql, OPEN_SHIFT_VIEW_ROW_MAPPER, organizationId);
    }

    @Override
    public List<OpenShiftView> findAvailableFutureByScheduleAndPosition(UUID organizationId, UUID scheduleId, UUID positionId, Instant now) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(scheduleId, "scheduleId no puede ser nulo");
        Objects.requireNonNull(positionId, "positionId no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        String sql = BASE_VIEW_SELECT + """
                WHERE os.organization_id = ?
                  AND os.schedule_id = ?
                  AND os.status = 'DISPONIBLE'
                  AND os.starts_at > ?
                  AND os.position_id = ?
                ORDER BY os.starts_at ASC
                """;

        return jdbcTemplate.query(
                sql,
                OPEN_SHIFT_VIEW_ROW_MAPPER,
                organizationId,
                scheduleId,
                OffsetDateTime.ofInstant(now, ZoneOffset.UTC),
                positionId
        );
    }

    @Override
    public List<OpenShiftView> findAvailableFutureByOrganizationAndPosition(UUID organizationId, UUID positionId, Instant now) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(positionId, "positionId no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        String sql = BASE_VIEW_SELECT + """
                WHERE os.organization_id = ?
                  AND os.status = 'DISPONIBLE'
                  AND os.starts_at > ?
                  AND os.position_id = ?
                ORDER BY os.starts_at ASC
                """;

        return jdbcTemplate.query(
                sql,
                OPEN_SHIFT_VIEW_ROW_MAPPER,
                organizationId,
                OffsetDateTime.ofInstant(now, ZoneOffset.UTC),
                positionId
        );
    }

    @Override
    public List<OpenShiftView> findAvailableFutureBySiteAndPosition(UUID organizationId, UUID siteId, UUID positionId, Instant now) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        List<Object> params = new ArrayList<>();
        params.add(organizationId);
        params.add(siteId);

        StringBuilder sb = new StringBuilder(BASE_VIEW_SELECT);
        sb.append(" WHERE os.organization_id = ? AND os.site_id = ? AND os.status = 'DISPONIBLE' ");

        if (positionId != null) {
            sb.append(" AND os.position_id = ? ");
            params.add(positionId);
        }

        sb.append(" AND os.starts_at > ? ORDER BY os.starts_at ASC ");
        params.add(OffsetDateTime.ofInstant(now, ZoneOffset.UTC));

        return jdbcTemplate.query(sb.toString(), OPEN_SHIFT_VIEW_ROW_MAPPER, params.toArray());
    }

    @Override
    public boolean updateStatusWithOptimisticLock(
            UUID organizationId,
            UUID id,
            OpenShiftStatus expectedStatus,
            OpenShiftStatus targetStatus,
            long expectedVersion,
            Instant updatedAt
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(expectedStatus, "expectedStatus no puede ser nulo");
        Objects.requireNonNull(targetStatus, "targetStatus no puede ser nulo");
        Objects.requireNonNull(updatedAt, "updatedAt no puede ser nulo");

        String sql = """
                UPDATE open_shifts
                SET status = ?,
                    lock_version = lock_version + 1,
                    updated_at = ?
                WHERE organization_id = ?
                  AND id = ?
                  AND status = ?
                  AND lock_version = ?
                """;

        int rows = jdbcTemplate.update(
                sql,
                targetStatus.name(),
                OffsetDateTime.ofInstant(updatedAt, ZoneOffset.UTC),
                organizationId,
                id,
                expectedStatus.name(),
                expectedVersion
        );

        return rows > 0;
    }
}
