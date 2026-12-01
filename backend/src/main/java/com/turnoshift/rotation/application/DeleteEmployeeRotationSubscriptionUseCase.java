package com.turnoshift.rotation.application;

import com.turnoshift.rotation.domain.EmployeeRotationSubscription;
import com.turnoshift.rotation.domain.EmployeeRotationSubscriptionRepository;
import com.turnoshift.rotation.domain.InvalidRotationSubscriptionException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

@Service
public class DeleteEmployeeRotationSubscriptionUseCase {

    private final EmployeeRotationSubscriptionRepository subscriptionRepository;

    public DeleteEmployeeRotationSubscriptionUseCase(EmployeeRotationSubscriptionRepository subscriptionRepository) {
        this.subscriptionRepository = Objects.requireNonNull(subscriptionRepository, "subscriptionRepository no puede ser nulo");
    }

    @Transactional
    public void execute(UUID organizationId, UUID subscriptionId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(subscriptionId, "subscriptionId no puede ser nulo");

        EmployeeRotationSubscription existing = subscriptionRepository.findById(organizationId, subscriptionId)
                .orElseThrow(() -> new InvalidRotationSubscriptionException("Suscripción no encontrada: " + subscriptionId));

        subscriptionRepository.delete(organizationId, existing.id());
    }
}
