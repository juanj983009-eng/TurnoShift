import { useAuth } from '../../context/AuthContext';
import { useRouter } from '../routing/Router';
import { getRouteSectionTitle } from '../routing/routeTitles';
import { IconBuilding, IconClock, IconMenu } from '../common/Icons';
import { NotificationBell } from '../notifications/NotificationBell';
import { AccountMenu } from './AccountMenu';
import './AppHeader.css';

interface AppHeaderProps {
  readonly onToggleSidebar?: () => void;
}

export function AppHeader({ onToggleSidebar }: AppHeaderProps) {
  const { session } = useAuth();
  const { currentPath } = useRouter();

  if (!session) return null;

  const getSectionTitle = (path: string): string => {
    return getRouteSectionTitle(path) ?? 'Panel';
  };

  return (
    <header className="app-header">
      <div className="app-header__left">
        <button
          type="button"
          className="app-header__mobile-toggle"
          onClick={onToggleSidebar}
          aria-label="Alternar menú de navegación"
        >
          <IconMenu size={20} />
        </button>

        <nav aria-label="Ruta de navegación" className="app-header__breadcrumbs">
          <span className="app-header__brand-symbol" aria-hidden="true"><i /><i /><i /><i /></span>
          <span className="app-header__breadcrumb-item app-header__breadcrumb-item--brand">TurnoShift</span>
          <span className="app-header__breadcrumb-divider" aria-hidden="true" />
          <span className="app-header__breadcrumb-item">Operaciones</span>
          <span className="app-header__breadcrumb-sep" aria-hidden="true">›</span>
          <span className="app-header__breadcrumb-item app-header__breadcrumb-item--current" aria-current="page">
            {getSectionTitle(currentPath)}
          </span>
        </nav>
      </div>

      <div className="app-header__right">
        {/* Organización y Zona Horaria reales */}
        <div className="app-header__org-pill" title={`Organización: ${session.organization.displayName}`}>
          <IconBuilding size={16} className="app-header__pill-icon" />
          <span className="app-header__org-name">{session.organization.displayName}</span>
        </div>
        <div className="app-header__tz-pill" title={`Zona horaria configurada: ${session.organization.timeZone}`}>
          <IconClock size={15} className="app-header__pill-icon" />
          <span>{session.organization.timeZone}</span>
        </div>

        {/* Notificaciones internas */}
        <NotificationBell employeeId={session.user.employeeId} />

        {/* Menú de cuenta */}
        <AccountMenu />
      </div>
    </header>
  );
}
