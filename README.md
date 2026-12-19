# Location Alarm (Android)

Pick a destination on the map, set a radius, start the alarm. It tracks with GPS in a foreground
service (works offline) and rings when you are within the radius.

## Build the APK on GitHub
1. Create a new GitHub repo and upload ALL files of this project (keep the `.github` folder).
2. Open the **Actions** tab -> **Build APK** runs automatically (or click *Run workflow*).
3. When it turns green, open the run -> **Artifacts** -> download `LocationAlarm-apk` -> unzip -> `app-debug.apk`.
4. Copy to the phone and install (allow "install unknown apps").

The APK is signed with the fixed key `app/stable.keystore`, so new builds install over the old one.

## Google Play release
See `PLAY_STORE_GUIDE.md` (included in the delivery zip). The workflow builds a signed `.aab`
when the repository secrets `UPLOAD_KEYSTORE_BASE64`, `UPLOAD_KEYSTORE_PASSWORD`, `UPLOAD_KEY_ALIAS`
and `UPLOAD_KEY_PASSWORD` are set. The privacy policy page is in `docs/index.html` (enable GitHub Pages from `/docs`).
