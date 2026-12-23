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
| `VITE_FEATURE_CUSTOMERS` | Listado y ficha de clientes | `true` |
| `VITE_FEATURE_CUSTOMERS_EDIT` | Edición de clientes e indicadores del listado (aún sin backend; `VITE_MOCK_CUSTOMERS` también los enciende) | `false` |
| `VITE_FEATURE_SUPPLIERS` | Proveedores | `true` |
| `VITE_FEATURE_PRODUCTS` | Productos y servicios | `true` |
| `VITE_MOCK_CUSTOMERS`, `VITE_MOCK_SUPPLIERS`, `VITE_MOCK_PRODUCTS` | Simulan esas API con MSW en el navegador; solo con `npm run dev` | `false` |

## Scripts

| Comando | Uso |
|---|---|
| `npm run dev` | Servidor de desarrollo |
| `npm run build` | Typecheck + build de producción en `dist/` |
| `npm run lint` | ESLint |
| `npm run typecheck` | Comprobación de tipos |
| `npm test` | Tests con Vitest |
| `npm run preview` | Servir el build |

## Estructura

```
src/
  app/        store, router y configuración global
  features/   auth, session, onboarding, companies, company, team, invitations
  layouts/    layouts de página
  pages/      páginas
  shared/     componentes, hooks y utilidades comunes
  styles/     estilos
  test/       configuración de tests
```

## Convenciones

- Estado de servidor solo con RTK Query; los slices son para auth, empresa activa y UI.
- Los tokens se guardan solo en memoria (nunca en `localStorage`).
- Menú, rutas y acciones se muestran según los permisos de la membresía activa (`usePermission`); el backend sigue siendo la autoridad.
- Los totales en pantalla son preliminares: se muestra lo que devuelve el servidor.
