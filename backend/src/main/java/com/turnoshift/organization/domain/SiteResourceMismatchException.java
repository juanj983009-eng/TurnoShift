package com.turnoshift.organization.domain;

/**
 * Excepción lanzada cuando existe una discrepancia entre la sede declarada en la petición
 * y la sede a la que pertenece el recurso persistido (ej. borrador, dotación, plantilla, turno).
 * Mapea a HTTP 422 SITE_RESOURCE_MISMATCH.
 */
public class SiteResourceMismatchException extends RuntimeException {

    public SiteResourceMismatchException(String message) {
        super(message);
    }
}
