package com.turnoshift.rotation.infrastructure.persistence;

import com.turnoshift.rotation.domain.RotationPattern;
import com.turnoshift.rotation.domain.RotationPatternDay;
import com.turnoshift.rotation.domain.RotationPatternDayBreak;
import com.turnoshift.rotation.domain.RotationPatternRepository;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcRotationPatternRepository implements RotationPatternRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcRotationPatternRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    @Override
    @Transactional
    public RotationPattern save(RotationPattern pattern) {
        Objects.requireNonNull(pattern, "pattern no puede ser nulo");

        String insertPatternSql = """
                INSERT INTO rotation_patterns (
                    id, organization_id, site_id, name, description,
                    cycle_length_days, is_active, created_by_user_id,
                    created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, SYSUTCDATETIME(), SYSUTCDATETIME());
                """;

        jdbcTemplate.update(
                insertPatternSql,
                pattern.id(),
                pattern.organizationId(),
                pattern.siteId(),
                pattern.name(),
                pattern.description(),
                pattern.cycleLengthDays(),
                pattern.isActive() ? 1 : 0,
                pattern.createdByUserId()
        );

        insertDaysAndBreaks(pattern.organizationId(), pattern.id(), pattern.days());

        return findById(pattern.organizationId(), pattern.id())
                .orElse(pattern);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<RotationPattern> findById(UUID organizationId, UUID id) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(id, "id no puede ser nulo");

        String sql = """
                SELECT id, organization_id, site_id, name, description,
                       cycle_length_days, is_active, created_by_user_id,
                       created_at, updated_at
                FROM rotation_patterns
                WHERE organization_id = ? AND id = ?;
                """;

        List<RotationPatternHeader> headers = jdbcTemplate.query(
                sql,
                (rs, rowNum) -> mapHeader(rs),
                organizationId,
                id
        );

        if (headers.isEmpty()) {
            return Optional.empty();
        }

        RotationPatternHeader header = headers.get(0);
        List<RotationPatternDay> days = loadDaysForPattern(organizationId, id);

        return Optional.of(new RotationPattern(
                header.id(),
                header.organizationId(),
                header.siteId(),
                header.name(),
                header.description(),
                header.cycleLengthDays(),
                header.isActive(),
                header.createdByUserId(),
                header.createdAt(),
                header.updatedAt(),
                days
        ));
    }

    @Override
    @Transactional(readOnly = true)
    public List<RotationPattern> findByOrganization(UUID organizationId, UUID siteId, boolean activeOnly) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");

        String sql;
        List<Object> params = new ArrayList<>();
        params.add(organizationId);

        if (siteId != null) {
            sql = """
                    SELECT id, organization_id, site_id, name, description,
                           cycle_length_days, is_active, created_by_user_id,
                           created_at, updated_at
                    FROM rotation_patterns
                    WHERE organization_id = ? AND (site_id IS NULL OR site_id = ?)
                    """ + (activeOnly ? " AND is_active = 1" : "") + " ORDER BY name;";
            params.add(siteId);
        } else {
            sql = """
                    SELECT id, organization_id, site_id, name, description,
                           cycle_length_days, is_active, created_by_user_id,
                           created_at, updated_at
                    FROM rotation_patterns
                    WHERE organization_id = ?
                    """ + (activeOnly ? " AND is_active = 1" : "") + " ORDER BY name;";
        }

        List<RotationPatternHeader> headers = jdbcTemplate.query(
                sql,
                (rs, rowNum) -> mapHeader(rs),
                params.toArray()
        );

        if (headers.isEmpty()) {
            return List.of();
        }

        List<RotationPattern> result = new ArrayList<>(headers.size());
        for (RotationPatternHeader h : headers) {
            List<RotationPatternDay> days = loadDaysForPattern(organizationId, h.id());
            result.add(new RotationPattern(
                    h.id(),
                    h.organizationId(),
                    h.siteId(),
                    h.name(),
                    h.description(),
                    h.cycleLengthDays(),
                    h.isActive(),
                    h.createdByUserId(),
                    h.createdAt(),
                    h.updatedAt(),
                    days
            ));
        }

        return result;
    }

    @Override
    @Transactional
    public void update(RotationPattern pattern) {
        Objects.requireNonNull(pattern, "pattern no puede ser nulo");

        String updateHeaderSql = """
                UPDATE rotation_patterns
                SET name = ?,
                    description = ?,
                    cycle_length_days = ?,
                    is_active = ?,
                    updated_at = SYSUTCDATETIME()
                WHERE organization_id = ? AND id = ?;
                """;

        jdbcTemplate.update(
                updateHeaderSql,
                pattern.name(),
                pattern.description(),
                pattern.cycleLengthDays(),
                pattern.isActive() ? 1 : 0,
                pattern.organizationId(),
                pattern.id()
        );

        // Eliminar días previos (cascada elimina pausas) y reinsertar
        String deleteDaysSql = "DELETE FROM rotation_pattern_days WHERE organization_id = ? AND pattern_id = ?;";
        jdbcTemplate.update(deleteDaysSql, pattern.organizationId(), pattern.id());

        insertDaysAndBreaks(pattern.organizationId(), pattern.id(), pattern.days());
    }

    @Override
    @Transactional
    public void delete(UUID organizationId, UUID id) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(id, "id no puede ser nulo");

        String deleteSql = "DELETE FROM rotation_patterns WHERE organization_id = ? AND id = ?;";
        jdbcTemplate.update(deleteSql, organizationId, id);
    }

    private void insertDaysAndBreaks(UUID organizationId, UUID patternId, List<RotationPatternDay> days) {
        if (days == null || days.isEmpty()) {
            return;
        }

        String insertDaySql = """
                INSERT INTO rotation_pattern_days (
                    id, organization_id, pattern_id, day_index, is_work_day,
                    start_time, end_day_offset, end_time, duration_minutes,
                    position_id, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, SYSUTCDATETIME());
                """;

        String insertBreakSql = """
                INSERT INTO rotation_pattern_day_breaks (
                    id, organization_id, pattern_day_id, break_type,
                    start_offset_minutes, duration_minutes, is_computable,
                    reduces_coverage, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, SYSUTCDATETIME());
                """;

        for (RotationPatternDay d : days) {
            Time startTime = d.startTime() != null ? Time.valueOf(d.startTime()) : null;
            Time endTime = d.endTime() != null ? Time.valueOf(d.endTime()) : null;

            jdbcTemplate.update(
                    insertDaySql,
                    d.id(),
                    organizationId,
                    patternId,
                    d.dayIndex(),
                    d.isWorkDay() ? 1 : 0,
                    startTime,
                    d.endDayOffset(),
                    endTime,
                    d.durationMinutes(),
                    d.positionId()
            );

            if (d.breaks() != null && !d.breaks().isEmpty()) {
                for (RotationPatternDayBreak b : d.breaks()) {
                    jdbcTemplate.update(
                            insertBreakSql,
                            b.id(),
                            organizationId,
                            d.id(),
                            b.breakType(),
                            b.startOffsetMinutes(),
                            b.durationMinutes(),
                            b.isComputable() ? 1 : 0,
                            b.reducesCoverage() ? 1 : 0
                    );
                }
            }
        }
    }

    private List<RotationPatternDay> loadDaysForPattern(UUID organizationId, UUID patternId) {
        String daysSql = """
                SELECT id, organization_id, pattern_id, day_index, is_work_day,
                       start_time, end_day_offset, end_time, duration_minutes,
                       position_id, created_at
                FROM rotation_pattern_days
                WHERE organization_id = ? AND pattern_id = ?
                ORDER BY day_index;
                """;

        List<DayRow> dayRows = jdbcTemplate.query(
                daysSql,
                (rs, rowNum) -> {
                    Time start = rs.getTime("start_time");
                    Time end = rs.getTime("end_time");
                    return new DayRow(
                            toUuid(rs.getString("id")),
                            toUuid(rs.getString("organization_id")),
                            toUuid(rs.getString("pattern_id")),
                            rs.getInt("day_index"),
                            rs.getBoolean("is_work_day"),
                            start != null ? start.toLocalTime() : null,
                            rs.getInt("end_day_offset"),
                            end != null ? end.toLocalTime() : null,
                            rs.getInt("duration_minutes"),
                            toUuid(rs.getString("position_id")),
                            toInstant(rs, "created_at")
                    );
                },
                organizationId,
                patternId
        );

        if (dayRows.isEmpty()) {
            return List.of();
        }

        String breaksSql = """
                SELECT b.id, b.organization_id, b.pattern_day_id, b.break_type,
                       b.start_offset_minutes, b.duration_minutes, b.is_computable,
                       b.reduces_coverage, b.created_at
                FROM rotation_pattern_day_breaks b
                JOIN rotation_pattern_days d ON b.organization_id = d.organization_id AND b.pattern_day_id = d.id
                WHERE b.organization_id = ? AND d.pattern_id = ?
                ORDER BY b.start_offset_minutes;
                """;

        Map<UUID, List<RotationPatternDayBreak>> breaksByDayId = new HashMap<>();
        jdbcTemplate.query(breaksSql, rs -> {
            UUID dayId = toUuid(rs.getString("pattern_day_id"));
            RotationPatternDayBreak b = new RotationPatternDayBreak(
                    toUuid(rs.getString("id")),
                    rs.getString("break_type"),
                    rs.getInt("start_offset_minutes"),
                    rs.getInt("duration_minutes"),
                    rs.getBoolean("is_computable"),
                    rs.getBoolean("reduces_coverage")
            );
            breaksByDayId.computeIfAbsent(dayId, k -> new ArrayList<>()).add(b);
        }, organizationId, patternId);

        List<RotationPatternDay> days = new ArrayList<>(dayRows.size());
        for (DayRow row : dayRows) {
            days.add(new RotationPatternDay(
                    row.id(),
                    row.dayIndex(),
                    row.isWorkDay(),
                    row.startTime(),
                    row.endDayOffset(),
                    row.endTime(),
                    row.durationMinutes(),
                    row.positionId(),
                    breaksByDayId.getOrDefault(row.id(), List.of())
            ));
        }

        return days;
    }

    private RotationPatternHeader mapHeader(ResultSet rs) throws SQLException {
        return new RotationPatternHeader(
                toUuid(rs.getString("id")),
                toUuid(rs.getString("organization_id")),
                toUuid(rs.getString("site_id")),
                rs.getString("name"),
                rs.getString("description"),
                rs.getInt("cycle_length_days"),
                rs.getBoolean("is_active"),
                toUuid(rs.getString("created_by_user_id")),
                toInstant(rs, "created_at"),
                toInstant(rs, "updated_at")
        );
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

    private record RotationPatternHeader(
            UUID id,
            UUID organizationId,
            UUID siteId,
            String name,
            String description,
            int cycleLengthDays,
            boolean isActive,
            UUID createdByUserId,
            Instant createdAt,
            Instant updatedAt
    ) {}

    private record DayRow(
            UUID id,
            UUID organizationId,
            UUID patternId,
            int dayIndex,
            boolean isWorkDay,
            LocalTime startTime,
            int endDayOffset,
            LocalTime endTime,
            int durationMinutes,
            UUID positionId,
            Instant createdAt
    ) {}
}
