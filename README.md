<img src="src/main/resources/logo.png" width="96" align="right" alt="Actinium">

# Actinium

Actinium makes Minecraft 1.21.1 render with Vulkan instead of OpenGL. It runs on NeoForge and
needs nothing else installed.

> **Alpha.** Expect bugs. Please report them in [Issues](https://github.com/DragonX1901/Actinium/issues)
> with your `latest.log`.

[Download the latest release](https://github.com/DragonX1901/Actinium/releases)

## Features

- **Vulkan renderer.** The renderer is [VulkanMod](https://github.com/xCollateral/VulkanMod) 0.6.8
  by xCollateral, ported from Fabric to NeoForge and built into this jar.
- **GPU occlusion culling.** Terrain hidden behind hills, walls and caves isn't drawn. On an
  RTX 3050 Ti laptop at render distance 32, about 70% of terrain is skipped and the frame rate
  goes from 67 to about 80 fps.
- **Faster chunk loading.** Full chunk rebuilds take about 20% less time.
- **Smoother chunk loading.** Chunk packets, light updates, rebuild scheduling and uploads are
  spread over several frames instead of landing in one. Flying over new terrain at render
  distance 16 has about 40% fewer frames longer than 4 ms.
- **Faster entity models.** Cube corners are found with additions instead of a full matrix
  multiply, face normals are worked out once per cube, each cube's vertices are written in one
  go, and pose stack entries are reused. With about 300 mobs and Pokémon on screen this gives
  7–12% more frames.
- **Less memory for entity models.** Models are no longer stored twice. Each cube keeps its
  corners, texture coordinates and face directions in small arrays built on first use instead
  of a full copy of vanilla's polygon objects. With Cobblemon this saves about 175 MB of heap,
  and the denser data also renders 5–20% faster in a scene with about 300 mobs.
- **Leaves culling.** Inner leaf faces hidden behind two or more leaves aren't drawn. In a
  birch forest at render distance 16 this cuts leaf triangles by about 40% and GPU frame time
  by about 20%. Trees look the same; turn it off under Optimizations if you want every face.
- **FPS counter.** Optional on-screen frame rate, simple or with min/max, in any corner. Turn it
  on under Video → Interface.
- **Video settings screen.** Every option explains what it does, and nothing changes until you
  press Apply.
- **Mod compatibility.** Mods written for OpenGL keep working. These include mods that call
  OpenGL directly, mods with their own shaders, and mods whose code conflicts with the renderer.

## Requirements

- Minecraft 1.21.1, NeoForge 21.1.248 or newer
- A GPU with Vulkan 1.2 support

Don't install these alongside Actinium (NeoForge refuses to start if they're present):

- VulkanMod or VulkanModNeoForge (already included)
- Sodium, Embeddium
- Iris (shader packs are not supported)

## Tested with

Create, Cobblemon, Sable, Create Aeronautics, ImmediatelyFast, Lithium, FerriteCore,
Xaero's Minimap and World Map (NeoForge), JourneyMap, JEI, Jade, Simple Clouds, Sinytra Connector, Aether,
Supplementaries and others.

## Known limitations

- Veil's post effects run, but its lighting is untested and may not show.
- AsyncParticles falls back to its normal particles; its GPU particles need a kind of shader Actinium
  does not support yet.
- Flywheel uses its instancing backend. Its indirect backend needs OpenGL 4.6 features Actinium
  does not provide.

## Smoother frames

The remaining hitches while chunks load are Java garbage collection pauses of 3 to 10 ms. Adding
`-XX:+UseZGC -XX:+ZGenerational` to the JVM arguments removes most of them: in the fly test,
frames over 8 ms went from 13 to 2. Worlds load a little slower with it.

## Building

```bash
./gradlew build          # produces build/libs/actinium-<version>.jar
./gradlew smokeTest      # checks pixel conversion, bytecode rewriting, shaders and Vulkan
./gradlew runProdClient  # runs the built jar the way a player does, from run-prod/mods
```

To release, add a `## <version>` section to `CHANGELOG.md`, set `mod_version` in
`gradle.properties`, commit, and push a matching `v<version>` tag. The release workflow builds
the jar and publishes it to Modrinth and GitHub.

The build embeds the LWJGL Vulkan, VMA and shaderc jars under `META-INF/jarjar`. Gradle 8.8
needs Java 21 to run; point `JAVA_HOME` at a JDK 21 if your default is newer.

## Documentation

- [`docs/RUNTIME-SETUP.md`](docs/RUNTIME-SETUP.md): how the renderer is set up, and the failures
  hit along the way
- [`docs/GL-LAYER.md`](docs/GL-LAYER.md): what the OpenGL compatibility layer covers and what it
  doesn't

## License

Actinium's own code is all rights reserved: you can play with it, read it and put the unmodified jar
in modpacks. You can also change it for yourself and share that jar privately with friends, marked as
unofficial, but not publish it or reuse the code in other projects. See [`LICENSE`](LICENSE). Versions up to 0.1.9-alpha (first published as 0.5.5-alpha) were
MIT and stay MIT.

The renderer under `src/main/java/net/vulkanmod`, ported from VulkanMod by xCollateral, is
LGPL-3.0, and so are the changes made to it here. The light map under
`src/main/java/net/actinium/perf/uranium` is adapted from Uranium and LGPL-3.0 too. A few Fabric
Rendering API interfaces are Apache-2.0. See [`NOTICE`](NOTICE) and
[`LICENSE-VulkanMod-LGPL-3.0.txt`](LICENSE-VulkanMod-LGPL-3.0.txt). LGPL-3.0 refers to GPL-3.0, so
[that text](LICENSE-GPL-3.0.txt) is included as well. The texts for the Fabric interfaces and for LWJGL
are in [`LICENSE-Apache-2.0.txt`](LICENSE-Apache-2.0.txt) and [`LICENSE-LWJGL.txt`](LICENSE-LWJGL.txt).
