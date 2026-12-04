import test, { after } from 'node:test';
import assert from 'node:assert/strict';
import esbuild from 'esbuild';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';
import { execSync } from 'node:child_process';
import { unlinkSync, existsSync, writeFileSync } from 'node:fs';

const __filename = fileURLToPath(import.meta.url);
const __dirname = dirname(__filename);
const tempOutputPath = resolve(__dirname, './.tmp_AssistedAssignmentModal.mjs');
const tempBrowserEntryPath = resolve(__dirname, './.tmp_assisted_modal_browser.tsx');
const tempBrowserHtmlPath = resolve(__dirname, './.tmp_assisted_modal_browser.html');

const cssShim = {
  name: 'css-shim',
  setup(build) {
    build.onResolve({ filter: /\.css$/ }, (args) => ({ path: args.path, namespace: 'css-shim' }));
    build.onLoad({ filter: /.*/, namespace: 'css-shim' }, () => ({ contents: '' }));
  }
};

await esbuild.build({
  stdin: {
    contents: `export { getAssistedCoverageState } from './src/pages/planning/AssistedAssignmentModal.tsx';`,
    resolveDir: resolve(__dirname, '..'),
    loader: 'tsx'
  },
  bundle: true,
  outfile: tempOutputPath,
  format: 'esm',
  packages: 'external',
  plugins: [cssShim]
});

const { getAssistedCoverageState } = await import('./.tmp_AssistedAssignmentModal.mjs');

after(() => {
  for (const p of [tempOutputPath, tempBrowserEntryPath, tempBrowserHtmlPath]) {
    if (existsSync(p)) {
      try {
        unlinkSync(p);
      } catch {}
    }
  }
});

test('getAssistedCoverageState distingue los 4 estados de cobertura', () => {
  assert.equal(
    getAssistedCoverageState({
      newlyAssignedCount: 0,
      report: {
        draftId: 'd1',
        siteId: 's1',
        weekStart: '2027-01-18',
        executedAt: '2026-12-04T00:00:00Z',
        segments: [],
        summary: {
          totalRequirements: 0,
          totalRequiredSlots: 0,
          initiallyCoveredSlots: 0,
          assignedByEngineSlots: 0,
          finalCoveredSlots: 0,
          remainingDeficitSlots: 0,
          coveragePercentage: 100
        }
      }
    }),
    'no_requirements'
  );

  assert.equal(
    getAssistedCoverageState({
      newlyAssignedCount: 0,
      report: {
        draftId: 'd1',
        siteId: 's1',
        weekStart: '2026-11-30',
        executedAt: '2026-12-04T00:00:00Z',
        segments: [],
        summary: {
          totalRequirements: 4,
          totalRequiredSlots: 6,
          initiallyCoveredSlots: 6,
          assignedByEngineSlots: 0,
          finalCoveredSlots: 6,
          remainingDeficitSlots: 0,
          coveragePercentage: 100
        }
      }
    }),
    'already_covered'
  );

  assert.equal(
    getAssistedCoverageState({
      newlyAssignedCount: 2,
      report: {
        draftId: 'd1',
        siteId: 's1',
        weekStart: '2026-12-07',
        executedAt: '2026-12-04T00:00:00Z',
        segments: [],
        summary: {
          totalRequirements: 4,
          totalRequiredSlots: 6,
          initiallyCoveredSlots: 3,
          assignedByEngineSlots: 2,
          finalCoveredSlots: 5,
          remainingDeficitSlots: 1,
          coveragePercentage: 83.3
        }
      }
    }),
    'deficit_with_proposals'
  );

  assert.equal(
    getAssistedCoverageState({
      newlyAssignedCount: 0,
      report: {
        draftId: 'd1',
        siteId: 's1',
        weekStart: '2026-12-07',
        executedAt: '2026-12-04T00:00:00Z',
        segments: [],
        summary: {
          totalRequirements: 4,
          totalRequiredSlots: 6,
          initiallyCoveredSlots: 4,
          assignedByEngineSlots: 0,
          finalCoveredSlots: 4,
          remainingDeficitSlots: 2,
          coveragePercentage: 66.7
        }
      }
    }),
    'deficit_no_proposals'
  );
});

