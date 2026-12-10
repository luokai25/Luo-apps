//! HTTP boundary for one independently operated Luo Mail witness.
//!
//! Authentication and account/device trust data are deliberately injected as
//! server-side providers. This crate does not accept client-selected account
//! IDs, device keys, root keys, or generation floors as authoritative.

use axum::{
    extract::{DefaultBodyLimit, State},
    http::{header::AUTHORIZATION, HeaderMap, StatusCode},
    response::{IntoResponse, Response},
    routing::{get, post},
    Json, Router,
};
use base64::{engine::general_purpose::STANDARD as BASE64, Engine as _};
use luo_mail_account_trust::{
    verify_root_authorized_trust_snapshot, AccountTrustSnapshot,
    RootAuthorizedTrustSnapshotVerificationContext, WitnessHeadStore, WitnessQuorumFreshnessAnchor,
    WitnessReceiptSigner,
};
use luo_mail_witness_postgres::{PostgresWitnessHeadStore, WitnessReceiptAdvance};
use serde::{Deserialize, Serialize};
use std::{
    collections::{BTreeSet, HashMap, VecDeque},
    sync::{Arc, Mutex},
    time::{Duration, Instant, SystemTime, UNIX_EPOCH},
};
use tokio::task;

const MAX_REQUEST_BYTES: usize = 256 * 1024;
const CHALLENGE_LIFETIME_SECONDS: u64 = 600;
const MAX_CLOCK_FUTURE_SKEW_SECONDS: u64 = 300;
const RATE_LIMIT_WINDOW: Duration = Duration::from_secs(60);
const RATE_LIMIT_REQUESTS: usize = 12;

#[derive(Clone, Debug)]
pub struct AuthenticatedPrincipal {
    /// Opaque stable server-side principal identifier; never a bearer token.
    pub id: String,
}

/// Implement with the production identity/session system.
pub trait PrincipalAuthenticator: Send + Sync + 'static {
    fn authenticate_bearer(&self, token: &str) -> Result<AuthenticatedPrincipal, String>;
}

/// All fields must come from authenticated server-side account/device state.
#[derive(Clone, Debug)]
pub struct AuthenticatedTrustContext {
    pub account_id: [u8; 32],
    pub device_signer_spki_der: Vec<u8>,
    pub active_root_spki_der: Vec<u8>,
    pub expected_device_fingerprint: [u8; 32],
    pub minimum_generation: u64,
}

/// Implement using the account registry, not request-body fields.
pub trait TrustContextProvider: Send + Sync + 'static {
    fn load_for_principal(
        &self,
        principal: &AuthenticatedPrincipal,
    ) -> Result<AuthenticatedTrustContext, String>;
}

/// Production deployments should inject a shared limiter (for example Redis or
/// an API-gateway-backed implementation) so multiple service instances enforce
/// one principal/IP budget. Errors must fail closed.
pub trait PrincipalRateLimit: Send + Sync + 'static {
    fn check(&self, principal: &str) -> Result<(), PrincipalRateLimitError>;
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum PrincipalRateLimitError {
    Limited,
    Unavailable,
}

/// Authenticates an internal witness operator and authorizes access to one
/// account. Production implementations MUST derive identity from a validated
/// mTLS client certificate or equivalent workload identity; never trust a
/// caller-supplied identity header unless the trusted edge strips and replaces it.
pub trait InternalWitnessAuthenticator: Send + Sync + 'static {
    fn authenticate_and_authorize(
        &self,
        headers: &HeaderMap,
        account_id: &[u8; 32],
    ) -> Result<String, String>;
}

/// Account-scoped adapter for a trusted local TLS-terminating proxy.
///
/// SECURITY: this adapter trusts `X-Luo-Verified-Operator` only when the
/// application listener is reachable exclusively through a proxy that
/// validates client certificates, overwrites this header on every request,
/// and is the only process able to reach the loopback/private upstream.
/// Never use this adapter on a public or otherwise directly reachable listener.
pub struct TrustedProxyInternalWitnessAuthenticator {
    operator_accounts: HashMap<String, BTreeSet<[u8; 32]>>,
}

impl TrustedProxyInternalWitnessAuthenticator {
    /// Build an explicit operator-to-account allowlist. Empty identities,
    /// zero account IDs, and operators without any account grants are rejected.
    pub fn new(operator_accounts: HashMap<String, BTreeSet<[u8; 32]>>) -> Result<Self, String> {
        if operator_accounts.is_empty() {
            return Err("internal operator allowlist must not be empty".into());
        }
        for (operator, accounts) in &operator_accounts {
            if validate_internal_operator_id(operator).is_err() {
                return Err("internal operator allowlist contains an invalid identity".into());
            }
            if accounts.is_empty() || accounts.iter().any(|id| id.iter().all(|byte| *byte == 0)) {
                return Err("internal operator grants must contain nonzero account IDs".into());
            }
        }
        Ok(Self { operator_accounts })
    }
}

impl InternalWitnessAuthenticator for TrustedProxyInternalWitnessAuthenticator {
    fn authenticate_and_authorize(
        &self,
        headers: &HeaderMap,
        account_id: &[u8; 32],
    ) -> Result<String, String> {
        let mut identity_values = headers.get_all("x-luo-verified-operator").iter();
        let identity_value = identity_values
            .next()
            .ok_or_else(|| "trusted proxy operator identity is missing or invalid".to_string())?;
        if identity_values.next().is_some() {
            return Err("trusted proxy operator identity must appear exactly once".into());
        }
        let operator = identity_value
            .to_str()
            .map_err(|_| "trusted proxy operator identity is missing or invalid".to_string())?;
        validate_internal_operator_id(operator)
            .map_err(|_| "trusted proxy operator identity is malformed".to_string())?;
        let accounts = self
            .operator_accounts
            .get(operator)
            .ok_or_else(|| "trusted proxy operator is not registered".to_string())?;
        if !accounts.contains(account_id) {
            return Err("trusted proxy operator is not authorized for this account".into());
        }
        Ok(operator.to_owned())
    }
}

