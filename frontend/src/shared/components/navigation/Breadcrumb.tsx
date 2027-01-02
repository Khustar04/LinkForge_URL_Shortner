import { Link } from "react-router";
export function Breadcrumb({
  parents,
  current,
}: {
  parents: readonly { label: string; to: string }[];
  current: string;
}) {
  return (
    <nav aria-label="Breadcrumb">
      <ol className="flex flex-wrap items-center gap-x-2 text-sm font-medium wrap-anywhere">
        {parents.map((item) => (
          <li className="flex min-w-0 items-center gap-2" key={item.to}>
            <Link
              className="inline-flex min-h-11 min-w-0 items-center text-secondary hover:underline"
              to={item.to}
            >
              {item.label}
            </Link>
            <span aria-hidden>›</span>
          </li>
        ))}
        <li aria-current="page" className="min-w-0 font-bold">
          {current}
        </li>
      </ol>
    </nav>
  );
}
