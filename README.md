# LightCraft Web APK (unofficial) — v0.23.0

غلاف أندرويد **غير رسمي** لنسخة الويب الرسمية من [LightCraft 0.23.0](https://github.com/storytold/lightcraft)
(مبنية بـ WebAssembly / WebGL2). LightCraft مجاني ومفتوح المصدر برخصة `MIT OR Apache-2.0`.

No native Android APK is published by the upstream project; this repo packages the official
`lightcraft-web-0.23.0.zip` bundle inside an Android WebView app served from a secure local origin
(`https://appassets.androidplatform.net`) so OPFS, Web Workers, WebGL2, file import and export work.

## Download
Open the **Releases** tab and download `lightcraft-web-0.23.0.apk`, then install it on your Android
phone (allow "Install unknown apps" for your browser/file manager).

## Build it yourself
Push to `main` (or run the workflow manually); GitHub Actions builds the APK with JDK 17, Android SDK 35
and Gradle 8.9, then publishes it to Releases automatically.

## Notes
- This is a WebView wrapper, not a native Rust port of LightCraft.
- Library data is stored inside the app's browser storage (OPFS / IndexedDB); use **File ▸ Back Up Library…** regularly.
- Included upstream license files: `app/src/main/assets/web/LICENSE-MIT`, `LICENSE-APACHE`, `NOTICE`, `OFL-*.txt`.