/// Supplies a freshly verified quorum anchor from independently operated
/// witnesses. Implementations must fetch/verify pinned receipts and must not
/// return a cached or client-selected baseline.
pub trait WitnessFreshnessAnchorProvider: Send + Sync + 'static {
    fn load_freshness_anchor(
        &self,
        account_id: &[u8; 32],
        request_challenge: [u8; 32],
        trusted_now_unix_seconds: u64,
    ) -> Result<WitnessQuorumFreshnessAnchor, String>;
}

/// Enforces this operator's locally pinned/authorized witness-policy state.
///
/// A root-authorized snapshot authenticates what the account root asserted;
/// it does not automatically authorize that policy for this witness operator.
/// Production implementations must validate policy authorization against
/// operator-controlled trust anchors and reject unknown or revoked policy epochs.
pub trait WitnessPolicyAuthorizer: Send + Sync + 'static {
    fn authorize_snapshot_policy(&self, snapshot: &AccountTrustSnapshot) -> Result<(), String>;
}

#[derive(Clone)]
pub struct WitnessServiceState {
    pub store: Arc<PostgresWitnessHeadStore>,
    pub authenticator: Arc<dyn PrincipalAuthenticator>,
    pub trust_context: Arc<dyn TrustContextProvider>,
    pub policy_authorizer: Arc<dyn WitnessPolicyAuthorizer>,
    pub signer: Arc<dyn WitnessReceiptSigner>,
    freshness_anchor_provider: Option<Arc<dyn WitnessFreshnessAnchorProvider>>,
    rate_limiter: Arc<dyn PrincipalRateLimit>,
    internal_authenticator: Option<Arc<dyn InternalWitnessAuthenticator>>,
}

impl WitnessServiceState {
    /// Development/test constructor with a process-local rate limiter.
    ///
    /// Do not use this constructor as the sole rate-limit control in a
    /// multi-instance or production deployment. Production hosts must use
    /// `new_with_rate_limiter_and_freshness_provider(...)` with a shared,
    /// fail-closed limiter backend.
    pub fn new(
        store: Arc<PostgresWitnessHeadStore>,
        authenticator: Arc<dyn PrincipalAuthenticator>,
        trust_context: Arc<dyn TrustContextProvider>,
        policy_authorizer: Arc<dyn WitnessPolicyAuthorizer>,
        signer: Arc<dyn WitnessReceiptSigner>,
    ) -> Self {
        Self::new_with_providers(
            store,
            authenticator,
            trust_context,
            policy_authorizer,
            signer,
            None,
            Arc::new(PrincipalRateLimiter::default()),
        )
    }

    /// Construct the service with a shared production rate-limit backend.
    pub fn new_with_rate_limiter(
        store: Arc<PostgresWitnessHeadStore>,
        authenticator: Arc<dyn PrincipalAuthenticator>,
        trust_context: Arc<dyn TrustContextProvider>,
        policy_authorizer: Arc<dyn WitnessPolicyAuthorizer>,
        signer: Arc<dyn WitnessReceiptSigner>,
        rate_limiter: Arc<dyn PrincipalRateLimit>,
    ) -> Self {
        Self::new_with_providers(
            store,
            authenticator,
            trust_context,
            policy_authorizer,
            signer,
            None,
            rate_limiter,
        )
    }

    /// Development/test constructor with a fresh quorum provider and a
    /// process-local rate limiter.
    ///
    /// The provider must be backed by independently pinned operators. This
    /// constructor is not sufficient for production or multi-instance use:
    /// use `new_with_rate_limiter_and_freshness_provider(...)` with a shared,
    /// fail-closed limiter backend.
    pub fn new_with_freshness_provider(
        store: Arc<PostgresWitnessHeadStore>,
        authenticator: Arc<dyn PrincipalAuthenticator>,
        trust_context: Arc<dyn TrustContextProvider>,
        policy_authorizer: Arc<dyn WitnessPolicyAuthorizer>,
        signer: Arc<dyn WitnessReceiptSigner>,
        freshness_anchor_provider: Arc<dyn WitnessFreshnessAnchorProvider>,
    ) -> Self {
        Self::new_with_providers(
            store,
            authenticator,
            trust_context,
            policy_authorizer,
            signer,
            Some(freshness_anchor_provider),
            Arc::new(PrincipalRateLimiter::default()),
        )
    }

    /// Production-oriented constructor with both a quorum-freshness provider
    /// and a shared rate-limit backend.
    ///
    /// The supplied limiter must be shared across every replica serving the
    /// same principal/account budget and must fail closed when unavailable.
    /// The freshness provider must verify challenge-bound receipts from
    /// independently pinned and independently administered witnesses.
    /// Authentication, trust-context, policy authorization, signer, database
    /// roles, and the private internal-listener boundary must also be supplied
    /// and operated securely by the deployment host.
    pub fn new_with_rate_limiter_and_freshness_provider(
        store: Arc<PostgresWitnessHeadStore>,
        authenticator: Arc<dyn PrincipalAuthenticator>,
        trust_context: Arc<dyn TrustContextProvider>,
        policy_authorizer: Arc<dyn WitnessPolicyAuthorizer>,
        signer: Arc<dyn WitnessReceiptSigner>,
        freshness_anchor_provider: Arc<dyn WitnessFreshnessAnchorProvider>,
        rate_limiter: Arc<dyn PrincipalRateLimit>,
    ) -> Self {
        Self::new_with_providers(
            store,
            authenticator,
            trust_context,
            policy_authorizer,
            signer,
            Some(freshness_anchor_provider),
            rate_limiter,
        )
    }

    fn new_with_providers(
        store: Arc<PostgresWitnessHeadStore>,
        authenticator: Arc<dyn PrincipalAuthenticator>,
        trust_context: Arc<dyn TrustContextProvider>,
        policy_authorizer: Arc<dyn WitnessPolicyAuthorizer>,
        signer: Arc<dyn WitnessReceiptSigner>,
        freshness_anchor_provider: Option<Arc<dyn WitnessFreshnessAnchorProvider>>,
        rate_limiter: Arc<dyn PrincipalRateLimit>,
    ) -> Self {
        Self {
            store,
            authenticator,
            trust_context,
            policy_authorizer,
            signer,
            freshness_anchor_provider,
            rate_limiter,
            internal_authenticator: None,
        }
    }

