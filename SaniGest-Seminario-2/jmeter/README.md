# JMeter tests

Tests of the API through the gateway, against the local Docker environment. They need JMeter 5.6 in the `PATH`, the containers running
and the demo users that `dev-seed` creates.

From `SaniGest-Seminario-2/`, in PowerShell:

```powershell
./jmeter/ejecutar.ps1 01-humo
./jmeter/ejecutar.ps1 03-carga -Propiedades usuarios=50,duracion=300
```

| Plan | What it checks | Duration | Does it write? |
|---|---|---|---|
| `01-humo` (smoke) | Sign-in and one read of each module | 5 s | No (*) |
| `02-funcional` (functional) | Business rules, validations, permissions by role, isolation between companies, concurrency and request limit | 1–2 min | Yes |
| `03-carga` (load) | Normal use: 30 users with pauses and about 40 writes per minute | 3 min | Yes |
| `04-picos` (spikes) | Two bursts of 100 users over a base of 10 | 1.5 min | No (*) |
| `05-estres` (stress) | From 10 to 200 users with almost no pauses; it stops by itself above 20 % of errors | 2 min | No (*) |
| `06-resistencia` (endurance) | 20 users for 30 minutes | 30 min | No (*) |

(*) Except creating the company `JMETER_Empresa` the first time.

Each run leaves the data, the log and `reporte/index.html` in `jmeter/resultados/`, which is not in git.

## Good to know

- **Data:** everything is written in `JMETER_Empresa`, which belongs to `demo@sanigest.local`. The demo company is only read.
- **Password:** it is not in the plans. The script takes it from `-Password`, from `DEV_SEED_PASSWORD` (the environment variable or
  `.env`) or from the default value in `compose.override.yml`.
- **Gateway limit:** 300 requests and 60 writes per minute and user. Spikes and stress would exceed it, so the script starts a temporary
  gateway without a limit on port 18082 and removes it at the end. The normal one is not touched.
- **Open a plan in the interface:** run `jmeter "-Jpassword=<password>" -t jmeter/02-funcional.jmx`. Spikes and stress also need that
  temporary gateway.
- **The times are those of a development machine** that is also running JMeter: use them to compare, not to predict production.

## Data files

- `datos/usuarios.csv`: the 7 demo users and their role.
- `datos/permisos.csv`: the code expected for each role and route, according to
  [CompanyRolePermissions.java](../services/company-service/src/main/java/com/sanigest/company/policy/CompanyRolePermissions.java).
- `datos/lecturas.csv`: the allowed combinations, which the performance tests use.
