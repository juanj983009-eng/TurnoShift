# 33 — Diseño Técnico y Plan de Implementación: Importación de Colaboradores desde Excel

## 1. Contexto, Propósito y Reglas de la Funcionalidad

### 1.1. Propósito
El objetivo de este diseño técnico es definir la arquitectura, contratos HTTP, mecanismos de seguridad, modelo transaccional y plan de pruebas para permitir al usuario con rol `ADMINISTRADOR` importar colaboradores de manera masiva y atómica desde un archivo en formato `.xlsx` (OpenXML) utilizando **Apache POI**.

Esta propuesta mantiene el aislamiento multi-tenant estricto de TurnoShift, garantiza la integridad referencial y las reglas de negocio de la organización, y opera sin generar cuentas de acceso, usuarios ni credenciales.

> [!IMPORTANT]
> **Estado de la propuesta:** Documento de diseño y planificación técnica exclusivamente. No se ha implementado código, dependencias, migraciones ni cambios en el contrato OpenAPI. La implementación requiere la aprobación previa de las decisiones identificadas en este documento. El incremento `I3 — Planificación de turnos` permanece en curso sin modificaciones.

### 1.2. Reglas Base de la Primera Versión (v1)
1. **Actor autorizado:** Exclusivamente usuarios autenticados con rol `ADMINISTRADOR` (`ROLE_ADMINISTRADOR`). Usuarios con rol `SUPERVISOR`, `COLABORADOR` u operadores de plataforma reciben `403 ACCESS_DENIED`. Peticiones anónimas reciben `401 SESSION_REQUIRED`.
2. **Formato único admitido:** Únicamente archivos `.xlsx` válidos (paquetes OOXML de hoja de cálculo). Rechazo de `.xls`, `.xlsm`, `.xlsb`, `.csv` u otros formatos binarios.
3. **Columnas de la plantilla:** Tres columnas obligatorias en la primera hoja: `codigo`, `nombre`, `codigo_puesto`.
4. **Resolución de puesto:** Se utiliza el código de negocio del puesto (`codigo_puesto`) resuelto dentro de la organización activa del usuario en sesión. No se aceptan ni exigen UUIDs en el archivo.
5. **Resolución de sede:** Resuelta automáticamente a través de la sede única activa del tenant (`findActiveSiteByOrganizationId`). No se incluye columna de sede en el archivo.
6. **Alcance de entidades:** Solo creación de colaboradores (`employees`). No se crean usuarios de acceso (`app_users`), contraseñas, puestos (`positions`) ni organizaciones (`organizations`).
7. **Solo altas:** No se actualizan colaboradores existentes, no se reactivan inactivos ni se sobrescriben datos.
8. **Atomicidad estricta:** Todas las filas se importan o ninguna. Si una sola fila presenta error de validación o conflicto, se rechaza todo el lote y se garantiza cero inserciones en la base de datos.
9. **Límites físicos:** Máximo 500 registros con contenido y tamaño de archivo no superior a 2 MiB.
10. **Plantilla limpia:** Plantilla oficial descargable sin filas ficticias ni ejemplos que puedan ser importados accidentalmente.
11. **Flujo de interacción v1:** Modal en frontend con selección de archivo, advertencias explicativas y confirmación previa al envío. No existe endpoint independiente de previsualización en esta primera versión.

---

## 2. Inconsistencia de Validaciones en el Estado Actual

### 2.1. Hechos Comprobados en la Inspección de Código y Esquema

Existe una divergencia en la definición y validación de los atributos de colaboradores a través de las capas del sistema:

| Atributo | Contrato OpenAPI (`openapi.yaml`) | Entidad de Dominio (`Employee.java`) | Controlador Web (`EmployeeController.java`) | Base de Datos SQL Server (`V13__employees.sql`) | Frontend (`EmployeeModal.tsx`) |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **`code` (longitud)** | `minLength: 2`, `maxLength: 32` | `CODE_MAX_LENGTH = 50` (sin mínimo explícito) | No valida longitud mínima; delega en `Employee.java` | `NVARCHAR(50)`, `CHECK (LEN(LTRIM(RTRIM(code))) > 0)` | `maxLength: 32`, valida `code.length >= 2 && code.length <= 32` |
| **`code` (patrón y casing)** | `pattern: "^[A-Z0-9-]+$"` (solo mayúsculas, números y guión) | Solo `rawCode.trim()`. **No valida regex ni convierte a mayúsculas** | Solo llama a `Employee.validateAndNormalizeCode()`. **No valida regex** | `COLLATE Latin1_General_100_BIN2`. Comparación binaria exacta sensible a mayúsculas | Valida `/^[A-Z0-9-]+$/`. No convierte automáticamente; rechaza minúsculas |
| **`displayName` (longitud)** | `minLength: 1`, `maxLength: 100` | `DISPLAY_NAME_MAX_LENGTH = 150` | No valida máximo 100; delega en `Employee.java` | `NVARCHAR(150)`, `CHECK (LEN(LTRIM(RTRIM(display_name))) > 0)` | `maxLength: 100`, valida `1..100` caracteres |

### 2.2. Riesgo Crítico de la Comparación BIN2 en Base de Datos
La columna `employees.code` tiene intercalación `Latin1_General_100_BIN2` con restricción única `uq_employees_org_code (organization_id, code)`. En esta intercalación:
- `'EMP-01'` $\neq$ `'emp-01'`.
- Si la importación masiva permitiese códigos en minúsculas o mixtos sin forzar mayúsculas, la base de datos admitiría registrar a dos colaboradores diferentes con los códigos `EMP-01` y `emp-01` en la misma empresa.
- En la operación diaria, esto produciría confusión grave al asignar turnos y violaría la expectativa del contrato OpenAPI (`^[A-Z0-9-]+$`).
- Por el contrario, si se forzara silenciosamente `toUpperCase()`, un administrador que introdujo `emp-01` en Excel vería modificado su valor sin advertencia, lo que podría colisionar inesperadamente con un `EMP-01` preexistente.

### 2.3. Propuesta de Alineación y Compatibilidad

Para garantizar coherencia total entre el alta individual y la importación masiva:

1. **Regla de negocio unificada para `code`:**
   - Longitud estricta: $2 \le \text{longitud} \le 32$ caracteres.
   - Formato estricto: `^[A-Z0-9-]+$`.
   - Política de casing: **Rechazo explícito ante minúsculas o caracteres inválidos** (fail-fast, sin transformación silenciosa), reportando error de validación en la fila correspondiente. Esto coincide exactamente con la regla actual del frontend `EmployeeModal.tsx` ("No convertir automáticamente a mayúsculas").
2. **Regla de negocio unificada para `displayName`:**
   - Longitud estricta: $1 \le \text{longitud} \le 100$ caracteres limpios tras `trim()`.
3. **Alineación de `Employee.java`:**
   - Actualizar las constantes en `Employee.java` a `CODE_MIN_LENGTH = 2`, `CODE_MAX_LENGTH = 32`, `DISPLAY_NAME_MAX_LENGTH = 100` e incorporar la validación del patrón `^[A-Z0-9-]+$`.
   - *Impacto en base de datos:* La columna física en SQL Server es `NVARCHAR(50)` y `NVARCHAR(150)`. No obstante, la alineación global de `Employee` sigue pendiente de evaluar los registros existentes en base de datos y aprobar formalmente su compatibilidad antes de aplicar restricciones más estrictas al modelo de dominio.
   - *Impacto en pruebas:* Actualizar las aserciones de prueba en `EmployeeTest` para verificar el rango 2..32 y el regex `^[A-Z0-9-]+$`.

> [!WARNING]
> **Decisión Pendiente 1:** Se somete a aprobación unificar el código a 2..32 con validación estricta de `^[A-Z0-9-]+$` sin conversión silenciosa y el nombre a 1..100 en `Employee.java`, homologando el alta individual y la importación con el contrato OpenAPI.

---

## 3. Contratos HTTP y Manejo de Errores

### 3.1. Descarga de Plantilla: `GET /api/v1/employees/import/template`

