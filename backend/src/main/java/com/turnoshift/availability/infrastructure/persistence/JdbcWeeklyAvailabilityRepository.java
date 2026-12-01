package com.turnoshift.availability.infrastructure.persistence;

import com.turnoshift.availability.domain.WeeklyAvailabilityRepository;
import com.turnoshift.availability.domain.WeeklyAvailabilitySlot;
import com.turnoshift.availability.domain.WeeklyAvailabilitySlotCommand;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.time.LocalTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Repository
public class JdbcWeeklyAvailabilityRepository implements WeeklyAvailabilityRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcWeeklyAvailabilityRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate no puede ser nulo");
    }

    private final RowMapper<WeeklyAvailabilitySlot> rowMapper = (rs, rowNum) -> {
        UUID id = toUuid(rs.getString("id"));
        UUID orgId = toUuid(rs.getString("organization_id"));
        UUID empId = toUuid(rs.getString("employee_id"));
        int dayOfWeek = rs.getInt("day_of_week");
        LocalTime startTime = extractLocalTime(rs, "start_time");
        LocalTime endTime = extractLocalTime(rs, "end_time");
        return new WeeklyAvailabilitySlot(id, orgId, empId, dayOfWeek, startTime, endTime);
    };

    @Override
    public List<WeeklyAvailabilitySlot> findByEmployee(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        String sql = """
            SELECT id, organization_id, employee_id, day_of_week, start_time, end_time
            FROM employee_weekly_availabilities
            WHERE organization_id = ? AND employee_id = ?
            ORDER BY day_of_week ASC, start_time ASC
            """;

        return jdbcTemplate.query(sql, rowMapper, organizationId, employeeId);
    }

    @Override
    public void replaceSlots(UUID organizationId, UUID employeeId, List<WeeklyAvailabilitySlotCommand> slots) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(slots, "slots no puede ser nulo");

        // 1. Eliminar franjas existentes del colaborador en este tenant
        String deleteSql = """
            DELETE FROM employee_weekly_availabilities
            WHERE organization_id = ? AND employee_id = ?
            """;
        jdbcTemplate.update(deleteSql, organizationId, employeeId);

        // 2. Insertar nuevas franjas si la lista no está vacía
        if (!slots.isEmpty()) {
            String insertSql = """
                INSERT INTO employee_weekly_availabilities (
                    id, organization_id, employee_id, day_of_week, start_time, end_time, created_at, updated_at
                ) VALUES (
                    NEWID(), ?, ?, ?, ?, ?, SYSUTCDATETIME(), SYSUTCDATETIME()
                )
                """;

            jdbcTemplate.batchUpdate(
                    insertSql,
                    slots,
                    slots.size(),
                    (ps, slot) -> {
                        ps.setObject(1, organizationId);
                        ps.setObject(2, employeeId);
                        ps.setInt(3, slot.dayOfWeek());
                        ps.setTime(4, Time.valueOf(slot.startTime()));
                        ps.setTime(5, Time.valueOf(slot.endTime()));
                    }
            );
        }
    }

    private static UUID toUuid(String str) {
        return str != null ? UUID.fromString(str) : null;
    }

    private static LocalTime extractLocalTime(ResultSet rs, String colName) throws SQLException {
        Time time = rs.getTime(colName);
        if (time != null) {
            return time.toLocalTime();
        }
        return rs.getObject(colName, LocalTime.class);
    }
}
