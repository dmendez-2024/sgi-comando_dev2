import {useId, useRef, useState, type KeyboardEvent} from 'react';
import {createPortal} from 'react-dom';
import {CalendarDays, ChevronLeft, ChevronRight, X} from 'lucide-react';
import {useModal} from './useModal';
import {Select} from './Field';
import './Dialog.css';
import './DateInput.css';
import {dateFormatter} from '../lib/format';

const datePattern = /^(\d{2})\/(\d{2})\/(\d{4})$/;
const monthLabel = dateFormatter('es', {month: 'long', year: 'numeric', timeZone: 'UTC'});
const monthName = dateFormatter('es', {month: 'long', timeZone: 'UTC'});
const months = Array.from({length: 12}, (_, month) => monthName.format(utcDate(2000, month, 1)));
const dayLabel = dateFormatter('es', {dateStyle: 'full', timeZone: 'UTC'});
const weekdays = ['Lu', 'Ma', 'Mi', 'Ju', 'Vi', 'Sá', 'Do'];
const pad = (value: number) => String(value).padStart(2, '0');

function utcDate(year: number, month: number, day: number) {
  const date = new Date(0);
  date.setUTCFullYear(year, month, day);
  return date;
}

function civilDate(text: string) {
  const match = datePattern.exec(text.trim());
  if (!match) return null;
  const day = Number(match[1]);
  const month = Number(match[2]) - 1;
  const year = Number(match[3]);
  const date = utcDate(year, month, day);
  return year > 0 && date.getUTCMonth() === month && date.getUTCDate() === day ? date : null;
}

function dateText(date: Date) {
  return `${pad(date.getUTCDate())}/${pad(date.getUTCMonth() + 1)}/${String(date.getUTCFullYear()).padStart(4, '0')}`;
}

function localParts(value: string | null, dateOnly: boolean) {
  if (dateOnly && value) {
    const [year, month, day] = value.split('-');
    return {date: `${day}/${month}/${year}`, time: ''};
  }
  const date = value ? new Date(value) : null;
  if (!date || Number.isNaN(date.getTime())) return {date: '', time: ''};
  return {
    date: dateText(utcDate(date.getFullYear(), date.getMonth(), date.getDate())),
    time: `${pad(date.getHours())}:${pad(date.getMinutes())}`,
  };
}

function instant(date: Date | null, time: string) {
  if (!date || !time) return null;
  const [hour, minute] = time.split(':').map(Number);
  if (hour > 23 || minute > 59) return null;
  const local = new Date(`${date.toISOString().slice(0, 10)}T${time}`);
  if (local.getHours() !== hour || local.getMinutes() !== minute) return null;
  return local.toISOString();
}

function weekday(date: Date) {
  return (date.getUTCDay() + 6) % 7;
}

function shiftDay(date: Date, days: number) {
  return utcDate(date.getUTCFullYear(), date.getUTCMonth(), date.getUTCDate() + days);
}

function shiftMonth(date: Date, months: number) {
  const year = date.getUTCFullYear();
  const month = date.getUTCMonth() + months;
  return utcDate(year, month, Math.min(date.getUTCDate(), utcDate(year, month + 1, 0).getUTCDate()));
}

type CalendarProps = {label: string; selected: Date | null; onSelect: (date: Date) => void; onClose: () => void};

