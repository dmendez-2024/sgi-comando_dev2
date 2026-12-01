/**
 * Formularios (§5.12): `Field` (etiqueta arriba, ayuda y error enlazados con
 * `aria-describedby`, asterisco oculto al lector) y los controles simples del kit:
 * `TextInput`, `NumberInput`, `Textarea`, `Select`, `Checkbox`, `CheckboxGroup`,
 * `RadioGroup`, `Switch`, `RequiredFieldsNote` y `FormErrorSummary`. El prop `label` es
 * obligatorio.
 */
import {
  useId,
  type ChangeEvent,
  type InputHTMLAttributes,
  type ReactNode,
  type Ref,
  type SelectHTMLAttributes,
  type TextareaHTMLAttributes,
} from 'react'
import { ChevronDown, CircleAlert, type LucideIcon } from 'lucide-react'
import { cx } from './cx'
import { Icon } from './Icon'
import './Field.css'

/* ── Campo ── */

export interface FieldBaseProps {
  /** Etiqueta visible (obligatoria). */
  label: string
  /** Oculta la etiqueta a la vista (búsqueda con lupa); sigue siendo el nombre accesible. */
  hideLabel?: boolean
  help?: ReactNode
  /** Mensaje de error: «Revise el monto. Debe ser mayor que cero.» */
  error?: string | null
  required?: boolean
  /** Marca «(opcional)» cuando lo opcional es la minoría. */
  optional?: boolean
  id?: string
  className?: string
}

export interface FieldControlProps {
  id: string
  'aria-describedby': string | undefined
  'aria-invalid': true | undefined
  required: boolean | undefined
}

export interface FieldProps extends FieldBaseProps {
  /** Ancho completo o natural. */
  inline?: boolean
  children: (control: FieldControlProps) => ReactNode
}

/** Ids y atributos de un control con ayuda y error. */
export function useFieldIds(id: string | undefined, help: ReactNode, error: string | null | undefined) {
  const auto = useId()
  const controlId = id ?? `${auto}-control`
  const helpId = `${controlId}-ayuda`
  const errorId = `${controlId}-error`
  const describedBy = [error ? errorId : null, help ? helpId : null].filter(Boolean).join(' ') || undefined
  return { controlId, helpId, errorId, describedBy }
}

export function FieldLabel({ htmlFor, id, label, required, optional, hidden }: { htmlFor?: string; id?: string; label: string; required?: boolean; optional?: boolean; hidden?: boolean }) {
  return (
    <label htmlFor={htmlFor} id={id} className={cx('cj-field__label', hidden && 'cj-visually-hidden')}>
      {label}
      {required ? (
        <span className="cj-field__required" aria-hidden="true">
          {' *'}
        </span>
      ) : null}
      {optional && !required ? <span className="cj-field__optional"> (opcional)</span> : null}
    </label>
  )
}

export function FieldMessages({ helpId, errorId, help, error }: { helpId: string; errorId: string; help?: ReactNode; error?: string | null }) {
  return (
    <>
      {error ? (
        <p id={errorId} className="cj-field__error">
          <Icon icon={CircleAlert} size="sm" />
          <span>{error}</span>
        </p>
      ) : null}
      {help ? (
        <p id={helpId} className="cj-field__help">
          {help}
        </p>
      ) : null}
    </>
  )
}

export function Field({ label, hideLabel, help, error, required, optional, id, inline, className, children }: FieldProps) {
  const { controlId, helpId, errorId, describedBy } = useFieldIds(id, help, error)
  return (
    <div className={cx('cj-field', inline && 'cj-field--inline', className)}>
      <FieldLabel htmlFor={controlId} label={label} required={required} optional={optional} hidden={hideLabel} />
      {children({
        id: controlId,
        'aria-describedby': describedBy,
        'aria-invalid': error ? true : undefined,
        required: required || undefined,
      })}
      <FieldMessages helpId={helpId} errorId={errorId} help={help} error={error} />
    </div>
  )
}

/* ── Texto ── */

export interface TextInputProps extends FieldBaseProps, Omit<InputHTMLAttributes<HTMLInputElement>, 'id' | 'className' | 'required' | 'size'> {
  /** Prefijo fijo no editable (moneda, unidad). */
  prefix?: string
  /** Ícono fijo a la izquierda (lupa de la búsqueda). */
  startIcon?: LucideIcon
  /** Contenido al final del control (botón de ícono). */
  end?: ReactNode
  align?: 'start' | 'end'
  inline?: boolean
  ref?: Ref<HTMLInputElement>
}

