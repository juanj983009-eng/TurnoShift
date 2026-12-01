package com.turnoshift.vacation.infrastructure.persistence;

import com.turnoshift.vacation.domain.EmployeeVacationBalance;
import com.turnoshift.vacation.domain.EmployeeVacationBalanceRepository;
import com.turnoshift.vacation.domain.exceptions.DuplicateVacationBalanceException;
import com.turnoshift.vacation.domain.exceptions.VacationBalanceOptimisticLockException;
import com.turnoshift.vacation.domain.exceptions.VacationDataAccessException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Implementación JDBC de {@link EmployeeVacationBalanceRepository} para SQL Server 2022.
 */
@Repository
public class JdbcEmployeeVacationBalanceRepository implements EmployeeVacationBalanceRepository {

    private final JdbcTemplate jdbc;

    public JdbcEmployeeVacationBalanceRepository(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc no puede ser nulo");
    }

    private static final RowMapper<EmployeeVacationBalance> ROW_MAPPER = new RowMapper<>() {
        @Override
        public EmployeeVacationBalance mapRow(ResultSet rs, int rowNum) throws SQLException {
            UUID id = rs.getObject("id", UUID.class);
            UUID orgId = rs.getObject("organization_id", UUID.class);
            UUID empId = rs.getObject("employee_id", UUID.class);
            int periodYear = rs.getInt("period_year");

            BigDecimal totalAllocated = rs.getBigDecimal("total_days_allocated");
            BigDecimal used = rs.getBigDecimal("days_used");
            BigDecimal pending = rs.getBigDecimal("days_pending_approval");

            String notes = rs.getString("notes");
            UUID createdBy = rs.getObject("created_by_user_id", UUID.class);
            UUID updatedBy = rs.getObject("updated_by_user_id", UUID.class);

            Instant createdAt = toInstant(rs.getObject("created_at", OffsetDateTime.class));
            Instant updatedAt = toInstant(rs.getObject("updated_at", OffsetDateTime.class));
            long lockVersion = rs.getLong("lock_version");

            return EmployeeVacationBalance.reconstruct(
                    id, orgId, empId, periodYear, totalAllocated, used, pending,
                    notes, createdBy, updatedBy, createdAt, updatedAt, lockVersion
            );
        }

        private Instant toInstant(OffsetDateTime odt) {
            return odt != null ? odt.toInstant() : null;
        }
    };

    private static final String SELECT_COLUMNS = """
            id, organization_id, employee_id, period_year,
            total_days_allocated, days_used, days_pending_approval,
            notes, created_by_user_id, updated_by_user_id,
            created_at, updated_at, lock_version
            """;

    @Override
    public EmployeeVacationBalance insert(EmployeeVacationBalance balance) {
        Objects.requireNonNull(balance, "balance no puede ser nulo");

        String sql = """
                INSERT INTO employee_vacation_balances (
                    id, organization_id, employee_id, period_year,
                    total_days_allocated, days_used, days_pending_approval,
                    notes, created_by_user_id, updated_by_user_id,
                    created_at, updated_at, lock_version
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, SYSUTCDATETIME(), SYSUTCDATETIME(), 0);
                """;

        try {
            jdbc.update(sql,
                    balance.getId(),
                    balance.getOrganizationId(),
                    balance.getEmployeeId(),
                    balance.getPeriodYear(),
                    balance.getTotalDaysAllocated(),
                    balance.getDaysUsed(),
                    balance.getDaysPendingApproval(),
                    balance.getNotes(),
                    balance.getCreatedByUserId(),
                    balance.getUpdatedByUserId()
            );
            return findById(balance.getOrganizationId(), balance.getId())
                    .orElseThrow(() -> new VacationDataAccessException("No se pudo recuperar la bolsa tras insertarla."));
        } catch (DuplicateKeyException e) {
            throw new DuplicateVacationBalanceException(
                    String.format("Ya existe una bolsa de vacaciones para el colaborador %s y el año %d en esta organización.",
                            balance.getEmployeeId(), balance.getPeriodYear()), e
            );
        } catch (DataAccessException e) {
            throw new VacationDataAccessException("Error de persistencia al insertar la bolsa de vacaciones: " + e.getMessage(), e);
        }
    }

