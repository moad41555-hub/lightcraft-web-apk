# LightCraft (unofficial Android APK) — 0.23.0-3

Unofficial Android shell for the open-source **LightCraft 0.23.0** WebAssembly engine
([MIT OR Apache-2.0](app/src/main/assets/web/LICENSE-MIT), [Apache-2.0](app/src/main/assets/web/LICENSE-APACHE)).
The upstream license, notice and OFL font files are bundled unmodified under `app/src/main/assets/web/`.

The engine WASM is used unmodified; the mobile interface is our own HTML/CSS/JS shell
driving the engine through its official command interface (`data-host="page"`).
No Adobe logos, icons, assets or trademarks are used.

- `applicationId`: `com.lightcraft.webapk` (kept for in-place upgrades)
- Signing key: restored in CI from GitHub Secrets; no keystore is committed to this repository.
- Build: `.github/workflows/build-apk.yml` → `gradle assembleRelease`.
