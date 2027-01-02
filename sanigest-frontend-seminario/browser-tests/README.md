# Browser tests

The operations that can never fail (sell, collect, buy, pay, issue a credit note and close the shift), with Playwright, in Spanish and English and on desktop (1366 px) and phone (390 px) width. They run against the real services and the real build of the app. In CI: [browser-tests.yml](../../.github/workflows/browser-tests.yml).

## Run them locally

1. Stop the frontend's development server: the tests need port 3000, the only one Keycloak accepts.
2. In `SaniGest-Seminario-2/`, start the services without the gateway's request limit (all the tests together exceed it):

   ```bash
   GATEWAY_RATE_LIMIT_ENABLED=false docker compose up -d
   ```

   In PowerShell: `$env:GATEWAY_RATE_LIMIT_ENABLED='false'; docker compose up -d`
3. Only the first time, in the same folder, create the company of the tests. It takes a minute and has its own user, so your demo company is not touched:

   ```bash
   docker compose run --rm --no-deps -e DEV_SEED_EMAIL=browser-tests@sanigest.local -e DEV_SEED_HISTORY=false dev-seed
   ```

4. Only the first time, in `sanigest-frontend-seminario/`, download the browser: `npx playwright install chromium`
5. In the same folder, run the tests:

   | Command | What it runs |
   |---|---|
   | `npm run test:browser` | Everything |
   | `npm run test:browser -- --project=phone-en` | One combination: `desktop-es`, `desktop-en`, `phone-es` or `phone-en` |
   | `npm run test:browser -- --headed` | Everything, with the browser in view |

If you changed `DEV_SEED_PASSWORD`, set `BROWSER_TESTS_PASSWORD` to the same value.

## When one fails

`npx playwright show-report` opens the report with the video and the trace (each step with its screen, its requests and the console). In CI they are in the run's artifact, together with the services' logs.

## When writing one

- Select by role and visible name. The names come from the app's own dictionaries (`texts`), never written by hand, so each test works in both languages.
- Move through the menu (`openModule`), not by address.
- A test creates what it needs and works in a company that already has things: it does not assume counts or balances.
- No retries and no fixed waits.