test('AssistedAssignmentModal renderiza estados cubierto, déficit con propuesta y déficit sin propuesta en navegador', async () => {
  const clientScript = `
    import React from 'react';
    import { createRoot } from 'react-dom/client';
    import { AssistedAssignmentModal } from '../src/pages/planning/AssistedAssignmentModal.tsx';

    let mode = 'covered';
    const makePayload = () => {
      if (mode === 'covered') {
        return {
          draftId: 'd1',
          siteId: 's1',
          weekStart: '2026-12-07',
          draftLockVersion: 4,
          previewFingerprintHex: 'abcdef1234567890',
          preservedExistingCount: 4,
          newlyAssignedCount: 0,
          proposedAssignments: [],
          warnings: [],
          blockingErrors: [],
          canApply: false,
          report: {
            draftId: 'd1',
            siteId: 's1',
            weekStart: '2026-12-07',
            executedAt: '2026-12-04T17:00:00Z',
            summary: {
              totalRequirements: 2,
              totalRequiredSlots: 4,
              initiallyCoveredSlots: 4,
              assignedByEngineSlots: 0,
              finalCoveredSlots: 4,
              remainingDeficitSlots: 0,
              coveragePercentage: 100
            },
            segments: [
              {
                requirementId: 'req-1',
                positionId: 'pos-1',
                positionName: 'Barista',
                date: '2026-12-07',
                startTime: '08:00:00',
                endTime: '16:00:00',
                requiredCount: 4,
                initiallyCoveredCount: 4,
                assignedCount: 0,
                finalCoveredCount: 4,
                remainingDeficit: 0,
                status: 'TOTALMENTE_CUBIERTO',
                assignedEmployees: [],
                discardedCandidates: []
              }
            ]
          }
        };
      }
      if (mode === 'deficit_with_proposals') {
        return {
          draftId: 'd1',
          siteId: 's1',
          weekStart: '2026-12-07',
          draftLockVersion: 5,
          previewFingerprintHex: '1122334455667788',
          preservedExistingCount: 2,
          newlyAssignedCount: 1,
          proposedAssignments: [
            {
              id: 'prop-1',
              assignmentId: 'prop-1',
              employeeId: 'emp-1',
              positionId: 'pos-1',
              startsAt: '2026-12-08T13:00:00Z',
              endsAt: '2026-12-08T21:00:00Z',
              origin: 'ASSISTED',
              plannedBreaks: []
            }
          ],
          warnings: [],
          blockingErrors: [],
          canApply: true,
          report: {
            draftId: 'd1',
            siteId: 's1',
            weekStart: '2026-12-07',
            executedAt: '2026-12-04T17:00:00Z',
            summary: {
              totalRequirements: 2,
              totalRequiredSlots: 4,
              initiallyCoveredSlots: 2,
              assignedByEngineSlots: 1,
              finalCoveredSlots: 3,
              remainingDeficitSlots: 1,
              coveragePercentage: 75
            },
            segments: [
              {
                requirementId: 'req-2',
                positionId: 'pos-1',
                positionName: 'Barista',
                date: '2026-12-08',
                startTime: '08:00:00',
                endTime: '16:00:00',
                requiredCount: 4,
                initiallyCoveredCount: 2,
                assignedCount: 1,
                finalCoveredCount: 3,
                remainingDeficit: 1,
                status: 'PARCIALMENTE_CUBIERTO',
                assignedEmployees: [
                  {
                    employeeId: 'emp-1',
                    displayName: 'Edgar Quispe',
                    shiftStartsAt: '2026-12-08T13:00:00Z',
                    shiftEndsAt: '2026-12-08T21:00:00Z',
                    preferenceMatched: true
                  }
                ],
                discardedCandidates: [
                  {
                    employeeId: 'emp-2',
                    displayName: 'Alberto Ramos',
                    reason: 'MINIMUM_REST_VIOLATION',
                    detail: 'Descanso insuficiente'
                  }
                ]
              }
            ]
          }
        };
      }
      return {
        draftId: 'd1',
        siteId: 's1',
        weekStart: '2026-12-07',
        draftLockVersion: 6,
        previewFingerprintHex: '9988776655443322',
        preservedExistingCount: 2,
        newlyAssignedCount: 0,
        proposedAssignments: [],
        warnings: [],
        blockingErrors: [],
        canApply: false,
        report: {
          draftId: 'd1',
          siteId: 's1',
          weekStart: '2026-12-07',
          executedAt: '2026-12-04T17:00:00Z',
          summary: {
            totalRequirements: 1,
            totalRequiredSlots: 2,
            initiallyCoveredSlots: 0,
            assignedByEngineSlots: 0,
            finalCoveredSlots: 0,
            remainingDeficitSlots: 2,
            coveragePercentage: 0
          },
          segments: [
            {
              requirementId: 'req-3',
              positionId: 'pos-1',
              positionName: 'Cocina',
              date: '2026-12-09',
              startTime: '08:00:00',
              endTime: '16:00:00',
              requiredCount: 2,
              initiallyCoveredCount: 0,
              assignedCount: 0,
              finalCoveredCount: 0,
              remainingDeficit: 2,
              status: 'DEFICIT_TOTAL',
              assignedEmployees: [],
              discardedCandidates: [
                {
                  employeeId: 'emp-2',
                  displayName: 'Alberto Ramos',
                  reason: 'EMPLOYEE_UNAVAILABLE',
                  detail: 'Indisponible'
                }
              ]
            }
          ]
        }
      };
    };

    window.fetch = async (url) => {
      if (String(url).includes('/auth/csrf')) {
        return new Response(JSON.stringify({ token: 'csrf-test' }), { status: 200, headers: { 'Content-Type': 'application/json' } });
      }
      return new Response(JSON.stringify(makePayload()), { status: 200, headers: { 'Content-Type': 'application/json' } });
    };

    const waitFor = async (fn) => {
      for (let i = 0; i < 60; i++) {
        const res = fn();
        if (res) return res;
        await new Promise((r) => setTimeout(r, 30));
      }
      throw new Error('Timeout');
    };

    const mount = document.getElementById('app');
    const root = createRoot(mount);
    root.render(
      React.createElement(AssistedAssignmentModal, {
        isOpen: true,
        draftId: 'd1',
        siteId: 's1',
        weekStart: '2026-12-07',
        timeZone: 'America/Lima',
        employees: [{ id: 'emp-1', displayName: 'Edgar Quispe', code: 'EMP-1', isActive: true }],
        positions: [{ id: 'pos-1', name: 'Barista', code: 'CAF-01', isActive: true }],
        onClose: () => {},
        onApplied: () => {}
      })
    );

    async function runTest() {
      const results = [];
      try {
        await waitFor(() => document.body.textContent.includes('Dotación cubierta con turnos existentes'));
        results.push('COVERED_OK:' + !document.body.textContent.includes('Aplicar Asignación Asistida'));

        mode = 'deficit_with_proposals';
        const revalBtn = await waitFor(() => Array.from(document.querySelectorAll('button')).find((b) => b.textContent.includes('Revalidar')));
        revalBtn.click();

        await waitFor(() => document.body.textContent.includes('Aplicar Asignación Asistida (1)'));
        const propTab = await waitFor(() => document.getElementById('assisted-tab-proposed'));
        propTab.click();
        await waitFor(() => document.body.textContent.includes('Edgar Quispe') && document.body.textContent.includes('Asistido'));
        results.push('DEFICIT_PROPOSAL_OK:true');

        mode = 'deficit_no_proposals';
        const revalBtn2 = await waitFor(() => Array.from(document.querySelectorAll('button')).find((b) => b.textContent.includes('Revalidar')));
        revalBtn2.click();
        await waitFor(() => document.body.textContent.includes('No se pudieron generar asignaciones para el déficit'));
        results.push('DEFICIT_NO_PROPOSAL_OK:' + !document.body.textContent.includes('Aplicar Asignación Asistida'));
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
  const dom = execSync(`"${edgePath}" --headless=new --virtual-time-budget=6000 --dump-dom "${fileUrl}"`, {
    encoding: 'utf-8',
    maxBuffer: 25 * 1024 * 1024
  });

  assert.match(dom, /COVERED_OK:true/);
  assert.match(dom, /DEFICIT_PROPOSAL_OK:true/);
  assert.match(dom, /DEFICIT_NO_PROPOSAL_OK:true/);
});
