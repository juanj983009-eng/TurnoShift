package com.turnoshift.vacation.infrastructure.persistence;

import com.turnoshift.vacation.domain.VacationBalanceTransaction;
import com.turnoshift.vacation.domain.VacationBalanceTransactionRepository;
import com.turnoshift.vacation.domain.VacationTransactionType;
import com.turnoshift.vacation.domain.exceptions.VacationDataAccessException;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Implementación JDBC de {@link VacationBalanceTransactionRepository} para SQL Server 2022 (append-only ledger).
 */
@Repository
public class JdbcVacationBalanceTransactionRepository implements VacationBalanceTransactionRepository {

    private final JdbcTemplate jdbc;

    public JdbcVacationBalanceTransactionRepository(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc no puede ser nulo");
    }

    private static final RowMapper<VacationBalanceTransaction> ROW_MAPPER = new RowMapper<>() {
        @Override
        public VacationBalanceTransaction mapRow(ResultSet rs, int rowNum) throws SQLException {
            UUID id = rs.getObject("id", UUID.class);
            UUID orgId = rs.getObject("organization_id", UUID.class);
            UUID empId = rs.getObject("employee_id", UUID.class);
            UUID balanceId = rs.getObject("vacation_balance_id", UUID.class);
            int periodYear = rs.getInt("period_year");
            UUID requestId = rs.getObject("absence_request_id", UUID.class);

            VacationTransactionType txType = VacationTransactionType.valueOf(rs.getString("transaction_type"));
            BigDecimal amount = rs.getBigDecimal("amount");

            BigDecimal afterAllocated = rs.getBigDecimal("balance_after_allocated");
            BigDecimal afterUsed = rs.getBigDecimal("balance_after_used");
            BigDecimal afterPending = rs.getBigDecimal("balance_after_pending");
            BigDecimal afterAvailable = rs.getBigDecimal("balance_after_available");

            String notes = rs.getString("notes");
            UUID createdBy = rs.getObject("created_by_user_id", UUID.class);
            Instant createdAt = toInstant(rs.getObject("created_at", OffsetDateTime.class));

            return VacationBalanceTransaction.reconstruct(
                    id, orgId, empId, balanceId, periodYear, requestId,
                    txType, amount, afterAllocated, afterUsed, afterPending, afterAvailable,
                    notes, createdBy, createdAt
            );
        }

        private Instant toInstant(OffsetDateTime odt) {
            return odt != null ? odt.toInstant() : null;
        }
    };

    private static final String SELECT_COLUMNS = """
            id, organization_id, employee_id, vacation_balance_id, period_year,
            absence_request_id, transaction_type, amount,
            balance_after_allocated, balance_after_used, balance_after_pending, balance_after_available,
            notes, created_by_user_id, created_at
            """;

    @Override
    public VacationBalanceTransaction insert(VacationBalanceTransaction tx) {
        Objects.requireNonNull(tx, "tx no puede ser nulo");

        String sql = """
                INSERT INTO vacation_balance_transactions (
                    id, organization_id, employee_id, vacation_balance_id, period_year,
                    absence_request_id, transaction_type, amount,
                    balance_after_allocated, balance_after_used, balance_after_pending, balance_after_available,
                    notes, created_by_user_id, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, SYSUTCDATETIME());
                """;

        try {
            jdbc.update(sql,
                    tx.getId(),
                    tx.getOrganizationId(),
                    tx.getEmployeeId(),
                    tx.getVacationBalanceId(),
                    tx.getPeriodYear(),
                    tx.getAbsenceRequestId(),
                    tx.getTransactionType().name(),
                    tx.getAmount(),
                    tx.getBalanceAfterAllocated(),
                    tx.getBalanceAfterUsed(),
                    tx.getBalanceAfterPending(),
                    tx.getBalanceAfterAvailable(),
                    tx.getNotes(),
                    tx.getCreatedByUserId()
            );

            String fetchSql = "SELECT " + SELECT_COLUMNS + " FROM vacation_balance_transactions WHERE organization_id = ? AND id = ?;";
            return jdbc.queryForObject(fetchSql, ROW_MAPPER, tx.getOrganizationId(), tx.getId());
        } catch (DataAccessException e) {
            throw new VacationDataAccessException("Error de persistencia al registrar movimiento en el libro mayor de vacaciones: " + e.getMessage(), e);
        }
    }

    @Override
    public List<VacationBalanceTransaction> findByBalance(UUID organizationId, UUID balanceId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(balanceId, "balanceId no puede ser nulo");

        String sql = """
                SELECT %s
                FROM vacation_balance_transactions
                WHERE organization_id = ?
                  AND vacation_balance_id = ?
                ORDER BY created_at DESC, id DESC;
                """.formatted(SELECT_COLUMNS);

        return jdbc.query(sql, ROW_MAPPER, organizationId, balanceId);
    }

    @Override
    public List<VacationBalanceTransaction> findByEmployeeAndYear(UUID organizationId, UUID employeeId, int periodYear) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        String sql = """
                SELECT %s
                FROM vacation_balance_transactions
                WHERE organization_id = ?
                  AND employee_id = ?
                  AND period_year = ?
                ORDER BY created_at DESC, id DESC;
                """.formatted(SELECT_COLUMNS);

        return jdbc.query(sql, ROW_MAPPER, organizationId, employeeId, periodYear);
    }

    @Override
    public List<VacationBalanceTransaction> findByAbsenceRequest(UUID organizationId, UUID absenceRequestId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(absenceRequestId, "absenceRequestId no puede ser nulo");

        String sql = """
                SELECT %s
                FROM vacation_balance_transactions
                WHERE organization_id = ?
                  AND absence_request_id = ?
                ORDER BY created_at DESC, id DESC;
                """.formatted(SELECT_COLUMNS);

        return jdbc.query(sql, ROW_MAPPER, organizationId, absenceRequestId);
    }
}
