import { BrandLockup, BrandLogo, BrandMark } from "../shared/components/Brand";
import { Illustration } from "../shared/components/Illustration";
import { illustrations } from "../shared/assets/illustrations";
import { useTheme } from "../shared/theme/Theme";
import { ComponentPreview } from "./ComponentPreview";
import { FeedbackPreview } from "./FeedbackPreview";
import { Link } from "react-router";
import { ToastProvider } from "../shared/components/feedback/Toast";
const swatches = [
  ["Royal violet", "bg-royal-violet"],
  ["Deep violet", "bg-deep-violet"],
  ["Lavender", "bg-soft-lavender"],
  ["Peach", "bg-warm-peach"],
  ["Butter", "bg-butter-yellow"],
  ["Mint", "bg-soft-mint"],
  ["Powder", "bg-powder-blue"],
  ["Paper", "bg-paper"],
  ["White", "bg-white"],
  ["Ink", "bg-deep-ink"],
  ["Border", "bg-border"],
] as const;
export function DesignPreview() {
  const { preference, resolved } = useTheme();
  return (
    <section
      aria-label="Design preview"
      className="mt-12 space-y-6 border-t border-border pt-8"
    >
      <h2 className="text-headline-lg">Brand foundation</h2>
      <Link
        className="inline-flex min-h-11 items-center font-bold underline"
        to="/__preview/navigation"
      >
        Explore navigation &amp; layout
      </Link>
      <div className="grid gap-4 rounded-xl border border-border bg-card p-6 shadow-card sm:grid-cols-2">
        <div className="flex flex-col items-start justify-center gap-4">
          <span className="rounded-full bg-mint px-3 py-1 text-sm font-semibold text-on-mint">
            Appearance preview
          </span>
          <h3 className="text-display-md">
            {resolved === "light" ? "Warm paper" : "Deep plum"}
          </h3>
          <p role="status" className="text-secondary">
            Preference: {preference} · Showing: {resolved}
          </p>
          <p className="text-sm">
            Choose Light, System or Dark in the header. Reload to check your
            preference when storage is available.
          </p>
        </div>
        <figure className="flex flex-col items-center gap-4 rounded-lg bg-peach p-6 text-on-peach">
          <Illustration {...illustrations.capsule} decorative loading="eager" />
          <figcaption className="text-sm">Empty State Capsule</figcaption>
        </figure>
      </div>
      <div className="grid gap-4 sm:grid-cols-2">
        <figure className="rounded-xl border border-border bg-card p-4">
          <Illustration
            {...illustrations.analytics}
            alt="Pastel columns wrapped by a rising violet ribbon"
          />
          <figcaption className="mt-3 font-semibold">
            Analytics Prism
          </figcaption>
        </figure>
        <figure className="rounded-xl border border-border bg-card p-4">
          <Illustration
            {...illustrations.portal}
            alt="A violet pin on a rounded pastel tile"
          />
          <figcaption className="mt-3 font-semibold">
            QR &amp; Portal Tile
          </figcaption>
        </figure>
      </div>
      <div className="grid gap-4 md:grid-cols-3">
        <div className="rounded-xl bg-white text-deep-ink p-6 shadow-card">
          <BrandLockup />
        </div>
        <div className="rounded-xl bg-deep-ink text-white p-6">
          <BrandLockup />
        </div>
        <div className="flex items-center justify-center rounded-xl bg-butter-yellow text-deep-ink p-6">
          <BrandLogo monochrome />
        </div>
      </div>
      <div className="flex flex-wrap items-center gap-6 rounded-xl bg-brand-container p-6">
        <BrandMark size={80} decorative />
        <p className="font-display text-display-lg">LinkForge</p>
      </div>
      <div className="space-y-2">
        <p className="font-display text-display-md">Small links.</p>
        <p className="text-body-lg">Big possibilities.</p>
        <p className="font-mono text-mono-md text-secondary">
          lnk.fg/brand-kit
        </p>
      </div>
      <ul className="grid grid-cols-2 gap-4 sm:grid-cols-4 lg:grid-cols-6">
        {swatches.map(([name, color]) => (
          <li
            key={name}
            className="rounded-md bg-card p-2 text-sm wrap-anywhere shadow-card"
          >
            <span
              className={`mb-2 block h-16 rounded-sm inset-ring inset-ring-ink/20 ${color}`}
            />
            {name}
          </li>
        ))}
      </ul>
      <div className="flex flex-wrap gap-2 text-on-status">
        <span className="rounded-full bg-success px-4 py-2">Success</span>
        <span className="rounded-full bg-warning px-4 py-2">Warning</span>
        <span className="rounded-full bg-error px-4 py-2">Error</span>
      </div>
      <ToastProvider>
        <ComponentPreview />
        <FeedbackPreview />
      </ToastProvider>
    </section>
  );
}
