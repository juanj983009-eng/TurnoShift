import { useEffect, useRef, useState, type ReactNode } from 'react';
import { AppSidebar } from './AppSidebar';
import { AppHeader } from './AppHeader';
import './AppLayout.css';
import './PageHeaders.css';

interface AppLayoutProps {
  readonly children: ReactNode;
}

type FrameCorner = 'top-left' | 'top-right' | 'bottom-left' | 'bottom-right';

const CORNER_PROXIMITY_PX = 96;

export function AppLayout({ children }: AppLayoutProps) {
  const [isSidebarOpen, setIsSidebarOpen] = useState<boolean>(false);
  const [activeCorner, setActiveCorner] = useState<FrameCorner | null>(null);
  const layoutRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    if (typeof window === 'undefined' || !window.matchMedia) return;

    const pointerQuery = window.matchMedia('(hover: hover) and (pointer: fine)');
    const motionQuery = window.matchMedia('(prefers-reduced-motion: reduce)');
    if (!pointerQuery.matches || motionQuery.matches) {
      setActiveCorner(null);
      return;
    }

    let rafId = 0;

    const updateCorner = (clientX: number, clientY: number) => {
      const el = layoutRef.current;
      if (!el) return;
      const rect = el.getBoundingClientRect();
      if (rect.width === 0 || rect.height === 0) return;

      const corners: ReadonlyArray<{ id: FrameCorner; x: number; y: number }> = [
        { id: 'top-left', x: rect.left, y: rect.top },
        { id: 'top-right', x: rect.right, y: rect.top },
        { id: 'bottom-left', x: rect.left, y: rect.bottom },
        { id: 'bottom-right', x: rect.right, y: rect.bottom }
      ];

      let closest: FrameCorner | null = null;
      let minDist = CORNER_PROXIMITY_PX;

      for (const c of corners) {
        const dist = Math.hypot(clientX - c.x, clientY - c.y);
        if (dist <= minDist) {
          minDist = dist;
          closest = c.id;
        }
      }

      setActiveCorner((prev) => (prev === closest ? prev : closest));
    };

    const handleMouseMove = (e: MouseEvent) => {
      if (rafId) window.cancelAnimationFrame(rafId);
      rafId = window.requestAnimationFrame(() => updateCorner(e.clientX, e.clientY));
    };

    const handleClear = () => {
      if (rafId) window.cancelAnimationFrame(rafId);
      setActiveCorner(null);
    };

    window.addEventListener('mousemove', handleMouseMove, { passive: true });
    document.addEventListener('mouseleave', handleClear);
    window.addEventListener('blur', handleClear);

    return () => {
      if (rafId) window.cancelAnimationFrame(rafId);
      window.removeEventListener('mousemove', handleMouseMove);
      document.removeEventListener('mouseleave', handleClear);
      window.removeEventListener('blur', handleClear);
    };
  }, []);

  const toggleSidebar = () => {
    setIsSidebarOpen((prev) => !prev);
  };

  const closeSidebar = () => {
    setIsSidebarOpen(false);
  };

  return (
    <div className="app-layout" ref={layoutRef}>
      {/* Capa decorativa de reflejo en esquinas (no intercepta eventos) */}
      <div
        className="app-layout__corner-sheen"
        data-corner={activeCorner ?? undefined}
        aria-hidden="true"
      >
        <span className="app-layout__corner-fold app-layout__corner-fold--tl" />
        <span className="app-layout__corner-fold app-layout__corner-fold--tr" />
        <span className="app-layout__corner-fold app-layout__corner-fold--bl" />
        <span className="app-layout__corner-fold app-layout__corner-fold--br" />
      </div>
      {/* Sidebar de navegación */}
      <AppSidebar isOpen={isSidebarOpen} onClose={closeSidebar} />

      {/* Backdrop para cerrar el menú en dispositivos móviles */}
      {isSidebarOpen && (
        <div
          className="app-layout__backdrop"
          onClick={closeSidebar}
          aria-hidden="true"
        />
      )}

      {/* Área principal */}
      <div className="app-layout__main">
        <AppHeader onToggleSidebar={toggleSidebar} />
        <main className="app-layout__content">
          {children}
        </main>
      </div>
    </div>
  );
}