function DateCalendar({label, selected, onSelect, onClose}: CalendarProps) {
  const now = new Date();
  const today = utcDate(now.getFullYear(), now.getMonth(), now.getDate());
  const [active, setActive] = useState(selected ?? today);
  const [yearDraft, setYearDraft] = useState<string | null>(null);
  const dialog = useRef<HTMLDivElement>(null);
  const activeDay = useRef<HTMLButtonElement>(null);
  const titleId = useId();
  const monthId = useId();
  const yearId = useId();
  useModal(dialog, activeDay, onClose);

  const year = active.getUTCFullYear();
  const month = active.getUTCMonth();
  const offset = weekday(utcDate(year, month, 1));
  const dayCount = utcDate(year, month + 1, 0).getUTCDate();
  const weeks = Math.ceil((offset + dayCount) / weekdays.length);
  const heading = monthLabel.format(active);

  function commitYear(draft: string | null) {
    const nextYear = Number(draft);
    if (nextYear >= 1 && nextYear <= 9999) {
      setActive(previous => shiftMonth(previous, (nextYear - previous.getUTCFullYear()) * 12));
    }
    setYearDraft(null);
  }

  function moveFocus(event: KeyboardEvent<HTMLTableElement>) {
    const days: Record<string, number> = {ArrowLeft: -1, ArrowRight: 1, ArrowUp: -7, ArrowDown: 7, Home: -weekday(active), End: 6 - weekday(active)};
    let next: Date;
    if (event.key in days) next = shiftDay(active, days[event.key]);
    else if (event.key === 'PageUp' || event.key === 'PageDown') next = shiftMonth(active, event.key === 'PageUp' ? -1 : 1);
    else return;
    event.preventDefault();
    if (next.getUTCFullYear() < 1 || next.getUTCFullYear() > 9999) return;
    setActive(next);
    requestAnimationFrame(() => activeDay.current?.focus());
  }

  return createPortal(
    <div className="cj-dialog__layer">
      <div className="cj-dialog__backdrop" data-cj-modal-backdrop="" data-state="open" onMouseDown={onClose}/>
      <div ref={dialog} className="cj-dialog cj-dialog--sm cj-date-input__dialog" data-state="open" role="dialog" aria-modal="true" aria-labelledby={titleId}>
        <div className="cj-dialog__header">
          <h2 id={titleId} className="cj-dialog__title">{label}</h2>
          <button type="button" className="cj-date-input__icon" onClick={onClose} aria-label="Cerrar calendario"><X size={16} aria-hidden="true"/></button>
        </div>
        <div className="cj-dialog__body">
          <div className="cj-date-input__month">
            <button type="button" className="cj-date-input__icon" disabled={year === 1 && month === 0} onClick={() => setActive(previous => shiftMonth(previous, -1))} aria-label="Mes anterior"><ChevronLeft size={16} aria-hidden="true"/></button>
            <Select id={monthId} className="cj-date-input__period" label="Mes" value={String(month)} onChange={event => {
              const nextMonth = Number(event.currentTarget.value);
                setActive(previous => shiftMonth(previous, nextMonth - previous.getUTCMonth()));
            }} options={months.map((name, index) => ({value: String(index), label: name}))}/>
            <div className="cj-date-input__period">
              <label htmlFor={yearId}>Año</label>
              <input id={yearId} type="text" inputMode="numeric" maxLength={4} value={yearDraft ?? String(year)}
                aria-describedby={`${yearId}-help`}
                onFocus={event => event.currentTarget.select()}
                onChange={event => {
                  const draft = event.currentTarget.value.replace(/\D/g, '');
                  if (draft.length === 4 && Number(draft) > 0) commitYear(draft);
                  else setYearDraft(draft);
                }}
                onBlur={() => commitYear(yearDraft)} onKeyDown={event => {
                  if (event.key !== 'Enter') return;
                  event.preventDefault();
                  commitYear(yearDraft);
                  requestAnimationFrame(() => activeDay.current?.focus());
                }}/>
            </div>
            <button type="button" className="cj-date-input__icon" disabled={year === 9999 && month === 11} onClick={() => setActive(previous => shiftMonth(previous, 1))} aria-label="Mes siguiente"><ChevronRight size={16} aria-hidden="true"/></button>
            <small id={`${yearId}-help`} className="cj-date-input__year-help">Escriba el año, por ejemplo 2002.</small>
          </div>
          <span className="sr-only" aria-live="polite">{heading}</span>
          <table className="cj-date-input__calendar" role="grid" aria-label={heading} onKeyDown={moveFocus}>
            <caption className="sr-only">{heading}</caption>
            <thead><tr>{weekdays.map(day => <th scope="col" key={day}>{day}</th>)}</tr></thead>
            <tbody>{Array.from({length: weeks}, (_, week) => (
              <tr key={week}>{weekdays.map((name, column) => {
                const day = week * weekdays.length + column + 1 - offset;
                if (day < 1 || day > dayCount) return <td key={name} aria-hidden="true"/>;
                const date = utcDate(year, month, day);
                const focused = day === active.getUTCDate();
                return <td key={name} aria-selected={date.getTime() === selected?.getTime()}>
                  <button type="button" ref={focused ? activeDay : undefined} tabIndex={focused ? 0 : -1} aria-label={dayLabel.format(date)}
                    aria-current={date.getTime() === today.getTime() ? 'date' : undefined} onClick={() => onSelect(date)}>{day}</button>
                </td>;
              })}</tr>
            ))}</tbody>
          </table>
        </div>
      </div>
    </div>,
    document.getElementById('cj-layers') ?? document.body,
  );
}

