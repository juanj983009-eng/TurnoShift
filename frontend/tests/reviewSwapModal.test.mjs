/**
 * TurnoShift — Verificación de estado válido e invalidado en ReviewSwapModal
 */

import test, { after } from 'node:test';
import assert from 'node:assert/strict';
import esbuild from 'esbuild';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';
import { unlinkSync, existsSync } from 'node:fs';

const __filename = fileURLToPath(import.meta.url);
const __dirname = dirname(__filename);
const tempOutputPath = resolve(__dirname, './.tmp_ReviewSwapModal.mjs');

const cssShim = {
  name: 'css-shim',
  setup(build) {
    build.onResolve({ filter: /\.css$/ }, args => ({ path: args.path, namespace: 'css-shim' }));
    build.onLoad({ filter: /.*/, namespace: 'css-shim' }, () => ({ contents: '' }));
  }
};

await esbuild.build({
  entryPoints: [resolve(__dirname, '../src/pages/swaps/ReviewSwapModal.tsx')],
  bundle: true,
  outfile: tempOutputPath,
  format: 'esm',
  packages: 'external',
  plugins: [cssShim]
});

const { explainSwapInvalidation, getSwapReviewState } = await import('./.tmp_ReviewSwapModal.mjs');

after(() => {
  if (existsSync(tempOutputPath)) {
    try {
      unlinkSync(tempOutputPath);
    } catch {}
  }
});

test('solicitud válida permite aprobar y rechazar según availableActions', () => {
  const state = getSwapReviewState(
    {
      status: 'PENDIENTE_SUPERVISOR',
      resolutionCode: null,
      resolutionNote: null,
      availableActions: ['APPROVE_PREVIEW', 'APPROVE', 'REJECT']
    },
    {
      canProceed: true,
      validationFingerprint: 'fp-1',
      blockers: [],
      warnings: [],
      requirements: { reasonRequired: false }
    },
    null
  );

  assert.equal(state.isInvalidated, false);
  assert.equal(state.canApproveFlag, true);
  assert.equal(state.canReject, true);
  assert.equal(state.invalidationDetail, null);
});

test('solicitud invalidada bloquea aprobación y conserva rechazar solo si REJECT está disponible', () => {
  const withoutReject = getSwapReviewState(
    {
      status: 'INVALIDADA',
      resolutionCode: 'SWAP_INVALIDATED',
      resolutionNote: 'Turno modificado',
      availableActions: []
    },
    null,
    null
  );

  assert.equal(withoutReject.isInvalidated, true);
  assert.equal(withoutReject.canReject, false);
  assert.match(withoutReject.invalidationDetail, /modificado o reasignado/i);

  const withReject = getSwapReviewState(
    {
      status: 'PENDIENTE_SUPERVISOR',
      resolutionCode: null,
      resolutionNote: null,
      availableActions: ['REJECT']
    },
    {
      canProceed: false,
      validationFingerprint: 'fp-2',
      blockers: [{ code: 'MIN_REST_VIOLATION', message: 'Descanso < 11h' }],
      warnings: [],
      requirements: { reasonRequired: false }
    },
    null
  );

  assert.equal(withReject.isInvalidated, true);
  assert.equal(withReject.canReject, true);
  assert.match(withReject.invalidationDetail, /descanso mínimo/i);
});

test('explainSwapInvalidation conserva detalle cuando el código es desconocido', () => {
  assert.equal(
    explainSwapInvalidation('CUSTOM_CODE_X', 'Detalle original del servidor'),
    'Detalle original del servidor'
  );
});
