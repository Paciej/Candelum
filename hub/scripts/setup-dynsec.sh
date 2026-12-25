#!/usr/bin/env bash
# Creates Dynamic Security roles and accounts. Safe to run repeatedly:
# "already exists" errors are ignored, anything else is reported.
# Environment: ADMIN_PASS, MGR_PASS (required), LEGACY_PASS (optional shared lamp account).
set -u

: "${ADMIN_PASS:?ADMIN_PASS is required}"
: "${MGR_PASS:?MGR_PASS is required}"
LEGACY_PASS="${LEGACY_PASS:-}"
HOST=127.0.0.1
PORT=1883
FAIL=0

ctrl() { mosquitto_ctrl -h "$HOST" -p "$PORT" -u admin -P "$ADMIN_PASS" dynsec "$@"; }

run() {
  local out
  if ! out=$(ctrl "$@" 2>&1); then
    case "$out" in
      *"already exists"*) ;;
      *) echo "dynsec $1 $2: $out" >&2; FAIL=1 ;;
    esac
  fi
}
acl() { run addRoleACL "$1" "$2" "$3" allow 0; }

# Deny everything unless a role allows it.
for t in publishClientSend publishClientReceive subscribe unsubscribe; do
  run setDefaultACLAccess "$t" deny
done

# --- role: app (a phone) ---
run createRole app
acl app subscribePattern   'candelum/#'
acl app unsubscribePattern 'candelum/#'
acl app publishClientReceive 'candelum/+/status/#'
acl app publishClientReceive 'candelum/+/info'
acl app publishClientReceive 'candelum/home/layout'
acl app publishClientSend 'candelum/+/cmd/#'
acl app publishClientSend 'candelum/group/+/cmd/#'
acl app publishClientSend 'candelum/+/config/#'
acl app publishClientSend 'candelum/home/layout'

# --- role: hub-cleaner (lets the manager clear retained topics of removed lights) ---
run createRole hub-cleaner
acl hub-cleaner publishClientSend 'candelum/+/status/#'
acl hub-cleaner publishClientSend 'candelum/+/info'
acl hub-cleaner publishClientSend 'candelum/+/config/#'

# --- account: manager service ---
run createClient manager -p "$MGR_PASS"
run addClientRole manager admin 1
run addClientRole manager hub-cleaner 1

# --- optional shared account for lights provisioned before per-device accounts existed ---
if [ -n "$LEGACY_PASS" ]; then
  run createRole light-legacy
  acl light-legacy subscribePattern   'candelum/#'
  acl light-legacy unsubscribePattern 'candelum/#'
  acl light-legacy publishClientReceive 'candelum/+/cmd/#'
  acl light-legacy publishClientReceive 'candelum/+/config/#'
  acl light-legacy publishClientReceive 'candelum/group/#'
  acl light-legacy publishClientSend 'candelum/+/status/#'
  acl light-legacy publishClientSend 'candelum/+/info'
  run createClient esp32mqtt -p "$LEGACY_PASS"
  run addClientRole esp32mqtt light-legacy 1
fi

# --- verification ---
ctrl getRole app >/dev/null 2>&1 || { echo "role 'app' is missing" >&2; FAIL=1; }
ctrl getClient manager >/dev/null 2>&1 || { echo "account 'manager' is missing" >&2; FAIL=1; }
exit "$FAIL"