export function TextInput({ label, hideLabel, help, error, required, optional, id, className, prefix, startIcon, end, align = 'start', inline, ref, type = 'text', ...rest }: TextInputProps) {
  return (
    <Field label={label} hideLabel={hideLabel} help={help} error={error} required={required} optional={optional} id={id} inline={inline} className={className}>
      {(control) => (
        <span className={cx('cj-field__box', (prefix || startIcon) && 'cj-field__box--prefixed', end ? 'cj-field__box--end' : undefined)}>
          {startIcon ? (
            <span className="cj-field__prefix" aria-hidden="true">
              <Icon icon={startIcon} size="sm" />
            </span>
          ) : null}
          {prefix ? (
            <span className="cj-field__prefix" aria-hidden="true">
              {prefix}
            </span>
          ) : null}
          <input
            {...rest}
            {...control}
            ref={ref}
            type={type}
            className={cx('cj-field__control', align === 'end' && 'cj-field__control--end')}
          />
          {end ? <span className="cj-field__end">{end}</span> : null}
        </span>
      )}
    </Field>
  )
}

/** Número como texto (`inputMode="decimal"`): el valor viaja como texto, nunca como `number`. */
export function NumberInput(props: Omit<TextInputProps, 'type' | 'inputMode'> & { integer?: boolean }) {
  const { integer, ...rest } = props
  return <TextInput {...rest} type="text" inputMode={integer ? 'numeric' : 'decimal'} align="end" autoComplete="off" />
}

/* ── Texto largo ── */

export interface TextareaProps extends FieldBaseProps, Omit<TextareaHTMLAttributes<HTMLTextAreaElement>, 'id' | 'className' | 'required'> {
  /** Con `maxLength` se muestra el contador «120/500». */
  showCounter?: boolean
  ref?: Ref<HTMLTextAreaElement>
}

export function Textarea({ label, hideLabel, help, error, required, optional, id, className, showCounter = true, maxLength, value, ref, ...rest }: TextareaProps) {
  const length = typeof value === 'string' ? value.length : 0
  const counterId = useId()
  return (
    <Field label={label} hideLabel={hideLabel} help={help} error={error} required={required} optional={optional} id={id} className={className}>
      {(control) => (
        <>
          <textarea
            {...rest}
            {...control}
            ref={ref}
            value={value}
            maxLength={maxLength}
            aria-describedby={[control['aria-describedby'], maxLength && showCounter ? counterId : null].filter(Boolean).join(' ') || undefined}
            className="cj-field__control cj-field__control--textarea"
          />
          {maxLength && showCounter ? (
            <span id={counterId} className="cj-field__counter">
              <span aria-hidden="true">
                {length}/{maxLength}
              </span>
              <span className="cj-visually-hidden">
                {length} de {maxLength} caracteres
              </span>
            </span>
          ) : null}
        </>
      )}
    </Field>
  )
}

/* ── Selección nativa (listas cortas) ── */

export interface SelectOption {
  value: string
  label: string
  disabled?: boolean
}

export interface SelectProps extends FieldBaseProps, Omit<SelectHTMLAttributes<HTMLSelectElement>, 'id' | 'className' | 'required'> {
  options: ReadonlyArray<SelectOption>
  /** Primera opción vacía: «Seleccione…», «Todos». */
  placeholder?: string
  inline?: boolean
  ref?: Ref<HTMLSelectElement>
}

export function Select({ label, hideLabel, help, error, required, optional, id, className, options, placeholder, inline, ref, ...rest }: SelectProps) {
  return (
    <Field label={label} hideLabel={hideLabel} help={help} error={error} required={required} optional={optional} id={id} inline={inline} className={className}>
      {(control) => (
        <span className="cj-field__box cj-field__box--select">
          <select {...rest} {...control} ref={ref} className="cj-field__control cj-field__control--select">
            {placeholder !== undefined ? <option value="">{placeholder}</option> : null}
            {options.map((option) => (
              <option key={option.value} value={option.value} disabled={option.disabled}>
                {option.label}
              </option>
            ))}
          </select>
          {/* SGI: Comando — misma flecha que las listas con búsqueda (`SearchableSelect`), para un solo diseño de selección. */}
          <ChevronDown className="cj-field__select-icon" size={15} aria-hidden="true" focusable="false" />
        </span>
      )}
    </Field>
  )
}

