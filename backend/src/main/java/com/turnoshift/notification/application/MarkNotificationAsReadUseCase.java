package com.turnoshift.notification.application;

import com.turnoshift.notification.domain.InternalNotification;
import com.turnoshift.notification.domain.ports.InternalNotificationRepository;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class MarkNotificationAsReadUseCase {

    private final InternalNotificationRepository repository;
    private final Clock clock;

    public MarkNotificationAsReadUseCase(InternalNotificationRepository repository, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    public Optional<InternalNotification> execute(UUID organizationId, UUID userId, UUID employeeId, UUID notificationId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(notificationId, "notificationId no puede ser nulo");
        if (userId == null && employeeId == null) {
            throw new IllegalArgumentException("Debe proporcionarse userId o employeeId");
        }

        Instant now = clock.instant();
        repository.markAsRead(organizationId, userId, employeeId, notificationId, now);
        return repository.findById(organizationId, userId, employeeId, notificationId);
    }

    public Optional<InternalNotification> execute(UUID organizationId, UUID employeeId, UUID notificationId) {
        return execute(organizationId, null, employeeId, notificationId);
    }
}
