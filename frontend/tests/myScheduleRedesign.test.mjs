import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import esbuild from 'esbuild';
import { writeFileSync, unlinkSync, readFileSync, existsSync } from 'node:fs';
import { resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';

const execFileAsync = promisify(execFile);

const __dirname = dirname(fileURLToPath(import.meta.url));
const frontendDir = resolve(__dirname, '..');

test('MySchedulePage rediseño: turnos, cesión solicitada, trazabilidad de puesto, filtros y paginación real de intercambios', async () => {
  const testEntryPath = resolve(frontendDir, '.tmp-my-schedule-redesign-test.tsx');
  const tokensCss = readFileSync(resolve(frontendDir, 'src/styles/tokens.css'), 'utf-8');
  const globalCss = readFileSync(resolve(frontendDir, 'src/styles/global.css'), 'utf-8');
  const pageCss = readFileSync(resolve(frontendDir, 'src/pages/mySchedule/MySchedulePage.css'), 'utf-8');

  const clientScript = `
import React from 'react';
import { createRoot } from 'react-dom/client';
import { Router } from './src/components/routing/Router';
import MySchedulePage from './src/pages/mySchedule/MySchedulePage';
import { scheduleApi } from './src/api/scheduleApi';
import { attendanceApi } from './src/api/attendanceApi';
import { swapApi } from './src/api/swapApi';
import { shiftDropApi } from './src/api/shiftDropApi';
import { availabilityApi } from './src/api/availabilityApi';
import { certificationApi } from './src/api/certificationApi';

const results = [];
const log = (msg) => results.push(msg);
const expect = (cond, msg) => log((cond ? 'PASS: ' : 'FAIL: ') + msg);
const waitFor = (fn, label = 'condition', timeoutMs = 4000) => new Promise((res, rej) => {
  const start = Date.now();
  const tick = () => {
    const val = fn();
    if (val) return res(val);
    if (Date.now() - start > timeoutMs) return rej(new Error('Timeout waiting for: ' + label));
    setTimeout(tick, 25);
  };
  tick();
});

const calls = { weeks: [], icsDownloads: [], swapPages: [] };

const week1Data = {
  weekStart: '2026-11-30',
  weekEnd: '2026-12-06',
  siteName: 'Sede Surco',
  timezoneId: 'America/Lima',
  scheduleStatus: 'PUBLISHED',
  publicationNumber: 11,
  publishedAt: '2026-12-01T15:00:00Z',
  totalPlannedMinutes: 960,
  shifts: [
    {
      assignmentId: 'shift-normal-1',
      startsAt: '2026-11-30T09:00:00Z',
      endsAt: '2026-11-30T17:00:00Z',
      durationMinutes: 480,
      positionName: 'Mantenimiento',
      currentPositionName: 'Cocina',
      siteId: 'site-1',
      siteName: 'Sede Surco',
      plannedBreaks: [
        {
          id: 'brk-1',
          breakType: 'REFRIGERIO',
          breakStart: '2026-11-30T13:00:00Z',
          breakEnd: '2026-11-30T13:30:00Z',
          isComputable: false
        }
      ]
    },
    {
      assignmentId: 'shift-drop-2',
      startsAt: '2026-12-02T13:00:00Z',
      endsAt: '2026-12-02T21:00:00Z',
      durationMinutes: 480,
      positionName: 'Mantenimiento',
      currentPositionName: 'Cocina',
      siteId: 'site-1',
      siteName: 'Sede Surco',
      plannedBreaks: []
    }
  ]
};

const week2Data = {
  weekStart: '2026-12-07',
  weekEnd: '2026-12-13',
  siteName: 'Sede Surco',
  timezoneId: 'America/Lima',
  scheduleStatus: 'UNPUBLISHED',
  publicationNumber: null,
  publishedAt: null,
  totalPlannedMinutes: 0,
  shifts: []
};

const allMockSwaps = [
  {
    id: 'swap-1',
    status: 'PENDIENTE_COMPANERO',
    version: 1,
    expiresAt: '2026-12-05T00:00:00Z',
    resolvedAt: null,
    resolutionCode: null,
    resolutionNote: null,
    requesterUserId: 'user-1',
    requesterName: 'Juan Pérez',
    recipientUserId: 'user-2',
    recipientName: 'Ana Gómez',
    sourceShift: {
      assignmentId: 'shift-normal-1',
      revisionId: 'rev-1',
      scheduleId: 'sch-1',
      employeeId: 'emp-1',
      employeeName: 'Juan Pérez',
      positionId: 'pos-1',
      positionName: 'Cocina',
      startsAt: '2026-11-30T09:00:00Z',
      endsAt: '2026-11-30T17:00:00Z'
    },
    targetShift: {
      assignmentId: 'shift-other-1',
      revisionId: 'rev-2',
      scheduleId: 'sch-1',
      employeeId: 'emp-2',
      employeeName: 'Ana Gómez',
      positionId: 'pos-1',
      positionName: 'Cocina',
      startsAt: '2026-12-03T13:00:00Z',
      endsAt: '2026-12-03T21:00:00Z'
    },
    availableActions: ['CANCEL'],
    events: []
  },
  {
    id: 'swap-2',
    status: 'PENDIENTE_SUPERVISOR',
    version: 2,
    expiresAt: '2026-12-05T00:00:00Z',
    resolvedAt: null,
    resolutionCode: null,
    resolutionNote: null,
    requesterUserId: 'user-3',
    requesterName: 'Luis Torres',
    recipientUserId: 'user-1',
    recipientName: 'Juan Pérez',
    sourceShift: {
      assignmentId: 'shift-other-2',
      revisionId: 'rev-3',
      scheduleId: 'sch-1',
      employeeId: 'emp-3',
      employeeName: 'Luis Torres',
      positionId: 'pos-2',
      positionName: 'Barista',
      startsAt: '2026-12-04T08:00:00Z',
      endsAt: '2026-12-04T16:00:00Z'
    },
    targetShift: {
      assignmentId: 'shift-mine-2',
      revisionId: 'rev-4',
      scheduleId: 'sch-1',
      employeeId: 'emp-1',
      employeeName: 'Juan Pérez',
      positionId: 'pos-2',
      positionName: 'Barista',
      startsAt: '2026-12-05T08:00:00Z',
      endsAt: '2026-12-05T16:00:00Z'
    },
    availableActions: [],
    events: []
  },
  {
    id: 'swap-3',
    status: 'VENCIDA',
    version: 1,
    expiresAt: '2026-11-10T00:00:00Z',
    resolvedAt: '2026-11-10T00:01:00Z',
    resolutionCode: 'EXPIRED',
    resolutionNote: 'Expiró sin respuesta',
    requesterUserId: 'user-1',
    requesterName: 'Juan Pérez',
    recipientUserId: 'user-4',
    recipientName: 'Sofía Ruiz',
    sourceShift: {
      assignmentId: 'shift-old-1',
      revisionId: 'rev-5',
      scheduleId: 'sch-0',
      employeeId: 'emp-1',
      employeeName: 'Juan Pérez',
      positionId: 'pos-1',
      positionName: 'Mantenimiento',
      startsAt: '2026-11-12T09:00:00Z',
      endsAt: '2026-11-12T17:00:00Z'
    },
    targetShift: {
      assignmentId: 'shift-old-2',
      revisionId: 'rev-6',
      scheduleId: 'sch-0',
      employeeId: 'emp-4',
      employeeName: 'Sofía Ruiz',
      positionId: 'pos-1',
      positionName: 'Mantenimiento',
      startsAt: '2026-11-13T09:00:00Z',
      endsAt: '2026-11-13T17:00:00Z'
    },
    availableActions: [],
    events: []
  },
  ...Array.from({ length: 5 }, (_, idx) => ({
    id: 'swap-hist-' + (idx + 4),
    status: idx % 2 === 0 ? 'APROBADA' : 'RECHAZADA',
    version: 1,
    expiresAt: '2026-11-01T00:00:00Z',
    resolvedAt: '2026-11-01T12:00:00Z',
    resolutionCode: null,
    resolutionNote: idx === 0 ? 'Aprobado por turno' : null,
    requesterUserId: idx % 2 === 0 ? 'user-1' : 'user-5',
    requesterName: idx % 2 === 0 ? 'Juan Pérez' : 'Carlos Vega',
    recipientUserId: idx % 2 === 0 ? 'user-5' : 'user-1',
    recipientName: idx % 2 === 0 ? 'Carlos Vega' : 'Juan Pérez',
    sourceShift: {
      assignmentId: 'shift-h-' + idx,
      revisionId: 'rev-h-' + idx,
      scheduleId: 'sch-0',
      employeeId: 'emp-1',
      employeeName: 'Juan Pérez',
      positionId: 'pos-1',
      positionName: 'Cocina',
      startsAt: '2026-11-02T09:00:00Z',
      endsAt: '2026-11-02T17:00:00Z'
    },
    targetShift: {
      assignmentId: 'shift-ht-' + idx,
      revisionId: 'rev-ht-' + idx,
      scheduleId: 'sch-0',
      employeeId: 'emp-5',
      employeeName: 'Carlos Vega',
      positionId: 'pos-1',
      positionName: 'Cocina',
      startsAt: '2026-11-03T09:00:00Z',
      endsAt: '2026-11-03T17:00:00Z'
    },
    availableActions: [],
    events: []
  }))
];

scheduleApi.getMyWeeklySchedule = async (weekStart) => {
  calls.weeks.push(weekStart);
  if (weekStart >= '2026-12-07') return week2Data;
  return week1Data;
};

scheduleApi.downloadMyScheduleIcs = async (weekStart) => {
  calls.icsDownloads.push(weekStart);
};

attendanceApi.getMyAttendanceRecords = async () => [];
attendanceApi.getMyAttendanceStatus = async () => ({ status: 'CERRADA', activeBreak: false });

swapApi.getMySwapsPage = async (opts = {}) => {
  calls.swapPages.push(opts);
  const filter = opts.filter || 'ALL';
  const direction = opts.direction || 'ALL';
  const q = (opts.q || '').trim().toLowerCase();
  const page = opts.page ?? 0;
  const size = opts.size ?? 6;

  const base = allMockSwaps.filter((s) => {
    if (direction === 'SENT' && s.requesterUserId !== 'user-1') return false;
    if (direction === 'RECEIVED' && s.recipientUserId !== 'user-1') return false;
    if (q) {
      const match = s.requesterName.toLowerCase().includes(q)
        || s.recipientName.toLowerCase().includes(q)
        || (s.resolutionNote || '').toLowerCase().includes(q);
      if (!match) return false;
    }
    return true;
  });

  const pendingCount = base.filter((s) => s.status === 'PENDIENTE_COMPANERO' || s.status === 'PENDIENTE_SUPERVISOR').length;
  const completedCount = base.length - pendingCount;

  const filtered = base.filter((s) => {
    if (filter === 'PENDING') return s.status === 'PENDIENTE_COMPANERO' || s.status === 'PENDIENTE_SUPERVISOR';
    if (filter === 'COMPLETED') return s.status !== 'PENDIENTE_COMPANERO' && s.status !== 'PENDIENTE_SUPERVISOR';
    return true;
  });

  const totalItems = filtered.length;
  const totalPages = totalItems === 0 ? 0 : Math.ceil(totalItems / size);
  const items = filtered.slice(page * size, (page + 1) * size);

  return {
    items,
    page,
    size,
    totalItems,
    totalPages,
    counts: { ALL: base.length, PENDING: pendingCount, COMPLETED: completedCount },
    activeSourceAssignmentIds: ['shift-normal-1']
  };
};

shiftDropApi.getMyDrops = async () => [
  {
    id: 'drop-1',
    assignmentId: 'shift-drop-2',
    status: 'DISPONIBLE_EN_BOLSA',
    claimsCount: 0,
    startsAt: '2026-12-02T13:00:00Z',
    endsAt: '2026-12-02T21:00:00Z',
    positionName: 'Cocina'
  }
];
availabilityApi.getMyWeeklyAvailability = async () => ({ slots: [] });
certificationApi.getMyCertifications = async () => [];

async function run() {
  try {
    window.history.replaceState({}, '', '/app/mi-horario?weekStart=2026-11-30');
    const root = createRoot(document.getElementById('root'));
    root.render(<Router><MySchedulePage /></Router>);

    await waitFor(() => document.querySelector('.my-schedule__shift-card') && document.querySelector('.my-swaps__card'), 'initial render');
    const text = document.body.textContent || '';

    expect(text.includes('Total Planificado'), 'Muestra Total Planificado');
    expect(text.includes('15 h 30 m'), 'Descuenta pausa no computable de 30 m (15 h 30 m netas)');
    expect(text.includes('Versión 11'), 'Muestra Versión 11');
    expect(text.includes('Cocina'), 'Muestra nombre actual del catálogo (Cocina)');
    expect(text.includes('Publicado como: Mantenimiento'), 'Muestra trazabilidad histórica del snapshot');
    expect(text.includes('Cesión solicitada · 0 postulantes'), 'Muestra estado de cesión solicitada');
    expect(text.includes('Responsabilidad activa:'), 'Muestra aviso de responsabilidad activa');
    expect(document.documentElement.scrollWidth <= window.innerWidth, 'Sin desbordamiento horizontal');

    // Verificar sección Mis Intercambios de Turnos
    expect(document.querySelectorAll('.my-swaps__card').length === 6, 'Paginación servidor muestra 6 tarjetas en página 1');
    expect(text.includes('Mostrando 1–6 de 8 solicitudes'), 'Muestra rango paginado real');
    expect(text.includes('Pendiente del compañero'), 'Muestra estado claro Pendiente del compañero');
    expect(text.includes('Pendiente de supervisión'), 'Muestra estado claro Pendiente de supervisión');
    expect(text.includes('Vencida'), 'Muestra estado Vencida');
    expect(text.includes('de 2026'), 'Muestra fechas completas con año en intercambios');
    expect(text.includes('Tu turno') && text.includes('Turno de Ana Gómez'), 'Distingue tu turno del turno de la otra persona');
    expect(document.querySelectorAll('.my-swaps__actions button').length === 1, 'Solo muestra Cancelar solicitud cuando availableActions lo permite');

    // Probar paginación siguiente en intercambios
    const nextSwapPageBtn = document.querySelector('button[aria-label="Página siguiente de intercambios"]');
    nextSwapPageBtn.click();
    await waitFor(() => (document.body.textContent || '').includes('Mostrando 7–8 de 8 solicitudes'));
    expect(document.querySelectorAll('.my-swaps__card').length === 2, 'Página 2 muestra los 2 registros restantes');

    // Probar filtro Pendientes
    const pendingTab = Array.from(document.querySelectorAll('.my-swaps__tab')).find((el) => el.textContent.includes('Pendientes'));
    pendingTab.click();
    await waitFor(() => document.querySelectorAll('.my-swaps__card').length === 2 && (document.body.textContent || '').includes('Pendiente de supervisión'));
    expect(document.querySelector('button[aria-label="Página siguiente de intercambios"]') === null, 'Oculta paginación cuando cabe en 1 página');

    // Verificar descarga .ics
    const icsBtn = document.querySelector('.my-schedule__ics-btn');
    icsBtn.click();
    await waitFor(() => calls.icsDownloads.length === 1);
    expect(calls.icsDownloads[0] === '2026-11-30', 'Descarga .ics para la semana seleccionada');

    // Verificar navegación de semana
    const nextBtn = document.querySelector('button[aria-label="Semana siguiente"]');
    nextBtn.click();
    await waitFor(() => document.querySelector('.my-schedule__badge--unpublished'));
    expect((document.body.textContent || '').includes('Horario no publicado'), 'Navegación semanal a semana no publicada');

    log('ALL_PASSED');
  } catch (err) {
    log('FATAL_ERROR: ' + (err.message || String(err)) + ' | ERRS: ' + JSON.stringify(window.__ERRS__ || []) + ' | ROOT: ' + (document.getElementById('root')?.innerHTML || '').slice(0, 400));
  } finally {
    const out = document.createElement('div');
    out.id = 'browser-test-results';
    out.textContent = results.join('\\n');
    document.body.appendChild(out);
  }
}

run();
`;

  const authShim = {
    name: 'auth-shim',
    setup(build) {
      build.onResolve({ filter: /AuthContext$/ }, () => ({ path: 'auth-shim', namespace: 'auth-shim' }));
      build.onLoad({ filter: /.*/, namespace: 'auth-shim' }, () => ({
        contents: `
          export function useAuth() {
            return {
              session: {
                user: { id: 'user-1', role: 'COLABORADOR', fullName: 'Juan Pérez' },
                organization: { id: 'org-1', name: 'TurnoShift', timeZone: 'America/Lima' }
              }
            };
          }
        `,
        loader: 'js'
      }));
      build.onResolve({ filter: /\.css$/ }, () => ({ path: 'empty-css', namespace: 'empty-css' }));
      build.onLoad({ filter: /.*/, namespace: 'empty-css' }, () => ({ contents: '', loader: 'js' }));
    }
  };

  writeFileSync(testEntryPath, clientScript);
  try {
    const buildResult = await esbuild.build({
      entryPoints: [testEntryPath],
      bundle: true,
      write: false,
      format: 'iife',
      plugins: [authShim],
      loader: { '.png': 'dataurl', '.jpg': 'dataurl' },
      define: { 'process.env.NODE_ENV': '"development"' }
    });

    const safeBundle = buildResult.outputFiles[0].text.replace(/<\/script>/gi, '<\\/script>');
    const html = `<!DOCTYPE html><html lang="es"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
      <style>${tokensCss}\n${globalCss}\n${pageCss}</style></head>
      <body style="background: var(--canvas); padding: 24px;"><div id="root"></div><script>window.__ERRS__=[];window.onerror=(m)=>{window.__ERRS__.push(m);};</script><script>${safeBundle}</script></body></html>`;

    const edgePath = 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe';
    assert.ok(existsSync(edgePath), 'Microsoft Edge debe estar disponible para prueba headless');

    const server = http.createServer((req, res) => {
      res.writeHead(200, {
        'Content-Type': 'text/html; charset=utf-8',
        'Connection': 'close'
      });
      res.end(html);
    });

    await new Promise((resolveListen) => server.listen(0, '127.0.0.1', resolveListen));
    const { port } = server.address();
    let output = '';
    try {
      const testUrl = `http://127.0.0.1:${port}/app/mi-horario?weekStart=2026-11-30`;
      const { stdout } = await execFileAsync(
        edgePath,
        ['--headless=new', '--virtual-time-budget=8000', '--dump-dom', testUrl],
        { encoding: 'utf-8', maxBuffer: 25 * 1024 * 1024 }
      );
      output = stdout;
    } finally {
      server.closeAllConnections?.();
      server.close();
    }

    const startIdx = output.indexOf('<div id="browser-test-results">');
    assert.ok(startIdx !== -1, `Debe renderizar #browser-test-results. DOM tail: ${output.slice(-600)}`);
    const endIdx = output.indexOf('</div>', startIdx);
    const resultsText = output.substring(startIdx, endIdx);

    assert.ok(resultsText.includes('ALL_PASSED'), `Resultados:\n${resultsText}`);
    assert.ok(!resultsText.includes('FAIL:'), `Fallos detectados:\n${resultsText}`);
  } finally {
    try { unlinkSync(testEntryPath); } catch {}
  }
});
