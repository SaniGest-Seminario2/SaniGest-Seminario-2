# --- Rol de la instancia: SSM (sesiones y Run Command) y su propio parámetro de secretos. ---

data "aws_iam_policy_document" "ec2_assume" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ec2.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "app" {
  name               = "sanigest-app-instance"
  assume_role_policy = data.aws_iam_policy_document.ec2_assume.json
}

resource "aws_iam_role_policy_attachment" "ssm_core" {
  role       = aws_iam_role.app.name
  policy_arn = "arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore"
}

# Los secretos se generan en la instancia (nunca pasan por Terraform ni GitHub) y se guardan aquí como copia
# legible con la CLI: aws ssm get-parameter --name /sanigest/prod/secrets --with-decryption
data "aws_iam_policy_document" "app_secrets" {
  statement {
    actions = ["ssm:PutParameter", "ssm:GetParameter"]
    resources = [
      "arn:aws:ssm:${var.region}:${data.aws_caller_identity.current.account_id}:parameter/sanigest/prod/*"
    ]
  }
}

resource "aws_iam_role_policy" "app_secrets" {
  name   = "sanigest-prod-secrets"
  role   = aws_iam_role.app.id
  policy = data.aws_iam_policy_document.app_secrets.json
}

resource "aws_iam_instance_profile" "app" {
  name = "sanigest-app-instance"
  role = aws_iam_role.app.name
}

# --- GitHub Actions: OIDC, sin access keys guardadas en GitHub. ---

resource "aws_iam_openid_connect_provider" "github" {
  count          = var.github_oidc_provider_exists ? 0 : 1
  url            = "https://token.actions.githubusercontent.com"
  client_id_list = ["sts.amazonaws.com"]
}

data "aws_iam_openid_connect_provider" "github" {
  count = var.github_oidc_provider_exists ? 1 : 0
  url   = "https://token.actions.githubusercontent.com"
}

locals {
  github_repository_with_ids = format("%s@%s/%s@%s",
    split("/", var.github_repository)[0], var.github_owner_id,
  split("/", var.github_repository)[1], var.github_repository_id)
  github_oidc_arn = var.github_oidc_provider_exists ? data.aws_iam_openid_connect_provider.github[0].arn : aws_iam_openid_connect_provider.github[0].arn
}

data "aws_iam_policy_document" "github_assume" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [local.github_oidc_arn]
    }
    condition {
      test     = "StringEquals"
      variable = "token.actions.githubusercontent.com:aud"
      values   = ["sts.amazonaws.com"]
    }
    # Solo workflows de las ramas indicadas de este repositorio (no forks ni pull requests).
    condition {
      test     = "StringEquals"
      variable = "token.actions.githubusercontent.com:sub"
      # GitHub emite el sub con los IDs inmutables (repo:Owner@id/Repo@id:ref:...); se admite también el formato
      # antiguo sin IDs. Valores exactos: un comodín admitiría organizaciones con un nombre que empiece igual.
      values = flatten([for b in var.github_branches : [
        "repo:${var.github_repository}:ref:refs/heads/${b}",
        "repo:${local.github_repository_with_ids}:ref:refs/heads/${b}",
      ]])
    }
  }
}

resource "aws_iam_role" "github_deploy" {
  name                 = "sanigest-github-deploy"
  assume_role_policy   = data.aws_iam_policy_document.github_assume.json
  max_session_duration = 3600
}

# Mínimo para desplegar y encender/apagar: Run Command en esta instancia y nada más.
data "aws_iam_policy_document" "github_deploy" {
  statement {
    sid     = "RunCommandOnInstance"
    actions = ["ssm:SendCommand"]
    resources = [
      aws_instance.app.arn,
      "arn:aws:ssm:${var.region}::document/AWS-RunShellScript",
    ]
  }
  statement {
    sid       = "ReadCommandResults"
    actions   = ["ssm:GetCommandInvocation", "ssm:ListCommandInvocations", "ssm:DescribeInstanceInformation"]
    resources = ["*"]
  }
  statement {
    sid       = "PowerInstance"
    actions   = ["ec2:StartInstances", "ec2:StopInstances"]
    resources = [aws_instance.app.arn]
  }
  statement {
    sid       = "DescribeInstances"
    actions   = ["ec2:DescribeInstances", "ec2:DescribeInstanceStatus"]
    resources = ["*"]
  }
}

resource "aws_iam_role_policy" "github_deploy" {
  name   = "sanigest-github-deploy"
  role   = aws_iam_role.github_deploy.id
  policy = data.aws_iam_policy_document.github_deploy.json
}
