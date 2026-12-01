import { useState, useEffect, useRef, useCallback } from 'react';
import { createPortal } from 'react-dom';
import { vacationApi } from '../../api/vacationApi';
import { ApiProblemError } from '../../types/api';
import type { EmployeeResponse } from '../../types/employee';
import type {
  VacationBalanceResponse,
  VacationTransactionResponse,
  ManageVacationBalanceRequest
} from '../../types/vacation';
import {
  resolveIdempotencyKey,
  handleIdempotencyError,
  type IdempotentRequestState
} from '../../utils/absenceUtils';
import {
  getVacationTransactionBadge
} from '../../utils/vacationUtils';
import { formatDateReadable } from '../../utils/dateUtils';
import {
  IconClose,
  IconCalendar,
  IconRefresh,
  IconAlertTriangle,
  IconCheck,
  IconClock,
  IconLock,
  IconEdit,
  IconPlus
} from '../../components/common/Icons';
import '../../styles/catalog-dialog.css';
import './EmployeeVacationModal.css';
import { ModalBackdrop } from '../../components/common/ModalBackdrop';

interface EmployeeVacationModalProps {
  readonly isOpen: boolean;
  readonly onClose: () => void;
  readonly employee: EmployeeResponse | null;
  readonly isAdmin: boolean;
  readonly isSupervisor: boolean;
  readonly timeZone?: string;
}

type TabType = 'balance' | 'ledger';