    /// Enable the internal evidence retrieval route. The supplied authenticator
    /// must validate workload identity and account authorization.
    pub fn with_internal_authenticator(
        mut self,
        authenticator: Arc<dyn InternalWitnessAuthenticator>,
    ) -> Self {
        self.internal_authenticator = Some(authenticator);
        self
    }
}

/// PostgreSQL-backed limiter shared by every replica using the same witness DB.
///
/// This is the production adapter for the shared rate-limit trait. The database
/// role needs SELECT, INSERT, UPDATE, and DELETE on the rate-limit table.
pub struct PostgresPrincipalRateLimiter {
    store: Arc<PostgresWitnessHeadStore>,
}

impl PostgresPrincipalRateLimiter {
    pub fn new(store: Arc<PostgresWitnessHeadStore>) -> Self {
        Self { store }
    }
}

impl PrincipalRateLimit for PostgresPrincipalRateLimiter {
    fn check(&self, principal: &str) -> Result<(), PrincipalRateLimitError> {
        match self.store.check_principal_rate_limit(
            principal,
            RATE_LIMIT_REQUESTS as i64,
            RATE_LIMIT_WINDOW.as_secs() as i64,
        ) {
            Ok(true) => Ok(()),
            Ok(false) => Err(PrincipalRateLimitError::Limited),
            Err(_) => Err(PrincipalRateLimitError::Unavailable),
        }
    }
}

#[derive(Default)]
struct PrincipalRateLimiter {
    requests: Mutex<HashMap<String, VecDeque<Instant>>>,
}

impl PrincipalRateLimit for PrincipalRateLimiter {
    fn check(&self, principal: &str) -> Result<(), PrincipalRateLimitError> {
        let now = Instant::now();
        let mut map = self
            .requests
            .lock()
            .map_err(|_| PrincipalRateLimitError::Unavailable)?;

        if let Some(queue) = map.get_mut(principal) {
            while queue
                .front()
                .is_some_and(|at| now.duration_since(*at) >= RATE_LIMIT_WINDOW)
            {
                queue.pop_front();
            }
            if queue.len() >= RATE_LIMIT_REQUESTS {
                return Err(PrincipalRateLimitError::Limited);
            }
            queue.push_back(now);
            return Ok(());
        }

        // Bound memory under a flood of distinct authenticated principals.
        // Expired identities are evicted before rejecting a new identity.
        if map.len() >= 10_000 {
            map.retain(|_, entries| {
                while entries
                    .front()
                    .is_some_and(|at| now.duration_since(*at) >= RATE_LIMIT_WINDOW)
                {
                    entries.pop_front();
                }
                !entries.is_empty()
            });
        }
        if map.len() >= 10_000 {
            return Err(PrincipalRateLimitError::Limited);
        }

        map.insert(principal.to_owned(), VecDeque::from([now]));
        Ok(())
    }
}

#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
struct InternalSnapshotRequest {
    account_id_base64: String,
    expected_snapshot_sha256_base64: String,
}

#[derive(Debug, Serialize)]
struct InternalSnapshotEvidenceResponse {
    account_id_base64: String,
    snapshot_sha256_base64: String,
    exact_snapshot_cbor_base64: String,
    device_signature_der_base64: String,
    account_root_signature_der_base64: String,
    device_signer_spki_der_base64: String,
    active_root_spki_der_base64: String,
}

#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct AttestationRequest {
    /// Base64-encoded exact deterministic-CBOR snapshot bytes.
    pub snapshot_cbor_base64: String,
    pub device_signature_der_base64: String,
    pub account_root_signature_der_base64: String,
    pub challenge_base64: String,
    pub challenge_issued_at_unix_seconds: u64,
    pub challenge_expires_at_unix_seconds: u64,
}

#[derive(Debug, Serialize)]
pub struct ChallengeResponse {
    pub challenge_base64: String,
    pub issued_at_unix_seconds: u64,
    pub expires_at_unix_seconds: u64,
}

#[derive(Debug, Serialize)]
pub struct AttestationResponse {
    pub status: &'static str,
    pub receipt_payload_base64: String,
    pub receipt_signature_der_base64: String,
}

#[derive(Debug, Serialize)]
struct ErrorBody {
    code: &'static str,
    message: &'static str,
}

#[derive(Debug)]
struct ApiError {
    status: StatusCode,
    code: &'static str,
    message: &'static str,
}

impl ApiError {
    fn new(status: StatusCode, code: &'static str, message: &'static str) -> Self {
        Self {
            status,
            code,
            message,
        }
    }

    fn internal(message: &'static str) -> Self {
        Self::new(StatusCode::INTERNAL_SERVER_ERROR, "internal_error", message)
    }
}

impl IntoResponse for ApiError {
    fn into_response(self) -> Response {
        no_store(
            (
                self.status,
                Json(ErrorBody {
                    code: self.code,
                    message: self.message,
                }),
            )
                .into_response(),
        )
    }
}

/// Prevent shared proxies and clients from caching challenge or receipt data.
fn no_store(mut response: Response) -> Response {
    response.headers_mut().insert(
        axum::http::header::CACHE_CONTROL,
        axum::http::HeaderValue::from_static("no-store"),
    );
    response
}

/// Apply cache protection after every route and extractor, including Axum's
/// own malformed-JSON and body-limit rejection responses.
async fn no_store_response(response: Response) -> Response {
    no_store(response)
}

/// Build the public API router. Internal evidence retrieval is deliberately
/// not registered here, even when the state has an internal authenticator.
pub fn router(state: WitnessServiceState) -> Router {
    Router::new()
        .route("/health/live", get(liveness))
        .route("/v1/challenges", post(issue_challenge))
        .route("/v1/attestations", post(submit_attestation))
        .layer(DefaultBodyLimit::max(MAX_REQUEST_BYTES))
        .layer(axum::middleware::map_response(no_store_response))
        .with_state(state)
}

/// Build a separate router containing only the internal evidence endpoint.
///
/// The host MUST bind this router to a private listener reachable only through
/// the configured mTLS edge. Keeping it on a separate listener is a deployment
/// responsibility; do not merge this router into the public API router.
pub fn internal_router(state: WitnessServiceState) -> Router {
    Router::new()
        .route(
            "/internal/v1/snapshots/current",
            post(load_current_snapshot_evidence),
        )
        .layer(DefaultBodyLimit::max(MAX_REQUEST_BYTES))
        .layer(axum::middleware::map_response(no_store_response))
        .with_state(state)
}

