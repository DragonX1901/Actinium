# Changelog

## 0.5.1-alpha

**Fixed**
- Crash on startup with Create Aeronautics, and any other mod that uses Veil, on AMD graphics cards (#1)
- A mod calling an OpenGL function the graphics driver doesn't have no longer closes the game; the call is ignored and named in the log

## 0.5.0-alpha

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

## 0.4.0-alpha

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
