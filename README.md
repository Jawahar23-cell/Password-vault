# Password Vault — biometric-locked password storage for Android

A small, self-contained Android app that stores passwords encrypted with a
hardware-backed key. The vault opens only after a biometric check, and revealing
any stored password requires **two separate biometric confirmations**.

---

## Read this first: what is and isn't possible

You asked for "fingerprint for step 1, face for step 2." Here is the honest
technical situation so you know exactly what you're getting.

Android's official `BiometricPrompt` API **deliberately hides which sensor is
used**. An app is allowed to request a *strong* biometric (Class 3), but it
cannot say "use the fingerprint sensor specifically" or "use the face sensor
specifically." Only Google's own system UI controls that. There is no supported
API, on any current Android version, that lets a third-party app force
fingerprint-then-face as two distinct, sensor-specific steps. Any app claiming to
do this is either using a private/unofficial path or is misdescribing what it
does.

**What this app does instead — the closest robust equivalent:**

1. **App unlock** — one strong-biometric check to open the vault.
2. **Per-password reveal** — *two* separate strong-biometric confirmations in a
   row (`Step 1 of 2`, then `Step 2 of 2`). The second step is also what releases
   the encryption key and decrypts the secret.
3. The password ciphertext is bound to an Android Keystore key that requires a
   **fresh biometric for every single decryption** — so even with full device
   access, the secrets can't be read without your live biometric.

If you enroll **both** a fingerprint and a face on the phone, the system will let
you satisfy each step with either one. In practice you can do fingerprint for
step 1 and face for step 2 — you just can't have the *app* hard-enforce that
specific order, because the OS won't expose it.

### Want a guaranteed-distinct second factor?

If you want the second step to be provably different from the first, the one
thing Android *does* let you enforce is **device credential** (PIN / pattern /
password) as a separate factor. To make Step 2 a PIN instead of a second
biometric, change the Step 2 call in `MainActivity.kt` to use
`DEVICE_CREDENTIAL` (see "Customizing" below). That combination —
biometric + PIN — is true two-factor and is OS-enforceable.

---

## Building the APK

You cannot build an APK from this text alone; you need Android Studio (the build
requires the Android SDK). Steps:

1. Install **Android Studio** (Hedgehog or newer).
2. `File → Open` and select the `PasswordVault` folder.
3. Let Gradle sync. It will download the Android SDK 34 and the listed
   dependencies automatically.
4. Plug in your phone with USB debugging on (or use an emulator that has a
   biometric enrolled), then press **Run** (the green ▶). Android Studio builds
   and installs the app.
5. To get a shareable file: `Build → Build Bundle(s) / APK(s) → Build APK(s)`.
   The debug APK lands in `app/build/outputs/apk/debug/app-debug.apk`. For a
   version you can keep long-term, create a signed release build via
   `Build → Generate Signed Bundle / APK`.

**Before first run:** enroll at least one fingerprint and (ideally) one face in
your phone's Settings, or the unlock button stays disabled.

---

## Project layout

```
PasswordVault/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
└── app/
    ├── build.gradle.kts
    └── src/main/
        ├── AndroidManifest.xml
        └── java/com/example/passwordvault/
            ├── CryptoManager.kt          # Keystore AES-GCM, auth-per-use
            ├── BiometricAuthenticator.kt # BiometricPrompt wrapper
            ├── VaultStore.kt             # encrypted JSON persistence
            └── MainActivity.kt           # Compose UI + unlock/add/reveal logic
```

---

## Security design

- **AES-256-GCM** encryption; the key lives in the **Android Keystore** (TEE or
  StrongBox secure hardware) and never enters app memory.
- `setUserAuthenticationRequired(true)` with a **0-second validity window**:
  every encrypt and every decrypt demands a fresh biometric. There is no
  "unlocked for 30 seconds" gap.
- `setInvalidatedByBiometricEnrollment(true)`: the key is **destroyed if someone
  enrolls a new fingerprint/face**, so an attacker can't add their own finger and
  read your data. (Note: this also means your saved entries become unreadable if
  *you* add/remove a biometric — that's the intended security trade-off.)
- `FLAG_SECURE`: blocks screenshots, screen recording, and the Recents preview.
- `allowBackup=false`: the encrypted store is excluded from cloud/USB backups.
- Only the **label** of each entry is stored in plaintext (so the list renders
  without auth); the actual secret is always ciphertext.

### Honest limitations

- Data is stored in app-private storage. The encryption protects the *secret*,
  but on a rooted device an attacker could still see your labels and the
  ciphertext blobs (which remain undecryptable without your biometric).
- This is a personal, single-device tool. It has no sync, no master-password
  recovery, and no export. If you wipe the app or change your enrolled
  biometrics, stored passwords are gone. For anything mission-critical, keep a
  separate backup.
- It has not been independently security-audited. It's a solid personal build,
  not a replacement for a mature, audited manager if you store high-value
  credentials.

---

## Customizing

**Make adding a password also two-step:** in `MainActivity.kt`, the `onAdd`
handler currently uses one biometric. Wrap it the same way `onReveal` is wrapped
(a plain `auth.authenticate {...}` around the existing crypto call).

**Make Step 2 a PIN/pattern (true second factor):** add a method to
`BiometricAuthenticator` that builds the prompt with
`.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)`
and **removes** `setNegativeButtonText` (device-credential prompts can't have a
negative button). Call that for Step 2 instead of the biometric-only method.

**Change the app name / package:** rename `applicationId` and `namespace` in
`app/build.gradle.kts`, the `package` lines in the Kotlin files, and the
`android:label` in the manifest.
