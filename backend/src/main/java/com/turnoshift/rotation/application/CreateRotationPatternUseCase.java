package com.turnoshift.rotation.application;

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
public class CreateRotationPatternUseCase {

    private final RotationPatternRepository patternRepository;

    public CreateRotationPatternUseCase(RotationPatternRepository patternRepository) {
        this.patternRepository = Objects.requireNonNull(patternRepository, "patternRepository no puede ser nulo");
    }

    @Transactional
    public RotationPattern execute(
            UUID organizationId,
            UUID siteId,
            UUID userId,
            String name,
            String description,
            int cycleLengthDays,
            List<RotationPatternDayDto> dayDtos
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(userId, "userId no puede ser nulo");
        Objects.requireNonNull(name, "name no puede ser nulo");

        UUID patternId = UUID.randomUUID();

        List<RotationPatternDay> days = (dayDtos != null)
                ? dayDtos.stream().map(RotationPatternDayDto::toDomain).toList()
                : List.of();

        RotationPattern pattern = new RotationPattern(
                patternId,
                organizationId,
                siteId,
                name,
                description,
                cycleLengthDays,
                true,
                userId,
                Instant.now(),
                Instant.now(),
                days
        );

        return patternRepository.save(pattern);
    }
}
