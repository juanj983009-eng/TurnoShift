/**
 * TurnoShift — Verificación de Pantalla de Planificación (/app/planificacion)
 * Comprueba:
 * 1. Estado vacío "Sin publicación":
 *    - No muestra "Cuadrante Semanal Publicado" ni "Horario oficial vigente".
 *    - Muestra "Semana sin publicación" y tarjeta de estado vacío con acción real "Crear borrador".
 * 2. Cuatro estados de semana claramente diferenciados:
 *    - EMPTY: "Sin publicación"
 *    - INITIAL_DRAFT: "Borrador activo"
 *    - PUBLISHED: "Publicación vigente (v1)"
 *    - REVISION_DRAFT: "Borrador de revisión (sobre v1)"
 * 3. Búsqueda local reactiva por nombre y por código de colaborador.
 * 4. Filtro por puesto operativo.
 * 5. Textos comprensibles sin tecnicismos innecesarios.
 */

import test, { after } from 'node:test';
import assert from 'node:assert/strict';
import esbuild from 'esbuild';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';
import { writeFileSync, unlinkSync, existsSync } from 'node:fs';
import { execSync } from 'node:child_process';

const __filename = fileURLToPath(import.meta.url);
const __dirname = dirname(__filename);

const testEntryPath = resolve(__dirname, './.tmp_planning_test_entry.jsx');
const testHtmlPath = resolve(__dirname, './.tmp_planning_test.html');

after(() => {
  if (existsSync(testEntryPath)) try { unlinkSync(testEntryPath); } catch {}
  if (existsSync(testHtmlPath)) try { unlinkSync(testHtmlPath); } catch {}
});

