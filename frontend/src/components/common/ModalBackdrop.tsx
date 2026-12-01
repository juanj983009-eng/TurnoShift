import { useEffect, useRef, type ComponentPropsWithoutRef, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import './ModalDialog.css';

export type ModalTone = 'violet' | 'blue' | 'teal' | 'amber' | 'coral';

export interface ModalBackdropProps extends ComponentPropsWithoutRef<'div'> {
  tone?: ModalTone;
  onClose?: () => void;
  restoreFocus?: boolean;
}

export function ModalHeaderIcon({
  children,
  className = ''
}: {
  children: ReactNode;
  className?: string;
}) {
  return (
    <span className={`modal-header__icon ${className}`.trim()} aria-hidden="true">
      {children}
    </span>
  );
}

export function ModalBackdrop({
  tone = 'violet',
  onClose,
  restoreFocus = true,
  ...props
}: ModalBackdropProps) {
  const previousFocusRef = useRef<HTMLElement | null>(null);

  useEffect(() => {
    previousFocusRef.current = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    return () => {
      if (!restoreFocus) return;
      const target = previousFocusRef.current;
      if (target && document.contains(target)) {
        requestAnimationFrame(() => {
          if (document.activeElement === document.body || !document.activeElement) {
            target.focus();
          }
        });
      }
    };
  }, [restoreFocus]);

  useEffect(() => {
    if (!onClose) return;
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.preventDefault();
        onClose();
      }
    };
    document.addEventListener('keydown', handleKeyDown);
    return () => document.removeEventListener('keydown', handleKeyDown);
  }, [onClose]);

  return createPortal(<div data-modal-tone={tone} {...props} />, document.body);
}
