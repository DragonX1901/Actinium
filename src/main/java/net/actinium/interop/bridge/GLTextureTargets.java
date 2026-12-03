package net.actinium.interop.bridge;

import java.nio.ByteBuffer;
import net.actinium.interop.GLPixelConverter;
import net.vulkanmod.gl.GlTypedTexture;
import net.vulkanmod.gl.VkGlBuffer;
import net.vulkanmod.gl.VkGlTexture;
import org.lwjgl.system.MemoryUtil;

final class GLTextureTargets {
   private static final int GL_TEXTURE_CUBE_MAP_POSITIVE_X = 0x8515;

   private GLTextureTargets() {
   }

   static boolean handles(int target) {
      return GlTypedTexture.isTyped(target) || GlTypedTexture.isCubeFace(target);
   }

   static boolean isInteger(int internalFormat) {
      int format = GlTypedTexture.vulkanFormat(internalFormat);
      return GlTypedTexture.kindOf(format) != 'f';
   }

   static GlTypedTexture integer2D(int internalFormat) {
      int id = VkGlTexture.getBoundTextureId();
      if (id == 0 || !isInteger(internalFormat)) {
         return null;
      }

      return GlTypedTexture.ensure(GlTypedTexture.GL_TEXTURE_2D, id);
   }

   static GlTypedTexture existing2D() {
      return GlTypedTexture.bound(GlTypedTexture.GL_TEXTURE_2D);
   }

   private static GlTypedTexture bound(int target) {
      return GlTypedTexture.bound(GlTypedTexture.isCubeFace(target) ? GlTypedTexture.GL_TEXTURE_CUBE_MAP : target);
   }

   static void attach(int target, int attachment, int textureTarget, int texture, int level, int layer) {
      GlTypedTexture typed = GlTypedTexture.get(texture);
      if (typed != null && typed.image() != 0L) {
         int resolvedLayer = layer >= 0 || layer == GlTypedTexture.LAYERED ? layer
            : GlTypedTexture.isCubeFace(textureTarget) ? textureTarget - GL_TEXTURE_CUBE_MAP_POSITIVE_X : 0;
         com.mojang.blaze3d.platform.GlStateManager._glFramebufferTexture2D(target, attachment, GlTypedTexture.GL_TEXTURE_2D,
            typed.attachmentTexture(level, resolvedLayer), 0);
         return;
      }

      if (texture != 0) {
         com.mojang.blaze3d.platform.GlStateManager._glFramebufferTexture2D(target, attachment, GlTypedTexture.GL_TEXTURE_2D, texture, level);
      }
   }

   static int[] readBuffers(int count, long buffers) {
      int[] values = new int[Math.max(0, count)];
      for (int i = 0; i < values.length; i++) {
         values[i] = org.lwjgl.system.MemoryUtil.memGetInt(buffers + 4L * i);
      }
      return values;
   }

   static void drawBuffers(int count, long buffers) {
      net.vulkanmod.gl.VkGlFramebuffer.drawBuffers(readBuffers(count, buffers));
   }

   static void drawBuffer(int buffer) {
      if (buffer == 0 || buffer >= 0x8CE0 && buffer <= 0x8CE7) {
         net.vulkanmod.gl.VkGlFramebuffer.drawBuffers(buffer == 0 ? new int[0] : new int[]{buffer});
      }
   }

   static void bind(int target, int name) {
      GlTypedTexture.bind(target, name);
   }

   static void texImage1D(int target, int level, int internalFormat, int width, int format, int type, long pixels) {
      GlTypedTexture texture = bound(target);
      if (texture != null) {
         texture.specify(level, internalFormat, width, 1, 1, 1);
         upload(texture, level, 0, 0, 0, width, 1, 1, format, type, pixels);
      }
   }

   static void texSubImage1D(int target, int level, int x, int width, int format, int type, long pixels) {
      GlTypedTexture texture = bound(target);
      if (texture != null) {
         upload(texture, level, x, 0, 0, width, 1, 1, format, type, pixels);
      }
   }

   static void texImage2D(GlTypedTexture texture, int target, int level, int internalFormat, int width, int height, int format, int type, long pixels) {
      if (GlTypedTexture.isCubeFace(target)) {
         texture.specify(level, internalFormat, width, height, 1, 6);
         upload(texture, level, 0, 0, target - GL_TEXTURE_CUBE_MAP_POSITIVE_X, width, height, 1, format, type, pixels);
      } else if (target == GlTypedTexture.GL_TEXTURE_1D_ARRAY) {
         texture.specify(level, internalFormat, width, 1, 1, height);
         upload(texture, level, 0, 0, 0, width, height, 1, format, type, pixels);
      } else {
         texture.specify(level, internalFormat, width, height, 1, 1);
         upload(texture, level, 0, 0, 0, width, height, 1, format, type, pixels);
      }
   }

