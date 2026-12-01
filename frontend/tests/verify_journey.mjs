/**
 * TurnoShift — Verificación Integral del Recorrido Principal (I3.1-c)
 * Ejecuta contra el backend real en http://localhost:8081:
 * 1. Autenticación Administrador
 * 2. Consulta de semana inicial
 * 3. Creación de borrador
 * 4. Asignación de turno
 * 5. Provocación y detección de conflicto real de validación (solapamiento de turnos)
 * 6. Limpieza del turno en conflicto
 * 7. Previsualización limpia y obtención de huella determinista
 * 8. Publicación atómica del horario
 * 9. Consulta personal de horario: caso no vinculado (403 EMPLOYEE_LINK_REQUIRED)
 * 10. Consulta personal con colaborador vinculado: turnos publicados (200 OK)
 * 11. Consulta personal de semana no publicada (UNPUBLISHED)
 */

import assert from 'node:assert/strict';

const BASE_URL = 'http://localhost:8081/api/v1';
const formatDurationMinutes = (m) => `${Math.floor(m / 60)}h ${m % 60}m`;

function getTestPassword() {
  const pass = process.env.TURNOSHIFT_TEST_PASSWORD;
  if (!pass) {
    throw new Error('Configura la variable de entorno TURNOSHIFT_TEST_PASSWORD para ejecutar la prueba con credenciales.');
  }
  return pass;
}

