#!/bin/bash
# First startup of the EC2 (Amazon Linux 2023): Docker, Compose, git and swap. GitHub Actions deploys the
# application over SSM (infrastructure/aws/remote-deploy.sh); there are no secrets or application code here.
set -euxo pipefail

dnf install -y docker git
systemctl enable --now docker

# Compose v2 as a CLI plugin (AL2023 does not package it).
COMPOSE_VERSION=v2.32.4
mkdir -p /usr/libexec/docker/cli-plugins
curl -fsSL -o /usr/libexec/docker/cli-plugins/docker-compose \
  "https://github.com/docker/compose/releases/download/${COMPOSE_VERSION}/docker-compose-linux-x86_64"
chmod 755 /usr/libexec/docker/cli-plugins/docker-compose

# 4 GB of swap: headroom for JVM startup peaks (they all start at once after turning on the instance).
if [ ! -f /swapfile ]; then
  dd if=/dev/zero of=/swapfile bs=1M count=4096
  chmod 600 /swapfile
  mkswap /swapfile
  echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi
swapon -a
sysctl -w vm.swappiness=10
echo 'vm.swappiness=10' > /etc/sysctl.d/90-sanigest.conf

# Bounded container logs: the disk is 30 GB.
cat > /etc/docker/daemon.json <<'JSON'
{"log-driver":"json-file","log-opts":{"max-size":"20m","max-file":"3"}}
JSON
systemctl restart docker

install -d -m 700 /opt/sanigest /opt/sanigest/state
