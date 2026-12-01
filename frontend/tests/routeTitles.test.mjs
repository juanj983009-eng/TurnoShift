import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { getDocumentTitle } from '../src/components/routing/routeTitles.ts';

const __dirname = path.dirname(fileURLToPath(import.meta.url));

test('getDocumentTitle formatea títulos por ruta y usa TurnoShift por defecto', () => {
  assert.equal(getDocumentTitle('/app/inicio'), 'Inicio · TurnoShift');
  assert.equal(getDocumentTitle('/app/planificacion?weekStart=2026-11-30'), 'Planificación · TurnoShift');
  assert.equal(getDocumentTitle('/app/configuracion'), 'Configuración · TurnoShift');
  assert.equal(getDocumentTitle('/acceso'), 'Iniciar sesión · TurnoShift');
  assert.equal(getDocumentTitle('/login'), 'Iniciar sesión · TurnoShift');
  assert.equal(getDocumentTitle('/'), 'TurnoShift');
  assert.equal(getDocumentTitle('/ruta-desconocida'), 'TurnoShift');
});

test('index.html configura el favicon SVG cuadrado de cuatro puntos', () => {
  const indexHtml = fs.readFileSync(path.resolve(__dirname, '../index.html'), 'utf8');
  assert.match(indexHtml, /<link[^>]+rel="icon"[^>]+href="\/favicon\.svg"/);

  const faviconSvg = fs.readFileSync(path.resolve(__dirname, '../public/favicon.svg'), 'utf8');
  assert.match(faviconSvg, /viewBox="0 0 32 32"/);
  const circles = faviconSvg.match(/<circle\b/g) ?? [];
  assert.equal(circles.length, 4);
});
