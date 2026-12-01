package com.turnoshift.rotation.application;

import com.turnoshift.rotation.domain.EmployeeRotationSubscription;
import com.turnoshift.rotation.domain.EmployeeRotationSubscriptionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class GetEmployeeRotationSubscriptionsUseCase {

    private final EmployeeRotationSubscriptionRepository subscriptionRepository;

    public GetEmployeeRotationSubscriptionsUseCase(EmployeeRotationSubscriptionRepository subscriptionRepository) {
        this.subscriptionRepository = Objects.requireNonNull(subscriptionRepository, "subscriptionRepository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public List<EmployeeRotationSubscription> execute(UUID organizationId, UUID siteId, boolean activeOnly) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        return subscriptionRepository.findBySite(organizationId, siteId, activeOnly);
    }

    @Transactional(readOnly = true)
    public List<EmployeeRotationSubscription> executeByEmployee(UUID organizationId, UUID employeeId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        return subscriptionRepository.findActiveByEmployee(organizationId, employeeId);
    }
}
