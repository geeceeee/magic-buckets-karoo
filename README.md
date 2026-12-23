# Magic Buckets Data Field

![Magic Buckets Data Field on a Karoo ride screen next to native Karoo fields, with the Magic Buckets field highlighted: Low, High and Peak buckets in dark blue, orange and purple](docs/images/readme-banner.jpg)

<sub>Mockup of a Karoo 3 ride screen.</sub>

A data field for Hammerhead Karoo bike computers that shows today's Xert
Magic Buckets: Low, High and Peak XSS targets, and how full each one is,
filling as you ride.

It's a Xert partner app: riders sign in with their own Xert account, and
the field uses Xert's API and real-time engine. Not made by Xert or Hammerhead.

## Install (Karoo 3)

You need:
- a Xert account with a subscription or trial;
- a Karoo 3 with up-to-date software (1.538.2049 or newer), on Wi-Fi;
- the Hammerhead Companion app on your phone (Android 1.36.0+ or iPhone 1.12.0+), connected to the Karoo.

1. On your phone, open this page and long-press
   **[magic-buckets.apk](https://github.com/geeceeee/magic-buckets-karoo/releases/latest/download/magic-buckets.apk)**
   (the latest release). Share it to the **Hammerhead Companion** app.
2. The Companion app shows "Transferring", then the Karoo asks to install it.
   Tap **Install**.
3. On the Karoo, open **Magic Buckets Data Field** from the Extensions list.
   It shows a QR code: scan it with your phone, sign in to Xert and approve.
   The phone needs to be on the same Wi-Fi as the Karoo.
4. Add the field to a ride page: **Profiles › choose a profile › edit a page ›
   Add Field › Magic Buckets Data Field › Magic Buckets**.

When there's a new version, the Karoo offers it in the Extensions list.

Your Xert data stays on the Karoo. See the
[privacy policy](https://geeceeee.github.io/magic-buckets-karoo/privacy.html).

## How it works

- **Sign-in.** The Karoo shows a QR code for Xert's sign-in page (OAuth
  authorization code with PKCE, no client secret). The rider approves on their
  phone; Xert sends the phone to [`docs/callback.html`](docs/callback.html)
  on GitHub Pages, which forwards the one-time code to the Karoo on the same
  Wi-Fi. The Karoo swaps it for tokens with a secret that never leaves it.
- **Targets.** `GET /oauth/v2/training/targets` (daily, completed, remaining)
  and `GET /oauth/v2/training_info` (fitness signature), scope `training:read`
  and `profile`. Fetched when the Karoo starts and when a ride starts, and every
  30 minutes otherwise, but not again during a ride once that fetch has worked.
  Requests are capped well under Xert's limits (`RateGuard`).
- **Live fill.** Xert's native engine (`libxertengine.so`), which Xert
  provides to enabled partner apps, with an offline licence from
  `GET /oauth/v2/sdk/licence`. The library isn't in this repository; builds
  without it show targets and what Xert has already counted today, without
  live fill. This app does not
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
   The Karoo needs developer mode for that.

Builds from this repository don't include Xert's engine, which Xert licenses
only to this app, so they show targets without live fill.

### Releasing

Releases are built where Xert's engine and the release key are available:
`./gradlew publishFiles -PreleaseNotes="…"`, then attach everything in
`app/build/release/` to a GitHub release tagged `v<versionName>`. The Karoo
reads `manifest.json` from the latest release to offer updates, so bump
`versionCode` every time.
