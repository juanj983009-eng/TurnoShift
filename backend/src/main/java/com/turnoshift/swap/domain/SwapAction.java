package com.turnoshift.swap.domain;

/**
 * Acciones permitidas sobre una solicitud de intercambio para el usuario autenticado.
 */
public enum SwapAction {
    CANCEL,
    ACCEPT,
    REJECT,
    APPROVE_PREVIEW,
    APPROVE
}
