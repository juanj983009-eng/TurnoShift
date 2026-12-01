/**
 * TurnoShift — Verificación de carga independiente en Sedes y autorizaciones
 * Verifica:
 * 1. Clasificación de errores (403 ACCESS_DENIED vs errores temporales).
 * 2. Render inicial: sin cifra en el contador de Sedes durante la carga, sin mensaje de lista vacía.
 * 3. Usuario sin permisos (isAdmin = false): no renderiza la tarjeta.
 */

import test, { after } from 'node:test';
import assert from 'node:assert/strict';
import React from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import esbuild from 'esbuild';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';
import { unlinkSync, existsSync } from 'node:fs';

const __filename = fileURLToPath(import.meta.url);
const __dirname = dirname(__filename);

const componentPath = resolve(__dirname, '../src/pages/configuration/SitesManagementSection.tsx');
const tempOutputPath = resolve(__dirname, './.tmp_SitesManagementSection.mjs');

const cssShim = {
  name: 'css-shim',
  setup(build) {
    build.onResolve({ filter: /\.css$/ }, args => ({ path: args.path, namespace: 'css-shim' }));
    build.onLoad({ filter: /.*/, namespace: 'css-shim' }, () => ({ contents: '' }));
  }
};

await esbuild.build({
  stdin: {
    contents: `
      export { default, toTabLoadError } from './src/pages/configuration/SitesManagementSection.tsx';
      export { ApiProblemError } from './src/types/api.ts';
    `,
    resolveDir: resolve(__dirname, '..'),
    loader: 'tsx'
  },
  bundle: true,
  outfile: tempOutputPath,
  format: 'esm',
  packages: 'external',
  plugins: [cssShim]
});

const { default: SitesManagementSection, toTabLoadError, ApiProblemError } = await import('./.tmp_SitesManagementSection.mjs');

after(() => {
  if (existsSync(tempOutputPath)) {
    try {
      unlinkSync(tempOutputPath);
    } catch {}
  }
});

test('toTabLoadError distingue 403 ACCESS_DENIED de errores temporales', () => {
  const err403 = {
    status: 403,
    code: 'ACCESS_DENIED',
    detail: 'No tienes permiso para realizar esta acción.',
    title: 'Acceso denegado'
  };
  // Simula ApiProblemError si está disponible, o error genérico
  if (ApiProblemError) {
    const api403 = new ApiProblemError(err403);
    const parsed403 = toTabLoadError(api403, 'Fallback');
    assert.equal(parsed403.isForbidden, true);
    assert.match(parsed403.message, /permiso/i);

    const api500 = new ApiProblemError({
      status: 500,
      code: 'INTERNAL_ERROR',
      detail: 'Fallo temporal del servidor.',
      title: 'Error interno'
    });
    const parsed500 = toTabLoadError(api500, 'Fallback');
    assert.equal(parsed500.isForbidden, false);
    assert.equal(parsed500.message, 'Fallo temporal del servidor.');
  }

  const unknownErr = toTabLoadError(new Error('network'), 'No fue posible cargar el catálogo de sedes.');
  assert.equal(unknownErr.isForbidden, false);
  assert.equal(unknownErr.message, 'No fue posible cargar el catálogo de sedes.');
});

test('render inicial en carga: oculta contador 0 y no muestra estado vacío prematuro', () => {
  const html = renderToStaticMarkup(React.createElement(SitesManagementSection, { isAdmin: true }));
  assert.match(html, /Cargando catálogo de sedes\.\.\./);
  assert.doesNotMatch(html, /sites-tab-count/);
  assert.doesNotMatch(html, /No se han registrado sedes/);
});

test('usuario no administrador: no renderiza la sección', () => {
  const html = renderToStaticMarkup(React.createElement(SitesManagementSection, { isAdmin: false }));
  assert.equal(html, '');
});
