#!/bin/bash
# Primer arranque de la EC2 (Amazon Linux 2023): Docker, Compose, git y swap. El despliegue de la aplicación lo hace
# GitHub Actions por SSM (infrastructure/aws/remote-deploy.sh); aquí no hay secretos ni código de la aplicación.
set -euxo pipefail

dnf install -y docker git
systemctl enable --now docker

# Compose v2 como plugin del CLI (AL2023 no lo empaqueta).
COMPOSE_VERSION=v2.32.4
mkdir -p /usr/libexec/docker/cli-plugins
curl -fsSL -o /usr/libexec/docker/cli-plugins/docker-compose \
  "https://github.com/docker/compose/releases/download/${COMPOSE_VERSION}/docker-compose-linux-x86_64"
chmod 755 /usr/libexec/docker/cli-plugins/docker-compose

# Swap de 4 GB: margen ante picos de arranque de los JVM (todos arrancan a la vez tras encender la instancia).
if [ ! -f /swapfile ]; then
  dd if=/dev/zero of=/swapfile bs=1M count=4096
  chmod 600 /swapfile
  mkswap /swapfile
  echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi
swapon -a
sysctl -w vm.swappiness=10
echo 'vm.swappiness=10' > /etc/sysctl.d/90-sanigest.conf

# Logs de contenedores acotados: el disco es de 30 GB.
cat > /etc/docker/daemon.json <<'JSON'
{"log-driver":"json-file","log-opts":{"max-size":"20m","max-file":"3"}}
JSON
systemctl restart docker

install -d -m 700 /opt/sanigest /opt/sanigest/state