/// Serve the public API on a listener supplied by the deployment host.
///
/// This function does not configure TLS. Place the listener behind the
/// public API's authenticated TLS edge.
pub async fn serve(
    listener: tokio::net::TcpListener,
    state: WitnessServiceState,
) -> Result<(), std::io::Error> {
    axum::serve(listener, router(state)).await
}

/// Serve internal evidence retrieval on its own private listener.
///
/// The caller must enforce network isolation and mTLS before enabling the
/// internal authenticator. This function does not configure TLS itself.
pub async fn serve_internal(
    listener: tokio::net::TcpListener,
    state: WitnessServiceState,
) -> Result<(), std::io::Error> {
    axum::serve(listener, internal_router(state)).await
}

async fn liveness() -> impl IntoResponse {
    (StatusCode::OK, "ok")
}

async fn load_current_snapshot_evidence(
    State(state): State<WitnessServiceState>,
    headers: HeaderMap,
    Json(request): Json<InternalSnapshotRequest>,
) -> Result<Response, ApiError> {
    let authenticator = state.internal_authenticator.as_ref().ok_or_else(|| {
        ApiError::new(
            StatusCode::SERVICE_UNAVAILABLE,
            "internal_authentication_unavailable",
            "internal evidence retrieval is not enabled",
        )
    })?;
    let account_bytes = decode_bounded(&request.account_id_base64, 32)?;
    let account_id: [u8; 32] = account_bytes.try_into().map_err(|_| {
        ApiError::new(
            StatusCode::BAD_REQUEST,
            "invalid_account_id",
            "account ID must be 32 bytes",
        )
    })?;
    let expected_digest_bytes = decode_bounded(&request.expected_snapshot_sha256_base64, 32)?;
    let expected_digest: [u8; 32] = expected_digest_bytes.try_into().map_err(|_| {
        ApiError::new(
            StatusCode::BAD_REQUEST,
            "invalid_snapshot_digest",
            "snapshot digest must be 32 bytes",
        )
    })?;
    let operator_id = authenticator
        .authenticate_and_authorize(&headers, &account_id)
        .map_err(|_| {
            ApiError::new(
                StatusCode::FORBIDDEN,
                "internal_access_denied",
                "internal operator is not authorized for this account",
            )
        })?;
    validate_internal_operator_id(&operator_id)?;

    let store = Arc::clone(&state.store);
    let evidence = task::spawn_blocking(move || {
        let head = store
            .load_head(&account_id)?
            .ok_or_else(|| "witness head not found".to_string())?;
        if head.snapshot_sha256 != expected_digest {
            return Err("requested digest is not the current witness head".to_string());
        }
        let evidence = store
            .load_archived_snapshot_evidence(&account_id, &expected_digest)?
            .ok_or_else(|| "current witness head has no archived evidence".to_string())?;
        Ok::<_, String>(evidence)
    })
    .await
    .map_err(|_| ApiError::internal("archive retrieval task failed"))?
    .map_err(|_| {
        ApiError::new(
            StatusCode::CONFLICT,
            "current_evidence_unavailable",
            "current head and archived evidence could not be matched",
        )
    })?;

    Ok(no_store(
        Json(InternalSnapshotEvidenceResponse {
            account_id_base64: BASE64.encode(account_id),
            snapshot_sha256_base64: BASE64.encode(expected_digest),
            exact_snapshot_cbor_base64: BASE64.encode(evidence.exact_snapshot_cbor),
            device_signature_der_base64: BASE64.encode(evidence.device_signature_der),
            account_root_signature_der_base64: BASE64.encode(evidence.account_root_signature_der),
            device_signer_spki_der_base64: BASE64.encode(evidence.device_signer_spki_der),
            active_root_spki_der_base64: BASE64.encode(evidence.active_root_spki_der),
        })
        .into_response(),
    ))
}

fn validate_internal_operator_id(operator_id: &str) -> Result<(), ApiError> {
    // Restrict identifiers to a stable ASCII alphabet. Unicode lookalikes,
    // invisible formatting characters, whitespace and control bytes can make
    // operator audit records ambiguous across registries and log pipelines.
    let valid = !operator_id.is_empty()
        && operator_id.len() <= 256
        && operator_id.bytes().all(|byte| {
            byte.is_ascii_alphanumeric() || matches!(byte, b':' | b'/' | b'.' | b'_' | b'-')
        });
    if valid {
        Ok(())
    } else {
        Err(ApiError::new(
            StatusCode::FORBIDDEN,
            "internal_access_denied",
            "invalid internal operator identity",
        ))
    }
}

fn bearer_token(headers: &HeaderMap) -> Result<&str, ApiError> {
    // Reject duplicate Authorization fields rather than relying on
    // HeaderMap::get()'s first-value behavior. Proxies and HTTP stacks can
    // disagree on how repeated credentials are combined.
    let mut authorization_values = headers.get_all(AUTHORIZATION).iter();
    let value = authorization_values.next().ok_or_else(|| {
        ApiError::new(
            StatusCode::UNAUTHORIZED,
            "unauthorized",
            "bearer token required",
        )
    })?;
    if authorization_values.next().is_some() {
        return Err(ApiError::new(
            StatusCode::UNAUTHORIZED,
            "unauthorized",
            "ambiguous authorization header",
        ));
    }
    let value = value.to_str().map_err(|_| {
        ApiError::new(
            StatusCode::UNAUTHORIZED,
            "unauthorized",
            "invalid authorization header",
        )
    })?;
    let token = value
        .strip_prefix("Bearer ")
        .filter(|token| is_valid_bearer_token(token))
        .ok_or_else(|| {
            ApiError::new(
                StatusCode::UNAUTHORIZED,
                "unauthorized",
                "invalid authorization header",
            )
        })?;
    Ok(token)
}

