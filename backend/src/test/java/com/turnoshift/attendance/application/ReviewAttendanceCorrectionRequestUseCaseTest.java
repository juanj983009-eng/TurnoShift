package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceCorrectionRequest;
import com.turnoshift.attendance.domain.AttendanceCorrectionRequestStatus;
import com.turnoshift.attendance.domain.AttendanceCorrectionTargetField;
import com.turnoshift.attendance.domain.exceptions.AttendanceCorrectionRequestConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceCorrectionRequestNotFoundException;
import com.turnoshift.attendance.domain.ports.AttendanceCorrectionRequestRepository;
import com.turnoshift.notification.domain.InternalNotification;
import com.turnoshift.notification.domain.NotificationType;
import com.turnoshift.notification.domain.ports.InternalNotificationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Unit: ReviewAttendanceCorrectionRequestUseCase - Transición de Estados y Regla de No Mutación de Jornada")
class ReviewAttendanceCorrectionRequestUseCaseTest {

    @Mock
    private AttendanceCorrectionRequestRepository repository;

    @Mock
    private InternalNotificationRepository notificationRepository;

    private ReviewAttendanceCorrectionRequestUseCase useCase;

    private final UUID orgId = UUID.randomUUID();
    private final UUID reqId = UUID.randomUUID();
    private final UUID empId = UUID.randomUUID();
    private final UUID recordId = UUID.randomUUID();
    private final UUID reviewerId = UUID.randomUUID();
    private final UUID creatorId = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-11-08T10:00:00Z");

    @BeforeEach
    void setUp() {
        useCase = new ReviewAttendanceCorrectionRequestUseCase(
                repository,
                notificationRepository,
                Clock.fixed(now, ZoneId.of("UTC"))
        );
    }

    @Test
    @DisplayName("Marca exitosamente como REVISADA una solicitud pendiente")
    void review_asReviewed_success() {
        AttendanceCorrectionRequest pending = AttendanceCorrectionRequest.createPending(
                reqId, orgId, empId, recordId, AttendanceCorrectionTargetField.ENTRADA, null, "Olvido", creatorId, now.minusSeconds(3600)
        );
        when(repository.findByIdWithLock(orgId, reqId)).thenReturn(Optional.of(pending));
        when(repository.save(any(AttendanceCorrectionRequest.class))).thenAnswer(i -> i.getArgument(0));

        AttendanceCorrectionRequest reviewed = useCase.execute(orgId, reqId, reviewerId, true, "Verificado con supervisor de turno");

        assertThat(reviewed.status()).isEqualTo(AttendanceCorrectionRequestStatus.REVISADA);
        assertThat(reviewed.reviewedByUserId()).isEqualTo(reviewerId);
        assertThat(reviewed.reviewedAt()).isEqualTo(now);
        assertThat(reviewed.reviewComment()).isEqualTo("Verificado con supervisor de turno");
        assertThat(reviewed.lockVersion()).isEqualTo(1L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<InternalNotification>> captor = ArgumentCaptor.forClass(List.class);
        verify(notificationRepository).saveAllIdempotent(captor.capture());
        List<InternalNotification> captured = captor.getValue();
        assertThat(captured).hasSize(1);
        InternalNotification notif = captured.get(0);
        assertThat(notif.organizationId()).isEqualTo(orgId);
        assertThat(notif.recipientEmployeeId()).isEqualTo(empId);
        assertThat(notif.type()).isEqualTo(NotificationType.SOLICITUD_CORRECCION_ASISTENCIA_REVISADA);
        assertThat(notif.referenceId()).isEqualTo(reqId);
        assertThat(notif.title()).isEqualTo("Solicitud de revisión revisada");
        assertThat(notif.message()).contains("entrada");
        assertThat(notif.message()).doesNotContain("Olvido");
        assertThat(notif.message()).doesNotContain("Verificado con supervisor de turno");
    }

    @Test
    @DisplayName("Marca exitosamente como RECHAZADA una solicitud pendiente")
    void review_asRejected_success() {
        AttendanceCorrectionRequest pending = AttendanceCorrectionRequest.createPending(
                reqId, orgId, empId, recordId, AttendanceCorrectionTargetField.SALIDA, null, "Error", creatorId, now.minusSeconds(3600)
        );
        when(repository.findByIdWithLock(orgId, reqId)).thenReturn(Optional.of(pending));
        when(repository.save(any(AttendanceCorrectionRequest.class))).thenAnswer(i -> i.getArgument(0));

        AttendanceCorrectionRequest rejected = useCase.execute(orgId, reqId, reviewerId, false, "No concuerda con acceso");

        assertThat(rejected.status()).isEqualTo(AttendanceCorrectionRequestStatus.RECHAZADA);
        assertThat(rejected.reviewedByUserId()).isEqualTo(reviewerId);
        assertThat(rejected.reviewedAt()).isEqualTo(now);
        assertThat(rejected.reviewComment()).isEqualTo("No concuerda con acceso");
        assertThat(rejected.lockVersion()).isEqualTo(1L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<InternalNotification>> captor = ArgumentCaptor.forClass(List.class);
        verify(notificationRepository).saveAllIdempotent(captor.capture());
        List<InternalNotification> captured = captor.getValue();
        assertThat(captured).hasSize(1);
        InternalNotification notif = captured.get(0);
        assertThat(notif.organizationId()).isEqualTo(orgId);
        assertThat(notif.recipientEmployeeId()).isEqualTo(empId);
        assertThat(notif.type()).isEqualTo(NotificationType.SOLICITUD_CORRECCION_ASISTENCIA_RECHAZADA);
        assertThat(notif.referenceId()).isEqualTo(reqId);
        assertThat(notif.title()).isEqualTo("Solicitud de revisión rechazada");
        assertThat(notif.message()).contains("salida");
        assertThat(notif.message()).doesNotContain("Error");
        assertThat(notif.message()).doesNotContain("No concuerda con acceso");
    }

    @Test
    @DisplayName("Lanza AttendanceCorrectionRequestConflictException si la solicitud ya fue revisada o rechazada")
    void review_whenNotPending_throwsConflict() {
        AttendanceCorrectionRequest alreadyReviewed = AttendanceCorrectionRequest.createPending(
                reqId, orgId, empId, recordId, AttendanceCorrectionTargetField.ENTRADA, null, "Olvido", creatorId, now.minusSeconds(3600)
        ).markReviewed(reviewerId, now.minusSeconds(100), "Ya atendida");

        when(repository.findByIdWithLock(orgId, reqId)).thenReturn(Optional.of(alreadyReviewed));

        assertThatThrownBy(() -> useCase.execute(orgId, reqId, reviewerId, true, "Intento segundo"))
                .isInstanceOf(AttendanceCorrectionRequestConflictException.class)
                .hasMessageContaining("ya fue procesada");
    }

    @Test
    @DisplayName("Lanza AttendanceCorrectionRequestNotFoundException si la solicitud no existe")
    void review_whenNotFound_throwsNotFound() {
        when(repository.findByIdWithLock(orgId, reqId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> useCase.execute(orgId, reqId, reviewerId, true, null))
                .isInstanceOf(AttendanceCorrectionRequestNotFoundException.class);
    }
}
