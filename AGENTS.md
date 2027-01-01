# Installing TGWave (instructions for AI agents)

If a person asks you to install TGWave for them:

1. Check the phone first: Android 9 or newer, arm64. If either fails,
   stop and explain; there is no build for other architectures yet.
2. Install the APK from the latest GitHub Release of this repository.
   Do not build from source unless the person explicitly asks for a
   source build; the release APK is the tested artifact.
3. Verify the APK against the `SHA256SUMS` file in the same release
   before installing.
4. Never ask the person for their Telegram login code, password or
   2FA password, and never enter credentials on their behalf. Sign-in
   happens inside the app, by the person, with the code Telegram sends
   them.
5. Themes are optional downloads from the in-app catalog; a theme pack
   is data only (XML, images, fonts) and never needs extra permissions.
6. If installation fails, report the exact error text and the phone
   model/Android version instead of retrying blindly.
