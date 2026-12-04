package com.turnoshift.swap.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Agregado raíz de solicitud de intercambio de turnos (I4 / MVP-07).
 * Encapsula invariantes de negocio, restricciones de participantes y transiciones de estado.
 */
public class SwapRequest {

    private final UUID id;
    private final UUID organizationId;
    private final UUID requesterUserId;
    private final UUID recipientUserId;
    private final UUID sourceScheduleId;
    private final UUID sourcePublicationId;
    private final UUID sourceAssignmentId;
    private final UUID sourceRevisionId;
    private final UUID targetScheduleId;
    private final UUID targetPublicationId;
    private final UUID targetAssignmentId;
    private final UUID targetRevisionId;
    private final SwapStatus status;
    private final Instant expiresAt;
    private final Instant resolvedAt;
    private final String resolutionCode;
    private final String resolutionNote;
    private final UUID appliedChangeSetId;
    private final long lockVersion;
    private final Instant createdAt;
    private final Instant updatedAt;

    public SwapRequest(
            UUID id,
            UUID organizationId,
            UUID requesterUserId,
            UUID recipientUserId,
            UUID sourceScheduleId,
            UUID sourcePublicationId,
            UUID sourceAssignmentId,
            UUID sourceRevisionId,
            UUID targetScheduleId,
            UUID targetPublicationId,
            UUID targetAssignmentId,
            UUID targetRevisionId,
            SwapStatus status,
            Instant expiresAt,
            Instant resolvedAt,
            String resolutionCode,
            String resolutionNote,
            UUID appliedChangeSetId,
            long lockVersion,
            Instant createdAt,
            Instant updatedAt
    ) {
        this.id = Objects.requireNonNull(id, "id no puede ser nulo");
        this.organizationId = Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        this.requesterUserId = Objects.requireNonNull(requesterUserId, "requesterUserId no puede ser nulo");
        this.recipientUserId = Objects.requireNonNull(recipientUserId, "recipientUserId no puede ser nulo");
        this.sourceScheduleId = Objects.requireNonNull(sourceScheduleId, "sourceScheduleId no puede ser nulo");
        this.sourcePublicationId = Objects.requireNonNull(sourcePublicationId, "sourcePublicationId no puede ser nulo");
        this.sourceAssignmentId = Objects.requireNonNull(sourceAssignmentId, "sourceAssignmentId no puede ser nulo");
        this.sourceRevisionId = Objects.requireNonNull(sourceRevisionId, "sourceRevisionId no puede ser nulo");
        this.targetScheduleId = Objects.requireNonNull(targetScheduleId, "targetScheduleId no puede ser nulo");
        this.targetPublicationId = Objects.requireNonNull(targetPublicationId, "targetPublicationId no puede ser nulo");
        this.targetAssignmentId = Objects.requireNonNull(targetAssignmentId, "targetAssignmentId no puede ser nulo");
        this.targetRevisionId = Objects.requireNonNull(targetRevisionId, "targetRevisionId no puede ser nulo");
        this.status = Objects.requireNonNull(status, "status no puede ser nulo");
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt no puede ser nulo");
        this.resolvedAt = resolvedAt;
        this.resolutionCode = resolutionCode;
        this.resolutionNote = resolutionNote;
        this.appliedChangeSetId = appliedChangeSetId;
        this.lockVersion = lockVersion;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt no puede ser nulo");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt no puede ser nulo");

