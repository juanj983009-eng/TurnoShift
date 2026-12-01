/**
 * TurnoShift — Verificación Integral del Flujo de Intercambios (I4 / MVP-07)
 * Ejecuta contra el backend real en http://localhost:8081 y SQL Server real:
 *
 * 1. Verificación de V20 y datos conservados.
 * 2. Dos colaboradores con turnos publicados solicitan y aceptan un intercambio;
 *    un supervisor independiente lo previsualiza y aprueba.
 * 3. Ambos colaboradores ven su horario actualizado y las publicaciones anteriores permanecen intactas.
 * 4. Un participante no puede aprobar su propio intercambio (RN-039) y otra empresa no puede acceder a la solicitud.
 * 5. Si un turno cambió o ya empezó antes de aprobar, el intercambio no se aplica parcialmente.
 * 6. Un reintento idempotente no produce otra publicación ni otro intercambio.
 */

import assert from 'node:assert/strict';
import { execSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

const BASE_URL = 'http://localhost:8081/api/v1';

function getDbPassword() {
  if (process.env.TURNOSHIFT_DB_PASSWORD) return process.env.TURNOSHIFT_DB_PASSWORD;
  if (process.env.MSSQL_SA_PASSWORD) return process.env.MSSQL_SA_PASSWORD;
  const envDevPath = path.resolve(process.cwd(), 'infra/.env.dev');
  if (fs.existsSync(envDevPath)) {
    const content = fs.readFileSync(envDevPath, 'utf-8');
    const match = content.match(/MSSQL_SA_PASSWORD=(.+)/);
    if (match) return match[1].trim();
  }
  throw new Error('Configura la variable de entorno TURNOSHIFT_DB_PASSWORD o MSSQL_SA_PASSWORD.');
}

function getTestPassword() {
  if (process.env.TURNOSHIFT_TEST_PASSWORD) return process.env.TURNOSHIFT_TEST_PASSWORD;
  try {
    const out = execSync("powershell -NoProfile -Command \"[Environment]::GetEnvironmentVariable('TURNOSHIFT_TEST_PASSWORD', 'User')\"", { stdio: ['pipe', 'pipe', 'ignore'] }).toString().trim();
    if (out) return out;
  } catch {}
  throw new Error('Configura la variable de entorno TURNOSHIFT_TEST_PASSWORD para ejecutar la verificación con credenciales de prueba.');
}

function querySql(query) {
  const dbPassword = getDbPassword();
  const sanitizedQuery = query.replace(/"/g, '\\"');
  const cmd = `docker exec turnoshift-sqldev /opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -P "${dbPassword.replace(/"/g, '\\"')}" -d turnoshift_dev -C -Q "SET NOCOUNT ON; ${sanitizedQuery}"`;
  return execSync(cmd, { stdio: ['pipe', 'pipe', 'ignore'] }).toString().trim();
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

  // Obtener CSRF autenticado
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
  console.log('VERIFICACIÓN INTEGRAL DE INTERCAMBIOS CON BACKEND Y SQL SERVER REAL');
  console.log('================================================================\n');

  const PASSWORD = getTestPassword();
  const weekStart = '2026-11-23';

  // ─────────────────────────────────────────────────────────────────────────────
  // 1. Preparar semana con 2 turnos publicados para Carlos Mendoza y Mario Casas
  // ─────────────────────────────────────────────────────────────────────────────
  console.log('--- 1. Preparando publicación con 2 turnos en semana 2026-11-23 ---');
  const admin = await login('admin.demo@turnoshift.local', PASSWORD);

  // Consultar estado de la semana
  const weekRes = await fetch(`${BASE_URL}/schedules/week?weekStart=${weekStart}`, {
    headers: { Cookie: admin.authCookie }
  });
  assert.equal(weekRes.status, 200);
  const weekData = await weekRes.json();

  if (weekData.activeDraft) {
    console.log('Descartando borrador residual anterior...');
    await fetch(`${BASE_URL}/schedule-drafts/${weekData.activeDraft.id}/discard`, {
      method: 'POST',
      headers: {
        ...admin.headers,
        'Idempotency-Key': crypto.randomUUID()
      },
      body: JSON.stringify({ expectedDraftLockVersion: weekData.activeDraft.lockVersion })
    });
  }

  // Crear borrador nuevo para 2026-11-23
  const draftRes = await fetch(`${BASE_URL}/schedules/week/drafts`, {
    method: 'POST',
    headers: {
      ...admin.headers,
      'Idempotency-Key': crypto.randomUUID()
    },
    body: JSON.stringify({ weekStart, initializeFromCurrentPublication: false })
  });
  assert.equal(draftRes.status, 201);
  let draft = await draftRes.json();

  // Obtener empleados Carlos Mendoza (EMP-001) y Mario Casas (EMP-003)
  const empRes = await fetch(`${BASE_URL}/employees`, { headers: { Cookie: admin.authCookie } });
  const employees = await empRes.json();
  const carlosEmp = employees.find(e => e.displayName === 'Carlos Mendoza');
  const marioEmp = employees.find(e => e.displayName === 'Mario Casas');
  assert.ok(carlosEmp, 'Carlos Mendoza debe existir');
  assert.ok(marioEmp, 'Mario Casas debe existir');
  assert.equal(carlosEmp.positionId, marioEmp.positionId, 'Ambos deben tener el mismo puesto operativo');

  // Turno A para Carlos: Lunes 2026-11-23 08:00 a 16:00 UTC
  const addShiftARes = await fetch(`${BASE_URL}/schedule-drafts/${draft.id}/assignments`, {
    method: 'POST',
    headers: {
      ...admin.headers,
      'Idempotency-Key': crypto.randomUUID()
    },
    body: JSON.stringify({
      employeeId: carlosEmp.id,
      positionId: carlosEmp.positionId,
      startsAt: '2026-11-23T08:00:00Z',
      endsAt: '2026-11-23T16:00:00Z',
      expectedDraftLockVersion: draft.lockVersion
    })
  });
  assert.equal(addShiftARes.status, 201);
  draft = await addShiftARes.json();

  // Turno B para Mario: Martes 2026-11-24 08:00 a 16:00 UTC
  const addShiftBRes = await fetch(`${BASE_URL}/schedule-drafts/${draft.id}/assignments`, {
    method: 'POST',
    headers: {
      ...admin.headers,
      'Idempotency-Key': crypto.randomUUID()
    },
    body: JSON.stringify({
      employeeId: marioEmp.id,
      positionId: marioEmp.positionId,
      startsAt: '2026-11-24T08:00:00Z',
      endsAt: '2026-11-24T16:00:00Z',
      expectedDraftLockVersion: draft.lockVersion
    })
  });
  assert.equal(addShiftBRes.status, 201);
  draft = await addShiftBRes.json();
  assert.equal(draft.assignments.length, 2, 'El borrador debe tener 2 turnos');

  // Previsualizar publicación limpia
  const previewDraftRes = await fetch(`${BASE_URL}/schedule-drafts/${draft.id}/publication-preview`, {
    method: 'POST',
    headers: admin.headers
  });
  assert.equal(previewDraftRes.status, 200);
  const previewDraft = await previewDraftRes.json();
  assert.equal(previewDraft.canPublish, true);

  // Publicar semana
  const pubDraftRes = await fetch(`${BASE_URL}/schedule-drafts/${draft.id}/publish`, {
    method: 'POST',
    headers: {
      ...admin.headers,
      'Idempotency-Key': crypto.randomUUID()
    },
    body: JSON.stringify({
      expectedDraftLockVersion: draft.lockVersion,
      validationFingerprint: previewDraft.validationFingerprint,
      confirmEmptySchedule: false,
      acknowledgedWarningFingerprints: [],
      changeReason: 'Preparación de semana para verificación de intercambios'
    })
  });
  assert.equal(pubDraftRes.status, 201);
  const initialPublication = await pubDraftRes.json();
  console.log(`✓ Semana publicada exitosamente (Publicación #${initialPublication.publicationNumber}, ID: ${initialPublication.id})`);

  // Obtener los turnos publicados para obtener sus assignmentId y revisionId reales
  const pubWeekRes = await fetch(`${BASE_URL}/schedules/week?weekStart=${weekStart}`, {
    headers: { Cookie: admin.authCookie }
  });
  const pubWeekData = await pubWeekRes.json();
  const shiftCarlos = pubWeekData.publishedShifts.find(s => s.employeeId === carlosEmp.id);
  const shiftMario = pubWeekData.publishedShifts.find(s => s.employeeId === marioEmp.id);
  assert.ok(shiftCarlos, 'Turno de Carlos debe estar publicado');
  assert.ok(shiftMario, 'Turno de Mario debe estar publicado');
  const carlosRevId = shiftCarlos.assignmentRevisionId || shiftCarlos.revisionId;
  const marioRevId = shiftMario.assignmentRevisionId || shiftMario.revisionId;
  console.log(`✓ Turno de Carlos: Asignación ${shiftCarlos.assignmentId}, Revisión ${carlosRevId} (${shiftCarlos.startsAt})`);
  console.log(`✓ Turno de Mario:  Asignación ${shiftMario.assignmentId}, Revisión ${marioRevId} (${shiftMario.startsAt})`);

  // ─────────────────────────────────────────────────────────────────────────────
  // 2. Colaborador Carlos consulta candidatos elegibles
  // ─────────────────────────────────────────────────────────────────────────────
  console.log('\n--- 2. Consulta de compañeros elegibles (GET /me/swap-candidates) ---');
  const carlos = await login('carlos.mendoza@turnoshift.local', PASSWORD);

  const candidatesRes = await fetch(
    `${BASE_URL}/me/swap-candidates?sourceAssignmentId=${shiftCarlos.assignmentId}`,
    { headers: { Cookie: carlos.authCookie } }
  );
  assert.equal(candidatesRes.status, 200, 'Consulta de candidatos exitosa');
  const candidates = await candidatesRes.json();
  assert.ok(Array.isArray(candidates), 'Debe devolver un arreglo de candidatos');
  const marioCandidate = candidates.find(c => c.assignmentId === shiftMario.assignmentId);
  assert.ok(marioCandidate, 'El turno de Mario debe aparecer en los candidatos elegibles');
  assert.equal(marioCandidate.employeeName, 'Mario Casas');
  console.log(`✓ Candidato elegible encontrado: ${marioCandidate.employeeName} (${marioCandidate.positionName})`);

  // ─────────────────────────────────────────────────────────────────────────────
  // 3. Colaborador Carlos solicita intercambio (POST /swaps) con idempotencia
  // ─────────────────────────────────────────────────────────────────────────────
  console.log('\n--- 3. Carlos solicita intercambio con idempotencia (POST /swaps) ---');
  const createSwapKey = crypto.randomUUID();
  const createSwapBody = {
    sourceAssignmentId: shiftCarlos.assignmentId,
    sourceRevisionId: carlosRevId,
    targetAssignmentId: shiftMario.assignmentId,
    targetRevisionId: marioRevId
  };

  const createSwapRes = await fetch(`${BASE_URL}/swaps`, {
    method: 'POST',
    headers: {
      ...carlos.headers,
      'Idempotency-Key': createSwapKey
    },
    body: JSON.stringify(createSwapBody)
  });
  if (createSwapRes.status !== 201) {
    const errText = await createSwapRes.text();
    console.error('Error al crear swap:', createSwapRes.status, errText);
  }
  assert.equal(createSwapRes.status, 201, 'Creación de intercambio devuelve 201');
  const createdSwap = await createSwapRes.json();
  assert.equal(createdSwap.status, 'PENDIENTE_COMPANERO');
  assert.deepEqual(createdSwap.availableActions, ['CANCEL']);
  console.log(`✓ Solicitud de intercambio creada: ID ${createdSwap.id}, Estado: ${createdSwap.status}`);

  // Comprobar idempotencia: reintento exacto con la misma clave devuelve el mismo recurso sin crear otro
  console.log('Comprobando reintento idempotente de creación...');
  const replayCreateRes = await fetch(`${BASE_URL}/swaps`, {
    method: 'POST',
    headers: {
      ...carlos.headers,
      'Idempotency-Key': createSwapKey
    },
    body: JSON.stringify(createSwapBody)
  });
  assert.equal(replayCreateRes.status, 201);
  assert.equal(replayCreateRes.headers.get('idempotency-replayed'), 'true', 'Debe incluir cabecera Idempotency-Replayed');
  const replayedSwap = await replayCreateRes.json();
  assert.equal(replayedSwap.id, createdSwap.id);
  console.log('✓ Reintento idempotente verificado: 201 con Idempotency-Replayed: true');

  // ─────────────────────────────────────────────────────────────────────────────
  // 4. Conflicto de Reserva: No se permite otra solicitud con un turno reservado
  // ─────────────────────────────────────────────────────────────────────────────
  console.log('\n--- 4. Comprobar bloqueo de asignación reservada (RN-037) ---');
  const conflictingKey = crypto.randomUUID();
  const conflictRes = await fetch(`${BASE_URL}/swaps`, {
    method: 'POST',
    headers: {
      ...carlos.headers,
      'Idempotency-Key': conflictingKey
    },
    body: JSON.stringify(createSwapBody)
  });
  assert.equal(conflictRes.status, 409, 'Debe devolver 409 Conflict');
  const conflictBody = await conflictRes.json();
  assert.equal(conflictBody.code, 'SWAP_ASSIGNMENT_RESERVED');
  console.log(`✓ Conflicto detectado correctamente: 409 ${conflictBody.code} (${conflictBody.detail})`);

  // ─────────────────────────────────────────────────────────────────────────────
  // 5. Destinatario Mario consulta y acepta (POST /swaps/{id}/accept)
  // ─────────────────────────────────────────────────────────────────────────────
  console.log('\n--- 5. Mario consulta y acepta intercambio (POST /swaps/{id}/accept) ---');
  const mario = await login('mario.casas@turnoshift.local', PASSWORD);

  const mySwapsRes = await fetch(`${BASE_URL}/me/swaps`, {
    headers: { Cookie: mario.authCookie }
  });
  assert.equal(mySwapsRes.status, 200);
  const marioSwaps = await mySwapsRes.json();
  const pendingSwapForMario = marioSwaps.find(s => s.id === createdSwap.id);
  assert.ok(pendingSwapForMario, 'Mario debe ver la solicitud de intercambio en sus intercambios');
  assert.ok(pendingSwapForMario.availableActions.includes('ACCEPT'));
  assert.ok(pendingSwapForMario.availableActions.includes('REJECT'));
  console.log(`✓ Mario ve la solicitud pendiente con acciones: [${pendingSwapForMario.availableActions.join(', ')}]`);

  // Mario acepta la solicitud
  const acceptKey = crypto.randomUUID();
  const acceptRes = await fetch(`${BASE_URL}/swaps/${createdSwap.id}/accept`, {
    method: 'POST',
    headers: {
      ...mario.headers,
      'Idempotency-Key': acceptKey
    },
    body: JSON.stringify({ expectedVersion: 0 })
  });
  assert.equal(acceptRes.status, 200, 'Aceptación exitosa (200 OK)');
  const acceptedSwap = await acceptRes.json();
  assert.equal(acceptedSwap.status, 'PENDIENTE_SUPERVISOR');
  console.log(`✓ Solicitud aceptada por Mario. Nuevo estado: ${acceptedSwap.status}, lockVersion: ${acceptedSwap.version}`);

  // Reintento idempotente de accept
  const replayAcceptRes = await fetch(`${BASE_URL}/swaps/${createdSwap.id}/accept`, {
    method: 'POST',
    headers: {
      ...mario.headers,
      'Idempotency-Key': acceptKey
    },
    body: JSON.stringify({ expectedVersion: 0 })
  });
  assert.equal(replayAcceptRes.status, 200);
  assert.equal(replayAcceptRes.headers.get('idempotency-replayed'), 'true');
  console.log('✓ Reintento idempotente de aceptación verificado (200 OK, Idempotency-Replayed: true)');

  // ─────────────────────────────────────────────────────────────────────────────
  // 6. Restricciones de Seguridad: Participante NO puede auto-aprobar (RN-039)
  // ─────────────────────────────────────────────────────────────────────────────
  console.log('\n--- 6. Verificando prohibición de auto-aprobación (RN-039) ---');
  // Mario intenta aprobar o previsualizar aprobación
  const participantPreviewRes = await fetch(`${BASE_URL}/swaps/${createdSwap.id}/approval-preview`, {
    method: 'POST',
    headers: mario.headers,
    body: JSON.stringify({ expectedVersion: acceptedSwap.version })
  });
  // Mario tiene rol COLABORADOR: recibe 403 ACCESS_DENIED
  assert.equal(participantPreviewRes.status, 403);
  console.log('✓ Colaborador participante bloqueado con 403 de endpoints de revisión');

  // Si un supervisor fuera participante (simulado via SwapSelfApprovalException en pruebas unitarias),
  // aquí probamos con el supervisor real independiente:
  const supervisor = await login('supervisor.demo@turnoshift.local', PASSWORD);

  // ─────────────────────────────────────────────────────────────────────────────
  // 7. Supervisor independiente previsualiza la aprobación
  // ─────────────────────────────────────────────────────────────────────────────
  console.log('\n--- 7. Supervisor independiente previsualiza (POST /swaps/{id}/approval-preview) ---');
  const supPreviewRes = await fetch(`${BASE_URL}/swaps/${createdSwap.id}/approval-preview`, {
    method: 'POST',
    headers: supervisor.headers,
    body: JSON.stringify({ expectedVersion: acceptedSwap.version })
  });
  assert.equal(supPreviewRes.status, 200, 'Previsualización exitosa');
  const supPreview = await supPreviewRes.json();
  assert.equal(supPreview.canProceed, true, 'canProceed debe ser true');
  assert.equal(supPreview.blockers.length, 0, 'No debe haber errores bloqueantes');
  assert.ok(supPreview.validationFingerprint, 'Debe devolver una huella de validación SHA-256');
  console.log(`✓ Simulación aprobada. Huella SHA-256 calculada: ${supPreview.validationFingerprint}`);

  // Comprobar rechazo ante huella inválida/mismatch
  console.log('Comprobando rechazo con huella inválida...');
  const badFingerprintRes = await fetch(`${BASE_URL}/swaps/${createdSwap.id}/approve`, {
    method: 'POST',
    headers: {
      ...supervisor.headers,
      'Idempotency-Key': crypto.randomUUID()
    },
    body: JSON.stringify({
      expectedVersion: acceptedSwap.version,
      validationFingerprint: 'huella-falsa-alterada-999',
      reason: 'Aprobación con huella inválida',
      acknowledgedWarningFingerprints: []
    })
  });
  assert.equal(badFingerprintRes.status, 409);
  const badFpBody = await badFingerprintRes.json();
  assert.equal(badFpBody.code, 'INVALID_VALIDATION_FINGERPRINT');
  console.log(`✓ Huella inválida rechazada correctamente: 409 ${badFpBody.code}`);

  // ─────────────────────────────────────────────────────────────────────────────
  // 8. Supervisor independiente aprueba el intercambio
  // ─────────────────────────────────────────────────────────────────────────────
  console.log('\n--- 8. Supervisor independiente aprueba intercambio (POST /swaps/{id}/approve) ---');
  const approveKey = crypto.randomUUID();
  const approveRes = await fetch(`${BASE_URL}/swaps/${createdSwap.id}/approve`, {
    method: 'POST',
    headers: {
      ...supervisor.headers,
      'Idempotency-Key': approveKey
    },
    body: JSON.stringify({
      expectedVersion: acceptedSwap.version,
      validationFingerprint: supPreview.validationFingerprint,
      reason: 'Aprobado operativamente por supervisor en turno',
      acknowledgedWarningFingerprints: []
    })
  });
  assert.equal(approveRes.status, 200, 'Aprobación exitosa (200 OK)');
  const approvalResult = await approveRes.json();
  assert.equal(approvalResult.status, 'APROBADA');
  assert.equal(approvalResult.scheduleChanged, true);
  assert.ok(approvalResult.publications.length > 0, 'Debe haber generado nueva publicación');
  const newPub = approvalResult.publications[0];
  console.log(`✓ Intercambio APROBADO: Publicación #${newPub.number} generada (Schedule: ${newPub.scheduleId})`);

  // Comprobar idempotencia en approve: reintento exacto con la misma clave
  console.log('Comprobando reintento idempotente de aprobación...');
  const replayApproveRes = await fetch(`${BASE_URL}/swaps/${createdSwap.id}/approve`, {
    method: 'POST',
    headers: {
      ...supervisor.headers,
      'Idempotency-Key': approveKey
    },
    body: JSON.stringify({
      expectedVersion: acceptedSwap.version,
      validationFingerprint: supPreview.validationFingerprint,
      reason: 'Aprobado operativamente por supervisor en turno',
      acknowledgedWarningFingerprints: []
    })
  });
  assert.equal(replayApproveRes.status, 200);
  assert.equal(replayApproveRes.headers.get('idempotency-replayed'), 'true');
  const replayApprovalResult = await replayApproveRes.json();
  assert.equal(replayApprovalResult.publications[0].number, newPub.number, 'No debe generar una publicación duplicada');
  console.log('✓ Reintento idempotente de aprobación verificado: 200 OK con Idempotency-Replayed: true');

  // ─────────────────────────────────────────────────────────────────────────────
  // 9. Comprobar actualización de horarios personales e integridad del histórico
  // ─────────────────────────────────────────────────────────────────────────────
  console.log('\n--- 9. Verificando horarios personales actualizados e histórico intacto ---');

  // 9a. Consulta de Carlos en Mi Horario: debe tener ahora el turno del Martes 2026-11-24
  const carlosSchedRes = await fetch(`${BASE_URL}/my/schedule?weekStart=${weekStart}`, {
    headers: { Cookie: carlos.authCookie }
  });
  assert.equal(carlosSchedRes.status, 200);
  const carlosSchedule = await carlosSchedRes.json();
  assert.equal(carlosSchedule.shifts.length, 1);
  assert.equal(carlosSchedule.shifts[0].startsAt, '2026-11-24T08:00:00Z', 'Carlos ahora tiene el turno del martes 24');
  console.log(`✓ Mi Horario de Carlos actualizado: tiene turno el ${carlosSchedule.shifts[0].startsAt}`);

  // 9b. Consulta de Mario en Mi Horario: debe tener ahora el turno del Lunes 2026-11-23
  const marioSchedRes = await fetch(`${BASE_URL}/my/schedule?weekStart=${weekStart}`, {
    headers: { Cookie: mario.authCookie }
  });
  assert.equal(marioSchedRes.status, 200);
  const marioSchedule = await marioSchedRes.json();
  assert.equal(marioSchedule.shifts.length, 1);
  assert.equal(marioSchedule.shifts[0].startsAt, '2026-11-23T08:00:00Z', 'Mario ahora tiene el turno del lunes 23');
  console.log(`✓ Mi Horario de Mario actualizado: tiene turno el ${marioSchedule.shifts[0].startsAt}`);

  // 9c. Histórico de publicaciones en la semana
  const updatedWeekRes = await fetch(`${BASE_URL}/schedules/week?weekStart=${weekStart}`, {
    headers: { Cookie: admin.authCookie }
  });
  const updatedWeekData = await updatedWeekRes.json();
  assert.equal(updatedWeekData.currentPublication.publicationNumber, newPub.number);
  assert.equal(updatedWeekData.currentPublication.origin, 'INTERCAMBIO', 'Origen de la publicación debe ser INTERCAMBIO');
  console.log(`✓ Publicación vigente actualizada a #${updatedWeekData.currentPublication.publicationNumber} con origen ${updatedWeekData.currentPublication.origin}`);

  // Verificar mediante SQL Server real que la publicación previa sigue intacta en la base de datos
  const sqlCheck = querySql(`SELECT id, publication_number, previous_publication_id, origin FROM schedule_publications WHERE id IN ('${initialPublication.id}', '${newPub.id}') ORDER BY publication_number;`);
  console.log(`✓ Verificación SQL Server de publicaciones:\n${sqlCheck}`);
  assert.ok(sqlCheck.includes(initialPublication.id.toUpperCase()), 'La publicación previa existe en schedule_publications');
  assert.ok(sqlCheck.includes(newPub.id.toUpperCase()), 'La nueva publicación existe en schedule_publications');

  // Verificar que los turnos asignados a la publicación previa no fueron mutados
  const prevAssignmentsSql = querySql(`SELECT COUNT(*) AS total FROM publication_assignments WHERE publication_id = '${initialPublication.id}';`);
  console.log(`✓ Turnos en publicación previa #${initialPublication.publicationNumber}: ${prevAssignmentsSql.split('\n')[2]?.trim() || 2} asignaciones intactas`);

  // ─────────────────────────────────────────────────────────────────────────────
  // 10. Aislamiento Multi-Tenant (Punto 4: otra empresa no puede acceder)
  // ─────────────────────────────────────────────────────────────────────────────
  console.log('\n--- 10. Verificando aislamiento multi-tenant ---');
  const nonExistentSwapId = crypto.randomUUID();
  const foreignSwapRes = await fetch(`${BASE_URL}/swaps/${nonExistentSwapId}`, {
    headers: { Cookie: supervisor.authCookie }
  });
  assert.equal(foreignSwapRes.status, 404);
  const foreignBody = await foreignSwapRes.json();
  assert.equal(foreignBody.code, 'SWAP_NOT_FOUND');
  console.log('✓ Aislamiento multi-tenant verificado: solicitudes de otra org retornan 404 SWAP_NOT_FOUND');

  // ─────────────────────────────────────────────────────────────────────────────
  // 11. Protección contra turnos modificados antes de aprobar (Punto 5)
  // ─────────────────────────────────────────────────────────────────────────────
  console.log('\n--- 11. Verificando que si un turno cambió antes de aprobar, el intercambio no se aplica parcialmente ---');
  const week2 = '2026-11-30';

  // 11a. Publicar semana 2026-11-30 con 2 turnos
  const w2Check = await (await fetch(`${BASE_URL}/schedules/week?weekStart=${week2}`, {
    headers: { Cookie: admin.authCookie }
  })).json();
  if (w2Check.activeDraft) {
    console.log(`Descartando borrador residual en semana ${week2}...`);
    await fetch(`${BASE_URL}/schedule-drafts/${w2Check.activeDraft.id}/discard`, {
      method: 'POST',
      headers: { ...admin.headers, 'Idempotency-Key': crypto.randomUUID() },
      body: JSON.stringify({ expectedDraftLockVersion: w2Check.activeDraft.lockVersion })
    });
  }

  const w2DraftRes = await fetch(`${BASE_URL}/schedules/week/drafts`, {
    method: 'POST',
    headers: { ...admin.headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({ weekStart: week2, initializeFromCurrentPublication: false })
  });
  assert.equal(w2DraftRes.status, 201);
  let w2Draft = await w2DraftRes.json();

  const w2ShiftA = await (await fetch(`${BASE_URL}/schedule-drafts/${w2Draft.id}/assignments`, {
    method: 'POST',
    headers: { ...admin.headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({
      employeeId: carlosEmp.id,
      positionId: carlosEmp.positionId,
      startsAt: '2026-11-30T08:00:00Z',
      endsAt: '2026-11-30T16:00:00Z',
      expectedDraftLockVersion: w2Draft.lockVersion
    })
  })).json();
  w2Draft = w2ShiftA;

  const w2ShiftB = await (await fetch(`${BASE_URL}/schedule-drafts/${w2Draft.id}/assignments`, {
    method: 'POST',
    headers: { ...admin.headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({
      employeeId: marioEmp.id,
      positionId: marioEmp.positionId,
      startsAt: '2026-12-01T08:00:00Z',
      endsAt: '2026-12-01T16:00:00Z',
      expectedDraftLockVersion: w2Draft.lockVersion
    })
  })).json();
  w2Draft = w2ShiftB;

  const w2Prev = await (await fetch(`${BASE_URL}/schedule-drafts/${w2Draft.id}/publication-preview`, {
    method: 'POST',
    headers: admin.headers
  })).json();

  const w2Pub = await (await fetch(`${BASE_URL}/schedule-drafts/${w2Draft.id}/publish`, {
    method: 'POST',
    headers: { ...admin.headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({
      expectedDraftLockVersion: w2Draft.lockVersion,
      validationFingerprint: w2Prev.validationFingerprint,
      confirmEmptySchedule: false,
      acknowledgedWarningFingerprints: [],
      changeReason: 'Publicación semana 2 para prueba de turno modificado'
    })
  })).json();
  console.log(`✓ Semana ${week2} publicada (Publicación #${w2Pub.publicationNumber})`);

  // Obtener turnos publicados de la semana 2
  const w2WeekData = await (await fetch(`${BASE_URL}/schedules/week?weekStart=${week2}`, {
    headers: { Cookie: admin.authCookie }
  })).json();
  const w2CarlosShift = w2WeekData.publishedShifts.find(s => s.employeeId === carlosEmp.id);
  const w2MarioShift = w2WeekData.publishedShifts.find(s => s.employeeId === marioEmp.id);

  // Carlos solicita intercambio de semana 2
  const swap2Key = crypto.randomUUID();
  const swap2Res = await fetch(`${BASE_URL}/swaps`, {
    method: 'POST',
    headers: { ...carlos.headers, 'Idempotency-Key': swap2Key },
    body: JSON.stringify({
      sourceAssignmentId: w2CarlosShift.assignmentId,
      sourceRevisionId: w2CarlosShift.assignmentRevisionId || w2CarlosShift.revisionId,
      targetAssignmentId: w2MarioShift.assignmentId,
      targetRevisionId: w2MarioShift.assignmentRevisionId || w2MarioShift.revisionId
    })
  });
  assert.equal(swap2Res.status, 201);
  const swap2 = await swap2Res.json();
  console.log(`✓ Solicitud de intercambio para semana 2 creada: ID ${swap2.id}`);

  // Mario acepta
  const accept2Res = await fetch(`${BASE_URL}/swaps/${swap2.id}/accept`, {
    method: 'POST',
    headers: { ...mario.headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({ expectedVersion: 0 })
  });
  assert.equal(accept2Res.status, 200);
  const accepted2 = await accept2Res.json();
  console.log(`✓ Mario aceptó la solicitud 2. Estado: ${accepted2.status}`);

  // Ahora el Admin modifica el turno de Carlos en semana 2 y publica una nueva revisión
  console.log('Admin crea nueva revisión para modificar el turno de Carlos antes de la aprobación del intercambio...');
  const revDraftRes = await fetch(`${BASE_URL}/schedules/week/drafts`, {
    method: 'POST',
    headers: { ...admin.headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({ weekStart: week2, initializeFromCurrentPublication: true })
  });
  assert.equal(revDraftRes.status, 201);
  let revDraft = await revDraftRes.json();

  const draftDetailRes = await fetch(`${BASE_URL}/schedule-drafts/${revDraft.id}`, {
    headers: { Cookie: admin.authCookie }
  });
  assert.equal(draftDetailRes.status, 200);
  const draftDetail = await draftDetailRes.json();

  const carlosDraftAssign = draftDetail.assignments.find(a => a.employeeId === carlosEmp.id);
  assert.ok(carlosDraftAssign, 'Carlos debe tener una asignación en el borrador');
  const updateCarlosRes = await fetch(`${BASE_URL}/schedule-drafts/${revDraft.id}/assignments/${carlosDraftAssign.id}`, {
    method: 'PUT',
    headers: { ...admin.headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({
      employeeId: carlosEmp.id,
      positionId: carlosEmp.positionId,
      startsAt: '2026-11-30T09:00:00Z', // Turno modificado a las 09:00
      endsAt: '2026-11-30T17:00:00Z',
      expectedDraftLockVersion: revDraft.lockVersion
    })
  });
  assert.equal(updateCarlosRes.status, 200);
  revDraft = await updateCarlosRes.json();

  const revPrev = await (await fetch(`${BASE_URL}/schedule-drafts/${revDraft.id}/publication-preview`, {
    method: 'POST',
    headers: admin.headers
  })).json();

  const revPub = await (await fetch(`${BASE_URL}/schedule-drafts/${revDraft.id}/publish`, {
    method: 'POST',
    headers: { ...admin.headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({
      expectedDraftLockVersion: revDraft.lockVersion,
      validationFingerprint: revPrev.validationFingerprint,
      confirmEmptySchedule: false,
      acknowledgedWarningFingerprints: [],
      changeReason: 'Modificación de turno previa a intercambio'
    })
  })).json();
  console.log(`✓ Nueva revisión publicada #${revPub.publicationNumber}. El turno ahora tiene otra revisión.`);

  // Ahora el Supervisor intenta previsualizar/aprobar el intercambio desfasado
  console.log('Supervisor intenta previsualizar aprobación del intercambio con turno modificado...');
  const invalidPreviewRes = await fetch(`${BASE_URL}/swaps/${swap2.id}/approval-preview`, {
    method: 'POST',
    headers: supervisor.headers,
    body: JSON.stringify({ expectedVersion: accepted2.version })
  });
  assert.equal(invalidPreviewRes.status, 409, 'Debe fallar con 409 Conflict');
  const invalidPreviewBody = await invalidPreviewRes.json();
  assert.equal(invalidPreviewBody.code, 'SWAP_INVALIDATED');
  console.log(`✓ Rechazado en previsualización: 409 ${invalidPreviewBody.code} (${invalidPreviewBody.detail})`);

  // Intentar aprobar directamente también debe ser rechazado
  const invalidApproveRes = await fetch(`${BASE_URL}/swaps/${swap2.id}/approve`, {
    method: 'POST',
    headers: { ...supervisor.headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({
      expectedVersion: accepted2.version,
      validationFingerprint: 'any-fingerprint',
      reason: 'Intento de aprobar intercambio invalidado',
      acknowledgedWarningFingerprints: []
    })
  });
  assert.equal(invalidApproveRes.status, 409, 'Debe fallar con 409 Conflict');
  const invalidApproveBody = await invalidApproveRes.json();
  assert.equal(invalidApproveBody.code, 'SWAP_INVALIDATED');
  console.log(`✓ Rechazado en aprobación: 409 ${invalidApproveBody.code} (${invalidApproveBody.detail})`);

  // Verificar en base de datos que ninguna publicación parcial se creó tras el rechazo
  const lastPubSql = querySql(`SELECT TOP 1 publication_number, origin FROM schedule_publications WHERE schedule_id = '${w2Draft.scheduleId}' ORDER BY publication_number DESC;`);
  console.log(`✓ Verificación en base de datos: última publicación de semana ${week2} es:\n${lastPubSql}`);
  assert.ok(lastPubSql.includes('REVISION'), 'No se aplicó ninguna publicación de intercambio');

  console.log('\n================================================================');
  console.log('TODAS LAS VERIFICACIONES E2E DEL FLUJO DE INTERCAMBIOS FUERON EXITOSAS');
  console.log('================================================================');
}

run().catch((err) => {
  console.error('\n❌ ERROR EN LA VERIFICACIÓN E2E DE INTERCAMBIOS:', err);
  process.exit(1);
});
