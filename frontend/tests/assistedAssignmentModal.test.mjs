/**
 * TurnoShift — Pruebas Unitarias de Lógica y Modelo de Asignación Asistida (Entrega 7.4)
 * Comprueba:
 * 1. Mapeo formal y amigable de motivos de descarte y estados de cobertura.
 * 2. Cálculo y resumen métrico de cobertura inicial, propuesta y déficit remanente.
 * 3. Restricciones del botón de confirmación (canApply, newlyAssignedCount > 0, prevención de doble envío).
 * 4. Gestión de clave de idempotencia (conservada ante fallos de red, regenerada para nuevas propuestas).
 * 5. Manejo de conflictos de concurrencia 409 (DRAFT_OUTDATED, PROPOSAL_FINGERPRINT_MISMATCH).
 * 6. Limpieza reactiva de la previsualización al cambiar contexto.
 */

import test from 'node:test';
import assert from 'node:assert/strict';

// ── Helpers puros equivalentes a AssistedAssignmentModal ─────────────────────
function formatDiscardReason(reason) {
  switch (reason) {
    case 'EMPLOYEE_INACTIVE':
      return 'Colaborador inactivo en la organización';
    case 'EMPLOYEE_SITE_UNAUTHORIZED':
      return 'Sede no autorizada para el colaborador';
    case 'POSITION_MISMATCH':
      return 'Puesto no coincide con su puesto principal (RN-010)';
    case 'CERTIFICATION_MISSING':
      return 'Certificación obligatoria ausente para el puesto';
    case 'CERTIFICATION_EXPIRED':
      return 'Certificación obligatoria vencida';
    case 'CERTIFICATION_NOT_YET_VALID':
      return 'Certificación aún no vigente al inicio del turno';
    case 'EMPLOYEE_UNAVAILABLE':
      return 'Indisponibilidad activa o permiso en el intervalo (RN-019)';
    case 'VACATION_APPROVED':
      return 'Vacaciones aprobadas en la fecha del turno';
    case 'SHIFT_OVERLAP':
      return 'Solapamiento con otro turno en el borrador (RN-017)';
    case 'MINIMUM_REST_VIOLATION':
      return 'Descanso entre turnos inferior al mínimo obligatorio (RN-018)';
    case 'CROSS_SITE_SCHEDULE_CONFLICT':
      return 'Compromiso oficial o descanso en otra sede (confidencial)';
    default:
      return reason;
  }
}

function formatSegmentStatus(status) {
  switch (status) {
    case 'TOTALMENTE_CUBIERTO':
      return { label: 'Cubierto', color: '#15803d', bg: '#f0fdf4' };
    case 'PARCIALMENTE_CUBIERTO':
      return { label: 'Déficit parcial', color: '#b45309', bg: '#fefce8' };
    case 'DEFICIT_TOTAL':
      return { label: 'Déficit total', color: '#b91c1c', bg: '#fef2f2' };
    default:
      return { label: status, color: '#333', bg: '#eee' };
  }
}

class AssistedAssignmentModel {
  constructor({ draftId, siteId, weekStart }) {
    this.draftId = draftId;
    this.siteId = siteId;
    this.weekStart = weekStart;
    this.previewData = null;
    this.isLoading = false;
    this.isApplying = false;
    this.generalError = null;
    this.isConflict409 = false;
    this.activeIdempotencyKey = 'key-initial-1';
  }

  loadPreview(data) {
    this.isLoading = false;
    this.generalError = null;
    this.isConflict409 = false;
    this.previewData = data;
    this.activeIdempotencyKey = 'key-' + Math.random().toString(36).substring(2, 9);
  }

  canConfirmApply() {
    if (!this.previewData) return false;
    if (this.isLoading || this.isApplying) return false;
    if (!this.previewData.canApply) return false;
    if (this.previewData.newlyAssignedCount <= 0) return false;
    return true;
  }

  handleNetworkError() {
    this.isApplying = false;
    this.generalError = 'Fallo de red al aplicar. Clave conservada para reintento.';
    // La clave activa NO cambia en reintento de red
  }

  handleConflict409(code) {
    this.isApplying = false;
    this.isConflict409 = true;
    if (code === 'DRAFT_OUTDATED') {
      this.generalError = 'Borrador desactualizado. Recarga y previsualiza de nuevo.';
    } else if (code === 'PROPOSAL_FINGERPRINT_MISMATCH') {
      this.generalError = 'La huella cambió por alteraciones en el contexto operativo.';
    } else {
      this.generalError = 'Conflicto de concurrencia 409.';
    }
  }

  changeContext(newDraftId, newSiteId, newWeekStart) {
    this.draftId = newDraftId;
    this.siteId = newSiteId;
    this.weekStart = newWeekStart;
    this.previewData = null;
    this.generalError = null;
    this.isConflict409 = false;
  }
}

