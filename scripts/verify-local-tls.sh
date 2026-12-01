#!/bin/sh
set -eu

env_file="${1:-.env}"
tls_host=$(awk -F= '$1 == "TLS_HOST" { print $2; exit }' "$env_file")
# Wie compose.yaml, wenn TLS_HOST in der .env fehlt
tls_host="${tls_host:-127.0.0.1}"
ca_file=.local/tls/ca.crt
server_certificate=.local/tls/server.crt
client_ca_file=.local/tls/terminal-client-ca.crt
client_certificate=.local/tls/terminal-23102003-client.crt
client_key=.local/tls/terminal-23102003-client.key

openssl verify -CAfile "$ca_file" "$server_certificate"
if printf '%s' "$tls_host" | grep -Eq '^[0-9]{1,3}(\.[0-9]{1,3}){3}$'; then
  openssl verify -verify_ip "$tls_host" -CAfile "$ca_file" "$server_certificate"
else
  openssl verify -verify_hostname "$tls_host" -CAfile "$ca_file" "$server_certificate"
fi
openssl verify -CAfile "$client_ca_file" "$client_certificate"
curl --fail --silent --show-error --cacert "$ca_file" "https://$tls_host:5173/" \
  | grep -Fq 'id="app"'

scan_url="https://$tls_host:8444/api/scans"
without_certificate=$(curl --silent --show-error --cacert "$ca_file" \
  --header 'Content-Type: application/json' --data '{' "$scan_url")
if ! printf '%s' "$without_certificate" | grep -Fq 'No required SSL certificate was sent'; then
  echo 'nginx hat die Anfrage ohne Clientzertifikat nicht abgelehnt.' >&2
  exit 1
fi

with_certificate=$(curl --silent --show-error --cacert "$ca_file" \
  --cert "$client_certificate" --key "$client_key" \
  --header 'Content-Type: application/json' --data '{' --write-out '\n%{http_code}' "$scan_url")
if [ "$with_certificate" != '{"code":"SCAN_REJECTED"}
400' ]; then
  echo 'Das Backend hat ungültiges JSON nach der mTLS-Prüfung nicht mit SCAN_REJECTED abgelehnt.' >&2
  exit 1
fi

if curl --connect-timeout 2 --fail --silent "http://$tls_host:5173/" >/dev/null; then
  echo 'Die Weboberfläche ist unerwartet ohne HTTPS erreichbar.' >&2
  exit 1
fi

mysql_port=$(docker compose --env-file "$env_file" port mysql 3306)
if [ "$mysql_port" != "127.0.0.1:3306" ]; then
  echo 'MySQL darf nur auf 127.0.0.1:3306 erreichbar sein.' >&2
  exit 1
fi
