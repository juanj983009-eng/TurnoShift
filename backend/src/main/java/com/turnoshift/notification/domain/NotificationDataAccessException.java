package com.turnoshift.notification.domain;

/**
 * Excepción técnica lanzada ante fallos inesperados de acceso a datos o concurrencia
 * en la persistencia de notificaciones internas.
 *
 * <p>Al ser una {@link RuntimeException}, provoca el rollback automático de la transacción
 * activa cuando se ejecuta dentro de un caso de uso anotado con {@code @Transactional}.
 */
public class NotificationDataAccessException extends RuntimeException {

    public NotificationDataAccessException(String message) {
        super(message);
    }

    public NotificationDataAccessException(String message, Throwable cause) {
        super(message, cause);
    }
}
