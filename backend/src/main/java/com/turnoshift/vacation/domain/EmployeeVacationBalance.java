package com.turnoshift.vacation.domain;

import com.turnoshift.vacation.domain.exceptions.InsufficientVacationBalanceException;
import com.turnoshift.vacation.domain.exceptions.InvalidVacationBalanceException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Representa la bolsa de saldo de vacaciones anual de un colaborador.
 *
 * <p>Regla de negocio nuclear:
 * <ul>
 *   <li>{@code totalDaysAllocated}: Días totales asignados a la bolsa para el año.</li>
 *   <li>{@code daysUsed}: Días cargados y consumidos definitivamente tras la aprobación de solicitudes.
 *       <strong>NOTA IMPORTANTE:</strong> {@code daysUsed} representa días cargados al aprobar la solicitud,
 *       incluso cuando el disfrute físico de las vacaciones pertenezca a una fecha futura.</li>
 *   <li>{@code daysPendingApproval}: Días temporalmente retenidos por solicitudes pendientes de revisión.</li>
 *   <li>{@code Saldo Disponible}: {@code totalDaysAllocated - (daysUsed + daysPendingApproval)}.</li>
 * </ul>
 */
public final class EmployeeVacationBalance {

    public static final RoundingMode DEFAULT_ROUNDING = RoundingMode.HALF_UP;
    public static final int DECIMAL_SCALE = 2;

    private final UUID id;
    private final UUID organizationId;
    private final UUID employeeId;
    private final int periodYear;

    private BigDecimal totalDaysAllocated;
    private BigDecimal daysUsed;
    private BigDecimal daysPendingApproval;

    private String notes;
    private final UUID createdByUserId;
    private UUID updatedByUserId;
    private final Instant createdAt;
    private Instant updatedAt;
    private long lockVersion;

