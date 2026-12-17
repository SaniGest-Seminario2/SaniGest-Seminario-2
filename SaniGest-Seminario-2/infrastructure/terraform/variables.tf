variable "region" {
  type    = string
  default = "us-east-1"
}

# m7i-flex.large (2 vCPU, 8 GB) es apta para el free plan de AWS (cuentas creadas desde julio de 2025) y basta para
# los ~8 JVM, Keycloak, Kafka y los PostgreSQL. Con menos de 8 GB el stack no arranca de forma estable.
variable "instance_type" {
  type    = string
  default = "m7i-flex.large"
}

variable "root_volume_gb" {
  type    = number
  default = 30
}

# Repositorio que puede desplegar vía OIDC (owner/nombre, tal como aparece en GitHub).
variable "github_repository" {
  type    = string
  default = "SaniGest-Seminario2/SaniGest-Seminario-2"
}

# IDs numéricos inmutables de la organización y del repositorio: GitHub los incluye en el sub del token OIDC.
# Consultarlos con: gh api repos/<owner>/<repo> --jq '.owner.id, .id'
variable "github_owner_id" {
  type    = string
  default = "353934099"
}

variable "github_repository_id" {
  type    = string
  default = "1458014126"
}

# Ramas cuyos workflows pueden asumir el rol de despliegue. "release" despliega; "main" solo para el workflow de
# encender/apagar lanzado a mano.
variable "github_branches" {
  type    = list(string)
  default = ["release", "main"]
}

# Dominio propio opcional. Vacío: se usa <ip-con-guiones>.sslip.io, que resuelve a la Elastic IP sin registrar nada.
variable "domain" {
  type    = string
  default = ""
}

# true si la cuenta ya tiene el proveedor OIDC de GitHub (solo puede existir uno por cuenta).
variable "github_oidc_provider_exists" {
  type    = bool
  default = false
}
