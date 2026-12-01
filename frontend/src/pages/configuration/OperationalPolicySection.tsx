/**
 * TurnoShift — Operational Policy Section (HU-06 / I2.3)
 * Gestión de políticas operativas de descanso mínimo y carga semanal.
 * Previsualización con huella canónica, concurrencia optimista e idempotencia.
 */

import { useState, useEffect, useRef, type FormEvent } from 'react';
import { policyApi } from '../../api/policyApi';
import { generateIdempotencyKey } from '../../utils/idempotency';
import { ApiProblemError } from '../../types/api';
import type { PolicyResponse, PolicyPreviewResponse } from '../../types/policy';
import {
  IconSliders,
  IconClock,
  IconLock,
  IconCheck,
  IconAlertTriangle,
  IconRefresh,
  IconHistory,
  IconChevronDown
} from '../../components/common/Icons';
import './OperationalPolicy.css';

export function formatMinutes(minutes: number): string {
  if (isNaN(minutes) || minutes <= 0) return '0 min';
  const hours = Math.floor(minutes / 60);
  const remaining = minutes % 60;
  if (hours === 0) return `${remaining} min`;
  if (remaining === 0) return `${hours} h`;
  return `${hours} h ${remaining.toString().padStart(2, '0')} min`;
}

export function formatDate(isoString: string): string {
  try {
    const d = new Date(isoString);
    return d.toLocaleDateString('es-ES', {
      day: 'numeric',
      month: 'short',
      year: 'numeric',
      hour: '2-digit',
      minute: '2-digit'
    });
  } catch {
    return isoString;
  }
}

interface OperationalPolicySectionProps {
  isAdmin: boolean;
}

interface PendingActivationIntent {
  key: string;
  rest: number;
  warning: number;
  reason: string;
  fingerprint: string;
}

