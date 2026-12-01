import assert from 'node:assert/strict';
import { execSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

const BASE_URL = 'http://localhost:8081/api/v1';

function getTestPassword() {
  if (process.env.TURNOSHIFT_TEST_PASSWORD) return process.env.TURNOSHIFT_TEST_PASSWORD;
  try {
    const out = execSync("powershell -NoProfile -Command \"[Environment]::GetEnvironmentVariable('TURNOSHIFT_TEST_PASSWORD', 'User')\"", { stdio: ['pipe', 'pipe', 'ignore'] }).toString().trim();
    if (out) return out;
  } catch {}
  return null;
}

async function getCsrfAndCookie() {
  const res = await fetch(`${BASE_URL}/auth/csrf`);
  const cookie = res.headers.get('set-cookie');
  const data = await res.json();
  return { csrfToken: data.token, cookie };
}

async function login(email, password, organizationCode = 'DEMO-2026') {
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
  assert.equal(res.status, 200, `Login fallido para ${email}: ${res.status}`);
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
  console.log('=== Verificación E2E de Disponibilidad con Múltiples Franjas (V22) ===');
  console.log('[DISABLED] Este script ha sido desactivado para evitar modificar datos de DEMO-2026 o de Carlos Mendoza.');
  return;

  // 1. Login como colaborador Carlos Mendoza
  console.log('1. Autenticando colaborador Carlos Mendoza...');
  const carlos = await login('carlos.mendoza@turnoshift.local', testPassword);

  const sessionRes = await fetch(`${BASE_URL}/auth/session`, { headers: carlos.headers });
  assert.equal(sessionRes.status, 200);
  const session = await sessionRes.json();
  const carlosEmpId = session.user.employeeId;
  assert.ok(carlosEmpId, 'Carlos debe tener un employeeId vinculado');
  console.log('   Colaborador verificado. employeeId vinculado presente.');

  // 2. Verificar conservación de datos tras migración V22
  console.log('2. Verificando conservación de franjas existentes tras migración V22...');
  const initialRes = await fetch(`${BASE_URL}/me/weekly-availability`, { headers: carlos.headers });
  assert.equal(initialRes.status, 200);
  const initialData = await initialRes.json();
  assert.equal(initialData.employeeId, carlosEmpId);
  assert.equal(initialData.slots.length, 5, 'Deben conservarse las 5 franjas registradas antes de V22');
  console.log('   Conservación confirmada: 5 franjas existentes intactas tras V22.');

  // 3. Registrar múltiples franjas en el mismo día (jornada partida el Lunes: 08:00-12:00 y 14:00-18:00)
  console.log('3. Registrando jornada partida (2 franjas el Lunes) y franjas habituales...');
  const multipleSlots = [
    { dayOfWeek: 1, startTime: '08:00', endTime: '12:00' },
    { dayOfWeek: 1, startTime: '14:00', endTime: '18:00' },
    { dayOfWeek: 2, startTime: '08:00', endTime: '16:00' },
    { dayOfWeek: 3, startTime: '08:00', endTime: '16:00' },
    { dayOfWeek: 4, startTime: '08:00', endTime: '16:00' },
    { dayOfWeek: 5, startTime: '08:00', endTime: '16:00' }
  ];

  const updateRes = await fetch(`${BASE_URL}/me/weekly-availability`, {
    method: 'PUT',
    headers: carlos.headers,
    body: JSON.stringify({ slots: multipleSlots })
  });
  assert.equal(updateRes.status, 200, `Error actualizando disponibilidad: ${updateRes.status}`);
  const updateData = await updateRes.json();
  assert.equal(updateData.slots.length, 6, 'Deben registrarse exactamente 6 franjas');

  const mondaySlots = updateData.slots.filter((s) => s.dayOfWeek === 1);
  assert.equal(mondaySlots.length, 2, 'Lunes debe contener 2 franjas');
  assert.equal(mondaySlots[0].startTime, '08:00');
  assert.equal(mondaySlots[0].endTime, '12:00');
  assert.equal(mondaySlots[1].startTime, '14:00');
  assert.equal(mondaySlots[1].endTime, '18:00');
  console.log('   Múltiples franjas por día registradas exitosamente (Lunes: 08:00-12:00 y 14:00-18:00).');

  // 4. Supervisor consulta disponibilidad de Carlos y verifica las franjas múltiples
  console.log('4. Autenticando Supervisor para consultar disponibilidad con múltiples franjas...');
  const supervisor = await login('supervisor.demo@turnoshift.local', testPassword);

  const supervisorQueryRes = await fetch(`${BASE_URL}/employees/${carlosEmpId}/weekly-availability`, {
    headers: supervisor.headers
  });
  assert.equal(supervisorQueryRes.status, 200);
  const supervisorQueryData = await supervisorQueryRes.json();
  assert.equal(supervisorQueryData.employeeId, carlosEmpId);
  assert.equal(supervisorQueryData.slots.length, 6);
  const supMondaySlots = supervisorQueryData.slots.filter((s) => s.dayOfWeek === 1);
  assert.equal(supMondaySlots.length, 2);
  console.log('   Supervisor consultó exitosamente las franjas múltiples del colaborador.');

  // 5. Validar rechazo y mensaje descriptivo ante franjas solapadas en el mismo día
  console.log('5. Verificando rechazo y explicación ante franjas solapadas...');
  const overlapRes = await fetch(`${BASE_URL}/me/weekly-availability`, {
    method: 'PUT',
    headers: carlos.headers,
    body: JSON.stringify({
      slots: [
        { dayOfWeek: 1, startTime: '08:00', endTime: '14:00' },
        { dayOfWeek: 1, startTime: '12:00', endTime: '17:00' }
      ]
    })
  });
  assert.equal(overlapRes.status, 400, 'Debe rechazar solapamientos con HTTP 400');
  const overlapProblem = await overlapRes.json();
  assert.equal(overlapProblem.code, 'VALIDATION_FAILED');
  assert.match(overlapProblem.detail, /se solapan/i, 'El mensaje debe explicar el solapamiento');
  console.log(`   Rechazo de solapamiento confirmado: "${overlapProblem.detail}".`);

  // 6. Validar rechazo de horas invertidas
  console.log('6. Verificando rechazo de intervalo invertido...');
  const invRes = await fetch(`${BASE_URL}/me/weekly-availability`, {
    method: 'PUT',
    headers: carlos.headers,
    body: JSON.stringify({
      slots: [
        { dayOfWeek: 1, startTime: '16:00', endTime: '08:00' }
      ]
    })
  });
  assert.equal(invRes.status, 400, 'Debe rechazar intervalo invertido con 400');
  console.log('   Rechazo de intervalo invertido confirmado (HTTP 400).');

  console.log('=== Todas las comprobaciones E2E de Franjas Múltiples (V22) PASARON con ÉXITO ===');
}

run().catch((err) => {
  console.error('[FAIL]', err.message);
  process.exit(1);
});
