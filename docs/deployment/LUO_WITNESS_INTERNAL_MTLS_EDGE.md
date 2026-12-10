# Luo Witness Internal mTLS Edge Profile

This is a deployment reference for the internal snapshot-evidence route. It is
not an mTLS implementation inside the Rust service and does not make the route
safe to expose by itself. The deployment must satisfy every boundary below
before enabling `with_internal_authenticator(...)`.

## Required network boundary

- Run the public API with `serve(public_listener, state.clone())` and run
  internal evidence retrieval separately with
  `serve_internal(internal_listener, state)`.
- Bind the internal Axum listener only to loopback (for example,
  `127.0.0.1:8082`) or a private Unix socket. Bind the public API listener
  separately (for example, `127.0.0.1:8081`).
- Do not publish either Axum listener, container port, or service port directly.
- Expose the internal route only through a dedicated TLS listener with client
  certificate verification enabled. The public API must not proxy or register
  the internal path.
- Use a private CA dedicated to witness-to-witness workload identities.
- Map a validated certificate issuer and serial to a configured operator ID.
  Do not derive the operator ID from a request header, certificate common name,
  arbitrary subject text, or client-provided account ID.
- The application authenticator must authorize that mapped operator for the
  requested account using server-side policy. A valid certificate alone does
  not grant access to every account.
- The application must reject missing, empty, malformed, or unknown mapped
  identities. It must not fall back to bearer auth or an untrusted forwarded
  header for this route.

## Nginx reference configuration

Replace all example names, certificate paths, addresses, and serial values.
The issuer/serial pairs below are placeholders and must be provisioned from
your own private CA inventory. Keep this server separate from public API
virtual hosts.

```nginx
# Map the verified certificate issuer + serial to an operator identity.
# Unknown certificates map to an empty value and are rejected below.
map "$ssl_client_i_dn:$ssl_client_serial" $luo_verified_operator {
    default "";
    "CN=Luo Witness Issuing CA,O=Luo Creations:01A2B3C4D5" "witness/operator-a";
    "CN=Luo Witness Issuing CA,O=Luo Creations:01A2B3C4D6" "witness/operator-b";
}

server {
    listen 8443 ssl;
    server_name witness-internal.example.invalid;

    ssl_certificate     /etc/luo-witness/tls/server-chain.pem;
    ssl_certificate_key /etc/luo-witness/tls/server-key.pem;
    ssl_client_certificate /etc/luo-witness/tls/client-ca.pem;
    # Client-certificate revocation is not enabled by ssl_verify_client alone.
    # Provision and refresh this CRL from the private CA; do not use an empty
    # or stale CRL as evidence that revoked workload identities are acceptable.
    ssl_crl /etc/luo-witness/tls/client-ca.crl.pem;
    ssl_verify_client on;
    ssl_verify_depth 2;

    ssl_protocols TLSv1.3;
    ssl_session_tickets off;

    # Never make this a general reverse proxy.
    location = /internal/v1/snapshots/current {
        if ($luo_verified_operator = "") { return 403; }

        limit_except POST { deny all; }

        proxy_pass http://127.0.0.1:8082;
        proxy_http_version 1.1;

        # Overwrite, do not append, all identity-related metadata.
        # The backend must be unreachable except through this trusted proxy.
        proxy_set_header X-Luo-Verified-Operator $luo_verified_operator;
        proxy_set_header X-Forwarded-Client-Cert "";
        proxy_set_header X-Forwarded-For "";
        proxy_set_header Forwarded "";
        proxy_set_header Authorization "";
        proxy_set_header Host $host;

        proxy_connect_timeout 3s;
        proxy_send_timeout 10s;
        proxy_read_timeout 10s;
        client_max_body_size 256k;
        add_header Cache-Control "no-store" always;
    }

    location / {
        return 404;
    }
}
```

The Rust `InternalWitnessAuthenticator` adapter may consume
`X-Luo-Verified-Operator` only on the separate `serve_internal` listener
when all of these are enforced operationally: that internal backend binds to
loopback/private socket; the proxy is the only caller;
the proxy overwrites the header on every request; the TLS listener verifies
the client chain; and the operator mapping comes from the trusted CA
issuer/serial inventory. The adapter must still authorize the operator for
the account ID in the bounded request body. Never accept this header on a
publicly reachable listener.

For deployments that cannot prove these conditions, do not enable the
internal route. Prefer a direct TLS-terminating application transport with
peer-certificate access over an untrusted network hop.

## Certificate lifecycle

1. Issue one client certificate per independently administered witness
   operator identity. Do not share a certificate across operators or replicas
   that are intended to count as separate quorum members.
2. Record the issuing CA identity and certificate serial in the operator
   registry; pin the operator's public key separately in quorum configuration.
3. Rotate certificates by adding the new issuer/serial mapping, deploying the
   new certificate, verifying it, and then removing the old mapping.
4. Revoke compromised certificates at the private CA, publish an updated CRL,
   validate it, and remove the issuer/serial mapping. Run `nginx -t`, reload
   the proxy, and verify that the old certificate is rejected. Monitor CRL
   freshness and expiry; if the CRL cannot be refreshed, stop admitting
   internal requests rather than silently running indefinitely on stale
   revocation data.
5. Keep private keys in the operator's protected workload identity store; do
   not place them in source control, container images, or the application
   database.

## Mandatory deployment tests

- No client certificate: TLS handshake rejected.
- Certificate signed by an unknown CA: TLS handshake rejected.
- Expired certificate: handshake rejected by certificate validation.
- Revoked certificate: handshake rejected using the configured, current CRL;
  verify revocation after CRL refresh and proxy reload. A deployment that
  relies on OCSP instead must document and test its exact fail-closed behavior.
- Valid certificate with an unknown issuer/serial mapping: HTTP 403.
- Valid operator certificate without authorization for the requested account:
  HTTP 403 from the application authenticator.
- Client-supplied `X-Luo-Verified-Operator`, `X-Forwarded-Client-Cert`,
  `Forwarded`, and `X-Forwarded-For` values cannot override the proxy's
  verified identity.
- Direct access to the internal Axum listener from outside the host/container
  network: impossible.
- The public API listener does not register
  `/internal/v1/snapshots/current` (it returns 404), regardless of whether
  an internal authenticator is configured.
- The internal listener does not register public challenge or attestation
  endpoints (they return 404).
- GET, alternate paths, oversized bodies, and malformed JSON: rejected; every
  response includes `Cache-Control: no-store`.
- Certificate rotation accepts the new certificate and rejects the old one
  after the configured cutover.
- Multiple replicas presenting one operator identity never count as multiple
  independent quorum witnesses.

## Status

This file is an edge deployment profile, not proof that Luo has deployed
mTLS. The code now provides separate public and internal Axum routers and
listener helpers, but the host must actually bind them to distinct sockets and
enforce the private network boundary. The repository still needs a concrete
certificate-aware `InternalWitnessAuthenticator`, deployment automation,
certificate revocation handling, and executable end-to-end tests against the
actual chosen proxy or direct TLS transport. Keep the route disabled until
those items are complete.
