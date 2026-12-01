package com.turnoshift.notification.application;

import com.turnoshift.notification.domain.ports.InternalNotificationRepository;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Service
public class MarkAllNotificationsAsReadUseCase {

    private final InternalNotificationRepository repository;
    private final Clock clock;

    public MarkAllNotificationsAsReadUseCase(InternalNotificationRepository repository, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    public int execute(UUID organizationId, UUID userId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        if (userId == null && employeeId == null) {
            throw new IllegalArgumentException("Debe proporcionarse userId o employeeId");
        }

        Instant now = clock.instant();
        return repository.markAllAsRead(organizationId, userId, employeeId, now);
    }

    public int execute(UUID organizationId, UUID employeeId) {
        return execute(organizationId, null, employeeId);
    }
}
