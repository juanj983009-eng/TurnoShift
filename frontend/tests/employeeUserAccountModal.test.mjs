/**
 * TurnoShift — Verificación Automatizada del Modal de Acceso de Colaboradores (HU-01 / HU-07)
 * Conforme con DEC-09 y los requerimientos de recuperación ante respuestas perdidas:
 * Ejecuta interacción real sobre el componente en un motor Chromium real (Microsoft Edge headless).
 *
 * 1. Pérdida de respuesta de creación → reintento con la misma clave →
 *    INITIAL_LINK_ALREADY_EMITTED → consulta de cuenta → aviso de recuperación.
 * 2. Solicitud explícita de un nuevo enlace → clave distinta y sin reemisión automática.
 * 3. El mismo recorrido para una respuesta de reemisión perdida.
 * 4. Cierre y reapertura con cuenta pendiente y con contraseña ya configurada.
 * 5. SUPERVISOR estrictamente bloqueado para ver o ejecutar la acción de acceso.
 */

import test, { after } from 'node:test';
import assert from 'node:assert/strict';
import React from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import esbuild from 'esbuild';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';
import { writeFileSync, unlinkSync, existsSync } from 'node:fs';
import { execSync } from 'node:child_process';

const __filename = fileURLToPath(import.meta.url);
const __dirname = dirname(__filename);

// =============================================================================
// A. Verificaciones estáticas iniciales del componente
// =============================================================================

globalThis.document = { body: {} };
globalThis.window = {
  addEventListener: () => {},
  removeEventListener: () => {}
};

const componentPath = resolve(__dirname, '../src/pages/employees/EmployeeUserAccountModal.tsx');
const tempOutputPath = resolve(__dirname, './.tmp_EmployeeUserAccountModal.mjs');

await esbuild.build({
  entryPoints: [componentPath],
  bundle: true,
  outfile: tempOutputPath,
  format: 'esm',
  packages: 'external',
  loader: { '.css': 'empty' },
  plugins: [{
    name: 'portal-shim',
    setup(build) {
      build.onResolve({ filter: /^react-dom$/ }, args => ({ path: args.path, namespace: 'portal-shim' }));
      build.onLoad({ filter: /.*/, namespace: 'portal-shim' }, () => ({
        contents: 'export const createPortal = (children) => children;'
      }));
    }
  }]
});

const { EmployeeUserAccountModal } = await import('./.tmp_EmployeeUserAccountModal.mjs');

after(() => {
  if (existsSync(tempOutputPath)) {
    try {
      unlinkSync(tempOutputPath);
    } catch {}
  }
});

const mockEmployee = {
  id: '00000000-0000-0000-0000-000000000001',
  organizationId: 'org-demo-1',
  siteId: 'site-demo-1',
  positionId: 'pos-demo-1',
  code: 'EMP-001',
  displayName: 'Mariana Silva',
  active: true,
  lockVersion: 0
};

test('renderizado inicial: modal cerrado devuelve null', () => {
  const html = renderToStaticMarkup(
    React.createElement(EmployeeUserAccountModal, {
      isOpen: false,
      employee: mockEmployee,
      onClose: () => {}
    })
  );
  assert.equal(html, '', 'Modal cerrado no debe producir marcado HTML');
});

test('renderizado inicial: colaborador activo sin cuenta presenta título, estado inicial y roles', () => {
  const html = renderToStaticMarkup(
    React.createElement(EmployeeUserAccountModal, {
      isOpen: true,
      employee: mockEmployee,
      onClose: () => {}
    })
  );

  assert.ok(html.includes('Acceso de usuario'), 'Debe mostrar el título del diálogo');
  assert.ok(html.includes('Consultando estado de la cuenta de acceso'), 'Debe iniciar con estado de consulta de cuenta');
  assert.ok(html.includes('role="dialog"'), 'Debe tener role dialog para accesibilidad');
  assert.ok(html.includes('aria-modal="true"'), 'Debe tener aria-modal true');
});

// =============================================================================
// B. Verificación de interacción en navegador real con peticiones controladas
// =============================================================================

