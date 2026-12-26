#!/usr/bin/env bash
# Candelum Hub installer: Mosquitto (TLS + Dynamic Security) and Candelum Manager.
# Usage: sudo ./install.sh [--secure-only] [--legacy-account PASSWORD] [--force]
#        sudo ./install.sh --uninstall | --purge
set -euo pipefail

SRC="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
VERSION="$(tr -d '[:space:]' < "$SRC/VERSION")"

CANDELUM_DIR=/etc/candelum
TLS_DIR=$CANDELUM_DIR/tls
MARKER=$CANDELUM_DIR/installed
OPT_DIR=/opt/candelum-manager
ENV_FILE=/etc/candelum-manager.env
UNIT_FILE=/etc/systemd/system/candelum-manager.service
MOSQ_MAIN=/etc/mosquitto/mosquitto.conf
MOSQ_CONF=/etc/mosquitto/conf.d/candelum.conf
DYNSEC_FILE=/var/lib/mosquitto/dynamic-security.json
SECRETS_FILE=/root/candelum-credentials.txt
INFO_BIN=/usr/local/sbin/candelum-info

MODE=install
SECURE_ONLY=0
FORCE=0
PURGE=0
LEGACY_PASS=""
ADMIN_PASS=""
MGR_PASS=""
PLUGIN=""

log()  { printf '\033[1;34m==>\033[0m %s\n' "$*"; }
warn() { printf '\033[1;33mwarning:\033[0m %s\n' "$*" >&2; }
die()  { printf '\033[1;31merror:\033[0m %s\n' "$*" >&2; exit 1; }

usage() {
  cat <<EOF
Candelum Hub installer $VERSION

  sudo ./install.sh                         install (plain MQTT on 1883 stays open for lights)
  sudo ./install.sh --secure-only           1883 listens on localhost only (lights without TLS stop working)
  sudo ./install.sh --legacy-account PASS   also create the shared 'esp32mqtt' account for old lights
  sudo ./install.sh --force                 replace an existing Mosquitto configuration (backed up first)
  sudo ./install.sh --uninstall             remove services and configuration, keep data and certificates
  sudo ./install.sh --purge                 remove everything, including accounts and certificates
EOF
}

rand() { openssl rand -base64 48 | tr -dc 'A-Za-z0-9' | cut -c1-24; }

parse_args() {
  while [ $# -gt 0 ]; do
    case "$1" in
      --secure-only) SECURE_ONLY=1 ;;
      --legacy-account)
        shift
        LEGACY_PASS="${1:-}"
        [ -n "$LEGACY_PASS" ] || die "--legacy-account needs a password"
        ;;
      --force) FORCE=1 ;;
      --uninstall) MODE=uninstall ;;
      --purge) MODE=uninstall; PURGE=1 ;;
      -h|--help) usage; exit 0 ;;
      *) usage; die "unknown option: $1" ;;
    esac
    shift
  done
}

preflight() {
  [ "$(id -u)" -eq 0 ] || die "run as root: sudo $0"
  command -v systemctl >/dev/null 2>&1 || die "systemd is required"
  command -v apt-get >/dev/null 2>&1 || die "only Debian-based systems (apt) are supported"
  local f
  for f in manager/manager.py manager/requirements.txt scripts/make-certs.sh scripts/setup-dynsec.sh \
           templates/candelum.conf.tmpl templates/candelum-manager.service \
           templates/candelum-manager.env.tmpl templates/candelum-info; do
    [ -f "$SRC/$f" ] || die "missing file in the package: $f"
  done
}

