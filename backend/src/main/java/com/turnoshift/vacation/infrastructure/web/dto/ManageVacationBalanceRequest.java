package com.turnoshift.vacation.infrastructure.web.dto;

import java.math.BigDecimal;

/**
 * Petición para asignación o ajuste administrativo de bolsa de vacaciones.
 */
public record ManageVacationBalanceRequest(
        String action,
        Integer periodYear,
        BigDecimal totalDays,
        BigDecimal totalDaysAllocated,
        BigDecimal newTotalAllocated,
        String reason,
        String adjustmentReason,
        String notes
) {
    public BigDecimal resolvedDays() {
        if (totalDays != null) {
            return totalDays;
        }
        if (newTotalAllocated != null) {
            return newTotalAllocated;
        }
        if (totalDaysAllocated != null) {
            return totalDaysAllocated;
        }
        return null;
    }

    public String resolvedReasonOrNotes() {
        if (reason != null && !reason.isBlank()) {
            return reason.trim();
        }
        if (adjustmentReason != null && !adjustmentReason.isBlank()) {
            return adjustmentReason.trim();
        }
        if (notes != null && !notes.isBlank()) {
            return notes.trim();
        }
        return null;
    }
}
