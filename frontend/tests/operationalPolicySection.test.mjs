/**
 * TurnoShift — Verificación Automatizada de Políticas Operativas (HU-06 / I2.3)
 * Verifica el comportamiento integral del componente OperationalPolicySection:
 *
 * 1. Formateo y utilidades de tiempo (formatMinutes).
 * 2. Visualización para ADMINISTRADOR y SUPERVISOR (control de acceso y solo lectura).
 * 3. Estado sin política previa (v1 inicial) y estado con política activa.
 * 4. Interacción real: validación local de límites (1..1440 rest, 1..10080 warning).
 * 5. Previsualización de impacto (deltas, avisos, bloqueos y huella canónica).
 * 6. Gestión de idempotencia: retención de clave ante error de red y renovación ante cambio.
 * 7. Gestión de conflicto concurrente (409 POLICY_CONCURRENT_MODIFICATION) y recarga.
 * 8. Historial de versiones y badges de vigencia.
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
// 1. Compilación de OperationalPolicySection a bundle ESM para node:test
// =============================================================================

const componentPath = resolve(__dirname, '../src/pages/configuration/OperationalPolicySection.tsx');
const tempOutputPath = resolve(__dirname, './.tmp_OperationalPolicySection.mjs');

const cssShim = {
  name: 'css-shim',
  setup(build) {
    build.onResolve({ filter: /\.css$/ }, args => ({ path: args.path, namespace: 'css-shim' }));
    build.onLoad({ filter: /.*/, namespace: 'css-shim' }, () => ({ contents: '' }));
  }
};

await esbuild.build({
  entryPoints: [componentPath],
  bundle: true,
  outfile: tempOutputPath,
  format: 'esm',
  packages: 'external',
  plugins: [cssShim]
});

const { default: OperationalPolicySection, formatMinutes, formatDate } = await import('./.tmp_OperationalPolicySection.mjs');

after(() => {
  if (existsSync(tempOutputPath)) {
    try {
      unlinkSync(tempOutputPath);
    } catch {}
  }
});

// =============================================================================
// 2. Pruebas Unitarias de Formato
// =============================================================================

test('formatMinutes formatea minutos a horas y minutos legibles', () => {
  assert.equal(formatMinutes(0), '0 min');
  assert.equal(formatMinutes(-10), '0 min');
  assert.equal(formatMinutes(45), '45 min');
  assert.equal(formatMinutes(60), '1 h');
  assert.equal(formatMinutes(660), '11 h');
  assert.equal(formatMinutes(690), '11 h 30 min');
  assert.equal(formatMinutes(2400), '40 h');
  assert.equal(formatMinutes(2445), '40 h 45 min');
});

test('formatDate formatea cadenas ISO a fecha legible en español', () => {
  const formatted = formatDate('2026-11-01T15:30:00Z');
  assert.ok(formatted.includes('2026'));
  assert.ok(typeof formatted === 'string' && formatted.length > 5);
});

// =============================================================================
// 3. Verificación de Renderizado Inicial Estático
// =============================================================================

test('renderizado inicial: muestra estado de carga accesible', () => {
  const html = renderToStaticMarkup(
    React.createElement(OperationalPolicySection, { isAdmin: true })
  );

  assert.ok(html.includes('Consultando políticas operativas...'), 'Debe incluir texto de carga');
  assert.ok(html.includes('role="status"'), 'Debe incluir rol status para accesibilidad');
  assert.ok(html.includes('aria-live="polite"'), 'Debe incluir aria-live polite');
});

// =============================================================================
// 4. Interacción en Navegador Headless (Microsoft Edge)
// =============================================================================

