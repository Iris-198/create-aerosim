# External dependencies

create_aerosim targets Minecraft 1.21.1 and Java 21. The following versions were used in the pinned 1.21.1 pack or its offline classpath. Obtain dependencies from their upstream distributions. The runtime package and source archive contain no dependency JARs.

| Component | Version | Upstream licensing |
| --- | --- | --- |
| Minecraft | 1.21.1 | [Minecraft EULA](https://www.minecraft.net/en-us/eula) |
| NeoForge | 21.1.264 | LGPL-2.1. [Project](https://github.com/neoforged/NeoForge) |
| Create | 6.0.10 | [MIT for code and separate asset terms](https://github.com/Creators-of-Create/Create/blob/mc1.21.1/dev/LICENSE.md) |
| Sable | 2.0.6 | PolyForm Shield License 1.0.0 in the release JAR's `LICENSE.md`. [Project](https://github.com/ryanhcode/sable) |
| Create: Aeronautics | 1.3.2 | Separate code and asset notices in `LICENSE.md` in the upstream distribution. [Project](https://www.curseforge.com/minecraft/mc-mods/create-aeronautics) |
| Create Flight Control (optional) | 0.8.3 | `GPL-3.0-only AND LicenseRef-ARR-Assets` in the upstream JAR's mod metadata. [Project](https://github.com/AceVolca/create-flight-control) |

Resource IDs from dependency namespaces are resolved from the installed mods. The files under the `aeronautics` and `minecraft` namespaces are create_aerosim compatibility definitions. They point to this project's sound or block IDs. The audio credits list every generated sample, and the audio generator requires no recordings.
