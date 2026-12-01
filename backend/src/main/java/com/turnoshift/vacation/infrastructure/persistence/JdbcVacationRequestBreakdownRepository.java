package com.turnoshift.vacation.infrastructure.persistence;

import com.turnoshift.vacation.domain.VacationRequestBreakdown;
import com.turnoshift.vacation.domain.VacationRequestBreakdownRepository;
import com.turnoshift.vacation.domain.exceptions.VacationDataAccessException;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Implementación JDBC de {@link VacationRequestBreakdownRepository} para SQL Server 2022.
 */
@Repository
public class JdbcVacationRequestBreakdownRepository implements VacationRequestBreakdownRepository {

    private final JdbcTemplate jdbc;

    public JdbcVacationRequestBreakdownRepository(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc no puede ser nulo");
    }

    private static final RowMapper<VacationRequestBreakdown> ROW_MAPPER = new RowMapper<>() {
        @Override
        public VacationRequestBreakdown mapRow(ResultSet rs, int rowNum) throws SQLException {
            UUID orgId = rs.getObject("organization_id", UUID.class);
            UUID reqId = rs.getObject("absence_request_id", UUID.class);
            UUID empId = rs.getObject("employee_id", UUID.class);
            UUID balId = rs.getObject("vacation_balance_id", UUID.class);
            int periodYear = rs.getInt("period_year");
            BigDecimal daysRequested = rs.getBigDecimal("days_requested");

            return VacationRequestBreakdown.of(orgId, reqId, empId, balId, periodYear, daysRequested);
        }
    };

    private static final String SELECT_COLUMNS = """
            organization_id, absence_request_id, employee_id, vacation_balance_id, period_year, days_requested
            """;

    @Override
    public void insert(VacationRequestBreakdown b) {
        Objects.requireNonNull(b, "breakdown no puede ser nulo");

        String sql = """
                INSERT INTO absence_request_vacation_breakdowns (
                    organization_id, absence_request_id, employee_id, vacation_balance_id, period_year, days_requested
                ) VALUES (?, ?, ?, ?, ?, ?);
                """;

        try {
            jdbc.update(sql,
                    b.getOrganizationId(),
                    b.getAbsenceRequestId(),
                    b.getEmployeeId(),
                    b.getVacationBalanceId(),
                    b.getPeriodYear(),
                    b.getDaysRequested()
            );
        } catch (DataAccessException e) {
            throw new VacationDataAccessException("Error de persistencia al registrar desglose de vacaciones: " + e.getMessage(), e);
        }
    }

    @Override
    public void insertBatch(List<VacationRequestBreakdown> breakdowns) {
        Objects.requireNonNull(breakdowns, "breakdowns no puede ser nulo");
        if (breakdowns.isEmpty()) {
            return;
        }

        String sql = """
                INSERT INTO absence_request_vacation_breakdowns (
                    organization_id, absence_request_id, employee_id, vacation_balance_id, period_year, days_requested
                ) VALUES (?, ?, ?, ?, ?, ?);
                """;

        try {
            jdbc.batchUpdate(sql, breakdowns, breakdowns.size(), (PreparedStatement ps, VacationRequestBreakdown b) -> {
                ps.setObject(1, b.getOrganizationId());
                ps.setObject(2, b.getAbsenceRequestId());
                ps.setObject(3, b.getEmployeeId());
                ps.setObject(4, b.getVacationBalanceId());
                ps.setInt(5, b.getPeriodYear());
                ps.setBigDecimal(6, b.getDaysRequested());
            });
        } catch (DataAccessException e) {
            throw new VacationDataAccessException("Error de persistencia al registrar desgloses en lote: " + e.getMessage(), e);
        }
    }

    @Override
    public List<VacationRequestBreakdown> findByAbsenceRequest(UUID organizationId, UUID absenceRequestId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(absenceRequestId, "absenceRequestId no puede ser nulo");

        String sql = """
                SELECT %s
                FROM absence_request_vacation_breakdowns
                WHERE organization_id = ?
                  AND absence_request_id = ?
                ORDER BY period_year ASC;
                """.formatted(SELECT_COLUMNS);

        return jdbc.query(sql, ROW_MAPPER, organizationId, absenceRequestId);
    }

    @Override
    public List<VacationRequestBreakdown> findByVacationBalance(UUID organizationId, UUID vacationBalanceId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(vacationBalanceId, "vacationBalanceId no puede ser nulo");

        String sql = """
                SELECT %s
                FROM absence_request_vacation_breakdowns
                WHERE organization_id = ?
                  AND vacation_balance_id = ?
                ORDER BY period_year ASC;
                """.formatted(SELECT_COLUMNS);

        return jdbc.query(sql, ROW_MAPPER, organizationId, vacationBalanceId);
    }
}