* **Descripción:** Descarga un archivo binario `.xlsx` preconfigurado con las tres cabeceras requeridas en la fila 1 y formato de texto en las columnas para evitar la pérdida de ceros iniciales.
* **Seguridad:** Cookie de sesión (`TSESSIONID`) requerida; rol `ADMINISTRADOR`.
* **Respuestas HTTP:**
  * `200 OK`:
    * `Content-Type: application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`
    * `Content-Disposition: attachment; filename="plantilla-colaboradores.xlsx"`
    * `Cache-Control: no-store`
  * `401 UNAUTHORIZED`: Problem Details `SESSION_REQUIRED`.
  * `403 FORBIDDEN`: Problem Details `ACCESS_DENIED`.

### 3.2. Importación Masiva: `POST /api/v1/employees/import`

* **Descripción:** Procesa el archivo Excel adjunto y ejecuta el alta atómica de todos los colaboradores válidos.
* **Cabeceras obligatorias:**
  * `Idempotency-Key: <UUID>` (obligatorio).
  * `X-CSRF-TOKEN: <token>` (obligatorio para mutaciones).
* **Cuerpo de la petición:** `multipart/form-data` con una única parte denominada `file`.
* **Respuestas HTTP:**
  * `201 CREATED`:
    * Cabeceras: `Cache-Control: no-store`, `Idempotency-Replayed: true` (solo en repetición).
    * Cuerpo JSON:
      ```json
      {
        "importedCount": 42
      }
      ```
  * `400 BAD REQUEST`: Problem Details RFC 9457 ante errores de archivo, cabeceras o validación de filas.
  * `401 UNAUTHORIZED`: `SESSION_REQUIRED`.
  * `403 FORBIDDEN`: `ACCESS_DENIED` o `CSRF_INVALID`.
  * `409 CONFLICT`: Conflicto de estado organizacional o colisión de idempotencia.
  * `413 PAYLOAD TOO LARGE`: Archivo excede el límite de 2 MiB.
  * `503 SERVICE_UNAVAILABLE`: Indisponibilidad técnica de base de datos o fallo no controlado.

### 3.3. Catálogo de Códigos de Error (Distinción entre Existentes y Nuevos)

Para evitar colisiones y ambigüedades contractuales:

| Código de Error | Estado HTTP | Naturaleza | Descripción |
| :--- | :--- | :--- | :--- |
| `SESSION_REQUIRED` | 401 | **Existente** | Sesión expirada o ausente. |
| `ACCESS_DENIED` | 403 | **Existente** | Rol insuficiente (no es `ADMINISTRADOR`). |
| `CSRF_INVALID` | 403 | **Existente** | Token CSRF ausente o manipulado. |
| `IDEMPOTENCY_KEY_REUSED` | 409 | **Existente** | Clave reutilizada con diferente archivo o huella. |
| `IDEMPOTENCY_KEY_EXPIRED` | 409 | **Existente** | Clave con más de 24 horas. |
| `NO_ACTIVE_SITE` | 409 | **Existente** | La organización no tiene sede activa donde asignar al personal. |
| `EMPLOYEE_LICENSE_LIMIT_REACHED` | 409 | **Existente** | La suma de colaboradores activos actuales + filas del archivo supera la cuota contratada. |
| `IMPORT_FILE_REQUIRED` | 400 | **Nuevo propuesto** | La parte multipart `file` está ausente o vacía (0 bytes). |
| `IMPORT_FILE_TOO_LARGE` | 413 | **Nuevo propuesto** | El archivo supera el límite absoluto de 2 MiB. |
| `IMPORT_FILE_INVALID_FORMAT` | 400 | **Nuevo propuesto** | Archivo no es un contenedor OOXML de hoja de cálculo válido, está corrupto o protegido con contraseña. |
| `IMPORT_TEMPLATE_STRUCTURE_INVALID` | 400 | **Nuevo propuesto** | La primera hoja no contiene exactamente las cabeceras `codigo`, `nombre`, `codigo_puesto` en la fila 1. |
| `IMPORT_FILE_EMPTY` | 400 | **Nuevo propuesto** | El archivo no contiene filas de datos tras la fila de cabeceras. |
| `IMPORT_ROW_LIMIT_EXCEEDED` | 400 | **Nuevo propuesto** | El archivo contiene más de 500 filas de datos útiles. |
| `IMPORT_VALIDATION_FAILED` | 400 | **Nuevo propuesto** | Uno o más registros del archivo presentan errores de validación semántica o colisión. |

### 3.4. Estructura de Errores por Fila y Protección de Privacidad

Cuando el resultado es `IMPORT_VALIDATION_FAILED`, el cuerpo Problem Details devuelve una lista acotada de errores sin exponer datos sensibles ni repetir innecesariamente los valores del archivo:

```json
{
  "type": "/problems/import-validation-failed",
  "title": "Error de validación en la importación",
  "status": 400,
  "detail": "El archivo contiene 3 errores en los datos que impiden la importación atómica.",
  "instance": "/api/v1/employees/import",
  "code": "IMPORT_VALIDATION_FAILED",
  "requestId": "d8f1e2c3-b4a5-4c6d-8e7f-1a2b3c4d5e6f",
  "totalErrorsCount": 3,
  "hasMoreErrors": false,
  "errors": [
    {
      "row": 4,
      "column": "codigo",
      "code": "CODE_INVALID_FORMAT",
      "detail": "El código debe contener entre 2 y 32 caracteres en mayúsculas, dígitos y guiones."
    },
    {
      "row": 7,
      "column": "codigo",
      "code": "DUPLICATE_CODE_IN_FILE",
      "detail": "El código está duplicado en el archivo (coincide con la fila 2)."
    },
    {
      "row": 12,
      "column": "codigo_puesto",
      "code": "POSITION_NOT_FOUND",
      "detail": "El puesto de trabajo especificado no existe en la organización."
    }
  ]
}
```

* **Límite de errores devueltos:** Máximo **50 errores** por respuesta. Si el archivo contiene más, se trunca la lista y se fijan los atributos `hasMoreErrors: true` y `totalErrorsCount: N`.
* **Protección de privacidad:** Los objetos de error reportan únicamente `row` (fila física en Excel), `column` (nombre de columna), `code` y un mensaje `detail` descriptivo. No se hace eco de documentos de identidad, notas ni textos completos en los errores.

---

## 4. Transacciones, Bloqueos y Concurrencia

### 4.1. Límite Transaccional Exacto (Separación Estricta de Fases)

Para evitar retener conexiones JDBC, hilos de base de datos y candados durante la lectura de archivos I/O y parsing XML, la operación se divide en dos fases delimitadas:

```mermaid
sequenceDiagram
    autonumber
    actor Admin as Administrador
    participant Web as EmployeeImportController
    participant Parser as EmployeeExcelParser (Infraestructura)
    participant Exec as BusinessIdempotentOperationExecutor
    participant UC as ImportEmployeesUseCase
    participant DB as SQL Server (Transacción)

    Admin->>Web: POST /api/v1/employees/import (file, Idempotency-Key)
    Note over Web,Parser: FASE 1: FUERA DE LA TRANSACCIÓN DE BASE DE DATOS
    Web->>Parser: parseAndValidateStructure(InputStream, maxRows=500)
    Parser-->>Web: ParsedImportBatch (Lista en memoria de 42 filas)
    Note over Parser: Si hay errores sintácticos, fórmulas o duplicados en archivo,<br/>aborta inmediatamente y responde 400 sin tocar la BD.

    Note over Web,DB: FASE 2: DENTRO DE LA TRANSACCIÓN MONO-TRANSACCIONAL
    Web->>Exec: execute(command, effectSupplier)
    Exec->>DB: sp_getapplock (TurnoShift_Idem_...)
    Exec->>UC: execute(organizationId, parsedRows)
    
    rect rgb(240, 248, 255)
        Note over UC,DB: Transacción Spring Activa (@Transactional)
        UC->>DB: sp_getapplock (TurnoShift:Employees:Org:{orgId}) [Candado Licencia]
        UC->>DB: findActiveSiteByOrganizationId(orgId)
        UC->>DB: countActiveEmployees + getMaxActiveEmployees
        Note over UC: Valida cupo: (currentActive + 42) <= maxActive
        UC->>DB: findPositionsByCodes(orgId, codesInBatch)
        Note over UC: Valida que todos existan y estén activos
        UC->>DB: findExistingEmployeeCodes(orgId, codesInBatch)
        Note over UC: Valida que ninguno exista previamente
        UC->>DB: batchInsert(employees)
        UC-->>Exec: ImportExecutionResult.Success(42)
    end
    
    Exec->>DB: INSERT api_operations (status=COMPLETED, outcome=SUCCEEDED, importedCount=42)
    Exec-->>Web: 201 Created {"importedCount": 42}
    Web-->>Admin: 201 Created
```

