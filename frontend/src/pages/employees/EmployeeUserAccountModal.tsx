/**
 * TurnoShift — Employee User Account Modal
 * Gestión y emisión de acceso inicial para supervisores y colaboradores (HU-01 / HU-07).
 * Conforme con DEC-09: No persiste secretos en almacenamiento ni los reexpone en replays.
 */

import { useState, useEffect, useCallback, useId } from 'react';
import { createPortal } from 'react-dom';
import type {
  EmployeeResponse,
  EmployeeUserAccountSummaryResponse
} from '../../types/employee';
import { employeeApi } from '../../api/employeeApi';
import { generateIdempotencyKey } from '../../utils/idempotency';
import { ApiProblemError } from '../../types/api';
import {
  IconClose,
  IconLock,
  IconCopy,
  IconCheck,
  IconAlertTriangle,
  IconRefresh
} from '../../components/common/Icons';
import { ModalBackdrop } from '../../components/common/ModalBackdrop';
import './EmployeeUserAccountModal.css';

interface EmployeeUserAccountModalProps {
  readonly isOpen: boolean;
  readonly employee: EmployeeResponse | null;
  readonly onClose: () => void;
}

interface LostResponseNotice {
  readonly title: string;
  readonly message: string;
  readonly allowReissue: boolean;
}

