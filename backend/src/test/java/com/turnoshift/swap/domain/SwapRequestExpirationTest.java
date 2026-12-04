package com.turnoshift.swap.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SwapRequestExpirationTest {

    private static final ZoneId LIMA = ZoneId.of("America/Lima");

    private static SwapRequest samplePendingSwap(SwapStatus status, Instant expiresAt) {
        return new SwapRequest(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                status,
                expiresAt,
                null,
                null,
                null,
                null,
                1L,
                Instant.parse("2026-11-02T05:00:00Z"),
                Instant.parse("2026-11-02T05:00:00Z")
        );
    }

    @Test
    void respectsAmericaLimaExpirationBoundaryAndBlocksActionsWhenExpired() {
        // 30 nov 2026 03:00 America/Lima == 2026-11-30T08:00:00Z
        Instant expiresAt = ZonedDateTime.of(2026, 11, 30, 3, 0, 0, 0, LIMA).toInstant();
        assertEquals(Instant.parse("2026-11-30T08:00:00Z"), expiresAt);

        SwapRequest swap = samplePendingSwap(SwapStatus.PENDIENTE_SUPERVISOR, expiresAt);
        UUID supervisorId = UUID.randomUUID();

        Instant oneSecondBefore = ZonedDateTime.of(2026, 11, 30, 2, 59, 59, 0, LIMA).toInstant();
        assertFalse(swap.isExpired(oneSecondBefore));
        assertFalse(swap.computeAvailableActions(supervisorId, "SUPERVISOR", oneSecondBefore).isEmpty());

        Instant exactExpiration = ZonedDateTime.of(2026, 11, 30, 3, 0, 0, 0, LIMA).toInstant();
        assertTrue(swap.isExpired(exactExpiration));
        assertTrue(swap.computeAvailableActions(supervisorId, "SUPERVISOR", exactExpiration).isEmpty());

        Instant daysLater = ZonedDateTime.of(2026, 12, 4, 17, 50, 0, 0, LIMA).toInstant();
        assertTrue(swap.isExpired(daysLater));
        assertTrue(swap.computeAvailableActions(supervisorId, "SUPERVISOR", daysLater).isEmpty());

        assertThrows(SwapExpiredException.class, () -> swap.approve(supervisorId, UUID.randomUUID(), daysLater));
        assertThrows(SwapExpiredException.class, () -> swap.reject(supervisorId, true, "Motivo", daysLater));

        SwapRequest expired = swap.expire(daysLater);
        assertEquals(SwapStatus.VENCIDA, expired.status());
        assertEquals("EXPIRED", expired.resolutionCode());
        assertEquals(daysLater, expired.resolvedAt());
    }
}
