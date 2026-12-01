package com.turnoshift.rotation.application;

import com.turnoshift.rotation.domain.InvalidRotationPatternException;
import com.turnoshift.rotation.domain.RotationPattern;
import com.turnoshift.rotation.domain.RotationPatternRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

@Service
public class DeleteRotationPatternUseCase {

    private final RotationPatternRepository patternRepository;

    public DeleteRotationPatternUseCase(RotationPatternRepository patternRepository) {
        this.patternRepository = Objects.requireNonNull(patternRepository, "patternRepository no puede ser nulo");
    }

    @Transactional
    public void execute(UUID organizationId, UUID patternId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(patternId, "patternId no puede ser nulo");

        RotationPattern existing = patternRepository.findById(organizationId, patternId)
                .orElseThrow(() -> new InvalidRotationPatternException("Patrón de rotación no encontrado: " + patternId));

        patternRepository.delete(organizationId, existing.id());
    }
}
