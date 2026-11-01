# Baritone jars (not committed)

Official release: https://github.com/cabaletta/baritone/releases/tag/v1.11.3 (Minecraft 1.21 / 1.21.1, NeoForge). LGPL-3.0.
Verify each file against the release's `checksums.txt` (SHA-1).

| File | What it is | Use here | SHA-1 |
|---|---|---|---|
| `baritone-api-neoforge-1.11.3.jar` | full Baritone, obfuscated EXCEPT `baritone.api` (Baritone: "if another one of your mods has a Baritone integration, you want the api jar") | **what players install**; compile against it; staged into dev runs by default | a87b33eb5a110888fd8b5cea51eacfac61ccd32b |
| `baritone-unoptimized-neoforge-1.11.3.jar` | full Baritone, nothing obfuscated | compile-only for `BaritoneWaterFallMixin`; `-Pautowalk.baritoneJar=unoptimized` for readable stack traces | bbeb1e97b4301b67cf0ec01e5e8be62c97c56adc |
| `baritone-standalone-neoforge-1.11.3.jar` | everything obfuscated, `baritone.api` included (no `BaritoneAPI` class) | optional, only to test that the mod falls back to its own planner and says which jar to install (`-Pautowalk.baritoneJar=standalone`) | 7a471ff3896f67509fb2cf60ed0771a659d9c83f |

Which Baritone jar the dev clients install: `-Pautowalk.baritoneJar=api|unoptimized|standalone|none` (`BARITONE_JAR=` for `verify.sh`), default `api`.
The api jar's obfuscated names that the mod relies on (1.11.3 only, the build is deterministic) are listed in `compat/BaritoneWaterFall`.
```
cd libs && B=https://github.com/cabaletta/baritone/releases/download/v1.11.3
curl -LO $B/checksums.txt -LO $B/baritone-api-neoforge-1.11.3.jar -LO $B/baritone-unoptimized-neoforge-1.11.3.jar
curl -LO $B/baritone-standalone-neoforge-1.11.3.jar   # optional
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
