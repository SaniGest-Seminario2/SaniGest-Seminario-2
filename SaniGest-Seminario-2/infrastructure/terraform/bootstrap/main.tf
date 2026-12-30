# Bucket for Terraform's remote state. Applied only once, with local state (this directory has no backend):
#   terraform init && terraform apply
# Its "bucket" output feeds the backend in ../ (backend.hcl).
terraform {
  required_version = ">= 1.10"
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }
}

variable "region" {
  type    = string
  default = "us-east-1"
}

provider "aws" {
  region = var.region
  default_tags {
    tags = { Project = "sanigest", ManagedBy = "terraform" }
  }
}

data "aws_caller_identity" "current" {}

# The account ID makes the name globally unique without depending on random suffixes.
resource "aws_s3_bucket" "state" {
  bucket = "sanigest-tfstate-${data.aws_caller_identity.current.account_id}"

  # The state contains the full inventory: deleting it by accident leaves the infrastructure orphaned.
  lifecycle {
    prevent_destroy = true
  }
}

resource "aws_s3_bucket_versioning" "state" {
  bucket = aws_s3_bucket.state.id
  versioning_configuration {
    status = "Enabled"
  }
}

resource "aws_s3_bucket_server_side_encryption_configuration" "state" {
  bucket = aws_s3_bucket.state.id
  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

resource "aws_s3_bucket_public_access_block" "state" {
  bucket                  = aws_s3_bucket.state.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

# Old versions of the state: kept for 30 days so that a damaged state can be recovered without accumulating cost.
resource "aws_s3_bucket_lifecycle_configuration" "state" {
  bucket = aws_s3_bucket.state.id
  rule {
    id     = "expire-old-versions"
    status = "Enabled"
    filter {}
    noncurrent_version_expiration {
      noncurrent_days = 30
    }
  }
}

output "bucket" {
  value = aws_s3_bucket.state.bucket
}
