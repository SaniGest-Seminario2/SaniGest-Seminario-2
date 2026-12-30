# Continuous integration (GitHub Actions)

| Workflow | When | What it does |
|---|---|---|
| [CI](../../.github/workflows/ci.yml) | Every PR and every push to `main` | Compiles and tests what changes: Java, analytics, assistant and frontend |
| [Images](../../.github/workflows/images.yml) | PR that changes a `Dockerfile`, `pom.xml` or `pyproject.toml` | Checks that the affected images build, without publishing them |
| [Infra checks](../../.github/workflows/infra.yml) | PR or push to `main` that changes workflows, scripts, Compose or infrastructure | actionlint, ShellCheck, Compose, Caddy and Terraform (without accessing AWS) |
| [Security](../../.github/workflows/security.yml) | PR, push to `main` and Mondays | Secrets in the history (Gitleaks) and code analysis (CodeQL) |
| [Dependencies](../../.github/workflows/dependencies.yml) | PR that changes dependencies and Mondays | Known vulnerabilities in Java, npm and Python |
| [E2E](../../.github/workflows/e2e.yml) | Monday to Friday nights, and PR that changes those tests or Keycloak | Full flows with the real Docker images |
| [Deploy](../../.github/workflows/deploy.yml) | Push to `release-dev` | Publishes the images and deploys ([deploy-aws.md](deploy-aws.md)) |
| [Power](../../.github/workflows/power.yml) | Manually | Turns the EC2 on or off |

[Build images](../../.github/workflows/build-images.yml) does not run by itself: Images and Deploy call it. Except for that one,
all of them can be launched from Actions → *workflow* → **Run workflow**.

## CI

- **Changes** decides what runs in a PR ([changed-areas.sh](../../.github/scripts/changed-areas.sh)). A frontend-only
  change does not run the Java tests. On `main` everything always runs.
- The Java tests are split into four parallel groups: `company`, `user`, `notification` and `rest` (everything else).
  **Unit tests** gathers the result.
- The protection of `main` depends on the names of the jobs: do not change them without updating it.

## Common tasks

| I want to... | You have to... |
|---|---|
| Add a Java service | Add it to `pom.xml` (its tests go into `rest`) and to [images.json](../../.github/images.json) |
| Deploy a new image | Set `"deploy": true` in `images.json` and complete `compose.prod.yml` and `remote-deploy.sh` |
| Use another version of an image in the tests | Also change it in the `images` matrix of `ci.yml` or `e2e.yml` |
| Dismiss a Gitleaks false positive | Add its `Fingerprint` to [.gitleaksignore](../../.gitleaksignore) |

If Gitleaks finds a **real** secret, it must be revoked: the repository is public and deleting it from the code is not enough.

**Dependencies** only warns in PRs, but fails in the weekly review while any vulnerability is pending.

## Results

Each run shows in its **Summary** tab the tests per module and the ones that fail. The scripts write in color
through [log.sh](../../.github/scripts/log.sh) (`log_ok`, `log_warn`, `log_error`...).
