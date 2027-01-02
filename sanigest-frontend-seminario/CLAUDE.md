# Frontend rules

React, TypeScript, Redux Toolkit and RTK Query. `npm run lint` checks the order of the imports and that no text is left untranslated.

## Where each file goes (`src/`)

| Folder | Contains | Does not do |
|---|---|---|
| `routers/` | Routes, their guards, the start of the session | Screen content |
| `layouts/` | Menu, header and areas | Business rules |
| `pages/` | One screen per route: puts components together | Calculations, requests by hand |
| `components/ui/` | Buttons, fields, tables: know nothing about the business | Requests, store |
| `components/common/` | What several modules share | |
| `components/<module>/` | The module's pieces | Calculations that can be a service |
| `contexts/` | React contexts, if one is needed | Server data |
| `hooks/<module>/` | React logic: state, effects, permissions (`access/`) | JSX |
| `apis/client/` | The request, the token and its renewal | |
| `apis/<module>/` | RTK Query endpoints | Rules, texts |
| `services/<module>/` | Rules and calculations, as plain functions | React, requests |
| `schemas/` | Form validation | |
| `constants/` | Fixed values of each module | |
| `errors/` | How API errors are read and shown | |
| `types/` | The contract with the backend (`schema.d.ts` is generated: do not edit it) | |
| `store/slices/` | Session, active company and interface state | Server data: that is RTK Query's |
| `shared/` | Configuration, languages, form fields, utilities with no business | Importing from any other folder |
| `mocks/`, `test/` | Simulated backend, test setup | |

Each test is next to what it tests.

## Imports go one way

- **Between folders:** `routers` → `store` → `layouts` → `pages` → `components` → `hooks` → `apis` → `services`, `schemas`, `constants` →
  `errors` → `types` → `shared`. `apis/client` and `store/slices` are below `services`.
- **Between modules:** they have an order, in `eslint-rules/moduleBoundaries.js`, and each one only uses the ones before it. A new module is
  added there. Only `pages/` may join several. If two modules need each other, what they share goes down a level.

## Always

- Visible text goes in `src/shared/i18n`, in Spanish and English (`docs/i18n.md`). Never join pieces of a sentence.
- Money is calculated in the backend. What the screen calculates is a preview.
- Hiding a button is not security: the backend authorizes.
- Tokens stay in memory, never in `localStorage`.
- Every screen has loading, empty and error states, and works at phone width.
- File names: `PascalCase.tsx` for components, `useSomething.ts` for hooks and `camelCase.ts` for the rest, always saying what they contain.
