# Despliegue de bajo coste: una sola EC2 con Docker Compose (mismo compose.yml que en local + compose.prod.yml).
# Sin RDS, MSK, ALB ni NAT Gateway: cada uno costaría más que toda la instancia. Ver docs/deploy-aws.md.

data "aws_caller_identity" "current" {}

# Red propia mínima (sin NAT Gateway, que cuesta ~32 USD/mes): una subred pública con internet gateway. No se usa la
# VPC por defecto porque no todas las cuentas la tienen.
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

# Amazon Linux 2023 trae el agente de SSM: se administra sin abrir el puerto 22 ni gestionar llaves SSH.
data "aws_ssm_parameter" "al2023" {
  name = "/aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-x86_64"
}

locals {
  domain = var.domain != "" ? var.domain : "${replace(aws_eip.app.public_ip, ".", "-")}.sslip.io"
}

# Solo HTTP/HTTPS hacia Caddy. Bases de datos, Kafka, gRPC y los servicios quedan en la red interna de Docker.
resource "aws_security_group" "app" {
  name        = "sanigest-app"
  description = "SaniGest: solo HTTP/HTTPS publico (Caddy)"
  vpc_id      = aws_vpc.main.id
}

resource "aws_vpc_security_group_ingress_rule" "http" {
  security_group_id = aws_security_group.app.id
  description       = "HTTP (redireccion a HTTPS y reto ACME)"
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
  description       = "Salida: imagenes, paquetes, Let's Encrypt y SSM"
  cidr_ipv4         = "0.0.0.0/0"
  ip_protocol       = "-1"
}

resource "aws_instance" "app" {
  ami           = data.aws_ssm_parameter.al2023.value
  instance_type = var.instance_type
  subnet_id     = aws_subnet.public.id
  # user_data descarga paquetes en el primer arranque, antes de asociar la Elastic IP: necesita salida a Internet.
  associate_public_ip_address = true
  depends_on                  = [aws_route_table_association.public]
  vpc_security_group_ids      = [aws_security_group.app.id]
  iam_instance_profile        = aws_iam_instance_profile.app.name
  # Sin CRLF: en Windows git puede convertir los finales de línea y bash fallaría en la instancia.
  user_data = replace(file("${path.module}/user_data.sh"), "\r\n", "\n")

  # IMDSv2 obligatorio: evita que un SSRF lea las credenciales del rol con un simple GET.
  metadata_options {
    http_tokens                 = "required"
    http_put_response_hop_limit = 1
  }

  root_block_device {
    volume_type = "gp3"
    volume_size = var.root_volume_gb
    encrypted   = true
  }

  # Las bases de datos viven en este disco: una AMI nueva no debe reemplazar la instancia (y borrar los datos).
  lifecycle {
    ignore_changes = [ami, user_data]
  }

  tags = { Name = "sanigest-app" }
}

# IP fija: el dominio sslip.io, el issuer de Keycloak y el build del frontend dependen de ella. Se conserva al
# apagar la instancia (cuesta ~3,6 USD/mes igualmente).
resource "aws_eip" "app" {
  domain = "vpc"
  tags   = { Name = "sanigest-app" }
}

resource "aws_eip_association" "app" {
  instance_id   = aws_instance.app.id
  allocation_id = aws_eip.app.id
}
