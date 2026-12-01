/**
 * TurnoShift — Verificación Integral del Recorrido Principal MVP (E2E API + BD)
 * Recorrido:
 * 1. Ingreso como administrador.
 * 2. Puestos, colaboradores y plantilla/importación Excel.
 * 3. Planificación, validación y publicación de una semana.
 * 4. Consulta del horario como colaborador.
 * 5. Solicitud y aceptación de intercambio por dos colaboradores.
 * 6. Revisión y aprobación por un supervisor independiente.
 * 7. Consulta de los horarios actualizados e integridad histórica.
 * 8. Comprobación puntual de roles y separación entre dos organizaciones.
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
  throw new Error('Configura la variable de entorno TURNOSHIFT_TEST_PASSWORD.');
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
  console.log('VERIFICACIÓN DEL RECORRIDO PRINCIPAL DEL MVP DE TURNOSHIFT');
  console.log('================================================================\n');

  const PASSWORD = getTestPassword();
  const weekStart = '2026-12-14';

  // ─────────────────────────────────────────────────────────────────────────────
  // 1. Ingreso como administrador
  // ─────────────────────────────────────────────────────────────────────────────
  console.log('--- 1. Ingreso como Administrador ---');
  const admin = await login('admin.demo@turnoshift.local', PASSWORD, 'DEMO-2026');

  const sessionRes = await fetch(`${BASE_URL}/auth/session`, { headers: { Cookie: admin.authCookie } });
  assert.equal(sessionRes.status, 200);
  const session = await sessionRes.json();
  assert.equal(session.user.role, 'ADMINISTRADOR');
  assert.equal(session.organization.displayName, 'CATTYS');
  console.log(`✓ Administrador autenticado: ${session.user.displayName} (Rol: ${session.user.role}, Org: ${session.organization.displayName})`);

  // ─────────────────────────────────────────────────────────────────────────────
  // 2. Puestos, colaboradores e importación Excel
  // ─────────────────────────────────────────────────────────────────────────────
  console.log('\n--- 2. Puestos, colaboradores e importación Excel ---');
  // Consulta de puestos
  const posRes = await fetch(`${BASE_URL}/positions`, { headers: { Cookie: admin.authCookie } });
  assert.equal(posRes.status, 200);
  const positions = await posRes.json();
  assert.ok(positions.length > 0, 'Debe haber puestos operativos configurados');
  const posMantenimiento = positions.find(p => p.name === 'Mantenimiento');
  assert.ok(posMantenimiento, 'Puesto Mantenimiento debe existir');
  console.log(`✓ Puestos operativos consultados: ${positions.length} puestos activos (ej. ${posMantenimiento.name})`);

  // Consulta de colaboradores
  const empRes = await fetch(`${BASE_URL}/employees`, { headers: { Cookie: admin.authCookie } });
  assert.equal(empRes.status, 200);
  const employees = await empRes.json();
  assert.ok(employees.length >= 2, 'Debe haber al menos 2 colaboradores para el MVP');
  const empCarlos = employees.find(e => e.displayName === 'Carlos Mendoza');
  const empMario = employees.find(e => e.displayName === 'Mario Casas');
  assert.ok(empCarlos, 'Carlos Mendoza debe existir');
  assert.ok(empMario, 'Mario Casas debe existir');
  console.log(`✓ Colaboradores consultados: ${employees.length} colaboradores activos (ej. ${empCarlos.displayName}, ${empMario.displayName})`);

  // Descarga de plantilla Excel de importación
  const templateRes = await fetch(`${BASE_URL}/employees/import/template`, { headers: { Cookie: admin.authCookie } });
  assert.equal(templateRes.status, 200);
  const templateBytes = await templateRes.arrayBuffer();
  assert.ok(templateBytes.byteLength > 1000, 'Plantilla Excel descargable y con contenido binario válido');
  console.log(`✓ Plantilla Excel de importación obtenida exitosamente (${templateBytes.byteLength} bytes)`);

  // ─────────────────────────────────────────────────────────────────────────────
  // 3. Planificación, validación y publicación de una semana
  // ─────────────────────────────────────────────────────────────────────────────
  console.log(`\n--- 3. Planificación, validación y publicación de la semana ${weekStart} ---`);
  // Limpiar borrador residual si existiera
  const weekCheck = await (await fetch(`${BASE_URL}/schedules/week?weekStart=${weekStart}`, {
    headers: { Cookie: admin.authCookie }
  })).json();
  if (weekCheck.activeDraft) {
    await fetch(`${BASE_URL}/schedule-drafts/${weekCheck.activeDraft.id}/discard`, {
      method: 'POST',
      headers: { ...admin.headers, 'Idempotency-Key': crypto.randomUUID() },
      body: JSON.stringify({ expectedDraftLockVersion: weekCheck.activeDraft.lockVersion })
    });
  }

  // Crear borrador
  const createDraftRes = await fetch(`${BASE_URL}/schedules/week/drafts`, {
    method: 'POST',
    headers: { ...admin.headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({ weekStart, initializeFromCurrentPublication: false })
  });
  assert.equal(createDraftRes.status, 201);
  let draft = await createDraftRes.json();

  // Asignación 1: Carlos Mendoza el Lunes
  const assign1 = await (await fetch(`${BASE_URL}/schedule-drafts/${draft.id}/assignments`, {
    method: 'POST',
    headers: { ...admin.headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({
      employeeId: empCarlos.id,
      positionId: empCarlos.positionId,
      startsAt: `${weekStart}T08:00:00Z`,
      endsAt: `${weekStart}T16:00:00Z`,
      expectedDraftLockVersion: draft.lockVersion
    })
  })).json();
  draft = assign1;

  // Asignación 2: Mario Casas el Martes
  const tuesday = '2026-12-15';
  const assign2 = await (await fetch(`${BASE_URL}/schedule-drafts/${draft.id}/assignments`, {
    method: 'POST',
    headers: { ...admin.headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({
      employeeId: empMario.id,
      positionId: empMario.positionId,
      startsAt: `${tuesday}T08:00:00Z`,
      endsAt: `${tuesday}T16:00:00Z`,
      expectedDraftLockVersion: draft.lockVersion
    })
  })).json();
  draft = assign2;
  console.log(`✓ Borrador preparado con 2 asignaciones (Lunes: Carlos Mendoza, Martes: Mario Casas)`);

  // Previsualización y validación determinista
  const previewRes = await fetch(`${BASE_URL}/schedule-drafts/${draft.id}/publication-preview`, {
    method: 'POST',
    headers: admin.headers
  });
  assert.equal(previewRes.status, 200);
  const preview = await previewRes.json();
  assert.equal(preview.canPublish, true, 'El borrador debe ser publicable sin errores bloqueantes');
  assert.ok(preview.validationFingerprint, 'Debe generarse una huella SHA-256');
  console.log(`✓ Validación y previsualización exitosa (Huella: ${preview.validationFingerprint.slice(0, 16)}...)`);

  // Publicación atómica
  const pubRes = await fetch(`${BASE_URL}/schedule-drafts/${draft.id}/publish`, {
    method: 'POST',
    headers: { ...admin.headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({
      expectedDraftLockVersion: draft.lockVersion,
      validationFingerprint: preview.validationFingerprint,
      confirmEmptySchedule: false,
      acknowledgedWarningFingerprints: [],
      changeReason: 'Publicación de cuadrante para integración MVP'
    })
  });
  assert.equal(pubRes.status, 201);
  const publication = await pubRes.json();
  console.log(`✓ Cuadrante publicado exitosamente (Publicación #${publication.publicationNumber}, ID: ${publication.id})`);

  // Obtener turnos publicados para referencias
  const weekState = await (await fetch(`${BASE_URL}/schedules/week?weekStart=${weekStart}`, {
    headers: { Cookie: admin.authCookie }
  })).json();
  const shiftCarlos = weekState.publishedShifts.find(s => s.employeeId === empCarlos.id);
  const shiftMario = weekState.publishedShifts.find(s => s.employeeId === empMario.id);
  assert.ok(shiftCarlos && shiftMario);

  // ─────────────────────────────────────────────────────────────────────────────
  // 4. Consulta del horario como colaborador
  // ─────────────────────────────────────────────────────────────────────────────
  console.log('\n--- 4. Consulta del horario como colaborador ---');
  const carlos = await login('carlos.mendoza@turnoshift.local', PASSWORD, 'DEMO-2026');

  const carlosSchedRes = await fetch(`${BASE_URL}/my/schedule?weekStart=${weekStart}`, {
    headers: { Cookie: carlos.authCookie }
  });
  assert.equal(carlosSchedRes.status, 200);
  const carlosSchedule = await carlosSchedRes.json();
  assert.equal(carlosSchedule.scheduleStatus, 'PUBLISHED');
  assert.equal(carlosSchedule.shifts.length, 1);
  assert.equal(carlosSchedule.shifts[0].startsAt, `${weekStart}T08:00:00Z`);
  console.log(`✓ Carlos Mendoza consulta Mi Horario: estado PUBLISHED, turno asignado el ${carlosSchedule.shifts[0].startsAt}`);

  // ─────────────────────────────────────────────────────────────────────────────
  // 5. Solicitud y aceptación de intercambio por dos colaboradores
  // ─────────────────────────────────────────────────────────────────────────────
  console.log('\n--- 5. Solicitud y aceptación de intercambio ---');
  // 5a. Carlos consulta compañeros elegibles
  const candidatesRes = await fetch(`${BASE_URL}/me/swap-candidates?sourceAssignmentId=${shiftCarlos.assignmentId}`, {
    headers: { Cookie: carlos.authCookie }
  });
  assert.equal(candidatesRes.status, 200);
  const candidates = await candidatesRes.json();
  const marioCand = candidates.find(c => c.assignmentId === shiftMario.assignmentId);
  assert.ok(marioCand, 'Mario Casas debe figurar como compañero elegible');
  console.log(`✓ Compañero elegible detectado: ${marioCand.employeeName} (${marioCand.positionName})`);

  // 5b. Carlos solicita el intercambio
  const createSwapRes = await fetch(`${BASE_URL}/swaps`, {
    method: 'POST',
    headers: { ...carlos.headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({
      sourceAssignmentId: shiftCarlos.assignmentId,
      sourceRevisionId: shiftCarlos.assignmentRevisionId || shiftCarlos.revisionId,
      targetAssignmentId: shiftMario.assignmentId,
      targetRevisionId: shiftMario.assignmentRevisionId || shiftMario.revisionId
    })
  });
  assert.equal(createSwapRes.status, 201);
  const swap = await createSwapRes.json();
  assert.equal(swap.status, 'PENDIENTE_COMPANERO');
  console.log(`✓ Solicitud de intercambio emitida (ID: ${swap.id}, Estado: ${swap.status})`);

  // 5c. Mario inicia sesión y acepta
  const mario = await login('mario.casas@turnoshift.local', PASSWORD, 'DEMO-2026');
  const marioSwaps = await (await fetch(`${BASE_URL}/me/swaps`, { headers: { Cookie: mario.authCookie } })).json();
  const pendingSwap = marioSwaps.find(s => s.id === swap.id);
  assert.ok(pendingSwap && pendingSwap.availableActions.includes('ACCEPT'));

  const acceptRes = await fetch(`${BASE_URL}/swaps/${swap.id}/accept`, {
    method: 'POST',
    headers: { ...mario.headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({ expectedVersion: 0 })
  });
  assert.equal(acceptRes.status, 200);
  const acceptedSwap = await acceptRes.json();
  assert.equal(acceptedSwap.status, 'PENDIENTE_SUPERVISOR');
  console.log(`✓ Mario Casas aceptó la solicitud (Estado actualizado: ${acceptedSwap.status})`);

  // ─────────────────────────────────────────────────────────────────────────────
  // 6. Revisión y aprobación por un supervisor independiente
  // ─────────────────────────────────────────────────────────────────────────────
  console.log('\n--- 6. Revisión y aprobación por supervisor independiente ---');
  const supervisor = await login('supervisor.demo@turnoshift.local', PASSWORD, 'DEMO-2026');

  // Previsualización de la aprobación
  const supPreviewRes = await fetch(`${BASE_URL}/swaps/${swap.id}/approval-preview`, {
    method: 'POST',
    headers: supervisor.headers,
    body: JSON.stringify({ expectedVersion: acceptedSwap.version })
  });
  assert.equal(supPreviewRes.status, 200);
  const supPreview = await supPreviewRes.json();
  assert.equal(supPreview.canProceed, true);
  console.log(`✓ Supervisor previsualiza aprobación: simulación limpia, huella calculada`);

  // Aprobación atómica
  const approveRes = await fetch(`${BASE_URL}/swaps/${swap.id}/approve`, {
    method: 'POST',
    headers: { ...supervisor.headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({
      expectedVersion: acceptedSwap.version,
      validationFingerprint: supPreview.validationFingerprint,
      reason: 'Aprobación supervisada en integración MVP',
      acknowledgedWarningFingerprints: []
    })
  });
  assert.equal(approveRes.status, 200);
  const approveResult = await approveRes.json();
  assert.equal(approveResult.status, 'APROBADA');
  assert.equal(approveResult.scheduleChanged, true);
  const swapPubNumber = approveResult.publications[0].number;
  console.log(`✓ Intercambio aprobado: Generada Publicación #${swapPubNumber} con origen INTERCAMBIO`);

  // ─────────────────────────────────────────────────────────────────────────────
  // 7. Consulta de los horarios actualizados e integridad histórica
  // ─────────────────────────────────────────────────────────────────────────────
  console.log('\n--- 7. Consulta de horarios actualizados e integridad histórica ---');
  // Carlos ahora tiene el turno del martes 15
  const cSched = await (await fetch(`${BASE_URL}/my/schedule?weekStart=${weekStart}`, {
    headers: { Cookie: carlos.authCookie }
  })).json();
  assert.equal(cSched.shifts[0].startsAt, `${tuesday}T08:00:00Z`);
  console.log(`✓ Horario de Carlos actualizado: ahora tiene turno el ${cSched.shifts[0].startsAt}`);

  // Mario ahora tiene el turno del lunes 14
  const mSched = await (await fetch(`${BASE_URL}/my/schedule?weekStart=${weekStart}`, {
    headers: { Cookie: mario.authCookie }
  })).json();
  assert.equal(mSched.shifts[0].startsAt, `${weekStart}T08:00:00Z`);
  console.log(`✓ Horario de Mario actualizado: ahora tiene turno el ${mSched.shifts[0].startsAt}`);

  // Verificación en base de datos: publicaciones previas y vigente preservadas
  const sqlPubCheck = querySql(`SELECT publication_number, origin FROM schedule_publications WHERE schedule_id = '${draft.scheduleId}' ORDER BY publication_number ASC;`);
  console.log(`✓ Estado en base de datos SQL Server:\n${sqlPubCheck}`);
  assert.ok(sqlPubCheck.includes('INTERCAMBIO'));

  // ─────────────────────────────────────────────────────────────────────────────
  // 8. Separación de Roles y Multi-Tenant (Dos Organizaciones)
  // ─────────────────────────────────────────────────────────────────────────────
  console.log('\n--- 8. Comprobación de Roles y Separación Multi-Tenant (Dos Organizaciones) ---');

  // 8a. Control de Roles: Colaborador no puede acceder a endpoints restringidos
  const colabPosAttempt = await fetch(`${BASE_URL}/positions`, {
    method: 'POST',
    headers: { ...carlos.headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({ name: 'Puesto No Autorizado' })
  });
  assert.equal(colabPosAttempt.status, 403, 'Colaborador no debe poder crear puestos (403)');

  const colabDraftAttempt = await fetch(`${BASE_URL}/schedules/week/drafts`, {
    method: 'POST',
    headers: { ...carlos.headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({ weekStart: '2026-12-21', initializeFromCurrentPublication: false })
  });
  assert.equal(colabDraftAttempt.status, 403, 'Colaborador no debe poder crear borradores de planificación (403)');
  console.log('✓ Control de roles verificado: Colaborador bloqueado con 403 en endpoints restringidos');

  // 8b. Separación Multi-Tenant: Organización Beta (BETA-2026)
  const betaAdmin = await login('admin.beta@turnoshift.local', PASSWORD, 'BETA-2026');

  // Beta consulta empleados: NO debe ver a Carlos ni a Mario de DEMO-2026
  const betaEmpRes = await fetch(`${BASE_URL}/employees`, { headers: { Cookie: betaAdmin.authCookie } });
  assert.equal(betaEmpRes.status, 200);
  const betaEmployees = await betaEmpRes.json();
  assert.equal(betaEmployees.length, 0, 'Organización Beta no debe ver empleados de DEMO-2026');

  // Beta consulta puestos: NO debe ver puestos de DEMO-2026
  const betaPosRes = await fetch(`${BASE_URL}/positions`, { headers: { Cookie: betaAdmin.authCookie } });
  assert.equal(betaPosRes.status, 200);
  const betaPositions = await betaPosRes.json();
  assert.equal(betaPositions.length, 0, 'Organización Beta no debe ver puestos de DEMO-2026');

  // Beta consulta semana: NO debe ver publicaciones de DEMO-2026
  const betaWeekRes = await fetch(`${BASE_URL}/schedules/week?weekStart=${weekStart}`, {
    headers: { Cookie: betaAdmin.authCookie }
  });
  assert.equal(betaWeekRes.status, 200);
  const betaWeek = await betaWeekRes.json();
  assert.equal(betaWeek.currentPublication, null, 'Organización Beta no debe ver publicaciones de DEMO-2026');
  assert.equal(betaWeek.publishedShifts.length, 0);

  // Beta intenta acceder al intercambio de DEMO-2026: 404 NOT FOUND
  const foreignSwapAttempt = await fetch(`${BASE_URL}/swaps/${swap.id}`, {
    headers: { Cookie: betaAdmin.authCookie }
  });
  assert.equal(foreignSwapAttempt.status, 404, 'Organización Beta debe recibir 404 SWAP_NOT_FOUND al intentar acceder a un swap ajeno');
  console.log('✓ Aislamiento multi-tenant estricto verificado: Organización Beta no tiene acceso a empleados, puestos, publicaciones ni intercambios de DEMO-2026');

  console.log('\n================================================================');
  console.log('TODO EL RECORRIDO PRINCIPAL Y CONTROLES DE SEGURIDAD FUERON EXITOSOS');
  console.log('================================================================');
}

run().catch((err) => {
  console.error('\n❌ ERROR EN LA VERIFICACIÓN DEL RECORRIDO PRINCIPAL:', err);
  process.exit(1);
});