/// Validate the RFC 6750 b64token grammar before passing credentials to an
/// injected authenticator. Padding is optional and may appear only at the end.
fn is_valid_bearer_token(token: &str) -> bool {
    if token.is_empty() || token.len() > 4096 || !token.is_ascii() {
        return false;
    }

    let bytes = token.as_bytes();
    let padding_start = bytes
        .iter()
        .position(|byte| *byte == b'=')
        .unwrap_or(bytes.len());
    let token_part = &bytes[..padding_start];
    let padding = &bytes[padding_start..];

    !token_part.is_empty()
        && token_part.iter().all(|byte| {
            byte.is_ascii_alphanumeric() || matches!(*byte, b'-' | b'.' | b'_' | b'~' | b'+' | b'/')
        })
        && padding.iter().all(|byte| *byte == b'=')
}

#[cfg(test)]
mod bearer_header_tests {
    use super::*;

    use std::io::{Read, Write};
    use std::net::TcpStream;

    struct TestPrincipalAuthenticator;
    impl PrincipalAuthenticator for TestPrincipalAuthenticator {
        fn authenticate_bearer(&self, _token: &str) -> Result<AuthenticatedPrincipal, String> {
            Err("not used by route-isolation test".into())
        }
    }

    struct TestTrustContextProvider;
    impl TrustContextProvider for TestTrustContextProvider {
        fn load_for_principal(
            &self,
            _principal: &AuthenticatedPrincipal,
        ) -> Result<AuthenticatedTrustContext, String> {
            Err("not used by route-isolation test".into())
        }
    }

    struct TestPolicyAuthorizer;
    impl WitnessPolicyAuthorizer for TestPolicyAuthorizer {
        fn authorize_snapshot_policy(
            &self,
            _snapshot: &AccountTrustSnapshot,
        ) -> Result<(), String> {
            Err("not used by route-isolation test".into())
        }
    }

    struct TestReceiptSigner;
    impl WitnessReceiptSigner for TestReceiptSigner {
        fn public_key_spki_der(&self) -> Result<Vec<u8>, String> {
            Err("not used by route-isolation test".into())
        }

        fn sign_message_sha256_ecdsa(&self, _message: &[u8]) -> Result<Vec<u8>, String> {
            Err("not used by route-isolation test".into())
        }
    }

    struct TestInternalAuthenticator;
    impl InternalWitnessAuthenticator for TestInternalAuthenticator {
        fn authenticate_and_authorize(
            &self,
            _headers: &HeaderMap,
            _account_id: &[u8; 32],
        ) -> Result<String, String> {
            Err("not used by route-isolation test".into())
        }
    }

    fn request_status(address: std::net::SocketAddr, path: &str, method: &str) -> String {
        let mut stream = TcpStream::connect(address).expect("connect to test listener");
        stream
            .set_read_timeout(Some(Duration::from_secs(3)))
            .expect("set response timeout");
        let body = if method == "POST" { "{}" } else { "" };
        write!(
            stream,
            "{method} {path} HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\nContent-Type: application/json\r\nContent-Length: {}\r\n\r\n{body}",
            body.len()
        )
        .expect("write test request");
        let mut response = String::new();
        stream
            .read_to_string(&mut response)
            .expect("read test response");
        response.lines().next().unwrap_or_default().to_owned()
    }

    #[tokio::test]
    async fn public_and_internal_routers_reject_each_others_routes() {
        let Ok(database_url) = std::env::var("LUO_WITNESS_TEST_DATABASE_URL") else {
            return;
        };
        let store = tokio::task::spawn_blocking(move || {
            let store = Arc::new(PostgresWitnessHeadStore::connect(&database_url).unwrap());
            store.apply_migrations().unwrap();
            store
        })
        .await
        .expect("initialize PostgreSQL witness store outside Tokio runtime");

        let state = WitnessServiceState::new(
            store,
            Arc::new(TestPrincipalAuthenticator),
            Arc::new(TestTrustContextProvider),
            Arc::new(TestPolicyAuthorizer),
            Arc::new(TestReceiptSigner),
        )
        .with_internal_authenticator(Arc::new(TestInternalAuthenticator));

        let public_listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let public_address = public_listener.local_addr().unwrap();
        let internal_listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let internal_address = internal_listener.local_addr().unwrap();

        let public_task = tokio::spawn(serve(public_listener, state.clone()));
        let internal_task = tokio::spawn(serve_internal(internal_listener, state));

        let public_response = tokio::task::spawn_blocking(move || {
            request_status(public_address, "/internal/v1/snapshots/current", "POST")
        })
        .await
        .unwrap();
        let internal_response = tokio::task::spawn_blocking(move || {
            request_status(internal_address, "/v1/challenges", "POST")
        })
        .await
        .unwrap();

        public_task.abort();
        internal_task.abort();

        assert!(
            public_response.contains(" 404 "),
            "public listener must not expose internal evidence route; got: {public_response}"
        );
        assert!(
            internal_response.contains(" 404 "),
            "internal listener must not expose public challenge route; got: {internal_response}"
        );
    }

    #[test]
    fn bearer_token_rejects_duplicate_authorization_headers() {
        let mut headers = HeaderMap::new();
        headers.append(
            AUTHORIZATION,
            axum::http::HeaderValue::from_static("Bearer first-token"),
        );
        headers.append(
            AUTHORIZATION,
            axum::http::HeaderValue::from_static("Bearer second-token"),
        );
        assert_eq!(bearer_token(&headers).unwrap_err().code, "unauthorized");
    }

    #[test]
    fn bearer_token_accepts_one_bounded_bearer_value_only() {
        let mut headers = HeaderMap::new();
        headers.insert(
            AUTHORIZATION,
            axum::http::HeaderValue::from_static("Bearer valid-token"),
        );
        assert_eq!(bearer_token(&headers).unwrap(), "valid-token");

        for invalid in [
            "token,second",
            "token with-space",
            "token=inside",
            "token\\nvalue",
        ] {
            let value = format!("Bearer {invalid}");
            headers.insert(
                AUTHORIZATION,
                axum::http::HeaderValue::from_str(&value).unwrap(),
            );
            assert_eq!(bearer_token(&headers).unwrap_err().code, "unauthorized");
        }

        headers.insert(
            AUTHORIZATION,
            axum::http::HeaderValue::from_static("Bearer token=="),
        );
        assert_eq!(bearer_token(&headers).unwrap(), "token==");

        headers.insert(
            AUTHORIZATION,
            axum::http::HeaderValue::from_static("Basic valid-token"),
        );
        assert_eq!(bearer_token(&headers).unwrap_err().code, "unauthorized");

        headers.insert(
            AUTHORIZATION,
            axum::http::HeaderValue::from_static("Bearer "),
        );
        assert_eq!(bearer_token(&headers).unwrap_err().code, "unauthorized");

        let oversized = format!("Bearer {}", "x".repeat(4097));
        headers.insert(
            AUTHORIZATION,
            axum::http::HeaderValue::from_str(&oversized).unwrap(),
        );
        assert_eq!(bearer_token(&headers).unwrap_err().code, "unauthorized");
    }
}

