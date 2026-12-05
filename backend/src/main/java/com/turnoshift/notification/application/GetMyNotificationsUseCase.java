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

    public PageResult executePage(UUID organizationId, UUID userId, UUID employeeId, boolean unreadOnly, int page, int size) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        if (userId == null && employeeId == null) throw new IllegalArgumentException("Debe proporcionarse userId o employeeId");
        if (page < 0 || page > 10000 || size < 1 || size > 100) throw new IllegalArgumentException("Paginación inválida");
        List<InternalNotification> items = repository.findPageByRecipient(organizationId, userId, employeeId, unreadOnly, page * size, size + 1);
        boolean hasMore = items.size() > size;
        return new PageResult(hasMore ? items.subList(0, size) : items, repository.countUnread(organizationId, userId, employeeId), hasMore);
    }

    public record PageResult(List<InternalNotification> items, int unreadCount, boolean hasMore) {}

    public Result execute(UUID organizationId, UUID employeeId, boolean unreadOnly) {
        return execute(organizationId, null, employeeId, unreadOnly);
    }

    public record Result(List<InternalNotification> items, int unreadCount) {}
}
