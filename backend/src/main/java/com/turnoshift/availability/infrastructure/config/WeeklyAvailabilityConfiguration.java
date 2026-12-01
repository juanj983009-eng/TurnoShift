package com.turnoshift.availability.infrastructure.config;

import com.turnoshift.availability.application.GetWeeklyAvailabilityUseCase;
import com.turnoshift.availability.application.UpdateWeeklyAvailabilityUseCase;
import com.turnoshift.availability.domain.WeeklyAvailabilityRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class WeeklyAvailabilityConfiguration {

    @Bean
    public GetWeeklyAvailabilityUseCase getWeeklyAvailabilityUseCase(WeeklyAvailabilityRepository repository) {
        return new GetWeeklyAvailabilityUseCase(repository);
    }

    @Bean
    public UpdateWeeklyAvailabilityUseCase updateWeeklyAvailabilityUseCase(WeeklyAvailabilityRepository repository) {
        return new UpdateWeeklyAvailabilityUseCase(repository);
    }
}
