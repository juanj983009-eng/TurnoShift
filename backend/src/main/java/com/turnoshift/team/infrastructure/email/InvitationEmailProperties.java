package com.turnoshift.team.infrastructure.email;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Propiedades de configuración para el envío de invitaciones por correo electrónico.
 * Se alimentan prioritariamente de variables de entorno (p. ej. TURNOSHIFT_MAIL_ENABLED,
 * TURNOSHIFT_MAIL_FROM, TURNOSHIFT_MAIL_FROM_NAME).
 */
@Component
@ConfigurationProperties(prefix = "turnoshift.mail")
public class InvitationEmailProperties {

    private boolean enabled = true;
    private String fromAddress = "noreply@turnoshift.com";
    private String fromName = "TurnoShift";

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getFromAddress() {
        return fromAddress;
    }

    public void setFromAddress(String fromAddress) {
        this.fromAddress = fromAddress;
    }

    public String getFromName() {
        return fromName;
    }

    public void setFromName(String fromName) {
        this.fromName = fromName;
    }
}
