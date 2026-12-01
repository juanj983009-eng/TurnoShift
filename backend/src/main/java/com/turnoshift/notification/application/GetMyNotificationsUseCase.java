package com.turnoshift.notification.application;

import com.turnoshift.notification.domain.InternalNotification;
import com.turnoshift.notification.domain.ports.InternalNotificationRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class GetMyNotificationsUseCase {

    private final InternalNotificationRepository repository;

    public GetMyNotificationsUseCase(InternalNotificationRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    public Result execute(UUID organizationId, UUID userId, UUID employeeId, boolean unreadOnly) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        if (userId == null && employeeId == null) {
            throw new IllegalArgumentException("Debe proporcionarse userId o employeeId");
        }

        List<InternalNotification> items = repository.findByRecipient(organizationId, userId, employeeId, unreadOnly);
        int unreadCount = repository.countUnread(organizationId, userId, employeeId);
        return new Result(items, unreadCount);
    }

    public Result execute(UUID organizationId, UUID employeeId, boolean unreadOnly) {
        return execute(organizationId, null, employeeId, unreadOnly);
    }

    public record Result(List<InternalNotification> items, int unreadCount) {}
}
