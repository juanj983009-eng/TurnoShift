package com.turnoshift.team.infrastructure.web;

/**
 * Petición opcional para la reemisión de enlace de activación con preferencia de correo.
 */
public record ReissueEmployeeUserAccountLinkRequest(
        Boolean sendEmail
) {}
