package com.turnoshift.swap.domain;

import java.util.UUID;

public class SwapNotFoundException extends SwapDomainException {
    private final UUID swapId;

    public SwapNotFoundException(UUID swapId) {
        super("Solicitud de intercambio no encontrada: " + swapId);
        this.swapId = swapId;
    }

    public UUID getSwapId() {
        return swapId;
    }
}
