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
const tempOutputPath = resolve(__dirname, './.tmp_SearchableSelect.mjs');

const cssShim = {
  name: 'css-shim',
  setup(build) {
    build.onResolve({ filter: /\.css$/ }, (args) => ({ path: args.path, namespace: 'css-shim' }));
    build.onLoad({ filter: /.*/, namespace: 'css-shim' }, () => ({ contents: '' }));
  }
};

await esbuild.build({
  stdin: {
    contents: `export { SearchableSelect } from './src/components/common/SearchableSelect.tsx';`,
    resolveDir: resolve(__dirname, '..'),
    loader: 'tsx'
  },
  bundle: true,
  outfile: tempOutputPath,
  format: 'esm',
  packages: 'external',
  plugins: [cssShim]
});

const { SearchableSelect } = await import('./.tmp_SearchableSelect.mjs');

after(() => {
  if (existsSync(tempOutputPath)) {
    try {
      unlinkSync(tempOutputPath);
    } catch {}
  }
});

const sampleItems = [
  { id: 'sup-1', name: 'Carlos Mendoza', meta: 'carlos.mendoza@turnoshift.local' },
  { id: 'sup-2', name: 'Lucía Paredes', meta: 'lucia.paredes@turnoshift.local' }
];

test('sin selección renderiza un único combobox de búsqueda', () => {
  const html = renderToStaticMarkup(
    React.createElement(SearchableSelect, {
      id: 'sup-picker',
      label: 'Supervisor',
      items: sampleItems,
      selectedId: '',
      getId: (item) => item.id,
      getLabel: (item) => item.name,
      getMeta: (item) => item.meta,
      placeholder: 'Buscar por nombre o correo...',
      emptyCatalogText: 'Sin supervisores',
      listboxLabel: 'Supervisores',
      onSelect: () => {}
    })
  );

  assert.match(html, /role="combobox"/);
  assert.match(html, /placeholder="Buscar por nombre o correo\.\.\."/);
  assert.doesNotMatch(html, />Cambiar</);
});

test('con selección muestra claramente la persona elegida y botón Cambiar', () => {
  const html = renderToStaticMarkup(
    React.createElement(SearchableSelect, {
      id: 'emp-picker',
      label: 'Colaborador',
      items: sampleItems,
      selectedId: 'sup-2',
      getId: (item) => item.id,
      getLabel: (item) => item.name,
      getMeta: (item) => item.meta,
      placeholder: 'Buscar por nombre o código...',
      emptyCatalogText: 'Sin colaboradores',
      listboxLabel: 'Colaboradores',
      onSelect: () => {}
    })
  );

  assert.match(html, /Lucía Paredes/);
  assert.match(html, /lucia\.paredes@turnoshift\.local/);
  assert.match(html, />Cambiar</);
  assert.doesNotMatch(html, /role="combobox"/);
});
