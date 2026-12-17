output "domain" {
  value = local.domain
}

output "urls" {
  value = {
    app      = "https://${local.domain}"
    api      = "https://api.${local.domain}"
    keycloak = "https://auth.${local.domain}"
    mailpit  = "https://mail.${local.domain}"
  }
}

output "instance_id" {
  value = aws_instance.app.id
}

output "public_ip" {
  value = aws_eip.app.public_ip
}

output "github_deploy_role_arn" {
  value = aws_iam_role.github_deploy.arn
}

# Variables del repositorio que esperan los workflows (Settings → Secrets and variables → Actions → Variables).
output "github_variables" {
  value = {
    AWS_REGION          = var.region
    AWS_DEPLOY_ROLE_ARN = aws_iam_role.github_deploy.arn
    EC2_INSTANCE_ID     = aws_instance.app.id
    SANIGEST_DOMAIN     = local.domain
  }
}
