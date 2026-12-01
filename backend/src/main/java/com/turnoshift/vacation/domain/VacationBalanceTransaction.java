package com.turnoshift.vacation.domain;

import com.turnoshift.vacation.domain.exceptions.InvalidVacationBalanceException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Representa un movimiento histórico inmutable en el libro mayor de vacaciones.
 */
public final class VacationBalanceTransaction {

    public static final RoundingMode DEFAULT_ROUNDING = RoundingMode.HALF_UP;
    public static final int DECIMAL_SCALE = 2;

    private final UUID id;
    private final UUID organizationId;
    private final UUID employeeId;
    private final UUID vacationBalanceId;
    private final int periodYear;
    private final UUID absenceRequestId;
    private final VacationTransactionType transactionType;
    private final BigDecimal amount;

    private final BigDecimal balanceAfterAllocated;
    private final BigDecimal balanceAfterUsed;
    private final BigDecimal balanceAfterPending;
    private final BigDecimal balanceAfterAvailable;

    private final String notes;
    private final UUID createdByUserId;
    private final Instant createdAt;

    private VacationBalanceTransaction(
            UUID id,
            UUID organizationId,
            UUID employeeId,
            UUID vacationBalanceId,
            int periodYear,
            UUID absenceRequestId,
            VacationTransactionType transactionType,
            BigDecimal amount,
            BigDecimal balanceAfterAllocated,
            BigDecimal balanceAfterUsed,
            BigDecimal balanceAfterPending,
            BigDecimal balanceAfterAvailable,
            String notes,
            UUID createdByUserId,
            Instant createdAt
    ) {
        this.id = Objects.requireNonNull(id, "id no puede ser nulo");
        this.organizationId = Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        this.employeeId = Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        this.vacationBalanceId = Objects.requireNonNull(vacationBalanceId, "vacationBalanceId no puede ser nulo");
        this.periodYear = periodYear;
        this.absenceRequestId = absenceRequestId;
        this.transactionType = Objects.requireNonNull(transactionType, "transactionType no puede ser nulo");
        this.amount = normalize(Objects.requireNonNull(amount, "amount no puede ser nulo"));

        this.balanceAfterAllocated = normalize(Objects.requireNonNull(balanceAfterAllocated, "balanceAfterAllocated no puede ser nulo"));
        this.balanceAfterUsed = normalize(Objects.requireNonNull(balanceAfterUsed, "balanceAfterUsed no puede ser nulo"));
        this.balanceAfterPending = normalize(Objects.requireNonNull(balanceAfterPending, "balanceAfterPending no puede ser nulo"));
        this.balanceAfterAvailable = normalize(Objects.requireNonNull(balanceAfterAvailable, "balanceAfterAvailable no puede ser nulo"));

        validateInvariants(this.balanceAfterAllocated, this.balanceAfterUsed, this.balanceAfterPending, this.balanceAfterAvailable);

        this.notes = notes != null && !notes.isBlank() ? notes.trim() : null;
        this.createdByUserId = Objects.requireNonNull(createdByUserId, "createdByUserId no puede ser nulo");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt no puede ser nulo");
    }

    private static BigDecimal normalize(BigDecimal val) {
        return val.setScale(DECIMAL_SCALE, DEFAULT_ROUNDING);
    }

    private static void validateInvariants(BigDecimal allocated, BigDecimal used, BigDecimal pending, BigDecimal available) {
        if (allocated.compareTo(BigDecimal.ZERO) < 0 || used.compareTo(BigDecimal.ZERO) < 0 ||
                pending.compareTo(BigDecimal.ZERO) < 0 || available.compareTo(BigDecimal.ZERO) < 0) {
            throw new InvalidVacationBalanceException("Ningún saldo resultante en el libro mayor puede ser negativo.");
        }
        BigDecimal calculatedAvailable = allocated.subtract(used.add(pending)).setScale(DECIMAL_SCALE, DEFAULT_ROUNDING);
        if (available.compareTo(calculatedAvailable) != 0) {
            throw new InvalidVacationBalanceException(
                    String.format("Incoherencia en libro mayor: balanceAfterAvailable informado (%s) no coincide con el calculado (%s)",
                            available, calculatedAvailable)
            );
        }
    }

    public static VacationBalanceTransaction create(
            UUID organizationId,
            UUID employeeId,
            UUID vacationBalanceId,
            int periodYear,
            UUID absenceRequestId,
            VacationTransactionType transactionType,
            BigDecimal amount,
            EmployeeVacationBalance balanceAfter,
            String notes,
            UUID createdByUserId,
            Instant now
    ) {
        Objects.requireNonNull(balanceAfter, "balanceAfter no puede ser nulo");
        return new VacationBalanceTransaction(
                UUID.randomUUID(),
                organizationId,
                employeeId,
                vacationBalanceId,
                periodYear,
                absenceRequestId,
                transactionType,
                amount,
                balanceAfter.getTotalDaysAllocated(),
                balanceAfter.getDaysUsed(),
                balanceAfter.getDaysPendingApproval(),
                balanceAfter.getAvailableDays(),
                notes,
                createdByUserId,
                now
        );
    }

    public static VacationBalanceTransaction reconstruct(
            UUID id,
            UUID organizationId,
            UUID employeeId,
            UUID vacationBalanceId,
            int periodYear,
            UUID absenceRequestId,
            VacationTransactionType transactionType,
            BigDecimal amount,
            BigDecimal balanceAfterAllocated,
            BigDecimal balanceAfterUsed,
            BigDecimal balanceAfterPending,
            BigDecimal balanceAfterAvailable,
            String notes,
            UUID createdByUserId,
            Instant createdAt
    ) {
        return new VacationBalanceTransaction(
                id,
                organizationId,
                employeeId,
                vacationBalanceId,
                periodYear,
                absenceRequestId,
                transactionType,
                amount,
                balanceAfterAllocated,
                balanceAfterUsed,
                balanceAfterPending,
                balanceAfterAvailable,
                notes,
                createdByUserId,
                createdAt
        );
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getEmployeeId() { return employeeId; }
    public UUID getVacationBalanceId() { return vacationBalanceId; }
    public int getPeriodYear() { return periodYear; }
    public UUID getAbsenceRequestId() { return absenceRequestId; }
    public VacationTransactionType getTransactionType() { return transactionType; }
    public BigDecimal getAmount() { return amount; }
    public BigDecimal getBalanceAfterAllocated() { return balanceAfterAllocated; }
    public BigDecimal getBalanceAfterUsed() { return balanceAfterUsed; }
    public BigDecimal getBalanceAfterPending() { return balanceAfterPending; }
    public BigDecimal getBalanceAfterAvailable() { return balanceAfterAvailable; }
    public String getNotes() { return notes; }
    public UUID getCreatedByUserId() { return createdByUserId; }
    public Instant getCreatedAt() { return createdAt; }
}
