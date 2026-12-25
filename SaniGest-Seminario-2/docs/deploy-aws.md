# Despliegue en AWS

Entorno de demostración de bajo coste: **una EC2** (`m7i-flex.large`, 8 GB) que ejecuta el mismo `compose.yml` de
desarrollo más [compose.prod.yml](../compose.prod.yml) y, en dev, [compose.dev.yml](../compose.dev.yml).
Sin RDS, MSK, ALB ni NAT Gateway.

```
Internet ──443──▶ Caddy (edge) ─┬─ <dominio>        → frontend (estático)
                                ├─ api.<dominio>    → gateway-service:8082
                                ├─ auth.<dominio>   → keycloak:8080
                                └─ mail.<dominio>   → mailpit:8025 (usuario/contraseña)
```

- **Dominio**: `<ip-con-guiones>.sslip.io` (resuelve a la Elastic IP sin registrar nada). Certificados de Let's
  Encrypt automáticos con Caddy. Para usar un dominio propio: variable `domain` de Terraform + registros DNS A.
- **Coste aproximado** (us-east-1): ~6 USD/mes fijos (disco + IP) + ~0,10 USD por hora encendida. Apagarla cuando no
  se use (workflow **Power**).
- **Correo**: no sale a Internet. Keycloak (verificación de cuenta) y las invitaciones se ven en Mailpit
  (`https://mail.<dominio>`).

## Piezas

| Pieza | Dónde |
|---|---|
| Bucket del estado de Terraform | [infrastructure/terraform/bootstrap](../infrastructure/terraform/bootstrap) |
| EC2, Elastic IP, security group, roles IAM, OIDC de GitHub | [infrastructure/terraform](../infrastructure/terraform) |
| Instalación de Docker y swap (primer arranque) | [user_data.sh](../infrastructure/terraform/user_data.sh) |
| Despliegue en la instancia (genera secretos, `.env`, `compose up`) | [remote-deploy.sh](../infrastructure/aws/remote-deploy.sh) |
| Caddy + build del frontend | [infrastructure/edge](../infrastructure/edge) |
| CI/CD | `.github/workflows/deploy.yml` (push a `release-dev`) y `power.yml` (encender/apagar); lanzan [ssm-deploy.sh](../infrastructure/aws/ssm-deploy.sh) e [instance-power.sh](../infrastructure/aws/instance-power.sh) |

## Flujo de ramas

`feat/*` → PR a **`main`** (CI) → PR **`main` → `release-dev`** → al fusionar, **Deploy** construye las imágenes, las
publica en GHCR (`ghcr.io/<owner>/sanigest-*:<sha>`) y las despliega por SSM. También se puede lanzar a mano
(Actions → Deploy → Run workflow, sobre `release-dev`).

## Ambiente dev

`release-dev` despliega con `ENVIRONMENT: dev` ([deploy.yml](../../.github/workflows/deploy.yml)). Nada es real:

| | En dev |
|---|---|
| Correos | Los captura Mailpit |
| Pagos de suscripción | Simulados ([subscriptions.md](subscriptions.md)) |
| Factura electrónica | DGII simulada, sin validez fiscal ([electronic-invoicing.md](electronic-invoicing.md)) |
| Asistente | Apagado: sin `ANTHROPIC_API_KEY`, el chat aparece como no disponible |

## Puesta en marcha (una vez)

Requisitos: Terraform ≥ 1.10 (`winget install Hashicorp.Terraform`) y AWS CLI con el perfil `sanigest`
(`aws sso login --profile sanigest`).

```powershell
$env:AWS_PROFILE = "sanigest"

# 1. Bucket del estado
cd SaniGest-Seminario-2/infrastructure/terraform/bootstrap
terraform init
terraform apply            # anota la salida "bucket"

# 2. Infraestructura
cd ..
Copy-Item backend.hcl.example backend.hcl   # y pon el bucket
terraform init -backend-config=backend.hcl
terraform apply
terraform output github_variables
```

3. En GitHub → Settings → Secrets and variables → Actions → **Variables**, crear las cuatro de `github_variables`:
   `AWS_REGION`, `AWS_DEPLOY_ROLE_ARN`, `EC2_INSTANCE_ID`, `SANIGEST_DOMAIN`. No hay secretos que crear.
4. Abrir un PR `main` → `release-dev` y fusionarlo (o lanzar **Deploy** a mano). El primer despliegue tarda ~15–20 min
   (compila las imágenes y arranca Keycloak por primera vez).
5. Abrir `https://<dominio>`, registrarse, y verificar el correo desde `https://mail.<dominio>`.

## Operación

```powershell
# Secretos generados en la instancia (contraseña de admin de Keycloak, usuario de Mailpit...)
aws ssm get-parameter --name /sanigest/prod/secrets --with-decryption --query Parameter.Value --output text

# Consola en la instancia (sin SSH; requiere el plugin de Session Manager)
aws ssm start-session --target <instance_id>
sudo -i; cd /opt/sanigest/repo/SaniGest-Seminario-2
docker compose ps
docker compose logs -f gateway-service
```

- **Apagar / encender**: Actions → **Power** (`stop` / `start`). Al encender, los contenedores se levantan solos
  (~7–10 min). Un despliegue enciende la instancia si estaba apagada.
- **Secretos**: se generan una sola vez en `/opt/sanigest/state/secrets.env`. No borrarlo: las bases de datos ya
  creadas conservan sus contraseñas.
- **Datos**: viven en volúmenes Docker del disco de la instancia. `terraform destroy` (o reemplazar la instancia)
  **los borra**.
- **Borrar todo**: `terraform destroy` en `infrastructure/terraform`. El bucket del estado tiene `prevent_destroy`.

## Límites conocidos

- Un solo nodo, sin copias de seguridad ni alta disponibilidad: es un entorno de demostración.
- gRPC en PLAINTEXT dentro de la red de Docker (no sale de la instancia); el perfil `prod` de Spring no se activa.
- El token de GitHub del job viaja en el comando SSM (visible en el historial de Run Command de la cuenta); caduca
  al terminar el job.
- La URL pública queda fijada en el build del frontend: si cambia la IP o el dominio, actualizar
  `SANIGEST_DOMAIN` y volver a desplegar.
