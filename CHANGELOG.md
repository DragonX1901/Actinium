# Changelog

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
