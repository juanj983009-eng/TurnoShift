import {
  useCallback,
  useEffect,
  useId,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type KeyboardEvent
} from 'react';
import { createPortal } from 'react-dom';
import { IconChevronDown, IconClose, IconSearch } from './Icons';
import './SearchableSelect.css';

export interface SearchableSelectProps<T> {
  readonly id?: string;
  readonly label: string;
  readonly items: readonly T[];
  readonly selectedId: string;
  readonly getId: (item: T) => string;
  readonly getLabel: (item: T) => string;
  readonly getMeta: (item: T) => string;
  readonly filterItem?: (item: T, normalizedQuery: string) => boolean;
  readonly placeholder: string;
  readonly emptyCatalogText: string;
  readonly emptySearchText?: (query: string) => string;
  readonly changeLabel?: string;
  readonly listboxLabel: string;
  readonly disabled?: boolean;
  readonly onSelect: (id: string) => void;
  readonly onOpenChange?: (isOpen: boolean) => void;
}

interface DropdownPosition {
  top?: number;
  bottom?: number;
  left: number;
  width: number;
  maxHeight: number;
  placement: 'bottom' | 'top';
}

export function SearchableSelect<T>({
  id,
  label,
  items,
  selectedId,
  getId,
  getLabel,
  getMeta,
  filterItem,
  placeholder,
  emptyCatalogText,
  emptySearchText,
  changeLabel = 'Cambiar',
  listboxLabel,
  disabled = false,
  onSelect,
  onOpenChange
}: SearchableSelectProps<T>) {
  const generatedId = useId();
  const inputId = id || `searchable-select-${generatedId}`;
  const labelId = `${inputId}-label`;
  const listboxId = `${inputId}-listbox`;

  const [query, setQuery] = useState('');
  const [isOpen, setIsOpen] = useState(false);
  const [isSearching, setIsSearching] = useState(false);
  const [activeIndex, setActiveIndex] = useState(-1);
  const [position, setPosition] = useState<DropdownPosition | null>(null);

  const containerRef = useRef<HTMLDivElement | null>(null);
  const inputRef = useRef<HTMLInputElement | null>(null);
  const dropdownRef = useRef<HTMLDivElement | null>(null);
  const optionRefs = useRef<Array<HTMLButtonElement | null>>([]);

  const selectedItem = useMemo(
    () => items.find((item) => getId(item) === selectedId) ?? null,
    [items, selectedId, getId]
  );

  const filteredItems = useMemo(() => {
    const normalized = query.trim().toLowerCase();
    if (!normalized) return items;
    if (filterItem) {
      return items.filter((item) => filterItem(item, normalized));
    }
    return items.filter(
      (item) =>
        getLabel(item).toLowerCase().includes(normalized) ||
        getMeta(item).toLowerCase().includes(normalized)
    );
  }, [items, query, filterItem, getLabel, getMeta]);

  const setOpenState = useCallback(
    (nextOpen: boolean) => {
      setIsOpen(nextOpen);
      onOpenChange?.(nextOpen);
    },
    [onOpenChange]
  );

  const closePicker = useCallback(() => {
    setOpenState(false);
    setIsSearching(false);
    setQuery('');
    setActiveIndex(-1);
  }, [setOpenState]);

  const openSearch = useCallback(() => {
    if (disabled) return;
    setIsSearching(true);
    setOpenState(true);
    setQuery('');
    requestAnimationFrame(() => {
      inputRef.current?.focus();
    });
  }, [disabled, setOpenState]);

  const updatePosition = useCallback(() => {
    const anchor = containerRef.current;
    if (!anchor) return;
    const rect = anchor.getBoundingClientRect();
    const viewportMargin = 10;
    const maxDropdownHeight = 256;
    const minDropdownHeight = 120;

    const width = Math.min(rect.width, window.innerWidth - viewportMargin * 2);
    const left = Math.max(
      viewportMargin,
      Math.min(rect.left, window.innerWidth - width - viewportMargin)
    );

    const spaceBelow = window.innerHeight - rect.bottom - viewportMargin - 4;
    const spaceAbove = rect.top - viewportMargin - 4;
    const openBelow = spaceBelow >= 176 || spaceBelow >= spaceAbove;

    if (openBelow) {
      setPosition({
        placement: 'bottom',
        top: rect.bottom + 4,
        left,
        width,
        maxHeight: Math.min(maxDropdownHeight, Math.max(minDropdownHeight, spaceBelow))
      });
    } else {
      setPosition({
        placement: 'top',
        bottom: window.innerHeight - rect.top + 4,
        left,
        width,
        maxHeight: Math.min(maxDropdownHeight, Math.max(minDropdownHeight, spaceAbove))
      });
    }
  }, []);

  useLayoutEffect(() => {
    if (!isOpen) return;
    updatePosition();

    const handleReposition = () => updatePosition();
    window.addEventListener('resize', handleReposition);
    window.addEventListener('scroll', handleReposition, true);
    return () => {
      window.removeEventListener('resize', handleReposition);
      window.removeEventListener('scroll', handleReposition, true);
    };
  }, [isOpen, updatePosition, filteredItems.length]);

  useEffect(() => {
    if (!isOpen) return;

    const handleOutsidePointer = (e: MouseEvent | TouchEvent) => {
      const target = e.target as Node | null;
      if (!target) return;
      if (containerRef.current?.contains(target) || dropdownRef.current?.contains(target)) {
        return;
      }
      closePicker();
    };

    document.addEventListener('mousedown', handleOutsidePointer);
    document.addEventListener('touchstart', handleOutsidePointer);
    return () => {
      document.removeEventListener('mousedown', handleOutsidePointer);
      document.removeEventListener('touchstart', handleOutsidePointer);
    };
  }, [isOpen, closePicker]);

  useEffect(() => {
    if (!isOpen) {
      setActiveIndex(-1);
      return;
    }
    if (filteredItems.length === 0) {
      setActiveIndex(-1);
      return;
    }
    const selectedIdx = selectedItem
      ? filteredItems.findIndex((item) => getId(item) === getId(selectedItem))
      : -1;
    setActiveIndex(selectedIdx >= 0 ? selectedIdx : 0);
  }, [isOpen, filteredItems, selectedItem, getId]);

  useEffect(() => {
    if (!isOpen || activeIndex < 0) return;
    const optionEl = optionRefs.current[activeIndex];
    optionEl?.scrollIntoView({ block: 'nearest' });
  }, [isOpen, activeIndex]);

  const handleSelectOption = (item: T) => {
    const nextId = getId(item);
    closePicker();
    onSelect(nextId);
  };

  const handleInputKeyDown = (e: KeyboardEvent<HTMLInputElement>) => {
    if (disabled) return;

    if (e.key === 'ArrowDown') {
      e.preventDefault();
      if (!isOpen) {
        setOpenState(true);
        return;
      }
      if (filteredItems.length > 0) {
        setActiveIndex((prev) => (prev + 1) % filteredItems.length);
      }
      return;
    }

    if (e.key === 'ArrowUp') {
      e.preventDefault();
      if (!isOpen) {
        setOpenState(true);
        return;
      }
      if (filteredItems.length > 0) {
        setActiveIndex((prev) => (prev - 1 + filteredItems.length) % filteredItems.length);
      }
      return;
    }

    if (e.key === 'Home' && isOpen && filteredItems.length > 0) {
      e.preventDefault();
      setActiveIndex(0);
      return;
    }

    if (e.key === 'End' && isOpen && filteredItems.length > 0) {
      e.preventDefault();
      setActiveIndex(filteredItems.length - 1);
      return;
    }

    if (e.key === 'Enter' && isOpen && activeIndex >= 0 && activeIndex < filteredItems.length) {
      e.preventDefault();
      handleSelectOption(filteredItems[activeIndex]);
      return;
    }

    if (e.key === 'Escape' && (isOpen || isSearching)) {
      e.preventDefault();
      e.stopPropagation();
      closePicker();
      return;
    }

    if (e.key === 'Tab' && isOpen) {
      closePicker();
    }
  };

  const showSelectedCard = Boolean(selectedItem && !isSearching);
  const activeOptionId =
    isOpen && activeIndex >= 0 && activeIndex < filteredItems.length
      ? `${listboxId}-opt-${activeIndex}`
      : undefined;

  const trimmedQuery = query.trim();
  const emptyMessage =
    items.length === 0
      ? emptyCatalogText
      : emptySearchText
        ? emptySearchText(trimmedQuery)
        : `Sin coincidencias para "${trimmedQuery}".`;

  return (
    <div className="searchable-select">
      <label id={labelId} htmlFor={showSelectedCard ? undefined : inputId} className="config-field__label">
        {label}
      </label>

      <div ref={containerRef} className="searchable-select__control-wrap">
        {showSelectedCard && selectedItem ? (
          <div className={`searchable-select__selected ${disabled ? 'searchable-select__selected--disabled' : ''}`}>
            <button
              type="button"
              className="searchable-select__selected-main"
              onClick={openSearch}
              disabled={disabled}
              aria-labelledby={labelId}
            >
              <span className="searchable-select__selected-name">{getLabel(selectedItem)}</span>
              <span className="searchable-select__selected-meta">{getMeta(selectedItem)}</span>
            </button>
            <button
              type="button"
              className="searchable-select__change-btn"
              onClick={openSearch}
              disabled={disabled}
            >
              {changeLabel}
            </button>
          </div>
        ) : (
          <div className={`searchable-select__input-box ${isOpen ? 'searchable-select__input-box--open' : ''}`}>
            <IconSearch size={15} className="searchable-select__search-icon" aria-hidden="true" />
            <input
              ref={inputRef}
              id={inputId}
              type="text"
              role="combobox"
              aria-labelledby={labelId}
              aria-autocomplete="list"
              aria-expanded={isOpen}
              aria-controls={listboxId}
              aria-activedescendant={activeOptionId}
              className="searchable-select__input"
              placeholder={placeholder}
              value={query}
              disabled={disabled}
              autoComplete="off"
              onFocus={() => {
                if (!disabled) setOpenState(true);
              }}
              onClick={() => {
                if (!disabled && !isOpen) setOpenState(true);
              }}
              onChange={(e) => {
                setQuery(e.target.value);
                if (!isOpen) setOpenState(true);
              }}
              onKeyDown={handleInputKeyDown}
            />
            {query.length > 0 && (
              <button
                type="button"
                className="searchable-select__icon-btn"
                aria-label="Limpiar búsqueda"
                disabled={disabled}
                onMouseDown={(e) => e.preventDefault()}
                onClick={() => {
                  setQuery('');
                  setOpenState(true);
                  inputRef.current?.focus();
                }}
              >
                <IconClose size={14} />
              </button>
            )}
            <button
              type="button"
              className="searchable-select__icon-btn"
              aria-label={isOpen ? 'Ocultar lista' : 'Mostrar lista'}
              disabled={disabled}
              tabIndex={-1}
              onMouseDown={(e) => e.preventDefault()}
              onClick={() => {
                if (isOpen) {
                  closePicker();
                } else {
                  setOpenState(true);
                  inputRef.current?.focus();
                }
              }}
            >
              <IconChevronDown
                size={15}
                className={`searchable-select__chevron ${isOpen ? 'searchable-select__chevron--open' : ''}`}
              />
            </button>
          </div>
        )}
      </div>

      {isOpen &&
        position &&
        createPortal(
          <div
            ref={dropdownRef}
            className={`searchable-select__dropdown searchable-select__dropdown--${position.placement}`}
            style={{
              top: position.top !== undefined ? `${position.top}px` : undefined,
              bottom: position.bottom !== undefined ? `${position.bottom}px` : undefined,
              left: `${position.left}px`,
              width: `${position.width}px`
            }}
          >
            {filteredItems.length === 0 ? (
              <div className="searchable-select__empty" role="status">
                {emptyMessage}
              </div>
            ) : (
              <ul
                id={listboxId}
                className="searchable-select__list"
                role="listbox"
                aria-label={listboxLabel}
                style={{ maxHeight: `${position.maxHeight}px` }}
              >
                {filteredItems.map((item, idx) => {
                  const itemId = getId(item);
                  const isSelected = itemId === selectedId;
                  const isActive = idx === activeIndex;
                  return (
                    <li key={itemId} role="presentation">
                      <button
                        ref={(el) => {
                          optionRefs.current[idx] = el;
                        }}
                        id={`${listboxId}-opt-${idx}`}
                        type="button"
                        role="option"
                        aria-selected={isSelected}
                        tabIndex={-1}
                        className={[
                          'searchable-select__option',
                          isSelected ? 'searchable-select__option--selected' : '',
                          isActive ? 'searchable-select__option--active' : ''
                        ]
                          .filter(Boolean)
                          .join(' ')}
                        onMouseEnter={() => setActiveIndex(idx)}
                        onMouseDown={(e) => e.preventDefault()}
                        onClick={() => handleSelectOption(item)}
                      >
                        <span className="searchable-select__option-name">{getLabel(item)}</span>
                        <span className="searchable-select__option-meta">{getMeta(item)}</span>
                      </button>
                    </li>
                  );
                })}
              </ul>
            )}
          </div>,
          document.body
        )}
    </div>
  );
}
