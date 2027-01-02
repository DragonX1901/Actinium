# Changelog

## 0.1.15-alpha

**Fixed**
- Televisions and projectors of Vista show the live camera feed instead of staying black, the right way up and without the inside of your own head in it (#12, thanks jamez-an)
- The game could crash near a physics object of Sable when Immersive Portals was installed too (#11, thanks jamez-an)
- Shaders of mods that use the position of a pixel on the screen no longer draw upside down (#12, thanks jamez-an)
- Mods that draw with OpenGL into an image of their own kept getting the back sides of their shapes drawn too, because the setting that hides them was lost. It now stays on like in OpenGL, which looks right and is less work for the graphics card

## 0.1.14-alpha

Actinium is still young, so its versions are now numbered 0.1.x. Older versions were renumbered too, the files are the same. The game still shows the old number for those.

**Mods**
- Tested with a pack of 176 mod files at once, and with a pack of 52 mods that runs Fabric mods through Sinytra Connector. Both load, open a world and draw without Vulkan errors
- Block models of Fabric mods that use the Fabric rendering API show in the world when Forgified Fabric API is installed
- Mods can hook into the same places of the game as Actinium. More than 40 hooks that only one mod could use at a time now stack
- More of OpenGL works for mods that call it directly: sampler objects, sizes and mapping of buffers, questions about textures and framebuffers, front face direction, and shader outputs bound to a slot by name

**Faster**
- Terrain is lighter on the graphics card. The far sides of plants and other diagonal faces, and the undersides of water, ice and glass, are no longer sent to it when you can't see them. That is about 10 to 18% fewer triangles at render distance 32 and 3 to 11% less graphics card time per frame on an RTX 3050 Ti laptop, with exactly the same picture
- The lists of what to draw need 45 MB less memory at render distance 32
- Finding the visible chunks skips the empty sky above everything that can be seen. At render distance 32 it looks at about a third of the chunk sections it did before, and turning the camera takes about 11% less work per frame, with the same chunks drawn
- Chunk sections that are only air no longer wait for a builder thread. That is about 80% fewer build jobs when joining a world or flying at render distance 32

**Fixed**
- Some mods draw items or textures into an image of their own first, like the icon of Advancement Plaques. That landed on the whole screen, and now goes where it belongs
- Images that a mod drew itself and then showed with one of the game's own shaders were upside down
- Immersive Portals: terrain is drawn in every dimension, and memory no longer fills up with buffers nobody uses. Seeing through a portal is not supported yet (#10, thanks jamez-an)
- Lights of Veil, which Create Aeronautics uses, are drawn instead of crashing the game, and Create's shafts and cogwheels stay solid under them (#8, #9, thanks jamez-an)
- The game could hang while loading when two mods set up their render types at the same moment (#5, thanks jamez-an)
- Images that FancyMenu smooths, such as a menu logo, were missing or upside down (#6, thanks jamez-an)
- Blocks placed or removed on a physics object of Sable show at once (#7, thanks jamez-an)
- Graphics memory of chunk sections was not given back when their last block of a kind was removed, or when chunks at the edge of the view were reused. Building and clearing the same spot 8 times left 36 MB behind. In rare cases the memory of a wrong section could be freed, which would show as broken terrain

## 0.1.13-alpha

**Faster**
- Dropped, framed and held items take less work to draw. The check for faces that point away is now a single comparison, and sorting reads the finished vertices directly. With 300 mobs and 800 dropped items in view at render distance 32, fps went from 92 to 102 and the slowest 1% from 52 to 64 on an RTX 3050 Ti laptop

**Fixed**
- In the optional renderer mode (`-Dactinium.renderer=true`) the game crashed as soon as an item was drawn. This came in with 0.1.12-alpha, normal mode was never affected

## 0.1.12-alpha

**Added**
- The video settings have a "Mods" page that opens the settings of your other mods. Mods without a settings screen of their own are listed too, as long as they use NeoForge's config files (#2)

**Faster**
- Many dropped items in one place cost far less. Items, mobs and everything else that moves now only check collisions with things that can block them, like boats and shulkers, instead of with every entity nearby. With 1,500 items on the ground, a server tick went from about 19 to 5 ms, and the game's work per frame from about 34 to 15 ms. With Lithium installed its own version of this is used
- Signs, name tags and other text are written and sorted faster. With 700 signs in view, the work per frame went from about 8.5 to 5.8 ms
- Chests, signs, banners, beds and shulker boxes use the same fast model code as mobs. About a fifth less work per frame in a room full of them
- Faces of dropped, framed and held items that point away from you are skipped before they are written and sorted, instead of leaving that to the graphics card. With 300 mobs and 800 dropped items in view at render distance 32, this alone went from 82 to 95 fps on an RTX 3050 Ti laptop
- The graphics card's frame time is only measured while F3 is open
- Smoother flying into new chunks. Unpacking, lighting, building and uploading chunks now share one time limit per frame, where before each had its own and together they could fill a whole extra frame. At render distance 16 the slowest 1% of frames went from about 10 to 7 ms of work
- Finding the visible chunks takes about 20 to 30% less time, which matters most at high render distances
- Biomes for chunk building are read on the builder threads instead of the main thread

**Fixed**
- An error while building one chunk, for example from a block of another mod, stopped a builder thread for good, until no chunks appeared anymore. Now only that chunk section is skipped and the error is in the log
- With many items or other see-through things in view, part of them went missing. Batches of more than 65,536 vertices were drawn with vertex numbers that were cut off
- Item models with their own colors, light or shading baked in, which some mods use, had wrong colors and no glow
- With Sodium or Iris installed the game crashed with an error that didn't say why. It now shows a screen that tells you to remove them

**Changed**
- The license now allows changing Actinium for yourself and sharing that jar privately with friends, as long as it's marked as unofficial. Publishing or selling modified versions is still not allowed
- The hooks for the separate Actinium Shaders add-on are gone for now, so Sodium and Iris can't be installed next to Actinium

## 0.1.11-alpha

**Fixed**
- Things drawn with a shader that was made for a different vertex layout now show up. Actinium skipped them without a word, OpenGL draws them. This brings back the light rays of the Visual Effects+ pack (#3)
- A mod that changes the current view matrix directly now also moves translucent entities drawn right after it

## 0.1.10-alpha

**Faster**
- Moving particles takes less than half the processor time. Particles with nothing but air around them skip the search for blocks in their way, and particles that end together are removed in one pass. With 16,000 smoke particles in the air, a tick went from about 6 to 1.5 ms, or from about 4 to 1.7 ms with Lithium installed
- After a light change the game copies only the light that changed, instead of a list of all light in the loaded world. The longer your render distance, the more this saves. The light map comes from Uranium, see NOTICE

**Changed**
- Actinium's own code is no longer MIT but all rights reserved. Playing with it and adding the jar to modpacks stays allowed. The parts from VulkanMod and Uranium stay LGPL-3.0, and versions up to 0.1.9-alpha (first published as 0.5.5-alpha) stay MIT

## 0.1.9-alpha

**Fixed**
- Resource packs that change the sky, the sun and moon or the clouds through a mod now show up. The Visual Effects+ pack with Polytone draws its haze, clouds and sun glare like on OpenGL (#3)
- Values that a mod sets on a shader right before drawing now also reach the sky, the stars and everything else drawn from a vertex buffer
- Mods can copy color and depth from and to the main screen, and set a viewport on it that doesn't cover the whole screen
- More hooks from other mods keep working. A hook is only removed when the call it waits for is really gone
- After the window was rebuilt, for example by a resize, the game could take its own screen image for a deleted one on some graphics cards. That filled the log with "Skipped an image barrier" warnings

**Known limits**
- The game's own block shaders are still used for terrain, so a pack that recolors blocks through a terrain shader has no effect there

## 0.1.8-alpha

**Fixed**
- The game crashed while loading with Polytone (#3)
- With Polytone, text and item icons were drawn with the wrong texture. Binding a texture just to change its settings no longer replaces the one Minecraft is about to draw with, which could affect other mods too
- Mods can use texture units up to 79. Before, anything above 11 was ignored and filled the log with warnings

## 0.1.7-alpha

**Faster**
- Mods with post effects no longer make the game wait for the graphics card in the middle of a frame. With Simple Clouds and the same storm on screen, the graphics card's time per frame went from about 13.6 to 8.3 ms on our test laptop, and the frame rate from 39 to 45 fps
- Particles take about a third less processor time. They are written straight into one batch that shares the camera angle, and each one looks up its light once per tick instead of every frame. With 32,000 particles on screen, preparing them went from about 3.8 to 2.6 ms per frame
- Reading back a buffer that a compute shader filled in an earlier frame only waits for that frame, not for the current one

**Fixed**
- Particles near the edge of a chunk section could disappear at negative coordinates
- Particles from mods that use their own vertex layout or draw their own quad are no longer forced through the vanilla layout

## 0.1.6-alpha

**Create and Flywheel**
- Flywheel now runs on Vulkan, so Create draws its gears, shafts, belts and contraptions in batches instead of one by one. With 4,000 spinning shafts on screen this went from about 37 to 52 fps on our test laptop
- To go back to the old way, set `flywheelBackend = false` in `config/actinium-client.toml`

**Simple Clouds**
- Simple Clouds works, with its storm clouds and rain shafts. Before, the game never finished loading with it (#2)
- Other mods can replace the clouds; vanilla clouds are no longer drawn on top of theirs

**Mod support**
- Tested with a 31-mod pack including Create, Create Aeronautics, Cobblemon, Aether, JourneyMap, Supplementaries and Jade
- Mods can run compute shaders, use storage buffers and write to images from shaders
- Veil's shaders now receive their settings and textures. Veil asks for them in a way Actinium didn't answer, so they were all left at zero
- Mods can blend each colour target differently, which transparency effects need
- Shaders can import files from their own mod
- Post effects and full-screen shaders from mods are no longer upside down
- Textures that mods ask for in float or 16-bit formats keep that format; before, they were squeezed into 8 bits per colour, which broke transparency and HDR effects
- Mods can create and fill buffers and vertex arrays with the newer OpenGL calls that skip binding
- A buffer changed between two draws in the same frame now shows the right data in both
- Block entities that mods hide or replace while a chunk is built are respected

**Faster**
- Meshes that mods draw through OpenGL are prepared once and reused, instead of being repacked for every draw
- Switching a framebuffer between its images no longer rebuilds it, and no longer splits the frame

**Fixed**
- The far plane was infinite, which gave broken depth values in mods that read it. It now matches vanilla
- A texture loaded while a mod was using another texture slot could crash that mod's renderer
- Wrong light or overlay values in some mod shaders on some graphics cards
- The scene could turn upside down for a frame when a mod changed an image halfway through it
- Smaller versions of mod textures were created in a way some graphics cards don't allow
- Clearing a mod's framebuffer could leave the wrong one selected for the next draw

## 0.1.5-alpha

**Fixed**
- Crash on startup with Create Aeronautics, and any other mod that uses Veil, on AMD graphics cards (#1)
- A mod calling an OpenGL function the graphics driver doesn't have no longer closes the game; the call is ignored and named in the log

## 0.1.4-alpha

**Mod support**
- Ships and other moving structures from Sable and Create Aeronautics are now visible, with everything on them
- Other mods' changes to world and entity drawing are kept instead of being removed
- Mods that call OpenGL directly for blending, depth, colour masks, viewports, framebuffers, renderbuffers, screen reads and screen copies now affect the picture; before, those calls were lost
- Added instanced drawing, base vertex and multi-draw calls
- Mods can read back the current blend, depth and viewport state, so code that saves and restores it works
- Shaders that mods load through Veil can be used
- OpenGL features Actinium can't provide are no longer reported as available, so mods pick a fallback

**Fixed**
- Geometry close to the camera could be cut off in shaders loaded by mods
- A mod shader that can't be converted no longer crashes the game when it is used
- Reading or uploading 24-bit depth textures did nothing
- Red and blue were swapped with some graphics drivers

**Known issues**
- Shader packs (Iris) are not supported yet
- Create's moving parts render without Flywheel acceleration
- Veil's lighting and post effects are untested and may not show

## 0.1.3-alpha

**Fixed**
- Crash on startup with Create on Windows (#1)
- Images with one, two or three colour channels were uploaded with wrong colours, or read past the end of their memory
- Reading a smaller mip level of a texture (for example the F3+S texture dump) could corrupt memory
- Wrong handling of some buffer, texture and framebuffer operations used by OpenGL mods
- Pixels uploaded to depth textures were ignored

**Faster**
- Texture and buffer uploads are batched
- Mods' shaders compile on background threads, and compiled shaders are cached on disk, so later launches are quicker

**OpenGL mods**
- Added GPU queries, multisample targets, drawing to mip levels, conditional rendering, transform feedback and more texture copies

**Known issues**
- Shader packs (Iris) are not supported yet
- Create's moving parts render without Flywheel acceleration

## Old version numbers

Versions before 0.1.14-alpha came out under other numbers. Their jars still carry the old one.

| Now | Before |
| --- | --- |
| 0.1.1-alpha | 0.2.0-alpha |
| 0.1.2-alpha | 0.3.0-alpha |
| 0.1.3-alpha | 0.4.0-alpha |
| 0.1.4-alpha | 0.5.0-alpha |
| 0.1.5-alpha | 0.5.1-alpha |
| 0.1.6-alpha | 0.5.2-alpha |
| 0.1.7-alpha | 0.5.3-alpha |
| 0.1.8-alpha | 0.5.4-alpha |
| 0.1.9-alpha | 0.5.5-alpha |
| 0.1.10-alpha | 0.5.6-alpha |
| 0.1.11-alpha | 0.5.7-alpha |
| 0.1.12-alpha | 0.5.8-alpha |
| 0.1.13-alpha | 0.5.9-alpha |
