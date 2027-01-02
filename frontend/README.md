# LinkForge frontend foundation

This private-package React shell exercises navigation, themes and HTTP process health. Pages are placeholders. No sign-in UI or saved session exists. Refreshing clears the in-memory access token. Production builds still display the labeled foundation until feature work replaces it.

## Local workflow

Use Node 24.22.1 or a newer 24.x patch and npm 11. From this directory in PowerShell run

```powershell
npm.cmd ci
npm.cmd run dev
```

Open http://127.0.0.1:5173. Ports are strict. Spring runs separately. Only /api/v1/ paths are proxied. The optional frontend/.env.local setting LF_API_ORIGIN defaults to http://127.0.0.1:8080 and also accepts http://127.0.0.1:18080 for isolation. This is server configuration. Never copy backend environment files here. LF_PUBLIC_ values are browser visible and reserved for non-sensitive settings. No public setting is required.

Check health makes one explicit request. UP only confirms HTTP process availability. The app cannot infer PostgreSQL or Redis readiness. A proxy can pool IP quotas. Never trust caller forwarding headers. Always open the server-returned shortUrl directly without a Bearer token or prefetch. Keep the SPA fallback on the UI origin. Preview on 4173 serves built assets without a backend proxy. Production routing and Docker integration require review.

## Design system through Phase 3F

Run the development server to see the core controls, copy example, feedback states and approved local illustrations at the root. Follow the navigation preview link or open `/__preview/navigation` for the responsive shell. These examples use fixture data and are excluded from the production routes. The backend remains a separate process. Guest creation, account management and production screens are outside this checkpoint.

Local variable fonts use the SIL Open Font License 1.1. Retain the notices beside the fonts in `public/fonts`. The three WebP illustrations are owner-generated LinkForge artwork from Google Stitch. See the asset registry for derivative provenance. The font licenses do not apply to artwork.

## Verification

```powershell
npx.cmd playwright install chromium firefox webkit
npm.cmd run verify
npm.cmd audit
```

The aggregate checks lint, formatting, architecture, Vitest, strict TypeScript, production build and all three Playwright projects. Use `npm.cmd run build` for the build alone and `npm.cmd run preview` to inspect it. The test server requires a free loopback port 4173. In PowerShell, set `$env:LF_BROWSER="chrome"` to use installed Chrome instead of bundled Chromium.

Additional local checks use installed Chrome, Playwright Firefox and WebKit. Run from a fresh checkout after the aggregate suite. Each script captures private evidence and can replace earlier output. The clipboard check writes an example URL to the clipboard.

```powershell
node tools/verify-components.mjs
node tools/verify-feedback.mjs
node tools/verify-navigation.mjs
node tools/verify-polish.mjs
node tools/verify-clipboard.mjs
```

The hosted Frontend workflow runs the aggregate on pushes and pull requests. Supplemental captures stay local. Before release verify real Safari paste, screen readers, 400% zoom, devices, production API and network behavior, screen fidelity and performance. Successful WebKit writes alone do not confirm Safari paste.

## Boundaries

The app composes layouts and pages. Features expose index modules. Keep shared transport independent of React and use relative imports with the architecture check. Feature modules own schemas and adapters. Bind the session only after successful login and account validation. Session changes abort requests and clear the QueryClient. Include privateKey with operation and exact parameters, forward Query signals, invalidate affected prefixes after mutations, and reconcile uncertain writes manually. No persisted cache, background refresh or automatic retries. Persistent sessions require separate security review before release.

Tailwind v4 compiles static utilities from src only. Add approved tokens through semantic CSS properties, keep accessible native controls and reduced motion. Avoid generated scripts and CDN dependencies. Browser targets must satisfy both Vite and Tailwind requirements. No mobile or public deployment certification is implied.