/* ── Casilla ── */

export interface CheckboxProps extends Omit<InputHTMLAttributes<HTMLInputElement>, 'type' | 'className' | 'children'> {
  label: string
  /** Etiqueta oculta a la vista (casilla de selección de fila). */
  hideLabel?: boolean
  description?: ReactNode
  error?: string | null
  indeterminate?: boolean
  className?: string
}

export function Checkbox({ label, hideLabel, description, error, indeterminate = false, className, id, 'aria-invalid': ariaInvalid, ...rest }: CheckboxProps) {
  const auto = useId()
  const controlId = id ?? auto
  const descriptionId = `${controlId}-descripcion`
  const errorId = `${controlId}-error`
  const describedBy = [error ? errorId : null, description ? descriptionId : null].filter(Boolean).join(' ') || undefined
  return (
    <div className={cx('cj-check-field', className)}>
      <label className="cj-check" htmlFor={controlId}>
        <input
          {...rest}
          id={controlId}
          type="checkbox"
          className="cj-check__input"
          aria-describedby={describedBy}
          aria-invalid={error ? true : ariaInvalid}
          ref={(el) => {
            if (el) el.indeterminate = indeterminate
          }}
        />
        <span className={cx('cj-check__label', hideLabel && 'cj-visually-hidden')}>{label}</span>
      </label>
      {description ? (
        <p id={descriptionId} className="cj-field__help cj-check-field__description">
          {description}
        </p>
      ) : null}
      {error ? (
        <p id={errorId} className="cj-field__error">
          <Icon icon={CircleAlert} size="sm" />
          <span>{error}</span>
        </p>
      ) : null}
    </div>
  )
}

/* ── Radios ── */

export interface RadioOption<V extends string = string> {
  value: V
  label: string
  description?: ReactNode
  disabled?: boolean
  /** Subtítulo del grupo de opciones («Gerencia»); las opciones se agrupan en el orden en que aparecen. */
  group?: string
  /** Elemento decorativo a la izquierda del texto (por ejemplo, `Avatar`). */
  media?: ReactNode
  /** Etiqueta a la derecha (por ejemplo, el chip «Actual»); forma parte del nombre accesible. */
  tag?: ReactNode
}

export interface RadioGroupProps<V extends string = string> {
  /** Leyenda visible del grupo (obligatoria). */
  label: string
  hideLabel?: boolean
  name: string
  options: ReadonlyArray<RadioOption<V>>
  value: V | null
  onChange: (value: V) => void
  /** `card`: cada opción es una tarjeta seleccionable (perfiles de prueba). */
  variant?: 'list' | 'card'
  required?: boolean
  help?: ReactNode
  error?: string | null
  /** Deshabilita todo el grupo (`fieldset disabled`); el motivo va en `help`. */
  disabled?: boolean
  /** `id` del `fieldset` (destino del resumen de errores; recibe el foco con `tabIndex=-1`). */
  id?: string
  className?: string
}

