/**
 * TurnoShift — Import Errors Table (Fase 5 - Documento 33)
 * Presentación tabular de errores de validación por fila física en importación Excel.
 * Contrato del backend: { row, column, code, detail }
 */

import type { ImportRowError } from '../../types/employee';

export interface ImportErrorsTableProps {
  readonly errors: readonly ImportRowError[];
  readonly totalErrorsCount: number;
  readonly hasMoreErrors: boolean;
}

export function ImportErrorsTable({ errors, totalErrorsCount, hasMoreErrors }: ImportErrorsTableProps) {
  if (!errors || errors.length === 0) return null;

  return (
    <div className="import-errors-container" role="region" aria-label="Errores detectados en el archivo">
      <div className="import-errors-header">
        <span className="import-errors-title">
          Inconsistencias detectadas ({totalErrorsCount} {totalErrorsCount === 1 ? 'error' : 'errores'})
        </span>
        {hasMoreErrors && (
          <span className="import-errors-truncated-badge">
            Mostrando los primeros 50 errores
          </span>
        )}
      </div>

      {hasMoreErrors && (
        <div className="import-errors-warning" role="note">
          Existen más inconsistencias en el resto del archivo. Corrige los errores listados a continuación
          y valida el resto de filas antes de reintentar.
        </div>
      )}

      <div className="import-errors-table-wrapper">
        <table className="import-errors-table">
          <thead>
            <tr>
              <th scope="col" style={{ width: '70px' }}>Fila</th>
              <th scope="col" style={{ width: '130px' }}>Columna</th>
              <th scope="col">Motivo de rechazo</th>
            </tr>
          </thead>
          <tbody>
            {errors.map((err, idx) => (
              <tr key={idx}>
                <td className="import-errors-cell-row">
                  <strong>{err.row}</strong>
                </td>
                <td className="import-errors-cell-field">
                  {err.column ? <code>{err.column}</code> : <span className="text-muted">—</span>}
                </td>
                <td className="import-errors-cell-msg">
                  <span className="import-error-code-badge">{err.code}</span>
                  <span className="import-error-text">{err.detail}</span>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  );
}
