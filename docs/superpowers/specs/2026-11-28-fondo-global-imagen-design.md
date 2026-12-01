# Fondo global de TurnoShift — diseño

## Intención
Usar `Diseño sin título (2).jpg` como fondo global de TurnoShift para dar identidad visual al espacio de trabajo sin reducir la legibilidad.

## Alcance
- Copiar la imagen original a los assets del frontend.
- Aplicarla como fondo fijo y adaptable del documento, con un velo lila tenue para suavizar la textura y conservar el contraste; las pantallas públicas de acceso, configuración inicial y carga deben dejarla visible.
- Mantener las tarjetas y formularios claros; dejar el marco principal solo moderadamente translúcido para que el fondo se perciba sin volver lechoso el contenido.
- Conservar el mismo comportamiento en escritorio y móvil, ajustando el encuadre con `cover` y `center`.

## Fuera de alcance
No rediseñar tarjetas, navegación, colores semánticos, contenido ni el tema de cada pantalla. No modificar la imagen original.

## Enfoques considerados
1. **Fondo global con velo lila (elegido):** visible detrás del marco, con superficies internas claras y marco moderadamente translúcido. Equilibra identidad y lectura.
2. Imagen dentro del marco: más visible, pero compite con pantallas operativas.
3. Solo en el acceso: más simple, pero no satisface el pedido de fondo de TurnoShift.

## Restricciones
La imagen proviene del usuario y se conserva sin edición. La implementación debe evitar dependencias nuevas y no alterar la geometría actual del layout.
