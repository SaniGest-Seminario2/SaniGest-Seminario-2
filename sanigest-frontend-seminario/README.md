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
  routers/     rutas, sus guardas y el arranque de la sesión
  store/       store de Redux; en slices/, la sesión y la empresa activa
  layouts/     menú, cabecera y áreas de la aplicación
  pages/       una pantalla por ruta
  components/  ui/ (botones, campos, tablas), common/ (compartidos) y los de cada módulo
  hooks/       common/, access/ (qué puede hacer el usuario) y los de cada módulo
  apis/        client/ (petición, token, renovación) y los endpoints de cada módulo
  services/    reglas y cálculos, sin React ni peticiones
  schemas/     validación de los formularios
  constants/   textos fijos de cada módulo
  errors/      errores de la API: cómo se leen y qué se le dice al usuario
  types/       contrato con el backend (schema.d.ts se genera) y tipos comunes
  shared/      configuración, idiomas, campos de formulario y utilidades
  mocks/       backend simulado para desarrollo y tests
  styles/      estilos
  test/        configuración de tests
```

Dentro de cada carpeta hay una subcarpeta o un archivo por módulo (`components/invoices/`, `types/invoices.ts`), y cada prueba está
junto a lo que prueba.

Los imports van en una sola dirección, y lo comprueba `npm run lint` ([eslint-rules/moduleBoundaries.js](eslint-rules/moduleBoundaries.js)):

- **Entre carpetas:** `routers` → `store` → `layouts` → `pages` → `components` → `hooks` → `apis` → `services`, `schemas` y `constants` →
  `errors` → `types` → `shared`. `apis/client` y `store/slices` están por debajo de `services`.
- **Entre módulos:** tienen un orden y cada uno solo usa los anteriores, así que no hay dos que dependan el uno del otro. Un módulo
  nuevo se añade a ese orden. Las pantallas (`pages/`) pueden juntar varios.

## Convenciones

- Los textos visibles van en `src/shared/i18n`, en español e inglés ([docs/i18n.md](docs/i18n.md)).
- Estado de servidor solo con RTK Query; los slices son para auth, empresa activa y UI.
- Los tokens se guardan solo en memoria (nunca en `localStorage`).
- Menú, rutas y acciones se muestran según los permisos de la membresía activa (`usePermission`); el backend sigue siendo la autoridad.
- Los totales en pantalla son preliminares: se muestra lo que devuelve el servidor.