fn authenticate(
    state: &WitnessServiceState,
    headers: &HeaderMap,
) -> Result<(AuthenticatedPrincipal, AuthenticatedTrustContext), ApiError> {
    let token = bearer_token(headers)?;
    let principal = state
        .authenticator
        .authenticate_bearer(token)
        .map_err(|_| {
            ApiError::new(
                StatusCode::UNAUTHORIZED,
                "unauthorized",
                "authentication failed",
            )
        })?;
    if principal.id.is_empty() || principal.id.len() > 256 {
        return Err(ApiError::new(
            StatusCode::UNAUTHORIZED,
            "unauthorized",
            "invalid principal",
        ));
    }
    state
        .rate_limiter
        .check(&principal.id)
        .map_err(|error| match error {
            PrincipalRateLimitError::Limited => ApiError::new(
                StatusCode::TOO_MANY_REQUESTS,
                "rate_limited",
                "request rate limit exceeded",
            ),
            PrincipalRateLimitError::Unavailable => ApiError::internal("rate limiter unavailable"),
        })?;
    let trust = state
        .trust_context
        .load_for_principal(&principal)
        .map_err(|_| {
            ApiError::new(
                StatusCode::SERVICE_UNAVAILABLE,
                "trust_context_unavailable",
                "account trust context unavailable",
            )
        })?;
    Ok((principal, trust))
}

fn ensure_freshness_anchor_binding(
    anchor_account_id: &[u8; 32],
    anchor_challenge: &[u8; 32],
    expected_account_id: &[u8; 32],
    expected_challenge: &[u8; 32],
) -> Result<(), ApiError> {
    if anchor_account_id != expected_account_id {
        return Err(ApiError::new(
            StatusCode::UNPROCESSABLE_ENTITY,
            "freshness_anchor_account_mismatch",
            "freshness anchor belongs to another account",
        ));
    }
    if anchor_challenge != expected_challenge {
        return Err(ApiError::new(
            StatusCode::SERVICE_UNAVAILABLE,
            "freshness_anchor_challenge_mismatch",
            "freshness anchor is not bound to this attestation request",
        ));
    }
    Ok(())
}

fn ensure_device_not_revoked(
    revoked_devices: &std::collections::BTreeSet<[u8; 32]>,
    device_fingerprint: &[u8; 32],
) -> Result<(), ApiError> {
    if revoked_devices.contains(device_fingerprint) {
        return Err(ApiError::new(
            StatusCode::FORBIDDEN,
            "device_revoked",
            "this device is revoked and cannot obtain a witness receipt",
        ));
    }
    Ok(())
}

fn unix_time_now() -> Result<u64, ApiError> {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|duration| duration.as_secs())
        .map_err(|_| ApiError::internal("system clock is before Unix epoch"))
}

async fn issue_challenge(
    State(state): State<WitnessServiceState>,
    headers: HeaderMap,
) -> Result<Response, ApiError> {
    let (_principal, trust) = authenticate(&state, &headers)?;
    let issued = unix_time_now()?;
    let expires = issued
        .checked_add(CHALLENGE_LIFETIME_SECONDS)
        .ok_or_else(|| ApiError::internal("challenge expiry overflow"))?;
    let mut challenge = [0u8; 32];
    getrandom::getrandom(&mut challenge)
        .map_err(|_| ApiError::internal("secure random generator unavailable"))?;
    let store = Arc::clone(&state.store);
    let account_id = trust.account_id;
    let device_fingerprint = trust.expected_device_fingerprint;
    task::spawn_blocking(move || {
        store.issue_challenge(
            &account_id,
            &device_fingerprint,
            &challenge,
            issued,
            expires,
            issued,
        )
    })
    .await
    .map_err(|_| ApiError::internal("challenge persistence task failed"))?
    .map_err(|_| {
        ApiError::new(
            StatusCode::SERVICE_UNAVAILABLE,
            "challenge_persistence_failed",
            "could not persist challenge",
        )
    })?;
    Ok(no_store(
        Json(ChallengeResponse {
            challenge_base64: BASE64.encode(challenge),
            issued_at_unix_seconds: issued,
            expires_at_unix_seconds: expires,
        })
        .into_response(),
    ))
}

