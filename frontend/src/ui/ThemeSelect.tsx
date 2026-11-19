import {useId, useState} from 'react';
import {Monitor, Moon, Sun} from 'lucide-react';

type Theme = 'system' | 'light' | 'dark';
const storageKey = 'cj-theme';
const modes = [
  {value: 'light', label: 'claro', Icon: Sun},
  {value: 'dark', label: 'oscuro', Icon: Moon},
] as const;

export default function ThemeSelect() {
  const groupName = useId();
  const [theme, setTheme] = useState<Theme>(() => {
    const active = document.documentElement.dataset.theme;
    return active === 'light' || active === 'dark' ? active : 'system';
  });

  function changeTheme(next: Theme) {
    const root = document.documentElement;
    if (next === 'system') delete root.dataset.theme;
    else root.dataset.theme = next;
    setTheme(next);

    try {
      if (next === 'system') window.localStorage.removeItem(storageKey);
      else window.localStorage.setItem(storageKey, next);
    } catch {
      // The preference still applies to the current page.
    }
  }

  return (
    <fieldset className="cj-theme-select">
      <legend className="sr-only">Tema</legend>
      <label title="Usar el tema del sistema">
        <input className="sr-only" type="radio" name={groupName} value="system" checked={theme === 'system'} onChange={() => changeTheme('system')} />
        <span className="cj-theme-option cj-theme-option--system">
          <Monitor size={16} aria-hidden="true" />
          <span className="sr-only">Sistema</span>
        </span>
      </label>
      <div className="cj-theme-segments">
        {modes.map(({value, label, Icon}) => (
          <label key={value}>
            <input className="sr-only" type="radio" name={groupName} value={value} aria-label={`Modo ${label}`} checked={theme === value} onChange={() => changeTheme(value)} />
            <span className="cj-theme-option">
              <Icon size={16} aria-hidden="true" />
              <span className="cj-theme-option-label"><span className="cj-theme-option-prefix">Modo </span>{label}</span>
            </span>
          </label>
        ))}
      </div>
    </fieldset>
  );
}