backup_existing() {
  local dir
  dir="/root/candelum-backup-$(date +%Y%m%d-%H%M%S)"
  warn "backing up the existing Mosquitto configuration to $dir"
  mkdir -p "$dir"
  [ -d /etc/mosquitto ] && cp -a /etc/mosquitto "$dir/etc-mosquitto"
  [ -f "$DYNSEC_FILE" ] && mv "$DYNSEC_FILE" "$dir/"
  local f
  for f in /etc/mosquitto/conf.d/*.conf; do
    [ -e "$f" ] || continue
    mv "$f" "$dir/"
  done
  if [ -f "$MOSQ_MAIN" ]; then
    sed -i -E 's/^[[:space:]]*(listener|password_file|acl_file|allow_anonymous|plugin|per_listener_settings)([[:space:]].*)?$/# disabled by candelum: &/' "$MOSQ_MAIN"
  fi
}

check_existing_mosquitto() {
  [ -f "$MARKER" ] && return 0
  local custom=0 others=""
  if [ -d /etc/mosquitto/conf.d ]; then
    others="$(find /etc/mosquitto/conf.d -maxdepth 1 -name '*.conf' 2>/dev/null || true)"
  fi
  [ -n "$others" ] && custom=1
  [ -f "$DYNSEC_FILE" ] && custom=1
  if [ -f "$MOSQ_MAIN" ] && grep -qE '^[[:space:]]*(listener|password_file|acl_file|allow_anonymous|plugin)[[:space:]]' "$MOSQ_MAIN"; then
    custom=1
  fi
  if [ "$custom" -eq 1 ]; then
    [ "$FORCE" -eq 1 ] || die "an existing Mosquitto configuration was found. Use a clean machine, or re-run with --force (the old configuration is backed up first)."
    backup_existing
  fi
}

install_packages() {
  log "Installing packages"
  export DEBIAN_FRONTEND=noninteractive
  apt-get update -qq
  apt-get install -y -qq mosquitto mosquitto-clients python3 python3-venv openssl avahi-daemon curl ca-certificates
  command -v mosquitto_ctrl >/dev/null 2>&1 || die "mosquitto_ctrl is missing after installing mosquitto-clients"
  local ver
  ver="$(dpkg-query -W -f='${Version}' mosquitto)"
  dpkg --compare-versions "$ver" ge 2.0 || die "Mosquitto 2.0 or newer is required (found $ver)"
  PLUGIN="$(find /usr/lib /usr/local/lib -name 'mosquitto_dynamic_security.so' -print -quit 2>/dev/null || true)"
  [ -n "$PLUGIN" ] || die "Dynamic Security plugin (mosquitto_dynamic_security.so) not found"
  log "Mosquitto $ver, plugin: $PLUGIN"
}

load_or_create_secrets() {
  if [ -f "$SECRETS_FILE" ]; then
    ADMIN_PASS="$(grep '^admin_password=' "$SECRETS_FILE" | cut -d= -f2- || true)"
    MGR_PASS="$(grep '^manager_password=' "$SECRETS_FILE" | cut -d= -f2- || true)"
  fi
  if [ -z "$ADMIN_PASS" ] || [ -z "$MGR_PASS" ]; then
    [ -f "$DYNSEC_FILE" ] && die "$DYNSEC_FILE exists but $SECRETS_FILE does not. Run --purge first."
    ADMIN_PASS="$(rand)"
    MGR_PASS="$(rand)"
    ( umask 077
      printf 'admin_password=%s\nmanager_password=%s\n' "$ADMIN_PASS" "$MGR_PASS" > "$SECRETS_FILE" )
  fi
  chmod 600 "$SECRETS_FILE"
}

generate_certs() {
  log "Preparing TLS certificates"
  TLS_DIR="$TLS_DIR" bash "$SRC/scripts/make-certs.sh"
}

render_mosquitto_conf() {
  log "Writing the Mosquitto configuration"
  local plain="listener 1883"
  [ "$SECURE_ONLY" -eq 1 ] && plain="listener 1883 127.0.0.1"
  mkdir -p /etc/mosquitto/conf.d
  sed -e "s|@DYNSEC_PLUGIN@|$PLUGIN|" \
      -e "s|@DYNSEC_FILE@|$DYNSEC_FILE|" \
      -e "s|@PLAIN_LISTENER@|$plain|" \
      "$SRC/templates/candelum.conf.tmpl" > "$MOSQ_CONF"
  chmod 644 "$MOSQ_CONF"
  # Retained messages (home layout, light status) must survive a broker restart.
  if [ -f "$MOSQ_MAIN" ] && ! grep -qE '^[[:space:]]*persistence[[:space:]]' "$MOSQ_MAIN"; then
    printf '\npersistence true\npersistence_location /var/lib/mosquitto/\n' >> "$MOSQ_CONF"
  fi
}

init_dynsec() {
  if [ -f "$DYNSEC_FILE" ]; then
    log "Dynamic Security file already exists, keeping it"
    return 0
  fi
  log "Initialising Dynamic Security"
  systemctl stop mosquitto 2>/dev/null || true
  mosquitto_ctrl dynsec init "$DYNSEC_FILE" admin "$ADMIN_PASS" \
    || die "dynsec init failed (see: mosquitto_ctrl dynsec help)"
  chown mosquitto:mosquitto "$DYNSEC_FILE"
  chmod 600 "$DYNSEC_FILE"
}

dump_broker_logs() {
  echo "--- /var/log/mosquitto/mosquitto.log (last lines) ---" >&2
  tail -n 15 /var/log/mosquitto/mosquitto.log >&2 2>/dev/null || true
  echo "--- journalctl -u mosquitto (last lines) ---" >&2
  journalctl -u mosquitto -n 10 --no-pager >&2 2>/dev/null || true
  echo "--- AppArmor denials (if any) ---" >&2
  journalctl -k --no-pager 2>/dev/null | grep -i 'apparmor.*denied.*mosquitto' | tail -n 5 >&2 || true
}

apparmor_profile() {
  local f
  for f in /etc/apparmor.d/mosquitto /etc/apparmor.d/usr.sbin.mosquitto; do
    if [ -f "$f" ]; then
      echo "$f"
      return 0
    fi
  done
  return 0
}

apparmor_local_file() {
  local profile="$1" name
  name="$(grep -oE '<local/[^>]+>' "$profile" | head -n 1 | sed -E 's/<local\/(.*)>/\1/' || true)"
  [ -n "$name" ] || name="$(basename "$profile")"
  echo "/etc/apparmor.d/local/$name"
}

# Ubuntu/Mint ship an AppArmor profile that only lets Mosquitto read /etc/mosquitto/*
# and write mosquitto.db. Our certificates and the Dynamic Security file need explicit rules.
configure_apparmor() {
  command -v apparmor_parser >/dev/null 2>&1 || return 0
  local profile local_file
  profile="$(apparmor_profile)"
  [ -n "$profile" ] || return 0
  local_file="$(apparmor_local_file "$profile")"
  log "Allowing Mosquitto to use Candelum files in AppArmor ($local_file)"
  mkdir -p "$(dirname "$local_file")"
  touch "$local_file"
  sed -i '/# BEGIN candelum/,/# END candelum/d' "$local_file"
  cat >> "$local_file" <<EOF
# BEGIN candelum
$TLS_DIR/ r,
$TLS_DIR/* r,
$DYNSEC_FILE* rwk,
# END candelum
EOF
  apparmor_parser -r "$profile" || warn "could not reload the AppArmor profile $profile"
}

remove_apparmor_rules() {
  command -v apparmor_parser >/dev/null 2>&1 || return 0
  local profile local_file
  profile="$(apparmor_profile)"
  [ -n "$profile" ] || return 0
  local_file="$(apparmor_local_file "$profile")"
  if [ -f "$local_file" ]; then
    sed -i '/# BEGIN candelum/,/# END candelum/d' "$local_file"
    apparmor_parser -r "$profile" 2>/dev/null || true
  fi
}

start_mosquitto() {
  log "Starting Mosquitto"
  systemctl enable mosquitto >/dev/null 2>&1 || true
  if ! systemctl restart mosquitto; then
    dump_broker_logs
    die "Mosquitto failed to start (see the log lines above)"
  fi
  local i
  for i in $(seq 1 30); do
    if [ -n "$(ss -H -ltn 'sport = :8883')" ] && [ -n "$(ss -H -ltn 'sport = :1883')" ]; then
      return 0
    fi
    sleep 1
  done
  dump_broker_logs
  die "Mosquitto is not listening on ports 1883 and 8883"
}

setup_roles() {
  log "Creating roles and accounts"
  ADMIN_PASS="$ADMIN_PASS" MGR_PASS="$MGR_PASS" LEGACY_PASS="$LEGACY_PASS" \
    bash "$SRC/scripts/setup-dynsec.sh" || die "role setup failed (details above)"
}

install_manager() {
  log "Installing Candelum Manager"
  install -d -m 755 "$OPT_DIR"
  install -m 644 "$SRC/manager/manager.py" "$OPT_DIR/manager.py"
  install -m 644 "$SRC/manager/requirements.txt" "$OPT_DIR/requirements.txt"
  [ -x "$OPT_DIR/venv/bin/python" ] || python3 -m venv "$OPT_DIR/venv"
  "$OPT_DIR/venv/bin/pip" install --quiet -r "$OPT_DIR/requirements.txt"

  ( umask 077
    sed -e "s|@MANAGER_PASS@|$MGR_PASS|" "$SRC/templates/candelum-manager.env.tmpl" > "$ENV_FILE" )
  chmod 600 "$ENV_FILE"

  install -m 644 "$SRC/templates/candelum-manager.service" "$UNIT_FILE"
  install -m 755 "$SRC/templates/candelum-info" "$INFO_BIN"
  systemctl daemon-reload
  systemctl enable candelum-manager >/dev/null 2>&1
  systemctl restart candelum-manager
}

configure_firewall() {
  command -v ufw >/dev/null 2>&1 || return 0
  local status
  status="$(ufw status 2>/dev/null || true)"
  case "$status" in "Status: active"*) ;; *) return 0 ;; esac
  log "Opening ports in ufw"
  ufw allow 8883/tcp >/dev/null
  ufw allow 8443/tcp >/dev/null
  ufw allow 5353/udp >/dev/null
  [ "$SECURE_ONLY" -eq 1 ] || ufw allow 1883/tcp >/dev/null
}

verify() {
  log "Verifying the installation"
  systemctl is-active --quiet mosquitto || die "mosquitto is not running"
  systemctl is-active --quiet candelum-manager || die "candelum-manager is not running"
  local i ok=0
  for i in $(seq 1 20); do
    if curl -fsS --cacert "$TLS_DIR/ca.pem" https://localhost:8443/v1/info >/dev/null 2>&1; then
      ok=1
      break
    fi
    sleep 1
  done
  if [ "$ok" -ne 1 ]; then
    journalctl -u candelum-manager -n 30 --no-pager >&2 || true
    die "the hub API did not answer over HTTPS on port 8443"
  fi
  mosquitto_ctrl --cafile "$TLS_DIR/ca.pem" -h localhost -p 8883 -u admin -P "$ADMIN_PASS" \
    dynsec getClient manager >/dev/null 2>&1 \
    || die "TLS login to the broker on port 8883 failed"
}

summary() {
  local ip fp code="" i
  ip="$(hostname -I | awk '{print $1}')"
  fp="$(openssl x509 -in "$TLS_DIR/ca.pem" -noout -fingerprint -sha256 | cut -d= -f2)"
  for i in $(seq 1 10); do
    code="$(journalctl -u candelum-manager --no-pager -n 100 | grep 'PAIRING CODE' | tail -1 || true)"
    [ -n "$code" ] && break
    sleep 1
  done
  cat <<EOF

Candelum Hub $VERSION is ready.

  Hub address:     $ip
  CA fingerprint:  $fp
  Pairing code:    ${code:-not yet available, run: sudo candelum-info}

In the app: open the pairing screen, pick this hub, compare the fingerprint above with
the one shown by the app, then enter the pairing code. A new code is generated every
5 minutes; show the latest one with:  sudo candelum-info

Administrator and manager passwords are in $SECRETS_FILE (root only).
EOF
  [ "$SECURE_ONLY" -eq 1 ] && echo "Plain MQTT (1883) is limited to localhost, so lights without TLS cannot connect."
  [ "$SECURE_ONLY" -eq 0 ] && echo "Plain MQTT (1883) is open for lights until they support TLS."
  return 0
}

do_uninstall() {
  log "Removing Candelum Hub"
  systemctl disable --now candelum-manager 2>/dev/null || true
  rm -f "$UNIT_FILE" "$ENV_FILE" "$INFO_BIN" "$MOSQ_CONF"
  rm -rf "$OPT_DIR"
  remove_apparmor_rules
  systemctl daemon-reload
  systemctl restart mosquitto 2>/dev/null || true
  if [ "$PURGE" -eq 1 ]; then
    rm -rf "$CANDELUM_DIR" /var/lib/candelum-manager /var/lib/private/candelum-manager
    rm -f "$DYNSEC_FILE" "$SECRETS_FILE"
    log "All Candelum data was removed"
  else
    log "Accounts, certificates and credentials were kept (use --purge to remove them)"
  fi
  echo "Firewall rules (if any) were not changed."
}

main() {
  parse_args "$@"
  preflight
  if [ "$MODE" = uninstall ]; then
    do_uninstall
    return 0
  fi
  check_existing_mosquitto
  install_packages
  mkdir -p "$CANDELUM_DIR"
  printf 'version=%s\nstatus=in-progress\n' "$VERSION" > "$MARKER"
  load_or_create_secrets
  generate_certs
  render_mosquitto_conf
  configure_apparmor
  init_dynsec
  start_mosquitto
  setup_roles
  install_manager
  configure_firewall
  verify
  printf 'version=%s\nstatus=complete\n' "$VERSION" > "$MARKER"
  summary
}

main "$@"
