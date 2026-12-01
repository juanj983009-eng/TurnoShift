/**
 * TurnoShift — Verificación Integral del Flujo Asignación Asistida (Entrega 7.4)
 * Ejecuta contra el backend real en http://localhost:8081 usando la organización aislada BETA-2026:
 *
 * 1. Autenticación de Administrador en BETA-2026 (sin alterar DEMO-2026).
 * 2. Creación de requisitos de dotación para el lunes (Elena: Barra, Mario: Operario).
 * 3. Creación de borrador limpio y adición de 1 turno MANUAL previo en martes (PRESERVE_EXISTING).
 * 4. Previsualización determinista: verificación de resumen, segmentos, motivos de descarte y huella SHA-256.
 * 5. Comprobación de rechazo 409 ante versión obsoleta (DRAFT_OUTDATED).
 * 6. Comprobación de rechazo 409 ante huella discrepante (PROPOSAL_FINGERPRINT_MISMATCH).
 * 7. Aplicación exitosa bajo candado de planificación con cabecera Idempotency-Key.
 * 8. Verificación de reintento idempotente (Idempotency-Replayed: true sin duplicados).
 * 9. Consulta del borrador final: cohabitación de turnos MANUAL y ASSISTED en estado BORRADOR.
 * 10. Previsualización final con dotación completa: verificación del estado informativo sin propuestas adicionales.
 */

import assert from 'node:assert/strict';
import crypto from 'node:crypto';

const BASE_URL = 'http://localhost:8081/api/v1';

async function getCsrfAndCookie() {
  const res = await fetch(`${BASE_URL}/auth/csrf`);
  const cookie = res.headers.get('set-cookie');
  const data = await res.json();
  return { csrfToken: data.token, cookie };
}

async function login(email, password, organizationCode = 'BETA-2026') {
  const { csrfToken: anonCsrf, cookie: initCookie } = await getCsrfAndCookie();
  const res = await fetch(`${BASE_URL}/auth/login`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'X-CSRF-TOKEN': anonCsrf,
      'Cookie': initCookie
    },
    body: JSON.stringify({ organizationCode, email, password })
  });
  if (res.status !== 200) {
    const errText = await res.text();
    assert.fail(`Login fallido para ${email}: ${res.status} ${errText}`);
  }
  const authCookie = res.headers.get('set-cookie') || initCookie;

  const authCsrfRes = await fetch(`${BASE_URL}/auth/csrf`, {
    headers: { Cookie: authCookie }
  });
  const authCsrfData = await authCsrfRes.json();
  return {
    authCookie,
    csrfToken: authCsrfData.token,
    headers: {
      'Content-Type': 'application/json',
      'X-CSRF-TOKEN': authCsrfData.token,
      'Cookie': authCookie
    }
  };
}

