package com.turnoshift.rotation.application;

import com.turnoshift.rotation.domain.InvalidRotationPatternException;
import com.turnoshift.rotation.domain.RotationPattern;
import com.turnoshift.rotation.domain.RotationPatternDay;
import com.turnoshift.rotation.domain.RotationPatternRepository;
import com.turnoshift.rotation.infrastructure.web.dto.RotationPatternDayDto;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class UpdateRotationPatternUseCase {

    private final RotationPatternRepository patternRepository;

    public UpdateRotationPatternUseCase(RotationPatternRepository patternRepository) {
        this.patternRepository = Objects.requireNonNull(patternRepository, "patternRepository no puede ser nulo");
    }

    @Transactional
    public RotationPattern execute(
            UUID organizationId,
            UUID patternId,
            String name,
            String description,
            int cycleLengthDays,
            Boolean isActive,
            List<RotationPatternDayDto> dayDtos
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(patternId, "patternId no puede ser nulo");

        RotationPattern existing = patternRepository.findById(organizationId, patternId)
                .orElseThrow(() -> new InvalidRotationPatternException("Patrón de rotación no encontrado: " + patternId));

        List<RotationPatternDay> days = (dayDtos != null)
                ? dayDtos.stream().map(RotationPatternDayDto::toDomain).toList()
                : existing.days();

        RotationPattern updated = new RotationPattern(
                existing.id(),
                existing.organizationId(),
                existing.siteId(),
                name != null ? name : existing.name(),
                description != null ? description : existing.description(),
                cycleLengthDays > 0 ? cycleLengthDays : existing.cycleLengthDays(),
                isActive != null ? isActive : existing.isActive(),
                existing.createdByUserId(),
                existing.createdAt(),
                Instant.now(),
                days
        );

        patternRepository.update(updated);
        return updated;
    }
}
