package com.turnoshift.vacation.infrastructure.web.dto;

import java.math.BigDecimal;

/**
 * Desglose de imputación de días de vacaciones por período anual.
 */
public record VacationBreakdownDto(
        int periodYear,
        BigDecimal daysRequested
) {
}
