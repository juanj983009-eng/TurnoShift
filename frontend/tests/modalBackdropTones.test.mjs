/**
 * TurnoShift — Verificación de variantes de tono en ModalBackdrop y ModalDialog.css
 */

import test, { after } from 'node:test';
import assert from 'node:assert/strict';
import React from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import esbuild from 'esbuild';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';
import { readFileSync, unlinkSync, existsSync } from 'node:fs';

const __filename = fileURLToPath(import.meta.url);
const __dirname = dirname(__filename);

const tempOutputPath = resolve(__dirname, './.tmp_ModalBackdrop.mjs');

const cssShim = {
  name: 'css-shim',
  setup(build) {
    build.onResolve({ filter: /\.css$/ }, args => ({ path: args.path, namespace: 'css-shim' }));
    build.onLoad({ filter: /.*/, namespace: 'css-shim' }, () => ({ contents: '' }));
  }
};

await esbuild.build({
  entryPoints: [resolve(__dirname, '../src/components/common/ModalBackdrop.tsx')],
  bundle: true,
  outfile: tempOutputPath,
  format: 'esm',
  packages: 'external',
  plugins: [cssShim]
});

// Shim react-dom createPortal para renderToStaticMarkup
const origModule = await import('./.tmp_ModalBackdrop.mjs');

after(() => {
  if (existsSync(tempOutputPath)) {
    try {
      unlinkSync(tempOutputPath);
    } catch {}
  }
});

test('ModalDialog.css centraliza los 5 tonos radiales y sus cabeceras', () => {
  const css = readFileSync(resolve(__dirname, '../src/components/common/ModalDialog.css'), 'utf8');
  for (const tone of ['violet', 'blue', 'teal', 'amber', 'coral']) {
    assert.match(css, new RegExp(`\\[data-modal-tone='${tone}'\\]`));
  }
  assert.match(css, /radial-gradient\(\s*circle at 8% 12%/);
  assert.match(css, /focus-visible/);
});

test('ModalBackdrop exporta el componente compartido', () => {
  assert.equal(typeof origModule.ModalBackdrop, 'function');
});