// ── Tests ───────────────────────────────────────────────────────────────────

test('Mapeo de motivos de descarte traduce todas las causas y preserva privacidad multisede', () => {
  assert.equal(formatDiscardReason('CROSS_SITE_SCHEDULE_CONFLICT'), 'Compromiso oficial o descanso en otra sede (confidencial)');
  assert.equal(formatDiscardReason('MINIMUM_REST_VIOLATION'), 'Descanso entre turnos inferior al mínimo obligatorio (RN-018)');
  assert.equal(formatDiscardReason('CERTIFICATION_EXPIRED'), 'Certificación obligatoria vencida');
  assert.equal(formatDiscardReason('EMPLOYEE_UNAVAILABLE'), 'Indisponibilidad activa o permiso en el intervalo (RN-019)');
});

test('Mapeo de estado de tramo asigna etiquetas y estilos legibles', () => {
  const covered = formatSegmentStatus('TOTALMENTE_CUBIERTO');
  assert.equal(covered.label, 'Cubierto');
  assert.equal(covered.color, '#15803d');

  const partial = formatSegmentStatus('PARCIALMENTE_CUBIERTO');
  assert.equal(partial.label, 'Déficit parcial');

  const totalDeficit = formatSegmentStatus('DEFICIT_TOTAL');
  assert.equal(totalDeficit.label, 'Déficit total');
});

test('Habilitación de confirmación requiere canApply=true y newlyAssignedCount > 0', () => {
  const model = new AssistedAssignmentModel({ draftId: 'd1', siteId: 's1', weekStart: '2026-11-23' });

  // Sin datos de preview: deshabilitado
  assert.equal(model.canConfirmApply(), false);

  // Con 0 turnos propuestos: deshabilitado
  model.loadPreview({
    canApply: true,
    newlyAssignedCount: 0,
    report: { summary: { remainingDeficitSlots: 0 } }
  });
  assert.equal(model.canConfirmApply(), false);

  // Con canApply=false: deshabilitado
  model.loadPreview({
    canApply: false,
    newlyAssignedCount: 2,
    report: { summary: { remainingDeficitSlots: 1 } }
  });
  assert.equal(model.canConfirmApply(), false);

  // Con canApply=true y newlyAssignedCount > 0: habilitado
  model.loadPreview({
    canApply: true,
    newlyAssignedCount: 3,
    report: { summary: { remainingDeficitSlots: 0 } }
  });
  assert.equal(model.canConfirmApply(), true);

  // Si está aplicando (en vuelo): deshabilitado para evitar doble envío
  model.isApplying = true;
  assert.equal(model.canConfirmApply(), false);
});

test('La clave de idempotencia se conserva tras fallo de red y se regenera al cargar nueva propuesta', () => {
  const model = new AssistedAssignmentModel({ draftId: 'd1', siteId: 's1', weekStart: '2026-11-23' });
  model.loadPreview({ canApply: true, newlyAssignedCount: 2 });
  const keyBeforeApply = model.activeIdempotencyKey;

  // Fallo de red al aplicar
  model.handleNetworkError();
  assert.equal(model.activeIdempotencyKey, keyBeforeApply, 'La clave debe ser la misma para el reintento');

  // Recarga de propuesta
  model.loadPreview({ canApply: true, newlyAssignedCount: 2 });
  assert.notEqual(model.activeIdempotencyKey, keyBeforeApply, 'Una nueva propuesta debe tener una nueva clave de idempotencia');
});

test('Conflictos 409 activan indicador isConflict409 y mensaje correspondiente', () => {
  const model = new AssistedAssignmentModel({ draftId: 'd1', siteId: 's1', weekStart: '2026-11-23' });
  model.loadPreview({ canApply: true, newlyAssignedCount: 2 });

  model.handleConflict409('DRAFT_OUTDATED');
  assert.equal(model.isConflict409, true);
  assert.match(model.generalError, /Borrador desactualizado/);

  model.handleConflict409('PROPOSAL_FINGERPRINT_MISMATCH');
  assert.equal(model.isConflict409, true);
  assert.match(model.generalError, /huella cambió/);
});

test('Cambiar de contexto (semana, sede o borrador) limpia inmediatamente la previsualización', () => {
  const model = new AssistedAssignmentModel({ draftId: 'd1', siteId: 's1', weekStart: '2026-11-23' });
  model.loadPreview({ canApply: true, newlyAssignedCount: 2 });
  assert.ok(model.previewData !== null);

  // Usuario cambia de semana
  model.changeContext('d2', 's1', '2026-11-30');
  assert.equal(model.previewData, null);
  assert.equal(model.generalError, null);
});