    private EmployeeVacationBalance(
            UUID id,
            UUID organizationId,
            UUID employeeId,
            int periodYear,
            BigDecimal totalDaysAllocated,
            BigDecimal daysUsed,
            BigDecimal daysPendingApproval,
            String notes,
            UUID createdByUserId,
            UUID updatedByUserId,
            Instant createdAt,
            Instant updatedAt,
            long lockVersion
    ) {
        this.id = Objects.requireNonNull(id, "id no puede ser nulo");
        this.organizationId = Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        this.employeeId = Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");

        if (periodYear < 2000 || periodYear > 2100) {
            throw new InvalidVacationBalanceException("periodYear debe estar entre 2000 y 2100. Valor: " + periodYear);
        }
        this.periodYear = periodYear;

        this.totalDaysAllocated = normalize(Objects.requireNonNull(totalDaysAllocated, "totalDaysAllocated no puede ser nulo"));
        this.daysUsed = normalize(Objects.requireNonNull(daysUsed, "daysUsed no puede ser nulo"));
        this.daysPendingApproval = normalize(Objects.requireNonNull(daysPendingApproval, "daysPendingApproval no puede ser nulo"));

        validateInvariants(this.totalDaysAllocated, this.daysUsed, this.daysPendingApproval);

        this.notes = notes != null && !notes.isBlank() ? notes.trim() : null;
        this.createdByUserId = Objects.requireNonNull(createdByUserId, "createdByUserId no puede ser nulo");
        this.updatedByUserId = Objects.requireNonNull(updatedByUserId, "updatedByUserId no puede ser nulo");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt no puede ser nulo");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt no puede ser nulo");
        this.lockVersion = lockVersion;
    }

    public static BigDecimal normalize(BigDecimal value) {
        if (value == null) {
            return BigDecimal.ZERO.setScale(DECIMAL_SCALE, DEFAULT_ROUNDING);
        }
        return value.setScale(DECIMAL_SCALE, DEFAULT_ROUNDING);
    }

    private static void validateInvariants(BigDecimal allocated, BigDecimal used, BigDecimal pending) {
        if (allocated.compareTo(BigDecimal.ZERO) < 0) {
            throw new InvalidVacationBalanceException("totalDaysAllocated no puede ser negativo: " + allocated);
        }
        if (used.compareTo(BigDecimal.ZERO) < 0) {
            throw new InvalidVacationBalanceException("daysUsed no puede ser negativo: " + used);
        }
        if (pending.compareTo(BigDecimal.ZERO) < 0) {
            throw new InvalidVacationBalanceException("daysPendingApproval no puede ser negativo: " + pending);
        }
        BigDecimal committed = used.add(pending);
        if (allocated.compareTo(committed) < 0) {
            throw new InsufficientVacationBalanceException(
                    String.format("Sobregiro de vacaciones no permitido: total asignado (%s) es menor que la suma de usados (%s) y pendientes (%s)",
                            allocated, used, pending)
            );
        }
    }

    public static EmployeeVacationBalance create(
            UUID organizationId,
            UUID employeeId,
            int periodYear,
            BigDecimal initialAllocatedDays,
            String notes,
            UUID actorUserId,
            Instant now
    ) {
        Objects.requireNonNull(now, "now no puede ser nulo");
        Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");

        BigDecimal allocated = normalize(initialAllocatedDays != null ? initialAllocatedDays : BigDecimal.ZERO);
        BigDecimal zero = normalize(BigDecimal.ZERO);

        return new EmployeeVacationBalance(
                UUID.randomUUID(),
                organizationId,
                employeeId,
                periodYear,
                allocated,
                zero,
                zero,
                notes,
                actorUserId,
                actorUserId,
                now,
                now,
                0L
        );
    }

    public static EmployeeVacationBalance reconstruct(
            UUID id,
            UUID organizationId,
            UUID employeeId,
            int periodYear,
            BigDecimal totalDaysAllocated,
            BigDecimal daysUsed,
            BigDecimal daysPendingApproval,
            String notes,
            UUID createdByUserId,
            UUID updatedByUserId,
            Instant createdAt,
            Instant updatedAt,
            long lockVersion
    ) {
        return new EmployeeVacationBalance(
                id,
                organizationId,
                employeeId,
                periodYear,
                totalDaysAllocated,
                daysUsed,
                daysPendingApproval,
                notes,
                createdByUserId,
                updatedByUserId,
                createdAt,
                updatedAt,
                lockVersion
        );
    }

    public BigDecimal getAvailableDays() {
        return totalDaysAllocated.subtract(daysUsed.add(daysPendingApproval)).setScale(DECIMAL_SCALE, DEFAULT_ROUNDING);
    }

    public void allocateAdditionalDays(BigDecimal additionalDays, UUID actorUserId, Instant now) {
        Objects.requireNonNull(additionalDays, "additionalDays no puede ser nulo");
        Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        BigDecimal delta = normalize(additionalDays);
        if (delta.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidVacationBalanceException("La cantidad de días a asignar debe ser mayor a cero: " + delta);
        }

        this.totalDaysAllocated = this.totalDaysAllocated.add(delta);
        this.updatedByUserId = actorUserId;
        this.updatedAt = now;
    }

    public void adjustTotalDays(BigDecimal newTotalAllocated, String adjustmentNote, UUID actorUserId, Instant now) {
        Objects.requireNonNull(newTotalAllocated, "newTotalAllocated no puede ser nulo");
        Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        BigDecimal normalizedNew = normalize(newTotalAllocated);
        validateInvariants(normalizedNew, this.daysUsed, this.daysPendingApproval);

        this.totalDaysAllocated = normalizedNew;
        if (adjustmentNote != null && !adjustmentNote.isBlank()) {
            this.notes = adjustmentNote.trim();
        }
        this.updatedByUserId = actorUserId;
        this.updatedAt = now;
    }

    public void reserve(BigDecimal daysToReserve, UUID actorUserId, Instant now) {
        Objects.requireNonNull(daysToReserve, "daysToReserve no puede ser nulo");
        Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        BigDecimal delta = normalize(daysToReserve);
        if (delta.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidVacationBalanceException("Los días a reservar deben ser mayores a cero: " + delta);
        }

        BigDecimal available = getAvailableDays();
        if (available.compareTo(delta) < 0) {
            throw new InsufficientVacationBalanceException(
                    String.format("Saldo insuficiente para reservar en el período %d: requerido %s días, disponible %s días",
                            this.periodYear, delta, available)
            );
        }

        this.daysPendingApproval = this.daysPendingApproval.add(delta);
        validateInvariants(this.totalDaysAllocated, this.daysUsed, this.daysPendingApproval);

        this.updatedByUserId = actorUserId;
        this.updatedAt = now;
    }

    public void releaseReservation(BigDecimal daysToRelease, UUID actorUserId, Instant now) {
        Objects.requireNonNull(daysToRelease, "daysToRelease no puede ser nulo");
        Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        BigDecimal delta = normalize(daysToRelease);
        if (delta.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidVacationBalanceException("Los días a liberar deben ser mayores a cero: " + delta);
        }

        if (this.daysPendingApproval.compareTo(delta) < 0) {
            throw new InvalidVacationBalanceException(
                    String.format("No se pueden liberar %s días reservados porque solo hay %s pendientes en el período %d",
                            delta, this.daysPendingApproval, this.periodYear)
            );
        }

        this.daysPendingApproval = this.daysPendingApproval.subtract(delta);
        validateInvariants(this.totalDaysAllocated, this.daysUsed, this.daysPendingApproval);

        this.updatedByUserId = actorUserId;
        this.updatedAt = now;
    }

    public void consumeReservation(BigDecimal daysToConsume, UUID actorUserId, Instant now) {
        Objects.requireNonNull(daysToConsume, "daysToConsume no puede ser nulo");
        Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        BigDecimal delta = normalize(daysToConsume);
        if (delta.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidVacationBalanceException("Los días a consumir deben ser mayores a cero: " + delta);
        }

        if (this.daysPendingApproval.compareTo(delta) < 0) {
            throw new InvalidVacationBalanceException(
                    String.format("No se pueden consumir %s días de reserva porque solo hay %s pendientes en el período %d",
                            delta, this.daysPendingApproval, this.periodYear)
            );
        }

        this.daysPendingApproval = this.daysPendingApproval.subtract(delta);
        this.daysUsed = this.daysUsed.add(delta);
        validateInvariants(this.totalDaysAllocated, this.daysUsed, this.daysPendingApproval);

        this.updatedByUserId = actorUserId;
        this.updatedAt = now;
    }

    public void revertConsumption(BigDecimal daysToRevert, UUID actorUserId, Instant now) {
        Objects.requireNonNull(daysToRevert, "daysToRevert no puede ser nulo");
        Objects.requireNonNull(actorUserId, "actorUserId no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        BigDecimal delta = normalize(daysToRevert);
        if (delta.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidVacationBalanceException("Los días a revertir deben ser mayores a cero: " + delta);
        }

        if (this.daysUsed.compareTo(delta) < 0) {
            throw new InvalidVacationBalanceException(
                    String.format("No se pueden revertir %s días consumidos porque solo hay %s usados en el período %d",
                            delta, this.daysUsed, this.periodYear)
            );
        }

        this.daysUsed = this.daysUsed.subtract(delta);
        validateInvariants(this.totalDaysAllocated, this.daysUsed, this.daysPendingApproval);

        this.updatedByUserId = actorUserId;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getEmployeeId() { return employeeId; }
    public int getPeriodYear() { return periodYear; }
    public BigDecimal getTotalDaysAllocated() { return totalDaysAllocated; }
    public BigDecimal getDaysUsed() { return daysUsed; }
    public BigDecimal getDaysPendingApproval() { return daysPendingApproval; }
    public String getNotes() { return notes; }
    public UUID getCreatedByUserId() { return createdByUserId; }
    public UUID getUpdatedByUserId() { return updatedByUserId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public long getLockVersion() { return lockVersion; }
}
