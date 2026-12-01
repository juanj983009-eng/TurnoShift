# TurnoShift

### Planificación de turnos y gestión operativa de personal

TurnoShift es una aplicación web para organizar horarios de trabajo y dar seguimiento a la operación de equipos. Reúne planificación, cobertura, asistencia y solicitudes de colaboradores en un mismo espacio.

El proyecto está desarrollado con **React y TypeScript** en el frontend y **Java y Spring Boot** en el backend, con **SQL Server** como base de datos. Está preparado para ejecutarse localmente como proyecto de portafolio.

[Funcionalidades](#funcionalidades) · [Arquitectura](#arquitectura) · [Tecnologías](#tecnologías) · [Ejecución local](#ejecución-local) · [Pruebas](#pruebas)

---

## El problema

Coordinar horarios en hojas de cálculo y mensajes dispersos dificulta detectar conflictos, comunicar cambios y conocer la cobertura de un equipo. TurnoShift centraliza el horario y los procesos que lo acompañan para que administradores, supervisores y colaboradores trabajen con información compartida.

## Funcionalidades

### Planificación y cobertura

- Planificación semanal y mensual por sede, colaborador y puesto.
- Borradores, validación de reglas y publicación de horarios.
- Plantillas de planificación y ciclos rotativos.
- Requisitos de dotación y evaluación de cobertura por tramos.
- Asignación asistida de turnos.

### Operación del equipo

- Registro de asistencia, pausas y solicitudes de revisión.
- Reporte de horas por colaborador y exportación a Excel.
- Turnos abiertos, postulaciones e intercambios entre compañeros.
- Cesiones de turnos y bolsa de cobertura.
- Ausencias, indisponibilidades y saldos de vacaciones.

### Administración y portal del colaborador

- Gestión de organizaciones, sedes, puestos y colaboradores.
- Autorizaciones por sede, certificaciones y acreditaciones.
- Importación de colaboradores desde Excel.
- Notificaciones y portal personal con horario y disponibilidad habitual.

Las acciones disponibles dependen del rol, los permisos y el estado de cada proceso.

## Arquitectura

La interfaz React consume una API HTTP de Spring Boot. El backend organiza los procesos en controladores, casos de uso, dominio y adaptadores de persistencia JDBC. SQL Server almacena la información y Flyway administra las migraciones del esquema.

```text
Navegador
    │
    ▼
Frontend · React + TypeScript + Vite
    │  /api
    ▼
Backend · Java + Spring Boot + Spring Security
    │  JDBC
    ▼
SQL Server · migraciones con Flyway
```

En desarrollo, Vite ejecuta el frontend en el puerto **3000** y redirige `/api` al backend en el puerto **8081**. El contenedor local de SQL Server expone el puerto **11433** en la máquina anfitriona.

## Tecnologías

| Área | Herramientas |
| --- | --- |
| Frontend | React 19, TypeScript, Vite 6 y Recharts |
| Backend | Java 21, Spring Boot 4, Spring Security y Spring Session JDBC |
| Datos | SQL Server 2022, JDBC y Flyway |
| Archivos y correo | Apache POI y Spring Mail |
| Pruebas | JUnit, Spring Test, Testcontainers, JaCoCo y Node test runner |
| Entorno local | Docker Compose y Maven Wrapper |

## Ejecución local

Los siguientes pasos usan **Windows PowerShell**. El contenedor de SQL Server utiliza la edición Developer para desarrollo y pruebas.

### Requisitos

- JDK 21 y variable `JAVA_HOME` configurada.
- Node.js y npm.
- Docker Desktop con Docker Compose.
- Puertos locales 3000, 8081 y 11433 disponibles.

El repositorio incluye Maven Wrapper en `backend/`, por lo que no es necesario instalar Maven de forma separada.

### 1. Preparar e iniciar SQL Server

Desde la raíz del repositorio, copia la plantilla de configuración y asigna en `infra/.env.dev` una contraseña que cumpla la política de SQL Server.

```powershell
Copy-Item infra/.env.dev.example infra/.env.dev
# Edita infra/.env.dev y reemplaza el valor de MSSQL_SA_PASSWORD.
docker compose -f infra/docker-compose.dev.yml --env-file infra/.env.dev up -d
docker ps --filter name=turnoshift-sqldev
```

Espera a que el contenedor aparezca como `healthy`. El archivo `infra/.env.dev` es local y está excluido de Git.

### 2. Crear la base de datos

La primera vez, crea `turnoshift_dev`. Si ya existe, el comando la conserva.

```powershell
docker compose -f infra/docker-compose.dev.yml --env-file infra/.env.dev `
  exec turnoshift-sqldev bash -lc `
  '/opt/mssql-tools18/bin/sqlcmd -C -S localhost -U sa -P "$MSSQL_SA_PASSWORD" -Q "IF DB_ID(''turnoshift_dev'') IS NULL CREATE DATABASE turnoshift_dev"'
```

### 3. Iniciar el backend

En una terminal PowerShell, desde la raíz:

```powershell
$env:TURNOSHIFT_DB_PASSWORD = ((Get-Content infra/.env.dev |
  Where-Object { $_ -match '^MSSQL_SA_PASSWORD=' }) -split '=', 2)[1]
$env:TURNOSHIFT_DB_URL = 'jdbc:sqlserver://localhost:11433;databaseName=turnoshift_dev;encrypt=false'
$env:TURNOSHIFT_DB_USER = 'sa'
$env:SPRING_PROFILES_ACTIVE = 'local'

Set-Location backend
.\mvnw.cmd spring-boot:run
```

Spring Boot aplica las migraciones de Flyway al iniciar. El perfil `local` permite trabajar mediante HTTP en localhost y está destinado exclusivamente al desarrollo.

### 4. Iniciar el frontend

En otra terminal, desde la raíz:

```powershell
Set-Location frontend
npm ci
npm run dev
```

Abre **http://localhost:3000/**. Para comprobar la respuesta del backend, visita **http://localhost:8081/api/health**.

Una base de datos recién creada contiene el esquema, pero necesita una organización y cuentas configuradas antes de iniciar sesión. Las cuentas y los datos de una demostración local existente dependen de su propia base de datos.

### Detener el entorno

Detén el frontend y el backend con `Ctrl+C` en sus terminales. Para detener SQL Server conservando el volumen de datos:

```powershell
docker compose -f infra/docker-compose.dev.yml --env-file infra/.env.dev stop
```

## Pruebas

### Frontend

```powershell
Set-Location frontend
npm ci
npm test
npm run build
```

### Backend

```powershell
Set-Location backend
.\mvnw.cmd test
.\mvnw.cmd verify
```

`test` ejecuta las pruebas configuradas en Surefire. `verify` incluye las pruebas de integración configuradas en Failsafe y genera el reporte de cobertura de JaCoCo. Las pruebas de integración que usan Testcontainers requieren Docker disponible.

## Seguridad y operación

El backend utiliza Spring Security, sesiones almacenadas mediante Spring Session JDBC, protección CSRF y contraseñas procesadas con Argon2id. Los controles de acceso se aplican por rol y alcance de organización o sede según la operación.

El directorio `ops/` incluye scripts para revisar la salud del servicio y respaldar SQL Server. El script de respaldo contempla copias completas o diferenciales, verificación y retención. Para un entorno real, revisa su configuración y comprueba el procedimiento de restauración antes de depender de él.

El correo se configura mediante variables de entorno del backend. Una instalación local no implica por sí sola que el envío de invitaciones esté configurado.

## Estructura del repositorio

```text
backend/    API, reglas de negocio, migraciones y pruebas Java
frontend/   Interfaz React, recursos y pruebas
infra/      Docker Compose y plantilla de entorno local
ops/        Scripts de respaldo y comprobación de salud
```

## Alcance

TurnoShift es un proyecto de portafolio en evolución. La configuración de desarrollo local y los datos de demostración deben revisarse antes de preparar un despliegue público.
