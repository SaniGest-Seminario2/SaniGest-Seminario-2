# SaniGest: frontend

SaniGest's web application: React 19 + TypeScript (strict) + Vite, Redux Toolkit / RTK Query, React Router, react-hook-form + zod, and
Vitest + Testing Library. The rules of each folder are in [CLAUDE.md](CLAUDE.md).

## Start

```bash
cp .env.example .env
npm install
npm run dev
```

It opens at http://localhost:3000. The port cannot change: it is the address registered in Keycloak.

It needs the backend running, with the gateway on `:8082` and Keycloak on `:8080`. See the
[backend README](../SaniGest-Seminario-2/README.md).

### Environment variables

`.env.example` has the full list, with an explanation of each one.

| Variable | Description | Local value |
|---|---|---|
| `VITE_API_URL` | Address of the REST gateway, without a final slash | `http://localhost:8082` |
| `VITE_KEYCLOAK_URL` | Address of Keycloak | `http://localhost:8080` |
| `VITE_KEYCLOAK_REALM` | Realm | `sanigest` |
| `VITE_KEYCLOAK_CLIENT_ID` | Public client (PKCE S256) | `sanigest-local` |
| `VITE_FEATURE_*` | One switch per module. `false` turns it off | `true` |
| `VITE_MOCK_*` | Simulates the API of a module in the browser, with MSW. Only with `npm run dev` | `false` |

## Scripts

| Command | Use |
|---|---|
| `npm run dev` | Development server |
| `npm run build` | Type check and production build in `dist/` |
| `npm run preview` | Serves the build |
| `npm run lint` | ESLint |
| `npm run typecheck` | Type check |
| `npx vitest run` | Every test, once. On Windows, from PowerShell: from Git Bash they all fail |
| `npm test` | Tests that run again on every change |
| `npm run test:browser` | Tests in a real browser, with the services running ([how to run them](browser-tests/README.md)) |
| `npm run api:types` | Generates `src/types/schema.d.ts` from the gateway's `openapi.json` |

## Structure

```
src/
  routers/     routes, their guards and the start of the session
  store/       Redux store; in slices/, the session and the active company
  layouts/     menu, header and areas of the application
  pages/       one screen per route
  components/  ui/ (buttons, fields, tables), common/ (shared) and those of each module
  hooks/       common/, access/ (what the user may do) and those of each module
  apis/        client/ (request, token, renewal) and the endpoints of each module
  services/    rules and calculations, without React or requests
  schemas/     form validation
  constants/   fixed texts of each module
  errors/      API errors: how they are read and what the user is told
  types/       contract with the backend (schema.d.ts is generated) and common types
  shared/      configuration, languages, form fields and utilities
  mocks/       simulated backend for development and tests
  styles/      styles
  test/        test setup
```

Inside each folder there is one subfolder or file per module (`components/invoices/`, `types/invoices.ts`), and each test is next to what
it tests.

Imports go in one direction only, and `npm run lint` checks it ([eslint-rules/moduleBoundaries.js](eslint-rules/moduleBoundaries.js)):

- **Between folders:** `routers` → `store` → `layouts` → `pages` → `components` → `hooks` → `apis` → `services`, `schemas` and
  `constants` → `errors` → `types` → `shared`. `apis/client` and `store/slices` are below `services`.
- **Between modules:** they have an order, and each one only uses the ones before it, so no two depend on each other. A new module is
  added to that order. Screens (`pages/`) can join several.

## Conventions

- Visible texts go in `src/shared/i18n`, in Spanish and English ([docs/i18n.md](docs/i18n.md)).
- Server state only with RTK Query. The slices are for the session, the active company and the interface.
- Tokens are kept in memory only, never in `localStorage`.
- The menu, routes and actions follow the permissions of the active membership (`usePermission`) and the modules that the company has on (`useModuleEnabled`). The backend is still the authority.
- Totals on screen are preliminary: what the server returns is what is shown.

## API notes

What the types do not say about some modules: [company settings](docs/api/company-settings.md), [customers](docs/api/customers-list.md),
[products and inventory](docs/api/products.md) and [suppliers](docs/api/suppliers.md).
