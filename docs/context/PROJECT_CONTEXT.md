# RESUMEN ESTABLE DEL PRODUCTO — TURNOSHIFT

## 1. Producto y Propósito
TurnoShift es una plataforma web SaaS diseñada para la gestión integral de turnos de trabajo, horarios e intercambios entre colaboradores. Su segmento inicial propuesto son restaurantes y cafeterías con una operación acotada.

## 2. Alcance del MVP (Consolidado y Ampliado — Documento 36)
- **Multitenancy y Aislamiento:** Organizaciones estrictamente aisladas. Evolución a multisede operativa con protección cross-site obligatoria de descansos y solapamientos.
- **Acceso e Identidad:** Incorporación asistida. Distinción clara entre usuarios de cuenta y colaboradores sin cuenta. Roles predefinidos y despacho SMTP de invitaciones (#token=...).
- **Planificación:** Gestión de indisponibilidades, políticas versionadas, borradores editables, publicaciones inmutables con huella SHA-256, requisitos de dotación y cobertura por intervalos semiabiertos.
- **MVP Ampliado (Documento 36):** Pausas intrajornada (planificación y fichaje), rotaciones cíclicas proyectables a borradores, cesión unilateral de turnos con bolsa de cobertura, vacaciones con saldos configurables, certificaciones obligatorias por puesto y asignación asistida determinista (con reporte de déficits sin relajación silenciosa de reglas).
- **Asistencia y Control Operativo:** Fichaje web de entrada/salida, comparación con cuadrantes, solicitudes de revisión, aplicación autorizada de corrección con historial inmutable y reporte de horas de asistencia.
- **Intercambios:** Proceso de solicitud e intercambio de turnos entre colaboradores con supervisión y aprobación por un responsable independiente.
- **Visibilidad y Operación:** Consultas de horario personal, reportes de horas e intercambios, exportación a Excel (.xlsx), registro de auditoría, avisos internos y procedimientos de contingencia.

## 3. Exclusiones Principales
El MVP **no** incluye: procesamiento salarial ni liquidación de nómina (horas extras monetizadas, impuestos, retenciones), algoritmos estocásticos opacos de IA o aprendizaje automático, aplicación móvil nativa empaquetada para tiendas (iOS/Android), modo offline distribuido, pasarelas de cobro recurrente automático ni mensajería/chat libre no estructurado.

## 4. Stack Propuesto (Propuesta de partida)
- **Backend:** Java 21, Spring Boot 4.0.x (sujeto a prueba de compatibilidad), Spring MVC, Spring Security, Spring Session JDBC, Spring Data JPA, Flyway, Maven Wrapper.
- **Base de Datos:** SQL Server 2022 (Express/Developer).
- **Frontend:** React, TypeScript, Vite, CSS Vanilla con variables de diseño, OpenAPI.
- **Pruebas y Entorno:** JUnit, Testcontainers, Vitest, Testing Library, Playwright, Docker Compose, Nginx.

## 5. Invariantes de Negocio y Arquitectura
1. **Autenticación y Permisos:** Sesiones administradas en servidor. La pertenencia a la empresa se resuelve desde la sesión y los permisos se validan en el backend en cada petición.
2. **Inmutabilidad:** Las publicaciones y revisiones históricas son inmutables. Los turnos ya iniciados se conservan intactos frente a modificaciones posteriores.
3. **Atomicidad en Intercambios:** El intercambio involucra dos asignaciones reservadas y aplica ambos cambios o ninguno. Los participantes no pueden actuar como aprobadores independientes.
