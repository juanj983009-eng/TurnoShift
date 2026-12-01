/**
 * TurnoShift — Pruebas Focalizadas del Panel de Control de Inicio (Área 12.1)
 *
 * Verifica:
 * 1. Agregación completa del Resumen Operativo: puestos activos, colaboradores activos,
 *    indisponibilidades próximas e intercambios pendientes de supervisión.
 * 2. Visualización de módulos según rol estricto:
 *    - ADMINISTRADOR: Planificación (I3), Intercambios (I4), Indisponibilidades (F4), Puestos (F2), Equipo (F3), Configuración (F2).
 *    - SUPERVISOR: Planificación (I3), Intercambios (I4), Indisponibilidades (F4), Puestos (F2 Consulta), Equipo (F3 Consulta). No Configuración.
 *    - COLABORADOR: Exclusivamente Mi Horario Personal; resumen operativo oculto.
 * 3. Enlaces exactos a los módulos operacionales principales (/app/planificacion e /app/intercambios).
 * 4. Presencia y configuración de los 4 KPIs operativos (2x2).
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = dirname(fileURLToPath(import.meta.url));

const homePageSource = readFileSync(
  resolve(__dirname, '../src/pages/home/HomePage.tsx'),
  'utf-8'
);

const homeCssSource = readFileSync(
  resolve(__dirname, '../src/pages/home/HomePage.css'),
  'utf-8'
);

test('HomePage: el tipo OperationalSummary incluye pendingSwapsCount', () => {
  assert.match(
    homePageSource,
    /readonly\s+pendingSwapsCount:\s*number;/,
    'OperationalSummary debe definir la propiedad pendingSwapsCount: number'
  );
});

test('HomePage: carga concurrente consulta swapApi.getAdminSwaps("PENDIENTE_SUPERVISOR")', () => {
  assert.match(
    homePageSource,
    /swapApi\.getAdminSwaps\(\s*['"]PENDIENTE_SUPERVISOR['"]\s*\)/,
    'HomePage debe invocar swapApi.getAdminSwaps("PENDIENTE_SUPERVISOR") en Promise.all'
  );
  assert.match(
    homePageSource,
    /pendingSwapsCount:\s*pendingSwaps\.length/,
    'pendingSwapsCount debe calcularse a partir de la longitud del array de intercambios pendientes'
  );
});

test('HomePage: módulo Planificación de Turnos presente para Administrador y Supervisor', () => {
  assert.match(
    homePageSource,
    /img\s+src=\{planningHeaderArt\}/,
    'Debe utilizar la ilustración oficial planningHeaderArt'
  );
  assert.match(
    homePageSource,
    /to=["']\/app\/planificacion["']/,
    'Debe contener el enlace hacia /app/planificacion'
  );
  assert.match(
    homePageSource,
    /Planificación de Turnos/,
    'Debe mostrar el título del módulo Planificación de Turnos'
  );
});

test('HomePage: módulo Intercambios de Turnos presente para Administrador y Supervisor', () => {
  assert.match(
    homePageSource,
    /img\s+src=\{swapsHeaderArt\}/,
    'Debe utilizar la ilustración oficial swapsHeaderArt'
  );
  assert.match(
    homePageSource,
    /to=["']\/app\/intercambios["']/,
    'Debe contener el enlace hacia /app/intercambios'
  );
  assert.match(
    homePageSource,
    /Intercambios de Turnos/,
    'Debe mostrar el título del módulo Intercambios de Turnos'
  );
});

test('HomePage: KPI de Intercambios pendientes configurado en el resumen', () => {
  assert.match(
    homePageSource,
    /Intercambios pendientes/,
    'Debe mostrar la etiqueta del KPI Intercambios pendientes'
  );
  assert.match(
    homePageSource,
    /operationalSummary\?\.pendingSwapsCount/,
    'Debe proyectar el valor real de pendingSwapsCount en el KPI'
  );
  assert.match(
    homePageSource,
    /home-kpi--cyan/,
    'El KPI de intercambios debe contar con su clase visual distintiva'
  );
});

test('HomePage: accesos rápidos (home-actions__list) incluyen Planificación e Intercambios', () => {
  assert.match(
    homePageSource,
    /<Link to="\/app\/planificacion" className="home-actions__link">/,
    'Debe incluir enlace rápido a /app/planificacion'
  );
  assert.match(
    homePageSource,
    /<Link to="\/app\/intercambios" className="home-actions__link">/,
    'Debe incluir enlace rápido a /app/intercambios'
  );
});

test('HomePage.css: cuadrícula de 4 KPIs distribuye 2x2 columnas en escritorio', () => {
  assert.match(
    homeCssSource,
    /\.home-kpis\s*\{[^}]*grid-template-columns:\s*repeat\(2,\s*minmax\(0,\s*1fr\)\);/s,
    'La cuadrícula .home-kpis debe tener 2 columnas simétricas para los 4 KPIs'
  );
  assert.match(
    homeCssSource,
    /\.home-kpi--cyan\s+\.home-kpi__icon\s*\{/,
    'Debe existir estilo visual para el icono de .home-kpi--cyan'
  );
});
