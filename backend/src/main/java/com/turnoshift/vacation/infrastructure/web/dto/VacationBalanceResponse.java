package com.turnoshift.vacation.infrastructure.web.dto;

import com.turnoshift.vacation.domain.EmployeeVacationBalance;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Representación HTTP de una bolsa de vacaciones de un colaborador.
 */
public record VacationBalanceResponse(
        UUID id,
        UUID organizationId,
        UUID employeeId,
        int periodYear,
        BigDecimal totalDaysAllocated,
        BigDecimal daysUsed,
        BigDecimal daysPendingApproval,
        BigDecimal availableDays,
        String notes,
        long lockVersion,
        Instant updatedAt
) {
    public static VacationBalanceResponse from(EmployeeVacationBalance b) {
        return new VacationBalanceResponse(
                b.getId(),
                b.getOrganizationId(),
                b.getEmployeeId(),
                b.getPeriodYear(),
                b.getTotalDaysAllocated(),
                b.getDaysUsed(),
                b.getDaysPendingApproval(),
                b.getAvailableDays(),
                b.getNotes(),
                b.getLockVersion(),
                b.getUpdatedAt()
        );
    }
}
