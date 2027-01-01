import { Button } from "../actions/Button";
// One-based UI. Server pagination conversion belongs in feature adapters.
export function Pagination({
  page,
  totalPages,
  onChange,
}: {
  page: number;
  totalPages: number;
  onChange: (page: number) => void;
}) {
  if (!Number.isSafeInteger(totalPages) || totalPages < 1) return null;
  const current = Number.isSafeInteger(page)
    ? Math.min(totalPages, Math.max(1, page))
    : 1;
  const pages = [...new Set([1, current - 1, current, current + 1, totalPages])]
    .filter((p) => p >= 1 && p <= totalPages)
    .sort((a, b) => a - b);
  return (
    <nav aria-label="Pagination" className="@container">
      <div className="flex flex-wrap items-center justify-center gap-1 text-sm">
        <Button
          size="sm"
          variant="outline"
          aria-label="Previous page"
          disabled={current === 1}
          onClick={() => onChange(current - 1)}
        >
          Previous
        </Button>
        <span
          aria-current="page"
          className="min-w-0 px-1 text-center wrap-anywhere @max-sm:order-first @max-sm:basis-full @xl:hidden"
        >
          Page {current} of {totalPages}
        </span>
        <div className="hidden @xl:contents">
          {pages.map((num, i) => (
            <div key={num} className="contents">
              {num - (pages[i - 1] ?? 0) > 1 && (
                <span aria-hidden className="px-1">
                  …
                </span>
              )}
              <Button
                size="sm"
                aria-label={"Page " + num}
                aria-current={current === num ? "page" : undefined}
                variant={current === num ? "primary" : "ghost"}
                onClick={() => {
                  if (num !== current) onChange(num);
                }}
              >
                {num}
              </Button>
            </div>
          ))}
        </div>
        <Button
          size="sm"
          variant="outline"
          aria-label="Next page"
          disabled={current === totalPages}
          onClick={() => onChange(current + 1)}
        >
          Next
        </Button>
      </div>
    </nav>
  );
}
