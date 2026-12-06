# Magic Buckets Data Field

![Magic Buckets Data Field on a Karoo ride screen next to native Karoo fields, with the Magic Buckets field highlighted: Low, High and Peak buckets in blue, orange and purple](docs/images/readme-banner.jpg)

<sub>Mockup of a Karoo 3 ride screen.</sub>

A data field for Hammerhead Karoo bike computers that shows today's Xert
Magic Buckets: Low, High and Peak XSS targets, and how full each one is,
filling as you ride.

It's a Xert partner app: riders sign in with their own Xert account, and
the field uses Xert's API and real-time engine. Not made by Xert or Hammerhead.

## How it works

- **Sign-in.** The Karoo shows a QR code for Xert's sign-in page (OAuth
  authorization code with PKCE, no client secret). The rider approves on their
  phone; Xert sends the phone to [`docs/callback.html`](docs/callback.html)
  on GitHub Pages, which forwards the one-time code to the Karoo on the same
  Wi-Fi. The Karoo swaps it for tokens with a secret that never leaves it.
- **Targets.** `GET /oauth/v2/training/targets` (daily, completed, remaining)
  and `GET /oauth/v2/training_info` (fitness signature), scope `training:read`
  and `profile`. Refreshed every 30 minutes at most; requests are capped well
  under Xert's limits (`RateGuard`).
- **Live fill.** Xert's native engine (`libxertengine.so`), which Xert
  provides to enabled partner apps, with an offline licence from
  `GET /oauth/v2/sdk/licence`. Until it's added, the field shows targets and
  what Xert has already counted today, without live fill. This app does not
  calculate strain itself.
- A finished ride stays on top of Xert's "completed" until Xert counts the
  uploaded ride or the day changes, so it's never counted twice.

## Building

Needs JDK 17 and the Android SDK.

1. karoo-ext comes from GitHub Packages. Put a classic personal access token
   with only `read:packages` in `~/.gradle/gradle.properties`:
   ```
   gpr.user=<your GitHub username>
   gpr.key=<token>
   ```
2. Put Xert's app ID for this app in `~/.gradle/gradle.properties` or
   `gradle.properties` (it's public, not a secret):
   ```
   xert.clientId=<client id from Xert's Partner Apps page>
   ```
3. `./gradlew assembleDebug`, then
   `adb install -r app/build/outputs/apk/debug/app-debug.apk`.

The Karoo needs developer mode to install it.