    @Override
    public EmployeeVacationBalance update(EmployeeVacationBalance balance, long expectedLockVersion) {
        Objects.requireNonNull(balance, "balance no puede ser nulo");

        String sql = """
                UPDATE employee_vacation_balances
                SET total_days_allocated = ?,
                    days_used = ?,
                    days_pending_approval = ?,
                    notes = ?,
                    updated_by_user_id = ?,
                    updated_at = SYSUTCDATETIME(),
                    lock_version = lock_version + 1
                WHERE organization_id = ?
                  AND id = ?
                  AND lock_version = ?;
                """;

        try {
            int rows = jdbc.update(sql,
                    balance.getTotalDaysAllocated(),
                    balance.getDaysUsed(),
                    balance.getDaysPendingApproval(),
                    balance.getNotes(),
                    balance.getUpdatedByUserId(),
                    balance.getOrganizationId(),
                    balance.getId(),
                    expectedLockVersion
            );

            if (rows == 0) {
                // Verificar si existe para distinguir entre no encontrado y colisión de concurrencia
                Optional<EmployeeVacationBalance> existing = findById(balance.getOrganizationId(), balance.getId());
                if (existing.isEmpty()) {
                    throw new VacationDataAccessException("La bolsa de vacaciones a actualizar ya no existe: " + balance.getId());
                }
                throw new VacationBalanceOptimisticLockException(
                        String.format("Conflicto de concurrencia optimista al actualizar bolsa %s. Versión esperada: %d, versión actual: %d",
                                balance.getId(), expectedLockVersion, existing.get().getLockVersion())
                );
            }

            return findById(balance.getOrganizationId(), balance.getId())
                    .orElseThrow(() -> new VacationDataAccessException("No se pudo recuperar la bolsa tras actualizarla."));
        } catch (DuplicateKeyException e) {
            throw new DuplicateVacationBalanceException("Violación de clave única al actualizar bolsa de vacaciones.", e);
        } catch (DataAccessException e) {
            throw new VacationDataAccessException("Error de persistencia al actualizar la bolsa de vacaciones: " + e.getMessage(), e);
        }
    }

    @Override
    public Optional<EmployeeVacationBalance> findById(UUID organizationId, UUID id) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(id, "id no puede ser nulo");

        String sql = "SELECT " + SELECT_COLUMNS + " FROM employee_vacation_balances WHERE organization_id = ? AND id = ?;";
        List<EmployeeVacationBalance> results = jdbc.query(sql, ROW_MAPPER, organizationId, id);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public Optional<EmployeeVacationBalance> findByEmployeeAndYear(UUID organizationId, UUID employeeId, int periodYear) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        String sql = "SELECT " + SELECT_COLUMNS + " FROM employee_vacation_balances WHERE organization_id = ? AND employee_id = ? AND period_year = ?;";
        List<EmployeeVacationBalance> results = jdbc.query(sql, ROW_MAPPER, organizationId, employeeId, periodYear);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public Optional<EmployeeVacationBalance> findByEmployeeAndYearWithLock(UUID organizationId, UUID employeeId, int periodYear) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("La lectura con bloqueo pesimista (UPDLOCK) requiere una transacción Spring activa.");
        }

        String sql = """
                SELECT %s
                FROM employee_vacation_balances WITH (UPDLOCK, ROWLOCK)
                WHERE organization_id = ?
                  AND employee_id = ?
                  AND period_year = ?;
                """.formatted(SELECT_COLUMNS);

        List<EmployeeVacationBalance> results = jdbc.query(sql, ROW_MAPPER, organizationId, employeeId, periodYear);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public List<EmployeeVacationBalance> findByEmployeeAndYearsWithLock(UUID organizationId, UUID employeeId, List<Integer> periodYears) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(periodYears, "periodYears no puede ser nulo");

        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("La lectura con bloqueo pesimista (UPDLOCK) requiere una transacción Spring activa.");
        }

        if (periodYears.isEmpty()) {
            return Collections.emptyList();
        }

        // Ordenamiento ascendente estricto por año para evitar interbloqueos (deadlocks)
        List<Integer> sortedYears = periodYears.stream()
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .toList();

        List<EmployeeVacationBalance> results = new ArrayList<>();
        for (Integer year : sortedYears) {
            findByEmployeeAndYearWithLock(organizationId, employeeId, year).ifPresent(results::add);
        }
        return results;
    }

    @Override
    public List<EmployeeVacationBalance> findByEmployee(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        String sql = """
                SELECT %s
                FROM employee_vacation_balances
                WHERE organization_id = ?
                  AND employee_id = ?
                ORDER BY period_year DESC;
                """.formatted(SELECT_COLUMNS);

        return jdbc.query(sql, ROW_MAPPER, organizationId, employeeId);
    }

    @Override
    public List<EmployeeVacationBalance> findByOrganizationAndYear(UUID organizationId, int periodYear) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");

        String sql = """
                SELECT %s
                FROM employee_vacation_balances
                WHERE organization_id = ?
                  AND period_year = ?
                ORDER BY employee_id ASC;
                """.formatted(SELECT_COLUMNS);

        return jdbc.query(sql, ROW_MAPPER, organizationId, periodYear);
    }
}
