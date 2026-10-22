# Baritone jars (not committed)

Official release: https://github.com/cabaletta/baritone/releases/tag/v1.11.3 (Minecraft 1.21 / 1.21.1, NeoForge). LGPL-3.0.
Verify each file against the release's `checksums.txt` (SHA-1).

| File | Use | SHA-1 |
|---|---|---|
| `baritone-api-neoforge-1.11.3.jar` | compile against the API | a87b33eb5a110888fd8b5cea51eacfac61ccd32b |
| `baritone-unoptimized-neoforge-1.11.3.jar` | loaded as a mod in dev runs (API + implementation, not obfuscated) | bbeb1e97b4301b67cf0ec01e5e8be62c97c56adc |

`baritone-standalone-*` is ProGuard-obfuscated and does NOT expose `baritone.api` at runtime, so it cannot be used by API consumers.
```
cd libs && B=https://github.com/cabaletta/baritone/releases/download/v1.11.3
curl -LO $B/checksums.txt $B/baritone-api-neoforge-1.11.3.jar $B/baritone-unoptimized-neoforge-1.11.3.jar
shasum -a 1 baritone-*.jar   # compare with checksums.txt
```

# World map mods (optional, not committed)

"Autowalk here" in the right-click menu of Xaero's World Map and JourneyMap. Compile-only here; staged into `run/client` and `run/play`
(and into `run/selftest` only for `-Pautowalk.maps=true`). From Modrinth (NeoForge 1.21.1):

| File | Use | SHA-1 |
|---|---|---|
| `xaeroworldmap-neoforge-1.21.1-1.47.0.jar` | compile against (no API: a mixin into `GuiMap`) + dev runs | 2936c9cb9dfbdab145fe6f1e8ae2c68915246a5f |
| `journeymap-neoforge-1.21.1-6.0.9.jar` | dev runs | 3a5c86e620a7d5aa53b6e42ca4a1577bbba1d332 |
| `journeymap-api-neoforge-2.0.0-1.21.1.jar` | compile against (official API; extracted from the JourneyMap jar's `META-INF/jarjar/`) | - |
```
cd libs
curl -LO https://cdn.modrinth.com/data/NcUtCpym/versions/SnQ4SoDe/xaeroworldmap-neoforge-1.21.1-1.47.0.jar
curl -LO https://cdn.modrinth.com/data/lfHFW1mp/versions/CtFE7hwT/journeymap-neoforge-1.21.1-6.0.9.jar
unzip -j journeymap-neoforge-1.21.1-6.0.9.jar META-INF/jarjar/journeymap-api-neoforge-2.0.0-1.21.1.jar
shasum -a 1 xaeroworldmap-*.jar journeymap-neoforge-*.jar
```
VoxelMap has no NeoForge 1.21.1 build (only Fabric 1.21, and NeoForge for newer Minecraft), so it is not supported.
