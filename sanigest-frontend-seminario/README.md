# SaniGest — Frontend

Aplicación web de SaniGest: React 19 + TypeScript (strict) + Vite, Redux Toolkit / RTK Query, React Router, react-hook-form + zod y Vitest + Testing Library.

## Puesta en marcha

```bash
cp .env.example .env
npm install
npm run dev        # http://localhost:3000 (puerto obligatorio: es la redirect URI de Keycloak)
```

Requiere el backend en marcha (gateway en `:8082`, Keycloak en `:8080`). Ver el [README del backend](../SaniGest-Seminario-2/README.md).

### Variables de entorno

| Variable | Descripción | Valor local |
|---|---|---|
| `VITE_API_URL` | URL del gateway REST (sin barra final) | `http://localhost:8082` |
| `VITE_KEYCLOAK_URL` | URL de Keycloak | `http://localhost:8080` |
| `VITE_KEYCLOAK_REALM` | Realm | `sanigest` |
| `VITE_KEYCLOAK_CLIENT_ID` | Cliente público (PKCE S256) | `sanigest-local` |
| `VITE_FEATURE_*` | Un interruptor por módulo (lista en `.env.example`): encendido por defecto, `false` lo apaga | `true` |
| `VITE_MOCK_CUSTOMERS`, `VITE_MOCK_SUPPLIERS`, `VITE_MOCK_PRODUCTS` | Simulan esas API con MSW en el navegador; solo con `npm run dev` | `false` |

## Scripts

| Comando | Uso |
|---|---|
| `npm run dev` | Servidor de desarrollo |
| `npm run build` | Typecheck + build de producción en `dist/` |
| `npm run lint` | ESLint |
| `npm run typecheck` | Comprobación de tipos |
| `npm test` | Tests con Vitest |
| `npm run test:browser` | Pruebas en el navegador, con los servicios levantados ([cómo ejecutarlas](browser-tests/README.md)) |
| `npm run preview` | Servir el build |

## Estructura

```
src/
  app/        arranque de la sesión, store, router y guardas de las rutas
  layouts/    menú, cabecera y áreas de la aplicación
  pages/      pantallas que juntan varias funcionalidades
  features/   una carpeta por funcionalidad: pantallas, api y model
  shared/     API, sesión, componentes, hooks y utilidades comunes
  mocks/      backend simulado para desarrollo y tests
  styles/     estilos
  test/       configuración de tests
```

Cada carpeta solo importa de las que están debajo: `app` → `layouts` → `pages` → `features` → `shared`. Las
funcionalidades también tienen un orden, y cada una solo usa las anteriores: así no hay dos que dependan la una de la otra. Una
carpeta nueva en `features/` se añade a ese orden. Lo comprueba `npm run lint`
([eslint-rules/moduleBoundaries.js](eslint-rules/moduleBoundaries.js)).

## Convenciones

- Los textos visibles van en `src/shared/i18n`, en español e inglés ([docs/i18n.md](docs/i18n.md)).
- Estado de servidor solo con RTK Query; los slices son para auth, empresa activa y UI.
- Los tokens se guardan solo en memoria (nunca en `localStorage`).
- Menú, rutas y acciones se muestran según los permisos de la membresía activa (`usePermission`); el backend sigue siendo la autoridad.
- Los totales en pantalla son preliminares: se muestra lo que devuelve el servidor.
