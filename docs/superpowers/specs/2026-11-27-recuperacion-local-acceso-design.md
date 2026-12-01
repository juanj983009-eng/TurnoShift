# Recuperación local de acceso — diseño breve

## Intención

Permitir que el administrador de una organización de demostración recupere una cuenta activada cuando perdió su contraseña. El error actual fue causado por credenciales que no coinciden; la cuenta y los servicios locales están activos. El flujo existente solo sirve para el primer establecimiento de contraseña (`INITIAL_SETUP`), no para una cuenta con contraseña.

## Enfoques considerados

1. **Recuperación por correo**: apropiada para cuentas con correo real, pero no sirve para `admin.demo@turnoshift.local` porque ese buzón no existe.
2. **Enlace local de un solo uso para desarrollo**: recomendado para este entorno de portafolio. El backend emite un token aleatorio de vida corta, guarda únicamente su hash y permite consumirlo una vez para cambiar la contraseña. La respuesta con enlace se habilita exclusivamente en perfil local/desarrollo; en otros perfiles se conserva respuesta genérica y entrega por correo.
3. **Editar contraseña directamente en SQL**: descartado porque evade validación de contraseña, consumo de tokens y revocación de sesiones.

## Alcance y restricciones

- Agregar solicitud de recuperación en la pantalla de acceso y endpoint para solicitarla.
- Habilitar propósito `PASSWORD_RESET` en inspección y completado de tokens existentes, con invalidación de sesiones al completar.
- En entorno local, devolver enlace una sola vez solo para permitir probar el buzón de correo ficticio; no registrar token ni enlace en logs.
- Mantener cuenta, organización y datos intactos.
- No aceptar ni mostrar una nueva contraseña en el chat. El usuario la define en la pantalla de restablecimiento.
- No cambiar credenciales de otras cuentas ni convertir recuperación local en una capacidad para perfiles no locales.

## Decisiones abiertas para implementación

- Reusar el flujo existente de tokens y aplicación transaccional donde sea seguro; extender sus invariantes para PASSWORD_RESET.
- La respuesta no debe revelar si una cuenta existe; el enlace de desarrollo solo se adjunta cuando la solicitud coincide con una cuenta local válida.
- Después de completar, invalidar sesiones previas mediante el incremento de `auth_version`.

## Verificación

Inspeccionar el diff y compilar los módulos modificados. No se añadirá ni ejecutará la suite de pruebas en este cambio.