   static void texImage2D(int target, int level, int internalFormat, int width, int height, int format, int type, long pixels) {
      GlTypedTexture texture = bound(target);
      if (texture != null) {
         texImage2D(texture, target, level, internalFormat, width, height, format, type, pixels);
      }
   }

   static void texSubImage2D(GlTypedTexture texture, int target, int level, int x, int y, int width, int height, int format, int type, long pixels) {
      int layer = GlTypedTexture.isCubeFace(target) ? target - GL_TEXTURE_CUBE_MAP_POSITIVE_X : 0;
      upload(texture, level, x, y, layer, width, height, 1, format, type, pixels);
   }

   static void texSubImage2D(int target, int level, int x, int y, int width, int height, int format, int type, long pixels) {
      GlTypedTexture texture = bound(target);
      if (texture != null) {
         texSubImage2D(texture, target, level, x, y, width, height, format, type, pixels);
      }
   }

   static void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int format, int type, long pixels) {
      GlTypedTexture texture = bound(target);
      if (texture == null) {
         return;
      }

      if (target == GlTypedTexture.GL_TEXTURE_3D) {
         texture.specify(level, internalFormat, width, height, depth, 1);
      } else {
         texture.specify(level, internalFormat, width, height, 1, depth);
      }
      upload(texture, level, 0, 0, 0, width, height, depth, format, type, pixels);
   }

   static void texSubImage3D(int target, int level, int x, int y, int z, int width, int height, int depth, int format, int type, long pixels) {
      GlTypedTexture texture = bound(target);
      if (texture != null) {
         upload(texture, level, x, y, z, width, height, depth, format, type, pixels);
      }
   }

   static void texStorage(int target, int levels, int internalFormat, int width, int height, int depth) {
      GlTypedTexture texture = bound(target);
      if (texture == null) {
         return;
      }

      switch (target) {
         case GlTypedTexture.GL_TEXTURE_3D -> texture.storage(levels, internalFormat, width, height, depth, 1, 1);
         case GlTypedTexture.GL_TEXTURE_CUBE_MAP -> texture.storage(levels, internalFormat, width, height, 1, 6, 1);
         case GlTypedTexture.GL_TEXTURE_1D_ARRAY -> texture.storage(levels, internalFormat, width, 1, 1, height, 1);
         default -> texture.storage(levels, internalFormat, width, height, 1, depth, 1);
      }
   }

   static void texStorageMultisample(int target, int samples, int internalFormat, int width, int height, int depth) {
      GlTypedTexture texture = bound(target);
      if (texture != null) {
         texture.storage(1, internalFormat, width, height, 1, Math.max(1, depth), sampleCount(samples));
      }
   }

   private static int sampleCount(int samples) {
      int count = 1;
      while (count < samples && count < 8) {
         count <<= 1;
      }
      return count;
   }

   static void texBuffer(int internalFormat, int buffer, long offset, long size) {
      GlTypedTexture texture = GlTypedTexture.bound(GlTypedTexture.GL_TEXTURE_BUFFER);
      if (texture != null) {
         texture.texBuffer(internalFormat, buffer, offset, size);
      }
   }

   static void parameter(int target, int name, int value) {
      GlTypedTexture texture = target == GlTypedTexture.GL_TEXTURE_2D ? existing2D() : bound(target);
      if (texture != null) {
         texture.parameter(name, value);
      }
   }

   static void generateMipmap(int target) {
      GlTypedTexture texture = target == GlTypedTexture.GL_TEXTURE_2D ? existing2D() : bound(target);
      if (texture != null) {
         texture.generateMipmaps();
      }
   }

   private static void upload(GlTypedTexture texture, int level, int x, int y, int z, int width, int height, int depth,
                              int format, int type, long pixels) {
      if (width <= 0 || height <= 0 || depth <= 0) {
         return;
      }

      VkGlBuffer unpack = VkGlBuffer.getPixelUnpackBufferBound();
      long source = unpack != null ? unpack.address() + pixels : pixels;
      if (source == 0L) {
         return;
      }

      int pixel = GLPixelConverter.bytesPerPixel(format, type);
      int stride = GLPixelConverter.rowStride(width, format, type);
      int start = GLPixelConverter.startOffset(width, format, type);
      int row = width * pixel;
      ByteBuffer packed = MemoryUtil.memAlloc(row * height * depth);
      try {
         long dst = MemoryUtil.memAddress(packed);
         for (int slice = 0; slice < depth; slice++) {
            for (int r = 0; r < height; r++) {
               MemoryUtil.memCopy(source + start + ((long)slice * height + r) * stride, dst + ((long)slice * height + r) * row, row);
            }
         }
         texture.upload(level, x, y, z, width, height, depth, format, type, packed);
      } finally {
         MemoryUtil.memFree(packed);
      }
   }
}
