/**
 * TurnoShift — Verificación de prepareTemplateShifts en PlanningTemplatesSection
 */

import test, { after } from 'node:test';
import assert from 'node:assert/strict';
import esbuild from 'esbuild';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';
import { unlinkSync, existsSync } from 'node:fs';

const __filename = fileURLToPath(import.meta.url);
const __dirname = dirname(__filename);
const tempOutputPath = resolve(__dirname, './.tmp_PlanningTemplatesSection.mjs');

const cssShim = {
  name: 'css-shim',
  setup(build) {
    build.onResolve({ filter: /\.css$/ }, args => ({ path: args.path, namespace: 'css-shim' }));
    build.onLoad({ filter: /.*/, namespace: 'css-shim' }, () => ({ contents: '' }));
  }
};

await esbuild.build({
  entryPoints: [resolve(__dirname, '../src/pages/configuration/PlanningTemplatesSection.tsx')],
  bundle: true,
  outfile: tempOutputPath,
  format: 'esm',
  packages: 'external',
  plugins: [cssShim]
});

const { prepareTemplateShifts } = await import('./.tmp_PlanningTemplatesSection.mjs');

after(() => {
  if (existsSync(tempOutputPath)) {
    try {
      unlinkSync(tempOutputPath);
    } catch {}
  }
});

test('prepareTemplateShifts ordena por día y hora de inicio, y oculta columnas vacías', () => {
  const { shifts, hasPositions, hasEmployees } = prepareTemplateShifts([
    {
      id: '2',
      templateId: 't1',
      startDayOffset: 2,
      startTime: '14:00:00',
      endDayOffset: 2,
      endTime: '22:00:00',
      durationMinutes: 480,
      employeeId: '',
      employeeNameSnapshot: '',
      positionId: '',
      positionNameSnapshot: '  '
    },
    {
      id: '1',
      templateId: 't1',
      startDayOffset: 0,
      startTime: '09:00:00',
      endDayOffset: 0,
      endTime: '17:00:00',
      durationMinutes: 480,
      employeeId: '',
      employeeNameSnapshot: '',
      positionId: '',
      positionNameSnapshot: ''
    },
    {
      id: '3',
      templateId: 't1',
      startDayOffset: 0,
      startTime: '07:00:00',
      endDayOffset: 0,
      endTime: '15:00:00',
      durationMinutes: 480,
      employeeId: '',
      employeeNameSnapshot: '',
      positionId: '',
      positionNameSnapshot: ''
    }
  ]);

  assert.deepEqual(shifts.map((s) => s.id), ['3', '1', '2']);
  assert.equal(hasPositions, false);
  assert.equal(hasEmployees, false);
});

test('prepareTemplateShifts conserva columnas si al menos una fila tiene puesto o colaborador', () => {
  const { hasPositions, hasEmployees } = prepareTemplateShifts([
    {
      id: '1',
      templateId: 't1',
      startDayOffset: 0,
      startTime: '08:00:00',
      endDayOffset: 0,
      endTime: '16:00:00',
      durationMinutes: 480,
      employeeId: 'e1',
      employeeNameSnapshot: 'Carlos Mendoza',
      positionId: '',
      positionNameSnapshot: ''
    },
    {
      id: '2',
      templateId: 't1',
      startDayOffset: 1,
      startTime: '08:00:00',
      endDayOffset: 1,
      endTime: '16:00:00',
      durationMinutes: 480,
      employeeId: '',
      employeeNameSnapshot: '',
      positionId: 'p1',
      positionNameSnapshot: 'Cajero'
    }
  ]);

  assert.equal(hasPositions, true);
  assert.equal(hasEmployees, true);
});
