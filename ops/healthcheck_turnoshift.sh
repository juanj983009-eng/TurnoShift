#!/usr/bin/env bash
# =============================================================================
# TurnoShift — Verificación de Salud y Reinicio Preventivo
# =============================================================================
# Verifica la disponibilidad del endpoint de salud del backend y la conectividad
# básica. Si falla tras los reintentos configurados, reinicia el contenedor.
#
# Variables de entorno opcionales:
#   TURNOSHIFT_HEALTH_URL        URL del endpoint (defecto: http://127.0.0.1:8081/api/health)
#   TURNOSHIFT_BACKEND_CONTAINER Nombre del contenedor backend (defecto: turns-backend)
#   TURNOSHIFT_MAX_RETRIES       Reintentos antes de reiniciar (defecto: 3)
#   TURNOSHIFT_RETRY_DELAY_SEC   Espera entre reintentos (defecto: 5)
#   TURNOSHIFT_HEALTH_LOG        Archivo de log (defecto: /var/log/turnoshift/healthcheck.log)
# =============================================================================

set -euo pipefail

HEALTH_URL="${TURNOSHIFT_HEALTH_URL:-http://127.0.0.1:8081/api/health}"
BACKEND_CONTAINER="${TURNOSHIFT_BACKEND_CONTAINER:-turns-backend}"
MAX_RETRIES="${TURNOSHIFT_MAX_RETRIES:-3}"
RETRY_DELAY="${TURNOSHIFT_RETRY_DELAY_SEC:-5}"
LOG_FILE="${TURNOSHIFT_HEALTH_LOG:-/var/log/turnoshift/healthcheck.log}"

mkdir -p "$(dirname "${LOG_FILE}")"

log() {
    printf '[%s] [%s] %s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$1" "$2" | tee -a "${LOG_FILE}"
}

attempt=1
while [[ "${attempt}" -le "${MAX_RETRIES}" ]]; do
    HTTP_STATUS="$(curl -fsS -o /dev/null -w '%{http_code}' --max-time 5 "${HEALTH_URL}" 2>/dev/null || echo "000")"
    if [[ "${HTTP_STATUS}" == "200" ]]; then
        log "INFO" "Servicio saludable (HTTP 200) en ${HEALTH_URL}."
        exit 0
    fi
    log "WARN" "Intento ${attempt}/${MAX_RETRIES} fallido en ${HEALTH_URL} (HTTP ${HTTP_STATUS})."
    if [[ "${attempt}" -lt "${MAX_RETRIES}" ]]; then
        sleep "${RETRY_DELAY}"
    fi
    attempt=$((attempt + 1))
done

log "ERROR" "El servicio no respondió tras ${MAX_RETRIES} intentos. Ejecutando reinicio preventivo de ${BACKEND_CONTAINER}..."
if docker restart "${BACKEND_CONTAINER}" >> "${LOG_FILE}" 2>&1; then
    log "INFO" "Reinicio preventivo de ${BACKEND_CONTAINER} ejecutado correctamente."
    exit 0
else
    log "ERROR" "Fallo al reiniciar el contenedor ${BACKEND_CONTAINER}."
    exit 1
fi
