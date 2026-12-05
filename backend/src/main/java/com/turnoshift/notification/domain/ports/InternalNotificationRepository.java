package com.turnoshift.notification.domain.ports;

import com.turnoshift.notification.domain.InternalNotification;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Puerto de persistencia para notificaciones internas de colaboradores, supervisores y administradores.
 */
public interface InternalNotificationRepository {

    void saveAllIdempotent(List<InternalNotification> notifications);

    default List<InternalNotification> findByRecipient(UUID organizationId, UUID userId, UUID employeeId, boolean unreadOnly) {
        return findByRecipient(organizationId, employeeId, unreadOnly);
    }

    default List<InternalNotification> findPageByRecipient(UUID organizationId, UUID userId, UUID employeeId, boolean unreadOnly, int offset, int limit) {
        List<InternalNotification> all = findByRecipient(organizationId, userId, employeeId, unreadOnly);
        int from = Math.min(offset, all.size());
        return all.subList(from, Math.min(from + limit, all.size()));
    }

    default int countUnread(UUID organizationId, UUID userId, UUID employeeId) {
        return countUnread(organizationId, employeeId);
    }

    default boolean markAsRead(UUID organizationId, UUID userId, UUID employeeId, UUID notificationId, Instant readAt) {
        return markAsRead(organizationId, employeeId, notificationId, readAt);
    }

    default int markAllAsRead(UUID organizationId, UUID userId, UUID employeeId, Instant readAt) {
        return markAllAsRead(organizationId, employeeId, readAt);
    }

    default Optional<InternalNotification> findById(UUID organizationId, UUID userId, UUID employeeId, UUID notificationId) {
        return findById(organizationId, employeeId, notificationId);
    }

    default List<ReviewerRecipient> findActiveReviewers(UUID organizationId) {
        return List.of();
    }

    record ReviewerRecipient(UUID userId, UUID employeeId, String roleCode, String displayName) {}

    default List<InternalNotification> findByRecipient(UUID organizationId, UUID employeeId, boolean unreadOnly) {
        return findByRecipient(organizationId, null, employeeId, unreadOnly);
    }

    default int countUnread(UUID organizationId, UUID employeeId) {
        return countUnread(organizationId, null, employeeId);
    }

    default boolean markAsRead(UUID organizationId, UUID employeeId, UUID notificationId, Instant readAt) {
        return markAsRead(organizationId, null, employeeId, notificationId, readAt);
    }

    default int markAllAsRead(UUID organizationId, UUID employeeId, Instant readAt) {
        return markAllAsRead(organizationId, null, employeeId, readAt);
    }

    default Optional<InternalNotification> findById(UUID organizationId, UUID employeeId, UUID notificationId) {
        return findById(organizationId, null, employeeId, notificationId);
    }
}
