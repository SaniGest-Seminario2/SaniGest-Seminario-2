# Integración continua (GitHub Actions)

| Workflow | Cuándo | Qué hace |
|---|---|---|
| [CI](../../.github/workflows/ci.yml) | Cada PR y cada push a `main` | Compila y prueba lo que cambia: Java, analytics, assistant y frontend |
| [Images](../../.github/workflows/images.yml) | PR que cambia un `Dockerfile`, `pom.xml` o `pyproject.toml` | Comprueba que las imágenes afectadas construyen, sin publicarlas |
| [Infra checks](../../.github/workflows/infra.yml) | PR o push a `main` que cambia workflows, scripts, Compose o infraestructura | actionlint, ShellCheck, Compose, Caddy y Terraform (sin acceder a AWS) |
| [Security](../../.github/workflows/security.yml) | PR, push a `main` y lunes | Secretos en el historial (Gitleaks) y análisis del código (CodeQL) |
| [Dependencies](../../.github/workflows/dependencies.yml) | PR que cambia dependencias y lunes | Vulnerabilidades conocidas en Java, npm y Python |
| [E2E](../../.github/workflows/e2e.yml) | Noches de lunes a viernes, y PR que cambia esas pruebas o Keycloak | Flujos completos con las imágenes Docker reales |
| [Deploy](../../.github/workflows/deploy.yml) | Push a `release-dev` | Publica las imágenes y despliega ([deploy-aws.md](deploy-aws.md)) |
| [Power](../../.github/workflows/power.yml) | A mano | Enciende o apaga la EC2 |

[Build images](../../.github/workflows/build-images.yml) no se ejecuta solo: lo llaman Images y Deploy. Salvo ese,
todos se pueden lanzar desde Actions → *workflow* → **Run workflow**.

## CI

- **Changes** decide qué se ejecuta en un PR ([changed-areas.sh](../../.github/scripts/changed-areas.sh)). Un cambio
  solo de frontend no ejecuta las pruebas de Java. En `main` se ejecuta siempre todo.
- Las pruebas de Java se reparten en cuatro grupos paralelos: `company`, `user`, `notification` y `rest` (todo lo demás).
  **Unit tests** reúne el resultado.
- La protección de `main` depende de los nombres de los jobs: no cambiarlos sin actualizarla.

## Tareas frecuentes

| Quiero... | Hay que... |
|---|---|
| Añadir un servicio Java | Añadirlo al `pom.xml` (sus pruebas entran en `rest`) y a [images.json](../../.github/images.json) |
| Desplegar una imagen nueva | Poner `"deploy": true` en `images.json` y completar `compose.prod.yml` y `remote-deploy.sh` |
| Usar otra versión de una imagen en las pruebas | Cambiarla también en la matriz `images` de `ci.yml` o `e2e.yml` |
| Descartar un falso positivo de Gitleaks | Añadir su `Fingerprint` a [.gitleaksignore](../../.gitleaksignore) |

Si Gitleaks encuentra un secreto **real**, hay que revocarlo: el repositorio es público y borrarlo del código no basta.

**Dependencies** solo avisa en los PR, pero falla en la revisión semanal mientras quede alguna vulnerabilidad pendiente.

## Resultados

Cada ejecución muestra en su pestaña **Summary** las pruebas por módulo y las que fallan. Los scripts escriben con color
mediante [log.sh](../../.github/scripts/log.sh) (`log_ok`, `log_warn`, `log_error`...).
