package com.turnoshift.schedule.infrastructure.web.dto;

import java.util.Set;

public record PublishScheduleDraftRequest(
        Long expectedDraftLockVersion,
        String validationFingerprint,
        Boolean confirmEmptySchedule,
        Set<String> acknowledgedWarningFingerprints,
        String reason
) {
    public boolean isConfirmEmptySchedule() {
        return Boolean.TRUE.equals(confirmEmptySchedule);
    }

    public Set<String> effectiveAcknowledgedWarningFingerprints() {
        return acknowledgedWarningFingerprints == null ? Set.of() : acknowledgedWarningFingerprints;
    }
}