/** Grupo de radios nativos: flechas entre opciones, también entre subgrupos (mismo `name`). */
export function RadioGroup<V extends string = string>({
  label,
  hideLabel,
  name,
  options,
  value,
  onChange,
  variant = 'list',
  required,
  help,
  error,
  disabled = false,
  id,
  className,
}: RadioGroupProps<V>) {
  const base = useId()
  const helpId = `${base}-ayuda`
  const errorId = `${base}-error`
  const describedBy = [error ? errorId : null, help ? helpId : null].filter(Boolean).join(' ') || undefined

  const renderOption = (option: RadioOption<V>) => {
    const optionId = `${base}-${option.value}`
    const descId = option.description ? `${optionId}-descripcion` : undefined
    return (
      <label key={option.value} htmlFor={optionId} className="cj-radio">
        <input
          id={optionId}
          type="radio"
          name={name}
          value={option.value}
          checked={value === option.value}
          disabled={option.disabled}
          required={required}
          aria-describedby={descId}
          aria-invalid={error ? true : undefined}
          className="cj-radio__input"
          onChange={() => onChange(option.value)}
        />
        {option.media ? <span className="cj-radio__media">{option.media}</span> : null}
        <span className="cj-radio__text">
          <span className="cj-radio__label">{option.label}</span>
          {option.description ? (
            <span id={descId} className="cj-radio__description">
              {option.description}
            </span>
          ) : null}
        </span>
        {option.tag ? <span className="cj-radio__tag">{option.tag}</span> : null}
      </label>
    )
  }

  const grouped = options.some((option) => option.group)
  const groups: { label: string; options: RadioOption<V>[] }[] = []
  if (grouped) {
    for (const option of options) {
      const key = option.group ?? ''
      let entry = groups.find((g) => g.label === key)
      if (!entry) {
        entry = { label: key, options: [] }
        groups.push(entry)
      }
      entry.options.push(option)
    }
  }

  return (
    <fieldset
      id={id}
      tabIndex={id ? -1 : undefined}
      disabled={disabled || undefined}
      className={cx('cj-radio-group', `cj-radio-group--${variant}`, className)}
      aria-describedby={describedBy}
    >
      <legend className={cx('cj-field__label', hideLabel && 'cj-visually-hidden')}>
        {label}
        {required ? (
          <span className="cj-field__required" aria-hidden="true">
            {' *'}
          </span>
        ) : null}
      </legend>
      {grouped ? (
        groups.map((group, index) => {
          const titleId = `${base}-grupo-${index}`
          return (
            <div key={group.label || index} role="group" aria-labelledby={group.label ? titleId : undefined} className="cj-radio-group__section">
              {group.label ? (
                <p id={titleId} className="cj-radio-group__subtitle">
                  {group.label}
                </p>
              ) : null}
              <div className="cj-radio-group__options">{group.options.map(renderOption)}</div>
            </div>
          )
        })
      ) : (
        <div className="cj-radio-group__options">{options.map(renderOption)}</div>
      )}
      <FieldMessages helpId={helpId} errorId={errorId} help={help} error={error} />
    </fieldset>
  )

}

/* ── Grupo de casillas ── */

export interface CheckboxGroupOption<V extends string = string> {
  value: V
  label: string
  description?: ReactNode
  disabled?: boolean
}

export interface CheckboxGroupProps<V extends string = string> {
  /** Leyenda visible del grupo (obligatoria). */
  label: string
  hideLabel?: boolean
  options: ReadonlyArray<CheckboxGroupOption<V>>
  /** Valores marcados. */
  value: ReadonlyArray<V>
  /** Devuelve los valores marcados en el orden de `options`. */
  onChange: (value: V[]) => void
  /** Al menos una opción (asterisco; el mensaje lo da `error`). */
  required?: boolean
  help?: ReactNode
  /** Error del grupo («Seleccione al menos un tipo de archivo.»), enlazado al `fieldset`. */
  error?: string | null
  /** Deshabilita todo el grupo (`fieldset disabled`). */
  disabled?: boolean
  /** `id` del `fieldset` (destino del resumen de errores; recibe el foco con `tabIndex=-1`). */
  id?: string
  /** Contenido entre la leyenda y las opciones (nota «Seleccione primero el banco.»). */
  children?: ReactNode
  className?: string
}

/**
 * Grupo de casillas (§5.12): `fieldset` con `legend` (asterisco oculto al lector), ayuda y
 * error del grupo enlazados con `aria-describedby`; cada casilla con `aria-invalid` si el
 * grupo tiene error.
 */
export function CheckboxGroup<V extends string = string>({
  label,
  hideLabel,
  options,
  value,
  onChange,
  required,
  help,
  error,
  disabled = false,
  id,
  children,
  className,
}: CheckboxGroupProps<V>) {
  const base = useId()
  const helpId = `${base}-ayuda`
  const errorId = `${base}-error`
  const describedBy = [error ? errorId : null, help ? helpId : null].filter(Boolean).join(' ') || undefined
  const selected = new Set<string>(value)

  function toggle(option: V, checked: boolean) {
    const next = new Set<string>(selected)
    if (checked) next.add(option)
    else next.delete(option)
    onChange(options.filter((o) => next.has(o.value)).map((o) => o.value))
  }

  return (
    <fieldset
      id={id}
      tabIndex={id ? -1 : undefined}
      disabled={disabled || undefined}
      className={cx('cj-check-group', className)}
      aria-describedby={describedBy}
    >
      <legend className={cx('cj-field__label', hideLabel && 'cj-visually-hidden')}>
        {label}
        {required ? (
          <span className="cj-field__required" aria-hidden="true">
            {' *'}
          </span>
        ) : null}
      </legend>
      {children}
      {options.length > 0 ? (
        <div className="cj-check-group__options">
          {options.map((option) => (
            <Checkbox
              key={option.value}
              id={`${base}-${option.value}`}
              label={option.label}
              description={option.description}
              disabled={option.disabled}
              checked={selected.has(option.value)}
              aria-invalid={error ? true : undefined}
              onChange={(event) => toggle(option.value, event.target.checked)}
            />
          ))}
        </div>
      ) : null}
      <FieldMessages helpId={helpId} errorId={errorId} help={help} error={error} />
    </fieldset>
  )
}

