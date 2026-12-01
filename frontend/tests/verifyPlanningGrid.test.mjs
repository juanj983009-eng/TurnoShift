import test from 'node:test';
import assert from 'node:assert/strict';
import esbuild from 'esbuild';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';
import { writeFileSync, unlinkSync, readFileSync, existsSync } from 'node:fs';
import { execSync } from 'node:child_process';

const __filename = fileURLToPath(import.meta.url);
const __dirname = dirname(__filename);

const testEntryPath = resolve(__dirname, './.tmp_grid_verify_entry.jsx');
const testHtmlPath = resolve(__dirname, './.tmp_grid_verify.html');

test('PlanningGrid: verificación de proporciones, z-index sticky, tarjetas de turno e indicador sutil en pantalla habitual', async () => {
  const tokensCss = readFileSync(resolve(__dirname, '../src/styles/tokens.css'), 'utf-8');
  const planningCss = readFileSync(resolve(__dirname, '../src/pages/planning/PlanningPage.css'), 'utf-8');

  const clientScript = `
import React from 'react';
import { createRoot } from 'react-dom/client';
import PlanningPage from '../src/pages/planning/PlanningPage';

window.confirm = () => true;

const results = [];
function log(msg) {
  results.push(msg);
  let div = document.getElementById('results');
  if (!div) {
    div = document.createElement('div');
    div.id = 'results';
    document.body.appendChild(div);
  }
  div.innerHTML = results.map(r => '<div>' + r + '</div>').join('');
}

function expect(condition, message) {
  if (!condition) {
    const err = 'FAIL: ' + message;
    log(err);
    throw new Error(err);
  } else {
    log('PASS: ' + message);
  }
}

const sleep = (ms) => new Promise(r => setTimeout(r, ms));

async function waitFor(fn, timeoutMs = 2500, intervalMs = 40) {
  const start = Date.now();
  while (Date.now() - start < timeoutMs) {
    try {
      const res = fn();
      if (res) return res;
    } catch {}
    await sleep(intervalMs);
  }
  return fn();
}

async function runTests() {
  try {
    const { setActiveSession } = await import('../src/context/AuthContext');
    const { scheduleApi } = await import('../src/api/scheduleApi');
    const { employeeApi } = await import('../src/api/employeeApi');
    const { positionApi } = await import('../src/api/positionApi');

    setActiveSession({
      user: {
        id: 'u-admin',
        organizationId: 'org-demo',
        organizationSlug: 'demo',
        role: 'ADMIN',
        email: 'admin@demo.local',
        displayName: 'Administrador Demo',
        needsPasswordChange: false
      },
      tokens: { accessToken: 'fake-token' },
      organizationContext: { timeZone: 'America/Bogota' }
    });

    employeeApi.getEmployees = async () => [
      { id: 'emp-1', organizationId: 'org-demo', code: 'ENC-001', displayName: 'Ana Encargada', positionId: 'pos-2', positionName: 'Encargada', isActive: true },
      { id: 'emp-2', organizationId: 'org-demo', code: 'BAR-001', displayName: 'Beatriz Barista', positionId: 'pos-1', positionName: 'Barista', isActive: true },
      { id: 'emp-3', organizationId: 'org-demo', code: 'BAR-002', displayName: 'Carlos Barista', positionId: 'pos-1', positionName: 'Barista', isActive: true }
    ];

    positionApi.getPositions = async () => [
      { id: 'pos-1', organizationId: 'org-demo', name: 'Barista', code: 'BAR', color: '#10B981', isActive: true },
      { id: 'pos-2', organizationId: 'org-demo', name: 'Encargada', code: 'ENC', color: '#6366F1', isActive: true }
    ];

    scheduleApi.getWeeklySchedule = async (weekStart) => ({
      weekStart,
      weekEnd: '2026-11-08',
      currentPublication: null,
      activeDraft: {
        id: 'draft-1',
        weekStartDate: weekStart,
        status: 'BORRADOR',
        lockVersion: 1,
        assignmentCount: 2,
        totalPlannedMinutes: 960,
        basePublicationId: null,
        isOutdated: false
      },
      isDraftOutdated: false,
      currentPolicy: {
        minimumRestMinutes: 720,
        weeklyWarningMinutes: 2400,
        weeklyMaxMinutes: 2880
      },
      publishedShifts: []
    });

    scheduleApi.getScheduleDraft = async () => ({
      id: 'draft-1',
      organizationId: 'org-demo',
      weekStartDate: '2026-11-02',
      status: 'BORRADOR',
      lockVersion: 1,
      createdAt: '2026-11-02T10:00:00Z',
      publishedAt: null,
      basePublicationId: null,
      isOutdated: false,
      assignments: [
        {
          id: 'asgn-1',
          draftId: 'draft-1',
          employeeId: 'emp-2',
          positionId: 'pos-1',
          startsAt: '2026-11-02T13:00:00Z',
          endsAt: '2026-11-02T21:00:00Z',
          assignmentId: 'asgn-1',
          baseRevisionId: 1
        },
        {
          id: 'asgn-2',
          draftId: 'draft-1',
          employeeId: 'emp-3',
          positionId: 'pos-1',
          startsAt: '2026-11-03T13:00:00Z',
          endsAt: '2026-11-03T21:00:00Z',
          assignmentId: 'asgn-2',
          baseRevisionId: 1
        }
      ]
    });

    const rootEl = document.getElementById('root');
    const root = createRoot(rootEl);
    root.render(React.createElement(PlanningPage));

    await waitFor(() => document.querySelector('.planning-table') !== null);

    const table = document.querySelector('.planning-table');
    const wrapper = document.querySelector('.planning-grid-wrapper');
    const employeeTh = document.querySelector('.planning-table thead tr th.planning-table__col-employee');
    const dayThs = document.querySelectorAll('.planning-table thead tr th.planning-table__col-day');
    const totalTh = document.querySelector('.planning-table thead tr th.planning-table__col-total');

    expect(table !== null, 'Tabla semanal renderizada');
    expect(employeeTh !== null, 'Encabezado Colaborador presente');
    expect(dayThs.length === 7, 'Siete encabezados de días presentes');
    expect(totalTh !== null, 'Encabezado Total presente');

    // 1. Proporciones y Anchos en pantalla habitual (1280px simulación)
    const empRect = employeeTh.getBoundingClientRect();
    log('Employee header width: ' + Math.round(empRect.width) + 'px');
    expect(empRect.width >= 150 && empRect.width <= 210, 'Ancho de Colaborador equilibrado (~165px)');

    const dayRect = dayThs[0].getBoundingClientRect();
    log('Day header width: ' + Math.round(dayRect.width) + 'px');
    expect(dayRect.width >= 100, 'Ancho de columna de día adecuado (>=100px)');

    const totalRect = totalTh.getBoundingClientRect();
    log('Total header width: ' + Math.round(totalRect.width) + 'px');
    expect(totalRect.width >= 65 && totalRect.width <= 90, 'Ancho de columna total adecuado');

    // Comprobar que en contenedor de 1040px los días caben sin scroll forzado
    const tableStyle = window.getComputedStyle(table);
    log('Table style width=' + tableStyle.width + ' minWidth=' + tableStyle.minWidth + ' tableLayout=' + tableStyle.tableLayout);
    log('Employee th style width=' + window.getComputedStyle(employeeTh).width);
    log('Table clientWidth: ' + table.clientWidth + ', scrollWidth: ' + table.scrollWidth);
    for (let i = 0; i < table.rows.length; i++) {
      const row = table.rows[i];
      for (let j = 0; j < row.cells.length; j++) {
        const cell = row.cells[j];
        if (cell.scrollWidth > cell.clientWidth) {
          log('Row ' + i + ' Cell ' + j + ' overflows: scroll=' + cell.scrollWidth + ' client=' + cell.clientWidth + ' html=' + cell.innerHTML.substring(0, 60));
        }
      }
    }
    log('Wrapper scrollWidth: ' + wrapper.scrollWidth + 'px, clientWidth: ' + wrapper.clientWidth + 'px');
    expect(wrapper.scrollWidth <= wrapper.clientWidth + 5, 'Colaborador, 7 días y total caben dentro del ancho habitual sin desborde');

    // 2. Comprobar títulos sin cortar
    for (const dTh of dayThs) {
      const dayName = dTh.querySelector('.planning-table__day-name');
      const dayNum = dTh.querySelector('.planning-table__day-number');
      expect(dayName !== null && dayNum !== null, 'Día contiene nombre y número');
      expect(dayName.scrollWidth <= dTh.clientWidth, 'Nombre de día cabe sin cortarse');
    }

    // 3. Estilos de sticky y orden de apilamiento (z-index)
    const empThStyle = window.getComputedStyle(employeeTh);
    expect(empThStyle.position === 'sticky', 'Encabezado Colaborador es position: sticky');
    expect(parseInt(empThStyle.zIndex, 10) >= 25, 'Z-Index esquina Colaborador >= 25');

    const dayThStyle = window.getComputedStyle(dayThs[0]);
    expect(dayThStyle.position === 'sticky', 'Encabezados de días son position: sticky');
    expect(parseInt(dayThStyle.zIndex, 10) >= 15 && parseInt(dayThStyle.zIndex, 10) < parseInt(empThStyle.zIndex, 10), 'Z-Index días < z-index esquina');

    const firstEmpCell = document.querySelector('.planning-table td.planning-table__cell-employee');
    const empCellStyle = window.getComputedStyle(firstEmpCell);
    expect(empCellStyle.position === 'sticky', 'Celda Colaborador es position: sticky');
    expect(parseInt(empCellStyle.zIndex, 10) >= 10 && parseInt(empCellStyle.zIndex, 10) < parseInt(dayThStyle.zIndex, 10), 'Z-Index celda Colaborador < z-index encabezado día');

    // 4. Jerarquía del colaborador: Nombre prioritario y meta secundaria
    const nameSpan = firstEmpCell.querySelector('.planning-table__employee-name');
    const nameStyle = window.getComputedStyle(nameSpan);
    expect(parseInt(nameStyle.fontWeight, 10) >= 600, 'Nombre del colaborador en negrita');
    
    const posSpan = firstEmpCell.querySelector('.planning-table__employee-pos');
    const codeSpan = firstEmpCell.querySelector('.planning-table__employee-code');
    expect(posSpan !== null && codeSpan !== null, 'Puesto y código presentes como meta secundaria');

    // 5. Turnos reales como tarjetas compactas
    const shiftPill = document.querySelector('.planning-shift-pill');
    expect(shiftPill !== null, 'Tarjeta de turno presente');
    const pillTime = shiftPill.querySelector('.planning-shift-pill__time');
    expect(pillTime !== null, 'Hora de turno presente');
    log('Pill time: ' + pillTime.textContent);

    // 6. Indicador sutil en celdas vacías con borrador activo
    const emptyBtn = document.querySelector('.planning-table__add-btn--empty');
    expect(emptyBtn !== null, 'Indicador sutil en celda vacía con borrador activo presente');
    const emptyBtnStyle = window.getComputedStyle(emptyBtn);
    expect(parseFloat(emptyBtnStyle.opacity) < 0.9, 'Indicador en celda vacía tiene opacidad atenuada sutil');

    // 7. Cabecera compacta y alineación
    const cardHeader = document.querySelector('.planning-grid-card__header');
    const filterBar = document.querySelector('.planning-filter-bar');
    expect(cardHeader !== null && filterBar !== null, 'Cabecera de tarjeta y barra de filtros presentes');
    const filterInput = document.querySelector('.planning-filter-input');
    const filterSelect = document.querySelector('.planning-filter-select');
    const filterCount = document.querySelector('.planning-filter-bar__count');
    expect(filterInput !== null && filterSelect !== null && filterCount !== null, 'Búsqueda, puesto y conteo alineados');

    log('=== VERIFICACION VISUAL DE CUADRICULA EXITOSA ===');
  } catch (err) {
    log('FATAL_ERROR: ' + (err.message || String(err)));
  }
}

runTests();
`;

  writeFileSync(testEntryPath, clientScript);

  const authShim = {
    name: 'auth-shim',
    setup(build) {
      build.onResolve({ filter: /context\/AuthContext/ }, () => ({ path: 'virtual-auth-context', namespace: 'auth-shim' }));
      build.onLoad({ filter: /.*/, namespace: 'auth-shim' }, () => ({
        contents: `
          export let activeSession = null;
          export function setActiveSession(s) { activeSession = s; }
          export function useAuth() {
            return {
              status: 'authenticated',
              session: activeSession,
              sessionExpired: false,
              login: async () => {},
              logout: async () => {},
              clearSessionExpired: () => {},
              recheckSession: async () => activeSession
            };
          }
          export function AuthProvider({ children }) { return children; }
        `
      }));
    }
  };

  const cssShim = {
    name: 'css-shim',
    setup(build) {
      build.onResolve({ filter: /\.css$/ }, () => ({ path: 'virtual-css', namespace: 'css-shim' }));
      build.onLoad({ filter: /.*/, namespace: 'css-shim' }, () => ({ contents: '' }));
    }
  };

  const buildResult = await esbuild.build({
    entryPoints: [testEntryPath],
    bundle: true,
    write: false,
    format: 'iife',
    plugins: [cssShim, authShim],
    loader: {
      '.png': 'dataurl',
      '.svg': 'dataurl'
    },
    define: { 'process.env.NODE_ENV': '"development"' }
  });

  const bundleJs = buildResult.outputFiles[0].text;

  const htmlContent = `<!DOCTYPE html>
<html>
<head>
  <meta charset="utf-8">
  <title>Grid Dimensions Verification</title>
  <style>
    ${tokensCss}
    ${planningCss}
    body {
      margin: 0;
      padding: 24px;
      background-color: #EFF0F6;
      font-family: var(--font-base, -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif);
      width: 1280px;
      box-sizing: border-box;
    }
    #root {
      width: 1040px; /* workspace area on 1280px screen */
      margin: 0 auto;
    }
  </style>
</head>
<body>
  <div id="root"></div>
  <div id="results"></div>
  <script>${bundleJs}</script>
</body>
</html>`;

  writeFileSync(testHtmlPath, htmlContent);

  const edgePath = 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe';
  const fileUrl = 'file:///' + testHtmlPath.replace(/\\/g, '/');
  const cmd = '"' + edgePath + '" --headless=new --window-size=1280,800 --virtual-time-budget=6000 --dump-dom "' + fileUrl + '"';

  let output = '';
  try {
    output = execSync(cmd, { encoding: 'utf-8', maxBuffer: 25 * 1024 * 1024 });
  } finally {
    try { unlinkSync(testEntryPath); } catch {}
    try { unlinkSync(testHtmlPath); } catch {}
  }

  const startIdx = output.indexOf('<div id="results">');
  const scriptIdx = output.indexOf('<script', startIdx);
  const endIdx = scriptIdx !== -1 ? scriptIdx : output.indexOf('</body>', startIdx);
  assert.ok(startIdx !== -1 && endIdx !== -1, 'Edge debe generar contenedor de resultados');
  const resultsText = output.substring(startIdx, endIdx);
  console.log('RESULTS:\n', resultsText);

  assert.ok(resultsText.includes('=== VERIFICACION VISUAL DE CUADRICULA EXITOSA ==='), 'Debe completar la verificación');
  assert.ok(!resultsText.includes('FAIL:'), 'No deben haber fallos');
  assert.ok(!resultsText.includes('FATAL_ERROR:'), 'No deben haber errores fatales');
});
