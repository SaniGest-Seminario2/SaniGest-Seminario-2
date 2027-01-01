# Working on SaniGest

ERP for Dominican SMEs. `SaniGest-Seminario-2/` is the backend, `sanigest-frontend-seminario/` the frontend and `.github/` the CI/CD.
Each of the first two has its own `CLAUDE.md` with the rules of its layers: read it before changing anything there. The work plan,
the decisions already made and the definition of done are in `TODO.md`.

**Organization counts as much as behavior.** Code that works but is in the wrong place is not finished.

## Before writing

1. Find the closest existing feature and follow its structure, names and tests.
2. Say what the class or function *is* (service, repository, calculator, view...). That decides its folder.
3. Look for it first: in `libraries/`, in `utils/`, in `shared/`, in `components/common/`. If a second service needs the same
   code, move it to a library instead of copying it.

If nothing fits, propose the new category to the user. Never leave it in a folder that means something else.

## Rules for everything

- **One responsibility per layer.** No layer does another one's work, not even "just this once".
- **Names say what the thing is or does**, in full words: `outstandingBalance`, not `bal`, `data2`, `tmp`, `helper` or `Manager`.
  A name that needs a comment to be understood is the wrong name.
- **Architecture rules are code**: ArchUnit, ESLint and import-linter check them. If one fails, move the code. Do not add an
  exception, lower its severity or skip it unless the user agrees.
- **Code, comments, tests, logs, CI and `.md` files are in English.** What a person sees, errors included, is in the user's
  language and lives in the language files, never in the code.
- **No `.md` files inside `src/`, `services/`, `libraries/` or `infrastructure/`.** How something works goes in a comment next to the code;
  how to use it, in the README of the backend or the frontend.
- **No code, test, script or build reads documentation.** The source of truth is code, a contract or a data table.
- **Never edit a Flyway migration that already exists.** Add a new one.
- **No secrets** in the code, the history, the logs or the tests.
- **Tests go next to what they test** and move with it. A bug fix comes with the test that fails without it.
- Do not widen the task. Mention what you find outside it.

## CI/CD (`.github/`)

- `workflows/`: one file per purpose, which says at the top what it is for. They coordinate; logic longer than a few lines is a script.
- `actions/`: steps that several jobs repeat (`setup-maven`, `setup-node`, `python-service`).
- `scripts/`, by what they do: `lib/` (shared functions), `plan/` (what has to run), `setup/` (prepares the runner), `checks/`
  (can fail the build) and `report/` (only informs).
- If a test reads a file from another area, `scripts/plan/changed-areas.sh` has to run that test when the file changes.
- The protection of `main` requires these jobs of `ci.yml` by name: `Syntax and compilation`, `Unit tests`, `Frontend`, `Analytics service`,
  `Assistant service` and `Document service`. Do not rename them or repeat a name in another workflow. A new service with its own job is
  added to the required ones, which the user has to approve.
- Image versions are pinned (never `latest`) and the same everywhere. A new image goes in `images.json`.
- `release-dev` deploys to dev. Deploying, turning on AWS or spending money needs the user's approval.

## Before saying it is done

Run what you changed, and say plainly what you did not run.

| Change | From | Command |
|---|---|---|
| Java | `SaniGest-Seminario-2/` | `mvn clean test -pl services/<name> -am` (needs Docker) |
| Python | `services/<name>/` | `ruff check .`, `lint-imports`, `pytest` |
| Frontend | `sanigest-frontend-seminario/` | `npm run lint`, `npm run typecheck`, `npm run build`, `npx vitest run` |
| CI, scripts, Compose | root | `actionlint`, `shellcheck`, `bash .github/scripts/checks/compose.sh` |

- Use `clean`: VS Code's Java server rewrites `target/classes` and hides errors.
- On Windows, run Vitest from PowerShell. From Git Bash every test fails.

## Git

- One branch per topic (`feat/`, `fix/`, `refactor/`, `chore/`) and a pull request to `main`. Nothing goes straight to `main`.
- Moving or renaming goes in a different commit from changing behavior.
- Commit, push and merge when the user asks for it.