async fn submit_attestation(
    State(state): State<WitnessServiceState>,
    headers: HeaderMap,
    Json(request): Json<AttestationRequest>,
) -> Result<Response, ApiError> {
    let (_principal, trust) = authenticate(&state, &headers)?;
    let snapshot = decode_bounded(&request.snapshot_cbor_base64, 128 * 1024)?;
    let device_signature = decode_bounded(&request.device_signature_der_base64, 256)?;
    let root_signature = decode_bounded(&request.account_root_signature_der_base64, 256)?;
    let challenge_bytes = decode_bounded(&request.challenge_base64, 32)?;
    let challenge: [u8; 32] = challenge_bytes.try_into().map_err(|_| {
        ApiError::new(
            StatusCode::BAD_REQUEST,
            "invalid_challenge",
            "challenge must be exactly 32 bytes",
        )
    })?;

    let now = unix_time_now()?;
    if request.challenge_issued_at_unix_seconds > now.saturating_add(MAX_CLOCK_FUTURE_SKEW_SECONDS)
        || now >= request.challenge_expires_at_unix_seconds
        || request.challenge_expires_at_unix_seconds <= request.challenge_issued_at_unix_seconds
        || request.challenge_expires_at_unix_seconds - request.challenge_issued_at_unix_seconds
            > CHALLENGE_LIFETIME_SECONDS
    {
        return Err(ApiError::new(
            StatusCode::BAD_REQUEST,
            "invalid_challenge_window",
            "challenge is expired or outside protocol time bounds",
        ));
    }

    let verified = verify_root_authorized_trust_snapshot(
        &snapshot,
        &device_signature,
        &root_signature,
        &RootAuthorizedTrustSnapshotVerificationContext {
            device_signer_spki_der: &trust.device_signer_spki_der,
            active_root_spki_der: &trust.active_root_spki_der,
            expected_device_fingerprint: &trust.expected_device_fingerprint,
            expected_account_id: &trust.account_id,
            minimum_generation: trust.minimum_generation,
        },
    )
    .map_err(|_| {
        ApiError::new(
            StatusCode::UNPROCESSABLE_ENTITY,
            "snapshot_verification_failed",
            "snapshot authorization verification failed",
        )
    })?;

    ensure_device_not_revoked(
        &verified.as_snapshot().revoked_devices,
        &trust.expected_device_fingerprint,
    )?;

    state
        .policy_authorizer
        .authorize_snapshot_policy(verified.as_snapshot())
        .map_err(|_| {
            ApiError::new(
                StatusCode::UNPROCESSABLE_ENTITY,
                "witness_policy_rejected",
                "snapshot witness policy is not authorized by this operator",
            )
        })?;

    let freshness_provider = state.freshness_anchor_provider.clone().ok_or_else(|| {
        ApiError::new(
            StatusCode::SERVICE_UNAVAILABLE,
            "freshness_anchor_unavailable",
            "witness has no configured independent quorum-freshness provider",
        )
    })?;
    let anchor_account_id = trust.account_id;
    let anchor_challenge = challenge;
    let anchor = task::spawn_blocking(move || {
        freshness_provider.load_freshness_anchor(&anchor_account_id, anchor_challenge, now)
    })
    .await
    .map_err(|_| ApiError::internal("freshness anchor task failed"))?
    .map_err(|_| {
        ApiError::new(
            StatusCode::SERVICE_UNAVAILABLE,
            "freshness_anchor_unavailable",
            "independent witness quorum freshness could not be established",
        )
    })?;
    ensure_freshness_anchor_binding(
        &anchor.snapshot().as_snapshot().account_id,
        &anchor.challenge(),
        &trust.account_id,
        &challenge,
    )?;

    let store = Arc::clone(&state.store);
    let signer = Arc::clone(&state.signer);
    let challenge_binding = luo_mail_witness_postgres::WitnessChallengeBinding {
        device_fingerprint: trust.expected_device_fingerprint,
        challenge,
        issued_at_unix_seconds: request.challenge_issued_at_unix_seconds,
        expires_at_unix_seconds: request.challenge_expires_at_unix_seconds,
        trusted_now_unix_seconds: now,
    };
    let result = task::spawn_blocking(move || {
        store.advance_and_sign_receipt_with_quorum_anchor(
            &verified,
            &anchor,
            &challenge_binding,
            signer.as_ref(),
        )
    })
    .await
    .map_err(|_| ApiError::internal("witness persistence task failed"))?
    .map_err(|_| {
        ApiError::new(
            StatusCode::SERVICE_UNAVAILABLE,
            "witness_unavailable",
            "witness could not process request; obtain a fresh challenge before retrying",
        )
    })?;

    let (status, signed) = match result {
        WitnessReceiptAdvance::AdvancedWithReceipt(receipt) => ("advanced", receipt),
        WitnessReceiptAdvance::AlreadyCurrentWithReceipt(receipt) => ("already_current", receipt),
        WitnessReceiptAdvance::Conflict => {
            return Err(ApiError::new(
                StatusCode::CONFLICT,
                "witness_conflict",
                "witness head has advanced; request a new challenge",
            ));
        }
    };
    Ok(no_store(
        Json(AttestationResponse {
            status,
            receipt_payload_base64: BASE64.encode(signed.exact_payload),
            receipt_signature_der_base64: BASE64.encode(signed.signature_der),
        })
        .into_response(),
    ))
}