        if (requesterUserId.equals(recipientUserId)) {
            throw new SwapConflictException("El solicitante y el destinatario deben ser usuarios distintos (RN-034)");
        }
        if (sourceAssignmentId.equals(targetAssignmentId)) {
            throw new SwapConflictException("Las asignaciones a permutar deben ser distintas (RN-036)");
        }
    }

    public UUID id() { return id; }
    public UUID organizationId() { return organizationId; }
    public UUID requesterUserId() { return requesterUserId; }
    public UUID recipientUserId() { return recipientUserId; }
    public UUID sourceScheduleId() { return sourceScheduleId; }
    public UUID sourcePublicationId() { return sourcePublicationId; }
    public UUID sourceAssignmentId() { return sourceAssignmentId; }
    public UUID sourceRevisionId() { return sourceRevisionId; }
    public UUID targetScheduleId() { return targetScheduleId; }
    public UUID targetPublicationId() { return targetPublicationId; }
    public UUID targetAssignmentId() { return targetAssignmentId; }
    public UUID targetRevisionId() { return targetRevisionId; }
    public SwapStatus status() { return status; }
    public Instant expiresAt() { return expiresAt; }
    public Instant resolvedAt() { return resolvedAt; }
    public String resolutionCode() { return resolutionCode; }
    public String resolutionNote() { return resolutionNote; }
    public UUID appliedChangeSetId() { return appliedChangeSetId; }
    public long lockVersion() { return lockVersion; }
    public Instant createdAt() { return createdAt; }
    public Instant updatedAt() { return updatedAt; }

    public boolean isParticipant(UUID userId) {
        return requesterUserId.equals(userId) || recipientUserId.equals(userId);
    }

    public boolean isExpired(Instant now) {
        return !now.isBefore(expiresAt);
    }

    public List<SwapAction> computeAvailableActions(UUID currentUserId, String userRole) {
        return computeAvailableActions(currentUserId, userRole, Instant.now());
    }

    public List<SwapAction> computeAvailableActions(UUID currentUserId, String userRole, Instant now) {
        if (status.isTerminal() || (status.isPending() && isExpired(now))) {
            return List.of();
        }

        List<SwapAction> actions = new ArrayList<>();
        boolean isRequester = requesterUserId.equals(currentUserId);
        boolean isRecipient = recipientUserId.equals(currentUserId);
        boolean isSupervisorOrAdmin = "SUPERVISOR".equalsIgnoreCase(userRole) || "ADMINISTRADOR".equalsIgnoreCase(userRole);

        if (status == SwapStatus.PENDIENTE_COMPANERO) {
            if (isRecipient) {
                actions.add(SwapAction.ACCEPT);
                actions.add(SwapAction.REJECT);
            }
            if (isRequester) {
                actions.add(SwapAction.CANCEL);
            }
        } else if (status == SwapStatus.PENDIENTE_SUPERVISOR) {
            if (isSupervisorOrAdmin && !isRequester && !isRecipient) {
                actions.add(SwapAction.APPROVE_PREVIEW);
                actions.add(SwapAction.APPROVE);
                actions.add(SwapAction.REJECT);
            }
            if (isRequester) {
                actions.add(SwapAction.CANCEL);
            }
        }

        return Collections.unmodifiableList(actions);
    }

    public SwapRequest accept(UUID actorUserId, Instant now) {
        if (status != SwapStatus.PENDIENTE_COMPANERO) {
            throw new InvalidSwapActionException("Solo se pueden aceptar solicitudes en estado PENDIENTE_COMPANERO");
        }
        if (!recipientUserId.equals(actorUserId)) {
            throw new InvalidSwapActionException("Solo el destinatario puede aceptar la solicitud de intercambio");
        }
        if (isExpired(now)) {
            throw new SwapExpiredException("La solicitud ha vencido porque uno de los turnos ya ha iniciado");
        }

        return new SwapRequest(
                id, organizationId, requesterUserId, recipientUserId,
                sourceScheduleId, sourcePublicationId, sourceAssignmentId, sourceRevisionId,
                targetScheduleId, targetPublicationId, targetAssignmentId, targetRevisionId,
                SwapStatus.PENDIENTE_SUPERVISOR, expiresAt, null, null, null, null,
                lockVersion + 1, createdAt, now
        );
    }

    public SwapRequest reject(UUID actorUserId, boolean isIndependentSupervisor, String reason, Instant now) {
        if (!status.isPending()) {
            throw new InvalidSwapActionException("Solo se pueden rechazar solicitudes en estado pendiente");
        }
        if (isExpired(now)) {
            throw new SwapExpiredException("La solicitud ha vencido porque uno de los turnos ya ha iniciado");
        }

        if (status == SwapStatus.PENDIENTE_COMPANERO) {
            if (!recipientUserId.equals(actorUserId)) {
                throw new InvalidSwapActionException("En estado PENDIENTE_COMPANERO, solo el destinatario puede rechazar la solicitud");
            }
        } else if (status == SwapStatus.PENDIENTE_SUPERVISOR) {
            if (isParticipant(actorUserId)) {
                throw new SwapSelfApprovalException("Un participante no puede resolver como supervisor su propia solicitud (RN-039)");
            }
            if (!isIndependentSupervisor) {
                throw new InvalidSwapActionException("Se requiere rol de SUPERVISOR o ADMINISTRADOR para rechazar en revisión");
            }
            if (reason == null || reason.isBlank()) {
                throw new InvalidSwapActionException("Se requiere un motivo obligatorio para el rechazo por parte del supervisor");
            }
        }

        return new SwapRequest(
                id, organizationId, requesterUserId, recipientUserId,
                sourceScheduleId, sourcePublicationId, sourceAssignmentId, sourceRevisionId,
                targetScheduleId, targetPublicationId, targetAssignmentId, targetRevisionId,
                SwapStatus.RECHAZADA, expiresAt, now, "REJECTED", reason, null,
                lockVersion + 1, createdAt, now
        );
    }

    public SwapRequest cancel(UUID actorUserId, String reason, Instant now) {
        if (!status.isPending()) {
            throw new InvalidSwapActionException("Solo se pueden cancelar solicitudes en estado pendiente");
        }
        if (!requesterUserId.equals(actorUserId)) {
            throw new InvalidSwapActionException("Solo el solicitante original puede cancelar la solicitud de intercambio");
        }

        return new SwapRequest(
                id, organizationId, requesterUserId, recipientUserId,
                sourceScheduleId, sourcePublicationId, sourceAssignmentId, sourceRevisionId,
                targetScheduleId, targetPublicationId, targetAssignmentId, targetRevisionId,
                SwapStatus.CANCELADA, expiresAt, now, "CANCELLED", reason, null,
                lockVersion + 1, createdAt, now
        );
    }

    public SwapRequest approve(UUID approverUserId, UUID changeSetId, Instant now) {
        if (status != SwapStatus.PENDIENTE_SUPERVISOR) {
            throw new InvalidSwapActionException("Solo se pueden aprobar solicitudes en estado PENDIENTE_SUPERVISOR");
        }
        if (isParticipant(approverUserId)) {
            throw new SwapSelfApprovalException("El aprobador no puede ser ninguno de los participantes del intercambio (RN-039)");
        }
        if (isExpired(now)) {
            throw new SwapExpiredException("La solicitud ha vencido porque uno de los turnos ya ha iniciado");
        }
        Objects.requireNonNull(changeSetId, "changeSetId no puede ser nulo al aprobar");

        return new SwapRequest(
                id, organizationId, requesterUserId, recipientUserId,
                sourceScheduleId, sourcePublicationId, sourceAssignmentId, sourceRevisionId,
                targetScheduleId, targetPublicationId, targetAssignmentId, targetRevisionId,
                SwapStatus.APROBADA, expiresAt, now, "APPROVED", null, changeSetId,
                lockVersion + 1, createdAt, now
        );
    }

    public SwapRequest expire(Instant now) {
        if (!status.isPending()) {
            return this;
        }

        return new SwapRequest(
                id, organizationId, requesterUserId, recipientUserId,
                sourceScheduleId, sourcePublicationId, sourceAssignmentId, sourceRevisionId,
                targetScheduleId, targetPublicationId, targetAssignmentId, targetRevisionId,
                SwapStatus.VENCIDA, expiresAt, now, "EXPIRED", "Uno de los turnos ha comenzado sin resolución final", null,
                lockVersion + 1, createdAt, now
        );
    }

    public SwapRequest invalidate(String reason, Instant now) {
        if (!status.isPending()) {
            return this;
        }

        return new SwapRequest(
                id, organizationId, requesterUserId, recipientUserId,
                sourceScheduleId, sourcePublicationId, sourceAssignmentId, sourceRevisionId,
                targetScheduleId, targetPublicationId, targetAssignmentId, targetRevisionId,
                SwapStatus.INVALIDADA, expiresAt, now, "INVALIDATED", reason, null,
                lockVersion + 1, createdAt, now
        );
    }
}
