package com.turnoshift.rotation.application;

import com.turnoshift.organization.application.SiteSecurityService;
import com.turnoshift.organization.domain.SiteAccessDeniedException;
import com.turnoshift.rotation.domain.EmployeeRotationSubscription;
import com.turnoshift.rotation.domain.EmployeeRotationSubscriptionRepository;
import com.turnoshift.rotation.domain.InvalidRotationPatternException;
import com.turnoshift.rotation.domain.OverlappingRotationSubscriptionException;
import com.turnoshift.rotation.domain.PatternSiteMismatchException;
import com.turnoshift.rotation.domain.RotationPattern;
import com.turnoshift.rotation.domain.RotationPatternDay;
import com.turnoshift.rotation.domain.RotationPatternRepository;
import com.turnoshift.rotation.infrastructure.web.dto.RotationPatternDayDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@DisplayName("Pruebas Unitarias: Casos de Uso del Catálogo de Rotación y Suscripciones")
class RotationCatalogAndSubscriptionUseCaseTest {

    private RotationPatternRepository patternRepository;
    private EmployeeRotationSubscriptionRepository subscriptionRepository;
    private SiteSecurityService siteSecurityService;

    private CreateRotationPatternUseCase createPatternUseCase;
    private CreateEmployeeRotationSubscriptionUseCase createSubscriptionUseCase;

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteA = UUID.randomUUID();
    private final UUID siteB = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID empId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        patternRepository = Mockito.mock(RotationPatternRepository.class);
        subscriptionRepository = Mockito.mock(EmployeeRotationSubscriptionRepository.class);
        siteSecurityService = Mockito.mock(SiteSecurityService.class);

        createPatternUseCase = new CreateRotationPatternUseCase(patternRepository);
        createSubscriptionUseCase = new CreateEmployeeRotationSubscriptionUseCase(
                subscriptionRepository,
                patternRepository,
                siteSecurityService
        );

