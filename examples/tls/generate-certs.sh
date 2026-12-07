#!/usr/bin/env bash
# Creates local-only certificates for the HTTPS demonstration with keytool (JDK):
#   out/ca.p12       local CA (trust store for the demo service)
#   out/server.p12   localhost server certificate signed by the CA (downstream service on 8443)
#   out/client.p12   client certificate signed by the CA (mutual TLS)
# Never use these anywhere else. out/ is git-ignored.
set -euo pipefail

cd "$(dirname "$0")"
OUT=out
PASS=local-only-password
VALIDITY=30
mkdir -p "$OUT"
rm -f "$OUT"/*

keytool -genkeypair -alias ca -keyalg EC -groupname secp256r1 -dname "CN=ReqHelme Demo CA" \
  -ext bc:c -validity "$VALIDITY" -keystore "$OUT/ca-key.p12" -storetype PKCS12 -storepass "$PASS"
keytool -exportcert -alias ca -keystore "$OUT/ca-key.p12" -storepass "$PASS" -rfc -file "$OUT/ca.pem"
keytool -importcert -noprompt -alias ca -file "$OUT/ca.pem" -keystore "$OUT/ca.p12" -storetype PKCS12 \
  -storepass "$PASS"

for name in server client; do
  if [ "$name" = server ]; then ext="-ext san=dns:localhost,ip:127.0.0.1 -ext eku=serverAuth"; else ext="-ext eku=clientAuth"; fi
  keytool -genkeypair -alias "$name" -keyalg EC -groupname secp256r1 -dname "CN=$name.localhost" \
    -validity "$VALIDITY" -keystore "$OUT/$name.p12" -storetype PKCS12 -storepass "$PASS"
  keytool -certreq -alias "$name" -keystore "$OUT/$name.p12" -storepass "$PASS" -file "$OUT/$name.csr"
  # shellcheck disable=SC2086
  keytool -gencert -alias ca -keystore "$OUT/ca-key.p12" -storepass "$PASS" -infile "$OUT/$name.csr" \
    -outfile "$OUT/$name.pem" -rfc -validity "$VALIDITY" $ext
  keytool -importcert -noprompt -alias ca -file "$OUT/ca.pem" -keystore "$OUT/$name.p12" -storepass "$PASS"
  keytool -importcert -alias "$name" -file "$OUT/$name.pem" -keystore "$OUT/$name.p12" -storepass "$PASS"
done

cat <<EOF
Certificates written to tls/out (password: $PASS).

Downstream service on HTTPS (8443), requiring client certificates:
  --server.port=8443 --server.ssl.bundle=demo --server.ssl.client-auth=need
  --spring.ssl.bundle.jks.demo.keystore.location=file:examples/tls/out/server.p12
  --spring.ssl.bundle.jks.demo.keystore.password=$PASS
  --spring.ssl.bundle.jks.demo.truststore.location=file:examples/tls/out/ca.p12
  --spring.ssl.bundle.jks.demo.truststore.password=$PASS

Demo service: a client using the same kind of Spring SSL bundle, e.g.
  spring.ssl.bundle.jks.mtls.keystore.location=file:examples/tls/out/client.p12
  spring.ssl.bundle.jks.mtls.truststore.location=file:examples/tls/out/ca.p12
  reqhelme.clients.secure.base-url=https://localhost:8443
  reqhelme.clients.secure.ssl.bundle=mtls
EOF
