# Authify identity provider

See the [plain-language walkthrough](../authentication-flow.md) and [operations guide](../authentication-operations.md) for setup, diagnosis and rollback.

Stage 0 fixtures live in [authify-contract.json](src/test/resources/authify-contract.json). DevSync owns the product paths. Session status and back-channel delivery are reserved for Stage 3. Authify identifies a person by issuer and immutable local user ID. The upstream GitHub ID is for matching inside Authify only.

## Before enabling

- Drain writers. Back up PostgreSQL, check duplicate (oauth_provider, provider_id) pairs and resolve conflicts with verified account ownership. Apply V001 through V003 in order after creating the legacy user/provider tables. Use psql with ON_ERROR_STOP and a single transaction per migration. V003 is required even for legacy OAuth state because the JDBC Session starter is on the classpath. Leave auth_session in place.
- Activate the oidc Spring profile. Provide the placeholders listed in [application-oidc.properties](src/main/resources/application-oidc.properties) through the deployment secret store. Keep the legacy github client separate. Use a dedicated identity OAuth app with read:user and exactly the issuer plus /login/oauth2/code/github. Configure HTTPS origins without trailing slashes. Terminate TLS at a trusted ingress that strips untrusted forwarding headers and preserves the public issuer for saved requests.
- Register devsync with a high-entropy confidential secret. Supply only the encoded {bcrypt} hash to Authify and keep the original in the future BFF. All replicas must agree on registration settings. The callback is the product origin plus /login/oauth2/code/authify and post-logout returns to its root. Use openid, state, nonce and S256. No refresh grant.
- Mount a protected RSA JWK set outside the checkout. Provide one active private key and unique key IDs. Publish the next public key on all replicas before activation. Replace the signer while retaining the old public key through token expiry and cache overlap. Keep signing keys separate from legacy JWT and GitHub encryption keys.
- Treat session and authorization tables as credential stores. Restrict database and backup access. Set retention and test expiry before deployment. Roll back by draining traffic and restoring the prior application and settings. Keep legacy records and additive migrations. Do not roll back to identity creation based on token status while inactive mappings exist.

## Test and migration evidence

Use a disposable PostgreSQL database with schema creation privileges. Set AUTH_TEST_JDBC_URL, AUTH_TEST_USER and AUTH_TEST_PASSWORD and run mvn -o test after resolving dependencies. ProviderFlowTest creates a unique schema and uses an embedded mock upstream. The browser sends requests to loopback with simulated HTTPS forwarding.

The [optional export](src/main/resources/db/export/devsync.sql) is a one-time psql operation with issuer and ticket variables. Run only after reviewing the mappings. Use quiet mode and protect the CSV output. Reconcile excluded ambiguous or invalid records manually. A missing display name stays null. The migration does not export credentials, email or GitHub grants. No product import runs here.

## Stage 3 central sign-out

Apply V004 after V003 before activating the updated provider. Route /connect/logout and /connect/logout-all to Authify. DevSync initiates the flow using client_id, logout_hint (the public session ID) and the exact registered post_logout_redirect_uri. The confirmation page requires the matching authenticated provider session. Both actions use POST with CSRF. The first ends that browser's provider session. The second ends every provider session for the subject and also revokes legacy auth_session grants. The redirect confirms central processing only. Delivery to offline relying parties may still be pending.

Expose POST /internal/v1/session-status over trusted TLS to backend clients only. Use HTTP Basic with the confidential client ID and secret, never a user's bearer token. The JSON body contains subject and sid. The response contains active and verifyBefore (UTC epoch milliseconds). The deadline is the earlier of provider expiry or five minutes. Keep database and host clocks synchronized. Exclude query strings, credentials and logout bodies from access logs.

The transaction records revoked sessions, creates a notification for each affected client and sid, and removes grants and JDBC sessions. Workers lease due events with SKIP LOCKED. The default poll interval is five seconds. A retry keeps the event ID and signs a new two-minute token. Delays increase up to five minutes. Only the DevSync HTTPS receiver is registered in production. Add an explicit trusted mapping when registering any future client. Unknown destinations stay pending.

Monitor overdue logout_outbox rows, oldest pending age, attempts and delivery error logs. Repeated failures need operator attention. Configure alert routing and a reviewed retention policy for completed events and revoked_sso before production. Do not purge pending events. During rollout enable the receiver before issuer delivery and verify status access before enabling DevSync logins.
