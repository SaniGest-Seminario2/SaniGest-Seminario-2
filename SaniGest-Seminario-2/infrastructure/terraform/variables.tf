variable "region" {
  type    = string
  default = "us-east-1"
}

# m7i-flex.large (2 vCPU, 8 GB) is eligible for the AWS free plan (accounts created since July 2025) and is enough
# for the ~8 JVMs, Keycloak, Kafka and the PostgreSQL instances. With less than 8 GB the stack does not start
# reliably.
variable "instance_type" {
  type    = string
  default = "m7i-flex.large"
}

variable "root_volume_gb" {
  type    = number
  default = 30
}

# Repository that may deploy through OIDC (owner/name, exactly as shown on GitHub).
variable "github_repository" {
  type    = string
  default = "SaniGest-Seminario2/SaniGest-Seminario-2"
}

# The same repository with GitHub's immutable IDs (owner@id/name@id): alternative format of the OIDC token's "sub".
# The role accepts both.
variable "github_repository_immutable" {
  type    = string
  default = "SaniGest-Seminario2@353934099/SaniGest-Seminario-2@1458014126"
}

# Branches whose workflows may assume the deployment role. "release-dev" deploys; "main" only for the on/off
# workflow launched by hand.
variable "github_branches" {
  type    = list(string)
  default = ["release-dev", "main"]
}

# Optional custom domain. Empty: <ip-with-dashes>.sslip.io is used, which resolves to the Elastic IP without registering anything.
variable "domain" {
  type    = string
  default = ""
}

# true if the account already has GitHub's OIDC provider (there can only be one per account).
variable "github_oidc_provider_exists" {
  type    = bool
  default = false
}
