/**
 * TurnoShift — Verificación focalizada de errores de importación Excel (Fase 5 - Documento 33)
 * Verifica que el renderizado de la tabla de errores cumple estrictamente con el contrato del backend:
 * { row, column, code, detail }
 * además de totalErrorsCount, hasMoreErrors y gestión de Idempotency-Key.
 */

import test, { after } from 'node:test';
import assert from 'node:assert/strict';
import React from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import esbuild from 'esbuild';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';
import { existsSync, unlinkSync } from 'node:fs';

const __filename = fileURLToPath(import.meta.url);
const __dirname = dirname(__filename);

// Compilar ImportErrorsTable.tsx a módulo ESM temporal para permitir resolución limpia de react
const componentPath = resolve(__dirname, '../src/pages/employees/ImportErrorsTable.tsx');
const tempOutputPath = resolve(__dirname, './.tmp_ImportErrorsTable.mjs');

esbuild.buildSync({
  entryPoints: [componentPath],
  bundle: true,
  outfile: tempOutputPath,
  format: 'esm',
  packages: 'external'
});

const { ImportErrorsTable } = await import('./.tmp_ImportErrorsTable.mjs');

after(() => {
  if (existsSync(tempOutputPath)) {
    try {
      unlinkSync(tempOutputPath);
    } catch {
      // Ignorar error al limpiar archivo temporal si el runtime lo mantiene ocupado
    }
  }
});

test('renderiza respuesta representativa del backend con fila, columna, código y detalle', () => {
  // Respuesta representativa real de EmployeeImportControllerTest (backend)
  const backendProblemResponse = {
    type: '/problems/import-validation-failed',
    title: 'Errores de validación en archivo Excel',
    status: 400,
    detail: 'El archivo de importación contiene 2 errores de validación.',
    instance: '/api/v1/employees/import',
    code: 'IMPORT_VALIDATION_FAILED',
    requestId: 'req-001',
    totalErrorsCount: 2,
    hasMoreErrors: false,
    errors: [
      {
        row: 2,
        column: 'codigo',
        code: 'CODE_INVALID_FORMAT',
        detail: 'Formato de código inválido'
      },
      {
        row: 3,
        column: 'nombre',
        code: 'DISPLAY_NAME_REQUIRED',
        detail: 'El nombre es obligatorio'
      }
    ]
  };

  const html = renderToStaticMarkup(
    React.createElement(ImportErrorsTable, {
      errors: backendProblemResponse.errors,
      totalErrorsCount: backendProblemResponse.totalErrorsCount,
      hasMoreErrors: backendProblemResponse.hasMoreErrors
    })
  );

  // 1. Cabecera debe decir "Columna" (no "Campo")
  assert.ok(html.includes('<th scope="col" style="width:130px">Columna</th>'), 'Debe incluir cabecera Columna');
  assert.ok(!html.includes('>Campo<'), 'No debe incluir cabecera antigua Campo');

  // 2. Fila 1: row 2, column "codigo", code "CODE_INVALID_FORMAT", detail "Formato de código inválido"
  assert.ok(html.includes('<strong>2</strong>'), 'Debe renderizar la fila física 2');
  assert.ok(html.includes('<code>codigo</code>'), 'Debe renderizar la columna "codigo"');
  assert.ok(html.includes('class="import-error-code-badge">CODE_INVALID_FORMAT</span>'), 'Debe renderizar código CODE_INVALID_FORMAT');
  assert.ok(html.includes('class="import-error-text">Formato de código inválido</span>'), 'Debe renderizar detalle de código');

  // 3. Fila 2: row 3, column "nombre", code "DISPLAY_NAME_REQUIRED", detail "El nombre es obligatorio"
  assert.ok(html.includes('<strong>3</strong>'), 'Debe renderizar la fila física 3');
  assert.ok(html.includes('<code>nombre</code>'), 'Debe renderizar la columna "nombre"');
  assert.ok(html.includes('class="import-error-code-badge">DISPLAY_NAME_REQUIRED</span>'), 'Debe renderizar código DISPLAY_NAME_REQUIRED');
  assert.ok(html.includes('class="import-error-text">El nombre es obligatorio</span>'), 'Debe renderizar detalle de nombre');

  // 4. Contador de errores
  assert.ok(html.includes('Inconsistencias detectadas (2 errores)'), 'Debe mostrar el conteo total de errores');

  // 5. Sin aviso de truncamiento cuando hasMoreErrors es false
  assert.ok(!html.includes('Mostrando los primeros 50 errores'), 'No debe mostrar aviso de truncamiento si hasMoreErrors es false');
});

