terraform {
  required_version = ">= 1.10"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }

  # Configuración parcial: bucket y región vienen de backend.hcl (copiar backend.hcl.example).
  # use_lockfile: bloqueo nativo en S3, sin tabla DynamoDB.
  backend "s3" {
    key          = "sanigest/prod/terraform.tfstate"
    encrypt      = true
    use_lockfile = true
  }
}

provider "aws" {
  region = var.region
  default_tags {
    tags = { Project = "sanigest", Environment = "prod", ManagedBy = "terraform" }
  }
}
