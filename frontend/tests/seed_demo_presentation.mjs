/**
 * TurnoShift — Carga idempotente de datos demo para presentación (2026-12-01)
 * Organización objetivo: DEMO-2026 (CATTYS, America/Lima)
 *
 * Semanas objetivo:
 *  - Anterior (asistencia cerrada e historial): 2026-11-23 .. 2026-11-29
 *  - Actual (publicada):                        2026-11-30 .. 2026-12-06
 *  - Siguiente (borrador):                      2026-12-07 .. 2026-12-13
 *
 * Uso: node frontend/tests/seed_demo_presentation.mjs
 */

import { execSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { pathToFileURL } from 'node:url';

export function parseUtcTimestamp(sqlUtc) {
  const normalized = String(sqlUtc).trim().replace(' ', 'T');
  const iso = normalized.endsWith('Z') ? normalized : `${normalized}Z`;
  const ms = Date.parse(iso);
  if (Number.isNaN(ms)) {
    throw new Error(`Timestamp UTC inválido: ${sqlUtc}`);
  }
  return new Date(ms);
}

export function formatSqlUtc(date) {
  return date.toISOString().replace('T', ' ').slice(0, 19);
}

export function computeBreakWindowUtc(clockInUtc, offsetHours = 4, durationMinutes = 45) {
  const startMs = parseUtcTimestamp(clockInUtc).getTime() + offsetHours * 3600 * 1000;
  const endMs = startMs + durationMinutes * 60 * 1000;
  return {
    breakInUtc: formatSqlUtc(new Date(startMs)),
    breakOutUtc: formatSqlUtc(new Date(endMs))
  };
}

const BASE_URL = 'http://localhost:8081/api/v1';
const ORG_ID = '76FAF68F-4A50-4D05-B481-E00EA2588D39';
const ORG_CODE = 'DEMO-2026';

const SITE_PRINCIPAL_ID = '5584943B-C099-48B9-9C88-A26D73ADA7CF';
const POS_CAFETERO_ID = 'C20DF03F-6394-4B13-A5B3-11958A22B968';
const POS_MANTENIMIENTO_ID = 'C3036360-F32A-4697-8B14-2CF5633AE91D';
const POS_ASISTENTE_ID = 'AE515A19-89B2-411E-BA28-6147835210BD';

const EMP_CARLOS_ID = '0B44368D-2ACC-436D-B5DC-56758640FE10';
const EMP_MARIO_ID = 'A2477839-5DD8-4B65-8609-6FCE53A87E72';
const EMP_JOSE_ID = 'D18ED7DC-8D8D-4FFE-B3AA-036ADDBD1B42';
const EMP_ELENA_ID = '3EE35377-5819-41E1-8CCC-1B874FB85429';
const EMP_ROSA_ID = '3E0D162B-1FDE-4E9F-AA91-0EC553086F7A';
const EMP_RICARDO_ID = '36DDE24A-941C-42A0-8CB3-A5E73A851158';
const EMP_FERNANDO_ID = 'E13863AF-6F41-4B08-AB26-C881ADC23AF5';
const EMP_JAVIER_ID = 'C15B189F-EF1C-4519-88AC-CE36DCDAF65A';
const EMP_DANIEL_ID = '3C383FB6-0054-46DF-B5D6-DDF863E1E243';
const EMP_JUAN_HUAMAN_ID = '0B053BC5-0D41-4FDF-92D7-440BF7923F53';
const EMP_EDUARDO_QUISPE_ID = '5BDD2165-F344-4D9F-92C6-DA29578DC494';

const SUP_USER_ID = 'EF31A370-9B7E-4051-B003-B957F477EA42';

function readEnvDev() {
  const envPath = path.resolve(process.cwd(), 'infra/.env.dev');
  const map = {};
  if (fs.existsSync(envPath)) {
    for (const line of fs.readFileSync(envPath, 'utf-8').split(/\r?\n/)) {
      const m = line.match(/^\s*([A-Z0-9_]+)\s*=\s*(.+)\s*$/);
      if (m) map[m[1]] = m[2].trim();
    }
  }
  return map;
}

const ENV_DEV = readEnvDev();
const DB_PASSWORD = process.env.TURNOSHIFT_DB_PASSWORD || process.env.MSSQL_SA_PASSWORD || ENV_DEV.MSSQL_SA_PASSWORD;
const TEST_PASSWORD = process.env.TURNOSHIFT_TEST_PASSWORD || ENV_DEV.TURNOSHIFT_TEST_PASSWORD || 'ContrasenaDePrueba-Correcta-2026';

function sql(query) {
  const escaped = query.replace(/"/g, '\\"').replace(/\r?\n/g, ' ');
  const cmd = `docker exec turnoshift-sqldev /opt/mssql-tools18/bin/sqlcmd -b -C -S localhost -U sa -P "${DB_PASSWORD}" -d turnoshift_dev -W -h -1 -Q "SET QUOTED_IDENTIFIER ON; SET NOCOUNT ON; ${escaped}"`;
  try {
    return execSync(cmd, { stdio: ['pipe', 'pipe', 'pipe'] }).toString().trim();
  } catch (e) {
    throw new Error(`SQL error: ${e.stdout?.toString() || ''} ${e.stderr?.toString() || ''} ${e.message}`);
  }
}

async function login(email, password = TEST_PASSWORD) {
  const cRes = await fetch(`${BASE_URL}/auth/csrf`);
  const initCookie = cRes.headers.get('set-cookie');
  const { token: anonCsrf } = await cRes.json();
  const res = await fetch(`${BASE_URL}/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-CSRF-TOKEN': anonCsrf, Cookie: initCookie },
    body: JSON.stringify({ organizationCode: ORG_CODE, email, password })
  });
  if (!res.ok) {
    throw new Error(`Login fallido para ${email}: ${res.status} ${await res.text()}`);
  }
  const authCookie = res.headers.get('set-cookie') || initCookie;
  const c2 = await fetch(`${BASE_URL}/auth/csrf`, { headers: { Cookie: authCookie } });
  const { token } = await c2.json();
  return {
    email,
    headers: { 'Content-Type': 'application/json', 'X-CSRF-TOKEN': token, Cookie: authCookie }
  };
}

async function api(session, method, endpoint, body = undefined, extraHeaders = {}) {
  const headers = { ...session.headers, ...extraHeaders };
  if (method !== 'GET' && !headers['Idempotency-Key']) {
    headers['Idempotency-Key'] = crypto.randomUUID();
  }
  const res = await fetch(`${BASE_URL}${endpoint}`, {
    method,
    headers,
    body: body !== undefined ? JSON.stringify(body) : undefined
  });
  const text = await res.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch {}
  return { ok: res.ok, status: res.status, data: json, text };
}

function assertOk(res, label) {
  if (!res.ok) {
    throw new Error(`${label} -> HTTP ${res.status}: ${res.text}`);
  }
  return res.data;
}

async function run() {
  console.log('=== TurnoShift Demo Seed (DEMO-2026 / America/Lima) ===');

  // 0. Asegurar capacidad de sedes para DEMO-2026 (solo org demo)
  sql(`UPDATE organizations SET max_active_sites = 3 WHERE id = '${ORG_ID}' AND max_active_sites < 3;`);

  const admin = await login('seed.admin@turnoshift.local');

  // 1. Sedes y autorizaciones por sede
  console.log('\n[1/7] Sedes, autorizaciones y cuentas demo...');
  const sitesRes = assertOk(await api(admin, 'GET', '/organization/sites'), 'GET sites');
  let siteMiraflores = sitesRes.find(s => s.code === 'MIRAFLORES');
  if (!siteMiraflores) {
    siteMiraflores = assertOk(
      await api(admin, 'POST', '/organization/sites', { code: 'MIRAFLORES', name: 'Sede Miraflores' }),
      'CREATE Sede Miraflores'
    );
    console.log('  + Sede creada:', siteMiraflores.name);
  } else {
    console.log('  = Sede existente:', siteMiraflores.name);
  }

  // Asegurar cuenta local ficticia para Jose Andoni (Cafetero) reutilizando su registro de empleado
  const existingJoseUser = sql(`SELECT TOP 1 id FROM app_users WHERE organization_id = '${ORG_ID}' AND employee_id = '${EMP_JOSE_ID}';`);
  if (!existingJoseUser) {
    const newUserId = crypto.randomUUID().toUpperCase();
    sql(`
      INSERT INTO app_users (id, organization_id, email, normalized_email, display_name, password_hash, role_code, is_active, employee_id, must_change_password, auth_version, lock_version, created_at, updated_at)
      SELECT '${newUserId}', '${ORG_ID}', 'jose.andoni@turnoshift.local', 'jose.andoni@turnoshift.local', 'Jose Andoni', password_hash, 'COLABORADOR', 1, '${EMP_JOSE_ID}', 0, 1, 0, SYSUTCDATETIME(), SYSUTCDATETIME()
      FROM app_users WHERE organization_id = '${ORG_ID}' AND email = 'carlos.mendoza@turnoshift.local';
    `);
    console.log('  + Cuenta demo creada: jose.andoni@turnoshift.local');
  } else {
    console.log('  = Cuenta demo existente para Jose Andoni');
  }

  // Autorizar a Carlos, Mario y Jose en ambas sedes; supervisor en ambas sedes
  for (const empId of [EMP_CARLOS_ID, EMP_MARIO_ID, EMP_JOSE_ID]) {
    assertOk(
      await api(admin, 'PUT', `/employees/${empId}/site-authorizations`, {
        siteIds: [SITE_PRINCIPAL_ID, siteMiraflores.id]
      }),
      `PUT site-authorizations ${empId}`
    );
  }
  assertOk(
    await api(admin, 'PUT', `/organization/supervisors/${SUP_USER_ID}/site-scopes`, {
      siteIds: [SITE_PRINCIPAL_ID, siteMiraflores.id]
    }),
    'PUT supervisor site-scopes'
  );
  console.log('  + Autorizaciones por sede actualizadas (Principal + Miraflores)');

  const sup = await login('supervisor.demo@turnoshift.local');
  const carlos = await login('carlos.mendoza@turnoshift.local');
  const mario = await login('mario.casas@turnoshift.local');
  const jose = await login('jose.andoni@turnoshift.local');

  // 2. Certificaciones, requisitos por puesto y acreditaciones
  console.log('\n[2/7] Certificaciones y acreditaciones...');
  const certs = assertOk(await api(admin, 'GET', '/organization/certifications'), 'GET certifications');
  let certSanidad = certs.find(c => c.code === 'SANIDAD');
  if (!certSanidad) {
    certSanidad = assertOk(
      await api(admin, 'POST', '/organization/certifications', {
        code: 'SANIDAD',
        name: 'Carnet de Sanidad',
        description: 'Acreditación sanitaria vigente para manipulación y servicio en barra.'
      }),
      'CREATE SANIDAD'
    );
    console.log('  + Certificación creada: Carnet de Sanidad');
  }
  let certSeg = certs.find(c => c.code === 'SEG-ELEC');
  if (!certSeg) {
    certSeg = assertOk(
      await api(admin, 'POST', '/organization/certifications', {
        code: 'SEG-ELEC',
        name: 'Seguridad Eléctrica',
        description: 'Habilitación técnica para mantenimiento preventivo y equipos.'
      }),
      'CREATE SEG-ELEC'
    );
    console.log('  + Certificación creada: Seguridad Eléctrica');
  }

  // Requisitos por puesto: Cafetero -> SANIDAD, Mantenimiento -> SEG-ELEC, Asistente Cafetero -> []
  const posCafReq = assertOk(await api(admin, 'GET', `/organization/positions/${POS_CAFETERO_ID}/certification-requirements`), 'GET pos CAF req');
  if (!posCafReq.requirements?.some(r => r.certificationId === certSanidad.id)) {
    assertOk(await api(admin, 'PUT', `/organization/positions/${POS_CAFETERO_ID}/certification-requirements`, {
      certificationIds: [certSanidad.id],
      expectedPositionLockVersion: posCafReq.positionLockVersion ?? posCafReq.lockVersion ?? 0
    }), 'PUT pos CAF req');
  }
  const posMantReq = assertOk(await api(admin, 'GET', `/organization/positions/${POS_MANTENIMIENTO_ID}/certification-requirements`), 'GET pos OPR req');
  if (!posMantReq.requirements?.some(r => r.certificationId === certSeg.id)) {
    assertOk(await api(admin, 'PUT', `/organization/positions/${POS_MANTENIMIENTO_ID}/certification-requirements`, {
      certificationIds: [certSeg.id],
      expectedPositionLockVersion: posMantReq.positionLockVersion ?? posMantReq.lockVersion ?? 0
    }), 'PUT pos OPR req');
  }
  const posAsistReq = assertOk(await api(admin, 'GET', `/organization/positions/${POS_ASISTENTE_ID}/certification-requirements`), 'GET pos ASI req');
  if (posAsistReq.requirements?.length > 0) {
    assertOk(await api(admin, 'PUT', `/organization/positions/${POS_ASISTENTE_ID}/certification-requirements`, {
      certificationIds: [],
      expectedPositionLockVersion: posAsistReq.positionLockVersion ?? posAsistReq.lockVersion ?? 0
    }), 'PUT pos ASI req');
  }

  async function ensureEmpCert(empId, certId, validFrom, validUntil) {
    const existing = assertOk(await api(admin, 'GET', `/employees/${empId}/certifications`), `GET emp certs ${empId}`);
    const active = existing.find(c => c.certificationId === certId && c.status === 'ACTIVE');
    if (!active) {
      assertOk(await api(admin, 'POST', `/employees/${empId}/certifications`, {
        certificationId: certId, validFrom, validUntil
      }), `GRANT cert ${certId} -> ${empId}`);
    } else if (active.validFrom !== validFrom || active.validUntil !== validUntil) {
      assertOk(await api(admin, 'PUT', `/employees/${empId}/certifications/${active.id}/validity`, {
        validFrom,
        validUntil,
        expectedLockVersion: active.lockVersion
      }), `UPDATE cert ${certId} -> ${empId}`);
    }
  }
  await ensureEmpCert(EMP_CARLOS_ID, certSeg.id, '2026-01-15', '2027-11-30');      // Vigente
  await ensureEmpCert(EMP_MARIO_ID, certSeg.id, '2026-01-10', '2027-11-30');       // Vigente (cubre turnos dic-ene)
  await ensureEmpCert(EMP_JOSE_ID, certSanidad.id, '2026-02-01', '2027-08-31');    // Vigente
  await ensureEmpCert(EMP_ELENA_ID, certSanidad.id, '2025-12-09', '2026-12-09');   // Próxima a vencer (8 días)

  // Regularización de incidencias accidentales en turnos publicados de DEMO-2026
  await ensureEmpCert(EMP_RICARDO_ID, certSeg.id, '2026-11-01', '2027-12-31');
  await ensureEmpCert(EMP_EDUARDO_QUISPE_ID, certSeg.id, '2026-11-01', '2027-12-31');
  await ensureEmpCert(EMP_ROSA_ID, certSeg.id, '2026-11-01', '2027-12-31');
  await ensureEmpCert(EMP_JAVIER_ID, certSanidad.id, '2026-11-01', '2027-12-31');
  await ensureEmpCert(EMP_DANIEL_ID, certSanidad.id, '2026-11-01', '2027-12-31');

  // Caso histórico deliberado (1): Fernando Quispe iniciado 2026-11-30 sin cobertura, futuro 2026-12-02+ cubierto
  await ensureEmpCert(EMP_FERNANDO_ID, certSanidad.id, '2026-12-02', '2027-12-31');
  // Caso futuro deliberado (1): Juan Huamán vence 2026-12-05 -> deja 1 turno futuro afectado el 2026-12-06 07:00-15:00 Lima
  await ensureEmpCert(EMP_JUAN_HUAMAN_ID, certSanidad.id, '2026-11-01', '2026-12-05');
  console.log('  + Requisitos, acreditaciones vigentes/por vencer y regularización listos');

  // 3. Saldo de vacaciones, Política, Ciclo rotativo
  console.log('\n[3/7] Vacaciones, política y ciclo rotativo...');
  for (const [empId, days, note] of [
    [EMP_CARLOS_ID, 15, 'Bolsa anual 2026 - Carlos Mendoza'],
    [EMP_MARIO_ID, 12, 'Bolsa anual 2026 - Mario Casas'],
    [EMP_JOSE_ID, 10, 'Bolsa anual 2026 - Jose Andoni']
  ]) {
    const vb = await api(admin, 'GET', `/employees/${empId}/vacation-balance?year=2026`);
    if (!vb.ok || vb.data?.totalDays === 0) {
      await api(admin, 'POST', `/employees/${empId}/vacation-balance`, {
        action: 'ASSIGN',
        periodYear: 2026,
        totalDays: days,
        reason: 'Asignación anual demo 2026',
        notes: note
      });
    }
  }

  const polHistory = assertOk(await api(admin, 'GET', '/policies/history'), 'GET policy history');
  if ((polHistory.items?.length ?? 0) < 2) {
    const curPol = assertOk(await api(admin, 'GET', '/policies/current'), 'GET current policy');
    const curPolId = curPol.policy?.id ?? null;
    const polPrev = assertOk(await api(admin, 'POST', '/policies/preview', {
      expectedCurrentPolicyVersionId: curPolId,
      minimumRestMinutes: 720,
      weeklyWarningMinutes: 2880
    }), 'PREVIEW policy v2');
    assertOk(await api(admin, 'POST', '/policies/activate', {
      expectedCurrentPolicyVersionId: curPolId,
      minimumRestMinutes: 720,
      weeklyWarningMinutes: 2880,
      reason: 'Actualización operativa Q4 2026 (descanso 12h, alerta 48h)',
      validationFingerprint: polPrev.validationFingerprint
    }), 'ACTIVATE policy v2');
    console.log('  + Política v2 activada (historial v1 + v2 disponible)');
  } else {
    console.log('  = Historial de políticas existente:', polHistory.items.length, 'versiones');
  }

  const rotPatterns = assertOk(await api(sup, 'GET', '/planning/rotation-patterns'), 'GET rotation patterns');
  let rotPattern = rotPatterns.find(r => r.name === 'Ciclo Operativo 4x2');
  if (!rotPattern) {
    rotPattern = assertOk(await api(sup, 'POST', '/planning/rotation-patterns', {
      siteId: SITE_PRINCIPAL_ID,
      name: 'Ciclo Operativo 4x2',
      description: '4 días operativos (Mañana/Tarde) y 2 días de descanso',
      cycleLengthDays: 6,
      days: [
        { dayIndex: 0, isWorkDay: true, startTime: '07:00', endDayOffset: 0, endTime: '15:00', durationMinutes: 480, positionId: POS_CAFETERO_ID, breaks: [] },
        { dayIndex: 1, isWorkDay: true, startTime: '07:00', endDayOffset: 0, endTime: '15:00', durationMinutes: 480, positionId: POS_CAFETERO_ID, breaks: [] },
        { dayIndex: 2, isWorkDay: true, startTime: '14:00', endDayOffset: 0, endTime: '22:00', durationMinutes: 480, positionId: POS_CAFETERO_ID, breaks: [] },
        { dayIndex: 3, isWorkDay: true, startTime: '14:00', endDayOffset: 0, endTime: '22:00', durationMinutes: 480, positionId: POS_CAFETERO_ID, breaks: [] },
        { dayIndex: 4, isWorkDay: false, endDayOffset: 0, durationMinutes: 0, breaks: [] },
        { dayIndex: 5, isWorkDay: false, endDayOffset: 0, durationMinutes: 0, breaks: [] }
      ]
    }), 'CREATE rotation pattern');
    console.log('  + Ciclo rotativo creado: Ciclo Operativo 4x2');
  }
  const rotSubs = assertOk(await api(sup, 'GET', `/planning/rotation-subscriptions?employeeId=${EMP_JOSE_ID}`), 'GET rotation subs');
  if (rotSubs.length === 0) {
    await api(sup, 'POST', '/planning/rotation-subscriptions', {
      siteId: SITE_PRINCIPAL_ID,
      employeeId: EMP_JOSE_ID,
      patternId: rotPattern.id,
      anchorDate: '2026-11-30',
      phaseOffsetDays: 0,
      validFrom: '2026-11-30',
      validUntil: '2027-01-31'
    });
    console.log('  + Suscripción rotativa creada para Jose Andoni');
  }

  // 4. Planificación: 2026-11-30 (publicada con noche + simultáneos + cobertura) y 2026-12-07 (borrador útil)
  console.log('\n[4/7] Planificación semanal y requisitos de cobertura...');
  const wCurrent = assertOk(await api(sup, 'GET', `/schedules/week?siteId=${SITE_PRINCIPAL_ID}&weekStart=2026-11-30`), 'GET week 2026-11-30');
  const hasNightCurrent = (wCurrent.publishedShifts || []).some(s => {
    const h = new Date(s.startsAt).getUTCHours();
    return h >= 2 && h <= 5; // 21:00 - 00:00 Lima = 02:00 - 05:00 UTC
  });
  if (!hasNightCurrent) {
    let draft = wCurrent.activeDraft;
    if (!draft) {
      draft = assertOk(await api(sup, 'POST', '/schedules/week/drafts', {
        siteId: SITE_PRINCIPAL_ID,
        weekStart: '2026-11-30',
        expectedPublicationId: wCurrent.currentPublication?.id ?? null
      }), 'CREATE draft 2026-11-30');
    }
    // Agregar turno nocturno el 2026-12-02 22:00 -> 2026-12-03 06:00 Lima (03:00Z -> 11:00Z) para Eduardo Quispe
    await api(sup, 'POST', `/schedule-drafts/${draft.id}/assignments`, {
      employeeId: EMP_EDUARDO_QUISPE_ID,
      positionId: POS_MANTENIMIENTO_ID,
      startsAt: '2026-12-03T03:00:00Z',
      endsAt: '2026-12-03T11:00:00Z'
    });
    // Agregar turno simultáneo en 2026-12-01 (14:00-22:00 Lima = 19:00Z-03:00Z) para Juan Huamán (agrupación en Horario)
    await api(sup, 'POST', `/schedule-drafts/${draft.id}/assignments`, {
      employeeId: EMP_JUAN_HUAMAN_ID,
      positionId: POS_CAFETERO_ID,
      startsAt: '2026-12-01T19:00:00Z',
      endsAt: '2026-12-02T03:00:00Z'
    });
    const val = assertOk(await api(sup, 'POST', `/schedule-drafts/${draft.id}/validate`, {}), 'VALIDATE 2026-11-30');
    await api(sup, 'POST', `/schedule-drafts/${draft.id}/publish`, {
      validationFingerprint: val.validationFingerprint,
      acknowledgedWarningFingerprints: (val.warnings || []).map(w => w.fingerprint).filter(Boolean)
    });
    console.log('  + Turno nocturno y simultáneo añadidos y publicados en 2026-11-30');
  }

  // Poblar borrador 2026-12-07
  const wNext = assertOk(await api(sup, 'GET', `/schedules/week?siteId=${SITE_PRINCIPAL_ID}&weekStart=2026-12-07`), 'GET week 2026-12-07');
  if (wNext.activeDraft) {
    const draftDetail = assertOk(await api(sup, 'GET', `/schedule-drafts/${wNext.activeDraft.id}`), 'GET draft 2026-12-07');
    const existingAssigns = draftDetail.assignments || [];
    if (existingAssigns.length < 6) {
      const draftShifts = [
        // Lunes 07: mañana + tarde + simultáneo
        { employeeId: EMP_CARLOS_ID, positionId: POS_MANTENIMIENTO_ID, startsAt: '2026-12-07T12:00:00Z', endsAt: '2026-12-07T20:00:00Z' },
        { employeeId: EMP_MARIO_ID, positionId: POS_MANTENIMIENTO_ID, startsAt: '2026-12-07T12:00:00Z', endsAt: '2026-12-07T20:00:00Z' },
        { employeeId: EMP_JOSE_ID, positionId: POS_CAFETERO_ID, startsAt: '2026-12-07T12:00:00Z', endsAt: '2026-12-07T20:00:00Z' },
        { employeeId: EMP_ELENA_ID, positionId: POS_CAFETERO_ID, startsAt: '2026-12-07T19:00:00Z', endsAt: '2026-12-08T03:00:00Z' },
        // Martes 08: mañana + tarde + noche
        { employeeId: EMP_CARLOS_ID, positionId: POS_MANTENIMIENTO_ID, startsAt: '2026-12-08T12:00:00Z', endsAt: '2026-12-08T20:00:00Z' },
        { employeeId: EMP_JOSE_ID, positionId: POS_CAFETERO_ID, startsAt: '2026-12-08T12:00:00Z', endsAt: '2026-12-08T20:00:00Z' },
        { employeeId: EMP_EDUARDO_QUISPE_ID, positionId: POS_MANTENIMIENTO_ID, startsAt: '2026-12-09T03:00:00Z', endsAt: '2026-12-09T11:00:00Z' },
        // Miércoles 09:
        { employeeId: EMP_CARLOS_ID, positionId: POS_MANTENIMIENTO_ID, startsAt: '2026-12-09T19:00:00Z', endsAt: '2026-12-10T03:00:00Z' },
        { employeeId: EMP_JUAN_HUAMAN_ID, positionId: POS_CAFETERO_ID, startsAt: '2026-12-09T12:00:00Z', endsAt: '2026-12-09T20:00:00Z' }
      ];
      let added = 0;
      let draftLock = draftDetail.lockVersion;
      for (const sh of draftShifts) {
        const dup = existingAssigns.some(a => a.employeeId === sh.employeeId && a.startsAt === sh.startsAt);
        if (!dup) {
          const r = await api(sup, 'POST', `/schedule-drafts/${wNext.activeDraft.id}/assignments`, {
            ...sh,
            expectedDraftLockVersion: draftLock
          });
          if (r.ok) {
            added++;
            draftLock = r.data.lockVersion;
          } else {
            console.log('    ! No se pudo agregar turno borrador:', r.status, r.data?.detail || r.text);
          }
        }
      }
      console.log('  + Borrador 2026-12-07 actualizado (+', added, 'turnos)');
    } else {
      console.log('  = Borrador 2026-12-07 ya tiene', existingAssigns.length, 'turnos');
    }
  }

  // Requisitos de dotación (cubiertos y con déficit) en 2026-11-30 y 2026-12-07
  const reqs1130 = assertOk(
    await api(sup, 'GET', `/schedules/staffing-requirements?weekStart=2026-11-30&siteId=${SITE_PRINCIPAL_ID}`),
    'GET staffing requirements 2026-11-30'
  );
  const reqs1207 = assertOk(
    await api(sup, 'GET', `/schedules/staffing-requirements?weekStart=2026-12-07&siteId=${SITE_PRINCIPAL_ID}`),
    'GET staffing requirements 2026-12-07'
  );
  const allReqs = [...reqs1130, ...reqs1207];
  const ensureStaffingReq = async (requirementDate, positionId, startTime, endTime, minEmployees) => {
    const found = allReqs.some(r =>
      r.requirementDate === requirementDate && r.positionId === positionId && r.startTime?.startsWith(startTime) && r.endTime?.startsWith(endTime)
    );
    if (!found) {
      await api(sup, 'POST', '/schedules/staffing-requirements', {
        siteId: SITE_PRINCIPAL_ID, requirementDate, positionId, startTime, endTime, minEmployees
      });
    }
  };
  await ensureStaffingReq('2026-12-01', POS_CAFETERO_ID, '07:00', '15:00', 2);       // cubierto
  await ensureStaffingReq('2026-12-01', POS_ASISTENTE_ID, '14:00', '22:00', 2);      // déficit (0 asignados)
  await ensureStaffingReq('2026-12-02', POS_MANTENIMIENTO_ID, '22:00', '06:00', 2);  // déficit (1 asignado)
  await ensureStaffingReq('2026-12-08', POS_MANTENIMIENTO_ID, '07:00', '15:00', 2);  // déficit en borrador
  console.log('  + Requisitos de dotación cubiertos y con déficit listos');

  // 5. Asistencia: jornadas cerradas variadas (con pausas), revisión pendiente, y jornada abierta
  console.log('\n[5/7] Asistencia, pausas y solicitud de corrección...');
  const breakPrincipalId = 'DDD7604E-C112-4862-9E09-71CFC724108D';
  const breakOperativaId = '7EB49E63-4F4C-4EF6-A8DA-94D2219526DC';

  function ensureClosedAttendance(empId, clockInUtc, clockOutUtc, withBreaks = false) {
    let recId = sql(`SELECT TOP 1 id FROM attendance_records WHERE organization_id = '${ORG_ID}' AND employee_id = '${empId}' AND clock_in_at = '${clockInUtc}';`);
    if (!recId) {
      recId = crypto.randomUUID().toUpperCase();
      sql(`
        INSERT INTO attendance_records (id, organization_id, employee_id, clock_in_at, clock_out_at, status, is_corrected, lock_version, created_at, updated_at)
        VALUES ('${recId}', '${ORG_ID}', '${empId}', '${clockInUtc}', '${clockOutUtc}', 'CERRADA', 0, 0, '${clockInUtc}', '${clockOutUtc}');
      `);
    }
    if (withBreaks) {
      const { breakInUtc, breakOutUtc } = computeBreakWindowUtc(clockInUtc, 4, 45);
      const existingBreakId = sql(`SELECT TOP 1 id FROM attendance_record_breaks WHERE organization_id = '${ORG_ID}' AND attendance_record_id = '${recId}' AND break_type = 'DESCANSO_PRINCIPAL' AND is_cancelled = 0;`);
      if (!existingBreakId) {
        const b1 = crypto.randomUUID().toUpperCase();
        sql(`
          INSERT INTO attendance_record_breaks (id, organization_id, attendance_record_id, employee_id, break_type, break_in_at, break_out_at, is_computable, is_cancelled, is_corrected, lock_version, created_at, updated_at)
          VALUES ('${b1}', '${ORG_ID}', '${recId}', '${empId}', 'DESCANSO_PRINCIPAL', '${breakInUtc}', '${breakOutUtc}', 0, 0, 0, 0, '${breakInUtc}', '${breakOutUtc}');
        `);
      } else {
        sql(`
          UPDATE attendance_record_breaks
          SET break_in_at = '${breakInUtc}', break_out_at = '${breakOutUtc}', updated_at = SYSUTCDATETIME()
          WHERE id = '${existingBreakId}'
            AND (break_in_at <> '${breakInUtc}' OR break_out_at <> '${breakOutUtc}');
        `);
      }
    }
    return recId;
  }

  // Semana anterior (2026-11-23 .. 2026-11-29) en UTC (Lima = UTC-5)
  ensureClosedAttendance(EMP_CARLOS_ID, '2026-11-25 12:00:00', '2026-11-25 20:15:00', true);  // 8h15m con descanso 45m
  ensureClosedAttendance(EMP_CARLOS_ID, '2026-11-26 13:00:00', '2026-11-26 19:00:00', false); // 6h
  const carlosNov27Id = ensureClosedAttendance(EMP_CARLOS_ID, '2026-11-27 12:05:00', '2026-11-27 21:20:00', true); // 9h15m con descanso
  ensureClosedAttendance(EMP_MARIO_ID, '2026-11-24 12:00:00', '2026-11-24 20:00:00', true);
  ensureClosedAttendance(EMP_MARIO_ID, '2026-11-26 14:00:00', '2026-11-26 22:10:00', false);
  ensureClosedAttendance(EMP_JOSE_ID, '2026-11-25 12:00:00', '2026-11-25 20:05:00', true);

  // Semana de presentación (diciembre 2026) para poblar filtro mensual por defecto y Reporte de horas actual
  ensureClosedAttendance(EMP_CARLOS_ID, '2026-12-01 13:00:00', '2026-12-01 21:05:00', true);  // 8h05m con descanso 45m
  ensureClosedAttendance(EMP_MARIO_ID, '2026-12-01 08:00:00', '2026-12-01 16:00:00', false);  // 8h
  ensureClosedAttendance(EMP_JOSE_ID, '2026-12-01 11:30:00', '2026-12-01 19:35:00', true);    // 8h05m con descanso 45m

  // Jornada ABIERTA para Mario Casas iniciada hoy 2026-11-30 14:00 Lima (19:00 UTC) — ya ocurrió
  const marioOpen = sql(`SELECT TOP 1 id FROM attendance_records WHERE organization_id = '${ORG_ID}' AND employee_id = '${EMP_MARIO_ID}' AND status = 'ABIERTA';`);
  if (!marioOpen) {
    const openId = crypto.randomUUID().toUpperCase();
    sql(`
      INSERT INTO attendance_records (id, organization_id, employee_id, clock_in_at, clock_out_at, status, is_corrected, lock_version, created_at, updated_at)
      VALUES ('${openId}', '${ORG_ID}', '${EMP_MARIO_ID}', '2026-11-30 19:00:00', NULL, 'ABIERTA', 0, 0, '2026-11-30 19:00:00', '2026-11-30 19:00:00');
    `);
    console.log('  + Jornada abierta creada para Mario Casas (inicio 14:00 Lima)');
  }

  // Solicitud de corrección PENDIENTE para Carlos Mendoza en su jornada del 2026-11-27
  const myCorrRaw = assertOk(await api(carlos, 'GET', '/attendance/my/correction-requests'), 'GET my corrections');
  const myCorr = Array.isArray(myCorrRaw) ? myCorrRaw : (myCorrRaw.items || []);
  if (!myCorr.some(c => c.status === 'PENDIENTE')) {
    assertOk(await api(carlos, 'POST', '/attendance/correction-requests', {
      attendanceRecordId: carlosNov27Id,
      targetField: 'SALIDA',
      proposedDateTime: '2026-11-27T21:45:00Z',
      reason: 'Cierre de tablero eléctrico extendido 25 minutos en Sede Principal'
    }), 'CREATE correction request');
    console.log('  + Solicitud de corrección PENDIENTE creada para Carlos Mendoza');
  } else {
    console.log('  = Solicitud de corrección PENDIENTE ya existente para Carlos Mendoza');
  }

  // 6. Turnos abiertos, intercambios, cesiones y ausencias
  console.log('\n[6/7] Turnos abiertos, intercambios, cesiones y ausencias...');
  // Turno abierto adicional en 2026-12-04 con 1 postulación pendiente (semana actual)
  const openShifts = assertOk(await api(sup, 'GET', '/open-shifts'), 'GET open-shifts');
  if (!openShifts.some(o => o.note?.includes('Apoyo eléctrico preventivo'))) {
    const createdOs = assertOk(await api(sup, 'POST', '/open-shifts', {
      scheduleId: wCurrent.schedule.id,
      siteId: SITE_PRINCIPAL_ID,
      positionId: POS_MANTENIMIENTO_ID,
      startsAt: '2026-12-04T19:00:00Z',
      endsAt: '2026-12-04T23:00:00Z',
      note: '[DEMO] Apoyo eléctrico preventivo (con postulación pendiente)'
    }), 'CREATE open shift 2026-12-04');
    await api(carlos, 'POST', `/open-shifts/${createdOs.id}/claims`, {
      note: 'Disponible para cubrir turno vespertino'
    });
    console.log('  + Turno abierto 2026-12-04 creado con postulación pendiente de Carlos Mendoza');
  }

  // Cesiones (shift-drops): 1 en bolsa de cobertura, 1 con postulación pendiente, 1 aprobada
  const supDrops = assertOk(await api(sup, 'GET', '/shift-drops/supervisor'), 'GET shift drops');
  const carlosSched = assertOk(await api(carlos, 'GET', '/my/schedule?weekStart=2026-11-30'), 'GET carlos schedule');
  const marioSched = assertOk(await api(mario, 'GET', '/my/schedule?weekStart=2026-11-30'), 'GET mario schedule');
  const joseSched = assertOk(await api(jose, 'GET', '/my/schedule?weekStart=2026-11-30'), 'GET jose schedule');

  const futureCarlosShifts = (carlosSched.shifts || []).filter(s => new Date(s.startsAt) > new Date('2026-12-02T00:00:00Z'));
  const futureMarioShifts = (marioSched.shifts || []).filter(s => new Date(s.startsAt) > new Date('2026-12-02T00:00:00Z'));

  if (supDrops.length === 0 && futureCarlosShifts.length >= 2 && futureMarioShifts.length >= 1) {
    // Drop 1: Carlos cede un turno -> queda en bolsa de cobertura para postular en vivo
    const d1 = await api(carlos, 'POST', '/shift-drops', {
      assignmentId: futureCarlosShifts[0].assignmentId,
      reasonNote: 'Control médico programado en la tarde'
    });
    if (d1.ok) console.log('  + Cesión 1 en bolsa de cobertura creada');

    // Drop 2: Mario cede un turno y Carlos se postula -> queda pendiente de aprobación del supervisor
    const d2 = await api(mario, 'POST', '/shift-drops', {
      assignmentId: futureMarioShifts[0].assignmentId,
      reasonNote: 'Capacitación externa de seguridad'
    });
    if (d2.ok) {
      await api(carlos, 'POST', `/shift-drops/${d2.data.id}/claims`, {
        candidateNote: 'Puedo cubrir el turno sin cruce de horario'
      });
      console.log('  + Cesión 2 con postulación pendiente creada');
    }
  } else {
    console.log('  = Cesiones existentes:', supDrops.length);
  }

  // Ausencias: garantizar ejemplos PENDIENTE (por horas), APROBADA (día completo), RECHAZADA, CANCELADA
  const allAbs = assertOk(await api(sup, 'GET', '/absence-requests'), 'GET absences');
  if (!allAbs.some(a => a.status === 'PENDIENTE' && a.employeeId === EMP_CARLOS_ID)) {
    await api(carlos, 'POST', '/me/absence-requests', {
      startsAt: '2026-12-03T14:00:00Z', // 09:00 Lima
      endsAt: '2026-12-03T17:00:00Z',   // 12:00 Lima (por horas)
      reasonCode: 'CITA_MEDICA',
      explanation: 'Control odontológico por horas'
    });
  }
  if (!allAbs.some(a => a.status === 'APROBADA')) {
    const abs2 = await api(jose, 'POST', '/me/absence-requests', {
      startsAt: '2026-12-10T05:00:00Z',
      endsAt: '2026-12-11T05:00:00Z',
      reasonCode: 'VACACIONES',
      explanation: 'Día de descanso vacacional aprobado'
    });
    if (abs2.ok) {
      await api(sup, 'POST', `/absence-requests/${abs2.data.id}/approve`, { comment: 'Aprobado por cobertura completa' });
    }
  }
  if (!allAbs.some(a => a.status === 'RECHAZADA')) {
    const abs3 = await api(carlos, 'POST', '/me/absence-requests', {
      startsAt: '2026-12-05T14:00:00Z',
      endsAt: '2026-12-05T18:00:00Z',
      reasonCode: 'PERMISO_PERSONAL',
      explanation: 'Solicitud de permiso por horas en fin de semana'
    });
    if (abs3.ok) {
      await api(sup, 'POST', `/absence-requests/${abs3.data.id}/reject`, { comment: 'Pico de demanda fin de semana' });
    }
  }
  if (!allAbs.some(a => a.status === 'CANCELADA')) {
    const abs4 = await api(mario, 'POST', '/me/absence-requests', {
      startsAt: '2026-12-11T14:00:00Z',
      endsAt: '2026-12-11T18:00:00Z',
      reasonCode: 'OTRO',
      explanation: 'Trámite reprogramado por el colaborador'
    });
    if (abs4.ok) {
      await api(mario, 'POST', `/me/absence-requests/${abs4.data.id}/cancel`, {});
    }
  }
  console.log('  + Ausencias en estados PENDIENTE, APROBADA, RECHAZADA y CANCELADA listas');

  // Indisponibilidad activa por horas en 2026-12-01..2026-12-13
  const unavailsRaw = assertOk(await api(sup, 'GET', '/unavailabilities?from=2026-11-30T00:00:00Z&to=2026-12-14T00:00:00Z'), 'GET unavailabilities');
  const unavails = Array.isArray(unavailsRaw) ? unavailsRaw : (unavailsRaw.items || []);
  if (!unavails.some(u => !u.cancelledAt && u.startsAt?.startsWith('2026-12-04'))) {
    await api(sup, 'POST', `/employees/${EMP_JOSE_ID}/unavailabilities`, {
      startsAt: '2026-12-04T19:00:00Z',
      endsAt: '2026-12-04T22:00:00Z',
      reasonCode: 'ESTUDIOS',
      restrictedNote: 'Evaluación presencial de instituto (por horas)'
    });
  }

  // 7. Notificaciones: asegurar ejemplos leídos y sin leer para Carlos Mendoza y Supervisor
  console.log('\n[7/7] Notificaciones leídas y sin leer...');
  const carlosNotifs = assertOk(await api(carlos, 'GET', '/my/notifications'), 'GET carlos notifications');
  const notifsList = Array.isArray(carlosNotifs) ? carlosNotifs : (carlosNotifs.items || []);
  const readCount = notifsList.filter(n => n.read || n.isRead).length;
  if (readCount === 0 && notifsList.length > 1) {
    await api(carlos, 'POST', `/my/notifications/${notifsList[0].id}/read`, {});
    console.log('  + Marcada 1 notificación como leída para Carlos Mendoza (quedan sin leer:', notifsList.length - 1, ')');
  } else {
  console.log('  = Notificaciones Carlos Mendoza -> total:', notifsList.length, 'leídas:', readCount);
  }

  // 8. Sede Miraflores: planificación publicada 2026-11-30, cobertura y borrador 2026-12-07
  console.log('\n[8/8] Sede Miraflores (planificación 2026-11-30, cobertura y borrador 2026-12-07)...');
  const wMira1130 = assertOk(await api(sup, 'GET', `/schedules/week?siteId=${siteMiraflores.id}&weekStart=2026-11-30`), 'GET miraflores 2026-11-30');
  if ((wMira1130.publishedShifts || []).length === 0) {
    let miraDraft = wMira1130.activeDraft;
    if (!miraDraft) {
      miraDraft = assertOk(await api(sup, 'POST', '/schedules/week/drafts', {
        siteId: siteMiraflores.id,
        weekStart: '2026-11-30',
        expectedPublicationId: wMira1130.currentPublication?.id ?? null
      }), 'CREATE miraflores draft 2026-11-30');
    }
    const miraDetail = assertOk(await api(sup, 'GET', `/schedule-drafts/${miraDraft.id}`), 'GET miraflores draft 2026-11-30');
    const existingMira = miraDetail.assignments || [];
    let miraLock = miraDetail.lockVersion;
    const miraShifts = [
      { employeeId: EMP_MARIO_ID, positionId: POS_MANTENIMIENTO_ID, startsAt: '2026-12-02T13:00:00Z', endsAt: '2026-12-02T21:00:00Z' },
      { employeeId: EMP_JOSE_ID, positionId: POS_CAFETERO_ID, startsAt: '2026-12-04T12:00:00Z', endsAt: '2026-12-04T18:00:00Z' },
      { employeeId: EMP_CARLOS_ID, positionId: POS_MANTENIMIENTO_ID, startsAt: '2026-12-06T13:00:00Z', endsAt: '2026-12-06T21:00:00Z' },
      { employeeId: EMP_JOSE_ID, positionId: POS_CAFETERO_ID, startsAt: '2026-12-06T12:00:00Z', endsAt: '2026-12-06T20:00:00Z' }
    ];
    for (const sh of miraShifts) {
      const dup = existingMira.some(a => a.employeeId.toLowerCase() === sh.employeeId.toLowerCase() && a.startsAt === sh.startsAt);
      if (!dup) {
        const r = await api(sup, 'POST', `/schedule-drafts/${miraDraft.id}/assignments`, {
          ...sh,
          expectedDraftLockVersion: miraLock
        });
        if (r.ok) {
          miraLock = r.data.lockVersion;
        } else {
          console.log('    ! Turno Miraflores omitido:', r.status, r.data?.detail || r.text);
        }
      }
    }
    const valMira = assertOk(await api(sup, 'POST', `/schedule-drafts/${miraDraft.id}/validate`, {}), 'VALIDATE miraflores 2026-11-30');
    assertOk(await api(sup, 'POST', `/schedule-drafts/${miraDraft.id}/publish`, {
      expectedDraftLockVersion: miraLock,
      validationFingerprint: valMira.validationFingerprint,
      acknowledgedWarningFingerprints: (valMira.warnings || []).map(w => w.fingerprint).filter(Boolean)
    }), 'PUBLISH miraflores 2026-11-30');
    console.log('  + Planificación publicada en Sede Miraflores (2026-11-30)');
  } else {
    console.log('  = Sede Miraflores 2026-11-30 ya publicada (', wMira1130.publishedShifts.length, 'turnos)');
  }

  const reqsMira1130 = assertOk(
    await api(sup, 'GET', `/schedules/staffing-requirements?weekStart=2026-11-30&siteId=${siteMiraflores.id}`),
    'GET miraflores staffing 2026-11-30'
  );
  if (!reqsMira1130.some(r => r.requirementDate === '2026-12-04' && r.positionId === POS_CAFETERO_ID)) {
    assertOk(await api(sup, 'POST', '/schedules/staffing-requirements', {
      siteId: siteMiraflores.id, weekStart: '2026-11-30', requirementDate: '2026-12-04', positionId: POS_CAFETERO_ID, startTime: '07:00', endTime: '13:00', minEmployees: 1
    }), 'CREATE miraflores req 2026-12-04');
  }
  if (!reqsMira1130.some(r => r.requirementDate === '2026-12-05' && r.positionId === POS_MANTENIMIENTO_ID)) {
    assertOk(await api(sup, 'POST', '/schedules/staffing-requirements', {
      siteId: siteMiraflores.id, weekStart: '2026-11-30', requirementDate: '2026-12-05', positionId: POS_MANTENIMIENTO_ID, startTime: '08:00', endTime: '16:00', minEmployees: 1
    }), 'CREATE miraflores req 2026-12-05');
  }

  const wMira1207 = assertOk(await api(sup, 'GET', `/schedules/week?siteId=${siteMiraflores.id}&weekStart=2026-12-07`), 'GET miraflores 2026-12-07');
  if (!wMira1207.activeDraft) {
    const miraDraftNext = assertOk(await api(sup, 'POST', '/schedules/week/drafts', {
      siteId: siteMiraflores.id,
      weekStart: '2026-12-07',
      expectedPublicationId: wMira1207.currentPublication?.id ?? null
    }), 'CREATE miraflores draft 2026-12-07');
    await api(sup, 'POST', `/schedule-drafts/${miraDraftNext.id}/assignments`, {
      employeeId: EMP_MARIO_ID,
      positionId: POS_MANTENIMIENTO_ID,
      startsAt: '2026-12-10T13:00:00Z',
      endsAt: '2026-12-10T21:00:00Z',
      expectedDraftLockVersion: miraDraftNext.lockVersion
    });
    console.log('  + Borrador 2026-12-07 creado en Sede Miraflores');
  } else {
    console.log('  = Borrador 2026-12-07 ya existe en Sede Miraflores');
  }

  console.log('\n=== Carga demo completada sin errores ===');
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  run().catch(err => {
    console.error('\nERROR EN CARGA DEMO:', err);
    process.exit(1);
  });
}