export function EmployeeVacationModal({
  isOpen,
  onClose,
  employee,
  isAdmin,
  isSupervisor,
  timeZone = 'America/Bogota'
}: EmployeeVacationModalProps) {
  const currentYear = new Date().getFullYear();
  const [selectedYear, setSelectedYear] = useState<number>(currentYear);
  const [activeTab, setActiveTab] = useState<TabType>('balance');

  // Datos de balance
  const [balance, setBalance] = useState<VacationBalanceResponse | null>(null);
  const [isLoadingBalance, setIsLoadingBalance] = useState<boolean>(true);
  const [isNotConfigured, setIsNotConfigured] = useState<boolean>(false);
  const [balanceError, setBalanceError] = useState<string | null>(null);

  // Datos de transacciones
  const [transactions, setTransactions] = useState<VacationTransactionResponse[]>([]);
  const [isLoadingTransactions, setIsLoadingTransactions] = useState<boolean>(false);
  const [transactionsError, setTransactionsError] = useState<string | null>(null);

  // Formulario de mutación (Asignar / Ajustar)
  const [isFormOpen, setIsFormOpen] = useState<boolean>(false);
  const [formDays, setFormDays] = useState<string>('');
  const [formReason, setFormReason] = useState<string>('');
  const [formNotes, setFormNotes] = useState<string>('');
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [submitError, setSubmitError] = useState<string | null>(null);
  const [successNotice, setSuccessNotice] = useState<string | null>(null);

  // Referencia para preservación de idempotencia ante fallos
  const pendingRef = useRef<IdempotentRequestState | null>(null);

  const availableYears = [currentYear - 1, currentYear, currentYear + 1, currentYear + 2];

  // Cargar saldo de vacaciones
  const fetchBalance = useCallback(async () => {
    if (!employee) return;
    setIsLoadingBalance(true);
    setBalanceError(null);
    setIsNotConfigured(false);

    try {
      const data = await vacationApi.getEmployeeVacationBalance(employee.id, selectedYear);
      setBalance(data);
      setIsNotConfigured(false);
    } catch (err) {
      if (err instanceof ApiProblemError) {
        if (err.status === 404 || err.code === 'VACATION_BALANCE_NOT_FOUND') {
          setIsNotConfigured(true);
          setBalance(null);
        } else if (err.status === 403 || err.code === 'ACCESS_DENIED') {
          setBalanceError('No tienes autorización para consultar saldos de colaboradores fuera de tus sedes asignadas.');
          setBalance(null);
        } else {
          setBalanceError(err.detail || `Error (${err.code}): No se pudo cargar el saldo.`);
          setBalance(null);
        }
      } else {
        setBalanceError('Error de conexión al cargar el saldo de vacaciones.');
        setBalance(null);
      }
    } finally {
      setIsLoadingBalance(false);
    }
  }, [employee, selectedYear]);

  // Cargar historial de transacciones (Ledger)
  const fetchTransactions = useCallback(async () => {
    if (!employee) return;
    setIsLoadingTransactions(true);
    setTransactionsError(null);

    try {
      const txs = await vacationApi.getEmployeeVacationTransactions(employee.id, selectedYear);
      setTransactions(txs);
    } catch (err) {
      if (err instanceof ApiProblemError) {
        if (err.status === 403 || err.code === 'ACCESS_DENIED') {
          setTransactionsError('No tienes autorización para consultar el historial en esta sede.');
        } else {
          setTransactionsError(err.detail || `Error (${err.code}): No se pudo cargar el historial.`);
        }
      } else {
        setTransactionsError('Error de conexión al cargar el historial de movimientos.');
      }
    } finally {
      setIsLoadingTransactions(false);
    }
  }, [employee, selectedYear]);

  // Reset y carga al abrir o cambiar de año
  useEffect(() => {
    if (isOpen && employee) {
      fetchBalance();
      if (activeTab === 'ledger') {
        fetchTransactions();
      }
      setIsFormOpen(false);
      setSubmitError(null);
      setSuccessNotice(null);
      pendingRef.current = null;
    }
  }, [isOpen, employee, selectedYear, fetchBalance, fetchTransactions, activeTab]);

  // Manejar tecla Escape
  useEffect(() => {
    if (!isOpen) return;

    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !isSubmitting) {
        onClose();
      }
    };

    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [isOpen, isSubmitting, onClose]);

  if (!isOpen || !employee) return null;

  // Abrir formulario para asignar o ajustar
  const handleOpenForm = () => {
    setSubmitError(null);
    setSuccessNotice(null);
    if (isNotConfigured) {
      // Modo Asignación Inicial
      setFormDays('30');
      setFormReason('Asignación inicial de vacaciones');
      setFormNotes('');
    } else if (balance) {
      // Modo Ajuste Administrativo
      setFormDays(balance.totalDaysAllocated.toString());
      setFormReason('');
      setFormNotes(balance.notes || '');
    }
    setIsFormOpen(true);
  };

  // Enviar mutación con preservación de idempotencia
  const handleSubmitForm = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!isAdmin || isSubmitting) return;

    setSubmitError(null);
    setSuccessNotice(null);

    const parsedDays = parseFloat(formDays);
    if (isNaN(parsedDays) || parsedDays < 0) {
      setSubmitError('El número de días debe ser un valor numérico positivo.');
      return;
    }

    if (!isNotConfigured && (!formReason || !formReason.trim())) {
      setSubmitError('El motivo del ajuste administrativo es obligatorio.');
      return;
    }

    if (balance && !isNotConfigured) {
      const minimumAllowed = balance.daysUsed + balance.daysPendingApproval;
      if (parsedDays < minimumAllowed) {
        setSubmitError(
          `El nuevo total no puede ser inferior a los días ya cargados o reservados (${minimumAllowed.toFixed(1)} días).`
        );
        return;
      }
    }

    const isAssign = isNotConfigured;
    const requestPayload: ManageVacationBalanceRequest = {
      action: isAssign ? 'ASSIGN' : 'ADJUST',
      periodYear: selectedYear,
      totalDays: parsedDays,
      reason: formReason.trim() || undefined,
      notes: formNotes.trim() || undefined
    };

    const signature = JSON.stringify({
      employeeId: employee.id,
      year: selectedYear,
      payload: requestPayload
    });

    const { state, key } = resolveIdempotencyKey(pendingRef.current, signature);
    pendingRef.current = state;

    setIsSubmitting(true);

    try {
      const updated = await vacationApi.manageEmployeeVacationBalance(employee.id, requestPayload, key);
      pendingRef.current = null;
      setBalance(updated);
      setIsNotConfigured(false);
      setIsFormOpen(false);
      setSuccessNotice(
        isAssign
          ? `Bolsa anual ${selectedYear} asignada exitosamente con ${parsedDays.toFixed(1)} días.`
          : `Saldo anual ${selectedYear} ajustado exitosamente a ${parsedDays.toFixed(1)} días.`
      );
      // Refrescar también el ledger
      fetchTransactions();
    } catch (err) {
      pendingRef.current = handleIdempotencyError(pendingRef.current, err);
      if (err instanceof ApiProblemError) {
        setSubmitError(err.detail || `Error (${err.code}): No se pudo guardar la operación.`);
      } else {
        setSubmitError('Error de conexión al procesar la operación. Puedes reintentar con seguridad.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  return createPortal(
    <ModalBackdrop tone="violet"
      className="modal-backdrop"
      onClick={(e) => {
        if (e.target === e.currentTarget && !isSubmitting) {
          onClose();
        }
      }}
      role="presentation"
    >
      <div
        className="modal-card catalog-dialog catalog-dialog--lg employee-vacation-dialog"
        onClick={(e) => e.stopPropagation()}
        role="dialog"
        aria-modal="true"
        aria-labelledby="employee-vacation-title"
      >
        {/* Cabecera del Modal */}
        <div className="catalog-dialog__header">
          <div className="catalog-dialog__header-title">
            <span className="catalog-dialog__icon" aria-hidden="true" style={{ background: '#eff6ff', color: '#2563eb' }}>
              <IconCalendar size={20} />
            </span>
            <div style={{ flex: 1, minWidth: 0 }}>
              <h2 id="employee-vacation-title" style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
                <span>Vacaciones: {employee.displayName}</span>
                <span className="badge-neutral" style={{ fontSize: '11px', fontWeight: 600 }}>{employee.code}</span>
              </h2>
              <p style={{ margin: 0, fontSize: 11, color: 'var(--muted)', lineHeight: 1.4 }}>
                Consulta de saldo anual, asignación, ajuste administrativo e historial del libro mayor.
              </p>
            </div>
          </div>
          <button
            type="button"
            className="catalog-dialog__close-btn modal-close-btn"
            onClick={onClose}
            disabled={isSubmitting}
            aria-label="Cerrar modal"
          >
            <IconClose size={18} />
          </button>
        </div>

        {/* Barra Superior: Selector de Año y Pestañas */}
        <div className="employee-vacation__toolbar">
          <div className="employee-vacation__year-group" role="group" aria-label="Seleccionar período anual">
            <span style={{ fontSize: '12px', fontWeight: 600, color: '#475569' }}>Año:</span>
            <div className="vacation-widget__year-selector">
              {availableYears.map((y) => (
                <button
                  key={y}
                  type="button"
                  className={`vacation-widget__year-btn ${selectedYear === y ? 'vacation-widget__year-btn--active' : ''}`}
                  onClick={() => setSelectedYear(y)}
                  disabled={isSubmitting}
                  aria-pressed={selectedYear === y}
                >
                  {y}
                </button>
              ))}
            </div>
          </div>

          <div className="employee-vacation__tabs" role="tablist">
            <button
              type="button"
              role="tab"
              aria-selected={activeTab === 'balance'}
              className={`employee-vacation__tab ${activeTab === 'balance' ? 'employee-vacation__tab--active' : ''}`}
              onClick={() => setActiveTab('balance')}
            >
              Saldo de Vacaciones
            </button>
            <button
              type="button"
              role="tab"
              aria-selected={activeTab === 'ledger'}
              className={`employee-vacation__tab ${activeTab === 'ledger' ? 'employee-vacation__tab--active' : ''}`}
              onClick={() => {
                setActiveTab('ledger');
                fetchTransactions();
              }}
            >
              Historial de Movimientos ({transactions.length})
            </button>
          </div>
        </div>

        {/* Notificaciones y Avisos de Éxito */}
        {successNotice && (
          <div className="alert-banner alert-banner--success" role="status" style={{ margin: 'var(--space-3) var(--space-5) 0' }}>
            <IconCheck size={16} />
            <span>{successNotice}</span>
          </div>
        )}

        {/* ── PESTAÑA 1: SALDO DE VACACIONES ───────────────────────────────── */}
        {activeTab === 'balance' && (
          <div className="employee-vacation__body">
            {isLoadingBalance ? (
              <div className="vacation-widget__loading">
                <IconRefresh size={18} className="vacation-btn__spinner--active" />
                <span>Consultando bolsa del año {selectedYear}...</span>
              </div>
            ) : balanceError ? (
              <div className="vacation-widget__error" role="alert">
                <IconAlertTriangle size={18} />
                <div className="vacation-widget__error-content">
                  <p className="vacation-widget__error-text">{balanceError}</p>
                  <button type="button" className="vacation-widget__retry-btn" onClick={fetchBalance}>
                    Reintentar consulta
                  </button>
                </div>
              </div>
            ) : isNotConfigured ? (
              <div className="employee-vacation__not-configured">
                <div style={{ display: 'flex', alignItems: 'center', gap: '8px', marginBottom: '8px' }}>
                  <span className="vacation-widget__badge vacation-widget__badge--warning">Bolsa no configurada</span>
                  <span style={{ fontSize: '12px', color: '#64748b' }}>Período {selectedYear}</span>
                </div>
                <p style={{ margin: '0 0 12px 0', fontSize: '13px', color: '#475569', lineHeight: 1.5 }}>
                  Este colaborador no cuenta con una bolsa de vacaciones asignada para el año <strong>{selectedYear}</strong>.
                  {isAdmin
                    ? ' Como administrador, puedes registrar la asignación inicial de días para habilitar sus solicitudes en este período.'
                    : ' Como supervisor, tienes acceso de solo lectura dentro de tus sedes autorizadas; solicita al administrador la asignación inicial.'}
                </p>

                {isAdmin && !isFormOpen && (
                  <button
                    type="button"
                    className="btn btn--primary"
                    onClick={handleOpenForm}
                    style={{ display: 'inline-flex', alignItems: 'center', gap: '6px', fontSize: '12.5px' }}
                  >
                    <IconPlus size={14} />
                    <span>Asignar bolsa inicial</span>
                  </button>
                )}
              </div>
            ) : balance ? (
              <div className="employee-vacation__configured">
                {/* Métricas del Saldo */}
                <div className="vacation-widget__metrics-grid">
                  <div className="vacation-metric-card vacation-metric-card--highlight">
                    <span className="vacation-metric-card__label">Días Disponibles</span>
                    <div className="vacation-metric-card__value-row">
                      <span className="vacation-metric-card__value">{balance.availableDays.toFixed(1)}</span>
                      <span className="vacation-metric-card__unit">días</span>
                    </div>
                    <span className="vacation-metric-card__hint">
                      {balance.availableDays > 0 ? (
                        <span className="vacation-metric-status--ok">
                          <IconCheck size={12} /> Libre para solicitar
                        </span>
                      ) : (
                        <span className="vacation-metric-status--zero">Saldo agotado</span>
                      )}
                    </span>
                  </div>

                  <div className="vacation-metric-card">
                    <span className="vacation-metric-card__label">Total Asignado</span>
                    <div className="vacation-metric-card__value-row">
                      <span className="vacation-metric-card__value">{balance.totalDaysAllocated.toFixed(1)}</span>
                      <span className="vacation-metric-card__unit">días</span>
                    </div>
                    <span className="vacation-metric-card__hint">Período {selectedYear}</span>
                  </div>

                  <div className="vacation-metric-card">
                    <span className="vacation-metric-card__label">Cargados (Aprobados)</span>
                    <div className="vacation-metric-card__value-row">
                      <span className="vacation-metric-card__value">{balance.daysUsed.toFixed(1)}</span>
                      <span className="vacation-metric-card__unit">días</span>
                    </div>
                    <span className="vacation-metric-card__hint">Descontados por aprobación</span>
                  </div>

                  <div className="vacation-metric-card">
                    <span className="vacation-metric-card__label">Reservados (Pendientes)</span>
                    <div className="vacation-metric-card__value-row">
                      <span className="vacation-metric-card__value">{balance.daysPendingApproval.toFixed(1)}</span>
                      <span className="vacation-metric-card__unit">días</span>
                    </div>
                    <span className="vacation-metric-card__hint">
                      {balance.daysPendingApproval > 0 ? (
                        <span className="vacation-metric-status--pending">
                          <IconClock size={12} /> En solicitudes pendientes
                        </span>
                      ) : (
                        'Sin reservas activas'
                      )}
                    </span>
                  </div>
                </div>

                {/* Acciones de administración vs supervisión */}
                <div style={{ marginTop: 'var(--space-4)', display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                  {isAdmin && !isFormOpen && (
                    <button
                      type="button"
                      className="btn btn--secondary"
                      onClick={handleOpenForm}
                      style={{ display: 'inline-flex', alignItems: 'center', gap: '6px', fontSize: '12.5px' }}
                    >
                      <IconEdit size={14} />
                      <span>Ajustar saldo total asignado</span>
                    </button>
                  )}

                  {isSupervisor && (
                    <span style={{ fontSize: '11.5px', color: '#64748b', display: 'inline-flex', alignItems: 'center', gap: '5px' }}>
                      <IconLock size={12} />
                      Modo lectura de supervisor (alcance limitado a sedes autorizadas).
                    </span>
                  )}
                </div>
              </div>
            ) : null}

            {/* Formulario de Asignación / Ajuste (Solo Administrador) */}
            {isAdmin && isFormOpen && (
              <form onSubmit={handleSubmitForm} className="employee-vacation__mutation-form">
                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '10px' }}>
                  <h3 style={{ margin: 0, fontSize: '13.5px', fontWeight: 600, color: '#1e293b' }}>
                    {isNotConfigured ? `Asignar Bolsa Inicial (${selectedYear})` : `Ajuste Administrativo de Saldo (${selectedYear})`}
                  </h3>
                  <button
                    type="button"
                    style={{ background: 'transparent', border: 'none', cursor: 'pointer', color: '#64748b' }}
                    onClick={() => setIsFormOpen(false)}
                    aria-label="Cerrar formulario"
                  >
                    <IconClose size={14} />
                  </button>
                </div>

                {submitError && (
                  <div className="alert-banner alert-banner--error" role="alert" style={{ marginBottom: '10px' }}>
                    <IconAlertTriangle size={15} />
                    <span>{submitError}</span>
                  </div>
                )}

                <div style={{ display: 'grid', gridTemplateColumns: '1fr 2fr', gap: 'var(--space-3)' }}>
                  <div className="form-group">
                    <label htmlFor="form-vacation-days" className="form-label">
                      {isNotConfigured ? 'Días a asignar' : 'Nuevo total asignado'} <span className="form-required">*</span>
                    </label>
                    <input
                      id="form-vacation-days"
                      type="number"
                      step="0.5"
                      min={balance ? balance.daysUsed + balance.daysPendingApproval : 0}
                      className="form-input"
                      value={formDays}
                      onChange={(e) => setFormDays(e.target.value)}
                      disabled={isSubmitting}
                      required
                    />
                    {balance && (
                      <span style={{ fontSize: '10.5px', color: '#64748b', marginTop: '2px', display: 'block' }}>
                        Mínimo permitido: {(balance.daysUsed + balance.daysPendingApproval).toFixed(1)} d (cargados + reservados)
                      </span>
                    )}
                  </div>

                  <div className="form-group">
                    <label htmlFor="form-vacation-reason" className="form-label">
                      Motivo del movimiento {!isNotConfigured && <span className="form-required">*</span>}
                    </label>
                    <input
                      id="form-vacation-reason"
                      type="text"
                      className="form-input"
                      placeholder={isNotConfigured ? 'Ej. Asignación contractual inicial' : 'Ej. Reconocimiento de días por antigüedad'}
                      value={formReason}
                      onChange={(e) => setFormReason(e.target.value)}
                      disabled={isSubmitting}
                      required={!isNotConfigured}
                    />
                  </div>
                </div>

                <div className="form-group">
                  <label htmlFor="form-vacation-notes" className="form-label">
                    Notas adicionales (opcional)
                  </label>
                  <input
                    id="form-vacation-notes"
                    type="text"
                    className="form-input"
                    placeholder="Detalles complementarios para el historial..."
                    value={formNotes}
                    onChange={(e) => setFormNotes(e.target.value)}
                    disabled={isSubmitting}
                  />
                </div>

                <div style={{ display: 'flex', justifyContent: 'flex-end', gap: '8px', marginTop: '10px' }}>
                  <button
                    type="button"
                    className="btn btn--secondary"
                    onClick={() => setIsFormOpen(false)}
                    disabled={isSubmitting}
                  >
                    Cancelar
                  </button>
                  <button
                    type="submit"
                    className="btn btn--primary"
                    disabled={isSubmitting}
                  >
                    {isSubmitting ? 'Guardando...' : isNotConfigured ? 'Confirmar asignación' : 'Aplicar ajuste'}
                  </button>
                </div>
              </form>
            )}
          </div>
        )}

        {/* ── PESTAÑA 2: HISTORIAL DEL LIBRO MAYOR (LEDGER) ───────────────── */}
        {activeTab === 'ledger' && (
          <div className="employee-vacation__body">
            {isLoadingTransactions ? (
              <div className="vacation-widget__loading">
                <IconRefresh size={18} className="vacation-btn__spinner--active" />
                <span>Cargando movimientos del libro mayor...</span>
              </div>
            ) : transactionsError ? (
              <div className="vacation-widget__error" role="alert">
                <IconAlertTriangle size={18} />
                <div className="vacation-widget__error-content">
                  <p className="vacation-widget__error-text">{transactionsError}</p>
                  <button type="button" className="vacation-widget__retry-btn" onClick={fetchTransactions}>
                    Reintentar
                  </button>
                </div>
              </div>
            ) : transactions.length === 0 ? (
              <div className="employee-vacation__empty-ledger">
                <span style={{ color: '#94a3b8', marginBottom: '6px', display: 'inline-flex' }}>
                  <IconClock size={24} />
                </span>
                <p style={{ margin: 0, fontWeight: 500, color: '#475569' }}>
                  Sin movimientos registrados para el año {selectedYear}
                </p>
                <p style={{ margin: '4px 0 0 0', fontSize: '11.5px', color: '#94a3b8' }}>
                  Las asignaciones, reservas y aprobaciones aparecerán registradas cronológicamente aquí.
                </p>
              </div>
            ) : (
              <div className="employee-vacation__table-container">
                <table className="employee-vacation__table" aria-label="Historial de movimientos de vacaciones">
                  <thead>
                    <tr>
                      <th scope="col">Fecha y Hora</th>
                      <th scope="col">Tipo de Movimiento</th>
                      <th scope="col" style={{ textAlign: 'right' }}>Importe</th>
                      <th scope="col" style={{ textAlign: 'right' }}>Asignados</th>
                      <th scope="col" style={{ textAlign: 'right' }}>Cargados</th>
                      <th scope="col" style={{ textAlign: 'right' }}>Reservados</th>
                      <th scope="col" style={{ textAlign: 'right' }}>Disponibles</th>
                      <th scope="col">Motivo / Notas</th>
                    </tr>
                  </thead>
                  <tbody>
                    {transactions.map((tx) => {
                      const badge = getVacationTransactionBadge(tx.transactionType);
                      const isPositive = tx.amount > 0;
                      return (
                        <tr key={tx.id}>
                          <td style={{ whiteSpace: 'nowrap', fontSize: '11px', color: '#475569' }}>
                            {formatDateReadable(tx.createdAt, timeZone)}
                          </td>
                          <td>
                            <span className={`vacation-badge ${badge.badgeClass}`}>
                              {badge.label}
                            </span>
                          </td>
                          <td style={{ textAlign: 'right', fontWeight: 600, fontSize: '12px' }}>
                            <span className={badge.deltaClass}>
                              {isPositive ? `+${tx.amount.toFixed(1)}` : `${tx.amount.toFixed(1)}`}
                            </span>
                          </td>
                          <td style={{ textAlign: 'right', fontSize: '11.5px', fontFeatureSettings: 'tnum' }}>
                            {tx.balanceAfterAllocated.toFixed(1)}
                          </td>
                          <td style={{ textAlign: 'right', fontSize: '11.5px', fontFeatureSettings: 'tnum' }}>
                            {tx.balanceAfterUsed.toFixed(1)}
                          </td>
                          <td style={{ textAlign: 'right', fontSize: '11.5px', fontFeatureSettings: 'tnum' }}>
                            {tx.balanceAfterPending.toFixed(1)}
                          </td>
                          <td style={{ textAlign: 'right', fontSize: '11.5px', fontWeight: 600, fontFeatureSettings: 'tnum', color: '#166534' }}>
                            {tx.balanceAfterAvailable.toFixed(1)}
                          </td>
                          <td style={{ fontSize: '11px', color: '#334155' }}>
                            {tx.notes ? `"${tx.notes}"` : '—'}
                          </td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              </div>
            )}
          </div>
        )}

        <div className="catalog-dialog__footer">
          <button
            type="button"
            className="btn btn--secondary"
            onClick={onClose}
            disabled={isSubmitting}
          >
            Cerrar
          </button>
        </div>
      </div>
    </ModalBackdrop>,
    document.body
  );
}