fn decode_bounded(encoded: &str, max_decoded: usize) -> Result<Vec<u8>, ApiError> {
    if encoded.is_empty() || encoded.len() > max_decoded.saturating_mul(4).div_ceil(3) + 4 {
        return Err(ApiError::new(
            StatusCode::BAD_REQUEST,
            "invalid_encoding",
            "encoded field is empty or too large",
        ));
    }
    let decoded = BASE64.decode(encoded).map_err(|_| {
        ApiError::new(
            StatusCode::BAD_REQUEST,
            "invalid_encoding",
            "invalid base64 field",
        )
    })?;
    if decoded.is_empty() || decoded.len() > max_decoded {
        return Err(ApiError::new(
            StatusCode::BAD_REQUEST,
            "invalid_encoding",
            "decoded field is empty or too large",
        ));
    }
    Ok(decoded)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn middleware_response_wrapper_disables_caching() {
        let response = no_store_response(Response::new(axum::body::Body::empty())).await;
        assert_eq!(
            response
                .headers()
                .get(axum::http::header::CACHE_CONTROL)
                .unwrap(),
            "no-store"
        );
    }

    #[test]
    fn api_error_responses_are_not_cacheable() {
        let response = ApiError::new(
            StatusCode::UNAUTHORIZED,
            "unauthorized",
            "authentication failed",
        )
        .into_response();
        assert_eq!(
            response
                .headers()
                .get(axum::http::header::CACHE_CONTROL)
                .unwrap(),
            "no-store"
        );
    }

    #[test]
    fn attestation_schema_rejects_client_selected_trust_fields() {
        let body = r#"{
            "snapshot_cbor_base64":"AQ==",
            "device_signature_der_base64":"AQ==",
            "account_root_signature_der_base64":"AQ==",
            "challenge_base64":"AQ==",
            "challenge_issued_at_unix_seconds":1,
            "challenge_expires_at_unix_seconds":2,
            "account_id":"client-controlled"
        }"#;
        assert!(serde_json::from_str::<AttestationRequest>(body).is_err());
    }

    #[test]
    fn internal_operator_identity_must_be_bounded_and_unambiguous() {
        assert!(validate_internal_operator_id("spiffe://luo.example/witness/one").is_ok());
        assert!(validate_internal_operator_id("").is_err());
        assert!(validate_internal_operator_id(" witness-one").is_err());
        assert!(validate_internal_operator_id("witness-one ").is_err());
        assert!(validate_internal_operator_id("witness\\none").is_err());
        assert!(validate_internal_operator_id("witness-οne").is_err());
        assert!(validate_internal_operator_id("witness@one").is_err());
        assert!(validate_internal_operator_id(&"x".repeat(257)).is_err());
        assert!(validate_internal_operator_id(&"x".repeat(256)).is_ok());
    }

    #[test]
    fn trusted_proxy_authenticator_requires_allowlisted_identity_and_account() {
        let account_a = [0x11; 32];
        let account_b = [0x22; 32];
        let mut grants = HashMap::new();
        grants.insert(
            "witness/operator-a".to_string(),
            BTreeSet::from([account_a]),
        );
        let authenticator = TrustedProxyInternalWitnessAuthenticator::new(grants).unwrap();

        let mut headers = HeaderMap::new();
        headers.insert(
            "x-luo-verified-operator",
            axum::http::HeaderValue::from_static("witness/operator-a"),
        );
        assert_eq!(
            authenticator
                .authenticate_and_authorize(&headers, &account_a)
                .unwrap(),
            "witness/operator-a"
        );
        assert!(authenticator
            .authenticate_and_authorize(&headers, &account_b)
            .is_err());

        headers.insert(
            "x-luo-verified-operator",
            axum::http::HeaderValue::from_static("witness/operator-b"),
        );
        assert!(authenticator
            .authenticate_and_authorize(&headers, &account_a)
            .is_err());
        headers.remove("x-luo-verified-operator");
        assert!(authenticator
            .authenticate_and_authorize(&headers, &account_a)
            .is_err());
    }

    #[test]
    fn trusted_proxy_authenticator_rejects_duplicate_identity_headers() {
        let account = [0x11; 32];
        let mut grants = HashMap::new();
        grants.insert("witness/operator-a".to_string(), BTreeSet::from([account]));
        let authenticator = TrustedProxyInternalWitnessAuthenticator::new(grants).unwrap();

        let mut headers = HeaderMap::new();
        headers.append(
            "x-luo-verified-operator",
            axum::http::HeaderValue::from_static("witness/operator-a"),
        );
        headers.append(
            "x-luo-verified-operator",
            axum::http::HeaderValue::from_static("witness/operator-a"),
        );
        assert!(authenticator
            .authenticate_and_authorize(&headers, &account)
            .is_err());
    }

    #[test]
    fn trusted_proxy_authenticator_rejects_malformed_identity_headers() {
        let account = [0x11; 32];
        let mut grants = HashMap::new();
        grants.insert("witness/operator-a".to_string(), BTreeSet::from([account]));
        let authenticator = TrustedProxyInternalWitnessAuthenticator::new(grants).unwrap();

        for malformed in [
            "",
            " witness/operator-a",
            "witness/operator-a ",
            "witness@operator-a",
        ] {
            let mut headers = HeaderMap::new();
            headers.insert(
                "x-luo-verified-operator",
                axum::http::HeaderValue::from_str(malformed).unwrap(),
            );
            assert!(authenticator
                .authenticate_and_authorize(&headers, &account)
                .is_err());
        }

        let mut non_ascii = HeaderMap::new();
        non_ascii.insert(
            "x-luo-verified-operator",
            axum::http::HeaderValue::from_bytes(&[0x80]).unwrap(),
        );
        assert!(authenticator
            .authenticate_and_authorize(&non_ascii, &account)
            .is_err());
    }

    #[test]
    fn trusted_proxy_authenticator_rejects_ambiguous_allowlist_configuration() {
        let mut invalid_identity = HashMap::new();
        invalid_identity.insert(
            "witness@operator-a".to_string(),
            BTreeSet::from([[0x11; 32]]),
        );
        assert!(TrustedProxyInternalWitnessAuthenticator::new(invalid_identity).is_err());

        let mut empty_grant = HashMap::new();
        empty_grant.insert("witness/operator-a".to_string(), BTreeSet::new());
        assert!(TrustedProxyInternalWitnessAuthenticator::new(empty_grant).is_err());

        let mut zero_account = HashMap::new();
        zero_account.insert("witness/operator-a".to_string(), BTreeSet::from([[0; 32]]));
        assert!(TrustedProxyInternalWitnessAuthenticator::new(zero_account).is_err());
    }

    #[test]
    fn base64_decoder_enforces_decoded_size() {
        assert_eq!(decode_bounded("AQID", 3).unwrap(), vec![1, 2, 3]);
        assert!(decode_bounded("AQIDBA==", 3).is_err());
        assert!(decode_bounded("not base64", 32).is_err());
    }

    #[test]
    fn freshness_anchor_must_match_account_and_current_request_challenge() {
        let account = [0x11; 32];
        let other_account = [0x22; 32];
        let challenge = [0x33; 32];
        let other_challenge = [0x44; 32];

        assert!(
            ensure_freshness_anchor_binding(&account, &challenge, &account, &challenge).is_ok()
        );
        assert_eq!(
            ensure_freshness_anchor_binding(&other_account, &challenge, &account, &challenge)
                .unwrap_err()
                .code,
            "freshness_anchor_account_mismatch"
        );
        assert_eq!(
            ensure_freshness_anchor_binding(&account, &other_challenge, &account, &challenge)
                .unwrap_err()
                .code,
            "freshness_anchor_challenge_mismatch"
        );
    }

    #[test]
    fn revoked_submitter_cannot_obtain_a_witness_receipt() {
        let revoked = std::collections::BTreeSet::from([[0x42; 32]]);
        assert_eq!(
            ensure_device_not_revoked(&revoked, &[0x42; 32])
                .unwrap_err()
                .status,
            StatusCode::FORBIDDEN
        );
        assert!(ensure_device_not_revoked(&revoked, &[0x43; 32]).is_ok());
    }

    #[test]
    fn principal_rate_limiter_isolated_and_bounded() {
        let limiter = PrincipalRateLimiter::default();
        for _ in 0..RATE_LIMIT_REQUESTS {
            limiter.check("principal-a").unwrap();
        }
        assert!(limiter.check("principal-a").is_err());
        assert!(limiter.check("principal-b").is_ok());
    }
}