### 4.2. Inadecuación de una Iteración de Altas Individuales
No se debe iterar invocando `CreateEmployeeUseCase.execute()` en bucle por las siguientes razones técnicas:
1. **Sobrecarga de candados y deadlocks:** `CreateEmployeeUseCase` invoca `acquireOrganizationLicenseLock` por cada llamada individual. Repetir la adquisición del candado de aplicación 500 veces en la misma transacción genera contención innecesaria de recursos.
2. **Consultas $N+1$ redundantes:** Consultaría la sede activa 500 veces, el conteo de licencias 500 veces y verificaría puestos uno por uno.
3. **Manejo de excepciones:** `CreateEmployeeUseCase` lanza excepciones orientadas a respuestas REST de un solo recurso (como `EmployeeCodeAlreadyExistsException`). Si se capturara para "acumular", cualquier error posterior a inserciones previas pondría en riesgo la transacción si no se maneja rollback explícito.

### 4.3. Escenario de Fallo durante Persistencia y Rollback Completo
* **Escenario:** Supongamos un archivo con 100 filas válidas en sintaxis. Durante la ejecución en base de datos, las filas 1 a 50 se insertan en la tabla `employees`. En la fila 51, ocurre una violación de restricción (ej. fallo de conexión, colisión concurrente de código o bloqueo de timeout).
* **Mecanismo de seguridad:** La excepción técnica (`DataAccessException`) no es silenciada ni capturada para devolver un resultado exitoso parcial. La excepción se propaga fuera del método `@Transactional`, provocando que el `PlatformTransactionManager` de Spring ejecute de inmediato `ROLLBACK TRANSACTION` en SQL Server.
* **Resultado:** Las 50 filas previas son completamente revertidas en la base de datos (0 filas residuales en `employees`). `BusinessIdempotentOperationExecutor` no registra la operación como exitosa en `api_operations`. El cliente recibe `503 SERVICE_UNAVAILABLE` (o el error tipado correspondiente), garantizando atomicidad integral.

### 4.4. Concurrencia en Puestos y Sede (Pendiente de la Fase Transaccional)
Se reconoce que consultar puestos y sede dentro de una transacción con nivel de aislamiento predeterminado no evita por sí solo cambios concurrentes posteriores (por ejemplo, si otra transacción desactiva un puesto o modifica la sede justo después de la consulta pero antes del commit). Asimismo, el candado de licencia (`TurnoShift:Employees:Org:{orgId}`) únicamente serializa las operaciones sobre el cupo de colaboradores, pero no protege las mutaciones en el catálogo de puestos ni en la configuración de sedes.
El mecanismo de protección definitivo frente a modificaciones concurrentes en puestos y sede (mediante bloqueos compartidos adicionales, inspección pesimista o restricciones relacionales en base de datos) queda explícitamente pendiente de definir y resolver en la fase transaccional.

---

## 5. Idempotencia y Deduplicación Determinista

### 5.1. Construcción de la Huella Canónica (`requestFingerprint`)
El nombre del archivo subido es volátil y no garantiza identidad semántica. Sin embargo, hashear únicamente los bytes crudos del archivo comprimido `.xlsx` presenta el inconveniente de que herramientas como Microsoft Excel o LibreOffice alteran marcas de tiempo internas de compresión ZIP al guardar sin modificar celdas, generando bytes binarios distintos para el mismo contenido de datos.

**Propuesta de huella canónica determinista:**
La huella se calcula sobre la representación canónica del contenido normalizado tras el parsing inicial en Fase 1:
1. Método: `POST`.
2. Ruta: `/api/v1/employees/import`.
3. Contenido: Secuencia ordenada de las filas parseadas y normalizadas, serializadas mediante el algoritmo de longitud prefijada de `BusinessFingerprintCalculator`:
   `BusinessFingerprintCalculator.appendField(sb, normalizedCode);`
   `BusinessFingerprintCalculator.appendField(sb, normalizedDisplayName);`
   `BusinessFingerprintCalculator.appendField(sb, normalizedPositionCode);`
4. Se calcula el hash SHA-256 `BINARY(32)` sobre dicha cadena canónica.

### 5.2. Escenarios de Reintento e Idempotencia

| Escenario | Clave de Idempotencia | Huella Canónica | Comportamiento del Sistema |
| :--- | :--- | :--- | :--- |
| **Reintento legítimo por fallo de red** | Misma clave | Idéntica | El executor detecta la clave en `api_operations` con estado `COMPLETED` y `outcome = SUCCEEDED`. Responde inmediatamente `201 Created` con cabecera `Idempotency-Replayed: true` y cuerpo `{"importedCount": N}` recuperado de la operación persistida, sin repetir las inserciones ni duplicar colaboradores en la base de datos. |
| **Reutilización indebida de clave** | Misma clave | Distinta (otro archivo o filas modificadas) | El executor detecta discordancia de huella canónica y responde `409 IDEMPOTENCY_KEY_REUSED` RFC 9457 sin ejecutar la acción. |
| **Reintento de archivo corregido** | **Nueva clave (obligatoria)** | Nueva | Al haber corregido un error, el frontend genera un nuevo UUID `Idempotency-Key`. Se procesa como una nueva transacción limpia. |
| **Clave expirada (>24h)** | Misma clave | Cualquier huella | Responde `409 IDEMPOTENCY_KEY_EXPIRED`. |

### 5.3. Contenido Sanitizado en `api_operations`
Para cumplir estrictamente con los principios de privacidad y optimización de base de datos de TurnoShift:
* La columna `api_operations.response_body` almacenará únicamente el JSON terminal minimalista: `{"importedCount": 42}`.
* **Prohibición:** Jamás almacenar en `api_operations` los bytes binarios del archivo Excel, nombres de colaboradores ni listas completas de empleados.

---

## 6. Lectura Segura con Apache POI

### 6.1. Separación Arquitectónica y Dependencia Oficial
* **Ubicación en paquetes:** Todo código que interactúe con el archivo comprimido o con `org.apache.poi.*` reside estrictamente en la capa de infraestructura del módulo de equipo:
  * `com.turnoshift.team.infrastructure.excel.OoxmlZipSecurityValidator`: Validador de seguridad en streaming para contenedores ZIP/OOXML antes de cargar el modelo en memoria.
  * `com.turnoshift.team.infrastructure.excel.EmployeeExcelParser`: Parser y validador sintáctico/semántico del libro de cálculo.
  * `com.turnoshift.team.infrastructure.excel.ParsedEmployeeRow`: Record inmutable que almacena la fila física y los datos limpios.
  * `com.turnoshift.team.infrastructure.excel.ImportRowError`: Record inmutable para errores de validación a nivel de fila y columna.
  * `com.turnoshift.team.infrastructure.excel.ExcelParseResult`: Interfaz sellada (`Success`, `ValidationFailed`, `GlobalError`).
* **Dependencia oficial:** `org.apache.poi:poi-ooxml` versión `6.0.0` (definida explícitamente en `backend/pom.xml` con propiedad `<poi.version>6.0.0</poi.version>`). Requiere Java 17+ (ejecutado en Java 21 Temurin).
* **Independencia absoluta:** El parser no tiene dependencias de persistencia (JDBC/JPA), seguridad de Spring Security, contexto HTTP ni estado de sesión.

### 6.2. Comprobación Previa en Streaming (`OoxmlZipSecurityValidator`)
Para evitar que un atacante consuma memoria cargando archivos maliciosos en memoria antes de evaluar sus límites, se implementa una comprobación previa en streaming que inspecciona el flujo de bytes antes de invocar `OPCPackage.open` o `XSSFWorkbook`:

