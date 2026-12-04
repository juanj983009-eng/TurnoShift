import test, { after } from 'node:test';
import assert from 'node:assert/strict';
import esbuild from 'esbuild';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';
import { execSync } from 'node:child_process';
import { unlinkSync, existsSync, writeFileSync } from 'node:fs';

const __filename = fileURLToPath(import.meta.url);
const __dirname = dirname(__filename);
const tempOutputPath = resolve(__dirname, './.tmp_RotationProjectionModal.mjs');
const tempBrowserEntryPath = resolve(__dirname, './.tmp_rot_proj_browser.tsx');
const tempBrowserHtmlPath = resolve(__dirname, './.tmp_rot_proj_browser.html');

const cssShim = {
  name: 'css-shim',
  setup(build) {
    build.onResolve({ filter: /\.css$/ }, (args) => ({ path: args.path, namespace: 'css-shim' }));
    build.onLoad({ filter: /.*/, namespace: 'css-shim' }, () => ({ contents: '' }));
  }
};

await esbuild.build({
  stdin: {
    contents: `export { canApplyRotationProjection, formatShiftOriginLabel, formatBlockingErrorForDisplay } from './src/pages/planning/RotationProjectionModal.tsx';`,
    resolveDir: resolve(__dirname, '..'),
    loader: 'tsx'
  },
  bundle: true,
  outfile: tempOutputPath,
  format: 'esm',
  packages: 'external',
  plugins: [cssShim]
});

const { canApplyRotationProjection, formatShiftOriginLabel, formatBlockingErrorForDisplay } = await import(
  './.tmp_RotationProjectionModal.mjs'
);

after(() => {
  for (const p of [tempOutputPath, tempBrowserEntryPath, tempBrowserHtmlPath]) {
    if (existsSync(p)) {
      try {
        unlinkSync(p);
      } catch {}
    }
  }
});

test('canApplyRotationProjection bloquea propuesta vacía, error 409 o carga', () => {
  assert.equal(canApplyRotationProjection(null, false, false, false), false);
  assert.equal(canApplyRotationProjection({ canApply: true, proposedShifts: [] }, false, false, false), false);
  assert.equal(
    canApplyRotationProjection({ canApply: false, proposedShifts: [{}] }, false, false, false),
    false
  );
  assert.equal(
    canApplyRotationProjection({ canApply: true, proposedShifts: [{}] }, false, false, true),
    false
  );
  assert.equal(
    canApplyRotationProjection({ canApply: true, proposedShifts: [{}] }, true, false, false),
    false
  );
  assert.equal(
    canApplyRotationProjection({ canApply: true, proposedShifts: [{}] }, false, false, false),
    true
  );
});

test('formatShiftOriginLabel traduce orígenes de turnos a etiquetas legibles', () => {
  assert.equal(formatShiftOriginLabel('MANUAL').label, 'Manual');
  assert.equal(formatShiftOriginLabel('ROTATION').label, 'Rotación');
  assert.equal(formatShiftOriginLabel('ASSISTED').label, 'Asistido');
});

test('formatBlockingErrorForDisplay traduce SHIFT_OVERLAP y MINIMUM_REST_VIOLATION con horarios locales y guía', () => {
  const overlap = formatBlockingErrorForDisplay(
    {
      employeeId: 'emp-1',
      code: 'SHIFT_OVERLAP',
      message: 'El colaborador tiene dos turnos que se solapan en el tiempo',
      details: {
        conflictStartsAt: '2026-12-07T12:00:00Z',
        conflictEndsAt: '2026-12-07T17:00:00Z'
      }
    },
    'Carlos Mendoza',
    'America/Lima'
  );
  assert.equal(overlap.title, 'Solapamiento de turnos');
  assert.equal(overlap.employeeLabel, 'Carlos Mendoza');
  assert.match(overlap.scheduleDetails[0], /07:00/);
  assert.match(overlap.scheduleDetails[0], /12:00/);

  const rest = formatBlockingErrorForDisplay(
    {
      employeeId: 'emp-2',
      code: 'MINIMUM_REST_VIOLATION',
      message: 'El descanso entre turnos (540 min) no alcanza el mínimo continuo requerido (720 min)',
      details: {
        restMinutes: 540,
        requiredRestMinutes: 720,
        precedingShiftEnd: '2026-12-07T03:00:00Z',
        followingShiftStart: '2026-12-07T12:00:00Z',
        conflictingSiteName: 'Sede Surco'
      }
    },
    'Mario Casas',
    'America/Lima'
  );
  assert.equal(rest.title, 'Descanso mínimo entre turnos insuficiente');
  assert.equal(rest.employeeLabel, 'Mario Casas');
  assert.match(rest.scheduleDetails[0], /22:00/);
  assert.match(rest.scheduleDetails[1], /07:00/);
  assert.match(rest.scheduleDetails[2], /540 min/);
  assert.match(rest.resolutionHint, /10:00/);
});

