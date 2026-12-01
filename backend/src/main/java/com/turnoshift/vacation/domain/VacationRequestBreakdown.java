package com.turnoshift.vacation.domain;

import com.turnoshift.vacation.domain.exceptions.InvalidVacationBalanceException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.UUID;

/**
 * Representa la imputación de días de vacaciones de una solicitud de ausencia sobre una bolsa anual específica.
 */
public final class VacationRequestBreakdown {

    public static final RoundingMode DEFAULT_ROUNDING = RoundingMode.HALF_UP;
    public static final int DECIMAL_SCALE = 2;

    private final UUID organizationId;
    private final UUID absenceRequestId;
    private final UUID employeeId;
    private final UUID vacationBalanceId;
    private final int periodYear;
    private final BigDecimal daysRequested;

    private VacationRequestBreakdown(
            UUID organizationId,
            UUID absenceRequestId,
            UUID employeeId,
            UUID vacationBalanceId,
            int periodYear,
            BigDecimal daysRequested
    ) {
        this.organizationId = Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        this.absenceRequestId = Objects.requireNonNull(absenceRequestId, "absenceRequestId no puede ser nulo");
        this.employeeId = Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        this.vacationBalanceId = Objects.requireNonNull(vacationBalanceId, "vacationBalanceId no puede ser nulo");
        this.periodYear = periodYear;
        this.daysRequested = Objects.requireNonNull(daysRequested, "daysRequested no puede ser nulo")
                .setScale(DECIMAL_SCALE, DEFAULT_ROUNDING);

        if (this.daysRequested.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidVacationBalanceException("Los días imputados deben ser mayores a cero: " + this.daysRequested);
        }
    }

    public static VacationRequestBreakdown of(
            UUID organizationId,
            UUID absenceRequestId,
            UUID employeeId,
            UUID vacationBalanceId,
            int periodYear,
            BigDecimal daysRequested
    ) {
        return new VacationRequestBreakdown(
                organizationId,
                absenceRequestId,
                employeeId,
                vacationBalanceId,
                periodYear,
                daysRequested
        );
    }

    public UUID getOrganizationId() { return organizationId; }
    public UUID getAbsenceRequestId() { return absenceRequestId; }
    public UUID getEmployeeId() { return employeeId; }
    public UUID getVacationBalanceId() { return vacationBalanceId; }
    public int getPeriodYear() { return periodYear; }
    public BigDecimal getDaysRequested() { return daysRequested; }
}
