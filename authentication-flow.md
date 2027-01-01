# How signing in to DevSync works

**For anyone who uses DevSync or wants to understand its sign-in choices.** This guide describes the Authify single sign-on experience. An older version of DevSync still exists during the transition.

## A first visit

Imagine Maya opens a link to a change a teammate sent her. She chooses **Continue with GitHub**. Her browser visits Authify, which asks GitHub to confirm who she is. If GitHub asks Maya for a password or a second factor, she enters it on GitHub. Neither DevSync nor Authify needs her GitHub password.

After Maya agrees, the browser returns to Authify and then DevSync. DevSync asks her what name she wants to display. Next time, DevSync recognizes her account even if she has changed her GitHub username. The link she started with can be restored, including its position on a page. Whether she can see the change is a separate decision.

**What if Maya sees no repositories?** Signing in confirms her identity. A repository owner or organization must also allow access to its content. The sign-in pilot stops at the profile until the separate repository connection is available. Repeatedly signing in will not grant that permission.

## Who is responsible for what?

| Participant | Responsibility | What it remembers |
| --- | --- | --- |
| GitHub | Checks control of a GitHub account and asks for permission to share identity information | Its own sign-in and the identity permission Maya granted |
| Authify | Recognizes that account and confirms it to approved applications | A stable account identity and where Maya has signed in |
| DevSync | Decides which product account and settings belong to Maya | A separate sign-in, display name and setup progress |
| Browser | Carries Maya between the services | A separate protected cookie for each service |

**Authentication** answers “Who is here?” **Authorization** answers “What may this person do?” A valid identity may have no permission to read a private project.

## What happens during the handoff?

1. **Remember the starting point.** DevSync remembers the safe local destination and creates a one-time sign-in request. This helps it recognize the reply when the browser returns.
2. **Check for an existing sign-in.** Authify looks for a still-valid sign-in on this browser. If it finds one, Maya may skip the GitHub prompt. This is single sign-on, or SSO.
3. **Confirm identity when necessary.** GitHub returns a short-lived code. Authify exchanges it privately and reads the account's permanent number. A matching email address or similar name is insufficient to join two accounts.
4. **Return to the approved application.** Authify sends a different, single-use code to DevSync’s registered return location. A code is useful only for the intended exchange. DevSync also proves that it started this request.
5. **Check the evidence.** DevSync checks Authify’s digital signature, who issued the statement, who it was meant for, its lifetime and its connection to this sign-in. It asks whether the central sign-in is still active. A delayed reply cannot legitimately reopen a revoked session.
6. **Start a local session.** A session is a limited period in which an application remembers a successful sign-in. DevSync replaces the temporary browser identifier and keeps the application identity on the server. The browser receives a protected cookie. Maya can now edit her display name.

The two codes serve different handoffs. GitHub confirms an identity to Authify. Authify confirms an identity to DevSync. Neither code is something you should copy into a support message.

## Why can I return without a password?

Three separate sign-ins can coexist. GitHub may remember Maya, Authify may remember her across participating applications, and DevSync may remember her within the product. They can expire at different times.

DevSync normally allows **30 minutes of inactivity** and **eight hours total** per local session. These are adjustable defaults. Activity can extend the idle period within the overall limit. A short-lived identity statement can expire while the DevSync session remains valid. The statement was checked when the session began.

A cookie is a small piece of information the browser sends back to the site that issued it. These cookies are restricted to their own hosts, travel over encrypted connections and cannot be read by ordinary page scripts. A separate check helps prevent another website from submitting a change on Maya's behalf.

## Which sign-out should I choose?

| What you want | What to choose | What to expect |
| --- | --- | --- |
| Leave DevSync on this browser | **Sign out** | DevSync closes locally. Authify can recognize you again if you choose to sign in. |
| End this browser's shared sign-in | **Sign out of Authify…**, then **Sign out on this device** | DevSync closes first. Authify ends this particular shared sign-in and notifies participating apps. Other browsers can remain signed in. |
| End shared sign-ins everywhere | **Sign out of Authify…**, then **Sign out on every device** | Authify ends the account’s current shared sign-ins and asks participating apps to close the matching sessions. |

Closing the confirmation page without choosing an action leaves the central sign-in intact. “This device” means the current browser session. A second browser on the same computer can have its own sign-in. None of these actions signs you out of GitHub itself. On a shared computer, sign out of GitHub separately and close the browser.

## What if a service is offline?

Authify records each sign-out and the notices it still needs to send together. It can retry later. DevSync recognizes repeat notices. One delayed message about yesterday's sign-in should not close today's new session.

For ordinary reads, DevSync can use a recent central check for **up to five minutes**, or less if the shared session will expire sooner. A recently revoked sign-in could still work briefly if a notice cannot arrive. Profile changes need a fresh check. When a required check cannot finish, DevSync pauses the operation and lets you retry. The outage alone does not prove that you signed out.

If you see an error after saving, reload your profile before repeating the change. If a login was declined, start again deliberately. Never send anyone a password, sign-in code, cookie, full return link or a screenshot of a consent page containing private details.

## Why the team chose this design

| Decision | Reason | Trade-off |
| --- | --- | --- |
| Let GitHub verify the person | Avoid another password and reuse GitHub’s account protections | A first sign-in depends on GitHub availability |
| Give Authify responsibility for shared sign-in | Other applications can follow the same identity rules | Authify must be reliable and its signing credentials carefully protected |
| Give DevSync its own session and profile | Reading a page does not require repeating the entire identity check | The two services must coordinate sign-out |
| Match stable identities | Renames and shared email addresses should not merge people or split an account | Uncertain old records need review |
| Keep identity separate from repository permission | People can sign in without granting private code access | Connecting a repository takes an additional step |
| Notify applications and also recheck periodically | A missed message has a fallback | Sign-out propagation takes time during outages |
| Keep the older experience available during rollout | Teams can test the new experience before switching everyone | A fresh sign-in may be needed after a switch |

## Further reading

1. [How GitHub asks you to authorize an application](https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/authorizing-oauth-apps) explains the first approval screen.
2. [Browser cookies and their protections](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Set-Cookie) explains the Secure, HttpOnly and SameSite settings.
3. [OpenID Connect explained by its authors](https://openid.net/specs/openid-connect-core-1_0.html#Introduction) introduces shared identity and the role of a relying application.
4. [Starting sign-out from an application](https://openid.net/specs/openid-connect-rpinitiated-1_0.html) describes why a confirmation page appears.
5. [How a sign-out message reaches other applications](https://openid.net/specs/openid-connect-backchannel-1_0.html) describes the server-to-server notification.
