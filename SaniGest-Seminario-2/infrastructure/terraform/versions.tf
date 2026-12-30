terraform {
  required_version = ">= 1.10"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }

  # Partial configuration: bucket and region come from backend.hcl (copy backend.hcl.example).
  # use_lockfile: native locking in S3, with no DynamoDB table.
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