export default function OperationalPolicySection({ isAdmin }: OperationalPolicySectionProps) {
  // ── Carga de Datos ────────────────────────────────────────────────────────
  const [currentPolicy, setCurrentPolicy] = useState<PolicyResponse | null>(null);
  const [history, setHistory] = useState<readonly PolicyResponse[]>([]);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [loadError, setLoadError] = useState<ApiProblemError | null>(null);

  // ── Campos de Edición / Propuesta ─────────────────────────────────────────
  const [proposedRest, setProposedRest] = useState<string>('660');
  const [proposedWarning, setProposedWarning] = useState<string>('2400');
  const [restInputError, setRestInputError] = useState<string | null>(null);
  const [warningInputError, setWarningInputError] = useState<string | null>(null);

  // ── Previsualización ──────────────────────────────────────────────────────
  const [isPreviewing, setIsPreviewing] = useState<boolean>(false);
  const [previewResult, setPreviewResult] = useState<PolicyPreviewResponse | null>(null);
  const [previewError, setPreviewError] = useState<string | null>(null);

  // ── Activación ────────────────────────────────────────────────────────────
  const [reason, setReason] = useState<string>('');
  const [reasonError, setReasonError] = useState<string | null>(null);
  const [isActivating, setIsActivating] = useState<boolean>(false);
  const [activationError, setActivationError] = useState<string | null>(null);
  const [successMessage, setSuccessMessage] = useState<string | null>(null);
  const [conflictMessage, setConflictMessage] = useState<string | null>(null);

  // ── Historial Desplegable ─────────────────────────────────────────────────
  const [isProposalOpen, setIsProposalOpen] = useState(false);
  const [isHistoryOpen, setIsHistoryOpen] = useState<boolean>(false);
  const [expandedHistoryIds, setExpandedHistoryIds] = useState<Set<string>>(() => new Set());

  const toggleHistoryItem = (id: string) => {
    setExpandedHistoryIds((prev) => {
      const next = new Set(prev);
      if (next.has(id)) {
        next.delete(id);
      } else {
        next.add(id);
      }
      return next;
    });
  };

  const sortedHistory = [...history].sort((a, b) => b.versionNumber - a.versionNumber);

  // ── Intención de Idempotencia para Activación ──────────────────────────────
  const pendingIntent = useRef<PendingActivationIntent | null>(null);

  // Carga inicial y recarga
  const loadPolicyData = async () => {
    setIsLoading(true);
    setLoadError(null);
    try {
      const [currentRes, historyRes] = await Promise.all([
        policyApi.getCurrentPolicy(),
        policyApi.getPolicyHistory()
      ]);
      const current = currentRes.policy;
      setCurrentPolicy(current);
      setHistory(historyRes.items);

      if (current) {
        setProposedRest(current.minimumRestMinutes.toString());
        setProposedWarning(current.weeklyWarningMinutes.toString());
      } else {
        // Valores recomendados base por defecto si la organización no tiene política previa
        setProposedRest('660');
        setProposedWarning('2400');
      }
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setLoadError(err);
      } else {
        setLoadError(
          new ApiProblemError({
            type: '/problems/unknown',
            title: 'Error de carga',
            status: 500,
            detail: 'No fue posible cargar la información de políticas operativas.'
          })
        );
      }
    } finally {
      setIsLoading(false);
    }
  };

  useEffect(() => {
    loadPolicyData();
  }, []);

  // ── Recarga ante Conflicto 409 ────────────────────────────────────────────
  const handleReload = async () => {
    setConflictMessage(null);
    setActivationError(null);
    setPreviewError(null);
    setPreviewResult(null);
    pendingIntent.current = null;
    await loadPolicyData();
  };

  // ── Validación de Campos de Propuesta ─────────────────────────────────────
  const validateInputs = (): { rest: number; warning: number } | null => {
    let isValid = true;
    setRestInputError(null);
    setWarningInputError(null);

    const trimmedRest = proposedRest.trim();
    if (trimmedRest.length === 0) {
      setRestInputError('El descanso mínimo es obligatorio.');
      isValid = false;
    } else if (!/^\d+$/.test(trimmedRest)) {
      setRestInputError('El descanso mínimo debe ser un número entero sin decimales.');
      isValid = false;
    } else {
      const rest = Number(trimmedRest);
      if (!Number.isSafeInteger(rest) || rest < 1 || rest > 1440) {
        setRestInputError('El descanso mínimo debe estar entre 1 y 1440 minutos (máximo 24 horas).');
        isValid = false;
      }
    }

    const trimmedWarning = proposedWarning.trim();
    if (trimmedWarning.length === 0) {
      setWarningInputError('La alerta semanal es obligatoria.');
      isValid = false;
    } else if (!/^\d+$/.test(trimmedWarning)) {
      setWarningInputError('La alerta semanal debe ser un número entero sin decimales.');
      isValid = false;
    } else {
      const warning = Number(trimmedWarning);
      if (!Number.isSafeInteger(warning) || warning < 1 || warning > 10080) {
        setWarningInputError('La alerta semanal debe estar entre 1 y 10080 minutos (máximo 7 días).');
        isValid = false;
      }
    }

    if (!isValid) return null;
    return { rest: Number(trimmedRest), warning: Number(trimmedWarning) };
  };

  // ── Previsualizar Propuesta ───────────────────────────────────────────────
  const handlePreview = async (e: FormEvent) => {
    e.preventDefault();
    if (!isAdmin || isPreviewing) return;

    const validated = validateInputs();
    if (!validated) return;

    setIsPreviewing(true);
    setPreviewError(null);
    setConflictMessage(null);
    setSuccessMessage(null);
    setActivationError(null);
    setPreviewResult(null);
    pendingIntent.current = null;

    try {
      const result = await policyApi.previewPolicyChange({
        expectedCurrentPolicyVersionId: currentPolicy?.id ?? null,
        minimumRestMinutes: validated.rest,
        weeklyWarningMinutes: validated.warning
      });
      setPreviewResult(result);
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        if (err.status === 409 || err.code === 'POLICY_CONCURRENT_MODIFICATION') {
          setConflictMessage(
            err.detail || 'La política operativa fue modificada concurrentemente por otra sesión. Recarga los datos para continuar.'
          );
        } else if (err.status === 503 || err.code === 'POLICY_OPERATION_BUSY') {
          setPreviewError(
            err.detail || 'El servicio de políticas está ocupado con otra operación. Intenta de nuevo en unos momentos.'
          );
        } else {
          setPreviewError(err.detail || err.title || 'Error al previsualizar la propuesta de cambio.');
        }
      } else {
        setPreviewError('Ocurrió un error inesperado al calcular la previsualización.');
      }
    } finally {
      setIsPreviewing(false);
    }
  };

  // ── Activar Nueva Versión de Política ─────────────────────────────────────
  const handleActivate = async (e: FormEvent) => {
    e.preventDefault();
    if (!isAdmin || isActivating || !previewResult) return;

    // Validación del motivo
    setReasonError(null);
    if (reason.length === 0) {
      setReasonError('El motivo de activación es obligatorio.');
      return;
    }
    if (reason.trim().length === 0) {
      setReasonError('El motivo de activación no puede consistir únicamente en espacios en blanco.');
      return;
    }
    if (reason.length > 500) {
      setReasonError('El motivo de activación no puede superar los 500 caracteres.');
      return;
    }

    const validated = validateInputs();
    if (!validated) return;

    // Idempotencia: reutilizar clave ante reintento de la misma operación tras fallo de red
    let idempotencyKey: string;
    if (
      pendingIntent.current &&
      pendingIntent.current.rest === validated.rest &&
      pendingIntent.current.warning === validated.warning &&
      pendingIntent.current.reason === reason &&
      pendingIntent.current.fingerprint === previewResult.validationFingerprint
    ) {
      idempotencyKey = pendingIntent.current.key;
    } else {
      idempotencyKey = generateIdempotencyKey();
      pendingIntent.current = {
        key: idempotencyKey,
        rest: validated.rest,
        warning: validated.warning,
        reason,
        fingerprint: previewResult.validationFingerprint
      };
    }

    setIsActivating(true);
    setActivationError(null);
    setConflictMessage(null);
    setSuccessMessage(null);

    try {
      const response = await policyApi.activatePolicyVersion(
        {
          expectedCurrentPolicyVersionId: currentPolicy?.id ?? null,
          minimumRestMinutes: validated.rest,
          weeklyWarningMinutes: validated.warning,
          reason,
          validationFingerprint: previewResult.validationFingerprint
        },
        idempotencyKey
      );

      // Éxito: limpiar intención
      pendingIntent.current = null;

      const newPolicy = response.policy;
      setCurrentPolicy(newPolicy);
      if (newPolicy) {
        setProposedRest(newPolicy.minimumRestMinutes.toString());
        setProposedWarning(newPolicy.weeklyWarningMinutes.toString());
        setIsProposalOpen(false);
        setSuccessMessage(`Política operativa v${newPolicy.versionNumber} activada exitosamente.`);
      }

      // Limpiar previsualización y motivo
      setPreviewResult(null);
      setReason('');

      // Recargar historial en segundo plano
      try {
        const historyRes = await policyApi.getPolicyHistory();
        setHistory(historyRes.items);
      } catch {
        // Silencioso: el historial se actualizará en la próxima carga
      }
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        if (err.isNetworkError) {
          // Error de red: conservar pendingIntent para que el reintento use la misma Idempotency-Key
          setActivationError('Error de conexión con el servidor. Puedes reintentar la operación con los mismos datos.');
        } else {
          // Fallo definitivo: limpiar intención
          pendingIntent.current = null;

          if (err.status === 409 || err.code === 'POLICY_CONCURRENT_MODIFICATION') {
            setConflictMessage(
              err.detail || 'La versión de la política cambió mientras se procesaba la solicitud. Recarga los datos actualizados.'
            );
          } else if (err.status === 503 || err.code === 'POLICY_OPERATION_BUSY') {
            setActivationError(
              err.detail || 'El recurso de políticas está ocupado temporalmente. Por favor reintenta en breve.'
            );
          } else if (err.code === 'INVALID_VALIDATION_FINGERPRINT' || err.code === 'INVALID_FINGERPRINT') {
            setActivationError('La huella de validación no coincide o ha expirado. Debes volver a previsualizar la propuesta antes de activarla.');
            setPreviewResult(null);
          } else if (err.code === 'REASON_REQUIRED') {
            setReasonError(err.detail || 'El motivo de activación es obligatorio.');
          } else {
            setActivationError(err.detail || err.title || 'No fue posible activar la nueva versión de la política.');
          }
        }
      } else {
        setActivationError('Ocurrió un error inesperado al activar la política.');
      }
    } finally {
      setIsActivating(false);
    }
  };

  // ── Render: Carga Inicial ─────────────────────────────────────────────────
  if (isLoading) {
    return (
      <section className="policy-card" aria-busy="true">
        <div className="policy-card__header">
          <div className="policy-card__icon-box" aria-hidden="true">
            <IconSliders size={20} />
          </div>
          <div className="policy-card__titles">
            <h2 className="policy-card__title">Políticas operativas</h2>
            <p className="policy-card__description">Cargando parámetros vigentes e historial...</p>
          </div>
        </div>
        <div className="config-loading-state" role="status" aria-live="polite">
          <span className="config-spinner-large" aria-hidden="true" />
          <span className="config-loading-text">Consultando políticas operativas...</span>
        </div>
      </section>
    );
  }

  // ── Render: Error de Carga Inicial ────────────────────────────────────────
  if (loadError) {
    return (
      <section className="policy-card" role="alert">
        <div className="policy-card__header">
          <div className="policy-card__icon-box" aria-hidden="true">
            <IconSliders size={20} />
          </div>
          <div className="policy-card__titles">
            <h2 className="policy-card__title">Políticas operativas</h2>
            <p className="policy-card__description">Reglas de descanso y carga semanal para turnos.</p>
          </div>
        </div>
        <div className="config-error-state">
          <IconAlertTriangle size={24} className="config-error-icon" />
          <h3 className="config-error-title">No fue posible cargar las políticas</h3>
          <p className="config-error-detail">
            {loadError.detail || 'Error al comunicarse con el servicio de políticas operativas.'}
          </p>
          <button type="button" className="config-btn-retry" onClick={loadPolicyData}>
            <IconRefresh size={14} />
            <span>Reintentar carga</span>
          </button>
        </div>
      </section>
    );
  }

  const isRestInteger = /^\d+$/.test(proposedRest.trim());
  const isWarningInteger = /^\d+$/.test(proposedWarning.trim());
  const numRest = isRestInteger ? Number(proposedRest.trim()) : 0;
  const numWarning = isWarningInteger ? Number(proposedWarning.trim()) : 0;
  const isInputsModified =
    currentPolicy === null
      ? true
      : proposedRest.trim() !== currentPolicy.minimumRestMinutes.toString() ||
        proposedWarning.trim() !== currentPolicy.weeklyWarningMinutes.toString();

  return (
    <section className="policy-card" aria-labelledby="operational-policy-title">
      {/* ── Encabezado de la Tarjeta ── */}
      <div className="policy-card__header">
        <div className="policy-card__icon-box" aria-hidden="true">
          <IconSliders size={20} />
        </div>
        <div className="policy-card__titles">
          <div className="policy-card__title-row">
            <h2 id="operational-policy-title" className="policy-card__title">
              Políticas operativas
            </h2>
            {currentPolicy ? (
              <span className="policy-badge policy-badge--active">
                <span aria-hidden="true">●</span> v{currentPolicy.versionNumber} · Vigente
              </span>
            ) : (
              <span className="policy-badge policy-badge--pending">
                Sin política configurada
              </span>
            )}
            {!isAdmin && (
              <span className="policy-badge policy-badge--readonly">
                <IconLock size={11} /> Solo lectura
              </span>
            )}
          </div>
        </div>
        {isAdmin && currentPolicy && (
          <button
            type="button"
            className="policy-btn policy-btn--secondary policy-proposal-toggle"
            aria-expanded={isProposalOpen}
            aria-controls="policy-proposal"
            onClick={() => setIsProposalOpen((open) => !open)}
            disabled={isPreviewing || isActivating}
          >
            {isProposalOpen ? 'Ocultar propuesta' : 'Proponer cambios'}
          </button>
        )}
      </div>

      {/* ── Banner de Conflicto Concurrente (409) ── */}
      {conflictMessage && (
        <div className="config-banner config-banner--conflict" role="alert">
          <div className="config-banner__left">
            <IconAlertTriangle size={18} className="config-banner__icon" />
            <span>{conflictMessage}</span>
          </div>
          <button
            type="button"
            className="config-btn--reload"
            onClick={handleReload}
            aria-label="Recargar política vigente del servidor"
          >
            <IconRefresh size={14} />
            <span>Recargar datos</span>
          </button>
        </div>
      )}

      {/* ── Banner de Éxito ── */}
      {successMessage && (
        <div className="config-banner config-banner--success" role="status" aria-live="polite">
          <div className="config-banner__left">
            <IconCheck size={18} className="config-banner__icon" />
            <span>{successMessage}</span>
          </div>
        </div>
      )}

      <div className="policy-workspace">
        {/* ── Visualización de Política Vigente ── */}
        {currentPolicy ? (
          <div className="policy-current-display">
            <div className="policy-stat">
              <span className="policy-stat__label">Descanso mínimo</span>
              <div className="policy-stat__value-row">
                <span className="policy-stat__value">{formatMinutes(currentPolicy.minimumRestMinutes)}</span>
                <span className="policy-stat__human">({currentPolicy.minimumRestMinutes} min)</span>
              </div>
            </div>
            <div className="policy-stat">
              <span className="policy-stat__label">Alerta de carga semanal</span>
              <div className="policy-stat__value-row">
                <span className="policy-stat__value">{formatMinutes(currentPolicy.weeklyWarningMinutes)}</span>
                <span className="policy-stat__human">({currentPolicy.weeklyWarningMinutes} min)</span>
              </div>
            </div>
            <div className="policy-stat__meta">
              <span>
                <strong>Vigente desde</strong> {formatDate(currentPolicy.effectiveAt)}
              </span>
              <span className="policy-stat__reason">
                <strong>Motivo:</strong> {currentPolicy.changeReason}
              </span>
            </div>
          </div>
        ) : (
          <div className="policy-callout policy-callout--warning">
            <strong>Configuración inicial pendiente</strong>
            <span>
              Tu organización aún no cuenta con una política operativa activa. Puedes definir la primera versión
              utilizando los valores base recomendados (11 h de descanso y 40 h de alerta semanal) o ajustarlos según tu normativa.
            </span>
          </div>
        )}
  
        {/* ── Formulario de Propuesta y Previsualización (Solo ADMINISTRADOR) ── */}
        {isAdmin && (
          <form id="policy-proposal" className="policy-form-section" hidden={!!currentPolicy && !isProposalOpen} onSubmit={handlePreview} noValidate>
            <div className="policy-form-section__header">
              <div>
                <h3 className="policy-form-section__title">
                  {currentPolicy ? 'Proponer cambios' : 'Definir política inicial'}
                </h3>
                <p className="policy-form-section__subtitle">
                  Revisa el impacto antes de activar una nueva versión.
                </p>
              </div>
            </div>
  
            <div className="policy-inputs-grid">
              {/* Input 1: Descanso mínimo */}
              <div className="policy-input-group">
                <div className="policy-input-group__header">
                  <label htmlFor="policy-rest-input" className="policy-input-group__label">
                    Descanso entre turnos
                  </label>
                  <span className="policy-input-group__human">
                    {numRest > 0 ? formatMinutes(numRest) : '—'}
                  </span>
                </div>
                <div className="policy-input-wrapper">
                  <input
                    id="policy-rest-input"
                    type="number"
                    min={1}
                    max={1440}
                    step={1}
                    className={`policy-input ${restInputError ? 'policy-input--error' : ''}`}
                    value={proposedRest}
                    onChange={(e) => {
                      setProposedRest(e.target.value);
                      if (restInputError) setRestInputError(null);
                      if (previewResult) setPreviewResult(null);
                      if (successMessage) setSuccessMessage(null);
                      pendingIntent.current = null;
                    }}
                    disabled={isPreviewing || isActivating}
                    aria-invalid={restInputError ? 'true' : 'false'}
                    aria-describedby={restInputError ? 'policy-rest-error' : 'policy-rest-helper'}
                  />
                  <span className="policy-input-unit" aria-hidden="true">min</span>
                </div>
                <p id="policy-rest-helper" className="policy-input-helper">
                  De 1 a 1440 min
                </p>
                {restInputError && (
                  <p id="policy-rest-error" className="policy-input-error" role="alert">
                    {restInputError}
                  </p>
                )}
              </div>
  
              {/* Input 2: Alerta semanal */}
              <div className="policy-input-group">
                <div className="policy-input-group__header">
                  <label htmlFor="policy-warning-input" className="policy-input-group__label">
                    Alerta semanal acumulada
                  </label>
                  <span className="policy-input-group__human">
                    {numWarning > 0 ? formatMinutes(numWarning) : '—'}
                  </span>
                </div>
                <div className="policy-input-wrapper">
                  <input
                    id="policy-warning-input"
                    type="number"
                    min={1}
                    max={10080}
                    step={1}
                    className={`policy-input ${warningInputError ? 'policy-input--error' : ''}`}
                    value={proposedWarning}
                    onChange={(e) => {
                      setProposedWarning(e.target.value);
                      if (warningInputError) setWarningInputError(null);
                      if (previewResult) setPreviewResult(null);
                      if (successMessage) setSuccessMessage(null);
                      pendingIntent.current = null;
                    }}
                    disabled={isPreviewing || isActivating}
                    aria-invalid={warningInputError ? 'true' : 'false'}
                    aria-describedby={warningInputError ? 'policy-warning-error' : 'policy-warning-helper'}
                  />
                  <span className="policy-input-unit" aria-hidden="true">min</span>
                </div>
                <p id="policy-warning-helper" className="policy-input-helper">
                  De 1 a 10080 min
                </p>
                {warningInputError && (
                  <p id="policy-warning-error" className="policy-input-error" role="alert">
                    {warningInputError}
                  </p>
                )}
              </div>
            </div>
  
            {previewError && (
              <div className="policy-callout policy-callout--blocker" role="alert">
                <strong>Error de previsualización</strong>
                <span>{previewError}</span>
              </div>
            )}
  
            <div className="policy-actions-row">
              <button
                type="submit"
                className="policy-btn policy-btn--secondary"
                disabled={isPreviewing || isActivating || !isInputsModified}
              >
                {isPreviewing ? (
                  <>
                    <span className="config-btn-spinner" aria-hidden="true" />
                    <span>Calculando impacto...</span>
                  </>
                ) : (
                  <>
                    <IconClock size={14} />
                    <span>Revisar impacto</span>
                  </>
                )}
              </button>
            </div>
          </form>
        )}
      </div>

      {/* ── Caja de Previsualización y Activación ── */}
      {isAdmin && previewResult && (!currentPolicy || isProposalOpen) && (
        <div className="policy-preview-box" aria-labelledby="preview-heading">
          <div className="policy-preview-box__title-row">
            <h4 id="preview-heading" className="policy-preview-box__title">
              <IconCheck size={16} /> Impacto de la propuesta
            </h4>
            <span
              className="policy-preview-box__fp"
              title={`Huella criptográfica canónica: ${previewResult.validationFingerprint}`}
            >
              Huella: {previewResult.validationFingerprint.substring(0, 10)}…
            </span>
          </div>

          {/* Comparación Vigente -> Propuesto */}
          <div className="policy-deltas-grid">
            <div className="policy-delta-card">
              <span className="policy-delta-card__label">Descanso mínimo</span>
              <div className="policy-delta-card__comparison">
                {currentPolicy ? (
                  <>
                    <span className="policy-delta-card__from">
                      {formatMinutes(currentPolicy.minimumRestMinutes)}
                    </span>
                    <span className="policy-delta-card__arrow" aria-hidden="true">→</span>
                  </>
                ) : null}
                <strong className="policy-delta-card__to">
                  {formatMinutes(previewResult.proposedValues.minimumRestMinutes)}
                </strong>
              </div>
              <div className="policy-delta-card__values">
                <span>{previewResult.proposedValues.minimumRestMinutes} min</span>
                {previewResult.delta ? (
                  <span
                    className={`policy-delta-pill ${
                      previewResult.delta.minimumRestMinutesDelta > 0
                        ? 'policy-delta-pill--increase'
                        : previewResult.delta.minimumRestMinutesDelta < 0
                        ? 'policy-delta-pill--decrease'
                        : 'policy-delta-pill--same'
                    }`}
                  >
                    {previewResult.delta.minimumRestMinutesDelta > 0
                      ? `+${previewResult.delta.minimumRestMinutesDelta} min`
                      : previewResult.delta.minimumRestMinutesDelta < 0
                      ? `${previewResult.delta.minimumRestMinutesDelta} min`
                      : 'Sin variación'}
                  </span>
                ) : (
                  <span className="policy-delta-pill policy-delta-pill--increase">Inicial</span>
                )}
              </div>
            </div>

            <div className="policy-delta-card">
              <span className="policy-delta-card__label">Alerta de carga semanal</span>
              <div className="policy-delta-card__comparison">
                {currentPolicy ? (
                  <>
                    <span className="policy-delta-card__from">
                      {formatMinutes(currentPolicy.weeklyWarningMinutes)}
                    </span>
                    <span className="policy-delta-card__arrow" aria-hidden="true">→</span>
                  </>
                ) : null}
                <strong className="policy-delta-card__to">
                  {formatMinutes(previewResult.proposedValues.weeklyWarningMinutes)}
                </strong>
              </div>
              <div className="policy-delta-card__values">
                <span>{previewResult.proposedValues.weeklyWarningMinutes} min</span>
                {previewResult.delta ? (
                  <span
                    className={`policy-delta-pill ${
                      previewResult.delta.weeklyWarningMinutesDelta > 0
                        ? 'policy-delta-pill--increase'
                        : previewResult.delta.weeklyWarningMinutesDelta < 0
                        ? 'policy-delta-pill--decrease'
                        : 'policy-delta-pill--same'
                    }`}
                  >
                    {previewResult.delta.weeklyWarningMinutesDelta > 0
                      ? `+${previewResult.delta.weeklyWarningMinutesDelta} min`
                      : previewResult.delta.weeklyWarningMinutesDelta < 0
                      ? `${previewResult.delta.weeklyWarningMinutesDelta} min`
                      : 'Sin variación'}
                  </span>
                ) : (
                  <span className="policy-delta-pill policy-delta-pill--increase">Inicial</span>
                )}
              </div>
            </div>
          </div>

          {/* Advertencias */}
          {previewResult.warnings.length > 0 && (
            <div className="policy-callout policy-callout--warning">
              <strong>Advertencias operativas:</strong>
              <ul className="policy-callout__list">
                {previewResult.warnings.map((w, idx) => (
                  <li key={idx}>{w}</li>
                ))}
              </ul>
            </div>
          )}

          {/* Bloqueos */}
          {previewResult.blockers.length > 0 && (
            <div className="policy-callout policy-callout--blocker" role="alert">
              <strong>Impedimentos para la activación:</strong>
              <ul className="policy-callout__list">
                {previewResult.blockers.map((b, idx) => (
                  <li key={idx}>{b}</li>
                ))}
              </ul>
            </div>
          )}

          {/* Formulario de Activación (si canProceed es true) */}
          {previewResult.canProceed ? (
            <form onSubmit={handleActivate} className="policy-reason-group" noValidate>
              <div className="policy-reason-group__header">
                <label htmlFor="policy-reason-input" className="policy-reason-group__label">
                  Motivo del cambio de política (requerido para auditoría)
                </label>
                <span className="policy-reason-group__counter">
                  {reason.length} / 500 caracteres
                </span>
              </div>
              <textarea
                id="policy-reason-input"
                className={`policy-textarea ${reasonError ? 'policy-textarea--error' : ''}`}
                value={reason}
                onChange={(e) => {
                  setReason(e.target.value);
                  if (reasonError) setReasonError(null);
                  if (activationError) setActivationError(null);
                }}
                placeholder="Describe el fundamento normativo o acuerdo laboral que motiva esta versión..."
                maxLength={500}
                rows={2}
                disabled={isActivating}
                aria-invalid={reasonError ? 'true' : 'false'}
                aria-describedby={reasonError ? 'policy-reason-error' : undefined}
              />
              {reasonError && (
                <p id="policy-reason-error" className="policy-input-error" role="alert">
                  {reasonError}
                </p>
              )}

              {activationError && (
                <div className="policy-callout policy-callout--blocker" role="alert">
                  <strong>No fue posible activar</strong>
                  <span>{activationError}</span>
                </div>
              )}

              <div className="policy-actions-row" style={{ marginTop: '6px' }}>
                <button
                  type="submit"
                  className="policy-btn policy-btn--primary"
                  disabled={isActivating || reason.trim().length === 0}
                >
                  {isActivating ? (
                    <>
                      <span className="config-btn-spinner" aria-hidden="true" />
                      <span>Activando versión...</span>
                    </>
                  ) : (
                    <>
                      <IconCheck size={14} />
                      <span>
                        Activar v{(currentPolicy?.versionNumber ?? 0) + 1}
                      </span>
                    </>
                  )}
                </button>
              </div>
            </form>
          ) : (
            <div className="policy-callout policy-callout--blocker">
              <span>La propuesta actual no puede ser activada debido a los bloqueos indicados arriba.</span>
            </div>
          )}
        </div>
      )}

      {/* ── Historial de Versiones (Lista de acordeones) ── */}
      <div className="policy-history-section">
        <button
          type="button"
          className="policy-history-toggle"
          onClick={() => setIsHistoryOpen((prev) => !prev)}
          aria-expanded={isHistoryOpen}
          aria-controls="policy-history-content"
        >
          <span className="policy-history-toggle__label">
            <IconHistory size={16} aria-hidden="true" />
            <span>Historial de versiones ({history.length})</span>
          </span>
          <IconChevronDown
            size={14}
            className={`policy-history-chevron ${isHistoryOpen ? 'policy-history-chevron--open' : ''}`}
          />
        </button>

        {isHistoryOpen && (
          <div id="policy-history-content" className="policy-history-list-wrapper">
            {sortedHistory.length === 0 ? (
              <p className="policy-history-empty">
                No hay versiones registradas aún en esta organización.
              </p>
            ) : (
              <div className="policy-history-list">
                {sortedHistory.map((ver) => {
                  const isActive = ver.id === currentPolicy?.id;
                  const isItemOpen = expandedHistoryIds.has(ver.id);

                  return (
                    <div
                      key={ver.id}
                      className={`policy-history-item ${isActive ? 'policy-history-item--active' : ''}`}
                    >
                      <button
                        type="button"
                        className="policy-history-item__trigger"
                        aria-expanded={isItemOpen}
                        aria-controls={`policy-ver-${ver.id}`}
                        onClick={() => toggleHistoryItem(ver.id)}
                      >
                        <span className="policy-history-item__summary">
                          <span className="policy-badge policy-badge--version">
                            v{ver.versionNumber}
                          </span>
                          <span
                            className={`policy-badge ${
                              isActive ? 'policy-badge--active' : 'policy-badge--historical'
                            }`}
                          >
                            {isActive ? 'Vigente' : 'Histórica'}
                          </span>
                          <span className="policy-history-item__date">
                            {formatDate(ver.effectiveAt)}
                          </span>
                        </span>
                        <IconChevronDown
                          size={14}
                          className={`policy-history-chevron ${
                            isItemOpen ? 'policy-history-chevron--open' : ''
                          }`}
                        />
                      </button>

                      {isItemOpen && (
                        <div id={`policy-ver-${ver.id}`} className="policy-history-item__body">
                          <div className="policy-history-item__rules">
                            <div className="policy-history-item__rule">
                              <span className="policy-history-item__rule-label">Descanso mínimo</span>
                              <span className="policy-history-item__rule-value">
                                <strong>{formatMinutes(ver.minimumRestMinutes)}</strong>{' '}
                                <small>({ver.minimumRestMinutes} min)</small>
                              </span>
                            </div>
                            <div className="policy-history-item__rule">
                              <span className="policy-history-item__rule-label">Alerta de carga semanal</span>
                              <span className="policy-history-item__rule-value">
                                <strong>{formatMinutes(ver.weeklyWarningMinutes)}</strong>{' '}
                                <small>({ver.weeklyWarningMinutes} min)</small>
                              </span>
                            </div>
                          </div>
                          <div className="policy-history-item__reason">
                            <span className="policy-history-item__rule-label">Motivo</span>
                            <p className="policy-history-item__reason-text">{ver.changeReason}</p>
                          </div>
                        </div>
                      )}
                    </div>
                  );
                })}
              </div>
            )}
          </div>
        )}
      </div>
    </section>
  );
}
