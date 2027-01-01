# Authentication operations

Start with [the sign-in walkthrough](authentication-flow.md). For provider settings and migration details see [OIDC operations](userloginservice/OIDC.md). This guide covers the Authify provider and the DevSync browser pilot together.

## Deployment checklist

1. Use two distinct HTTPS hosts. DevSync serves the SPA and its backend on one host. Authify uses the other. Different ports on the same host cannot isolate cookies. Keep clocks synchronized. Accept forwarded headers only from a trusted ingress that replaces client-supplied values. Disable query and body logging for login, callbacks, status and logout.
2. Use separate PostgreSQL databases and roles. On an empty Authify database run `userloginservice/src/main/resources/db/bootstrap/identity.sql` once. Existing installations must skip it. Run outstanding V001–V004 scripts in order with writers drained, backups verified and psql configured to stop on error. Resolve duplicate provider identities manually. DevSync uses Flyway V1–V3 on startup. Never point both applications at the same schema.
3. Activate Spring profile `oidc`. Set `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `APP_JWT_SECRET`, `APP_JWT_EXPIRATION_MINUTES` and `GITHUB_TOKEN_KEY` for the retained legacy components. Preserve existing secrets during upgrades. New installations need independent strong secrets and a Base64-encoded 32-byte GitHub credential key. Never enable credential migration during ordinary startup. Retain the legacy github client registration where legacy callers still exist.
4. Supply all placeholders from the tracked OIDC profile. Register the dedicated GitHub identity application's callback as `AUTHIFY_ISSUER/login/oauth2/code/github`. The DevSync client has a different callback at `DEVSYNC_ORIGIN/login/oauth2/code/authify`. Use exact origins without trailing slashes. Mount the private signing set read-only. Replicas must agree on issuer, public key overlap and client settings.
5. Configure DevSync’s JDBC and client credentials per its backend README. Give DevSync the original confidential secret and Authify its matching encoded hash. Build the SPA with `REACT_APP_AUTH_MODE=bff` and `REACT_APP_AUTHIFY_URL` equal to the public issuer. Deploy the receiver and allow its status calls before enabling the pilot. Keep the previous build available.
6. Try two browsers. Save a display name, reload it, sign out locally and sign in again. Test an Authify device logout, then all devices. Check both local access and delivery acknowledgement. Confirm a signed-in pilot displays the connection notice without requesting repositories. Test with approved non-production identities before enabling real users.

## Triage by symptom

| Symptom | First observation | Next check |
| --- | --- | --- |
| Repeated prompt or unexpected GitHub permissions | Which host receives the first request? | Inspect the SPA build flag. Direct GitHub login from React indicates the legacy build. Check the dedicated identity registration. |
| Login returns a page of React markup | Inspect the response Content-Type and route, excluding the query | Route the callback and API to DevSync before SPA fallback. Keep Authify’s GitHub callback on Authify. |
| Callback fails after approval | Find the request ID and last successful host | Verify canonical HTTPS origin, cookie host, exact return path and shared JDBC session. Start a fresh attempt. Never replay a callback. |
| Code exchange fails | Compare client ID, grant and issuer across deployments | Check the encoded client secret, PKCE, clock skew, signing key ID and public key overlap. Avoid printing any secret. |
| Login succeeds but next read returns 401 | Confirm a new protected cookie was issued | Check idle expiry, absolute deadline, binding existence and latest central status. A removed session may appear expired. |
| Save or logout returns 403 | Check which session issued the CSRF token | Fetch fresh material for that session. Reload the saved profile before deciding whether to resubmit. |
| Protected operation returns 503 | Compare service availability and the last verification deadline | Check the internal status route, client authentication, TLS trust, database capacity and timeouts. Do not clear all cookies as a first response. |
| Sign-out seems incomplete | Identify local, device or all-device action | Check whether confirmation occurred. Inspect pending delivery age, receiver routing and the other browser's next protected read. Already rendered pages can remain visible. |
| Profile is missing after import | Compare counts and quarantine reasons | Check issuer, immutable subject, missing names and conflicts. A name or email alone cannot prove account ownership. |

## Safe observations

Collect UTC time, environment, mode, action, route without query, response status and request ID for each hop. Separate browser requests have separate IDs. Never paste keys, tokens, raw cookies, request bodies, full callback URLs, database dumps or private user data into tickets.

Run these aggregate queries with a read-only role in the indicated database.

```sql
-- Authify
SELECT count(*) AS pending, min(due_at) AS earliest_due, max(attempts) AS most_attempts
FROM logout_outbox WHERE delivered_at IS NULL;
SELECT count(*) AS overdue FROM logout_outbox
WHERE delivered_at IS NULL AND due_at < now() - interval '5 minutes';

-- DevSync
SELECT count(*) AS bindings,
       count(*) FILTER (WHERE verify_before <= now()) AS checks_due,
       count(*) FILTER (WHERE absolute_deadline <= now()) AS expired
FROM session_binding;
SELECT reason, count(*) FROM onboarding_quarantine GROUP BY reason;
```

## Recovery and rollback

For a delivery outage restore receiver reachability and key trust, then watch pending rows drain. Do not mark failed events delivered by hand. For credential rotation first distribute new verification material, switch signing only after all replicas recognize it, then retain old public keys through the token and cache overlap. Test a fresh login on every replica.

If the wrong account appears or revoked access persists beyond the deadline, pause the pilot and investigate before reopening. Restore only a known-safe prior build. Preserve new tables, quarantine and pending events. Require fresh authentication and reconcile profile writes before a second rollout. A rollback must never restore revoked grants.

## References

- [Spring authorization server configuration](https://docs.spring.io/spring-security/reference/servlet/oauth2/authorization-server/configuration-model.html)
- [Spring Session JDBC](https://docs.spring.io/spring-session/reference/guides/boot-jdbc.html)
- [OIDC back-channel logout validation](https://openid.net/specs/openid-connect-backchannel-1_0.html#Validation)
- [OAuth security best practices](https://www.rfc-editor.org/rfc/rfc9700)