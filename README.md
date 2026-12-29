# Mail

A calm Gmail client for Android, in Kotlin and Jetpack Compose. Mail lives in a database on the phone. The screen
reads only from there, changes at once when you tap, and tells Gmail afterwards.

## Set up Google Cloud

At console.cloud.google.com:

1. Create a project.
2. **APIs & Services > Library**: enable **Gmail API**.
3. **Google Auth Platform**: enter an app name and your email, and choose **External**.
4. **Data Access**: add `https://www.googleapis.com/auth/gmail.modify`.
5. **Audience**: choose **Publish app**. In testing mode Google ends the session every 7 days.
6. **Clients**: create an **Android** client with package `com.jerryblum.mail` and the SHA-1 of the key that signs the app:
   `keytool -list -v -keystore mail-release.jks -alias mail`

No client id goes in the code. Google matches the package name and fingerprint.

## Build

    ./gradlew :app:assembleRelease

Release builds read `keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) from the project root.
Neither it nor the key is in git. Without them the build uses the debug key, which needs its own Android client.

## Test and measure

    ./gradlew :app:recordRoborazziDebug                  # all tests, and screenshots in app/build/shots
    ./gradlew :benchmark:connectedBenchmarkAndroidTest   # on a phone: cold start and scrolling frames

Screens are drawn at 1440 x 3120, 560 dpi (Galaxy S26 Ultra), in light, dark and at 200% type. The app also times each
cold start itself. See Settings > Speed.

## Privacy

- One Google permission, `gmail.modify`. It cannot permanently delete mail, and the app has no code that tries to.
- Live mail has no server either. A foreground service asks Gmail for changes: every 15 seconds while the screen is on,
  every minute while it is off, and every 5 minutes once the phone is lying still or saving battery (`work/Live.kt`).
- Notifications hide their contents on the lock screen when Android is set to hide sensitive ones.
- No analytics and no server. Backups are off. Codes and orders are recognised on the phone.
- Messages run no scripts. Pictures are fetched without cookies or referrer, and tracking pixels are removed.
- Nothing is sent without the Send button. If a connection drops mid-send, the app asks instead of sending twice.

## Where things are

| Path | What |
| --- | --- |
| `data/Repository.kt` | Sync, instant actions, undo, sending |
| `data/Gmail.kt`, `data/Auth.kt` | Gmail calls and Google sign-in |
| `parse/` | Codes, orders, safe HTML, outgoing mail |
| `ui/` | Screens, type, colour and motion |
| `work/` | Live mail, notifications, background sync and delivery reminders |

Fraunces and Inter are used under the SIL Open Font License (see `licenses/`).
