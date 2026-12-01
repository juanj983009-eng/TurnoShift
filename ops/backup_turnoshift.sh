#!/usr/bin/env bash
# =============================================================================
# TurnoShift — Script de Respaldo Automatizado de SQL Server
# =============================================================================
# Ejecuta respaldos FULL o DIFFERENTIAL con COMPRESSION y CHECKSUM,
# verifica la integridad mediante RESTORE VERIFYONLY y aplica retención.
#
# Uso:
#   ./backup_turnoshift.sh [FULL|DIFF]
#
# Variables de entorno requeridas:
#   TURNOSHIFT_DB_CONTAINER   Nombre del contenedor SQL Server (defecto: turns-db)
#   TURNOSHIFT_DB_NAME        Nombre de la base de datos (defecto: turnoshift_prod)
#   TURNOSHIFT_DB_USER        Usuario SQL Server (defecto: sa)
#   MSSQL_SA_PASSWORD         Contraseña de SQL Server
#   TURNOSHIFT_BACKUP_DIR     Directorio local de respaldos (defecto: /var/backups/turnoshift)
#   TURNOSHIFT_RETENTION_DAYS Días de retención (defecto: 30)
# =============================================================================

set -euo pipefail

BACKUP_TYPE="${1:-FULL}"
DB_CONTAINER="${TURNOSHIFT_DB_CONTAINER:-turns-db}"
DB_NAME="${TURNOSHIFT_DB_NAME:-turnoshift_prod}"
DB_USER="${TURNOSHIFT_DB_USER:-sa}"
DB_PASSWORD="${MSSQL_SA_PASSWORD:?La variable MSSQL_SA_PASSWORD es obligatoria}"
BACKUP_DIR="${TURNOSHIFT_BACKUP_DIR:-/var/backups/turnoshift}"
CONTAINER_BACKUP_DIR="/var/opt/mssql/backup"
RETENTION_DAYS="${TURNOSHIFT_RETENTION_DAYS:-30}"
SQLCMD_BIN="/opt/mssql-tools18/bin/sqlcmd"

TIMESTAMP="$(date -u +%Y%m%d_%H%M%S)"
LOG_FILE="${BACKUP_DIR}/backup_turnoshift.log"

mkdir -p "${BACKUP_DIR}"

log() {
    printf '[%s] [%s] %s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$1" "$2" | tee -a "${LOG_FILE}"
}

if [[ "${BACKUP_TYPE}" != "FULL" && "${BACKUP_TYPE}" != "DIFF" ]]; then
    log "ERROR" "Tipo de respaldo inválido: ${BACKUP_TYPE}. Use FULL o DIFF."
    exit 1
fi

BACKUP_FILENAME="${DB_NAME}_${BACKUP_TYPE}_${TIMESTAMP}.bak"
CONTAINER_BACKUP_PATH="${CONTAINER_BACKUP_DIR}/${BACKUP_FILENAME}"
HOST_BACKUP_PATH="${BACKUP_DIR}/${BACKUP_FILENAME}"

if [[ "${BACKUP_TYPE}" == "FULL" ]]; then
    BACKUP_SQL="BACKUP DATABASE [${DB_NAME}] TO DISK = N'${CONTAINER_BACKUP_PATH}' WITH FORMAT, INIT, COMPRESSION, CHECKSUM, STATS = 10;"
else
    BACKUP_SQL="BACKUP DATABASE [${DB_NAME}] TO DISK = N'${CONTAINER_BACKUP_PATH}' WITH DIFFERENTIAL, INIT, COMPRESSION, CHECKSUM, STATS = 10;"
fi

log "INFO" "Iniciando respaldo ${BACKUP_TYPE} para la base de datos ${DB_NAME}..."

docker exec "${DB_CONTAINER}" mkdir -p "${CONTAINER_BACKUP_DIR}"

if ! docker exec -e "SQLCMDPASSWORD=${DB_PASSWORD}" "${DB_CONTAINER}" \
    "${SQLCMD_BIN}" -C -S localhost -U "${DB_USER}" -b -Q "${BACKUP_SQL}" >> "${LOG_FILE}" 2>&1; then
    log "ERROR" "Fallo al ejecutar BACKUP DATABASE (${BACKUP_TYPE}) en ${DB_NAME}."
    exit 2
fi

log "INFO" "Verificando integridad del respaldo mediante RESTORE VERIFYONLY..."
VERIFY_SQL="RESTORE VERIFYONLY FROM DISK = N'${CONTAINER_BACKUP_PATH}' WITH CHECKSUM;"

if ! docker exec -e "SQLCMDPASSWORD=${DB_PASSWORD}" "${DB_CONTAINER}" \
    "${SQLCMD_BIN}" -C -S localhost -U "${DB_USER}" -b -Q "${VERIFY_SQL}" >> "${LOG_FILE}" 2>&1; then
    log "ERROR" "La verificación de integridad RESTORE VERIFYONLY falló para ${BACKUP_FILENAME}."
    exit 3
fi

docker cp "${DB_CONTAINER}:${CONTAINER_BACKUP_PATH}" "${HOST_BACKUP_PATH}"
docker exec "${DB_CONTAINER}" rm -f "${CONTAINER_BACKUP_PATH}"

sha256sum "${HOST_BACKUP_PATH}" > "${HOST_BACKUP_PATH}.sha256"
chmod 600 "${HOST_BACKUP_PATH}" "${HOST_BACKUP_PATH}.sha256"

log "INFO" "Respaldo completado y verificado: ${HOST_BACKUP_PATH}"

# Política de retención: eliminar archivos .bak y .sha256 anteriores a RETENTION_DAYS
DELETED_COUNT="$(find "${BACKUP_DIR}" -maxdepth 1 -type f \( -name "${DB_NAME}_*.bak" -o -name "${DB_NAME}_*.sha256" \) -mtime +"${RETENTION_DAYS}" -print -delete | wc -l)"
log "INFO" "Limpieza de retención (${RETENTION_DAYS} días): ${DELETED_COUNT} archivo(s) eliminado(s)."