test('RotationProjectionModal renderiza estados con turnos, vacío, 409 y pestañas en navegador', async () => {
  const clientScript = `
    import React from 'react';
    import { createRoot } from 'react-dom/client';
    import { RotationProjectionModal } from '../src/pages/planning/RotationProjectionModal.tsx';

    let mode = 'with_shifts';
    window.fetch = async (url) => {
      if (String(url).includes('/apply')) {
        return new Response(JSON.stringify({ status: 409, title: 'Conflict', detail: 'Borrador desactualizado en servidor' }), {
          status: 409,
          headers: { 'Content-Type': 'application/problem+json' }
        });
      }
      if (mode === 'with_shifts') {
        return new Response(
          JSON.stringify({
            draftId: 'd1',
            siteId: 's1',
            weekStart: '2027-01-18',
            draftLockVersion: 3,
            previewFingerprintHex: 'aa11bb22cc33dd44',
            preservedCount: 1,
            projectedCount: 1,
            proposedShifts: [
              {
                employeeId: 'emp-1',
                positionId: 'pos-1',
                startsAt: '2027-01-19T13:00:00Z',
                endsAt: '2027-01-19T21:00:00Z',
                durationMinutes: 480,
                plannedBreaks: []
              }
            ],
            preservedShifts: [
              {
                id: 'sh-1',
                employeeId: 'emp-2',
                positionId: 'pos-1',
                startsAt: '2027-01-18T13:00:00Z',
                endsAt: '2027-01-18T21:00:00Z',
                durationMinutes: 480,
                origin: 'MANUAL',
                plannedBreaks: []
              }
            ],
            warnings: [],
            blockingErrors: [],
            canApply: true
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      return new Response(
        JSON.stringify({
          draftId: 'd1',
          siteId: 's1',
          weekStart: '2027-01-18',
          draftLockVersion: 4,
          previewFingerprintHex: 'ee55ff6600112233',
          preservedCount: 1,
          projectedCount: 0,
          proposedShifts: [],
          preservedShifts: [],
          warnings: [],
          blockingErrors: [],
          canApply: true
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      );
    };

    const waitFor = async (fn) => {
      for (let i = 0; i < 60; i++) {
        const res = fn();
        if (res) return res;
        await new Promise((r) => setTimeout(r, 30));
      }
      throw new Error('Timeout');
    };

    const root = createRoot(document.getElementById('app'));
    root.render(
      React.createElement(RotationProjectionModal, {
        isOpen: true,
        draftId: 'd1',
        siteId: 's1',
        weekStart: '2027-01-18',
        timeZone: 'America/Lima',
        employees: [
          { id: 'emp-1', displayName: 'Jose Andoni', code: 'EMP-002', isActive: true },
          { id: 'emp-2', displayName: 'Carlos Mendoza', code: 'EMP-001', isActive: true }
        ],
        positions: [{ id: 'pos-1', name: 'Barista', code: 'CAF-01', isActive: true }],
        onClose: () => {},
        onApplied: () => {}
      })
    );

    async function runTest() {
      const results = [];
      try {
        await waitFor(() => document.querySelector('[role="dialog"]')?.textContent?.includes('Jose Andoni'));
        const dialogText = document.querySelector('[role="dialog"]').textContent;
        results.push('NO_JARGON:' + !dialogText.includes('PRESERVE_EXISTING'));
        results.push('PLAIN_MODE:' + dialogText.includes('Se conservarán los turnos existentes'));

        const preservedTab = await waitFor(() => document.getElementById('rot-tab-preserved'));
        preservedTab.click();
        await waitFor(() => document.body.textContent.includes('Carlos Mendoza') && document.body.textContent.includes('Manual'));
        results.push('PRESERVED_TAB_OK:true');

        mode = 'empty';
        const refreshBtn = await waitFor(() => Array.from(document.querySelectorAll('button')).find((b) => b.textContent.includes('Actualizar previsualización')));
        refreshBtn.click();
        const proposedTab = await waitFor(() => document.getElementById('rot-tab-proposed'));
        proposedTab.click();
        await waitFor(() => document.body.textContent.includes('No hay nuevos turnos proyectados'));
        const applyBtn = Array.from(document.querySelectorAll('button')).find((b) => b.textContent.includes('Aplicar Proyección'));
        results.push('EMPTY_DISABLED:' + Boolean(applyBtn && applyBtn.disabled));
      } catch (e) {
        results.push('ERROR:' + (e.message || String(e)));
      }
      const out = document.createElement('div');
      out.id = 'test-out';
      out.textContent = results.join('|');
      document.body.appendChild(out);
    }
    runTest();
  `;

  writeFileSync(tempBrowserEntryPath, clientScript);
  const buildResult = await esbuild.build({
    entryPoints: [tempBrowserEntryPath],
    bundle: true,
    write: false,
    format: 'iife',
    plugins: [cssShim],
    define: { 'process.env.NODE_ENV': '"development"' }
  });

  writeFileSync(
    tempBrowserHtmlPath,
    `<!DOCTYPE html><html><head><meta charset="utf-8"></head><body><div id="app"></div><script>${buildResult.outputFiles[0].text}</script></body></html>`
  );

  const edgePath = 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe';
  const fileUrl = 'file:///' + tempBrowserHtmlPath.replace(/\\/g, '/');
  const dom = execSync(`"${edgePath}" --headless=new --virtual-time-budget=10000 --dump-dom "${fileUrl}"`, {
    encoding: 'utf-8',
    maxBuffer: 25 * 1024 * 1024
  });

  const outMatch = dom.match(/<div id="test-out">([^<]*)<\/div>/);
  const outText = outMatch ? outMatch[1] : 'NO_TEST_OUT';
  assert.match(outText, /NO_JARGON:true/);
  assert.match(outText, /PLAIN_MODE:true/);
  assert.match(outText, /PRESERVED_TAB_OK:true/);
  assert.match(outText, /EMPTY_DISABLED:true/);
});