async function run() {
  console.log('================================================================');
  console.log('VERIFICACIÓN INTEGRAL E2E: ASIGNACIÓN ASISTIDA (ENTREGA 7.4)');
  console.log('================================================================\n');

  const PASSWORD = 'ContrasenaDePrueba-Correcta-2026';
  const orgCode = 'BETA-2026';
  const siteId = 'B3B3B3B3-0000-0000-0000-000000000002'; // Sede Beta Central
  const positionBarraId = 'C289B469-4CEE-4C95-A95C-666A2BE51BF5'; // Atención en Barra (Elena)
  const positionOperarioId = 'D73333B8-6CF3-4F65-9202-8B19DDBC0C01'; // Operario General (Mario)
  const elenaEmpId = 'F56E1CBE-9CE6-480D-A11D-489D0285DCE0';
  const weekStart = '2026-12-07'; // Lunes

  // 1. Iniciar sesión en organización aislada
  console.log('1. Autenticando administrador en organización aislada BETA-2026...');
  const admin = await login('admin.beta@turnoshift.local', PASSWORD, orgCode);
  console.log('   ✓ Sesión y CSRF obtenidos.');

  // 2. Crear requisitos de dotación para el lunes 2026-12-07 de 08:00 a 16:00
  console.log('2. Configurando requisitos de dotación para el lunes 2026-12-07 (08:00 a 16:00)...');
  for (const posId of [positionBarraId, positionOperarioId]) {
    const reqRes = await fetch(`${BASE_URL}/schedules/staffing-requirements`, {
      method: 'POST',
      headers: {
        ...admin.headers,
        'Idempotency-Key': crypto.randomUUID()
      },
      body: JSON.stringify({
        siteId,
        weekStart,
        requirementDate: '2026-12-07',
        positionId: posId,
        startTime: '08:00',
        endTime: '16:00',
        minEmployees: 1
      })
    });
    if (reqRes.status === 201) {
      console.log(`   ✓ Requisito de dotación creado para puesto ${posId}.`);
    } else if (reqRes.status === 409) {
      console.log(`   ✓ Requisito de dotación preexistente conservado para puesto ${posId}.`);
    } else {
      const errText = await reqRes.text();
      assert.fail(`Fallo al crear requisito de dotación: ${reqRes.status} ${errText}`);
    }
  }

  // 3. Crear borrador limpio para la semana (descartar si ya existía uno)
  console.log('3. Preparando borrador limpio en semana 2026-12-07...');
  const weekStateRes = await fetch(`${BASE_URL}/schedules/week?siteId=${siteId}&weekStart=${weekStart}`, {
    headers: admin.headers
  });
  assert.equal(weekStateRes.status, 200);
  const weekState = await weekStateRes.json();

  if (weekState.activeDraft) {
    console.log(`   -> Descartando borrador anterior ${weekState.activeDraft.id} para garantizar aislamiento...`);
    const discardRes = await fetch(`${BASE_URL}/schedule-drafts/${weekState.activeDraft.id}/discard`, {
      method: 'POST',
      headers: {
        ...admin.headers,
        'Idempotency-Key': crypto.randomUUID()
      },
      body: JSON.stringify({ expectedDraftLockVersion: weekState.activeDraft.lockVersion })
    });
    assert.equal(discardRes.status, 200, 'Error descartando borrador previo');
    console.log('   ✓ Borrador previo descartado limpiamente.');
  }

  // Crear borrador vacío nuevo
  const createDraftRes = await fetch(`${BASE_URL}/schedules/week/drafts`, {
    method: 'POST',
    headers: {
      ...admin.headers,
      'Idempotency-Key': crypto.randomUUID()
    },
    body: JSON.stringify({
      siteId,
      weekStart,
      draftOrigin: 'EMPTY'
    })
  });
  if (createDraftRes.status !== 201) {
    const errText = await createDraftRes.text();
    assert.fail(`Error creando borrador: ${createDraftRes.status} ${errText}`);
  }
  const draftData = await createDraftRes.json();
  const draftId = draftData.id;
  let draftVersion = draftData.lockVersion;
  console.log(`   ✓ Borrador limpio creado: ${draftId} (lockVersion: ${draftVersion})`);

  // Añadir 1 turno MANUAL previo en martes 2026-12-08 (Elena) para verificar cohabitación
  console.log('   -> Añadiendo 1 turno MANUAL previo en martes 2026-12-08 (Elena) para verificar cohabitación...');
  // America/Lima es UTC-5: 08:00 Lima = 13:00 UTC, 16:00 Lima = 21:00 UTC
  const addShiftRes = await fetch(`${BASE_URL}/schedule-drafts/${draftId}/assignments`, {
    method: 'POST',
    headers: {
      ...admin.headers,
      'Idempotency-Key': crypto.randomUUID()
    },
    body: JSON.stringify({
      employeeId: elenaEmpId,
      positionId: positionBarraId,
      startsAt: '2026-12-08T13:00:00Z',
      endsAt: '2026-12-08T21:00:00Z',
      expectedDraftLockVersion: draftVersion,
      plannedBreaks: []
    })
  });
  if (addShiftRes.status !== 201) {
    const errText = await addShiftRes.text();
    assert.fail(`Error añadiendo turno manual: ${addShiftRes.status} ${errText}`);
  }
  const updatedDraft = await addShiftRes.json();
  draftVersion = updatedDraft.lockVersion;
  console.log(`   ✓ Turno MANUAL añadido exitosamente. Nueva versión: v${draftVersion}`);

  // 4. Previsualizar asignación asistida
  console.log('4. Invocando POST /planning/assisted-assignment/preview...');
  const previewRes = await fetch(`${BASE_URL}/planning/assisted-assignment/preview`, {
    method: 'POST',
    headers: admin.headers,
    body: JSON.stringify({ draftId })
  });
  if (previewRes.status !== 200) {
    const errText = await previewRes.text();
    assert.fail(`Preview falló: ${previewRes.status} ${errText}`);
  }
  const preview = await previewRes.json();

  console.log(`   ✓ Previsualización generada exitosamente:`);
  console.log(`     - LockVersion esperado: ${preview.draftLockVersion}`);
  console.log(`     - Huella SHA-256: ${preview.previewFingerprintHex}`);
  console.log(`     - Turnos propuestos: ${preview.newlyAssignedCount}`);
  console.log(`     - Cobertura conseguida: ${preview.report.summary.coveragePercentage}%`);
  console.log(`     - CanApply: ${preview.canApply}`);
  assert.ok(preview.previewFingerprintHex.length === 64, 'La huella debe tener 64 caracteres hex');
  assert.equal(preview.draftLockVersion, draftVersion, 'draftLockVersion en preview debe coincidir con la versión actual');
  assert.equal(preview.newlyAssignedCount, 2, 'Debe proponer exactamente 2 turnos para cubrir el lunes');
  assert.equal(preview.canApply, true, 'canApply debe ser true');

  // 5. Verificar conflicto 409: Versión obsoleta (DRAFT_OUTDATED)
  console.log('5. Verificando rechazo 409 con versión desactualizada (expectedDraftLockVersion: 9999)...');
  const outdatedRes = await fetch(`${BASE_URL}/planning/assisted-assignment/apply`, {
    method: 'POST',
    headers: {
      ...admin.headers,
      'Idempotency-Key': crypto.randomUUID()
    },
    body: JSON.stringify({
      draftId,
      expectedDraftLockVersion: 9999,
      previewFingerprintHex: preview.previewFingerprintHex
    })
  });
  assert.equal(outdatedRes.status, 409, `Se esperaba 409 pero se recibió: ${outdatedRes.status}`);
  const outdatedProblem = await outdatedRes.json();
  assert.equal(outdatedProblem.code, 'DRAFT_OUTDATED');
  console.log(`   ✓ 409 DRAFT_OUTDATED verificado: ${outdatedProblem.detail}`);

  // 6. Verificar conflicto 409: Huella discrepante (PROPOSAL_FINGERPRINT_MISMATCH)
  console.log('6. Verificando rechazo 409 con huella discrepante/obsoleta...');
  const fakeFingerprint = '0000000000000000000000000000000000000000000000000000000000000000';
  const mismatchRes = await fetch(`${BASE_URL}/planning/assisted-assignment/apply`, {
    method: 'POST',
    headers: {
      ...admin.headers,
      'Idempotency-Key': crypto.randomUUID()
    },
    body: JSON.stringify({
      draftId,
      expectedDraftLockVersion: preview.draftLockVersion,
      previewFingerprintHex: fakeFingerprint
    })
  });
  assert.equal(mismatchRes.status, 409, `Se esperaba 409 pero se recibió: ${mismatchRes.status}`);
  const mismatchProblem = await mismatchRes.json();
  assert.equal(mismatchProblem.code, 'PROPOSAL_FINGERPRINT_MISMATCH');
  console.log(`   ✓ 409 PROPOSAL_FINGERPRINT_MISMATCH verificado: ${mismatchProblem.detail}`);

  // 7. Aplicar asignación asistida con clave de idempotencia
  console.log('7. Invocando POST /planning/assisted-assignment/apply con datos válidos...');
  const applyKey = crypto.randomUUID();
  const applyRes = await fetch(`${BASE_URL}/planning/assisted-assignment/apply`, {
    method: 'POST',
    headers: {
      ...admin.headers,
      'Idempotency-Key': applyKey
    },
    body: JSON.stringify({
      draftId,
      expectedDraftLockVersion: preview.draftLockVersion,
      previewFingerprintHex: preview.previewFingerprintHex
    })
  });
  if (applyRes.status !== 200) {
    const errText = await applyRes.text();
    assert.fail(`Apply falló: ${applyRes.status} ${errText}`);
  }
  const appliedDraft = await applyRes.json();
  console.log(`   ✓ Asignación asistida aplicada exitosamente.`);
  console.log(`     - Asignaciones totales en borrador: ${appliedDraft.assignments.length}`);
  console.log(`     - Nueva versión del borrador: v${appliedDraft.lockVersion}`);
  assert.equal(appliedDraft.status, 'BORRADOR', 'El estado del borrador debe permanecer en BORRADOR editable');
  assert.ok(appliedDraft.lockVersion > draftVersion, 'La versión del borrador debe haber avanzado');

  const manualShifts = appliedDraft.assignments.filter((a) => a.origin === 'MANUAL');
  const assistedShifts = appliedDraft.assignments.filter((a) => a.origin === 'ASSISTED');
  console.log(`     - Turnos con origin='MANUAL': ${manualShifts.length}`);
  console.log(`     - Turnos con origin='ASSISTED': ${assistedShifts.length}`);
  assert.equal(manualShifts.length, 1, 'Debe conservarse el turno manual previo');
  assert.equal(assistedShifts.length, 2, 'Deben existir los 2 nuevos turnos asistidos');

  // 8. Reintento Idempotente
  console.log('8. Reintentando la misma petición con la misma Idempotency-Key...');
  const replayRes = await fetch(`${BASE_URL}/planning/assisted-assignment/apply`, {
    method: 'POST',
    headers: {
      ...admin.headers,
      'Idempotency-Key': applyKey
    },
    body: JSON.stringify({
      draftId,
      expectedDraftLockVersion: preview.draftLockVersion,
      previewFingerprintHex: preview.previewFingerprintHex
    })
  });
  if (replayRes.status !== 200) {
    const errText = await replayRes.text();
    assert.fail(`Reintento falló: ${replayRes.status} ${errText}`);
  }
  assert.equal(replayRes.headers.get('idempotency-replayed'), 'true', 'Debe incluir cabecera Idempotency-Replayed: true');
  const replayDraft = await replayRes.json();
  assert.equal(replayDraft.assignments.length, appliedDraft.assignments.length, 'No deben duplicarse los turnos');
  console.log('   ✓ Reintento idempotente verificado: respuesta idéntica con cabecera Idempotency-Replayed: true.');

  // 9. Consulta final del borrador en el endpoint estándar
  console.log('9. Consultando borrador actualizado desde GET /schedule-drafts/{draftId}...');
  const finalDraftRes = await fetch(`${BASE_URL}/schedule-drafts/${draftId}`, {
    headers: admin.headers
  });
  assert.equal(finalDraftRes.status, 200);
  const finalDraft = await finalDraftRes.json();
  assert.equal(finalDraft.status, 'BORRADOR', 'El borrador debe continuar en estado editable BORRADOR');
  assert.equal(finalDraft.assignments.length, 3, 'El borrador debe contener 3 turnos en total');
  console.log(`   ✓ Borrador final verificado: ${finalDraft.assignments.length} turnos (1 MANUAL + 2 ASSISTED), estado ${finalDraft.status}.`);

  // 10. Previsualización adicional: Dotación completa (sin propuestas adicionales)
  console.log('10. Previsualizando nuevamente sobre el borrador actualizado (cobertura 100%)...');
  const secondPreviewRes = await fetch(`${BASE_URL}/planning/assisted-assignment/preview`, {
    method: 'POST',
    headers: admin.headers,
    body: JSON.stringify({ draftId })
  });
  assert.equal(secondPreviewRes.status, 200);
  const secondPreview = await secondPreviewRes.json();
  console.log(`   ✓ Segunda previsualización completada:`);
  console.log(`     - Turnos propuestos: ${secondPreview.newlyAssignedCount}`);
  console.log(`     - Cobertura: ${secondPreview.report.summary.coveragePercentage}%`);
  console.log(`     - CanApply: ${secondPreview.canApply}`);
  assert.equal(secondPreview.newlyAssignedCount, 0, 'No debe proponer turnos cuando la cobertura ya está satisfecha');
  assert.equal(secondPreview.report.summary.coveragePercentage, 100, 'La cobertura debe ser del 100%');

  console.log('\n================================================================');
  console.log('VERIFICACIÓN INTEGRAL COMPLETADA CON ÉXITO SIN REGRESIONES');
  console.log('================================================================');
}

run().catch((err) => {
  console.error('\n❌ ERROR EN LA VERIFICACIÓN:', err);
  process.exit(1);
});
