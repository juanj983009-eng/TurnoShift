import { useEffect, useId, useRef, useState, type KeyboardEvent } from 'react';
import type { AccessibleSiteDto } from '../../types/organization';
import { IconCheck, IconChevronDown } from '../../components/common/Icons';

interface PlanningSiteSelectorProps {
  readonly sites: readonly AccessibleSiteDto[];
  readonly selectedSiteId: string | null;
  readonly disabled?: boolean;
  readonly onChange: (siteId: string) => void;
}

export function PlanningSiteSelector({
  sites,
  selectedSiteId,
  disabled = false,
  onChange
}: PlanningSiteSelectorProps) {
  const [isOpen, setIsOpen] = useState(false);
  const [activeIndex, setActiveIndex] = useState<number>(0);

  const wrapperRef = useRef<HTMLDivElement>(null);
  const triggerRef = useRef<HTMLButtonElement>(null);
  const optionRefs = useRef<Array<HTMLButtonElement | null>>([]);
  const labelId = useId();
  const listboxId = useId();

  const selectedIndex = Math.max(
    0,
    sites.findIndex((s) => s.id === selectedSiteId)
  );
  const selectedSite = sites[selectedIndex] ?? sites[0] ?? null;

  useEffect(() => {
    if (!isOpen) return;
    function handleClickOutside(event: MouseEvent) {
      if (wrapperRef.current && !wrapperRef.current.contains(event.target as Node)) {
        setIsOpen(false);
      }
    }
    document.addEventListener('mousedown', handleClickOutside);
    return () => document.removeEventListener('mousedown', handleClickOutside);
  }, [isOpen]);

  useEffect(() => {
    if (isOpen) {
      const targetIdx = selectedIndex >= 0 ? selectedIndex : 0;
      setActiveIndex(targetIdx);
      window.requestAnimationFrame(() => {
        optionRefs.current[targetIdx]?.focus();
      });
    }
  }, [isOpen, selectedIndex]);

  if (!selectedSite) return null;

  const selectOption = (siteId: string) => {
    onChange(siteId);
    setIsOpen(false);
    window.requestAnimationFrame(() => triggerRef.current?.focus());
  };

  const handleTriggerKeyDown = (e: KeyboardEvent<HTMLButtonElement>) => {
    if (disabled) return;
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp' || e.key === 'Enter' || e.key === ' ') {
      e.preventDefault();
      setIsOpen(true);
    }
  };

  const handleOptionKeyDown = (e: KeyboardEvent<HTMLButtonElement>, index: number) => {
    if (e.key === 'Escape') {
      e.preventDefault();
      setIsOpen(false);
      window.requestAnimationFrame(() => triggerRef.current?.focus());
      return;
    }
    if (e.key === 'Tab') {
      setIsOpen(false);
      return;
    }
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      const next = (index + 1) % sites.length;
      setActiveIndex(next);
      optionRefs.current[next]?.focus();
      return;
    }
    if (e.key === 'ArrowUp') {
      e.preventDefault();
      const prev = (index - 1 + sites.length) % sites.length;
      setActiveIndex(prev);
      optionRefs.current[prev]?.focus();
      return;
    }
    if (e.key === 'Home') {
      e.preventDefault();
      setActiveIndex(0);
      optionRefs.current[0]?.focus();
      return;
    }
    if (e.key === 'End') {
      e.preventDefault();
      const last = sites.length - 1;
      setActiveIndex(last);
      optionRefs.current[last]?.focus();
      return;
    }
    if (e.key === 'Enter' || e.key === ' ') {
      e.preventDefault();
      selectOption(sites[index].id);
    }
  };

  return (
    <div className="planning-site-switcher" ref={wrapperRef}>
      <span id={labelId} className="planning-site-label">
        Sede
      </span>

      <div className="planning-site-dropdown">
        <button
          ref={triggerRef}
          type="button"
          className={`planning-site-trigger ${isOpen ? 'planning-site-trigger--open' : ''}`}
          onClick={() => !disabled && setIsOpen((prev) => !prev)}
          onKeyDown={handleTriggerKeyDown}
          disabled={disabled}
          aria-labelledby={labelId}
          aria-haspopup="listbox"
          aria-expanded={isOpen}
          aria-controls={isOpen ? listboxId : undefined}
          title={selectedSite.name}
        >
          <span className="planning-site-trigger__name">{selectedSite.name}</span>
          {selectedSite.isPrimary && (
            <span className="planning-site-pill-tag">Principal</span>
          )}
          <IconChevronDown
            size={14}
            className={`planning-site-trigger__chevron ${isOpen ? 'planning-site-trigger__chevron--open' : ''}`}
          />
        </button>

        {isOpen && (
          <div
            id={listboxId}
            className="planning-site-menu"
            role="listbox"
            aria-labelledby={labelId}
          >
            {sites.map((site, idx) => {
              const isSelected = site.id === selectedSite.id;
              return (
                <button
                  key={site.id}
                  ref={(el) => {
                    optionRefs.current[idx] = el;
                  }}
                  type="button"
                  role="option"
                  aria-selected={isSelected}
                  tabIndex={activeIndex === idx ? 0 : -1}
                  className={`planning-site-option ${isSelected ? 'planning-site-option--selected' : ''}`}
                  onClick={() => selectOption(site.id)}
                  onKeyDown={(e) => handleOptionKeyDown(e, idx)}
                >
                  <span className="planning-site-option__main">
                    <span className="planning-site-option__name">{site.name}</span>
                    {site.isPrimary && (
                      <span className="planning-site-pill-tag">Principal</span>
                    )}
                  </span>
                  <span className="planning-site-option__check" aria-hidden="true">
                    {isSelected && <IconCheck size={14} />}
                  </span>
                </button>
              );
            })}
          </div>
        )}
      </div>
    </div>
  );
}