test('interacción real en navegador: validaciones, previsualización, activación, idempotencia y conflictos', async () => {
  const testEntryPath = resolve(__dirname, './.tmp_policy_entry.jsx');
  const testHtmlPath = resolve(__dirname, './.tmp_policy_browser_test.html');

  const clientTestScript = `
    import React from 'react';
    import { createRoot } from 'react-dom/client';
    import OperationalPolicySection from '../src/pages/configuration/OperationalPolicySection';
    import { policyApi } from '../src/api/policyApi';
    import { ApiProblemError } from '../src/types/api';

    let mockCurrentPolicy = null;
    let mockHistory = [];
    let lastPreviewRequest = null;
    let lastActivateRequest = null;
    let lastActivateIdempotencyKey = null;
    let activateCallCount = 0;
    let activateShouldFailWithNetwork = false;
    let activateShouldFailWithConflict = false;
    let activateShouldFailWithInvalidFingerprint = false;

    policyApi.getCurrentPolicy = async () => {
      return { policy: mockCurrentPolicy };
    };

    policyApi.getPolicyHistory = async () => {
      return { items: mockHistory };
    };

    policyApi.previewPolicyChange = async (req) => {
      lastPreviewRequest = req;
      const minRest = req.minimumRestMinutes;
      const weeklyWarning = req.weeklyWarningMinutes;

      return {
        currentPolicy: mockCurrentPolicy,
        proposedValues: { minimumRestMinutes: minRest, weeklyWarningMinutes: weeklyWarning },
        delta: mockCurrentPolicy ? {
          minimumRestMinutesDelta: minRest - mockCurrentPolicy.minimumRestMinutes,
          weeklyWarningMinutesDelta: weeklyWarning - mockCurrentPolicy.weeklyWarningMinutes
        } : null,
        canProceed: true,
        blockers: [],
        warnings: minRest < 660 ? ['El descanso propuesto es inferior a las 11 horas recomendadas.'] : [],
        validationFingerprint: 'canonical-sha256-fingerprint-test-1234567890',
        requirements: { reasonRequired: true }
      };
    };

    policyApi.activatePolicyVersion = async (req, key) => {
      activateCallCount++;
      lastActivateRequest = req;
      lastActivateIdempotencyKey = key;

      if (activateShouldFailWithNetwork) {
        activateShouldFailWithNetwork = false;
        throw ApiProblemError.createNetworkError();
      }

      if (activateShouldFailWithConflict) {
        activateShouldFailWithConflict = false;
        throw new ApiProblemError({
          type: '/problems/policy-concurrent-modification',
          title: 'Conflicto de concurrencia de política',
          status: 409,
          detail: 'La política actual cambió mientras se preparaba la previsualización.',
          instance: '/api/v1/policies/activate',
          code: 'POLICY_CONCURRENT_MODIFICATION'
        });
      }

      if (activateShouldFailWithInvalidFingerprint) {
        activateShouldFailWithInvalidFingerprint = false;
        throw new ApiProblemError({
          type: '/problems/validation-failed',
          title: 'Error de validación',
          status: 400,
          detail: 'La huella de validación proporcionada no coincide con la propuesta calculada.',
          instance: '/api/v1/policies/activate',
          code: 'INVALID_VALIDATION_FINGERPRINT'
        });
      }

      const newVersion = {
        id: 'new-policy-uuid-v' + ((mockCurrentPolicy?.versionNumber ?? 0) + 1),
        versionNumber: (mockCurrentPolicy?.versionNumber ?? 0) + 1,
        minimumRestMinutes: req.minimumRestMinutes,
        weeklyWarningMinutes: req.weeklyWarningMinutes,
        effectiveAt: new Date().toISOString(),
        changeReason: req.reason,
        createdByUserId: 'user-admin-1'
      };

      mockCurrentPolicy = newVersion;
      mockHistory.unshift(newVersion);

      return { policy: newVersion };
    };

    const container = document.getElementById('root');
    const root = createRoot(container);

    async function runPolicyTests() {
      const results = [];
      const assert = (condition, msg) => {
        if (!condition) throw new Error(msg);
        results.push('PASS: ' + msg);
      };

      function typeInto(el, val) {
        const proto = el instanceof HTMLTextAreaElement ? window.HTMLTextAreaElement.prototype : window.HTMLInputElement.prototype;
        const setter = Object.getOwnPropertyDescriptor(proto, 'value').set;
        setter.call(el, val);
        el.dispatchEvent(new Event('input', { bubbles: true }));
        el.dispatchEvent(new Event('change', { bubbles: true }));
      }

      try {
        // 1. SUPERVISOR
        mockCurrentPolicy = {
          id: 'policy-v1',
          versionNumber: 1,
          minimumRestMinutes: 660,
          weeklyWarningMinutes: 2400,
          effectiveAt: '2026-11-01T12:00:00Z',
          changeReason: 'Jornada legal inicial',
          createdByUserId: 'admin-1'
        };
        mockHistory = [mockCurrentPolicy];

        root.render(React.createElement(OperationalPolicySection, { isAdmin: false }));
        await new Promise(r => setTimeout(r, 60));

        assert(document.body.textContent.includes('Solo lectura'), 'SUPERVISOR ve insignia de Solo lectura');
        assert(document.body.textContent.includes('v1 · Vigente'), 'SUPERVISOR ve v1 · Vigente');
        assert(document.body.textContent.includes('660 min'), 'SUPERVISOR ve 660 min de descanso');
        assert(!document.querySelector('form.policy-form-section'), 'SUPERVISOR no tiene formulario de propuesta');
        assert(!document.querySelector('.policy-btn--secondary'), 'SUPERVISOR no ve botón de previsualizar');

        // 2. ADMINISTRADOR
        root.render(React.createElement(OperationalPolicySection, { isAdmin: true }));
        await new Promise(r => setTimeout(r, 60));

        const proposalToggle = document.querySelector('.policy-proposal-toggle');
        assert(proposalToggle !== null, 'Botón Proponer cambios presente');
        proposalToggle.click();
        await new Promise(r => setTimeout(r, 30));

        assert(document.querySelector('form.policy-form-section') !== null, 'ADMINISTRADOR tiene formulario de propuesta');
        const restInput = document.getElementById('policy-rest-input');
        const warningInput = document.getElementById('policy-warning-input');
        assert(restInput !== null && warningInput !== null, 'Inputs de descanso y alerta presentes');
        assert(restInput.value === '660', 'Input descanso inicializado con 660');
        assert(warningInput.value === '2400', 'Input alerta inicializado con 2400');

        // 3. Validación de límites y enteros en cliente (sin truncar decimales)
        typeInto(restInput, '660.5');
        await new Promise(r => setTimeout(r, 30));
        const previewBtn = document.querySelector('form.policy-form-section .policy-btn--secondary');
        previewBtn.click();
        await new Promise(r => setTimeout(r, 40));

        assert(document.getElementById('policy-rest-error') !== null, 'Muestra error cuando descanso tiene decimales');
        assert(document.getElementById('policy-rest-error').textContent.includes('sin decimales'), 'Indica que debe ser entero sin decimales');
        assert(lastPreviewRequest === null, 'No envía preview cuando input contiene decimales');

        typeInto(restInput, '1500');
        await new Promise(r => setTimeout(r, 30));
        previewBtn.click();
        await new Promise(r => setTimeout(r, 40));

        assert(document.getElementById('policy-rest-error') !== null, 'Muestra error cuando descanso supera 1440 min');
        assert(lastPreviewRequest === null, 'No envía preview cuando inputs superan el límite');

        typeInto(restInput, '720');
        typeInto(warningInput, '2520');
        await new Promise(r => setTimeout(r, 30));

        // 4. Previsualización
        previewBtn.click();
        await new Promise(r => setTimeout(r, 60));

        assert(lastPreviewRequest !== null, 'Se invocó previewPolicyChange');
        assert(lastPreviewRequest.minimumRestMinutes === 720, 'Envía 720 min de descanso propuesto');
        assert(lastPreviewRequest.weeklyWarningMinutes === 2520, 'Envía 2520 min de alerta propuesta');

        const previewBox = document.querySelector('.policy-preview-box');
        assert(previewBox !== null, 'Muestra caja de previsualización');
        assert(previewBox.textContent.includes('+60 min'), 'Muestra delta de descanso +60 min');
        assert(previewBox.textContent.includes('+120 min'), 'Muestra delta de alerta +120 min');
        assert(previewBox.textContent.includes('Huella: canonical-'), 'Muestra huella criptográfica canónica');

        // 5. Validación de motivo
        const activateForm = previewBox.querySelector('form.policy-reason-group');
        assert(activateForm !== null, 'Muestra formulario de activación tras previsualización exitosa');
        const reasonInput = document.getElementById('policy-reason-input');

        typeInto(reasonInput, '   ');
        await new Promise(r => setTimeout(r, 30));
        activateForm.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
        await new Promise(r => setTimeout(r, 40));

        assert(document.getElementById('policy-reason-error') !== null, 'Muestra error ante motivo en blanco');
        assert(activateCallCount === 0, 'No invoca activación si el motivo es inválido');

        typeInto(reasonInput, 'Ajuste según nuevo acuerdo de jornada semanal de 42h');
        await new Promise(r => setTimeout(r, 30));

        // 6. Activación con reintento tras fallo de red
        activateShouldFailWithNetwork = true;
        activateForm.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
        await new Promise(r => setTimeout(r, 60));

        assert(activateCallCount === 1, 'Primer intento de activación ejecutado');
        const keyAttempt1 = lastActivateIdempotencyKey;
        assert(keyAttempt1 !== null && keyAttempt1.length > 10, 'Generó Idempotency-Key UUID');
        assert(document.body.textContent.includes('Error de conexión con el servidor'), 'Muestra aviso de reintento por red');

        activateForm.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
        await new Promise(r => setTimeout(r, 60));

        assert(activateCallCount === 2, 'Segundo intento de activación ejecutado');
        const keyAttempt2 = lastActivateIdempotencyKey;
        assert(keyAttempt1 === keyAttempt2, 'Conserva exactamente la misma Idempotency-Key ante reintento por fallo de red');
        assert(document.body.textContent.includes('Política operativa v2 activada exitosamente'), 'Muestra banner de éxito con v2');
        assert(document.body.textContent.includes('v2 · Vigente'), 'Muestra v2 · Vigente');
        assert(document.body.textContent.includes('720 min'), 'Muestra nuevo descanso vigente 720 min');

        // 7. Conflicto Concurrente (409)
        if (document.querySelector('form.policy-form-section')?.hasAttribute('hidden')) {
          document.querySelector('.policy-proposal-toggle').click();
          await new Promise(r => setTimeout(r, 30));
        }
        typeInto(restInput, '660');
        await new Promise(r => setTimeout(r, 30));
        document.querySelector('form.policy-form-section .policy-btn--secondary').click();
        await new Promise(r => setTimeout(r, 60));

        const previewBox2 = document.querySelector('.policy-preview-box');
        assert(previewBox2 !== null, 'Segunda previsualización calculada');
        const reasonInput2 = document.getElementById('policy-reason-input');
        typeInto(reasonInput2, 'Retorno a jornada legal');
        await new Promise(r => setTimeout(r, 30));

        activateShouldFailWithConflict = true;
        const activateForm2 = previewBox2.querySelector('form.policy-reason-group');
        activateForm2.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
        await new Promise(r => setTimeout(r, 60));

        const conflictBanner = document.querySelector('.config-banner--conflict');
        assert(conflictBanner !== null, 'Muestra banner de conflicto concurrente 409');
        assert(conflictBanner.textContent.includes('cambió mientras'), 'Detalla el conflicto');

        const reloadBtn = conflictBanner.querySelector('.config-btn--reload');
        assert(reloadBtn !== null, 'Botón de recarga presente en banner de conflicto');
        reloadBtn.click();
        await new Promise(r => setTimeout(r, 60));

        assert(!document.querySelector('.config-banner--conflict'), 'El banner de conflicto desaparece tras recargar');

        // 8. Manejo de huella de validación inválida (INVALID_VALIDATION_FINGERPRINT)
        if (document.querySelector('form.policy-form-section')?.hasAttribute('hidden')) {
          document.querySelector('.policy-proposal-toggle').click();
          await new Promise(r => setTimeout(r, 30));
        }
        const restInputAfterReload = document.getElementById('policy-rest-input');
        typeInto(restInputAfterReload, '600');
        await new Promise(r => setTimeout(r, 30));
        const previewBtnAfterReload = document.querySelector('form.policy-form-section .policy-btn--secondary');
        previewBtnAfterReload.click();
        await new Promise(r => setTimeout(r, 60));

        const previewBox3 = document.querySelector('.policy-preview-box');
        assert(previewBox3 !== null, 'Tercera previsualización calculada para prueba de huella');
        const reasonInput3 = document.getElementById('policy-reason-input');
        typeInto(reasonInput3, 'Prueba de huella inválida');
        await new Promise(r => setTimeout(r, 30));

        activateShouldFailWithInvalidFingerprint = true;
        const activateForm3 = previewBox3.querySelector('form.policy-reason-group');
        activateForm3.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
        await new Promise(r => setTimeout(r, 60));

        assert(document.body.textContent.includes('Debes volver a previsualizar'), 'Indica que debe volver a previsualizar la propuesta');
        assert(document.querySelector('.policy-preview-box') === null, 'Limpia la previsualización anterior ante huella inválida');

        // 9. Historial de versiones
        const historyToggle = document.querySelector('.policy-history-toggle');
        assert(historyToggle !== null, 'Botón de alternar historial presente');
        historyToggle.click();
        await new Promise(r => setTimeout(r, 40));

        const historyList = document.querySelector('.policy-history-list');
        assert(historyList !== null, 'Lista de acordeones de historial visible al expandir');
        assert(historyList.textContent.includes('v2'), 'Historial incluye versión 2');
        assert(historyList.textContent.includes('v1'), 'Historial incluye versión 1');
        assert(historyList.textContent.includes('Vigente'), 'Identifica versión vigente en el historial');
        const firstAccordionBtn = historyList.querySelector('.policy-history-item__trigger');
        assert(firstAccordionBtn !== null, 'Acordeón de versión presente');
        firstAccordionBtn.click();
        await new Promise(r => setTimeout(r, 30));
        assert(firstAccordionBtn.getAttribute('aria-expanded') === 'true', 'Acordeón refleja aria-expanded=true al abrir');
        assert(document.querySelector('.policy-history-item__body') !== null, 'Detalle de reglas y motivo visible al abrir acordeón');

        const div = document.getElementById('browser-test-results');
        div.setAttribute('data-status', 'PASS');
        div.innerHTML = '<h3>SUCCESS</h3><pre>' + results.join('\\n') + '</pre>';
      } catch (err) {
        const div = document.getElementById('browser-test-results');
        div.setAttribute('data-status', 'FAIL');
        div.innerHTML = '<h3>FAILED</h3><pre>' + err.message + '\\n' + err.stack + '</pre>';
      }
    }

    runPolicyTests();
  `;

  writeFileSync(testEntryPath, clientTestScript);

  const buildResult = await esbuild.build({
    entryPoints: [testEntryPath],
    bundle: true,
    write: false,
    format: 'iife',
    plugins: [cssShim],
    define: {
      'process.env.NODE_ENV': '"development"'
    }
  });

  const bundleJs = buildResult.outputFiles[0].text;

  const htmlContent = `<!DOCTYPE html>
<html>
<head>
  <meta charset="utf-8">
  <title>Policy Browser Test</title>
</head>
<body>
  <div id="root"></div>
  <div id="browser-test-results"></div>
  <script>
${bundleJs}
  </script>
</body>
</html>`;

  writeFileSync(testHtmlPath, htmlContent, 'utf-8');

  try {
    const edgePath = 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe';
    const fileUri = 'file:///' + testHtmlPath.replace(/\\/g, '/');
    const cmd = `"${edgePath}" --headless=new --virtual-time-budget=10000 --dump-dom "${fileUri}"`;

    const stdout = execSync(cmd, { encoding: 'utf-8', timeout: 30000, maxBuffer: 25 * 1024 * 1024 });

    const resultsStart = stdout.indexOf('<div id="browser-test-results"');
    const bodyEnd = stdout.indexOf('</body>', resultsStart);
    const resultsSnippet = stdout.substring(resultsStart, bodyEnd > resultsStart ? bodyEnd : undefined);

    assert.ok(
      resultsSnippet.includes('data-status="PASS"'),
      `La interacción real en Edge headless falló. Salida:\n${resultsSnippet}`
    );
  } finally {
    if (existsSync(testEntryPath)) {
      try { unlinkSync(testEntryPath); } catch {}
    }
    if (existsSync(testHtmlPath)) {
      try { unlinkSync(testHtmlPath); } catch {}
    }
  }
});
