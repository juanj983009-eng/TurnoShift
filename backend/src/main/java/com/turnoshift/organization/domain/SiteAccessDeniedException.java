package com.turnoshift.organization.domain;

/**
 * Excepción lanzada cuando un usuario (ej. SUPERVISOR) intenta acceder a una sede
 * para la cual no posee autorización explícita o la sede se encuentra inactiva.
 * Mapea a HTTP 403 SITE_ACCESS_DENIED.
 */
public class SiteAccessDeniedException extends RuntimeException {

    public SiteAccessDeniedException(String message) {
        super(message);
    }
}
