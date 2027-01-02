#!/usr/bin/env bash
# Turns the EC2 on or off, or queries it. Run by the Power and Deploy workflows, with the AWS session already
# open:
#   INSTANCE_ID=i-... [DOMAIN=...] instance-power.sh start|stop|status|ready
# "ready" turns it on if needed and waits until it accepts commands over SSM.
set -euo pipefail
# shellcheck source=.github/scripts/lib/log.sh
source "$(dirname "${BASH_SOURCE[0]}")/../../../.github/scripts/lib/log.sh"

: "${INSTANCE_ID:?INSTANCE_ID}"

instance_state() {
  aws ec2 describe-instances --instance-ids "$INSTANCE_ID" \
    --query 'Reservations[0].Instances[0].State.Name' --output text
}

start() {
  aws ec2 start-instances --instance-ids "$INSTANCE_ID" >/dev/null
  aws ec2 wait instance-running --instance-ids "$INSTANCE_ID"
}

report_state() {
  local state
  state=$(instance_state)
  log_info "State: $state"
  summary "State: **$state**"
}

case "${1:-}" in
  start)
    log_title "Starting the instance"
    start
    log_ok "Started. The app will be available in a few minutes: https://${DOMAIN:-}"
    summary "🟢 Started. The app will be available in a few minutes: https://${DOMAIN:-}"
    report_state
    ;;
  stop)
    log_title "Stopping the instance"
    aws ec2 stop-instances --instance-ids "$INSTANCE_ID" >/dev/null
    aws ec2 wait instance-stopped --instance-ids "$INSTANCE_ID"
    log_ok "Stopped"
    summary "🔴 Stopped."
    report_state
    ;;
  status)
    report_state
    ;;
  ready)
    log_title "Preparing the instance"
    state=$(instance_state)
    log_info "State: $state"
    if [ "$state" = "stopping" ]; then
      aws ec2 wait instance-stopped --instance-ids "$INSTANCE_ID"
      state=stopped
    fi
    if [ "$state" = "stopped" ]; then
      start
      log_ok "Started"
    fi
    # The SSM agent takes a while to register after startup (and on the first startup, user_data installs Docker).
    for _ in $(seq 1 60); do
      ping=$(aws ssm describe-instance-information \
        --filters "Key=InstanceIds,Values=$INSTANCE_ID" \
        --query 'InstanceInformationList[0].PingStatus' --output text)
      if [ "$ping" = "Online" ]; then
        log_ok "The instance accepts commands over SSM"
        exit 0
      fi
      sleep 10
    done
    log_error "The instance does not show up in SSM"
    exit 1
    ;;
  *)
    log_error "Usage: instance-power.sh start|stop|status|ready"
    exit 2
    ;;
esac