1. **Límites de recursos en la comprobación previa:**
   * **Tamaño comprimido máximo:** 2 MiB (`MAX_FILE_SIZE_BYTES = 2 * 1024 * 1024`).
   * **Entradas ZIP máximas:** 100 entradas (`MAX_ZIP_ENTRY_COUNT = 100`).
   * **Tamaño descomprimido por entrada:** Máximo 10 MiB (`MAX_ENTRY_UNCOMPRESSED_BYTES = 10 * 1024 * 1024L`).
   * **Tamaño descomprimido acumulado:** Máximo 30 MiB (`MAX_TOTAL_UNCOMPRESSED_BYTES = 30 * 1024 * 1024L`).
2. **Conteo real de bytes sin confianza en cabeceras:** Se contabilizan los bytes efectivamente leídos durante la descompresión mediante `ZipInputStream` y un buffer plano acotado de 8 KiB. No se confía en los tamaños declarados en las cabeceras ZIP ni en `PackagePart.getSize()`.
3. **Control estricto de entradas y buffers acotados:** La comprobación previa no almacena las entradas descomprimidas en memoria; procesa y descarta los bytes secuencialmente mediante un buffer acotado de 8 KiB. Ninguna entrada marcada como directorio puede eludir los contadores: se contabilizan sus bytes leídos en descompresión y se rechaza cualquier directorio que contenga datos (`IMPORT_FILE_INVALID_FORMAT`). Si una entrada de directorio o archivo excede los límites, se rechaza de inmediato (`IMPORT_FILE_TOO_LARGE`). Aunque los buffers y los límites de bytes descomprimidos están estrictamente acotados, no equivalen a una garantía exacta de consumo total de JVM, ya que el runtime de Java gestiona sus propias estructuras internas.
4. **Rechazo de nombres de entrada ambiguos y duplicados:**
   * Nombres con secuencias de *path traversal* (`..`) o barras iniciales (`/`, `\`) son rechazados de inmediato.
   * Nombres de entrada duplicados o con variaciones de mayúsculas/minúsculas y barras (normalizados a minúsculas y `/`) son rechazados como `IMPORT_FILE_INVALID_FORMAT`.
5. **Detección temprana de contenedores OLE2 y cifrado:**
   * Archivos que inicien con la firma OLE2 (`0xD0, 0xCF, 0x11, 0xE0`) son inspeccionados con `POIFSFileSystem`:
     * Si contienen la entrada `EncryptionInfo`, se rechazan con detalle *"El archivo está protegido con contraseña o cifrado y no puede ser procesado."*
     * Si no la contienen (libro binario heredado `.xls`), se rechazan con detalle *"Formato binario heredado (.xls) no admitido. Solo se admiten archivos .xlsx estándar."*
6. **Detección de archivos ZIP truncados:** Si un archivo inicia con la firma `PK\x03\x04` pero está truncado o incompleto (lanzando `ZipException` o `EOFException` / `IOException` en lectura), se rechaza con `IMPORT_FILE_INVALID_FORMAT` (*"El archivo comprimido está incompleto, corrupto o truncado."*).
7. **Cierre de recursos:** Uso riguroso de `try-with-resources` garantizando el cierre de todos los flujos ante éxito o excepción.

### 6.3. Modelo de Objetos en Memoria vs. Tamaño de Bytes XML
Es fundamental distinguir entre el tamaño de los bytes XML descomprimidos y el sobrecoste real de memoria en la JVM:

* **Sobrecoste del modelo DOM:** Al cargar un libro con Apache POI (`XSSFWorkbook`), la librería analiza los documentos XML (`workbook.xml`, `sharedStrings.xml`, `styles.xml`, `sheet1.xml`) mediante Apache XmlBeans, creando una estructura DOM completa en heap (`CTCell`, `CTRow`, `CTRst`, tablas de cadenas compartidas, estilos, wrappers).
* **Naturaleza de los límites:** La representación en objetos de la JVM introduce un sobrecoste de memoria significativo respecto a los bytes XML planos en disco. Por ello, los límites de bytes XML descomprimidos (10 MiB por entrada y 30 MiB acumulados) establecen una cota superior para la lectura del contenedor, pero **no constituyen una garantía exacta ni lineal del consumo total de memoria de la JVM**.
* **Estrategia de defensa en profundidad de 4 capas:**
  1. *Capa 1 (Streaming Pre-check):* `OoxmlZipSecurityValidator` aplica el techo de 2 MiB comprimidos, 100 entradas, 10 MiB por entrada y 30 MiB acumulados antes de instanciar cualquier clase de POI.
  2. *Capa 2 (Protección global POI):* Configuración inmutable de `ZipSecureFile` (`minInflateRatio = 0.01`, `maxEntrySize = 10 MiB`, `maxTextSize = 10 MiB`, `maxFileCount = 100`).
  3. *Capa 3 (Límites semánticos de aplicación):* `EmployeeExcelParser` aplica límites estrictos al grafo:
     * Máximo 500 filas útiles de datos.
     * Máximo 2,000 filas físicas escaneadas (evitando hojas con 1,000,000 de filas vacías con estilo).
     * Exactamente 3 columnas (A, B, C); cualquier celda con contenido en la columna D en adelante es rechazada.
     * Hoja única: rechazo estricto si existen hojas adicionales con contenido.
  4. *Capa 4 (Ciclo de vida efímero):* La instancia de `XSSFWorkbook` se procesa sincrónicamente dentro de un bloque `try-with-resources` y se descarta de inmediato tras la extracción de registros inmutables, permitiendo su recolección inmediata por el Garbage Collector de la JVM.

### 6.4. Política de Cabeceras, Tipos de Celdas y Manejo Tipado de Errores

1. **Política Final de Cabeceras:**
   * **Exigencia estricta en minúsculas y sin espacios:** La primera fila de la primera hoja debe contener exactamente en las columnas A, B y C los textos literales `"codigo"`, `"nombre"` y `"codigo_puesto"`.
   * **Comparación estricta:** No se permite `trim()` ni `equalsIgnoreCase()`. Cualquier variación como `"Codigo"`, `"codigo "`, `"CODIGO"` o espacios intermedios es rechazada con `400 IMPORT_TEMPLATE_STRUCTURE_INVALID`.
   * Columnas D en adelante deben permanecer vacías; de contener datos, se rechaza la estructura del archivo.
2. **Tipos de Celda Contemplados:**
   * **`CellType.STRING`:** Único tipo de celda permitido para los tres campos obligatorios (`codigo`, `nombre`, `codigo_puesto`).
   * **`CellType.FORMULA`:** Rechazado estrictamente con código `FORMULA_NOT_ALLOWED`. **Nunca se evalúan fórmulas ni se consulta su valor en caché**.
   * **`CellType.NUMERIC` (incluyendo fechas):** Rechazado estrictamente con código `CELL_TYPE_NOT_ALLOWED` (*"El campo debe tener formato de texto. No se admiten números, fechas, booleanos ni valores de error."*). Las fechas de Excel (almacenadas internamente como numéricas con formato) son rechazadas de manera uniforme sin ambigüedad.
   * **`CellType.BOOLEAN`:** Rechazado estrictamente con código `CELL_TYPE_NOT_ALLOWED`.
   * **`CellType.ERROR` (valores `#VALOR!`, `#N/A`, `#¡DIV/0!`, etc.):** Rechazado estrictamente con código `CELL_TYPE_NOT_ALLOWED`.
   * **`CellType.BLANK`:** Rechazado como `FIELD_REQUIRED` si la celda se encuentra dentro de una fila de datos.
   * **Archivos con macros (.xlsm):** Identificados por el Content-Type `application/vnd.ms-excel.sheet.macroEnabled.main+xml` y rechazados estrictamente con `IMPORT_FILE_INVALID_FORMAT`.
3. **Manejo Tipado de Excepciones (Sin captura genérica):**
   * El parser no utiliza `catch (Exception)`. Captura de forma tipada y explícita:
     * `EncryptedDocumentException`: Mapeada a archivo protegido con contraseña.
     * `NotOfficeXmlFileException`: Mapeada a archivo que no corresponde a OpenXML.
     * `OpenXML4JException` (incluyendo `InvalidFormatException`): Mapeada a corrupción del paquete OOXML.
     * `POIXMLException`: Mapeada a corrupción de la estructura XML interna (o archivo cifrado si es su causa raíz).
     * `IOException`: Mapeada a fallo de lectura del flujo.
   * Cualquier excepción imprevista (como errores de puntero nulo o estados no contemplados) no es enmascarada como error de formato del cliente; se propaga limpiamente para su diagnóstico en el servidor.

---

## 7. Frontend: Interfaz, Descarga y Envío Seguro

### 7.1. Capacidades Comprobadas en `frontend/src/api/client.ts`
La inspección de código confirmó:
* `apiClient` ya soporta nativamente peticiones con cuerpo `FormData`: no aplica `JSON.stringify` ni sobreescribe `Content-Type`, permitiendo que el navegador establezca la cabecera `multipart/form-data; boundary=...`.
* Inyecta automáticamente `credentials: 'include'` (conservando cookies HttpOnly de sesión `TSESSIONID`).
* Inyecta automáticamente `X-CSRF-TOKEN` desde memoria volátil en peticiones `POST`.
* Mapea respuestas no exitosas a `ApiProblemError` conforme a RFC 9457.
* **Limitación identificada en `apiClient`:** La función actual espera respuestas `json` o `text`; no expone un modo para descargar flujos binarios `Blob`.
  * *Solución recomendada:* Añadir a `client.ts` la función especializada `downloadBlob(endpoint: string, fallbackFilename: string): Promise<void>` que reutiliza las credenciales, verifica `response.ok` y lanza la descarga en el navegador mediante `URL.createObjectURL(blob)` y un elemento `<a>` temporal.

### 7.2. Integración en `EmployeesPage.tsx`
1. **Botón en cabecera:** Junto al botón *"Nuevo colaborador"*, se añade el botón secundario *"Importar desde Excel"* (icono `IconUpload` o similar), condicionado a `isAdmin`.
2. **Modal `EmployeeImportModal.tsx`:**
   * Estilos corporativos homogéneos basados en `tokens.css` y `catalog-dialog.css`.
   * Enlace/botón accesible *"Descargar plantilla oficial (.xlsx)"* invocando `employeeApi.downloadImportTemplate()`.
   * Zona de selección de archivo (input tipo file accesible con `accept=".xlsx"` y drag & drop).
   * Texto explicativo claro de las reglas: límite 500 registros, 2 MiB, importación atómica (todo o nada) y resolución automática de sede y puestos.
   * Bloque de presentación de errores estructurado: si el backend responde `IMPORT_VALIDATION_FAILED`, renderiza una tabla accesible con columnas `Fila`, `Campo` y `Motivo del error`, destacando si existen errores adicionales truncados.
3. **Acción tras éxito:**
   * Cierre del modal, notificación visual de confirmación (`setSuccessMessage("Se importaron exitosamente X colaboradores.")`).
   * Invocación de `handleReload()`, la cual recarga concurrentemente los colaboradores (`employeeApi.getEmployees`), los puestos (`positionApi.getPositions`) y la configuración de sede (`organizationApi.getConfiguration`), actualizando en pantalla la lista y el contador oficial `teamCounts`.

---

## 8. Plan de Implementación por Fases y Verificación

### Convenciones de Pruebas en `pom.xml`
* **Pruebas unitarias:** Administradas por `maven-surefire-plugin` (fase `test`). Nombres que terminen en `*Test.java`.
* **Pruebas de integración:** Administradas por `maven-failsafe-plugin` (fase `verify`). Nombres que terminen en `*IT.java` o `*IntegrationTest.java`. Requieren SQL Server 2022 en Testcontainers.

### Fase 1: Dependencia POI y Parser Seguro de Excel (Infraestructura y Pruebas Unitarias)
* **Objetivo:** Integrar la librería y desarrollar los componentes de validación en streaming y parsing sintáctico desacoplados de la base de datos.
* **Archivos involucrados:**
  * `backend/pom.xml` (`poi-ooxml:6.0.0` con versión explícita).
  * `backend/src/main/java/com/turnoshift/team/infrastructure/excel/OoxmlZipSecurityValidator.java`
  * `backend/src/main/java/com/turnoshift/team/infrastructure/excel/EmployeeExcelParser.java`
  * `backend/src/main/java/com/turnoshift/team/infrastructure/excel/ParsedEmployeeRow.java`
  * `backend/src/main/java/com/turnoshift/team/infrastructure/excel/ImportRowError.java`
  * `backend/src/main/java/com/turnoshift/team/infrastructure/excel/ExcelParseResult.java`
  * `backend/src/test/java/com/turnoshift/team/infrastructure/excel/OoxmlZipSecurityValidatorTest.java`
  * `backend/src/test/java/com/turnoshift/team/infrastructure/excel/EmployeeExcelParserTest.java`
* **Pruebas a cubrir en esta fase:**
  * Archivo válido de 3 columnas genera lista correcta con fila física exacta.
  * Archivo corrupto o no ZIP lanza error de formato.
  * Archivo protegido con contraseña (OLE2 con `EncryptionInfo`) lanza error de archivo cifrado.
  * Libro con tipo principal habilitado para macros (`.xlsm`) es rechazado (`IMPORT_FILE_INVALID_FORMAT`).
  * ZIP truncado o incompleto que inicia con firma `PK\x03\x04` es rechazado (`IMPORT_FILE_INVALID_FORMAT`).
  * Exceso de entradas ZIP (> 100) es rechazado en comprobación previa (`IMPORT_FILE_TOO_LARGE`).
  * Exceso descomprimido por entrada (> 10 MiB) es rechazado en comprobación previa (`IMPORT_FILE_TOO_LARGE`).
  * Exceso descomprimido acumulado (> 30 MiB) con entradas individuales válidas es rechazado en comprobación previa (`IMPORT_FILE_TOO_LARGE`).
  * Entradas duplicadas o nombres de entrada con secuencias ambiguas/traversal son rechazadas (`IMPORT_FILE_INVALID_FORMAT`).
  * Cabeceras con variación de mayúsculas (`"Codigo"`) o espacios (`"codigo "`) son rechazadas estrictamente (`IMPORT_TEMPLATE_STRUCTURE_INVALID`).
  * Celdas de fecha, números, booleanos y errores (`#VALOR!`) son rechazadas de forma tipada (`CELL_TYPE_NOT_ALLOWED`).
  * Celda con fórmula es rechazada sin evaluarse (`FORMULA_NOT_ALLOWED`).
  * Detección de filas vacías y omisión correcta sin perder numeración física.
  * Detección de duplicados dentro del mismo archivo (`DUPLICATE_CODE_IN_FILE`).
  * Archivo con más de 500 filas útiles es rechazado (`IMPORT_ROW_LIMIT_EXCEEDED`).
  * Archivo con más de 2000 filas escaneadas es rechazado (`IMPORT_ROW_LIMIT_EXCEEDED`).
  * Más de 50 errores se acotan a 50 con `hasMoreErrors = true` y conteo total exacto.
* **Comando de verificación:**
  ```powershell
  $env:JAVA_HOME = 'C:\Users\juan9\.jdks\temurin-21.0.10'
  .\mvnw.cmd test "-Dtest=EmployeeExcelParserTest,OoxmlZipSecurityValidatorTest"
  ```

### Fase 2: Caso de Uso Transaccional y Bloqueos de Dominio

#### 1. Frontera entre Infraestructura y Aplicación
* **Desacoplamiento estricto de POI y Parser:** La lógica de negocio y los casos de uso (`com.turnoshift.team.application`) no dependen de Apache POI (`org.apache.poi.*`) ni de los tipos de infraestructura (`com.turnoshift.team.infrastructure.excel.*`).
* **Comando de Aplicación desacoplado:**
  En `com.turnoshift.team.application`:
  ```java
  public record ImportEmployeesCommand(
      UUID organizationId,
      List<ImportEmployeeItem> items
  ) {
      public record ImportEmployeeItem(
          int rowNumber,
          String code,
          String displayName,
          String positionCode
      ) {}
  }
  ```
* **Mapeo en la capa Web:** `EmployeeImportController` orquesta el flujo:
  1. Invoca `EmployeeExcelParser.parse(stream)`. Si hay errores sintácticos, devuelve 400 sin interactuar con la lógica de negocio.
  2. Transforma cada `ParsedEmployeeRow` en `ImportEmployeeItem`.
  3. Entrega `ImportEmployeesCommand` a `BusinessIdempotentOperationExecutor.execute(..., () -> importEmployeesUseCase.execute(command))`.
  4. Ningún objeto de infraestructura ingresa al dominio ni a la capa de aplicación.

#### 2. Validaciones en Caso de Uso
* **Defensa en profundidad:** Aunque el parser validó la sintaxis en la Fase 1, `ImportEmployeesUseCase` revalida defensivamente:
  * Invariantes básicas de `command`: `organizationId` no nulo, lista `items` no nula ni vacía, tamaño $\le 500$.
  * Cada fila: `rowNumber >= 2`, `code` no blanco ($2 \le \text{longitud} \le 32$, regex `^[A-Z0-9-]+$`), `displayName` no blanco ($1 \le \text{longitud} \le 100$), `positionCode` no blanco ($2 \le \text{longitud} \le 32$, regex `^[A-Z0-9-]+$`).
  * Duplicados en memoria dentro del lote: verifica que ningún código de colaborador aparezca más de una vez en el comando.
* **Resolución de Puestos dentro de la Organización:**
  * Se extrae el conjunto de códigos únicos de puestos referenciados en el lote.
  * Se consultan en la base de datos bajo la organización autenticada: `positionRepository.findByCodesWithLock(organizationId, uniquePositionCodes)`.
  * Si algún código no existe $\to$ error de validación `POSITION_NOT_FOUND` indicando fila física y columna `codigo_puesto`.
  * Si algún puesto tiene `is_active == false` $\to$ error de validación `POSITION_INACTIVE` indicando fila física y columna `codigo_puesto`.
* **Resolución de Sede dentro de la Organización:**
  * Se consulta la sede activa de la organización mediante `organizationConfigurationRepository.findActiveSiteByOrganizationId(organizationId)`.
  * Si no existe ninguna sede activa configurada $\to$ lanza `NoActiveSiteException(organizationId)`.
* **Resolución de Duplicados en Base de Datos:**
  * Se extrae el conjunto de códigos de colaboradores del lote.
  * Se consultan en base de datos mediante `employeeRepository.findExistingCodes(organizationId, employeeCodes)`.
  * Si algún código ya existe en la organización $\to$ error `EMPLOYEE_CODE_ALREADY_EXISTS` indicando fila física y columna `codigo`.
* **No creación de entidades colaterales:**
  * No se crean puestos de trabajo.
  * No se crean usuarios ni credenciales (`users`, `user_roles`, `user_credentials`). Solo se dan de alta colaboradores en la tabla `employees`.
* **Compatibilidad de `Employee.java`:**
  * Se mantiene pendiente de aprobación la modificación global de las restricciones de `Employee.java` (evaluación de datos existentes en BD y aprobación explícita).

#### 3. Modelo Transaccional e Integración
* **Inicio y participación en la transacción:**
  * `ImportEmployeesUseCase.execute(ImportEmployeesCommand command)` se anota con `@Transactional(propagation = Propagation.REQUIRED)`.
  * En ejecución regular: `BusinessIdempotentOperationExecutor.execute()` abre la transacción Spring externa; `ImportEmployeesUseCase.execute` participa en ella.
  * Si el ejecutor detecta un replay idempotente (clave repetida con idéntica huella), devuelve la respuesta persistida sin invocar el caso de uso.
* **Invocación mediante Proxy Spring en pruebas de integración:**
  * Al inyectar `ImportEmployeesUseCase` en pruebas de integración (`*IT`), las invocaciones pasan a través del proxy de Spring.
  * Si el método de prueba no es `@Transactional`, el proxy inicia una transacción física independiente para el caso de uso, ejecuta validaciones e inserciones, y confirma (commit) al retornar.
  * Si el caso de uso lanza una excepción de negocio (`RuntimeException`), el proxy de Spring intercepta el error y fuerza un rollback completo de toda la transacción.
* **Prohibición de transacciones por fila:**
  * Toda la importación transcurre en una única transacción de base de datos. No se utilizan transacciones independientes por fila ni `REQUIRES_NEW` en bucle. Es una importación estrictamente atómica (todas las filas o ninguna).

#### 4. Concurrencia y Bloqueos Efectivos
* **Candado de licencia empresarial:**
  * Se adquiere inmediatamente tras las validaciones sintácticas en memoria y ANTES de las consultas bloqueantes de sede, puestos y códigos en base de datos:
    `employeeRepository.acquireOrganizationLicenseLock(organizationId)`
    (bloqueo exclusivo `sp_getapplock` con recurso `TurnoShift:Employees:Org:{orgId}` y timeout de 10 segundos).
  * La comprobación de cupo (`currentActive + items.size() > maxActive`) se evalúa bajo este candado, garantizando que ninguna otra alta o importación compita por el cupo sin serialización.
* **Protección efectiva contra cambios concurrentes en Puestos y Sede:**
  * *Problema de la consulta simple:* En SQL Server con nivel de aislamiento por defecto (READ COMMITTED), los bloqueos compartidos (S-locks) de un `SELECT` se liberan inmediatamente al terminar la sentencia. Si solo se consultan los puestos, una transacción concurrente ejecutando `ChangePositionStatusUseCase` podría desactivar un puesto milisegundos después de que el caso de uso de importación lo haya validado, insertando colaboradores asociados a puestos inactivos.
  * *Solución sin candados globales adicionales:*
    * Para los puestos: Se consulta utilizando sugerencias de bloqueo a nivel de fila `WITH (UPDLOCK, HOLDLOCK)`:
      `SELECT id, organization_id, code, name, is_active, lock_version FROM positions WITH (UPDLOCK, HOLDLOCK) WHERE organization_id = ? AND code IN (...)`
      `HOLDLOCK` (equivalente a SERIALIZABLE para esas filas) retiene los bloqueos hasta el final de la transacción de importación.
      `UPDLOCK` adquiere un bloqueo de actualización en lugar de compartido, impidiendo que cualquier transacción concurrente de modificación (`ChangePositionStatusUseCase` / `UpdatePositionUseCase`) actualice o desactive dichos puestos hasta que la importación termine.
    * Para la sede activa:
      `SELECT id, code, name, lock_version FROM sites WITH (UPDLOCK, HOLDLOCK) WHERE organization_id = ? AND is_active = 1`
      Garantiza que la sede activa no pueda ser modificada ni desactivada concurrentemente durante la inserción del lote.
* **Orden estricto de adquisición de bloqueos:**
  1. Validación sintáctica en memoria (sin interacción con base de datos ni bloqueos).
  2. Bloqueo de Idempotencia futuro: `sp_getapplock` (`TurnoShift:Idem:Org:...`) (adquirido por `BusinessIdempotentOperationExecutor` en la capa web).
  3. Bloqueo de Licencia: `sp_getapplock` (`TurnoShift:Employees:Org:{orgId}`) adquirido en `ImportEmployeesUseCase`.
  4. Bloqueo de Sede: `sites WITH (UPDLOCK, HOLDLOCK)`.
  5. Bloqueo de Puestos: `positions WITH (UPDLOCK, HOLDLOCK)`.
  6. Verificación de códigos existentes en `employees WITH (HOLDLOCK)`.
  7. Verificación de cupo de licencias bajo el candado de licencia ya retenido.
  8. Inserción masiva en `employees`.
* **Interacción con Operaciones Existentes y Consideraciones de Deadlock:**
  * Las operaciones existentes de alta individual (`CreateEmployeeUseCase`) y activación (`ActivateEmployeeUseCase`) también adquieren el candado exclusivo `sp_getapplock` bajo su propia transacción. El orden jerárquico serializa el acceso al cupo entre importación y altas concurrentes para una misma organización.
  * Con respecto a `ChangePositionStatusUseCase`, la operación no adquiere el candado de licencia pero ejecuta un `UPDATE positions`. Cuando la importación retiene `UPDLOCK, HOLDLOCK` sobre el puesto, la modificación concurrente queda suspendida a nivel de base de datos hasta que la importación confirme o revierta.
  * *Aclaración sobre Deadlocks:* No se afirma una inmunidad matemática absoluta a deadlocks en SQL Server ante planes de ejecución internos, escalamiento de bloqueos o accesos concurrentes arbitrarios a otros recursos, sino un orden jerárquico uniforme y predecible que minimiza sistemáticamente los escenarios de interbloqueo circular.

#### 5. Acceso a Datos (Reutilización vs. Nuevos Métodos)
* **Métodos existentes reutilizables:**
  * `employeeRepository.acquireOrganizationLicenseLock(organizationId)`: Reutilizado directamente.
  * `employeeRepository.getMaxActiveEmployees(organizationId)`: Reutilizado directamente.
  * `employeeRepository.countActiveEmployees(organizationId)`: Reutilizado directamente.
  * `organizationConfigurationRepository.findActiveSiteByOrganizationId(organizationId)`: Reutilizado.
* **Nuevos métodos necesarios:**
  * En `PositionRepository`:
    `Map<String, Position> findByCodesWithLock(UUID organizationId, Set<String> codes);`
    *Evita consultas $N+1$:* En lugar de 500 consultas individuales, ejecuta una única consulta con cláusula `IN (...)` y sugerencias `WITH (UPDLOCK, HOLDLOCK)`, devolviendo un mapa indexado por código para resolución en memoria $O(1)$.
  * En `EmployeeRepository`:
    `Set<String> findExistingCodes(UUID organizationId, Set<String> codes);`
    *Evita consultas $N+1$:* En lugar de 500 consultas `findByCode`, ejecuta una única consulta:
    `SELECT code FROM employees WITH (HOLDLOCK) WHERE organization_id = ? AND code IN (...)` devolviendo los códigos ya existentes en la organización.
  * En `EmployeeRepository`:
    `void batchInsert(List<Employee> employees);`
    *Justificación de inserción por lotes y validación estricta de resultados:* En lugar de 500 viajes de red individuales (`execute` repetido), utiliza `JdbcTemplate.batchUpdate` ejecutando sentencias parametrizadas (`INSERT INTO employees ... VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0)`) con tamaño de batch acotado (100–500 filas) dentro de la misma transacción.
    *Control riguroso de resultados:* Exige un resultado de 1 fila afectada por inserción o `Statement.SUCCESS_NO_INFO` (-2). Rechaza tajantemente valores 0 (sin filas insertadas), `Statement.EXECUTE_FAILED` (-3) o conteos inesperados (> 1) mediante `EmployeeDataAccessException`. Comprueba además que la cantidad total de resultados coincida con el tamaño del lote enviado (`totalProcessed == employees.size()`), provocando rollback total ante cualquier discrepancia.

#### 6. Resultados y Rollback
* **Principio "Validar todo antes de la primera escritura":**
  Todas las comprobaciones (formatos, unicidad en memoria, existencia y vigencia de puestos, existencia de sede activa, no colisión con empleados en BD, cupo de licencias) se completan antes de enviar la primera sentencia `INSERT`.
* **Comportamiento ante error y Rollback absoluto:**
  * Si alguna validación falla antes de la inserción, se lanza una excepción de dominio/aplicación (`ImportValidationException`, `NoActiveSiteException`, `EmployeeLicenseLimitExceededException`).
  * Si ocurre un error inesperado de base de datos durante `batchInsert` (ej. violación de la restricción de unicidad `uq_employees_org_code` o fallo en los contadores de inserción), la excepción `EmployeeDataAccessException` no se captura silenciosamente: se propaga inmediatamente hacia el Transaction Manager de Spring, forzando un `ROLLBACK` total de toda la transacción.
  * **Prohibición de confirmación parcial:** El caso de uso jamás devolverá un objeto de éxito si alguna fila falló; cualquier excepción aborta y cancela todas las inserciones.
* **Representación de errores sin datos personales:**
  Las excepciones y los objetos de resultado `ImportBatchResult.ValidationFailed` estructuran los errores mediante la lista de `ImportRowError`:
  * Reportan: `row` (fila física de Excel), `column` (campo infractor: `codigo` o `codigo_puesto`), `code` (`POSITION_NOT_FOUND`, `POSITION_INACTIVE`, `EMPLOYEE_CODE_ALREADY_EXISTS`, etc.) y un mensaje `detail` descriptivo.
  * **Cero eco de datos personales:** Los mensajes no concatenan el nombre del colaborador ni valores sensibles.

#### 7. Pruebas Necesarias para Fase 2
* **Pruebas Unitarias de Caso de Uso (`ImportEmployeesUseCaseTest` con Mockito):**
  1. `execute_validBatch_success`: Inserción exitosa de N colaboradores bajo licencia suficiente.
  2. `execute_duplicateCodesInBatch_throwsValidationException`: Detección de duplicado dentro del lote sin tocar BD.
  3. `execute_duplicateCodeInDatabase_throwsValidationException`: Detección de código preexistente en BD sin insertar.
  4. `execute_positionNotFoundOrInactive_throwsValidationException`: Puesto no encontrado o inactivo en la organización.
  5. `execute_noActiveSite_throwsNoActiveSiteException`: Falta de sede activa.
  6. `execute_exactCapacity_success`: Capacidad exacta admitida con éxito.
  7. `execute_capacityExceeded_throwsLicenseException`: Verificación del cupo de licencias.
  8. `execute_verifiesLockAcquisitionOrder`: Verifica el orden estricto: candado de licencia $\to$ sede $\to$ puestos $\to$ códigos $\to$ cupo $\to$ batchInsert.
* **Pruebas Unitarias de Persistencia (`JdbcEmployeeRepositoryTest` con Mockito):**
  1. `batchInsert_emptyList_noOp`: Lista vacía no ejecuta operaciones.
  2. `batchInsert_allSuccessWithOne_ok`: Todas las filas con resultado 1.
  3. `batchInsert_allSuccessWithSuccessNoInfo_ok`: Todas las filas con `SUCCESS_NO_INFO` (-2).
  4. `batchInsert_mixedOneAndSuccessNoInfo_ok`: Combinación válida de 1 y `SUCCESS_NO_INFO`.
  5. `batchInsert_withZeroUpdateCount_throwsEmployeeDataAccessException`: Rechazo estricto de `updateCount=0`.
  6. `batchInsert_withExecuteFailed_throwsEmployeeDataAccessException`: Rechazo de `EXECUTE_FAILED` (-3).
  7. `batchInsert_withCountGreaterThanOne_throwsEmployeeDataAccessException`: Rechazo de conteos > 1.
  8. `batchInsert_withCountMismatch_throwsEmployeeDataAccessException`: Rechazo si el total de resultados difiere del lote.
  9. `batchInsert_withNullResult_throwsEmployeeDataAccessException`: Rechazo de resultado nulo.
* **Pruebas de Integración Transaccional Real (`ImportEmployeesUseCaseIT` con SQL Server 2022 / Testcontainers):**
  1. **Inserción válida real:** Persistencia atómica de 500 colaboradores y verificación de registros en tabla `employees`.
  2. **Aislamiento multi-tenant:** Dos organizaciones (`OrgA` y `OrgB`) importan colaboradores con los mismos códigos (`EMP-01`, `EMP-02`) con éxito simultáneo sin colisión gracias a `uq_employees_org_code`.
  3. **Rollback completo ante fallo:** Forzar un error durante la persistencia (ej. restricción CHECK deliberada en BD) y comprobar con `SELECT COUNT(*)` que 0 filas quedaron persistidas en la tabla.
  4. **Competencia concurrente por cupo:** Dos hilos concurrentes intentan importar lotes de 10 colaboradores cuando la empresa solo tiene 15 plazas disponibles. Gracias a `sp_getapplock`, solo una triunfa (10 colaboradores) y la otra es rechazada con `EmployeeLicenseLimitExceededException`, manteniendo el total en exactamente 10.
  5. **Desactivación previa de puesto (Escenario A):** Desactivación confirmada antes de resolver el puesto provoca `POSITION_INACTIVE` y 0 inserciones.
  6. **Retención de bloqueo de puesto frente a mutación concurrente (Escenario B):** Una importación que retiene el bloqueo `UPDLOCK, HOLDLOCK` sobre el puesto mantiene abierta su transacción. Se capturan los identificadores `@@SPID` de cada conexión dentro de sus respectivas transacciones reales y se comprueba mediante `sys.dm_exec_requests` que la sesión de desactivación se encuentra suspendida esperando un bloqueo (`wait_type LIKE 'LCK_%'`) y que su `blocking_session_id` corresponde inequívocamente a la sesión de importación. Tras confirmar la importación, la desactivación se desbloquea y ambas operaciones concluyen con éxito.
  7. **Competencia concurrente por cupo entre importación y alta individual:** Comprobación focalizada de importación frente a `CreateEmployeeUseCase` bajo transacciones reales compitiendo por la última vacante de licencia disponible.
  8. **Liberación de candado de licencia tras COMMIT:** Comprobación de que `acquireOrganizationLicenseLock` se libera completamente al confirmar la transacción, permitiendo la adquisición inmediata por otra transacción independiente.
  9. **Liberación de candado de licencia tras ROLLBACK:** Comprobación de que `acquireOrganizationLicenseLock` se libera completamente al revertir la transacción por excepción, permitiendo la adquisición inmediata por otra transacción independiente.
* **Comando de verificación de Fase 2:**
  ```powershell
  $env:JAVA_HOME = 'C:\Users\juan9\.jdks\temurin-21.0.10'
  .\mvnw.cmd verify "-Dtest=ImportEmployeesUseCaseTest,EmployeeExcelParserTest,OoxmlZipSecurityValidatorTest,JdbcEmployeeRepositoryTest" "-Dit.test=ImportEmployeesUseCaseIT"
  ```

### Fase 3: Controlador Web, Idempotencia, CSRF y Contrato OpenAPI
* **Objetivo:** Exponer los endpoints HTTP, conectar `BusinessIdempotentOperationExecutor`, validar límites de tamaño multipart y formalizar el contrato.
* **Archivos involucrados:**
  * `backend/src/main/java/com/turnoshift/team/infrastructure/web/EmployeeImportController.java`
  * `backend/src/main/java/com/turnoshift/security/SecurityConfig.java` (reglas de autorización RBAC).
  * `backend/src/test/java/com/turnoshift/team/infrastructure/web/EmployeeImportControllerTest.java`
  * `docs/api/openapi.yaml` (documentación formal de las 2 nuevas rutas).
* **Pruebas a cubrir en esta fase:**
  * Petición de supervisor o colaborador recibe 403 `ACCESS_DENIED`.
  * Petición sin CSRF recibe 403 `CSRF_INVALID`.
  * Petición sin `Idempotency-Key` recibe 400.
  * Descarga de plantilla entrega cabecera `Content-Disposition` y bytes de Excel.
  * Desglose de respuestas RFC 9457 con truncamiento a 50 errores.
* **Comando de verificación:**
  ```powershell
  $env:JAVA_HOME = 'C:\Users\juan9\.jdks\temurin-21.0.10'
  .\mvnw.cmd test -Dtest=EmployeeImportControllerTest
  ```

### Fase 4: Pruebas de Integración con SQL Server Real (Failsafe / Testcontainers)
* **Objetivo:** Comprobar sobre base de datos física real la atomicidad completa, el rollback ante fallo a mitad de persistencia y el aislamiento entre organizaciones.
* **Archivos involucrados:**
  * `backend/src/test/java/com/turnoshift/team/EmployeeImportIT.java`
* **Escenarios críticos a cubrir:**
  1. **Atomicidad estricta:** Simular fallo de base de datos tras insertar la fila 10 de 20; comprobar que el conteo en `employees` permanece en 0.
  2. **Aislamiento multi-tenant:** Tenant A y Tenant B pueden importar exactamente el mismo código de colaborador (`EMP-001`) y el mismo puesto (`MED-01`) sin interferencia ni colisión.
  3. **Concurrencia de licencia:** Dos peticiones paralelas que intentan copar el límite de la empresa se serializan mediante `sp_getapplock`; una tiene éxito y la segunda es rechazada con `EMPLOYEE_LICENSE_LIMIT_REACHED`.
  4. **Replay idempotente:** Segunda petición con misma clave e idéntico archivo devuelve `201 Created` con `Idempotency-Replayed: true` sin duplicar filas.
* **Comando de verificación:**
  ```powershell
  $env:JAVA_HOME = 'C:\Users\juan9\.jdks\temurin-21.0.10'
  .\mvnw.cmd verify -Dit.test=EmployeeImportIT
  ```

### Fase 5: Frontend (Descarga de Plantilla, Modal de Importación y Recarga)
* **Objetivo:** Construir la interfaz de usuario en React 19 accesible y sobria, conectada con la capa de API.
* **Archivos involucrados:**
  * `frontend/src/api/client.ts` (función `downloadBlob`).
  * `frontend/src/api/employeeApi.ts` (`downloadImportTemplate`, `importEmployees`).
  * `frontend/src/pages/employees/EmployeeImportModal.tsx`
  * `frontend/src/pages/employees/EmployeesPage.tsx`
* **Comando de verificación:**
  ```powershell
  cd frontend
  npm run build
  ```

---

## 9. Decisiones Pendientes de Aprobación

Antes de iniciar la ejecución de la Fase 1, se requiere la aprobación explícita de las siguientes definiciones de diseño:

1. **Alineación de validaciones de código:** ¿Se aprueba homologar `Employee.java` para validar estrictamente la longitud 2..32 y el patrón `^[A-Z0-9-]+$` sin conversión automática a mayúsculas, coincidiendo con OpenAPI y con el modal individual de frontend?
2. **Rechazo de fórmulas:** ¿Se aprueba la política estricta de rechazar cualquier celda que contenga una fórmula con el código `FORMULA_NOT_ALLOWED`, sin intentar evaluarla?
3. **Versión de Apache POI:** ¿Se confirma la adopción de `poi-ooxml:6.0.0` como dependencia directa en `backend/pom.xml` aprovechando el entorno de ejecución Java 21?
4. **Política de reporte de errores:** ¿Se aprueba el límite máximo de 50 errores por respuesta Problem Details con las banderas `totalErrorsCount` y `hasMoreErrors` para prevenir respuestas excesivamente pesadas?

---

## 10. Riesgos Concretos Identificados y Mitigaciones

| Riesgo Técnico / Operativo | Impacto | Mitigación Implementada en el Diseño |
| :--- | :--- | :--- |
| **Agotamiento de memoria por archivos maliciosos (Zip Bomb)** | Caída del servicio backend por DoS. | Configuración inmutable de `ZipSecureFile.setMinInflateRatio(0.01)` y `ZipSecureFile.setMaxEntrySize(10MB)` en infraestructura, más límite de 2 MiB en Spring Multipart. |
| **Hojas de cálculo con estilos en filas lejanas (Row Index 1048575)** | Bucle excesivo de CPU y tiempo de espera. | El parser no confía en `getLastRowNum()`; procesa secuencialmente y rechaza el archivo completo si excede el límite físico de recorrido o 500 filas útiles, sin devolver lotes truncados. |
| **Pérdida de ceros iniciales en códigos (`00123` $\to$ `123`)** | Corrupción del identificador del colaborador. | Exigencia estricta de celdas de tipo texto en la plantilla y el parser; rechazo de celdas numéricas para evitar ambigüedades. |
| **Inconsistencia por reintentos de archivos corregidos** | Error espurio `IDEMPOTENCY_KEY_REUSED` si el usuario no renueva la clave. | El frontend genera un nuevo UUID `Idempotency-Key` en cada nuevo intento que involucre un archivo modificado o tras cualquier error devuelto por el servidor. |
| **Colisión de transacciones y cuota de licencias en empresas grandes** | Concesión de más plazas de las contratadas. | Adquisición obligatoria de `sp_getapplock` exclusivo a nivel de base de datos (`TurnoShift:Employees:Org:{orgId}`) antes de contar colaboradores activos e insertar el lote. |

---

## 11. Primera Fase Exacta a Implementar tras la Aprobación

Tras recibir la aprobación del usuario, la primera tarea inmediata a ejecutar será la **Fase 1**:
1. Incorporar la propiedad `<poi.version>6.0.0</poi.version>` y la dependencia `org.apache.poi:poi-ooxml` en `backend/pom.xml`.
2. Crear la clase de infraestructura `EmployeeExcelParser` con sus protecciones de seguridad contra zip bombs y descarte de fórmulas.
3. Crear la suite de pruebas unitarias `EmployeeExcelParserTest` para validar con archivos Excel en memoria el comportamiento ante casos válidos, fórmulas, archivos corruptos y límites de filas.
4. Ejecutar y validar con `.\mvnw.cmd test -Dtest=EmployeeExcelParserTest`.
