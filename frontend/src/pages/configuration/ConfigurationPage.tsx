/**
 * TurnoShift — Configuration Page (HU-05)
 * Gestión de la configuración organizacional y sede activa única.
 * Conectado con los contratos reales OpenAPI 3.1 y alineado con Stitch.
 */

import { useState, useEffect, useRef, type FormEvent } from 'react';
import { useAuth } from '../../context/AuthContext';
import { organizationApi } from '../../api/organizationApi';
import organizationArt from '../../assets/illustrations/headers-3d/settings.png';
import { generateIdempotencyKey } from '../../utils/idempotency';
import { ApiProblemError } from '../../types/api';
import type { OrganizationConfigurationResponse } from '../../types/organization';
import {
  IconBuilding,
  IconCheck,
  IconAlertTriangle,
  IconRefresh
} from '../../components/common/Icons';
import OperationalPolicySection from './OperationalPolicySection';
import SitesManagementSection from './SitesManagementSection';
import BreakTypesManagementSection from './BreakTypesManagementSection';
import RotationPatternsSection from './RotationPatternsSection';
import PlanningTemplatesSection from './PlanningTemplatesSection';
import './ConfigurationPage.css';

interface PendingIntent {
  key: string;
  value: string;
}

export default function ConfigurationPage() {
  const { session } = useAuth();
  const isAdmin = session?.user.role === 'ADMINISTRADOR';

  // ── Estado de Carga Inicial ─────────────────────────────────────────────
  const [config, setConfig] = useState<OrganizationConfigurationResponse | null>(null);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [loadError, setLoadError] = useState<ApiProblemError | null>(null);

  // ── Estado de Campos Editables ──────────────────────────────────────────
  const [orgName, setOrgName] = useState<string>('');

  // ── Estados de Guardado y Retroalimentación ──────────────────────────────
  const [isEditingOrg, setIsEditingOrg] = useState<boolean>(false);
  const [isSavingOrg, setIsSavingOrg] = useState<boolean>(false);
  const [orgError, setOrgError] = useState<string | null>(null);
  const [orgSuccess, setOrgSuccess] = useState<string | null>(null);
  const [conflictMessage, setConflictMessage] = useState<string | null>(null);
  const orgInputRef = useRef<HTMLInputElement | null>(null);

  // ── Intenciones de Idempotencia (conservadas ante fallos de red) ────────
  const pendingOrgIntent = useRef<PendingIntent | null>(null);

  // Carga inicial
  const loadConfiguration = async () => {
    setIsLoading(true);
    setLoadError(null);
    try {
      const data = await organizationApi.getConfiguration();
      setConfig(data);
      setOrgName(data.organization.displayName);
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setLoadError(err);
      } else {
        setLoadError(
          new ApiProblemError({
            type: '/problems/unknown',
            title: 'Error inesperado',
            status: 500,
            detail: 'No fue posible cargar la configuración organizacional.'
          })
        );
      }
    } finally {
      setIsLoading(false);
    }
  };

  useEffect(() => {
    loadConfiguration();
  }, []);

  // ── Recarga Manual ante Conflicto 409 ───────────────────────────────────
  const handleReload = async () => {
    setConflictMessage(null);
    setOrgError(null);
    setOrgSuccess(null);
    pendingOrgIntent.current = null;
    await loadConfiguration();
  };

  // ── Guardar Nombre de Organización ──────────────────────────────────────
  const handleSaveOrgName = async (e: FormEvent) => {
    e.preventDefault();
    if (!config || !isAdmin || isSavingOrg) return;

    // Validación en cliente: texto no vacío y máximo 150 caracteres.
    // Sin recortar silenciosamente el valor enviado.
    if (orgName.length === 0) {
      setOrgError('El nombre de la organización no puede estar vacío.');
      return;
    }
    if (orgName.trim().length === 0) {
      setOrgError('El nombre de la organización no puede consistir únicamente en espacios en blanco.');
      return;
    }
    if (orgName.length > 150) {
      setOrgError('El nombre de la organización no puede superar los 150 caracteres.');
      return;
    }

    // Gestión de Idempotencia: reutilizar la clave si es reintento del mismo valor tras fallo de red
    let idempotencyKey: string;
    if (pendingOrgIntent.current && pendingOrgIntent.current.value === orgName) {
      idempotencyKey = pendingOrgIntent.current.key;
    } else {
      idempotencyKey = generateIdempotencyKey();
      pendingOrgIntent.current = { key: idempotencyKey, value: orgName };
    }

    setIsSavingOrg(true);
    setOrgError(null);
    setOrgSuccess(null);
    setConflictMessage(null);

    try {
      const updatedOrg = await organizationApi.updateDisplayName(
        {
          displayName: orgName, // Se envía el valor exacto sin mutación previa
          expectedLockVersion: config.organization.lockVersion
        },
        idempotencyKey
      );

      // Éxito: limpiar intención de guardado
      pendingOrgIntent.current = null;

      // Actualizar estado local con nueva versión de bloqueo
      setConfig((prev) => (prev ? { ...prev, organization: updatedOrg } : null));
      setOrgName(updatedOrg.displayName);
      setIsEditingOrg(false);
      setOrgSuccess('Nombre de la empresa actualizado.');
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        if (err.isNetworkError) {
          // Error de red: conservar pendingOrgIntent para que el reintento use la misma clave
          setOrgError('Error de conexión con el servidor. Puedes reintentar la operación.');
        } else {
          // Respuesta Problem Details definitiva del servidor: limpiar intención
          pendingOrgIntent.current = null;

          if (err.status === 409 || err.code === 'CONCURRENT_MODIFICATION') {
            setConflictMessage(
              err.detail || 'La organización fue modificada concurrentemente por otra sesión. Recarga los datos para continuar.'
            );
          } else if (err.status === 400 && err.fieldErrors.length > 0) {
            const fieldErr = err.fieldErrors.find((f) => f.field === 'displayName');
            setOrgError(fieldErr?.message || err.detail || 'Error de validación al guardar el nombre.');
          } else {
            setOrgError(err.detail || err.title || 'No fue posible actualizar el nombre de la organización.');
          }
        }
      } else {
        setOrgError('Ocurrió un error inesperado al procesar la solicitud.');
      }
    } finally {
      setIsSavingOrg(false);
    }
  };

  // ── Render: Estado de Carga Inicial ──────────────────────────────────────
  if (isLoading) {
    return (
      <div className="configuration-page">
        <div className="config-loading-state" role="status" aria-live="polite">
          <span className="config-spinner-large" aria-hidden="true" />
          <span className="config-loading-text">Cargando configuración organizacional...</span>
        </div>
      </div>
    );
  }

  // ── Render: Error de Carga Inicial ───────────────────────────────────────
  if (loadError || !config) {
    return (
      <div className="configuration-page">
        <div className="config-error-state" role="alert">
          <IconAlertTriangle size={32} className="config-error-icon" />
          <h2 className="config-error-title">No fue posible cargar la configuración</h2>
          <p className="config-error-detail">
            {loadError?.detail || 'Ocurrió un error al obtener la información de la organización desde el servidor.'}
          </p>
          <button type="button" className="config-btn-retry" onClick={loadConfiguration}>
            <IconRefresh size={16} />
            <span>Reintentar carga</span>
          </button>
        </div>
      </div>
    );
  }

  const isOrgModified = orgName !== config.organization.displayName;

  return (
    <div className="configuration-page config-workspace">
      {/* ── Cabecera de Página ───────────────────────────────────────────── */}
      <header className="config-header">
        <img className="config-header__art" src={organizationArt} alt="" />
        <div>
        <h1 className="config-header__title">Configuración</h1>
        <p className="config-header__subtitle">
          Administra la información de tu organización.
        </p>
        </div>
      </header>

      {/* ── Dos columnas independientes (40% / 60%) ── */}
      <div className={`config-workspace__columns ${!isAdmin ? 'config-workspace__columns--single' : ''}`}>
        <div className="config-workspace__column">
          <section className="config-card" aria-labelledby="org-config-title">
        <div className="config-card__header">
          <div className="config-card__icon-box" aria-hidden="true">
            <IconBuilding size={20} />
          </div>
          <div className="config-card__titles">
            <h2 id="org-config-title" className="config-card__title">
              Empresa y sede
            </h2>
          </div>
        </div>

        {/* Banner de Conflicto Concurrente (409) */}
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
              aria-label="Recargar datos actualizados del servidor"
            >
              <IconRefresh size={14} />
              <span>Recargar datos</span>
            </button>
          </div>
        )}

        {/* Dos filas compactas con edición en línea independiente */}
        <div className="config-fields-stack">
          {/* ── Fila 1: Empresa ── */}
          <form className="config-row" onSubmit={handleSaveOrgName} noValidate>
            <div className={`config-row__grid ${isEditingOrg ? 'config-row__grid--editing' : ''}`}>
              <div className="config-row__label-cell">
                <label htmlFor={isEditingOrg ? 'org-display-name' : undefined} className="config-field__label">
                  Empresa
                </label>
              </div>

              <div className="config-row__value-cell">
                {isEditingOrg ? (
                  <input
                    ref={orgInputRef}
                    id="org-display-name"
                    type="text"
                    className={`config-field__input ${orgError ? 'config-field__input--error' : ''}`}
                    value={orgName}
                    onChange={(e) => {
                      setOrgName(e.target.value);
                      if (orgError) setOrgError(null);
                    }}
                    onKeyDown={(e) => {
                      if (e.key === 'Escape' && !isSavingOrg) {
                        setOrgName(config.organization.displayName);
                        setOrgError(null);
                        setIsEditingOrg(false);
                      }
                    }}
                    maxLength={150}
                    disabled={isSavingOrg}
                    aria-invalid={orgError ? 'true' : 'false'}
                    aria-describedby={orgError ? 'org-name-error' : undefined}
                  />
                ) : (
                  <span className="config-row__value-text">{config.organization.displayName}</span>
                )}
              </div>

              <div className="config-row__action-cell">
                {isAdmin && !isEditingOrg && (
                  <button
                    type="button"
                    className="config-btn-edit"
                    aria-label="Editar empresa"
                    onClick={() => {
                      setOrgName(config.organization.displayName);
                      setOrgError(null);
                      setOrgSuccess(null);
                      setIsEditingOrg(true);
                      requestAnimationFrame(() => orgInputRef.current?.focus());
                    }}
                  >
                    Editar
                  </button>
                )}
                {isAdmin && isEditingOrg && (
                  <div className="config-row__edit-actions">
                    <button
                      type="submit"
                      className="config-btn-save"
                      aria-label="Guardar empresa"
                      disabled={!isOrgModified || isSavingOrg || orgName.trim().length === 0}
                    >
                      {isSavingOrg ? (
                        <>
                          <span className="config-btn-spinner" aria-hidden="true" />
                          <span>...</span>
                        </>
                      ) : (
                        <span>Guardar</span>
                      )}
                    </button>
                    <button
                      type="button"
                      className="config-btn-cancel"
                      aria-label="Cancelar edición de empresa"
                      disabled={isSavingOrg}
                      onClick={() => {
                        setOrgName(config.organization.displayName);
                        setOrgError(null);
                        setIsEditingOrg(false);
                      }}
                    >
                      Cancelar
                    </button>
                  </div>
                )}
              </div>
            </div>

            {(orgError || orgSuccess) && (
              <div className="config-row__feedback">
                {orgError && (
                  <p id="org-name-error" className="config-field__error" role="alert">
                    {orgError}
                  </p>
                )}
                {orgSuccess && !orgError && (
                  <p className="config-field__success" role="status" aria-live="polite">
                    <IconCheck size={14} aria-hidden="true" />
                    <span>{orgSuccess}</span>
                  </p>
                )}
              </div>
            )}
          </form>

          {/* ── Fila 2: Sede principal (referencia; edición centralizada en Sedes y autorizaciones) ── */}
          <div className="config-row">
            <div className="config-row__grid">
              <div className="config-row__label-cell">
                <span className="config-field__label">
                  Sede principal
                </span>
              </div>

              <div className="config-row__value-cell">
                <div className="config-row__value-inline">
                  <span className="config-row__value-text">{config.activeSite.name}</span>
                  <span className="config-badge config-badge--code" title="Código inmutable de la sede">
                    {config.activeSite.code.toUpperCase() === 'PRINCIPAL' ? 'Principal' : config.activeSite.code}
                  </span>
                </div>
              </div>

              <div className="config-row__action-cell" />
            </div>
          </div>
        </div>
      </section>

          <OperationalPolicySection isAdmin={isAdmin} />
        </div>

        {isAdmin && (
          <div className="config-workspace__column">
            <SitesManagementSection isAdmin={isAdmin} onSiteUpdated={loadConfiguration} />
            <PlanningTemplatesSection isAdmin={isAdmin} />
          </div>
        )}
      </div>

      {/* ── Fila inferior 4:1: Tipos de pausa + Ciclos rotativos ── */}
      {isAdmin && (
        <div className="config-workspace__bottom-row">
          <BreakTypesManagementSection isAdmin={isAdmin} />
          <RotationPatternsSection isAdmin={isAdmin} />
        </div>
      )}
    </div>
  );
}
