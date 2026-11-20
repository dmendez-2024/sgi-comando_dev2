import {useRef, useState, type KeyboardEvent} from 'react';
import './ThemeSelect.css';

/**
 * Selector de tema del menú de usuario (CAJ-STD-UI-001 §2.4, §5.8, §13): Sistema / Claro / Oscuro.
 * Control segmentado: role="radiogroup", una sola parada de Tab (la opción activa) y flechas para cambiar.
 * La preferencia se guarda en localStorage «cj-theme», la misma clave que lee public/theme-init.js antes de pintar.
 */
type Theme = 'system' | 'light' | 'dark';
const storageKey = 'cj-theme';
const options: ReadonlyArray<{value: Theme; label: string}> = [
  {value: 'system', label: 'Sistema'},
  {value: 'light', label: 'Claro'},
  {value: 'dark', label: 'Oscuro'},
];

function applyTheme(next: Theme) {
  const root = document.documentElement;
  if (next === 'system') delete root.dataset.theme;
  else root.dataset.theme = next;
  try {
    if (next === 'system') window.localStorage.removeItem(storageKey);
    else window.localStorage.setItem(storageKey, next);
  } catch {
    // La preferencia se aplica igual a la página actual.
  }
}

export default function ThemeSelect() {
  const [theme, setTheme] = useState<Theme>(() => {
    const active = document.documentElement.dataset.theme;
    return active === 'light' || active === 'dark' ? active : 'system';
  });
  const refs = useRef<Array<HTMLButtonElement | null>>([]);
  const activeIndex = Math.max(0, options.findIndex(o => o.value === theme));

  function select(index: number) {
    const next = ((index % options.length) + options.length) % options.length;
    applyTheme(options[next].value);
    setTheme(options[next].value);
    refs.current[next]?.focus();
  }

  function onKeyDown(event: KeyboardEvent<HTMLButtonElement>, index: number) {
    if (event.key === 'ArrowRight' || event.key === 'ArrowDown') select(index + 1);
    else if (event.key === 'ArrowLeft' || event.key === 'ArrowUp') select(index - 1);
    else if (event.key === 'Home') select(0);
    else if (event.key === 'End') select(options.length - 1);
    else return;
    event.preventDefault();
  }

  return (
    <div className="cj-segmented cj-segmented--sm" role="radiogroup" aria-label="Tema">
      {options.map((option, i) => (
        <button
          key={option.value}
          ref={el => {refs.current[i] = el;}}
          type="button"
          role="radio"
          aria-checked={i === activeIndex}
          tabIndex={i === activeIndex ? 0 : -1}
          className="cj-segmented__option"
          onClick={() => select(i)}
          onKeyDown={event => onKeyDown(event, i)}
        >
          {option.label}
        </button>
      ))}
    </div>
  );
}