type Props = {
  label: string;
  value: string | null;
  onValueChange: (value: string | null) => void;
  onDateValidityChange?: (valid: boolean) => void;
  mode?: 'date' | 'datetime';
  disabled?: boolean;
  dateError?: string;
};

/** Devuelve una fecha civil YYYY-MM-DD o un instante ISO en modo fecha y hora. */
export function DateInput({label, value, onValueChange, onDateValidityChange, mode = 'datetime', disabled = false, dateError}: Props) {
  const id = useId();
  const dateOnly = mode === 'date';
  const [externalValue, setExternalValue] = useState(value);
  const [parts, setParts] = useState(() => localParts(value, dateOnly));
  const [dateTouched, setDateTouched] = useState(false);
  const [open, setOpen] = useState(false);
  if (value !== externalValue) {
    setExternalValue(value);
    setParts(localParts(value, dateOnly));
    setDateTouched(false);
  }
  const calendarLabel = `Elegir fecha: ${label}`;
  const selectedDate = civilDate(parts.date);
  const invalidDate = dateTouched && Boolean(parts.date.trim()) && !selectedDate;
  const dateMessage = dateError || (invalidDate ? 'Ingrese una fecha válida.' : '');
  const invalidTime = Boolean(selectedDate && parts.time && !instant(selectedDate, parts.time));

  function update(nextParts: typeof parts) {
    const date = civilDate(nextParts.date);
    const previous = localParts(value, dateOnly);
    const unchanged = previous.date === nextParts.date.trim() && previous.time === nextParts.time;
    const next = dateOnly ? (date?.toISOString().slice(0, 10) ?? null) : (unchanged ? value : instant(date, nextParts.time));
    setParts(nextParts);
    setExternalValue(next);
    onDateValidityChange?.(!nextParts.date.trim() || date !== null);
    if (next !== value) onValueChange(next);
  }

  return <div className="cj-date-input">
    <label htmlFor={id}>{label}</label>
    <div className="cj-date-input__controls">
      <input id={id} type="text" value={parts.date} disabled={disabled} autoComplete="off" placeholder="dd/mm/aaaa"
        aria-describedby={`${id}-help${dateMessage ? ` ${id}-date-error` : ''}`} aria-invalid={Boolean(dateMessage) || undefined}
        onChange={event => update({...parts, date: event.currentTarget.value})} onBlur={() => setDateTouched(true)}/>
      <button type="button" className="cj-date-input__icon" disabled={disabled} aria-label={calendarLabel} aria-haspopup="dialog" aria-expanded={open}
        onClick={() => setOpen(true)}><CalendarDays size={16} aria-hidden="true"/></button>
    </div>
    <small id={`${id}-help`}>Formato: dd/mm/aaaa</small>
    {dateMessage && <small id={`${id}-date-error`} className="cj-date-input__error" role="alert">{dateMessage}</small>}
    {!dateOnly && <>
      <label htmlFor={`${id}-time`}>Hora</label>
      <div className="cj-date-input__time">
        <input id={`${id}-time`} type="time" value={parts.time} disabled={disabled} aria-label={`Hora · ${label}`}
          aria-describedby={invalidTime ? `${id}-time-error` : undefined} aria-invalid={invalidTime || undefined}
          onChange={event => update({...parts, time: event.currentTarget.value})}/>
      </div>
      {invalidTime && <small id={`${id}-time-error`} className="cj-date-input__error">Ingrese una hora válida para esta fecha.</small>}
    </>}
    {open && !disabled && <DateCalendar label={calendarLabel} selected={selectedDate} onClose={() => setOpen(false)} onSelect={date => {
      update({...parts, date: dateText(date)});
      setOpen(false);
    }}/>}
  </div>;
}
