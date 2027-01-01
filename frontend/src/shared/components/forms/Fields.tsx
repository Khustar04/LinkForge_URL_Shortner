import {
  createContext,
  useContext,
  useId,
  useLayoutEffect,
  useRef,
  type ComponentPropsWithRef,
  type ReactNode,
} from "react";
type FieldProps = {
  label: string;
  id?: string;
  hint?: string;
  error?: string;
  required?: boolean;
  children: ReactNode;
};
const FieldContext = createContext<{
  id: string;
  required: boolean;
  invalid: boolean;
  description: string;
} | null>(null);

export function FormField({
  label,
  id,
  hint,
  error,
  required = false,
  children,
}: FieldProps) {
  const generated = useId();
  const key = id ?? generated;
  const description = [hint && key + "-hint", error && key + "-error"]
    .filter(Boolean)
    .join(" ");
  return (
    <div className="min-w-0 space-y-2 wrap-anywhere">
      <label className="block text-sm font-semibold" htmlFor={key}>
        {label}
        {required && <span aria-hidden> *</span>}
      </label>
      <FieldContext.Provider
        value={{ id: key, required, invalid: !!error, description }}
      >
        {children}
      </FieldContext.Provider>
      {hint && (
        <p className="text-sm text-secondary" id={key + "-hint"}>
          {hint}
        </p>
      )}
      {error && (
        <p className="text-sm font-medium text-danger" id={key + "-error"}>
          {error}
        </p>
      )}
    </div>
  );
}
function useField(
  props: Pick<
    ComponentPropsWithRef<"input">,
    "id" | "aria-describedby" | "aria-invalid" | "required"
  >,
) {
  const field = useContext(FieldContext);
  return {
    id: field?.id ?? props.id,
    required: field?.required || props.required,
    "aria-invalid": field?.invalid || props["aria-invalid"],
    "aria-describedby":
      [props["aria-describedby"], field?.description]
        .filter(Boolean)
        .join(" ") || undefined,
  };
}
type InputProps = Omit<ComponentPropsWithRef<"input">, "type" | "children"> & {
  type?:
    | "text"
    | "url"
    | "email"
    | "password"
    | "search"
    | "tel"
    | "number"
    | "date"
    | "datetime-local"
    | "time";
  leading?: ReactNode;
  trailing?: ReactNode;
};
export function Input({
  leading,
  trailing,
  className = "",
  ...props
}: InputProps) {
  const field = useField(props);
  return (
    <div className="relative flex min-w-0 items-center">
      {leading && (
        <span
          className="pointer-events-none absolute start-4 text-secondary"
          aria-hidden
        >
          {leading}
        </span>
      )}
      <input
        {...props}
        {...field}
        className={`lf-field ${leading ? "ps-12" : ""} ${trailing ? "pe-12" : ""} ${className}`}
      />
      {trailing && <span className="absolute end-1">{trailing}</span>}
    </div>
  );
}
export function Textarea({
  className = "",
  ...props
}: ComponentPropsWithRef<"textarea">) {
  return (
    <textarea
      {...props}
      {...useField(props)}
      className={"lf-field resize-y wrap-anywhere " + className}
    />
  );
}
export function Select({
  className = "",
  ...props
}: ComponentPropsWithRef<"select">) {
  return (
    <select
      {...props}
      {...useField(props)}
      className={"lf-field " + className}
    />
  );
}

const choice =
  "flex min-h-11 min-w-11 cursor-pointer items-center gap-3 wrap-anywhere text-sm font-medium has-disabled:cursor-not-allowed has-disabled:text-secondary";
const mark = "size-5 shrink-0 accent-brand";
type CheckProps = Omit<ComponentPropsWithRef<"input">, "type" | "children"> & {
  label: string;
  indeterminate?: boolean;
};
export function Checkbox({
  label,
  indeterminate = false,
  ref,
  className = "",
  ...props
}: CheckProps) {
  const node = useRef<HTMLInputElement | null>(null);
  useLayoutEffect(() => {
    if (node.current) node.current.indeterminate = indeterminate;
  });
  return (
    <label className={choice}>
      <input
        {...props}
        type="checkbox"
        className={mark + " " + className}
        ref={(el) => {
          node.current = el;
          if (typeof ref === "function") return ref(el);
          if (ref) ref.current = el;
        }}
      />
      {label}
    </label>
  );
}
type RadioProps = Omit<
  ComponentPropsWithRef<"fieldset">,
  "onChange" | "children" | "defaultValue"
> & {
  legend: string;
  name?: string;
  value?: string;
  defaultValue?: string;
  required?: boolean;
  onChange?: (value: string) => void;
  options: readonly { value: string; label: string; disabled?: boolean }[];
};
export function RadioGroup({
  legend,
  name,
  options,
  value,
  defaultValue,
  onChange,
  required,
  ...props
}: RadioProps) {
  const group = useId();
  return (
    <fieldset {...props}>
      <legend className="text-sm font-semibold">{legend}</legend>
      {options.map((o) => (
        <label key={o.value} className={choice}>
          <input
            className={mark}
            type="radio"
            name={name ?? group}
            value={o.value}
            required={required}
            disabled={o.disabled}
            {...(value === undefined
              ? { defaultChecked: o.value === defaultValue }
              : { checked: o.value === value })}
            onChange={() => onChange?.(o.value)}
          />
          {o.label}
        </label>
      ))}
    </fieldset>
  );
}
