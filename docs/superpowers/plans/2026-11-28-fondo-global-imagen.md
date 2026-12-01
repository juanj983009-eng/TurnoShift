# Fondo global de imagen — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Aplicar la imagen lila del usuario como fondo global de TurnoShift, sin perder legibilidad.

**Architecture:** Guardar el JPG en los assets del frontend y definirlo desde `global.css` como fondo fijo, adaptable y suavizado con un velo lavanda. Ajustar la superficie del marco principal para que el fondo se alcance a percibir sin aclarar demasiado el contenido.

**Tech Stack:** React 19, Vite 6, CSS.

**Spec:** `docs/superpowers/specs/2026-11-28-fondo-global-imagen-design.md`

## Global Constraints
- No instalar dependencias nuevas.
- Conservar intacta la imagen original del usuario.
- Mantener las superficies de tarjetas y formularios claras.
- Conservar el layout y su comportamiento móvil actual.
- No agregar ni ejecutar pruebas automatizadas.

## Review Focus
- Contraste de texto y superficies sobre el JPG: conservar tarjetas claras y velo lavanda.
- Encuadre en pantallas angostas: usar `background-size: cover` y posición centrada.
- Legibilidad del marco principal: aumentar su opacidad con moderación, sin ocultar el fondo por completo.

---

### Task 1: Añadir imagen de fondo y estilos globales

**Files:**
- Create: `frontend/src/assets/turnoshift-background.jpg` (copia exacta del archivo indicado por el usuario).
- Modify: `frontend/src/styles/global.css` (fondo `body` fijo con velo lavanda; retirar el gradiente liso actual como capa base).
- Modify: `frontend/src/components/layout/AppLayout.css` (marco principal con opacidad moderada y desenfoque reducido, sin cambiar geometría ni responsive layout).
- Modify: `frontend/src/pages/login/LoginPage.css`, `frontend/src/pages/setup/SetupPage.css`, `frontend/src/App.css` (evitar que las pantallas públicas cubran el fondo global).

**Interfaces:**
- Consume: asset local `turnoshift-background.jpg`.
- Produces: fondo visible detrás del marco en todas las rutas y dispositivos.

- [ ] Copiar `C:\Descargas\Diseño sin título (2).jpg` a `frontend/src/assets/turnoshift-background.jpg` sin transformar el original.
- [ ] Cambiar `body` en `global.css` a capas de color y JPG, fijado al viewport y centrado con `cover`.
- [ ] Ajustar `.app-layout` a una superficie lavanda más opaca que la actual, con blur moderado; mantener tarjetas sin cambios.
- [ ] Hacer transparentes los fondos de los contenedores de acceso, configuración inicial y carga; conservar opacas sus tarjetas de contenido.
- [ ] Revisar visualmente login y una vista interna en escritorio y móvil; corregir solo el encuadre o intensidad del velo si hace falta.