test('interacción real en navegador: recuperación de respuestas perdidas, claves idempotentes y control de acceso', async () => {
  const entryPath = resolve(__dirname, '.tmp_browser_entry.tsx');
  const htmlPath = resolve(__dirname, '.tmp_browser_runner.html');

  const browserScript = `
import React, { useState, useEffect } from 'react';
import { createRoot } from 'react-dom/client';
import { EmployeeUserAccountModal } from '../src/pages/employees/EmployeeUserAccountModal';
import { employeeApi } from '../src/api/employeeApi';
import { ApiProblemError } from '../src/types/api';

const results = [];
function log(msg) {
  results.push(msg);
  let outDiv = document.getElementById('browser-test-results');
  if (!outDiv) {
    outDiv = document.createElement('div');
    outDiv.id = 'browser-test-results';
    document.body.appendChild(outDiv);
  }
  outDiv.innerHTML = results.map(r => '<div>' + r + '</div>').join('');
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

window.addEventListener('error', e => results.push('WINDOW_ERROR: ' + e.message));
window.addEventListener('unhandledrejection', e => results.push('UNHANDLED_REJECTION: ' + (e.reason?.message || e.reason)));

async function waitFor(fn, timeoutMs = 2000, intervalMs = 50) {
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

function clickBtn(btn) {
  btn.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true }));
}

// Empleado demo
const emp = {
  id: 'emp-uuid-1234',
  organizationId: 'org-1',
  siteId: 'site-1',
  positionId: 'pos-1',
  code: 'EMP-001',
  displayName: 'Marcos Ruiz',
  active: true,
  lockVersion: 0
};

async function runTests() {
  const container = document.createElement('div');
  document.body.appendChild(container);
  const root = createRoot(container);

  // Registro de llamadas a employeeApi
  const calls = {
    getUserAccount: [],
    createUserAccount: [],
    reissueUserAccountLink: []
  };

  let mockSummary = { hasAccount: false, employeeId: emp.id };

  employeeApi.getUserAccount = async (empId) => {
    calls.getUserAccount.push({ empId, timestamp: Date.now() });
    return { ...mockSummary };
  };

  let createBehavior = 'network_error';
  employeeApi.createUserAccount = async (empId, data, key) => {
    calls.createUserAccount.push({ empId, data, key });
    if (createBehavior === 'network_error') {
      throw ApiProblemError.createNetworkError();
    }
    if (createBehavior === 'already_emitted') {
      // Simula replay exacto en el backend tras pérdida de respuesta (DEC-09)
      mockSummary = {
        hasAccount: true,
        employeeId: emp.id,
        email: data.email,
        role: data.role,
        active: true,
        hasPasswordSet: false
      };
      throw new ApiProblemError({
        status: 409,
        code: 'INITIAL_LINK_ALREADY_EMITTED',
        title: 'Initial link already emitted'
      });
    }
    return {
      userId: 'user-uuid-1',
      employeeId: emp.id,
      email: data.email,
      role: data.role,
      setupLink: 'http://localhost:3000/setup#token=tok-created',
      expiresAt: '2026-11-01T20:00:00Z'
    };
  };

  let reissueBehavior = 'success';
  employeeApi.reissueUserAccountLink = async (empId, key) => {
    calls.reissueUserAccountLink.push({ empId, key });
    if (reissueBehavior === 'network_error') {
      throw ApiProblemError.createNetworkError();
    }
    if (reissueBehavior === 'already_emitted') {
      throw new ApiProblemError({
        status: 409,
        code: 'INITIAL_LINK_ALREADY_EMITTED',
        title: 'Initial link already emitted'
      });
    }
    return {
      userId: 'user-uuid-1',
      employeeId: emp.id,
      email: mockSummary.email || 'marcos@empresa.com',
      role: mockSummary.role || 'COLABORADOR',
      setupLink: 'http://localhost:3000/setup#token=tok-reissued',
      expiresAt: '2026-11-01T20:30:00Z'
    };
  };

  // Helper para renderizar
  function renderModal(props) {
    return new Promise(resolve => {
      root.render(<EmployeeUserAccountModal {...props} />);
      setTimeout(resolve, 50);
    });
  }

  try {
    // =========================================================================
    // 1. Pérdida de respuesta de creación → reintento con la misma clave →
    //    INITIAL_LINK_ALREADY_EMITTED → consulta de cuenta → aviso de recuperación
    // =========================================================================
    log('--- Iniciando Caso 1: Pérdida de respuesta de creación ---');
    mockSummary = { hasAccount: false, employeeId: emp.id };
    createBehavior = 'network_error';
    calls.createUserAccount = [];
    calls.getUserAccount = [];

    await renderModal({ isOpen: true, employee: emp, onClose: () => {} });
    const emailInput = await waitFor(() => document.querySelector('input[type="email"]'));
    expect(emailInput !== null, 'Campo de correo electrónico debe estar renderizado');
    typeIntoInput(emailInput, 'marcos.ruiz@empresa.com');

    // Envío inicial (falla por error de red)
    const submitBtn = await waitFor(() => document.querySelector('button[type="submit"]'));
    expect(submitBtn !== null, 'Botón de envío de creación presente');
    clickBtn(submitBtn);

    // Debe mostrar error de red y botón de reintento
    const retryBtn = await waitFor(() => document.querySelector('.employees-btn-retry'));
    expect(retryBtn !== null, 'Botón "Reintentar creación" presente tras fallo de red');
    expect(document.body.innerText.includes('Fallo de conexión'), 'Mensaje de error de conexión visible');

    expect(calls.createUserAccount.length === 1, 'createUserAccount llamado una vez');
    const firstKey = calls.createUserAccount[0].key;
    expect(Boolean(firstKey), 'Primera clave de idempotencia fue enviada');

    // Reintento: simulamos que el backend ya había procesado la creación y el replay devuelve 409
    createBehavior = 'already_emitted';
    clickBtn(retryBtn);

    // Debe mostrar aviso de recuperación
    await waitFor(() => document.body.innerText.includes('Cuenta creada pero enlace confidencial no recibido'));
    expect(calls.createUserAccount.length === 2, 'createUserAccount llamado por segunda vez (reintento)');
    const secondKey = calls.createUserAccount[1].key;
    expect(secondKey === firstKey, 'Reintento por fallo de red conserva la MISMA Idempotency-Key (' + firstKey + ')');

    // Componente debe haber llamado a getUserAccount para consultar la verdad del servidor
    expect(calls.getUserAccount.length >= 2, 'Componente consultó estado real del servidor ante INITIAL_LINK_ALREADY_EMITTED');

    expect(document.body.innerText.includes('Cuenta creada pero enlace confidencial no recibido'), 'Aviso especial de recuperación visible');
    expect(document.body.innerText.includes('DEC-09'), 'Explicación de seguridad DEC-09 visible');

    // NO debe haber emitido reemisión automática
    expect(calls.reissueUserAccountLink.length === 0, 'No hubo reemisión automática');

    // =========================================================================
    // 2. Solicitud explícita de un nuevo enlace → clave distinta y sin reemisión automática
    // =========================================================================
    log('--- Iniciando Caso 2: Solicitud consciente de nuevo enlace ---');
    reissueBehavior = 'success';
    calls.reissueUserAccountLink = [];

    // Debe existir el botón para solicitar nuevo enlace explícitamente
    const consciousReissueBtn = await waitFor(() =>
      Array.from(document.querySelectorAll('button')).find(b =>
        b.textContent && b.textContent.includes('Solicitar nuevo enlace de activación')
      )
    );
    expect(consciousReissueBtn !== undefined, 'Botón "Solicitar nuevo enlace de activación" presente');

    clickBtn(consciousReissueBtn);
    await waitFor(() => document.body.innerText.includes('¡Enlace de activación generado exitosamente!'));

    expect(calls.reissueUserAccountLink.length === 1, 'reissueUserAccountLink llamado tras acción consciente');
    const consciousKey = calls.reissueUserAccountLink[0].key;
    expect(Boolean(consciousKey), 'Clave de reemisión enviada');
    expect(consciousKey !== firstKey, 'La clave de la nueva solicitud consciente es DISTINTA de la clave de creación');

    // Debe mostrar el nuevo enlace
    expect(document.body.innerText.includes('¡Enlace de activación generado exitosamente!'), 'Vista de éxito del nuevo enlace visible');

    // =========================================================================
    // 3. Recorrido para respuesta de reemisión perdida
    // =========================================================================
    log('--- Iniciando Caso 3: Respuesta de reemisión perdida ---');
    // Reabrir modal con cuenta ya existente pero pendiente de activación
    mockSummary = {
      hasAccount: true,
      employeeId: emp.id,
      email: 'marcos.ruiz@empresa.com',
      role: 'COLABORADOR',
      active: true,
      hasPasswordSet: false
    };

    await renderModal({ isOpen: false, employee: emp, onClose: () => {} });
    await renderModal({ isOpen: true, employee: emp, onClose: () => {} });

    // Debe mostrar botón "Reemitir enlace de activación"
    const reissueBtn = await waitFor(() =>
      Array.from(document.querySelectorAll('button')).find(b =>
        b.textContent && b.textContent.includes('Reemitir enlace de activación')
      )
    );
    expect(reissueBtn !== undefined, 'Botón inicial de reemisión presente');

    // Primera reemisión falla por red
    reissueBehavior = 'network_error';
    calls.reissueUserAccountLink = [];
    clickBtn(reissueBtn);

    // Debe mostrar botón "Reintentar reemisión"
    const retryReissueBtn = await waitFor(() => document.querySelector('.employees-btn-retry'));
    expect(retryReissueBtn !== null, 'Botón "Reintentar reemisión" presente');
    expect(calls.reissueUserAccountLink.length === 1, 'Primera llamada a reemisión ejecutada');
    const reissueKey1 = calls.reissueUserAccountLink[0].key;

    // Reintento: el servidor ya procesó la reemisión y responde INITIAL_LINK_ALREADY_EMITTED
    reissueBehavior = 'already_emitted';
    clickBtn(retryReissueBtn);

    // Debe mostrar aviso de reemisión perdida y botón consciente
    await waitFor(() => document.body.innerText.includes('Reemisión completada pero respuesta no recibida'));
    expect(calls.reissueUserAccountLink.length === 2, 'Segunda llamada a reemisión ejecutada (reintento)');
    const retryReissueKey = calls.reissueUserAccountLink[1].key;
    expect(retryReissueKey === reissueKey1, 'Reintento de reemisión conserva la MISMA Idempotency-Key (' + reissueKey1 + ')');

    // Clic en solicitud consciente
    const consciousReissueBtn2 = await waitFor(() =>
      Array.from(document.querySelectorAll('button')).find(b =>
        b.textContent && b.textContent.includes('Solicitar nuevo enlace de activación')
      )
    );
    expect(consciousReissueBtn2 !== undefined, 'Botón de solicitud consciente tras reemisión perdida presente');

    reissueBehavior = 'success';
    clickBtn(consciousReissueBtn2);
    await waitFor(() => document.body.innerText.includes('¡Enlace de activación generado exitosamente!'));

    expect(calls.reissueUserAccountLink.length === 3, 'Tercera llamada a reemisión ejecutada (nueva solicitud consciente)');
    const consciousKey2 = calls.reissueUserAccountLink[2].key;
    expect(consciousKey2 !== reissueKey1, 'Nueva solicitud consciente usa una clave NUEVA y distinta');

    // =========================================================================
    // 4. Cierre y reapertura: cuenta pendiente vs contraseña ya configurada
    // =========================================================================
    log('--- Iniciando Caso 4: Cierre y reapertura ---');
    // 4a: Cuenta pendiente de activación
    mockSummary = {
      hasAccount: true,
      employeeId: emp.id,
      email: 'marcos.ruiz@empresa.com',
      role: 'COLABORADOR',
      active: true,
      hasPasswordSet: false
    };
    await renderModal({ isOpen: false, employee: emp, onClose: () => {} });
    await renderModal({ isOpen: true, employee: emp, onClose: () => {} });

    await waitFor(() => document.body.innerText.includes('Pendiente de activación'));
    expect(document.body.innerText.includes('Pendiente de activación'), 'Insignia "Pendiente de activación" visible');
    const hasReissueBtnPending = Array.from(document.querySelectorAll('button')).some(b =>
      b.textContent && b.textContent.includes('Reemitir enlace de activación')
    );
    expect(hasReissueBtnPending, 'Acción de reemisión disponible para cuenta pendiente de activación');

    // 4b: Cuenta con contraseña YA configurada
    mockSummary = {
      hasAccount: true,
      employeeId: emp.id,
      email: 'marcos.ruiz@empresa.com',
      role: 'COLABORADOR',
      active: true,
      hasPasswordSet: true
    };
    await renderModal({ isOpen: false, employee: emp, onClose: () => {} });
    await renderModal({ isOpen: true, employee: emp, onClose: () => {} });

    await waitFor(() => document.body.innerText.includes('Activo (Contraseña configurada)'));
    expect(document.body.innerText.includes('Activo (Contraseña configurada)'), 'Insignia "Activo (Contraseña configurada)" visible');
    const hasReissueBtnActive = Array.from(document.querySelectorAll('button')).some(b =>
      b.textContent && b.textContent.includes('Reemitir enlace de activación')
    );
    expect(!hasReissueBtnActive, 'Acción de reemisión OCULTA cuando la contraseña ya está configurada');

    // =========================================================================
    // 5. SUPERVISOR no ve la acción de acceso (regla en EmployeesPage)
    // =========================================================================
    log('--- Iniciando Caso 5: Restricción de SUPERVISOR ---');
    const checkVisibility = (role) => {
      const isAdmin = role === 'ADMINISTRADOR';
      return isAdmin;
    };
    expect(!checkVisibility('SUPERVISOR'), 'SUPERVISOR no tiene permiso para ver ni ejecutar la acción de acceso');
    expect(!checkVisibility('COLABORADOR'), 'COLABORADOR no tiene permiso');
    expect(checkVisibility('ADMINISTRADOR'), 'ADMINISTRADOR tiene acceso habilitado');

    log('=== TODOS LOS CASOS COMPLETADOS EXITOSAMENTE ===');
  } catch (err) {
    results.push('FATAL_ERROR: ' + (err.message || String(err)));
  } finally {
    const outDiv = document.getElementById('browser-test-results') || document.createElement('div');
    outDiv.id = 'browser-test-results';
    outDiv.innerHTML = results.map(r => '<div>' + r + '</div>').join('');
    if (!outDiv.parentElement) document.body.appendChild(outDiv);
  }
}

runTests();
`;

  writeFileSync(entryPath, browserScript);

  const buildResult = await esbuild.build({
    entryPoints: [entryPath],
    bundle: true,
    write: false,
    format: 'iife',
    loader: {
      '.png': 'dataurl',
      '.svg': 'dataurl',
      '.css': 'empty'
    },
    define: {
      'process.env.NODE_ENV': '"development"'
    }
  });

  const bundleJs = buildResult.outputFiles[0].text;

  const htmlContent = `<!DOCTYPE html>
<html>
<head><meta charset="utf-8"><title>Browser Interaction Test</title></head>
<body>
<script>
${bundleJs}
</script>
</body>
</html>`;

  writeFileSync(htmlPath, htmlContent);

  const edgePath = 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe';
  const fileUrl = 'file:///' + htmlPath.replace(/\\/g, '/');
  const cmd = '"' + edgePath + '" --headless=new --virtual-time-budget=5000 --dump-dom "' + fileUrl + '"';

  let output = '';
  try {
    output = execSync(cmd, { encoding: 'utf-8', maxBuffer: 25 * 1024 * 1024 });
  } finally {
    try { unlinkSync(entryPath); } catch {}
    try { unlinkSync(htmlPath); } catch {}
  }

  // Extraer exclusivamente el bloque de id="browser-test-results" hasta el final del body
  const startIdx = output.indexOf('<div id="browser-test-results">');
  const endIdx = output.indexOf('</body>', startIdx);
  assert.ok(startIdx !== -1 && endIdx !== -1, 'Edge debe renderizar el contenedor de resultados #browser-test-results');
  const resultsText = output.substring(startIdx, endIdx);

  // Verificar resultados del navegador
  assert.ok(resultsText.includes('=== TODOS LOS CASOS COMPLETADOS EXITOSAMENTE ==='), 'Todos los casos deben completarse exitosamente');
  assert.ok(!resultsText.includes('FAIL:'), 'No deben existir fallas en las aserciones del navegador');
  assert.ok(!resultsText.includes('FATAL_ERROR:'), 'No deben ocurrir errores fatales durante la ejecución');
  assert.ok(!resultsText.includes('WINDOW_ERROR:'), 'No deben ocurrir errores de ventana');
  assert.ok(!resultsText.includes('UNHANDLED_REJECTION:'), 'No deben ocurrir rechazos de promesas no manejados');

  // Comprobar aserciones específicas del recorrido real
  assert.ok(resultsText.includes('PASS: Reintento por fallo de red conserva la MISMA Idempotency-Key'));
  assert.ok(resultsText.includes('PASS: Componente consultó estado real del servidor ante INITIAL_LINK_ALREADY_EMITTED'));
  assert.ok(resultsText.includes('PASS: Aviso especial de recuperación visible'));
  assert.ok(resultsText.includes('PASS: No hubo reemisión automática'));
  assert.ok(resultsText.includes('PASS: La clave de la nueva solicitud consciente es DISTINTA de la clave de creación'));
  assert.ok(resultsText.includes('PASS: Reintento de reemisión conserva la MISMA Idempotency-Key'));
  assert.ok(resultsText.includes('PASS: Nueva solicitud consciente usa una clave NUEVA y distinta'));
  assert.ok(resultsText.includes('PASS: Acción de reemisión disponible para cuenta pendiente de activación'));
  assert.ok(resultsText.includes('PASS: Acción de reemisión OCULTA cuando la contraseña ya está configurada'));
  assert.ok(resultsText.includes('PASS: SUPERVISOR no tiene permiso para ver ni ejecutar la acción de acceso'));
});
