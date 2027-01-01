import { useId, useLayoutEffect, useRef, type ReactNode } from "react";
import { Button, IconButton } from "../actions/Button";

type Base = {
  open: boolean;
  onClose: () => void;
  title: string;
  description?: string;
  children?: ReactNode;
};
type Props = Base & {
  drawer?: boolean;
  headingVisual?: ReactNode;
  footer?: ReactNode;
  pending?: boolean;
  role?: "dialog" | "alertdialog";
  destructive?: boolean;
};

export function Dialog({
  drawer,
  headingVisual,
  open,
  onClose,
  title,
  description,
  children,
  footer,
  pending = false,
  role = "dialog",
  destructive,
}: Props) {
  const ref = useRef<HTMLDialogElement>(null);
  const id = useId();
  useLayoutEffect(() => {
    const node = ref.current;
    if (!open || !node) return;
    const trigger = document.activeElement;
    node.showModal();
    node
      .querySelector<HTMLElement>("[data-cancel], [data-drawer-close]")
      ?.focus();
    return () => {
      node.close();
      if (trigger instanceof HTMLElement && trigger.isConnected)
        trigger.focus({ preventScroll: true });
    };
  }, [open]);
  useLayoutEffect(() => {
    if (!open) return;
    const heading = ref.current?.querySelector("h2");
    if (pending) heading?.focus();
    else if (heading === document.activeElement)
      ref.current
        ?.querySelector<HTMLElement>("[data-cancel], [data-drawer-close]")
        ?.focus();
  }, [open, pending]);
  if (!open) return null;
  return (
    <dialog
      ref={ref}
      role={role}
      aria-modal="true"
      data-drawer={drawer || undefined}
      onClick={(event) => {
        if (!drawer || pending || event.target !== event.currentTarget) return;
        const rect = event.currentTarget.getBoundingClientRect();
        if (event.clientX < rect.left || event.clientX > rect.right) onClose();
      }}
      aria-labelledby={id}
      aria-describedby={description ? id + "-detail" : undefined}
      className={`lf-dialog m-auto w-[min(30rem,calc(100%-2rem))] max-h-[90dvh] overflow-auto rounded-xl border bg-card p-5 text-ink shadow-floating wrap-anywhere sm:p-6 ${destructive ? "border-danger/50" : "border-border"}`}
      onCancel={(e) => {
        e.preventDefault();
        if (!pending) onClose();
      }}
      onKeyDown={(e) => {
        if (e.key !== "Tab") return;
        const items = Array.from(
          e.currentTarget.querySelectorAll<HTMLElement>(
            "button,a[href],input,select,textarea,[tabindex], [contenteditable=true]",
          ),
        ).filter(
          (el) =>
            el.tabIndex >= 0 &&
            !el.matches(":disabled,[inert] *") &&
            el.getClientRects().length &&
            getComputedStyle(el).visibility === "visible",
        );
        const first = items.at(0),
          last = items.at(-1);
        if (!first || !last) {
          e.preventDefault();
          return;
        }
        if (e.shiftKey ? e.target === first : e.target === last) {
          e.preventDefault();
          (e.shiftKey ? last : first).focus();
        }
      }}
    >
      <div className="flex items-start gap-3">
        {headingVisual}
        {role === "alertdialog" && (
          <span
            aria-hidden
            className={`grid size-9 shrink-0 place-items-center rounded-full font-bold ${destructive ? "bg-danger/10 text-danger" : "bg-brand-container text-ink"}`}
          >
            {destructive ? "!" : "?"}
          </span>
        )}
        <div className="min-w-0 flex-1">
          <h2
            id={id}
            tabIndex={-1}
            className={
              drawer
                ? "sr-only"
                : "w-fit rounded-sm text-xl font-bold focus:outline-2 focus:outline-offset-2 focus:outline-brand"
            }
          >
            {title}
          </h2>
          {description && (
            <p id={id + "-detail"} className="mt-2 text-sm text-secondary">
              {description}
            </p>
          )}
        </div>
        {role === "dialog" && (
          <IconButton
            variant="ghost"
            label="Close dialog"
            data-drawer-close={drawer || undefined}
            onClick={onClose}
            disabled={pending}
          >
            ×
          </IconButton>
        )}
      </div>
      {children && <div className="mt-4">{children}</div>}
      {pending && (
        <p className="mt-3 text-sm" role="status">
          Working…
        </p>
      )}
      {footer && (
        <div className="mt-6 flex flex-wrap justify-end gap-3 max-sm:*:grow">
          {footer}
        </div>
      )}
    </dialog>
  );
}

type Confirmation = Base & {
  confirmLabel: string;
  cancelLabel?: string;
  destructive?: boolean;
  pending: boolean;
  onConfirm: () => void;
};
// The caller owns pending and closes only after successful completion.
export function AlertDialog({
  confirmLabel,
  cancelLabel = "Cancel",
  onConfirm,
  ...props
}: Confirmation) {
  return (
    <Dialog
      {...props}
      role="alertdialog"
      footer={
        <>
          <Button
            data-cancel
            variant="secondary"
            onClick={props.onClose}
            disabled={props.pending}
          >
            {cancelLabel}
          </Button>
          <Button
            variant={props.destructive ? "destructive" : "primary"}
            loading={props.pending}
            onClick={onConfirm}
          >
            {confirmLabel}
          </Button>
        </>
      }
    />
  );
}