test('PlanningPage: verificación integrada de estados sin publicación, borradores, búsqueda y filtros', async () => {
  const cssShim = {
    name: 'css-shim',
    setup(build) {
      build.onResolve({ filter: /\.css$/ }, () => ({ path: 'virtual-css', namespace: 'css-shim' }));
      build.onLoad({ filter: /.*/, namespace: 'css-shim' }, () => ({ contents: '' }));
    }
  };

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

  const clientScript = `
import React, { useState, useEffect } from 'react';
import { createRoot } from 'react-dom/client';
import PlanningPage from '../src/pages/planning/PlanningPage';
import { setActiveSession } from '../src/context/AuthContext';
import { scheduleApi } from '../src/api/scheduleApi';
import { employeeApi } from '../src/api/employeeApi';
import { positionApi } from '../src/api/positionApi';

window.confirm = () => true;

const results = [];
function log(msg) {
  results.push(msg);
  let div = document.getElementById('browser-test-results');
  if (!div) {
    div = document.createElement('div');
    div.id = 'browser-test-results';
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
  throw new Error('Timeout esperando condición después de ' + timeoutMs + 'ms');
}

function typeIntoInput(input, val) {
  const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
  setter.call(input, val);
  input.dispatchEvent(new Event('input', { bubbles: true }));
  input.dispatchEvent(new Event('change', { bubbles: true }));
}

function selectOption(select, val) {
  select.value = val;
  select.dispatchEvent(new Event('change', { bubbles: true }));
}

// ── Mock Data ────────────────────────────────────────────────────────────

const adminSession = {
  user: {
    id: 'user-admin-1',
    displayName: 'Admin Demo',
    role: 'ADMINISTRADOR',
    employeeId: null
  },
  organization: {
    id: 'org-1',
    displayName: 'TurnoShift Demo',
    timeZone: 'Europe/Madrid'
  },
  landingPage: '/planning'
};

const mockPositions = [
  { id: 'pos-1', code: 'BAR', name: 'Barista', active: true, lockVersion: 1 },
  { id: 'pos-2', code: 'ENC', name: 'Encargado', active: true, lockVersion: 1 }
];

const mockEmployees = [
  { id: 'emp-1', code: 'BAR-001', displayName: 'Carlos Barista', positionId: 'pos-1', siteId: 'site-1', active: true, lockVersion: 1 },
  { id: 'emp-2', code: 'ENC-001', displayName: 'Ana Encargada', positionId: 'pos-2', siteId: 'site-1', active: true, lockVersion: 1 },
  { id: 'emp-3', code: 'BAR-002', displayName: 'Beatriz Barista', positionId: 'pos-1', siteId: 'site-1', active: true, lockVersion: 1 }
];

let currentWeeklySchedule = {
  weekStart: '2026-11-02',
  isDraftOutdated: false,
  currentPublication: null,
  activeDraft: null,
  currentPolicy: {
    id: 'pol-1',
    weeklyWarningMinutes: 2400,
    minimumRestMinutes: 720
  },
  publishedShifts: []
};

let currentDraftDetail = null;

employeeApi.getEmployees = async () => mockEmployees;
positionApi.getPositions = async () => mockPositions;
scheduleApi.getWeeklySchedule = async (weekStart) => ({
  ...currentWeeklySchedule,
  weekStart
});
scheduleApi.getScheduleDraft = async (draftId) => currentDraftDetail;

async function runTests() {
  const container = document.createElement('div');
  document.body.appendChild(container);
  const root = createRoot(container);

  try {
    // =========================================================================
    // 1. ESTADO VACÍO (Sin publicación y sin borrador)
    // =========================================================================
    currentWeeklySchedule.currentPublication = null;
    currentWeeklySchedule.activeDraft = null;
    currentWeeklySchedule.publishedShifts = [];
    currentDraftDetail = null;

    setActiveSession(adminSession);
    root.render(<PlanningPage />);

    await waitFor(() => document.querySelector('.planning-page') !== null);
    await waitFor(() => document.querySelector('.planning-badge--empty') !== null);

    // Verificar badge "Sin publicación"
    const emptyBadge = document.querySelector('.planning-badge--empty');
    expect(emptyBadge !== null && emptyBadge.textContent.includes('Sin publicación'), 'Badge muestra Sin publicación');

    // Verificar título de tarjeta "Semana sin publicación"
    const cardTitle = document.querySelector('.planning-grid-card__title');
    expect(cardTitle !== null && cardTitle.textContent.includes('Semana sin publicación'), 'Título muestra Semana sin publicación');

    // Verificar que NO muestra textos erróneos en la página
    const pageText = document.querySelector('.planning-page').textContent;
    expect(!pageText.includes('Cuadrante Semanal Publicado'), 'NO muestra Cuadrante Semanal Publicado en estado vacío');
    expect(!pageText.includes('Horario oficial vigente'), 'NO muestra Horario oficial vigente en estado vacío');

    // Verificar tarjeta de estado vacío con acción Crear borrador
    // Esperar a que termine la carga inicial
    const emptyState = await waitFor(() => {
      const el = document.querySelector('.planning-empty-state:not([aria-busy="true"])');
      return el;
    });
    expect(emptyState !== null, 'Muestra tarjeta de estado vacío planning-empty-state');
    expect(emptyState.textContent.includes('Aún no hay un horario publicado'), 'Explica que aún no hay horario publicado');

    const emptyCreateBtn = emptyState.querySelector('button');
    expect(emptyCreateBtn !== null && emptyCreateBtn.textContent.includes('Crear borrador'), 'Ofrece botón Crear borrador dentro del estado vacío');

    // Verificar texto no técnico en subtítulo principal
    const subtitle = document.querySelector('.planning-header__subtitle');
    expect(subtitle && !subtitle.textContent.includes('atómicamente') && !subtitle.textContent.includes('determinista'), 'Encabezado no contiene tecnicismos innecesarios');

    // =========================================================================
    // 2. ESTADO BORRADOR ACTIVO INICIAL (Nuevo borrador sin publicación previa)
    // =========================================================================
    currentWeeklySchedule.currentPublication = null;
    currentWeeklySchedule.activeDraft = {
      id: 'draft-initial-1',
      weekStart: '2026-11-02',
      status: 'BORRADOR',
      lockVersion: 1
    };
    currentDraftDetail = {
      id: 'draft-initial-1',
      siteId: 'site-1',
      weekStart: '2026-11-02',
      status: 'BORRADOR',
      basePublicationId: null,
      isOutdated: false,
      lockVersion: 1,
      assignments: [
        {
          id: 'asgn-1',
          draftId: 'draft-initial-1',
          employeeId: 'emp-1',
          positionId: 'pos-1',
          startsAt: '2026-11-02T07:00:00Z',
          endsAt: '2026-11-02T15:00:00Z',
          assignmentId: 'asgn-1',
          baseRevisionId: 1
        }
      ]
    };

    // Actualizar cuadrícula
    const refreshBtn = document.querySelector('button[aria-label="Actualizar cuadrícula"]');
    refreshBtn.click();

    await waitFor(() => document.querySelector('.planning-badge--draft') !== null);
    const draftBadge = document.querySelector('.planning-badge--draft');
    expect(draftBadge !== null && draftBadge.textContent.includes('Borrador activo'), 'Muestra badge Borrador activo');

    const draftCardTitle = document.querySelector('.planning-grid-card__title');
    expect(draftCardTitle !== null && draftCardTitle.textContent.includes('Planificación semanal (Borrador)'), 'Título muestra Planificación semanal (Borrador)');

    // Verificar botones de borrador activo: Añadir turno, Descartar borrador, Previsualizar y publicar
    expect(document.body.textContent.includes('Añadir turno'), 'Muestra botón Añadir turno');
    expect(document.body.textContent.includes('Descartar borrador'), 'Muestra botón Descartar borrador');
    expect(document.body.textContent.includes('Previsualizar y publicar'), 'Muestra botón Previsualizar y publicar');

    // =========================================================================
    // 3. BÚSQUEDA LOCAL POR NOMBRE Y CÓDIGO & FILTRO POR PUESTO
    // =========================================================================
    // Debe existir barra de filtros
    await waitFor(() => document.querySelector('.planning-filter-bar') !== null);
    const searchInput = document.querySelector('.planning-filter-input');
    const posSelect = document.querySelector('.planning-filter-select');
    expect(searchInput !== null && posSelect !== null, 'Barra de búsqueda y filtro por puesto presente');

    // Inicialmente los 3 colaboradores están visibles
    let rows = document.querySelectorAll('.planning-table tbody tr');
    expect(rows.length === 3, 'Inicialmente muestra 3 colaboradores en la cuadrícula');

    // Búsqueda por código "ENC-001"
    typeIntoInput(searchInput, 'ENC-001');
    await waitFor(() => document.querySelectorAll('.planning-table tbody tr').length === 1);
    rows = document.querySelectorAll('.planning-table tbody tr');
    expect(rows.length === 1, 'Búsqueda por código filtra exactamente a 1 colaborador');
    expect(rows[0].textContent.includes('Ana Encargada'), 'El colaborador encontrado es Ana Encargada');
    expect(rows[0].textContent.includes('ENC-001'), 'Muestra el código del colaborador');

    // Búsqueda por nombre "carlos"
    typeIntoInput(searchInput, 'carlos');
    await waitFor(() => document.querySelectorAll('.planning-table tbody tr').length === 1);
    rows = document.querySelectorAll('.planning-table tbody tr');
    expect(rows.length === 1, 'Búsqueda por nombre filtra a Carlos Barista');
    expect(rows[0].textContent.includes('Carlos Barista'), 'El colaborador encontrado es Carlos Barista');

    // Limpiar búsqueda
    const clearBtn = document.querySelector('.planning-filter-clear-btn');
    if (clearBtn) clearBtn.click();
    else typeIntoInput(searchInput, '');

    await waitFor(() => document.querySelectorAll('.planning-table tbody tr').length === 3);

    // Filtrar por puesto "Barista" (pos-1)
    selectOption(posSelect, 'pos-1');
    await waitFor(() => document.querySelectorAll('.planning-table tbody tr').length === 2);
    rows = document.querySelectorAll('.planning-table tbody tr');
    expect(rows.length === 2, 'Filtro por puesto Barista muestra 2 colaboradores');
    const rowTexts = Array.from(rows).map(r => r.textContent);
    expect(rowTexts.some(t => t.includes('Carlos Barista')) && rowTexts.some(t => t.includes('Beatriz Barista')), 'Ambos son baristas');

    // Restaurar a Todos los puestos
    selectOption(posSelect, 'ALL');
    await waitFor(() => document.querySelectorAll('.planning-table tbody tr').length === 3);
    expect(document.querySelectorAll('.planning-table tbody tr').length === 3, 'Restaurar filtro devuelve todos los colaboradores');

    // =========================================================================
    // 4. ESTADO PUBLICACIÓN VIGENTE (Sin borrador abierto)
    // =========================================================================
    currentWeeklySchedule.currentPublication = {
      id: 'pub-v1',
      weekStart: '2026-11-02',
      publicationNumber: 1,
      assignmentCount: 2,
      publishedAt: '2026-11-02T10:00:00Z',
      publishedByUserId: 'user-admin-1'
    };
    currentWeeklySchedule.activeDraft = null;
    currentWeeklySchedule.publishedShifts = [
      {
        id: 'shift-1',
        publicationId: 'pub-v1',
        employeeId: 'emp-1',
        employeeNameSnapshot: 'Carlos Barista',
        positionId: 'pos-1',
        positionNameSnapshot: 'Barista',
        startsAt: '2026-11-02T07:00:00Z',
        endsAt: '2026-11-02T15:00:00Z'
      }
    ];
    currentDraftDetail = null;

    refreshBtn.click();

    await waitFor(() => document.querySelector('.planning-badge--published') !== null);
    const pubBadge = document.querySelector('.planning-badge--published');
    expect(pubBadge !== null && pubBadge.textContent.includes('Publicación vigente (v1)'), 'Muestra badge Publicación vigente (v1)');

    const pubCardTitle = document.querySelector('.planning-grid-card__title');
    expect(pubCardTitle !== null && pubCardTitle.textContent.includes('Horario publicado (Versión 1)'), 'Título muestra Horario publicado (Versión 1)');

    const modifyBtn = Array.from(document.querySelectorAll('button')).find(b => b.textContent && b.textContent.includes('Modificar horario'));
    expect(modifyBtn !== undefined, 'Muestra botón Modificar horario (Crear borrador)');

    // =========================================================================
    // 5. ESTADO BORRADOR DE REVISIÓN (Borrador basado en publicación previa)
    // =========================================================================
    currentWeeklySchedule.activeDraft = {
      id: 'draft-revision-1',
      weekStart: '2026-11-02',
      status: 'BORRADOR',
      lockVersion: 1
    };
    currentDraftDetail = {
      id: 'draft-revision-1',
      siteId: 'site-1',
      weekStart: '2026-11-02',
      status: 'BORRADOR',
      basePublicationId: 'pub-v1',
      isOutdated: false,
      lockVersion: 1,
      assignments: [
        {
          id: 'asgn-rev-1',
          draftId: 'draft-revision-1',
          employeeId: 'emp-1',
          positionId: 'pos-1',
          startsAt: '2026-11-02T07:00:00Z',
          endsAt: '2026-11-02T15:00:00Z',
          assignmentId: 'asgn-rev-1',
          baseRevisionId: 1
        }
      ]
    };

    refreshBtn.click();

    await waitFor(() => document.querySelector('.planning-badge--revision') !== null);
    const revBadge = document.querySelector('.planning-badge--revision');
    expect(revBadge !== null && revBadge.textContent.includes('Borrador de revisión (sobre v1)'), 'Muestra badge Borrador de revisión (sobre v1)');

    const revCardTitle = document.querySelector('.planning-grid-card__title');
    expect(revCardTitle !== null && revCardTitle.textContent.includes('Revisión de horario publicado (sobre v1)'), 'Título muestra Revisión de horario publicado (sobre v1)');

    log('=== TODOS LOS CASOS DE VERIFICACIÓN COMPLETADOS EXITOSAMENTE ===');
  } catch (err) {
    log('FATAL_ERROR: ' + (err.message || String(err)));
  } finally {
    const outDiv = document.getElementById('browser-test-results') || document.createElement('div');
    outDiv.id = 'browser-test-results';
    outDiv.innerHTML = results.map(r => '<div>' + r + '</div>').join('');
    if (!outDiv.parentElement) document.body.appendChild(outDiv);
  }
}

runTests();
`;

  writeFileSync(testEntryPath, clientScript);

  const buildResult = await esbuild.build({
    entryPoints: [testEntryPath],
    bundle: true,
    write: false,
    format: 'iife',
    plugins: [cssShim, authShim],
    loader: {
      '.png': 'empty',
      '.svg': 'empty'
    },
    define: {
      'process.env.NODE_ENV': '"development"'
    }
  });

  const bundleJs = buildResult.outputFiles[0].text;

  const htmlContent = `<!DOCTYPE html>
<html>
<head>
  <meta charset="utf-8">
  <title>Planning Verification Test</title>
</head>
<body>
  <div id="browser-test-results"></div>
  <script>
    ${bundleJs}
  </script>
</body>
</html>`;

  writeFileSync(testHtmlPath, htmlContent);

  const edgePath = 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe';
  const fileUrl = 'file:///' + testHtmlPath.replace(/\\/g, '/');
  const cmd = '"' + edgePath + '" --headless=new --virtual-time-budget=8000 --dump-dom "' + fileUrl + '"';

  let output = '';
  try {
    output = execSync(cmd, { encoding: 'utf-8', maxBuffer: 25 * 1024 * 1024 });
  } finally {
    try { unlinkSync(testEntryPath); } catch {}
    try { unlinkSync(testHtmlPath); } catch {}
  }

  const startIdx = output.indexOf('<div id="browser-test-results">');
  const scriptIdx = output.indexOf('<script', startIdx);
  const endIdx = scriptIdx !== -1 ? scriptIdx : output.indexOf('</body>', startIdx);
  assert.ok(startIdx !== -1 && endIdx !== -1, 'Edge debe renderizar contenedor de resultados');
  const resultsText = output.substring(startIdx, endIdx);
  if (!resultsText.includes('=== TODOS LOS CASOS DE VERIFICACIÓN COMPLETADOS EXITOSAMENTE ===')) {
    console.error('RESULTS TEXT:\n', resultsText);
  }

  assert.ok(resultsText.includes('=== TODOS LOS CASOS DE VERIFICACIÓN COMPLETADOS EXITOSAMENTE ==='), 'Todos los casos de verificación deben completarse');
  assert.ok(!resultsText.includes('FAIL:'), 'No deben existir fallas');
  assert.ok(!resultsText.includes('FATAL_ERROR:'), 'No deben ocurrir errores fatales');

  assert.ok(resultsText.includes('PASS: Badge muestra Sin publicación'));
  assert.ok(resultsText.includes('PASS: Título muestra Semana sin publicación'));
  assert.ok(resultsText.includes('PASS: NO muestra Cuadrante Semanal Publicado en estado vacío'));
  assert.ok(resultsText.includes('PASS: NO muestra Horario oficial vigente en estado vacío'));
  assert.ok(resultsText.includes('PASS: Muestra tarjeta de estado vacío planning-empty-state'));
  assert.ok(resultsText.includes('PASS: Ofrece botón Crear borrador dentro del estado vacío'));
  assert.ok(resultsText.includes('PASS: Muestra badge Borrador activo'));
  assert.ok(resultsText.includes('PASS: Título muestra Planificación semanal (Borrador)'));
  assert.ok(resultsText.includes('PASS: Búsqueda por código filtra exactamente a 1 colaborador'));
  assert.ok(resultsText.includes('PASS: Búsqueda por nombre filtra a Carlos Barista'));
  assert.ok(resultsText.includes('PASS: Filtro por puesto Barista muestra 2 colaboradores'));
  assert.ok(resultsText.includes('PASS: Muestra badge Publicación vigente (v1)'));
  assert.ok(resultsText.includes('PASS: Muestra botón Modificar horario (Crear borrador)'));
  assert.ok(resultsText.includes('PASS: Muestra badge Borrador de revisión (sobre v1)'));
  assert.ok(resultsText.includes('PASS: Título muestra Revisión de horario publicado (sobre v1)'));
});
