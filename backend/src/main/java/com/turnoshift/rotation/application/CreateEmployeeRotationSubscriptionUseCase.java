package com.turnoshift.rotation.application;

import com.turnoshift.organization.application.SiteSecurityService;
import com.turnoshift.organization.domain.SiteAccessDeniedException;
import com.turnoshift.rotation.domain.EmployeeRotationSubscription;
import com.turnoshift.rotation.domain.EmployeeRotationSubscriptionRepository;
import com.turnoshift.rotation.domain.InvalidRotationPatternException;
import com.turnoshift.rotation.domain.PatternSiteMismatchException;
import com.turnoshift.rotation.domain.RotationPattern;
import com.turnoshift.rotation.domain.RotationPatternRepository;
import com.turnoshift.rotation.domain.RotationSubscriptionValidator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class CreateEmployeeRotationSubscriptionUseCase {

    private final EmployeeRotationSubscriptionRepository subscriptionRepository;
    private final RotationPatternRepository patternRepository;
    private final SiteSecurityService siteSecurityService;

    public CreateEmployeeRotationSubscriptionUseCase(
            EmployeeRotationSubscriptionRepository subscriptionRepository,
            RotationPatternRepository patternRepository,
            SiteSecurityService siteSecurityService
    ) {
        this.subscriptionRepository = Objects.requireNonNull(subscriptionRepository, "subscriptionRepository no puede ser nulo");
        this.patternRepository = Objects.requireNonNull(patternRepository, "patternRepository no puede ser nulo");
        this.siteSecurityService = Objects.requireNonNull(siteSecurityService, "siteSecurityService no puede ser nulo");
    }

    @Transactional
    public EmployeeRotationSubscription execute(
            UUID organizationId,
            UUID siteId,
            UUID employeeId,
            UUID patternId,
            LocalDate anchorDate,
            int phaseOffsetDays,
            LocalDate validFrom,
            LocalDate validUntil,
            UUID customPositionId,
            UUID userId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(patternId, "patternId no puede ser nulo");
        Objects.requireNonNull(anchorDate, "anchorDate no puede ser nulo");
        Objects.requireNonNull(validFrom, "validFrom no puede ser nulo");
        Objects.requireNonNull(userId, "userId no puede ser nulo");

        // Validar que el colaborador está autorizado para prestar servicios en la sede especificada
        if (!siteSecurityService.isEmployeeAuthorizedForSite(organizationId, employeeId, siteId)) {
            throw new SiteAccessDeniedException(
                    "El colaborador " + employeeId + " no está autorizado para prestar servicios en la sede " + siteId
            );
        }

        // Obtener el patrón y verificar alcance por sede
        RotationPattern pattern = patternRepository.findById(organizationId, patternId)
                .orElseThrow(() -> new InvalidRotationPatternException("Patrón de rotación no encontrado: " + patternId));

        if (pattern.siteId() != null && !pattern.siteId().equals(siteId)) {
            throw new PatternSiteMismatchException(
                    "El patrón '" + pattern.name() + "' pertenece a la sede " + pattern.siteId() +
                    " y no puede asignarse a un colaborador en la sede " + siteId + "."
            );
        }

        EmployeeRotationSubscription newSub = new EmployeeRotationSubscription(
                UUID.randomUUID(),
                organizationId,
                siteId,
                employeeId,
                patternId,
                anchorDate,
                phaseOffsetDays,
                validFrom,
                validUntil,
                customPositionId,
                true,
                userId,
                Instant.now(),
                Instant.now()
        );

        // Validar invariantes contra el patrón (desfase dentro de cycleLengthDays)
        newSub.validateAgainstPattern(pattern);

        // Comprobación transaccional: no tener otra suscripción activa con vigencia superpuesta
        List<EmployeeRotationSubscription> existingActiveSubs = subscriptionRepository.findActiveByEmployee(organizationId, employeeId);
        RotationSubscriptionValidator.validateNoOverlappingActiveSubscriptions(existingActiveSubs, newSub);

        return subscriptionRepository.save(newSub);
    }
}