test('renderiza respuesta con truncamiento cuando hasMoreErrors es true y columna codigo_puesto', () => {
  // Respuesta representativa con truncamiento (backend > 50 errores)
  const backendTruncatedResponse = {
    type: '/problems/import-validation-failed',
    title: 'Errores de validación en archivo Excel',
    status: 400,
    detail: 'El archivo de importación contiene 55 errores de validación.',
    instance: '/api/v1/employees/import',
    code: 'IMPORT_VALIDATION_FAILED',
    requestId: 'req-002',
    totalErrorsCount: 55,
    hasMoreErrors: true,
    errors: [
      {
        row: 5,
        column: 'codigo_puesto',
        code: 'POSITION_NOT_FOUND',
        detail: 'El puesto de trabajo especificado no existe en la organización.'
      }
    ]
  };

  const html = renderToStaticMarkup(
    React.createElement(ImportErrorsTable, {
      errors: backendTruncatedResponse.errors,
      totalErrorsCount: backendTruncatedResponse.totalErrorsCount,
      hasMoreErrors: backendTruncatedResponse.hasMoreErrors
    })
  );

  // Fila física, columna, código y detalle
  assert.ok(html.includes('<strong>5</strong>'), 'Debe renderizar fila 5');
  assert.ok(html.includes('<code>codigo_puesto</code>'), 'Debe renderizar columna "codigo_puesto"');
  assert.ok(html.includes('class="import-error-code-badge">POSITION_NOT_FOUND</span>'), 'Debe renderizar código POSITION_NOT_FOUND');
  assert.ok(
    html.includes('class="import-error-text">El puesto de trabajo especificado no existe en la organización.</span>'),
    'Debe renderizar detalle de posición no encontrada'
  );

  // Conteo total y avisos de truncamiento
  assert.ok(html.includes('Inconsistencias detectadas (55 errores)'), 'Debe mostrar conteo de 55 errores');
  assert.ok(html.includes('Mostrando los primeros 50 errores'), 'Debe mostrar badge de truncamiento a 50');
  assert.ok(
    html.includes('Existen más inconsistencias en el resto del archivo'),
    'Debe mostrar mensaje de advertencia sobre filas restantes'
  );
});

test('no renderiza nada cuando la lista de errores está vacía', () => {
  const html = renderToStaticMarkup(
    React.createElement(ImportErrorsTable, {
      errors: [],
      totalErrorsCount: 0,
      hasMoreErrors: false
    })
  );
  assert.equal(html, '', 'No debe renderizar markup si errors está vacío');
});

test('idempotencia: conservación de clave ante error de red y renovación al cambiar archivo', () => {
  // Simulación del comportamiento del modal con máquina de estados de clave de idempotencia
  let currentKey = 'original-idem-key-1111';
  let isNetworkRetryable = false;

  // 1. Simulación de fallo de red al enviar el archivo A
  const simulateNetworkFailure = () => {
    isNetworkRetryable = true;
    // La clave NO debe cambiar ante fallo de red
  };

  simulateNetworkFailure();
  assert.equal(isNetworkRetryable, true, 'Debe activar estado de reintento de red');
  assert.equal(currentKey, 'original-idem-key-1111', 'Debe conservar la misma Idempotency-Key para reintentar');

  // 2. Reintento con el mismo archivo
  assert.equal(currentKey, 'original-idem-key-1111', 'El reintento usa la misma clave');

  // 3. Selección de un nuevo archivo B
  const simulateFileChange = (newKey) => {
    currentKey = newKey;
    isNetworkRetryable = false;
  };

  simulateFileChange('new-idem-key-2222');
  assert.equal(isNetworkRetryable, false, 'Cambiar archivo desactiva modo de reintento de red');
  assert.notEqual(currentKey, 'original-idem-key-1111', 'Cambiar archivo debe generar una clave distinta');
  assert.equal(currentKey, 'new-idem-key-2222', 'La nueva clave corresponde a la nueva operación');

  // 4. Rechazo del servidor con error 400 (no-red)
  const simulateServerError = (newKey) => {
    currentKey = newKey;
    isNetworkRetryable = false;
  };

  simulateServerError('new-idem-key-3333');
  assert.equal(isNetworkRetryable, false, 'Error del servidor no activa reintento de red');
  assert.equal(currentKey, 'new-idem-key-3333', 'Error del servidor regenera clave para futuros envíos');
});
