package com.turnoshift.rotation.application;

import com.turnoshift.rotation.domain.RotationPattern;
import com.turnoshift.rotation.domain.RotationPatternRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class GetRotationPatternsUseCase {

    private final RotationPatternRepository patternRepository;

    public GetRotationPatternsUseCase(RotationPatternRepository patternRepository) {
        this.patternRepository = Objects.requireNonNull(patternRepository, "patternRepository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public List<RotationPattern> execute(UUID organizationId, UUID siteId, boolean activeOnly) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        return patternRepository.findByOrganization(organizationId, siteId, activeOnly);
    }
}
