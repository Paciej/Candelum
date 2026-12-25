#!/usr/bin/env bash
# Creates the hub CA (once) and a server certificate signed by it.
# Environment: TLS_DIR (default /etc/candelum/tls), RENEW=1 forces a new server certificate.
set -euo pipefail

DIR="${TLS_DIR:-/etc/candelum/tls}"
RENEW="${RENEW:-0}"
mkdir -p "$DIR"
cd "$DIR"

if [ ! -f ca.key ] || [ ! -f ca.pem ]; then
  openssl ecparam -name prime256v1 -genkey -noout -out ca.key
  openssl req -x509 -new -key ca.key -sha256 -days 3650 \
    -subj "/CN=Candelum Hub CA" \
    -addext "basicConstraints=critical,CA:TRUE" \
    -addext "keyUsage=critical,keyCertSign,cRLSign" \
    -out ca.pem
  RENEW=1
fi

if [ "$RENEW" = "1" ] || [ ! -f server.pem ] || [ ! -f server.key ]; then
  san="DNS:localhost,DNS:candelum.local,DNS:$(hostname),IP:127.0.0.1"
  for ip in $(hostname -I 2>/dev/null || true); do
    san="$san,IP:$ip"
  done
  openssl ecparam -name prime256v1 -genkey -noout -out server.key
  openssl req -new -key server.key -subj "/CN=candelum-hub" -out server.csr
  printf '%s\n' "subjectAltName=$san" "basicConstraints=CA:FALSE" \
    "keyUsage=digitalSignature" "extendedKeyUsage=serverAuth" > server.ext
  openssl x509 -req -in server.csr -CA ca.pem -CAkey ca.key -CAcreateserial \
    -out server.pem -days 825 -sha256 -extfile server.ext
  rm -f server.csr server.ext
fi

chmod 755 "$DIR"
chmod 600 ca.key
chmod 644 ca.pem server.pem
if getent group mosquitto >/dev/null 2>&1; then
  chown root:mosquitto server.key
  chmod 640 server.key
else
  chmod 600 server.key
fi
