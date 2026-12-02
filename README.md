![Banner de TurnoShift: Planificación de turnos y gestión operativa de personal con vista semanal de turnos](.github/assets/readme/banner-turnoshift.svg)

TurnoShift es una aplicación web para organizar horarios de trabajo y dar seguimiento a la operación de equipos. Reúne planificación, cobertura, asistencia y solicitudes de colaboradores en un mismo espacio.

**React · TypeScript · Java · Spring Boot · SQL Server**

[![Ir a la sección Funcionalidades](.github/assets/readme/nav-funcionalidades.svg)](#funcionalidades) [![Ir a la sección Arquitectura](.github/assets/readme/nav-arquitectura.svg)](#arquitectura) [![Ir a la sección Tecnologías](.github/assets/readme/nav-tecnologias.svg)](#tecnologías) [![Ir a la sección Ejecución local](.github/assets/readme/nav-ejecucion.svg)](#ejecución-local) [![Ir a la sección Pruebas](.github/assets/readme/nav-pruebas.svg)](#pruebas)

---

## El problema

![Diagrama de El problema: horarios, mensajes y cambios dispersos dificultan detectar conflictos y falta de cobertura; TurnoShift centraliza el calendario sincronizado para administradores, supervisores y colaboradores](.github/assets/readme/diagrama-el-problema.svg)

## Funcionalidades

![Funcionalidades de TurnoShift: planificación y cobertura, operación del equipo, administración y portal personal](.github/assets/readme/funcionalidades-animadas.svg)

<details>
<summary><strong>Consultar funcionalidades por área</strong></summary>

- **Planificación y cobertura:** planificación semanal y mensual por sede, colaborador y puesto; borradores, validación de reglas y publicación de horarios; plantillas y ciclos rotativos; requisitos de dotación, evaluación de cobertura por tramos y asignación asistida de turnos.
- **Operación del equipo:** registro de asistencia, pausas y solicitudes de revisión; reporte de horas por colaborador y exportación a Excel; turnos abiertos, postulaciones e intercambios; cesiones y bolsa de cobertura; ausencias, indisponibilidades y saldos de vacaciones.
- **Administración y portal del colaborador:** gestión de organizaciones, sedes, puestos y colaboradores; autorizaciones por sede, certificaciones y acreditaciones; importación desde Excel; notificaciones y portal personal con horario y disponibilidad habitual.

Las acciones disponibles dependen del rol, los permisos y el estado de cada proceso.

</details>

## Arquitectura

![Diagrama de arquitectura de TurnoShift: flujo desde Navegador y Frontend React + TypeScript por /api hacia la API Spring Boot protegida con Spring Security y acceso JDBC a SQL Server con Flyway, además de los puertos del entorno local de desarrollo](.github/assets/readme/arquitectura-flujo.svg)

<details>
<summary><strong>Ver detalles de arquitectura y enlaces al código</strong></summary>

La interfaz en React y TypeScript consulta la ruta `/api` de Spring Boot ([`frontend/vite.config.ts`](frontend/vite.config.ts)), protegida por [`SecurityConfig.java`](backend/src/main/java/com/turnoshift/security/SecurityConfig.java). El backend organiza cada flujo en controladores —como [`AttendanceController.java`](backend/src/main/java/com/turnoshift/attendance/infrastructure/web/AttendanceController.java)—, casos de uso, dominio y adaptadores de persistencia JDBC sobre SQL Server con migraciones gestionadas por Flyway.

En el entorno local de desarrollo, Vite sirve el frontend en el puerto **3000** y redirige `/api` al backend en el puerto **8081**, mientras el contenedor de SQL Server definido en [`infra/docker-compose.dev.yml`](infra/docker-compose.dev.yml) expone el puerto **11433** en la máquina anfitriona.

</details>

## Tecnologías

![Stack tecnológico de TurnoShift organizado en seis áreas: Frontend (React 19, TypeScript, Vite 6, Recharts), Backend (Java 21, Spring Boot 4, Spring Security, Spring Session JDBC), Datos (SQL Server 2022, JDBC, Flyway), Archivos y correo (Apache POI, Spring Mail), Pruebas (JUnit, Spring Test, Testcontainers, JaCoCo, Node test runner) y Entorno local (Docker Compose, Maven Wrapper)](.github/assets/readme/stack-tecnologico.svg)

<details>
<summary><strong>Consultar tecnologías en formato de texto</strong></summary>

| Área | Herramientas |
| --- | --- |
| Frontend | React 19, TypeScript, Vite 6 y Recharts |
| Backend | Java 21, Spring Boot 4, Spring Security y Spring Session JDBC |
| Datos | SQL Server 2022, JDBC y Flyway |
| Archivos y correo | Apache POI y Spring Mail |
| Pruebas | JUnit, Spring Test, Testcontainers, JaCoCo y Node test runner |
| Entorno local | Docker Compose y Maven Wrapper |

</details>

## Ejecución local

![Flujo de ejecución local de TurnoShift: 1. Iniciar SQL Server con Docker Compose en puerto 11433, 2. Preparar la base de datos turnoshift_dev, 3. Iniciar el backend Spring Boot en puerto 8081 y 4. Iniciar el frontend con Vite en puerto 3000](.github/assets/readme/flujo-ejecucion-local.svg)

Los siguientes pasos usan **Windows PowerShell**. El contenedor de SQL Server utiliza la edición Developer para desarrollo y pruebas.

<details>
<summary><strong>Requisitos</strong> — JDK 21, Node.js, Docker Desktop y puertos locales</summary>

- JDK 21 y variable `JAVA_HOME` configurada.
- Node.js y npm.
- Docker Desktop con Docker Compose.
- Puertos locales **3000**, **8081** y **11433** disponibles.

El repositorio incluye Maven Wrapper en `backend/`, por lo que no es necesario instalar Maven de forma separada.

</details>

<details>
<summary><strong>1. Preparar e iniciar SQL Server</strong> — desde la raíz del repositorio</summary>

Desde la **raíz del repositorio**, copia la plantilla de configuración y asigna en `infra/.env.dev` una contraseña que cumpla la política de SQL Server.

```powershell
Copy-Item infra/.env.dev.example infra/.env.dev
# Edita infra/.env.dev y reemplaza el valor de MSSQL_SA_PASSWORD.
docker compose -f infra/docker-compose.dev.yml --env-file infra/.env.dev up -d
docker ps --filter name=turnoshift-sqldev
```

Espera a que el contenedor `turnoshift-sqldev` aparezca como `healthy`. El archivo `infra/.env.dev` es local y está excluido de Git.

</details>

<details>
<summary><strong>2. Crear la base de datos</strong> — desde la raíz del repositorio</summary>

Desde la **raíz del repositorio**, crea `turnoshift_dev` la primera vez. Si ya existe, el comando la conserva.

```powershell
docker compose -f infra/docker-compose.dev.yml --env-file infra/.env.dev `
  exec turnoshift-sqldev bash -lc `
  '/opt/mssql-tools18/bin/sqlcmd -C -S localhost -U sa -P "$MSSQL_SA_PASSWORD" -Q "IF DB_ID(''turnoshift_dev'') IS NULL CREATE DATABASE turnoshift_dev"'
```

</details>

<details>
<summary><strong>3. Iniciar el backend</strong> — primera terminal PowerShell desde la raíz</summary>

En una **primera terminal PowerShell**, desde la **raíz del repositorio**:

```powershell
$env:TURNOSHIFT_DB_PASSWORD = ((Get-Content infra/.env.dev |
  Where-Object { $_ -match '^MSSQL_SA_PASSWORD=' }) -split '=', 2)[1]
$env:TURNOSHIFT_DB_URL = 'jdbc:sqlserver://localhost:11433;databaseName=turnoshift_dev;encrypt=false'
$env:TURNOSHIFT_DB_USER = 'sa'
$env:SPRING_PROFILES_ACTIVE = 'local'

Set-Location backend
.\mvnw.cmd spring-boot:run
```

Spring Boot aplica las migraciones de Flyway al iniciar. El perfil `local` permite trabajar mediante HTTP en `localhost` y está destinado exclusivamente al desarrollo.

</details>

<details>
<summary><strong>4. Iniciar el frontend</strong> — segunda terminal PowerShell desde la raíz</summary>

Abre una **segunda terminal PowerShell** (sin cerrar la del backend) y, desde la **raíz del repositorio**:

```powershell
Set-Location frontend
npm ci
npm run dev
```

Abre **http://localhost:3000/**. Para comprobar la respuesta del backend, visita **http://localhost:8081/api/health**.

Una base de datos recién creada contiene el esquema, pero necesita una organización y cuentas configuradas antes de iniciar sesión. Las cuentas y los datos de una demostración local existente dependen de su propia base de datos.

</details>

<details>
<summary><strong>Detener el entorno</strong> — cierre de procesos y contenedor sin perder datos</summary>

Detén el frontend y el backend con `Ctrl+C` en sus respectivas terminales. Para detener SQL Server desde la **raíz del repositorio** conservando el volumen de datos:

```powershell
docker compose -f infra/docker-compose.dev.yml --env-file infra/.env.dev stop
```

</details>

## Pruebas

![Flujo de verificación y pruebas de TurnoShift: Frontend con npm ci, npm test (Node test runner) y npm run build (TypeScript y Vite); Backend con mvnw.cmd test (Surefire), mvnw.cmd verify (Failsafe y Testcontainers con Docker) y reporte de cobertura JaCoCo](.github/assets/readme/flujo-pruebas.svg)

<details>
<summary><strong>Ejecutar pruebas del frontend</strong> — desde la raíz del repositorio</summary>

Desde la **raíz del repositorio**, entra en `frontend/` para ejecutar la suite de `node --test` y verificar la compilación con TypeScript y Vite:

```powershell
Set-Location frontend
npm ci
npm test
npm run build
```

</details>

<details>
<summary><strong>Ejecutar pruebas del backend</strong> — desde la raíz del repositorio</summary>

Desde la **raíz del repositorio**, entra en `backend/` para ejecutar las pruebas con Maven Wrapper:

```powershell
Set-Location backend
.\mvnw.cmd test
.\mvnw.cmd verify
```

`test` ejecuta las pruebas unitarias configuradas en Surefire (excluyendo `*IT` y `*IntegrationTest`). `verify` también ejecuta las pruebas de integración configuradas en Failsafe con Testcontainers y genera el reporte de cobertura de JaCoCo. Las pruebas de integración con Testcontainers requieren Docker disponible.

</details>

## Seguridad y operación

![Panel de Seguridad y operación de TurnoShift: Seguridad (Spring Security, Spring Session JDBC, protección CSRF, Argon2id y roles por organización y sede) y Operación (comprobación de salud, respaldos de SQL Server completo o diferencial con verificación y retención, y configuración de correo)](.github/assets/readme/seguridad-operacion.svg)

<details>
<summary><strong>Consultar detalles y recursos de seguridad y operación</strong></summary>

El backend utiliza Spring Security ([`SecurityConfig.java`](backend/src/main/java/com/turnoshift/security/SecurityConfig.java)), revalidación de sesión ([`SessionRevalidationFilter.java`](backend/src/main/java/com/turnoshift/security/SessionRevalidationFilter.java)), sesiones almacenadas mediante Spring Session JDBC, protección CSRF ([`CsrfController.java`](backend/src/main/java/com/turnoshift/security/CsrfController.java)) y contraseñas procesadas con Argon2id. Los controles de acceso se aplican por rol y alcance de organización o sede según la operación.

El directorio `ops/` incluye scripts para revisar la salud del servicio ([`ops/healthcheck_turnoshift.sh`](ops/healthcheck_turnoshift.sh)), programar tareas ([`ops/crontab.turnoshift`](ops/crontab.turnoshift)) y respaldar SQL Server ([`ops/backup_turnoshift.sh`](ops/backup_turnoshift.sh)). El script de respaldo contempla copias completas o diferenciales, verificación mediante `RESTORE VERIFYONLY` y retención. Verificar un respaldo no sustituye probar su restauración: para un entorno real, revisa su configuración y comprueba el procedimiento de restauración antes de depender de él.

El correo se configura mediante variables de entorno del backend y necesita configuración adicional para enviar invitaciones; una instalación local no implica por sí sola que el envío esté habilitado.

</details>

## Estructura del repositorio

![Explorador del repositorio TurnoShift: raíz del proyecto conectada a backend/, frontend/, infra/ y ops/](.github/assets/readme/explorador-repositorio.svg)

[![Abrir carpeta backend/](.github/assets/readme/dir-backend.svg)](backend/) [![Abrir carpeta frontend/](.github/assets/readme/dir-frontend.svg)](frontend/) [![Abrir carpeta infra/](.github/assets/readme/dir-infra.svg)](infra/) [![Abrir carpeta ops/](.github/assets/readme/dir-ops.svg)](ops/)

<details>
<summary><strong>Consultar estructura en formato de texto</strong></summary>

- [`backend/`](backend/) — API, reglas de negocio, migraciones y pruebas Java.
- [`frontend/`](frontend/) — interfaz React, recursos y pruebas.
- [`infra/`](infra/) — Docker Compose y configuración de desarrollo local.
- [`ops/`](ops/) — scripts de respaldo y comprobación de salud.

</details>

## Alcance

![TurnoShift: proyecto de portafolio en evolución preparado para ejecutarse localmente](.github/assets/readme/cierre-alcance.svg)

La configuración de desarrollo local, las credenciales de ejemplo y los datos de demostración deben revisarse y endurecerse antes de preparar cualquier despliegue público.

[![Volver al inicio del README](.github/assets/readme/btn-inicio.svg)](#top) [![Ir a Ejecución local](.github/assets/readme/nav-ejecucion.svg)](#ejecución-local) [![Ir a Arquitectura](.github/assets/readme/nav-arquitectura.svg)](#arquitectura)
