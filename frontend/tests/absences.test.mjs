/**
 * TurnoShift — Verificación de Lógica de Solicitudes de Ausencia
 * Comprueba el comportamiento REAL del código de producción:
 * - absenceUtils.resolveIdempotencyKey
 * - absenceUtils.handleIdempotencyError
 * - absenceUtils.getAbsenceStatusBadge
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import {
  resolveIdempotencyKey,
  handleIdempotencyError,
  getAbsenceStatusBadge,
  formatAbsencePeriod,
  formatAbsenceRequestedDate
} from '../src/utils/absenceUtils.ts';
import { ApiProblemError } from '../src/types/api.ts';

test('Producción: resolveIdempotencyKey genera clave nueva o reutiliza según firma de intención', () => {
  let counter = 1;
  const mockGen = () => `test-key-${counter++}`;

  // 1. Primera intención
  const res1 = resolveIdempotencyKey(null, 'solicitud-vacaciones-2027-02-01', mockGen);
  assert.equal(res1.key, 'test-key-1');
  assert.equal(res1.isReused, false);
  assert.equal(res1.state.signature, 'solicitud-vacaciones-2027-02-01');

  // 2. Reintento con la misma intención exacta -> Debe reutilizar la clave existente
  const res2 = resolveIdempotencyKey(res1.state, 'solicitud-vacaciones-2027-02-01', mockGen);
  assert.equal(res2.key, 'test-key-1');
  assert.equal(res2.isReused, true);

  // 3. Cambio de intención (ej. otra fecha) -> Genera nueva clave
  const res3 = resolveIdempotencyKey(res1.state, 'solicitud-vacaciones-2027-02-02', mockGen);
  assert.equal(res3.key, 'test-key-2');
  assert.equal(res3.isReused, false);
});

test('Producción: handleIdempotencyError conserva clave ante fallo de red y la limpia ante respuesta del servidor', () => {
  const pendingState = { signature: 'sign-1', key: 'key-1' };

  // 1. Error de red de ApiProblemError -> Conserva estado para reintento
  const networkError = ApiProblemError.createNetworkError();
  const kept1 = handleIdempotencyError(pendingState, networkError);
  assert.deepEqual(kept1, pendingState);

  // 2. Error genérico TypeError de fetch (falla de red nativa) -> Conserva estado
  const genericError = new TypeError('Failed to fetch');
  const kept2 = handleIdempotencyError(pendingState, genericError);
  assert.deepEqual(kept2, pendingState);

  // 3. Respuesta definitiva HTTP 409 o 400 del servidor -> Limpia estado (no reintentar ciegamente)
  const serverConflictError = new ApiProblemError({
    type: 'urn:turnoshift:error:conflict',
    title: 'Conflicto',
    status: 409,
    detail: 'Ya existe una solicitud'
  });
  const cleared = handleIdempotencyError(pendingState, serverConflictError);
  assert.equal(cleared, null);
});

test('Producción: getAbsenceStatusBadge mapea correctamente estados de ausencia a etiquetas y badges', () => {
  assert.deepEqual(getAbsenceStatusBadge('PENDIENTE'), {
    label: 'Pendiente',
    className: 'badge-warning'
  });
  assert.deepEqual(getAbsenceStatusBadge('APROBADA'), {
    label: 'Aprobada',
    className: 'badge-success'
  });
  assert.deepEqual(getAbsenceStatusBadge('RECHAZADA'), {
    label: 'Rechazada',
    className: 'badge-error'
  });
  assert.deepEqual(getAbsenceStatusBadge('CANCELADA'), {
    label: 'Retirada',
    className: 'badge-neutral'
  });
});

test('Producción: formatAbsencePeriod formatea día completo, por horas, varios días y no asume 00:00-00:00 como día completo', () => {
  const tz = 'America/Lima';

  // 1. Día completo (vacaciones de 1 día: 2026-12-08 00:00 a 2026-12-09 00:00 en Lima)
  assert.equal(
    formatAbsencePeriod(
      {
        reasonCode: 'VACACIONES',
        startsAt: '2026-12-08T05:00:00Z',
        endsAt: '2026-12-09T05:00:00Z',
        vacationBreakdown: [{ periodYear: 2026, daysRequested: 1 }]
      },
      tz
    ),
    'Martes 8 de diciembre · Todo el día'
  );

  // 2. Varios días completos (vacaciones 8 al 10 de diciembre)
  assert.equal(
    formatAbsencePeriod(
      {
        reasonCode: 'VACACIONES',
        startsAt: '2026-12-08T05:00:00Z',
        endsAt: '2026-12-11T05:00:00Z',
        vacationBreakdown: [{ periodYear: 2026, daysRequested: 3 }]
      },
      tz
    ),
    'Martes 8 de diciembre – Jueves 10 de diciembre · Todo el día'
  );

  // 3. Por horas en el mismo día (09:00 a 13:00 en Lima)
  assert.equal(
    formatAbsencePeriod(
      {
        reasonCode: 'PERMISO_PERSONAL',
        startsAt: '2026-12-08T14:00:00Z',
        endsAt: '2026-12-08T18:00:00Z'
      },
      tz
    ),
    'Martes 8 de diciembre · 09:00 – 13:00'
  );

  // 4. Por horas terminando otro día (22:00 a 06:00 del día siguiente en Lima)
  assert.equal(
    formatAbsencePeriod(
      {
        reasonCode: 'MEDICO',
        startsAt: '2026-12-09T03:00:00Z',
        endsAt: '2026-12-09T11:00:00Z'
      },
      tz
    ),
    'Martes 8 de diciembre, 22:00 – Miércoles 9 de diciembre, 06:00'
  );

  // 5. Permiso por horas 00:00–00:00 de otro tipo NO se interpreta como "Todo el día"
  assert.equal(
    formatAbsencePeriod(
      {
        reasonCode: 'PERMISO_PERSONAL',
        startsAt: '2026-12-08T05:00:00Z',
        endsAt: '2026-12-09T05:00:00Z'
      },
      tz
    ),
    'Martes 8 de diciembre, 00:00 – Miércoles 9 de diciembre, 00:00'
  );
});

test('Producción: formatAbsenceRequestedDate formatea fecha de solicitud sin día de semana', () => {
  assert.equal(
    formatAbsenceRequestedDate('2026-11-28T15:30:00Z', 'America/Lima'),
    '28 de noviembre'
  );
});
