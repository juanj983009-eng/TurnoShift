/**
 * TurnoShift — Verificación de estados de origen en CreateDraftModal
 */

import test, { after } from 'node:test';
import assert from 'node:assert/strict';
import esbuild from 'esbuild';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';
import { unlinkSync, existsSync } from 'node:fs';

const __filename = fileURLToPath(import.meta.url);
const __dirname = dirname(__filename);
const tempOutputPath = resolve(__dirname, './.tmp_CreateDraftModal.mjs');

const cssShim = {
  name: 'css-shim',
  setup(build) {
    build.onResolve({ filter: /\.css$/ }, args => ({ path: args.path, namespace: 'css-shim' }));
    build.onLoad({ filter: /.*/, namespace: 'css-shim' }, () => ({ contents: '' }));
  }
};

await esbuild.build({
  entryPoints: [resolve(__dirname, '../src/pages/planning/CreateDraftModal.tsx')],
  bundle: true,
  outfile: tempOutputPath,
  format: 'esm',
  packages: 'external',
  plugins: [cssShim]
});

const { getCreateDraftButtonDisabled } = await import('./.tmp_CreateDraftModal.mjs');

after(() => {
  if (existsSync(tempOutputPath)) {
    try {
      unlinkSync(tempOutputPath);
    } catch {}
  }
});

test('getCreateDraftButtonDisabled habilita con publicación vigente y deshabilita si semana anterior no existe', () => {
  assert.equal(
    getCreateDraftButtonDisabled({
      isSubmitting: false,
      draftOrigin: 'CURRENT_WEEK',
      currentPublication: { id: 'pub-23', publicationNumber: 23, assignmentCount: 8 },
      previousPublication: null,
      isLoadingPrev: false,
      isLoadingTemplates: false,
      templatesCount: 0,
      selectedTemplateId: ''
    }),
    false
  );

  assert.equal(
    getCreateDraftButtonDisabled({
      isSubmitting: false,
      draftOrigin: 'PREVIOUS_WEEK',
      currentPublication: null,
      previousPublication: null,
      isLoadingPrev: false,
      isLoadingTemplates: false,
      templatesCount: 0,
      selectedTemplateId: ''
    }),
    true
  );
});

test('getCreateDraftButtonDisabled mantiene deshabilitado hasta elegir una plantilla válida', () => {
  assert.equal(
    getCreateDraftButtonDisabled({
      isSubmitting: false,
      draftOrigin: 'TEMPLATE',
      currentPublication: null,
      previousPublication: null,
      isLoadingPrev: false,
      isLoadingTemplates: false,
      templatesCount: 2,
      selectedTemplateId: ''
    }),
    true
  );

  assert.equal(
    getCreateDraftButtonDisabled({
      isSubmitting: false,
      draftOrigin: 'TEMPLATE',
      currentPublication: null,
      previousPublication: null,
      isLoadingPrev: false,
      isLoadingTemplates: false,
      templatesCount: 2,
      selectedTemplateId: 'tpl-1'
    }),
    false
  );
});
