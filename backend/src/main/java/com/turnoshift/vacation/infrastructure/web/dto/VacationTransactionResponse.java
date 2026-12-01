package com.turnoshift.vacation.infrastructure.web.dto;

import com.turnoshift.vacation.domain.VacationBalanceTransaction;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Representación HTTP de un movimiento en el libro mayor de vacaciones.
 */
public record VacationTransactionResponse(
        UUID id,
        UUID vacationBalanceId,
        UUID employeeId,
        int periodYear,
        UUID absenceRequestId,
        String transactionType,
        BigDecimal amount,
        BigDecimal balanceAfterAllocated,
        BigDecimal balanceAfterUsed,
        BigDecimal balanceAfterPending,
        BigDecimal balanceAfterAvailable,
        String notes,
        UUID createdByUserId,
        Instant createdAt
) {
    public static VacationTransactionResponse from(VacationBalanceTransaction tx) {
        return new VacationTransactionResponse(
                tx.getId(),
                tx.getVacationBalanceId(),
                tx.getEmployeeId(),
                tx.getPeriodYear(),
                tx.getAbsenceRequestId(),
                tx.getTransactionType().name(),
                tx.getAmount(),
                tx.getBalanceAfterAllocated(),
                tx.getBalanceAfterUsed(),
                tx.getBalanceAfterPending(),
                tx.getBalanceAfterAvailable(),
                tx.getNotes(),
                tx.getCreatedByUserId(),
                tx.getCreatedAt()
        );
    }
}
