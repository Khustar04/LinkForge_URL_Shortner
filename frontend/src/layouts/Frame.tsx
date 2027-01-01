import { ThemeSwitcher } from "../shared/theme/Theme";
import { Link, Outlet } from "react-router";
import { BrandLogo } from "../shared/components/Brand";
export function Frame({ area }: { area: string }) {
  return (
    <div className="mx-auto max-w-6xl p-4 md:p-8">
      <header className="flex flex-wrap items-center gap-4">
        <BrandLogo />
        <nav className="flex gap-4 underline">
          <Link to="/">Home</Link>
          <Link to="/about">About</Link>
          <Link to="/app">Workspace</Link>
        </nav>
        <ThemeSwitcher />
      </header>
      <main className="mt-12">
        <p className="mb-4">Development foundation / {area}</p>
        <Outlet />
      </main>
    </div>
  );
}
