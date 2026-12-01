package com.turnoshift.absence.domain;

import com.turnoshift.absence.domain.exceptions.AbsenceRequestConflictException;
import com.turnoshift.absence.domain.exceptions.InvalidAbsenceRequestException;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public final class AbsenceRequest {

    private final UUID id;
    private final UUID organizationId;
    private final UUID employeeId;
    private final Instant startsAt;
    private final Instant endsAt;
    private final String reasonCode;
    private final String explanation;
    private AbsenceRequestStatus status;
    private UUID unavailabilityId;
    private UUID reviewedByUserId;
    private Instant reviewedAt;
    private String reviewComment;
    private Instant cancelledAt;
    private final UUID createdByUserId;
    private final Instant createdAt;
    private Instant updatedAt;
    private long lockVersion;

    private AbsenceRequest(
            UUID id,
            UUID organizationId,
            UUID employeeId,
            Instant startsAt,
            Instant endsAt,
            String reasonCode,
            String explanation,
            AbsenceRequestStatus status,
            UUID unavailabilityId,
            UUID reviewedByUserId,
            Instant reviewedAt,
            String reviewComment,
            Instant cancelledAt,
            UUID createdByUserId,
            Instant createdAt,
            Instant updatedAt,
            long lockVersion
    ) {
        this.id = Objects.requireNonNull(id, "id no puede ser nulo");
        this.organizationId = Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        this.employeeId = Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        this.startsAt = Objects.requireNonNull(startsAt, "startsAt no puede ser nulo");
        this.endsAt = Objects.requireNonNull(endsAt, "endsAt no puede ser nulo");
        this.reasonCode = Objects.requireNonNull(reasonCode, "reasonCode no puede ser nulo");
        this.explanation = explanation;
        this.status = Objects.requireNonNull(status, "status no puede ser nulo");
        this.unavailabilityId = unavailabilityId;
        this.reviewedByUserId = reviewedByUserId;
        this.reviewedAt = reviewedAt;
        this.reviewComment = reviewComment;
        this.cancelledAt = cancelledAt;
        this.createdByUserId = Objects.requireNonNull(createdByUserId, "createdByUserId no puede ser nulo");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt no puede ser nulo");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt no puede ser nulo");
        this.lockVersion = lockVersion;
    }

    public static AbsenceRequest create(
            UUID organizationId,
            UUID employeeId,
            Instant startsAt,
            Instant endsAt,
            String reasonCode,
            String explanation,
            UUID createdByUserId,
            Instant now
    ) {
        Objects.requireNonNull(startsAt, "startsAt no puede ser nulo");
        Objects.requireNonNull(endsAt, "endsAt no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        if (!endsAt.isAfter(startsAt)) {
            throw new InvalidAbsenceRequestException("La fecha de fin debe ser posterior a la fecha de inicio.");
        }

        if (!endsAt.isAfter(now)) {
            throw new InvalidAbsenceRequestException("No se puede registrar una solicitud de ausencia en un periodo ya finalizado.");
        }

        return new AbsenceRequest(
                UUID.randomUUID(),
                organizationId,
                employeeId,
                startsAt,
                endsAt,
                reasonCode.trim().toUpperCase(),
                explanation != null && !explanation.isBlank() ? explanation.trim() : null,
                AbsenceRequestStatus.PENDIENTE,
                null,
                null,
                null,
                null,
                null,
                createdByUserId,
                now,
                now,
                0L
        );
    }

    public static AbsenceRequest reconstruct(
            UUID id,
            UUID organizationId,
            UUID employeeId,
            Instant startsAt,
            Instant endsAt,
            String reasonCode,
            String explanation,
            AbsenceRequestStatus status,
            UUID unavailabilityId,
            UUID reviewedByUserId,
            Instant reviewedAt,
            String reviewComment,
            Instant cancelledAt,
            UUID createdByUserId,
            Instant createdAt,
            Instant updatedAt,
            long lockVersion
    ) {
        return new AbsenceRequest(
                id,
                organizationId,
                employeeId,
                startsAt,
                endsAt,
                reasonCode,
                explanation,
                status,
                unavailabilityId,
                reviewedByUserId,
                reviewedAt,
                reviewComment,
                cancelledAt,
                createdByUserId,
                createdAt,
                updatedAt,
                lockVersion
        );
    }

    public void cancel(Instant now) {
        Objects.requireNonNull(now, "now no puede ser nulo");
        if (this.status != AbsenceRequestStatus.PENDIENTE) {
            throw new AbsenceRequestConflictException(
                    "Solo se pueden retirar solicitudes en estado PENDIENTE. Estado actual: " + this.status
            );
        }
        this.status = AbsenceRequestStatus.CANCELADA;
        this.cancelledAt = now;
        this.updatedAt = now;
        this.lockVersion++;
    }

    public void approve(UUID reviewerUserId, String comment, UUID unavailabilityId, Instant now) {
        Objects.requireNonNull(reviewerUserId, "reviewerUserId no puede ser nulo");
        Objects.requireNonNull(unavailabilityId, "unavailabilityId no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        if (this.status != AbsenceRequestStatus.PENDIENTE) {
            throw new AbsenceRequestConflictException(
                    "Solo se pueden aprobar solicitudes en estado PENDIENTE. Estado actual: " + this.status
            );
        }
        this.status = AbsenceRequestStatus.APROBADA;
        this.reviewedByUserId = reviewerUserId;
        this.reviewedAt = now;
        this.reviewComment = comment != null && !comment.isBlank() ? comment.trim() : null;
        this.unavailabilityId = unavailabilityId;
        this.updatedAt = now;
        this.lockVersion++;
    }

    public void reject(UUID reviewerUserId, String comment, Instant now) {
        Objects.requireNonNull(reviewerUserId, "reviewerUserId no puede ser nulo");
        Objects.requireNonNull(now, "now no puede ser nulo");

        if (this.status != AbsenceRequestStatus.PENDIENTE) {
            throw new AbsenceRequestConflictException(
                    "Solo se pueden rechazar solicitudes en estado PENDIENTE. Estado actual: " + this.status
            );
        }
        this.status = AbsenceRequestStatus.RECHAZADA;
        this.reviewedByUserId = reviewerUserId;
        this.reviewedAt = now;
        this.reviewComment = comment != null && !comment.isBlank() ? comment.trim() : null;
        this.updatedAt = now;
        this.lockVersion++;
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getEmployeeId() { return employeeId; }
    public Instant getStartsAt() { return startsAt; }
    public Instant getEndsAt() { return endsAt; }
    public String getReasonCode() { return reasonCode; }
    public String getExplanation() { return explanation; }
    public AbsenceRequestStatus getStatus() { return status; }
    public UUID getUnavailabilityId() { return unavailabilityId; }
    public UUID getReviewedByUserId() { return reviewedByUserId; }
    public Instant getReviewedAt() { return reviewedAt; }
    public String getReviewComment() { return reviewComment; }
    public Instant getCancelledAt() { return cancelledAt; }
    public UUID getCreatedByUserId() { return createdByUserId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public long getLockVersion() { return lockVersion; }
}
