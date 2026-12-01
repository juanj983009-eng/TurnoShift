package com.turnoshift.shiftdrop.infrastructure.web.dto;

import com.turnoshift.shiftdrop.domain.ShiftDropStatus;

import java.time.Instant;
import java.util.UUID;

public record ShiftDropEventResponse(
        UUID id,
        int sequenceNumber,
        ShiftDropStatus previousStatus,
        ShiftDropStatus newStatus,
        String actorType,
        UUID actorUserId,
        String reasonCode,
        String reasonNote,
        Instant occurredAt
) {}
