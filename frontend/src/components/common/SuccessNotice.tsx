import { useEffect, useRef } from 'react';
import { IconCheck, IconClose } from './Icons';
import './SuccessNotice.css';

export function SuccessNotice({ message, onDismiss, className = '' }: { readonly message: string | null; readonly onDismiss: () => void; readonly className?: string }) {
  const dismissRef = useRef(onDismiss);
  dismissRef.current = onDismiss;
  useEffect(() => {
    if (!message) return;
    const timer = window.setTimeout(() => dismissRef.current(), 6000);
    return () => window.clearTimeout(timer);
  }, [message]);
  if (!message) return null;
  return <div className={`success-notice ${className}`.trim()} role="status" aria-live="polite">
    <span className="success-notice__icon" aria-hidden="true"><IconCheck size={17} /></span>
    <span className="success-notice__message">{message}</span>
    <button type="button" className="success-notice__close" onClick={onDismiss} aria-label="Cerrar aviso"><IconClose size={16} /></button>
  </div>;
}
