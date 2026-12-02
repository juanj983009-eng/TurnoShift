import { useState, useEffect, useRef, useCallback, useId } from 'react';
import { useAuth } from '../../context/AuthContext';
import { authApi } from '../../api/authApi';
import { organizationApi } from '../../api/organizationApi';
import { ApiProblemError } from '../../types/api';
import {
  IconBuilding,
  IconCheck,
  IconChevronDown,
  IconLock,
  IconLogout
} from '../common/Icons';
import adminDemoPhoto from '../../assets/admin-demo.jpg';
import './AccountMenu.css';

function getInitials(name: string): string {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return 'TS';
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase();
  return `${parts[0][0]}${parts[parts.length - 1][0]}`.toUpperCase();
}

function getRoleLabel(role: string): string {
  switch (role) {
    case 'ADMINISTRADOR':
      return 'Administrador';
    case 'SUPERVISOR':
      return 'Supervisor';
    case 'COLABORADOR':
      return 'Colaborador';
    default:
      return role;
  }
}

export function AccountMenu() {
  const { session, logout } = useAuth();
  const [isOpen, setIsOpen] = useState(false);
  const [isLoggingOut, setIsLoggingOut] = useState(false);
  const [logoutError, setLogoutError] = useState<string | null>(null);
  const [consultedSiteName, setConsultedSiteName] = useState<string | null>(null);

  const [isRequestingPassword, setIsRequestingPassword] = useState(false);
  const [passwordMsg, setPasswordMsg] = useState<string | null>(null);
  const [passwordLink, setPasswordLink] = useState<string | null>(null);
  const [passwordErr, setPasswordErr] = useState<string | null>(null);

  const wrapperRef = useRef<HTMLDivElement>(null);
  const triggerRef = useRef<HTMLButtonElement>(null);
  const panelId = useId();

  const closeMenu = useCallback((restoreFocus = false) => {
    setIsOpen(false);
    if (restoreFocus) {
      window.requestAnimationFrame(() => triggerRef.current?.focus());
    }
  }, []);

  useEffect(() => {
    const onCloseEvent = () => closeMenu(false);
    window.addEventListener('turnoshift:close-account-menu', onCloseEvent);
    return () => window.removeEventListener('turnoshift:close-account-menu', onCloseEvent);
  }, [closeMenu]);

  useEffect(() => {
    if (!isOpen) return;
    function handleClickOutside(event: MouseEvent) {
      if (wrapperRef.current && !wrapperRef.current.contains(event.target as Node)) {
        closeMenu(false);
      }
    }
    function handleKeyDown(event: KeyboardEvent) {
      if (event.key === 'Escape') {
        event.stopPropagation();
        closeMenu(true);
      }
    }
    document.addEventListener('mousedown', handleClickOutside);
    document.addEventListener('keydown', handleKeyDown);
    return () => {
      document.removeEventListener('mousedown', handleClickOutside);
      document.removeEventListener('keydown', handleKeyDown);
    };
  }, [isOpen, closeMenu]);

  // Resolver la sede actualmente consultada si el usuario trabaja en varias sedes
  useEffect(() => {
    if (!isOpen || !session) return;
    const sites = session.user.authorizedSiteNames ?? [];
    if (sites.length <= 1 || session.user.role === 'COLABORADOR') {
      setConsultedSiteName(null);
      return;
    }

    const siteIdParam = new URLSearchParams(window.location.search).get('siteId');
    if (!siteIdParam) {
      setConsultedSiteName(null);
      return;
    }

    let cancelled = false;
    organizationApi
      .listAccessibleSites()
      .then((accessible) => {
        if (cancelled) return;
        const match = accessible.find((s) => s.id === siteIdParam);
        setConsultedSiteName(match ? match.name : null);
      })
      .catch(() => {
        if (!cancelled) setConsultedSiteName(null);
      });

    return () => {
      cancelled = true;
    };
  }, [isOpen, session]);

  if (!session) return null;

  const showDemoPhoto =
    session.user.role === 'ADMINISTRADOR' &&
    session.user.email?.toLowerCase() === 'admin.demo@turnoshift.local' &&
    session.organization.code === 'DEMO-2026';

  const initials = getInitials(session.user.displayName);
  const roleLabel = getRoleLabel(session.user.role);
  const authorizedSites = session.user.authorizedSiteNames ?? [];
  const primarySiteName = session.user.primarySiteName ?? null;
  const isMultiSite = authorizedSites.length > 1;
  const canRequestPasswordChange = Boolean(session.organization.code && session.user.email);

  const handleToggle = () => {
    if (!isOpen) {
      window.dispatchEvent(new CustomEvent('turnoshift:close-notifications'));
      setLogoutError(null);
      setPasswordErr(null);
    }
    setIsOpen((prev) => !prev);
  };

  const handleLogout = async () => {
    setLogoutError(null);
    setIsLoggingOut(true);
    try {
      await logout();
    } catch {
      setLogoutError('No se pudo cerrar la sesión. Reintenta.');
      setIsLoggingOut(false);
    }
  };

  const handlePasswordResetRequest = async () => {
    if (!session.organization.code || !session.user.email || isRequestingPassword) return;
    setIsRequestingPassword(true);
    setPasswordErr(null);
    setPasswordMsg(null);
    setPasswordLink(null);
    try {
      const res = await authApi.requestPasswordReset({
        organizationCode: session.organization.code,
        email: session.user.email
      });
      setPasswordMsg(res.message || 'Instrucciones enviadas.');
      if (res.resetLink) {
        setPasswordLink(res.resetLink);
      }
    } catch (err) {
      if (err instanceof ApiProblemError) {
        setPasswordErr(err.detail || err.title);
      } else {
        setPasswordErr('No se pudo iniciar el cambio de contraseña.');
      }
    } finally {
      setIsRequestingPassword(false);
    }
  };

  return (
    <div className="account-menu" ref={wrapperRef}>
      <button
        ref={triggerRef}
        type="button"
        className={`app-header__user-block account-menu__trigger ${isOpen ? 'account-menu__trigger--active' : ''}`}
        onClick={handleToggle}
        aria-expanded={isOpen}
        aria-haspopup="dialog"
        aria-controls={isOpen ? panelId : undefined}
        aria-label={`Mi cuenta: ${session.user.displayName}`}
      >
        <span className="app-header__avatar" aria-hidden="true">
          {showDemoPhoto ? (
            <img className="app-header__avatar-image" src={adminDemoPhoto} alt="" />
          ) : (
            <span className="account-menu__initials">{initials}</span>
          )}
        </span>
        <div className="app-header__user-copy">
          <span className="app-header__user-name" title={session.user.displayName}>
            {session.user.displayName}
          </span>
          <span className="app-header__user-role">{roleLabel}</span>
        </div>
        <IconChevronDown
          size={14}
          className={`account-menu__chevron ${isOpen ? 'account-menu__chevron--open' : ''}`}
        />
      </button>

      {isOpen && (
        <>
          <div className="account-menu__backdrop" onClick={() => closeMenu(false)} aria-hidden="true" />
          <section
            id={panelId}
            className="account-menu__panel"
            role="dialog"
            aria-label="Mi cuenta"
          >
            <div className="account-menu__sheet-handle" aria-hidden="true" />

            {/* Cabecera de perfil con portada degradada y avatar superpuesto */}
            <div className="account-menu__cover">
              <span className="account-menu__cover-label">Mi cuenta</span>
            </div>

            <div className="account-menu__identity">
              <div className="account-menu__avatar-lg" aria-hidden="true">
                {showDemoPhoto ? (
                  <img className="app-header__avatar-image" src={adminDemoPhoto} alt="" />
                ) : (
                  <span>{initials}</span>
                )}
              </div>
              <div className="account-menu__identity-text">
                <div className="account-menu__name-row">
                  <strong className="account-menu__name">{session.user.displayName}</strong>
                  <span className="account-menu__role-badge">{roleLabel}</span>
                </div>
                {session.user.email && (
                  <p className="account-menu__email" title={session.user.email}>
                    {session.user.email}
                  </p>
                )}
              </div>
            </div>

            <div className="account-menu__body">
              {/* Datos de la cuenta */}
              <div className="account-menu__section">
                <h3 className="account-menu__section-title">Datos de la cuenta</h3>
                <dl className="account-menu__facts">
                  <div className="account-menu__fact">
                    <dt>
                      <IconBuilding size={13} />
                      <span>Organización</span>
                    </dt>
                    <dd>
                      {session.organization.displayName}
                      {session.organization.code ? ` (${session.organization.code})` : ''}
                    </dd>
                  </div>

                  {primarySiteName && (
                    <div className="account-menu__fact">
                      <dt>Sede principal</dt>
                      <dd>{primarySiteName}</dd>
                    </div>
                  )}

                  {isMultiSite && (
                    <div className="account-menu__fact">
                      <dt>{consultedSiteName ? 'Sede en consulta' : 'Sedes autorizadas'}</dt>
                      <dd>
                        {consultedSiteName || authorizedSites.join(' · ')}
                      </dd>
                    </div>
                  )}
                </dl>
              </div>

              {/* Sección compacta Seguridad */}
              {canRequestPasswordChange && (
                <div className="account-menu__section">
                  <h3 className="account-menu__section-title">Seguridad</h3>
                  <div className="account-menu__security-row">
                    <div className="account-menu__security-copy">
                      <IconLock size={14} />
                      <span>Contraseña de acceso</span>
                    </div>
                    <button
                      type="button"
                      className="account-menu__security-btn"
                      onClick={handlePasswordResetRequest}
                      disabled={isRequestingPassword}
                    >
                      <IconLock size={13} />
                      <span>{isRequestingPassword ? 'Generando…' : 'Cambiar contraseña'}</span>
                    </button>
                  </div>
                  {passwordMsg && (
                    <div className="account-menu__feedback account-menu__feedback--ok" role="status">
                      <IconCheck size={13} />
                      <span>{passwordMsg}</span>
                      {passwordLink && (
                        <a className="account-menu__reset-link" href={passwordLink}>
                          Abrir enlace de cambio
                        </a>
                      )}
                    </div>
                  )}
                  {passwordErr && (
                    <div className="account-menu__feedback account-menu__feedback--err" role="alert">
                      <span>{passwordErr}</span>
                    </div>
                  )}
                </div>
              )}
            </div>

            {/* Pie con Cerrar sesión */}
            <div className="account-menu__footer">
              {logoutError && (
                <p className="account-menu__logout-error" role="alert">
                  {logoutError}
                </p>
              )}
              <button
                type="button"
                className="account-menu__logout-btn"
                onClick={handleLogout}
                disabled={isLoggingOut}
              >
                <IconLogout size={15} />
                <span>{isLoggingOut ? 'Cerrando sesión…' : 'Cerrar sesión'}</span>
              </button>
            </div>
          </section>
        </>
      )}
    </div>
  );
}
