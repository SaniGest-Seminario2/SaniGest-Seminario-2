# Low-cost deployment: a single EC2 with Docker Compose (same compose.yml as locally + compose.prod.yml).
# No RDS, MSK, ALB or NAT Gateway: each one would cost more than the whole instance. See docs/deploy-aws.md.

data "aws_caller_identity" "current" {}

# Its own minimal network (no NAT Gateway, which costs ~32 USD/month): one public subnet with an internet gateway.
# The default VPC is not used because not every account has one.
data "aws_availability_zones" "available" {
  state = "available"
}

resource "aws_vpc" "main" {
  cidr_block           = "10.40.0.0/16"
  enable_dns_support   = true
  enable_dns_hostnames = true
  tags                 = { Name = "sanigest" }
}

resource "aws_internet_gateway" "main" {
  vpc_id = aws_vpc.main.id
  tags   = { Name = "sanigest" }
}

resource "aws_subnet" "public" {
  vpc_id            = aws_vpc.main.id
  cidr_block        = "10.40.1.0/24"
  availability_zone = data.aws_availability_zones.available.names[0]
  tags              = { Name = "sanigest-public" }
}

resource "aws_route_table" "public" {
  vpc_id = aws_vpc.main.id
  route {
    cidr_block = "0.0.0.0/0"
    gateway_id = aws_internet_gateway.main.id
  }
  tags = { Name = "sanigest-public" }
}

resource "aws_route_table_association" "public" {
  subnet_id      = aws_subnet.public.id
  route_table_id = aws_route_table.public.id
}

# Amazon Linux 2023 ships with the SSM agent: it is managed without opening port 22 or handling SSH keys.
data "aws_ssm_parameter" "al2023" {
  name = "/aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-x86_64"
}

locals {
  domain = var.domain != "" ? var.domain : "${replace(aws_eip.app.public_ip, ".", "-")}.sslip.io"
}

# Only HTTP/HTTPS to Caddy. Databases, Kafka, gRPC and the services stay on Docker's internal network.
resource "aws_security_group" "app" {
  name        = "sanigest-app"
  description = "SaniGest: solo HTTP/HTTPS publico (Caddy)"
  vpc_id      = aws_vpc.main.id
}

resource "aws_vpc_security_group_ingress_rule" "http" {
  security_group_id = aws_security_group.app.id
  description       = "HTTP (redirect to HTTPS and ACME challenge)"
  cidr_ipv4         = "0.0.0.0/0"
  ip_protocol       = "tcp"
  from_port         = 80
  to_port           = 80
}

resource "aws_vpc_security_group_ingress_rule" "https" {
  security_group_id = aws_security_group.app.id
  description       = "HTTPS"
  cidr_ipv4         = "0.0.0.0/0"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
}

resource "aws_vpc_security_group_egress_rule" "all" {
  security_group_id = aws_security_group.app.id
  description       = "Egress: images, packages, Lets Encrypt and SSM"
  cidr_ipv4         = "0.0.0.0/0"
  ip_protocol       = "-1"
}

resource "aws_instance" "app" {
  ami           = data.aws_ssm_parameter.al2023.value
  instance_type = var.instance_type
  subnet_id     = aws_subnet.public.id
  # user_data downloads packages on the first startup, before the Elastic IP is associated: it needs Internet access.
  associate_public_ip_address = true
  depends_on                  = [aws_route_table_association.public]
  vpc_security_group_ids      = [aws_security_group.app.id]
  iam_instance_profile        = aws_iam_instance_profile.app.name
  # No CRLF: on Windows git may convert line endings, and bash would fail on the instance.
  user_data = replace(file("${path.module}/user_data.sh"), "\r\n", "\n")

  # IMDSv2 required: prevents an SSRF from reading the role's credentials with a simple GET.
  metadata_options {
    http_tokens                 = "required"
    http_put_response_hop_limit = 1
  }

  root_block_device {
    volume_type = "gp3"
    volume_size = var.root_volume_gb
    encrypted   = true
  }

  # The databases live on this disk: a new AMI must not replace the instance (and delete the data).
  lifecycle {
    ignore_changes = [ami, user_data]
  }

  tags = { Name = "sanigest-app" }
}

# Fixed IP: the sslip.io domain, Keycloak's issuer and the frontend build depend on it. It is kept when the
# instance is turned off (it costs ~3.6 USD/month all the same).
resource "aws_eip" "app" {
  domain = "vpc"
  tags   = { Name = "sanigest-app" }
}

resource "aws_eip_association" "app" {
  instance_id   = aws_instance.app.id
  allocation_id = aws_eip.app.id
}