export function EmployeeUserAccountModal({
  isOpen,
  employee,
  onClose
}: EmployeeUserAccountModalProps) {
  const titleId = useId();
  const emailInputId = useId();
  const roleSelectId = useId();

  // Estado de consulta del resumen de cuenta
  const [isLoadingSummary, setIsLoadingSummary] = useState<boolean>(true);
  const [summary, setSummary] = useState<EmployeeUserAccountSummaryResponse | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);

  // Formulario de creación
  const [email, setEmail] = useState<string>('');
  const [role, setRole] = useState<'COLABORADOR' | 'SUPERVISOR'>('COLABORADOR');
  const [validationError, setValidationError] = useState<string | null>(null);

  // Claves de idempotencia INDEPENDIENTES para creación y reemisión
  const [createKey, setCreateKey] = useState<string>('');
  const [reissueKey, setReissueKey] = useState<string>('');

  // Modos de reintento tras fallo de red
  const [isNetworkRetryCreate, setIsNetworkRetryCreate] = useState<boolean>(false);
  const [isNetworkRetryReissue, setIsNetworkRetryReissue] = useState<boolean>(false);

  // Estado de mutación (crear / reemitir)
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [actionError, setActionError] = useState<string | null>(null);

  // Situación especial: Respuesta perdida recuperada (INITIAL_LINK_ALREADY_EMITTED en replay)
  const [lostResponseNotice, setLostResponseNotice] = useState<LostResponseNotice | null>(null);

  // Enlace confidencial emitido (solo en memoria)
  const [issuedLink, setIssuedLink] = useState<string | null>(null);
  const [issuedExpiresAt, setIssuedExpiresAt] = useState<string | null>(null);
  const [copied, setCopied] = useState<boolean>(false);

  // Envío opcional por correo electrónico
  const [sendEmail, setSendEmail] = useState<boolean>(true);
  const [reissueSendEmail, setReissueSendEmail] = useState<boolean>(true);
  const [emailDelivery, setEmailDelivery] = useState<{
    sent: boolean;
    status: string;
    message?: string;
  } | null>(null);

  // Consulta el resumen real de la cuenta desde el backend
  const fetchSummaryAndReturn = useCallback(async (empId: string): Promise<EmployeeUserAccountSummaryResponse | null> => {
    setIsLoadingSummary(true);
    setLoadError(null);
    try {
      const data = await employeeApi.getUserAccount(empId);
      setSummary(data);
      return data;
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        if (err.isNetworkError) {
          setLoadError('Error de conexión al consultar el estado de la cuenta. Verifica tu red.');
        } else if (err.status === 404) {
          setLoadError('El colaborador no fue encontrado.');
        } else {
          setLoadError(err.detail || err.title || 'Error al consultar la cuenta del colaborador.');
        }
      } else {
        setLoadError('Error inesperado al consultar la cuenta.');
      }
      return null;
    } finally {
      setIsLoadingSummary(false);
    }
  }, []);

  // Reiniciar estado cada vez que se abre el modal con un colaborador
  useEffect(() => {
    if (!isOpen || !employee) {
      setSummary(null);
      setLoadError(null);
      setEmail('');
      setRole('COLABORADOR');
      setValidationError(null);
      setActionError(null);
      setLostResponseNotice(null);
      setIssuedLink(null);
      setIssuedExpiresAt(null);
      setCopied(false);
      setIsSubmitting(false);
      setIsNetworkRetryCreate(false);
      setIsNetworkRetryReissue(false);
      setCreateKey('');
      setReissueKey('');
      setEmailDelivery(null);
      setSendEmail(true);
      setReissueSendEmail(true);
      return;
    }

    // Al abrir el modal se generan claves independientes para posibles operaciones
    setCreateKey(generateIdempotencyKey());
    setReissueKey(generateIdempotencyKey());
    setIsNetworkRetryCreate(false);
    setIsNetworkRetryReissue(false);
    setLostResponseNotice(null);

    fetchSummaryAndReturn(employee.id);
  }, [isOpen, employee, fetchSummaryAndReturn]);

  // Manejo de tecla Escape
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

  // Modificación de campos de creación genera una NUEVA clave de creación y limpia errores de red
  const handleEmailChange = (val: string) => {
    setEmail(val);
    setValidationError(null);
    setActionError(null);
    setLostResponseNotice(null);
    setCreateKey(generateIdempotencyKey());
    setIsNetworkRetryCreate(false);
  };

  const handleRoleChange = (val: 'COLABORADOR' | 'SUPERVISOR') => {
    setRole(val);
    setActionError(null);
    setLostResponseNotice(null);
    setCreateKey(generateIdempotencyKey());
    setIsNetworkRetryCreate(false);
  };

  // Crear cuenta de acceso (o reintentar creación con la misma clave)
  const handleCreateAccount = async (e?: React.FormEvent) => {
    if (e) e.preventDefault();
    if (isSubmitting || !employee.active) return;

    const trimmedEmail = email.trim();
    if (!trimmedEmail) {
      setValidationError('El correo electrónico es obligatorio.');
      return;
    }
    const emailRegex = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
    if (!emailRegex.test(trimmedEmail)) {
      setValidationError('Ingresa un formato de correo electrónico válido.');
      return;
    }

    setIsSubmitting(true);
    setActionError(null);
    setValidationError(null);
    setLostResponseNotice(null);

    // En reintentos de red se mantiene la clave existente; si no había, se inicializa
    const keyToUse = createKey || generateIdempotencyKey();
    if (!createKey) {
      setCreateKey(keyToUse);
    }

    try {
      const response = await employeeApi.createUserAccount(
        employee.id,
        { email: trimmedEmail, role, sendEmail },
        keyToUse
      );

      setIssuedLink(response.setupLink);
      setIssuedExpiresAt(response.expiresAt);
      setEmailDelivery({
        sent: response.emailSent ?? false,
        status: response.emailDeliveryStatus ?? 'NOT_REQUESTED',
        message: response.emailDeliveryMessage
      });
      setCopied(false);
      setIsNetworkRetryCreate(false);

      // Actualizar estado del colaborador local
      setSummary({
        hasAccount: true,
        userId: response.userId,
        employeeId: response.employeeId,
        email: response.email,
        role: response.role,
        active: true,
        hasPasswordSet: false
      });

      // Preparar clave nueva para futuras operaciones de reemisión
      setReissueKey(generateIdempotencyKey());
      setIsNetworkRetryReissue(false);
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        if (err.isNetworkError) {
          // Fallo de red: conservar createKey para reintentar exactamente la misma operación
          setIsNetworkRetryCreate(true);
          setActionError('Fallo de conexión al enviar la solicitud de creación. Puedes reintentar la operación.');
        } else if (err.code === 'INITIAL_LINK_ALREADY_EMITTED') {
          // El servidor procesó la creación en el intento previo, pero la respuesta se perdió y el enlace no se reproduce
          setIsNetworkRetryCreate(false);
          const updated = await fetchSummaryAndReturn(employee.id);
          if (updated?.hasAccount && !updated.hasPasswordSet) {
            setLostResponseNotice({
              title: 'Cuenta creada pero enlace confidencial no recibido',
              message: 'La cuenta de acceso se creó exitosamente en el servidor en el intento anterior. Sin embargo, debido a la desconexión de red, el enlace de activación no pudo recibirse. Por políticas de seguridad (DEC-09), el enlace secreto no se almacena en el servidor ni puede reproducirse.',
              allowReissue: true
            });
            // Preparar clave nueva para cuando el administrador solicite conscientemente un nuevo enlace
            setReissueKey(generateIdempotencyKey());
            setIsNetworkRetryReissue(false);
          } else if (updated?.hasPasswordSet) {
            setLostResponseNotice({
              title: 'Cuenta activa',
              message: 'El colaborador ya activó su cuenta y configuró su contraseña. No es necesario emitir un nuevo enlace.',
              allowReissue: false
            });
          } else {
            setActionError('El enlace ya fue emitido pero no se pudo determinar el estado actual de la cuenta.');
          }
        } else if (err.code === 'ACCOUNT_ALREADY_EXISTS') {
          setIsNetworkRetryCreate(false);
          setActionError('El colaborador ya cuenta con una cuenta de acceso vinculada.');
          fetchSummaryAndReturn(employee.id);
        } else if (err.code === 'EMAIL_ALREADY_EXISTS') {
          setIsNetworkRetryCreate(false);
          setActionError('El correo electrónico ya está registrado en la organización.');
        } else if (err.code === 'EMPLOYEE_INACTIVE') {
          setIsNetworkRetryCreate(false);
          setActionError('No se puede crear una cuenta para un colaborador inactivo.');
        } else {
          setIsNetworkRetryCreate(false);
          setActionError(err.detail || err.title || 'Error al crear la cuenta de acceso.');
        }
      } else {
        setIsNetworkRetryCreate(false);
        setActionError('Ocurrió un error inesperado al procesar la solicitud.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  // Reemitir enlace de activación
  // isNewConsciousRequest = true obliga a generar una clave nueva (para nuevas operaciones o tras INITIAL_LINK_ALREADY_EMITTED)
  const handleReissueLink = async (isNewConsciousRequest = false) => {
    if (isSubmitting || !employee.active) return;

    setIsSubmitting(true);
    setActionError(null);
    setLostResponseNotice(null);

    // Determinar la clave a usar:
    // - Si es nueva solicitud consciente o no estamos en reintento de red: GENERAR CLAVE NUEVA
    // - Si es un reintento por fallo de red de una reemisión previa: CONSERVAR la misma clave
    let keyToUse = reissueKey;
    if (isNewConsciousRequest || !isNetworkRetryReissue || !keyToUse) {
      keyToUse = generateIdempotencyKey();
      setReissueKey(keyToUse);
    }

    try {
      const response = await employeeApi.reissueUserAccountLink(
        employee.id,
        keyToUse,
        reissueSendEmail
      );

      setIssuedLink(response.setupLink);
      setIssuedExpiresAt(response.expiresAt);
      setEmailDelivery({
        sent: response.emailSent ?? false,
        status: response.emailDeliveryStatus ?? 'NOT_REQUESTED',
        message: response.emailDeliveryMessage
      });
      setCopied(false);
      setIsNetworkRetryReissue(false);

      // Clave nueva para operaciones futuras
      setReissueKey(generateIdempotencyKey());
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        if (err.isNetworkError) {
          // Fallo de red: conservar reissueKey para reintentar la misma reemisión
          setIsNetworkRetryReissue(true);
          setActionError('Fallo de conexión al reemitir el enlace. Puedes reintentar la operación.');
        } else if (err.code === 'INITIAL_LINK_ALREADY_EMITTED') {
          // La reemisión se procesó en el servidor pero la respuesta se perdió
          setIsNetworkRetryReissue(false);
          const updated = await fetchSummaryAndReturn(employee.id);
          if (updated?.hasAccount && !updated.hasPasswordSet) {
            setLostResponseNotice({
              title: 'Reemisión completada pero respuesta no recibida',
              message: 'La reemisión del enlace se completó exitosamente en el servidor en el intento previo. Sin embargo, debido a la pérdida de red, el nuevo enlace secreto no pudo ser entregado. Por motivos de seguridad (DEC-09), dicho enlace no puede ser reproducido.',
              allowReissue: true
            });
            // Preparar clave nueva para la siguiente solicitud consciente
            setReissueKey(generateIdempotencyKey());
          } else if (updated?.hasPasswordSet) {
            setLostResponseNotice({
              title: 'Cuenta ya activada',
              message: 'El colaborador ya activó su cuenta y configuró su contraseña. No es necesario reemitir el enlace.',
              allowReissue: false
            });
          } else {
            setActionError('El enlace ya fue emitido pero no se pudo determinar el estado actual de la cuenta.');
          }
        } else if (err.code === 'PASSWORD_ALREADY_SET') {
          setIsNetworkRetryReissue(false);
          setActionError('El colaborador ya configuró su contraseña; no requiere enlace inicial.');
          fetchSummaryAndReturn(employee.id);
        } else if (err.code === 'USER_INACTIVE') {
          setIsNetworkRetryReissue(false);
          setActionError('La cuenta de usuario se encuentra inactiva.');
        } else if (err.code === 'EMPLOYEE_INACTIVE') {
          setIsNetworkRetryReissue(false);
          setActionError('El colaborador se encuentra inactivo.');
        } else {
          setIsNetworkRetryReissue(false);
          setActionError(err.detail || err.title || 'Error al reemitir el enlace de activación.');
        }
      } else {
        setIsNetworkRetryReissue(false);
        setActionError('Ocurrió un error inesperado al reemitir el enlace.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  // Copiar enlace al portapapeles
  const handleCopyLink = async () => {
    if (!issuedLink) return;
    try {
      await navigator.clipboard.writeText(issuedLink);
      setCopied(true);
      setTimeout(() => setCopied(false), 3000);
    } catch {
      setCopied(false);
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
        className="modal-card employee-account-dialog"
        role="dialog"
        aria-modal="true"
        aria-labelledby={titleId}
        style={{ maxWidth: '540px' }}
      >
        <div className="modal-header">
          <div className="employee-account__heading">
            <span className="employee-account__icon" aria-hidden="true"><IconLock size={18} /></span>
            <h2 id={titleId} className="modal-title">
              Acceso de usuario
            </h2>
          </div>
          <button
            type="button"
            className="modal-close-btn"
            onClick={onClose}
            disabled={isSubmitting}
            aria-label="Cerrar diálogo de acceso"
          >
            <IconClose size={18} />
          </button>
        </div>

        <div className="modal-body">
          {isLoadingSummary ? (
            <div style={{ textAlign: 'center', padding: '32px 16px', color: 'var(--ink-secondary)' }}>
              <IconRefresh size={24} className="employees-loading-spinner" />
              <p style={{ marginTop: '8px', fontSize: 'var(--text-sm)' }}>
                Consultando estado de la cuenta de acceso...
              </p>
            </div>
          ) : loadError ? (
            <div className="employees-alert employees-alert--warning" role="alert">
              <IconAlertTriangle size={18} />
              <div style={{ flex: 1 }}>
                <p>{loadError}</p>
                <button
                  type="button"
                  className="employees-btn-retry"
                  onClick={() => fetchSummaryAndReturn(employee.id)}
                  style={{ marginTop: '8px' }}
                >
                  <IconRefresh size={14} /> Reintentar consulta
                </button>
              </div>
            </div>
          ) : issuedLink ? (
            /* Vista del enlace confidencial recién emitido (alta o reemisión) */
            <div style={{ display: 'flex', flexDirection: 'column', gap: '16px' }}>
              {emailDelivery?.status === 'SENT' ? (
                <div
                  style={{
                    padding: '12px 16px',
                    backgroundColor: 'var(--emerald-50, #ecfdf5)',
                    border: '1px solid var(--emerald-200, #a7f3d0)',
                    borderRadius: 'var(--radius-md)',
                    color: 'var(--emerald-800, #065f46)',
                    fontSize: 'var(--text-sm)'
                  }}
                >
                  <strong>¡Invitación enviada por correo electrónico!</strong>
                  <p style={{ margin: '4px 0 0 0' }}>
                    Se envió la invitación con el enlace de activación a <strong>{email.trim() || summary?.email}</strong>.
                    El enlace es de un solo uso y expirará en 30 minutos{' '}
                    {issuedExpiresAt ? `(${new Date(issuedExpiresAt).toLocaleTimeString()})` : ''}.
                  </p>
                </div>
              ) : emailDelivery?.status === 'FAILED' ? (
                <div
                  style={{
                    padding: '12px 16px',
                    backgroundColor: 'var(--amber-50, #fffbeb)',
                    border: '1px solid var(--amber-300, #fcd34d)',
                    borderRadius: 'var(--radius-md)',
                    color: 'var(--amber-900, #78350f)',
                    fontSize: 'var(--text-sm)',
                    lineHeight: 1.5
                  }}
                >
                  <div style={{ display: 'flex', alignItems: 'center', gap: '8px', fontWeight: 700, marginBottom: '4px' }}>
                    <IconAlertTriangle size={18} />
                    <span>Cuenta creada / Enlace generado, pero no se pudo enviar el correo</span>
                  </div>
                  <p style={{ margin: '0 0 6px 0' }}>
                    <strong>La cuenta ya fue procesada exitosamente en el sistema; no intentes crearla de nuevo.</strong>
                  </p>
                  <p style={{ margin: 0, fontSize: 'var(--text-xs)' }}>
                    Fallo del proveedor: {emailDelivery.message || 'Error de conexión con el servidor de correo'}.
                    Por favor, <strong>copia el enlace a continuación y entrégalo manualmente</strong> al colaborador.
                  </p>
                </div>
              ) : emailDelivery?.status === 'NOT_CONFIGURED' ? (
                <div
                  style={{
                    padding: '12px 16px',
                    backgroundColor: 'var(--surface-subtle)',
                    border: '1px solid var(--border-subtle)',
                    borderRadius: 'var(--radius-md)',
                    color: 'var(--ink)',
                    fontSize: 'var(--text-sm)'
                  }}
                >
                  <strong>¡Enlace de activación generado exitosamente!</strong>
                  <p style={{ margin: '4px 0 0 0' }}>
                    El servicio de correo electrónico no está configurado en el sistema. Debes copiar y entregar el enlace manualmente a <strong>{employee.displayName}</strong>.
                  </p>
                </div>
              ) : (
                <div
                  style={{
                    padding: '12px 16px',
                    backgroundColor: 'var(--emerald-50, #ecfdf5)',
                    border: '1px solid var(--emerald-200, #a7f3d0)',
                    borderRadius: 'var(--radius-md)',
                    color: 'var(--emerald-800, #065f46)',
                    fontSize: 'var(--text-sm)'
                  }}
                >
                  <strong>¡Enlace de activación generado exitosamente!</strong>
                  <p style={{ margin: '4px 0 0 0' }}>
                    El enlace es de un solo uso y expirará en 30 minutos{' '}
                    {issuedExpiresAt ? `(${new Date(issuedExpiresAt).toLocaleTimeString()})` : ''}.
                  </p>
                </div>
              )}

              <div>
                <label
                  htmlFor="issued-setup-link-input"
                  style={{ display: 'block', fontSize: 'var(--text-xs)', fontWeight: 600, color: 'var(--ink-secondary)', marginBottom: '6px' }}
                >
                  Enlace de configuración de contraseña:
                </label>
                <div style={{ display: 'flex', gap: '8px' }}>
                  <input
                    id="issued-setup-link-input"
                    type="text"
                    readOnly
                    value={issuedLink}
                    onFocus={(e) => e.target.select()}
                    style={{
                      flex: 1,
                      padding: '8px 12px',
                      fontFamily: 'monospace',
                      fontSize: 'var(--text-xs)',
                      backgroundColor: 'var(--stone-50, #f8fafc)',
                      border: '1px solid var(--border-subtle)',
                      borderRadius: 'var(--radius-md)'
                    }}
                  />
                  <button
                    type="button"
                    className="employees-btn-primary"
                    onClick={handleCopyLink}
                    style={{ display: 'inline-flex', alignItems: 'center', gap: '6px', whiteSpace: 'nowrap' }}
                  >
                    {copied ? <IconCheck size={16} /> : <IconCopy size={16} />}
                    <span>{copied ? '¡Copiado!' : 'Copiar'}</span>
                  </button>
                </div>
              </div>

              {emailDelivery?.status === 'SENT' ? (
                <div
                  style={{
                    padding: '12px 14px',
                    backgroundColor: 'var(--stone-50, #f8fafc)',
                    border: '1px solid var(--border-subtle)',
                    borderRadius: 'var(--radius-md)',
                    fontSize: 'var(--text-xs)',
                    color: 'var(--ink-secondary)',
                    lineHeight: 1.5
                  }}
                >
                  <strong>Entrega manual de respaldo:</strong> También puedes copiar el enlace anterior y entregárselo directamente al colaborador si tiene dificultades para recibir correos. Por motivos de seguridad (DEC-09), el enlace <strong>no volverá a mostrarse</strong> una vez cerrado este diálogo.
                </div>
              ) : (
                <div
                  style={{
                    padding: '12px 14px',
                    backgroundColor: 'var(--amber-50, #fffbeb)',
                    border: '1px solid var(--amber-200, #fde68a)',
                    borderRadius: 'var(--radius-md)',
                    fontSize: 'var(--text-xs)',
                    color: 'var(--amber-800, #92400e)',
                    lineHeight: 1.5
                  }}
                >
                  <strong>Importante:</strong> Entregue este enlace a <strong>{employee.displayName}</strong>{' '}
                  mediante un canal seguro (correo institucional, chat interno cifrado o presencialmente).
                  Por motivos de seguridad (DEC-09), el enlace <strong>no volverá a mostrarse</strong> una vez cerrado este diálogo.
                </div>
              )}
            </div>
          ) : lostResponseNotice ? (
            /* Aviso especial de respuesta perdida en replay (INITIAL_LINK_ALREADY_EMITTED) */
            <div style={{ display: 'flex', flexDirection: 'column', gap: '16px' }}>
              <div
                style={{
                  padding: '14px',
                  backgroundColor: 'var(--amber-50, #fffbeb)',
                  border: '1px solid var(--amber-300, #fcd34d)',
                  borderRadius: 'var(--radius-md)',
                  color: 'var(--amber-900, #78350f)',
                  fontSize: 'var(--text-sm)',
                  lineHeight: 1.5
                }}
              >
                <div style={{ display: 'flex', alignItems: 'center', gap: '8px', fontWeight: 700, marginBottom: '6px' }}>
                  <IconAlertTriangle size={18} />
                  <span>{lostResponseNotice.title}</span>
                </div>
                <p style={{ margin: 0 }}>{lostResponseNotice.message}</p>
              </div>

              {lostResponseNotice.allowReissue && summary?.hasAccount && !summary.hasPasswordSet && (
                <div
                  style={{
                    padding: '14px',
                    border: '1px dashed var(--border-subtle)',
                    borderRadius: 'var(--radius-md)',
                    backgroundColor: 'var(--surface)'
                  }}
                >
                  <p style={{ margin: '0 0 12px 0', fontSize: 'var(--text-xs)', color: 'var(--ink-secondary)', lineHeight: 1.5 }}>
                    <strong>Acción requerida:</strong> La reemisión generará un enlace nuevo con una nueva clave de operación e <strong>invalidará de forma permanente el enlace anterior</strong>. Esta operación requiere tu confirmación explícita.
                  </p>
                  <button
                    type="button"
                    className="employees-btn-primary"
                    onClick={() => handleReissueLink(true)}
                    disabled={isSubmitting || !employee.active}
                    style={{ display: 'inline-flex', alignItems: 'center', gap: '6px' }}
                  >
                    <IconRefresh size={14} className={isSubmitting ? 'employees-loading-spinner' : ''} />
                    <span>{isSubmitting ? 'Generando nuevo enlace...' : 'Solicitar nuevo enlace de activación'}</span>
                  </button>
                </div>
              )}
            </div>
          ) : summary?.hasAccount ? (
            /* Cuenta ya vinculada */
            <div style={{ display: 'flex', flexDirection: 'column', gap: '16px' }}>
              <div
                style={{
                  display: 'grid',
                  gridTemplateColumns: '120px 1fr',
                  gap: '8px 16px',
                  fontSize: 'var(--text-sm)',
                  backgroundColor: 'var(--surface-subtle)',
                  padding: '16px',
                  borderRadius: 'var(--radius-md)',
                  border: '1px solid var(--border-subtle)'
                }}
              >
                <span style={{ color: 'var(--muted)', fontWeight: 600 }}>Correo:</span>
                <span style={{ color: 'var(--ink)', fontWeight: 500 }}>{summary.email}</span>

                <span style={{ color: 'var(--muted)', fontWeight: 600 }}>Rol asignado:</span>
                <span style={{ color: 'var(--ink)' }}>
                  <span
                    className="employees-code-badge"
                    style={{ fontWeight: 600 }}
                  >
                    {summary.role}
                  </span>
                </span>

                <span style={{ color: 'var(--muted)', fontWeight: 600 }}>Estado:</span>
                <div>
                  {summary.hasPasswordSet ? (
                    <span
                      className="employees-status-badge employees-status-badge--active"
                      style={{ display: 'inline-block' }}
                    >
                      Activo (Contraseña configurada)
                    </span>
                  ) : (
                    <span
                      className="employees-status-badge employees-status-badge--inactive"
                      style={{ display: 'inline-block' }}
                    >
                      Pendiente de activación
                    </span>
                  )}
                </div>
              </div>

              {actionError && (
                <div className="employees-alert employees-alert--warning" role="alert">
                  <IconAlertTriangle size={16} />
                  <div style={{ flex: 1 }}>
                    <p style={{ margin: 0 }}>{actionError}</p>
                    {isNetworkRetryReissue && (
                      <button
                        type="button"
                        className="employees-btn-retry"
                        onClick={() => handleReissueLink(false)}
                        disabled={isSubmitting}
                        style={{ marginTop: '8px' }}
                      >
                        <IconRefresh size={14} /> Reintentar reemisión
                      </button>
                    )}
                  </div>
                </div>
              )}

              {!summary.hasPasswordSet ? (
                <div
                  style={{
                    padding: '14px',
                    border: '1px dashed var(--border-subtle)',
                    borderRadius: 'var(--radius-md)',
                    backgroundColor: 'var(--surface)'
                  }}
                >
                  <p style={{ margin: '0 0 12px 0', fontSize: 'var(--text-xs)', color: 'var(--ink-secondary)', lineHeight: 1.5 }}>
                    El colaborador aún no ha completado el establecimiento de su contraseña.
                    Si el enlace original expiró, se extravió o no fue recibido, puedes reemitir uno nuevo.
                    <strong> Al generar un nuevo enlace, cualquier enlace previo quedará revocado inmediatamente.</strong>
                  </p>
                  <div style={{ display: 'flex', alignItems: 'center', gap: '8px', marginBottom: '12px' }}>
                    <input
                      id="reissue-send-email-checkbox"
                      type="checkbox"
                      checked={reissueSendEmail}
                      onChange={(e) => setReissueSendEmail(e.target.checked)}
                      disabled={isSubmitting || !employee.active}
                      style={{ cursor: 'pointer' }}
                    />
                    <label
                      htmlFor="reissue-send-email-checkbox"
                      style={{ fontSize: 'var(--text-xs)', color: 'var(--ink)', cursor: 'pointer' }}
                    >
                      Enviar nuevo enlace de activación al correo <strong>{summary.email}</strong>
                    </label>
                  </div>
                  <button
                    type="button"
                    className="employees-btn-primary"
                    onClick={() => handleReissueLink(true)}
                    disabled={isSubmitting || !employee.active}
                    style={{ display: 'inline-flex', alignItems: 'center', gap: '6px' }}
                  >
                    <IconRefresh size={14} className={isSubmitting ? 'employees-loading-spinner' : ''} />
                    <span>{isSubmitting ? 'Generando...' : 'Reemitir enlace de activación'}</span>
                  </button>
                  {!employee.active && (
                    <p style={{ margin: '6px 0 0 0', fontSize: 'var(--text-xs)', color: 'var(--rose-600, #e11d48)' }}>
                      El colaborador está inactivo. Debe activarlo para reemitir enlaces.
                    </p>
                  )}
                </div>
              ) : (
                <p style={{ margin: 0, fontSize: 'var(--text-xs)', color: 'var(--muted)' }}>
                  La cuenta se encuentra completamente activada. Si el colaborador olvida su contraseña en el futuro,
                  debe utilizar la opción de recuperación desde la pantalla de inicio de sesión.
                </p>
              )}
            </div>
          ) : (
            /* No tiene cuenta: formulario de creación */
            <div>
              {!employee.active ? (
                <div
                  style={{
                    padding: '14px',
                    backgroundColor: 'var(--amber-50, #fffbeb)',
                    border: '1px solid var(--amber-200, #fde68a)',
                    borderRadius: 'var(--radius-md)',
                    color: 'var(--amber-900, #78350f)',
                    fontSize: 'var(--text-sm)',
                    lineHeight: 1.5
                  }}
                >
                  <p style={{ margin: 0, fontWeight: 600 }}>Colaborador inactivo</p>
                  <p style={{ margin: '4px 0 0 0' }}>
                    No es posible crear una cuenta de acceso para un colaborador inactivo.
                    Active el registro del colaborador en el directorio antes de habilitar su acceso.
                  </p>
                </div>
              ) : (
                <form id="create-account-form" onSubmit={handleCreateAccount} className="modal-form employee-account__form">
                  <div className="employee-account__intro"><span>CUENTA DEL COLABORADOR</span><strong>{employee.displayName}</strong><small>{employee.code}</small><p>Se generará un enlace confidencial para que establezca su contraseña.</p></div>

                  {actionError && (
                    <div className="employees-alert employees-alert--warning" role="alert" style={{ marginBottom: '14px' }}>
                      <IconAlertTriangle size={16} />
                      <div style={{ flex: 1 }}>
                        <p style={{ margin: 0 }}>{actionError}</p>
                        {isNetworkRetryCreate && (
                          <button
                            type="button"
                            className="employees-btn-retry"
                            onClick={() => handleCreateAccount()}
                            disabled={isSubmitting}
                            style={{ marginTop: '8px' }}
                          >
                            <IconRefresh size={14} /> Reintentar creación
                          </button>
                        )}
                      </div>
                    </div>
                  )}

                  <div className="modal-field" style={{ marginBottom: '14px' }}>
                    <label htmlFor={emailInputId} className="modal-label" style={{ fontWeight: 600 }}>
                      Correo electrónico de acceso <span style={{ color: 'var(--rose-500)' }}>*</span>
                    </label>
                    <input
                      id={emailInputId}
                      type="email"
                      className={`modal-input ${validationError ? 'modal-input--error' : ''}`}
                      placeholder="ejemplo@empresa.com"
                      value={email}
                      onChange={(e) => handleEmailChange(e.target.value)}
                      disabled={isSubmitting}
                      required
                      maxLength={255}
                      autoComplete="email"
                      aria-invalid={Boolean(validationError)}
                      aria-describedby={validationError ? `${emailInputId}-error` : undefined}
                      autoFocus
                    />
                    {validationError && (
                      <span id={`${emailInputId}-error`} className="modal-field-error" role="alert" style={{ color: 'var(--rose-600, #e11d48)', fontSize: 'var(--text-xs)', marginTop: '4px' }}>
                        {validationError}
                      </span>
                    )}
                  </div>

                  <div className="modal-field" style={{ marginBottom: '14px' }}>
                    <label htmlFor={roleSelectId} className="modal-label" style={{ fontWeight: 600 }}>
                      Rol de acceso <span style={{ color: 'var(--rose-500)' }}>*</span>
                    </label>
                    <select
                      id={roleSelectId}
                      className="modal-select"
                      value={role}
                      onChange={(e) => handleRoleChange(e.target.value as 'COLABORADOR' | 'SUPERVISOR')}
                      disabled={isSubmitting}
                      style={{
                        width: '100%',
                        padding: '8px 12px',
                        border: '1px solid var(--border-subtle)',
                        borderRadius: 'var(--radius-md)',
                        fontSize: 'var(--text-sm)',
                        backgroundColor: 'var(--surface)'
                      }}
                    >
                      <option value="COLABORADOR">Colaborador · Acceso personal</option>
                      <option value="SUPERVISOR">Supervisor · Gestión del equipo</option>
                    </select>
                    <p className="employee-account__role-hint">
                      El rol define los permisos de acceso; el puesto de trabajo se mantiene por separado.
                      {role === 'COLABORADOR' ? ' Puede consultar su horario y registrar asistencia.' : ' Puede gestionar al equipo según sus sedes autorizadas.'}
                    </p>
                  </div>

                  <div className="employee-account__invite">
                    <input
                      id="create-send-email-checkbox"
                      type="checkbox"
                      checked={sendEmail}
                      onChange={(e) => setSendEmail(e.target.checked)}
                      disabled={isSubmitting}
                      style={{ marginTop: '2px', cursor: 'pointer' }}
                    />
                    <label
                      htmlFor="create-send-email-checkbox"
                      style={{ fontSize: 'var(--text-xs)', color: 'var(--ink)', cursor: 'pointer', lineHeight: 1.4 }}
                    >
                      Enviar invitación con enlace de activación al correo{' '}
                      <strong>{email.trim() || 'indicado'}</strong>
                    </label>
                  </div>
                </form>
              )}
            </div>
          )}
        </div>

        <div className="modal-footer">
          {issuedLink ? (
            <button
              type="button"
              className="employees-btn-primary"
              onClick={onClose}
            >
              Listo, cerrar diálogo
            </button>
          ) : !summary?.hasAccount && employee.active && !lostResponseNotice ? (
            <>
              <button
                type="button"
                className="modal-btn-cancel"
                onClick={onClose}
                disabled={isSubmitting}
              >
                Cancelar
              </button>
              <button
                type="submit"
                form="create-account-form"
                className="employees-btn-primary"
                disabled={isSubmitting}
                style={{ display: 'inline-flex', alignItems: 'center', gap: '6px' }}
              >
                <IconLock size={14} />
                <span>{isSubmitting ? 'Creando cuenta...' : isNetworkRetryCreate ? 'Reintentar creación' : 'Crear cuenta y generar enlace'}</span>
              </button>
            </>
          ) : (
            <button
              type="button"
              className="modal-btn-cancel"
              onClick={onClose}
              disabled={isSubmitting}
            >
              Cerrar
            </button>
          )}
        </div>
      </div>
    </ModalBackdrop>,
    document.body
  );
}