        when(patternRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(subscriptionRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    @DisplayName("CreateRotationPatternUseCase valida y persiste un patrón 5x2")
    void testCreateRotationPatternSuccess() {
        List<RotationPatternDayDto> dayDtos = new ArrayList<>();
        // 5 días de trabajo
        for (int i = 0; i < 5; i++) {
            dayDtos.add(new RotationPatternDayDto(
                    UUID.randomUUID(), i, true, LocalTime.of(8, 0), 0, LocalTime.of(16, 0), 480, null, List.of()
            ));
        }
        // 2 días de descanso
        for (int i = 5; i < 7; i++) {
            dayDtos.add(new RotationPatternDayDto(
                    UUID.randomUUID(), i, false, null, 0, null, 0, null, List.of()
            ));
        }

        RotationPattern pattern = createPatternUseCase.execute(
                orgId, siteA, userId, "Turno 5x2 Diurno", "Lunes a viernes 8h", 7, dayDtos
        );

        assertThat(pattern).isNotNull();
        assertThat(pattern.name()).isEqualTo("Turno 5x2 Diurno");
        assertThat(pattern.cycleLengthDays()).isEqualTo(7);
        assertThat(pattern.days()).hasSize(7);
    }

    @Test
    @DisplayName("CreateRotationPatternUseCase rechaza patrón si los días no son consecutivos 0..N-1")
    void testCreateRotationPatternRejectsNonConsecutiveDays() {
        List<RotationPatternDayDto> dayDtos = List.of(
                new RotationPatternDayDto(UUID.randomUUID(), 0, true, LocalTime.of(8, 0), 0, LocalTime.of(16, 0), 480, null, List.of()),
                new RotationPatternDayDto(UUID.randomUUID(), 2, false, null, 0, null, 0, null, List.of()) // falta índice 1 (longitud 2)
        );

        assertThatThrownBy(() -> createPatternUseCase.execute(
                orgId, siteA, userId, "Patrón Roto", null, 2, dayDtos
        )).isInstanceOf(InvalidRotationPatternException.class)
          .hasMessageContaining("consecutivos");
    }

    @Test
    @DisplayName("CreateEmployeeRotationSubscriptionUseCase rechaza si colaborador no está autorizado en la sede")
    void testCreateSubscriptionRejectsUnauthorizedEmployee() {
        when(siteSecurityService.isEmployeeAuthorizedForSite(orgId, empId, siteA)).thenReturn(false);

        assertThatThrownBy(() -> createSubscriptionUseCase.execute(
                orgId, siteA, empId, UUID.randomUUID(), LocalDate.of(2026, 11, 16), 0,
                LocalDate.of(2026, 11, 16), null, null, userId
        )).isInstanceOf(SiteAccessDeniedException.class)
          .hasMessageContaining("no está autorizado para prestar servicios en la sede");
    }

    @Test
    @DisplayName("CreateEmployeeRotationSubscriptionUseCase rechaza si patrón de sede no coincide con suscripción de sede")
    void testCreateSubscriptionRejectsPatternSiteMismatch() {
        UUID patternId = UUID.randomUUID();
        RotationPattern siteBPattern = new RotationPattern(
                patternId, orgId, siteB, "Patrón Sede B", null, 1, true, userId, null, null,
                List.of(new RotationPatternDay(UUID.randomUUID(), 0, false, null, 0, null, 0, null, List.of()))
        );

        when(siteSecurityService.isEmployeeAuthorizedForSite(orgId, empId, siteA)).thenReturn(true);
        when(patternRepository.findById(orgId, patternId)).thenReturn(Optional.of(siteBPattern));

        assertThatThrownBy(() -> createSubscriptionUseCase.execute(
                orgId, siteA, empId, patternId, LocalDate.of(2026, 11, 16), 0,
                LocalDate.of(2026, 11, 16), null, null, userId
        )).isInstanceOf(PatternSiteMismatchException.class)
          .hasMessageContaining("no puede asignarse a un colaborador en la sede");
    }

    @Test
    @DisplayName("CreateEmployeeRotationSubscriptionUseCase rechaza suscripción activa superpuesta en la misma organización")
    void testCreateSubscriptionRejectsOverlappingActiveSubscription() {
        UUID patternId = UUID.randomUUID();
        RotationPattern pattern = new RotationPattern(
                patternId, orgId, siteA, "Patrón Sede A", null, 7, true, userId, null, null,
                List.of(
                        new RotationPatternDay(UUID.randomUUID(), 0, true, LocalTime.of(8, 0), 0, LocalTime.of(16, 0), 480, null, List.of()),
                        new RotationPatternDay(UUID.randomUUID(), 1, true, LocalTime.of(8, 0), 0, LocalTime.of(16, 0), 480, null, List.of()),
                        new RotationPatternDay(UUID.randomUUID(), 2, true, LocalTime.of(8, 0), 0, LocalTime.of(16, 0), 480, null, List.of()),
                        new RotationPatternDay(UUID.randomUUID(), 3, true, LocalTime.of(8, 0), 0, LocalTime.of(16, 0), 480, null, List.of()),
                        new RotationPatternDay(UUID.randomUUID(), 4, true, LocalTime.of(8, 0), 0, LocalTime.of(16, 0), 480, null, List.of()),
                        new RotationPatternDay(UUID.randomUUID(), 5, false, null, 0, null, 0, null, List.of()),
                        new RotationPatternDay(UUID.randomUUID(), 6, false, null, 0, null, 0, null, List.of())
                )
        );

        EmployeeRotationSubscription existingActive = new EmployeeRotationSubscription(
                UUID.randomUUID(), orgId, siteA, empId, patternId,
                LocalDate.of(2026, 1, 1), 0, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31),
                null, true, userId, null, null
        );

        when(siteSecurityService.isEmployeeAuthorizedForSite(orgId, empId, siteA)).thenReturn(true);
        when(patternRepository.findById(orgId, patternId)).thenReturn(Optional.of(pattern));
        when(subscriptionRepository.findActiveByEmployee(orgId, empId)).thenReturn(List.of(existingActive));

        // Intento de crear otra suscripción para el mismo colaborador que empieza en noviembre de 2026 (dentro del rango activo)
        assertThatThrownBy(() -> createSubscriptionUseCase.execute(
                orgId, siteA, empId, patternId, LocalDate.of(2026, 11, 16), 0,
                LocalDate.of(2026, 11, 1), LocalDate.of(2027, 2, 28), null, userId
        )).isInstanceOf(OverlappingRotationSubscriptionException.class)
          .hasMessageContaining("ya cuenta con una suscripción activa");
    }
}
