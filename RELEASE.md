# Upload preparation

Do not label a candidate stable solely because it compiles. Review the current results in `STABILITY.md` and the archived reports under `build/release-checks/`.

## Listing fields

| Field | Candidate value |
| --- | --- |
| Name | Working name: Autowalk. A distinct public name is needed; this name is already in use on both platforms. |
| Summary | Walk to map destinations or saved places, with automatic food and boat handling and an optional cinematic camera. |
| Version | 0.1.0 |
| Release channel | Alpha until the remaining blockers are resolved |
| Game | Minecraft Java Edition |
| Minecraft version | 1.21.1 only |
| Loader | NeoForge |
| Java | 21 |
| Environment | Client required; server unsupported/unnecessary |
| License | MIT |
| Suggested categories | Utility / transportation, using the platform's available categories |
| Description | Adapt README.md for the project page, preserving installation details and limitations |
| Changelog | CHANGELOG.md |
| Primary download | `build/libs/autowalk-0.1.0.jar` |

## Dependencies

- **Optional/recommended:** Baritone **api NeoForge 1.11.3** (`baritone-api-neoforge-1.11.3.jar`: full Baritone, only its internals obfuscated). Link the [official release](https://github.com/cabaletta/baritone/releases/tag/v1.11.3). Do not mark an arbitrary similarly named project as the dependency. Verify the platform's actual file exposes `baritone.api`; the obfuscated standalone build does not.
- **Optional:** Xaero's World Map, tested integration version 1.47.0 for NeoForge 1.21.1.
- **Optional:** JourneyMap, tested integration version 1.21.1-6.0.9 for NeoForge.
- Upload only Autowalk's jar. Development dependency jars, game files, logs, test worlds, and the gametest classes are excluded.

## Candidate and gallery assets

The built jar is `build/libs/autowalk-0.1.0.jar`; its SHA-256 checksum is beside it. `STABILITY.md` records the test scope and four remaining zero-damage failures. This is an alpha candidate, not a stable-release sign-off.

Unchanged in-game screenshots are prepared under `build/release-assets/`: `places.png`, `travel-settings.png`, `journeymap-menu.png`, and `cinematic-ice.png`. These are actual captures, not generative images. Review them before adding them to a listing. They do not replace the human-made icon still needed for publication.

## Remaining publisher inputs

- Choose a distinct project name: [Autowalk on CurseForge](https://www.curseforge.com/minecraft/mc-mods/autowalk) and [AutoWalk on Modrinth](https://modrinth.com/mod/autowalk) already exist and are separate projects. The internal mod ID and filenames have been retained during preparation; the public name has not been changed without the author's choice.
- Supply the public source repository and an issue tracker URL. No public URL has been invented in the metadata.
- Supply an original, human-made project icon. CurseForge's submission guide asks for a square PNG of at least 400×400 pixels. Use actual in-game screenshots for the gallery.
- Review the description and screenshots, select dependencies, and confirm the release channel after reading the stability results.
- The author confirmed that the mod was mostly generated through prompting and testing. Under Modrinth's current policy, that makes a public listing ineligible on the stated development history; an honestly disclosed unlisted project may be possible. This pass also used AI for code changes, regression checks, and release documentation. Do not treat technical readiness or disclosure alone as approval for public Modrinth publication.

## Platform requirements checked 2026-10-25

- [CurseForge: creating and submitting a project](https://support.curseforge.com/support/solutions/articles/9000197241-creating-and-submitting-a-project) describes project metadata, license, file versions, release channels, and related projects. Its [submission tips](https://support.curseforge.com/support/solutions/articles/9000199552-project-submission-guide-and-tips) describe the icon and project-page requirements.
- [Modrinth: additional files](https://support.modrinth.com/en/articles/8793363-additional-files) says the normal version upload should contain the primary distributable; different game or loader variants should be separate versions.
- [Modrinth: disclosure and usage of AI](https://support.modrinth.com/en/articles/16551575-disclosure-and-usage-of-ai) requires disclosure when substantial code or page content relies on generative AI, disallows AI-generated page images, and restricts public listing of projects created almost entirely through prompting and testing. Disclosure alone does not establish eligibility; review the actual authorship and, if needed, ask Modrinth moderation about an unlisted project.

No project has been created or uploaded by this preparation pass.