async function run() {
  const testPassword = getTestPassword();
  console.log('--- 1. Login Administrador ---');
  // Obtener CSRF anónimo
  const csrfRes = await fetch(`${BASE_URL}/auth/csrf`);
  const initialCookie = csrfRes.headers.get('set-cookie');
  const csrfData = await csrfRes.json();
  const anonCsrfToken = csrfData.token;

  // Iniciar sesión
  const loginRes = await fetch(`${BASE_URL}/auth/login`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'X-CSRF-TOKEN': anonCsrfToken,
      'Cookie': initialCookie
    },
    body: JSON.stringify({
      organizationCode: 'DEMO-2026',
      email: 'admin.demo@turnoshift.local',
      password: testPassword
    })
  });
  assert.equal(loginRes.status, 200, 'Login admin exitoso');
  const authCookie = loginRes.headers.get('set-cookie') || initialCookie;

  // Obtener CSRF autenticado
  const authCsrfRes = await fetch(`${BASE_URL}/auth/csrf`, {
    headers: { Cookie: authCookie }
  });
  const authCsrfData = await authCsrfRes.json();
  const csrfToken = authCsrfData.token;
  console.log('✓ Sesión iniciada y CSRF obtenido');

  const adminHeaders = {
    'Content-Type': 'application/json',
    'X-CSRF-TOKEN': csrfToken,
    'Cookie': authCookie
  };

  const weekStart = '2026-11-23';

  console.log('--- 2. Consulta de semana inicial ---');
  const weekRes = await fetch(`${BASE_URL}/schedules/week?weekStart=${weekStart}`, {
    headers: { Cookie: authCookie }
  });
  assert.equal(weekRes.status, 200);
  const weekData = await weekRes.json();
  console.log('✓ Estado semanal obtenido. Borrador activo inicial:', weekData.activeDraft);

  // Si hubiera un borrador residual de pruebas previas, descartarlo
  let currentDraft = weekData.activeDraft;
  if (currentDraft) {
    console.log('Descartando borrador residual anterior...');
    await fetch(`${BASE_URL}/schedule-drafts/${currentDraft.id}/discard`, {
      method: 'POST',
      headers: {
        ...adminHeaders,
        'Idempotency-Key': crypto.randomUUID()
      },
      body: JSON.stringify({ expectedDraftLockVersion: currentDraft.lockVersion })
    });
    console.log('✓ Borrador residual descartado');
  }

  console.log('--- 3. Crear nuevo borrador ---');
  const createDraftRes = await fetch(`${BASE_URL}/schedules/week/drafts`, {
    method: 'POST',
    headers: {
      ...adminHeaders,
      'Idempotency-Key': crypto.randomUUID()
    },
    body: JSON.stringify({
      weekStart,
      initializeFromCurrentPublication: false
    })
  });
  assert.equal(createDraftRes.status, 201, 'Creación de borrador devuelve 201 Created');
  const draftCreated = await createDraftRes.json();
  assert.equal(draftCreated.status, 'BORRADOR');
  console.log('✓ Borrador creado con ID:', draftCreated.id, 'lockVersion:', draftCreated.lockVersion);

  // Consultar empleados y puestos
  const empRes = await fetch(`${BASE_URL}/employees`, { headers: { Cookie: authCookie } });
  const employees = await empRes.json();
  const targetEmp = employees.find(e => e.code === 'EMP-001') || employees[0];

  const posRes = await fetch(`${BASE_URL}/positions`, { headers: { Cookie: authCookie } });
  const positions = await posRes.json();
  const targetPos = positions.find(p => p.id === targetEmp.positionId) || positions[0];

  console.log('--- 4. Añadir asignación regular de turno ---');
  const addRes = await fetch(`${BASE_URL}/schedule-drafts/${draftCreated.id}/assignments`, {
    method: 'POST',
    headers: {
      ...adminHeaders,
      'Idempotency-Key': crypto.randomUUID()
    },
    body: JSON.stringify({
      employeeId: targetEmp.id,
      positionId: targetPos.id,
      startsAt: '2026-11-23T08:00:00Z',
      endsAt: '2026-11-23T16:00:00Z',
      expectedDraftLockVersion: draftCreated.lockVersion
    })
  });
  assert.equal(addRes.status, 201, 'Turno añadido exitosamente (201)');
  const draftWithShift = await addRes.json();
  assert.equal(draftWithShift.assignments.length, 1);
  console.log('✓ Turno regular añadido. Total asignaciones:', draftWithShift.assignments.length, 'lockVersion:', draftWithShift.lockVersion);

  console.log('--- 5. Provocar y comprobar conflicto real de validación (solapamiento) ---');
  const overlapRes = await fetch(`${BASE_URL}/schedule-drafts/${draftCreated.id}/assignments`, {
    method: 'POST',
    headers: {
      ...adminHeaders,
      'Idempotency-Key': crypto.randomUUID()
    },
    body: JSON.stringify({
      employeeId: targetEmp.id,
      positionId: targetPos.id,
      startsAt: '2026-11-23T12:00:00Z',
      endsAt: '2026-11-23T20:00:00Z',
      expectedDraftLockVersion: draftWithShift.lockVersion
    })
  });
  assert.equal(overlapRes.status, 201);
  const draftWithOverlap = await overlapRes.json();
  assert.equal(draftWithOverlap.assignments.length, 2);

  // Previsualizar publicación: debe fallar con SHIFT_OVERLAP
  const previewConflictRes = await fetch(`${BASE_URL}/schedule-drafts/${draftCreated.id}/publication-preview`, {
    method: 'POST',
    headers: adminHeaders
  });
  assert.equal(previewConflictRes.status, 200);
  const previewConflict = await previewConflictRes.json();
  assert.equal(previewConflict.canPublish, false, 'canPublish debe ser false por conflicto');
  assert.ok(previewConflict.blockingErrors.length > 0, 'Debe haber errores bloqueantes');
  const overlapError = previewConflict.blockingErrors.find(e => e.code === 'SHIFT_OVERLAP');
  assert.ok(overlapError, 'Se detectó error bloqueante SHIFT_OVERLAP real');
  console.log('✓ Conflicto detectado exitosamente:', overlapError.code, '-', overlapError.message);

  console.log('--- 6. Eliminar turno en conflicto ---');
  const conflictAssignment = draftWithOverlap.assignments.find(a => a.startsAt === '2026-11-23T12:00:00Z');
  const removeRes = await fetch(`${BASE_URL}/schedule-drafts/${draftCreated.id}/assignments/${conflictAssignment.id}/remove`, {
    method: 'POST',
    headers: {
      ...adminHeaders,
      'Idempotency-Key': crypto.randomUUID()
    },
    body: JSON.stringify({ expectedDraftLockVersion: draftWithOverlap.lockVersion })
  });
  assert.equal(removeRes.status, 200);
  const cleanDraft = await removeRes.json();
  assert.equal(cleanDraft.assignments.length, 1);
  console.log('✓ Turno en conflicto eliminado. lockVersion:', cleanDraft.lockVersion);

  console.log('--- 7. Previsualización limpia y obtención de huella ---');
  const previewCleanRes = await fetch(`${BASE_URL}/schedule-drafts/${draftCreated.id}/publication-preview`, {
    method: 'POST',
    headers: adminHeaders
  });
  assert.equal(previewCleanRes.status, 200);
  const cleanPreview = await previewCleanRes.json();
  assert.equal(cleanPreview.canPublish, true, 'canPublish debe ser true');
  assert.equal(cleanPreview.blockingErrors.length, 0);
  assert.ok(cleanPreview.validationFingerprint, 'Huella generada');
  console.log('✓ Previsualización limpia. Huella SHA-256:', cleanPreview.validationFingerprint);

  console.log('--- 8. Publicación atómica ---');
  const publishRes = await fetch(`${BASE_URL}/schedule-drafts/${draftCreated.id}/publish`, {
    method: 'POST',
    headers: {
      ...adminHeaders,
      'Idempotency-Key': crypto.randomUUID()
    },
    body: JSON.stringify({
      expectedDraftLockVersion: cleanDraft.lockVersion,
      validationFingerprint: cleanPreview.validationFingerprint,
      confirmEmptySchedule: false,
      acknowledgedWarningFingerprints: [],
      changeReason: 'Publicación de prueba validada'
    })
  });
  assert.equal(publishRes.status, 201, 'Publicación devuelve 201 Created');
  const published = await publishRes.json();
  assert.equal(published.assignmentCount, 1);
  console.log('✓ Horario publicado exitosamente. Versión:', published.publicationNumber, 'Turnos:', published.assignmentCount);

  console.log('--- 9. Consulta personal sin vínculo de colaborador ---');
  // El usuario admin no tiene employee_id vinculado
  const unlinkedRes = await fetch(`${BASE_URL}/my/schedule?weekStart=${weekStart}`, {
    headers: { Cookie: authCookie }
  });
  assert.equal(unlinkedRes.status, 403);
  const unlinkedBody = await unlinkedRes.json();
  assert.equal(unlinkedBody.code, 'EMPLOYEE_LINK_REQUIRED');
  console.log('✓ Usuario no vinculado recibe 403 EMPLOYEE_LINK_REQUIRED:', unlinkedBody.detail);

  console.log('--- 10. Consulta personal con colaborador vinculado ---');
  // 10a. Login como Carlos Mendoza (COLABORADOR vinculado a EMP-001)
  const colabCsrfRes = await fetch(`${BASE_URL}/auth/csrf`);
  const colabInitCookie = colabCsrfRes.headers.get('set-cookie');
  const colabAnonCsrf = (await colabCsrfRes.json()).token;

  const colabLoginRes = await fetch(`${BASE_URL}/auth/login`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'X-CSRF-TOKEN': colabAnonCsrf,
      'Cookie': colabInitCookie
    },
    body: JSON.stringify({
      organizationCode: 'DEMO-2026',
      email: 'carlos.mendoza@turnoshift.local',
      password: testPassword
    })
  });
  assert.equal(colabLoginRes.status, 200, 'Login colaborador exitoso');
  const colabAuthCookie = colabLoginRes.headers.get('set-cookie') || colabInitCookie;

  // 10b. Consultar semana publicada donde tiene turno asignado
  const colabScheduleRes = await fetch(`${BASE_URL}/my/schedule?weekStart=${weekStart}`, {
    headers: { Cookie: colabAuthCookie }
  });
  assert.equal(colabScheduleRes.status, 200, 'Consulta personal de horario devuelve 200 OK');
  const mySchedule = await colabScheduleRes.json();
  assert.equal(mySchedule.scheduleStatus, 'PUBLISHED', 'Estado debe ser PUBLISHED');
  assert.equal(mySchedule.publicationNumber, published.publicationNumber, 'Versión de publicación debe coincidir');
  assert.equal(mySchedule.shifts.length, 1, 'Debe contener exactamente 1 turno');
  assert.equal(mySchedule.totalPlannedMinutes, 480, 'Total planificado debe ser 480 min (8h)');
  assert.equal(mySchedule.shifts[0].durationMinutes, 480);
  assert.equal(mySchedule.shifts[0].positionName, 'Mantenimiento');
  console.log('✓ Horario personal publicado obtenido exitosamente:', mySchedule.shifts[0].positionName, formatDurationMinutes(mySchedule.totalPlannedMinutes));

  // 10c. Consultar semana no publicada (2026-12-07)
  const unpubScheduleRes = await fetch(`${BASE_URL}/my/schedule?weekStart=2026-12-07`, {
    headers: { Cookie: colabAuthCookie }
  });
  assert.equal(unpubScheduleRes.status, 200);
  const unpubSchedule = await unpubScheduleRes.json();
  assert.equal(unpubSchedule.scheduleStatus, 'UNPUBLISHED', 'Estado debe ser UNPUBLISHED');
  assert.equal(unpubSchedule.shifts.length, 0);
  console.log('✓ Semana no publicada devuelve UNPUBLISHED:', unpubSchedule.scheduleStatus);

  // 10d. Colaborador intenta acceder a endpoints administrativos de planificación -> 403 Forbidden
  const forbiddenDraftRes = await fetch(`${BASE_URL}/schedules/week/drafts`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'X-CSRF-TOKEN': colabAnonCsrf,
      'Cookie': colabAuthCookie
    },
    body: JSON.stringify({ weekStart: '2026-12-07', initializeFromCurrentPublication: false })
  });
  assert.equal(forbiddenDraftRes.status, 403, 'Colaborador no tiene acceso a crear borradores');
  console.log('✓ Control de acceso RBAC verificado: Colaborador bloqueado con 403 Forbidden de planificación');

  console.log('\n=============================================');
  console.log('TODAS LAS PRUEBAS DEL RECORRIDO PRINCIPAL PASARON CON ÉXITO');
  console.log('=============================================');
}

run().catch((err) => {
  console.error('Error en verificación:', err);
  process.exit(1);
});