/* ── Interruptor ── */

export interface SwitchProps {
  label: string
  checked: boolean
  onChange: (checked: boolean) => void
  /** Estado en texto: «Activa» / «Inactiva». */
  onText?: string
  offText?: string
  disabled?: boolean
  help?: ReactNode
  /** Mensaje de error debajo, con `aria-invalid` y `aria-describedby` (§5.12). */
  error?: string | null
  /** `id` del interruptor (destino del resumen de errores o de `focusFirstError`). */
  id?: string
  className?: string
}

/** Activa o desactiva algo con efecto inmediato; el estado se escribe al lado. */
export function Switch({ label, checked, onChange, onText = 'Activo', offText = 'Inactivo', disabled = false, help, error, id, className }: SwitchProps) {
  const base = useId()
  const labelId = `${base}-etiqueta`
  const helpId = `${base}-ayuda`
  const errorId = `${base}-error`
  const describedBy = [error ? errorId : null, help ? helpId : null].filter(Boolean).join(' ') || undefined
  return (
    <div className={cx('cj-switch-field', className)}>
      <span id={labelId} className="cj-field__label">
        {label}
      </span>
      <button
        id={id}
        type="button"
        role="switch"
        aria-checked={checked}
        aria-labelledby={labelId}
        aria-describedby={describedBy}
        aria-invalid={error ? true : undefined}
        aria-disabled={disabled ? true : undefined}
        className="cj-switch"
        onClick={() => {
          if (!disabled) onChange(!checked)
        }}
      >
        <span className="cj-switch__track" aria-hidden="true">
          <span className="cj-switch__thumb" />
        </span>
        <span className="cj-switch__state">{checked ? onText : offText}</span>
      </button>
      <FieldMessages helpId={helpId} errorId={errorId} help={help} error={error} />
    </div>
  )
}

/* ── Notas del formulario ── */

/** «Los campos marcados con * son obligatorios» al inicio del formulario. */
export function RequiredFieldsNote() {
  return <p className="cj-form-note">Los campos marcados con * son obligatorios.</p>
}

export interface FormErrorItem {
  /** `id` del control con error. */
  fieldId: string
  message: string
}

/**
 * Resumen de errores (formularios de más de 6 campos): enlaces a cada campo. Recibe el
 * foco al fallar el envío (`ref` + `focus()` desde el formulario).
 */
export function FormErrorSummary({ errors, ref }: { errors: ReadonlyArray<FormErrorItem>; ref?: Ref<HTMLDivElement> }) {
  const titleId = useId()
  if (errors.length === 0) return null
  return (
    <div ref={ref} className="cj-error-summary" role="alert" tabIndex={-1} aria-labelledby={titleId}>
      <p id={titleId} className="cj-error-summary__title">
        {errors.length === 1 ? 'Revise los datos marcados: 1 campo con errores.' : `Revise los datos marcados: ${errors.length} campos con errores.`}
      </p>
      <ul className="cj-error-summary__list">
        {errors.map((item) => (
          <li key={item.fieldId}>
            <a
              href={`#${item.fieldId}`}
              className="cj-link"
              onClick={(event) => {
                event.preventDefault()
                document.getElementById(item.fieldId)?.focus()
              }}
            >
              {item.message}
            </a>
          </li>
        ))}
      </ul>
    </div>
  )
}

/** Atajo para manejar `onChange` de texto con el valor. */
export function onTextChange(setter: (value: string) => void) {
  return (event: ChangeEvent<HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement>) => setter(event.target.value)
}
