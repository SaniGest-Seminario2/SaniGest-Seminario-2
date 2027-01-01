# Pruebas con JMeter

Pruebas de la API a través del gateway, contra el entorno local de Docker. Hace falta JMeter 5.6 en el `PATH`, los
contenedores levantados y los usuarios de demo que crea `dev-seed`.

```powershell
./jmeter/ejecutar.ps1 01-humo
./jmeter/ejecutar.ps1 03-carga -Propiedades usuarios=50,duracion=300
```

| Plan | Qué comprueba | Duración | ¿Escribe? |
|---|---|---|---|
| `01-humo` | Login y una lectura de cada módulo | 5 s | No (*) |
| `02-funcional` | Reglas de negocio, validaciones, permisos por rol, aislamiento entre empresas, concurrencia y límite de solicitudes | 1–2 min | Sí |
| `03-carga` | Uso normal: 30 usuarios con pausas y unas 40 escrituras por minuto | 3 min | Sí |
| `04-picos` | Dos golpes de 100 usuarios sobre una base de 10 | 1,5 min | No (*) |
| `05-estres` | De 10 a 200 usuarios casi sin pausas; se detiene sola con más del 20 % de errores | 2 min | No (*) |
| `06-resistencia` | 20 usuarios durante 30 minutos | 30 min | No (*) |

(*) Salvo crear la empresa `JMETER_Empresa` la primera vez.

Cada ejecución deja en `jmeter/resultados/` (fuera de git) los datos, el log y `reporte/index.html`.

## Qué conviene saber

- **Datos**: todo se escribe en `JMETER_Empresa`, del usuario `demo@sanigest.local`. La empresa de demo solo se lee.
- **Contraseña**: no está en los planes. El script la toma de `-Password`, de `DEV_SEED_PASSWORD` o del valor por defecto
  de `compose.override.yml`.
- **Límite del gateway**: 300 solicitudes y 60 escrituras por minuto y usuario. Picos y estrés lo superarían, así que el
  script levanta un gateway temporal sin límite en el puerto 18082 y lo elimina al terminar. El normal no se toca.
- **Abrir un plan en la interfaz**: ejecuta `jmeter -Jpassword=<contraseña> -t jmeter/02-funcional.jmx`. Para picos y
  estrés hace falta además ese gateway temporal.
- **Los tiempos son de una máquina de desarrollo** que también ejecuta JMeter: sirven para comparar, no para predecir
  producción.

## Archivos de datos

- `datos/usuarios.csv`: los 7 usuarios de demo y su rol.
- `datos/permisos.csv`: código esperado para cada rol y ruta, según [CompanyRolePermissions.java](../services/company-service/src/main/java/com/sanigest/company/policy/CompanyRolePermissions.java).
- `datos/lecturas.csv`: las combinaciones permitidas, que usan las pruebas de rendimiento.
