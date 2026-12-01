package com.turnoshift.schedule.infrastructure.persistence;

import com.turnoshift.schedule.domain.coverage.StaffingRequirement;
import com.turnoshift.schedule.domain.coverage.StaffingRequirementConflictException;
import com.turnoshift.schedule.domain.coverage.StaffingRequirementNotFoundException;
import com.turnoshift.schedule.domain.coverage.StaffingRequirementWithPosition;
import com.turnoshift.schedule.domain.ports.StaffingRequirementRepository;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Adaptador JDBC para la persistencia de requisitos de dotación operativa de personal.
 */
@Repository
public class JdbcStaffingRequirementRepository implements StaffingRequirementRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcStaffingRequirementRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    @Override
    public StaffingRequirement save(StaffingRequirement req) {
        Objects.requireNonNull(req, "StaffingRequirement no puede ser nulo");

        String sql = """
                INSERT INTO schedule_staffing_requirements (
                    id, organization_id, site_id, week_start, requirement_date,
                    position_id, start_time, end_time, min_employees, lock_version,
                    created_by_user_id, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                """;

        jdbcTemplate.update(
                sql,
                req.id(),
                req.organizationId(),
                req.siteId(),
                req.weekStart(),
                req.requirementDate(),
                req.positionId(),
                Time.valueOf(req.startTime()),
                Time.valueOf(req.endTime()),
                req.minEmployees(),
                req.lockVersion(),
                req.createdByUserId(),
                OffsetDateTime.ofInstant(req.createdAt(), ZoneOffset.UTC),
                OffsetDateTime.ofInstant(req.updatedAt(), ZoneOffset.UTC)
        );

        return req;
    }

    @Override
    public StaffingRequirement update(StaffingRequirement req, long expectedLockVersion) {
        Objects.requireNonNull(req, "StaffingRequirement no puede ser nulo");

        String sql = """
                UPDATE schedule_staffing_requirements
                SET requirement_date = ?,
                    position_id = ?,
                    start_time = ?,
                    end_time = ?,
                    min_employees = ?,
                    lock_version = lock_version + 1,
                    updated_at = ?
                WHERE organization_id = ?
                  AND id = ?
                  AND lock_version = ?;
                """;

        Instant now = Instant.now();
        int affected = jdbcTemplate.update(
                sql,
                req.requirementDate(),
                req.positionId(),
                Time.valueOf(req.startTime()),
                Time.valueOf(req.endTime()),
                req.minEmployees(),
                OffsetDateTime.ofInstant(now, ZoneOffset.UTC),
                req.organizationId(),
                req.id(),
                expectedLockVersion
        );

        if (affected == 0) {
            Optional<StaffingRequirement> existing = findById(req.organizationId(), req.id());
            if (existing.isEmpty()) {
                throw new StaffingRequirementNotFoundException(
                        "Requisito de dotación con ID " + req.id() + " no encontrado en la organización."
                );
            }
            throw new StaffingRequirementConflictException(
                    "El requisito de dotación fue modificado concurrentemente (versión esperada: "
                            + expectedLockVersion + ", versión actual: " + existing.get().lockVersion() + ")."
            );
        }

        return new StaffingRequirement(
                req.id(),
                req.organizationId(),
                req.siteId(),
                req.weekStart(),
                req.requirementDate(),
                req.positionId(),
                req.startTime(),
                req.endTime(),
                req.minEmployees(),
                expectedLockVersion + 1,
                req.createdByUserId(),
                req.createdAt(),
                now
        );
    }

    @Override
    public void delete(UUID organizationId, UUID id, long expectedLockVersion) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(id, "id no puede ser nulo");

        String sql = """
                DELETE FROM schedule_staffing_requirements
                WHERE organization_id = ?
                  AND id = ?
                  AND lock_version = ?;
                """;

        int affected = jdbcTemplate.update(sql, organizationId, id, expectedLockVersion);

        if (affected == 0) {
            Optional<StaffingRequirement> existing = findById(organizationId, id);
            if (existing.isEmpty()) {
                throw new StaffingRequirementNotFoundException(
                        "Requisito de dotación con ID " + id + " no encontrado en la organización."
                );
            }
            throw new StaffingRequirementConflictException(
                    "El requisito de dotación no pudo ser eliminado por un conflicto de versión concurrente (versión esperada: "
                            + expectedLockVersion + ", versión actual: " + existing.get().lockVersion() + ")."
            );
        }
    }

    @Override
    public Optional<StaffingRequirement> findById(UUID organizationId, UUID id) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(id, "id no puede ser nulo");

        String sql = """
                SELECT id, organization_id, site_id, week_start, requirement_date,
                       position_id, start_time, end_time, min_employees, lock_version,
                       created_by_user_id, created_at, updated_at
                FROM schedule_staffing_requirements
                WHERE organization_id = ?
                  AND id = ?;
                """;

        try {
            StaffingRequirement req = jdbcTemplate.queryForObject(sql, this::mapStaffingRequirement, organizationId, id);
            return Optional.ofNullable(req);
        } catch (EmptyResultDataAccessException e) {
            return Optional.empty();
        }
    }

    @Override
    public List<StaffingRequirementWithPosition> findByWeekAndSite(
            UUID organizationId,
            UUID siteId,
            LocalDate weekStart,
            LocalDate requirementDate,
            UUID positionId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(weekStart, "weekStart no puede ser nulo");

        StringBuilder sql = new StringBuilder("""
                SELECT r.id, r.organization_id, r.site_id, r.week_start, r.requirement_date,
                       r.position_id, r.start_time, r.end_time, r.min_employees, r.lock_version,
                       r.created_by_user_id, r.created_at, r.updated_at,
                       p.name AS position_name, p.code AS position_code
                FROM schedule_staffing_requirements r
                JOIN positions p
                  ON r.organization_id = p.organization_id AND r.position_id = p.id
                WHERE r.organization_id = ?
                  AND r.site_id = ?
                  AND r.week_start = ?
                """);

        List<Object> params = new ArrayList<>();
        params.add(organizationId);
        params.add(siteId);
        params.add(weekStart);

        if (requirementDate != null) {
            sql.append(" AND r.requirement_date = ?");
            params.add(requirementDate);
        }

        if (positionId != null) {
            sql.append(" AND r.position_id = ?");
            params.add(positionId);
        }

        sql.append(" ORDER BY r.requirement_date ASC, r.start_time ASC, p.name ASC;");

        return jdbcTemplate.query(sql.toString(), this::mapRequirementWithPosition, params.toArray());
    }

    private StaffingRequirement mapStaffingRequirement(ResultSet rs, int rowNum) throws SQLException {
        return new StaffingRequirement(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("organization_id")),
                UUID.fromString(rs.getString("site_id")),
                rs.getDate("week_start").toLocalDate(),
                rs.getDate("requirement_date").toLocalDate(),
                UUID.fromString(rs.getString("position_id")),
                rs.getTime("start_time").toLocalTime(),
                rs.getTime("end_time").toLocalTime(),
                rs.getInt("min_employees"),
                rs.getLong("lock_version"),
                UUID.fromString(rs.getString("created_by_user_id")),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()
        );
    }

    private StaffingRequirementWithPosition mapRequirementWithPosition(ResultSet rs, int rowNum) throws SQLException {
        StaffingRequirement req = mapStaffingRequirement(rs, rowNum);
        String positionName = rs.getString("position_name");
        String positionCode = rs.getString("position_code");
        return new StaffingRequirementWithPosition(req, positionName, positionCode);
    }
}
