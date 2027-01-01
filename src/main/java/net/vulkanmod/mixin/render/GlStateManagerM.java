package net.vulkanmod.mixin.render;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.List;
import net.vulkanmod.gl.GlProgramConverter;
import net.vulkanmod.gl.VkGlBuffer;
import net.vulkanmod.gl.VkGlFramebuffer;
import net.vulkanmod.gl.VkGlProgram;
import net.vulkanmod.gl.VkGlRenderbuffer;
import net.vulkanmod.gl.VkGlShader;
import net.vulkanmod.gl.VkGlTexture;
import net.vulkanmod.gl.VkGlVertexArray;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.VRenderSystem;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(GlStateManager.class)
public class GlStateManagerM {
   @Overwrite(remap = false)
   public static void _bindTexture(int i) {
      VkGlTexture.bindTexture(i);
   }

   @Overwrite(remap = false)
   public static void _disableBlend() {
      RenderSystem.assertOnRenderThread();
      GlStateManager.BLEND.mode.enabled = false;
      VRenderSystem.disableBlend();
   }

   @Overwrite(remap = false)
   public static void _enableBlend() {
      RenderSystem.assertOnRenderThread();
      GlStateManager.BLEND.mode.enabled = true;
      VRenderSystem.enableBlend();
   }

   @Overwrite(remap = false)
   public static void _blendFunc(int i, int j) {
      RenderSystem.assertOnRenderThread();
      GlStateManager.BLEND.srcRgb = i;
      GlStateManager.BLEND.dstRgb = j;
      GlStateManager.BLEND.srcAlpha = i;
      GlStateManager.BLEND.dstAlpha = j;
      VRenderSystem.blendFunc(i, j);
   }

   @Overwrite(remap = false)
   public static void _blendFuncSeparate(int i, int j, int k, int l) {
      RenderSystem.assertOnRenderThread();
      GlStateManager.BLEND.srcRgb = i;
      GlStateManager.BLEND.dstRgb = j;
      GlStateManager.BLEND.srcAlpha = k;
      GlStateManager.BLEND.dstAlpha = l;
      VRenderSystem.blendFuncSeparate(i, j, k, l);
   }

   @Overwrite(remap = false)
   public static void _blendEquation(int i) {
      RenderSystem.assertOnRenderThread();
      VRenderSystem.blendOp(i);
   }

   @Overwrite(remap = false)
   public static void _disableScissorTest() {
      Renderer.resetScissor();
   }

   @Overwrite(remap = false)
   public static void _enableScissorTest() {
   }

   @Overwrite(remap = false)
   public static void _enableCull() {
      VRenderSystem.enableCull();
   }

   @Overwrite(remap = false)
   public static void _disableCull() {
      VRenderSystem.disableCull();
   }

   @WrapOperation(method = "_viewport", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL11;glViewport(IIII)V"), remap = false)
   private static void _viewport(int x, int y, int width, int height, Operation<Void> original) {
      VkGlFramebuffer.viewportChanged(height);
      Renderer.setViewport(x, y, width, height);
   }

   @Overwrite(remap = false)
   public static void _scissorBox(int x, int y, int width, int height) {
      Renderer.setScissor(x, y, width, height);
   }

   @Overwrite(remap = false)
   public static int _getError() {
      return 0;
   }

   @Overwrite(remap = false)
   public static void _texImage2D(
      int target, int level, int internalFormat, int width, int height, int border, int format, int type, @Nullable IntBuffer pixels
   ) {
      RenderSystem.assertOnRenderThread();
      VkGlTexture.texImage2D(target, level, internalFormat, width, height, border, format, type, pixels != null ? MemoryUtil.memByteBuffer(pixels) : null);
   }

   @Overwrite(remap = false)
   public static void _texSubImage2D(int target, int level, int offsetX, int offsetY, int width, int height, int format, int type, long pixels) {
      RenderSystem.assertOnRenderThread();
      VkGlTexture.texSubImage2D(target, level, offsetX, offsetY, width, height, format, type, pixels);
   }

   @Overwrite(remap = false)
   public static void _activeTexture(int i) {
      VkGlTexture.activeTexture(i);
   }

   @Overwrite(remap = false)
   public static void _texParameter(int i, int j, int k) {
      VkGlTexture.texParameteri(i, j, k);
   }

   @Overwrite(remap = false)
   public static void _texParameter(int i, int j, float k) {
   }

   @Overwrite(remap = false)
   public static int _getTexLevelParameter(int i, int j, int k) {
      return VkGlTexture.getTexLevelParameter(i, j, k);
   }

   @Overwrite(remap = false)
   public static void _pixelStore(int pname, int param) {
      RenderSystem.assertOnRenderThread();
      VkGlTexture.pixelStoreI(pname, param);
   }

   @Overwrite(remap = false)
   public static int _genTexture() {
      RenderSystem.assertOnRenderThread();
      return VkGlTexture.genTextureId();
   }

   @Overwrite(remap = false)
   public static void _deleteTexture(int i) {
      RenderSystem.assertOnRenderThread();
      VkGlTexture.glDeleteTextures(i);
   }

   @Overwrite(remap = false)
   public static void _colorMask(boolean red, boolean green, boolean blue, boolean alpha) {
      RenderSystem.assertOnRenderThread();
      VRenderSystem.colorMask(red, green, blue, alpha);
   }

   @Overwrite(remap = false)
   public static void _polygonMode(int face, int mode) {
      RenderSystem.assertOnRenderThread();
      VRenderSystem.setPolygonModeGL(mode);
   }

   @Overwrite(remap = false)
   public static void _enablePolygonOffset() {
      RenderSystem.assertOnRenderThread();
      VRenderSystem.enablePolygonOffset();
   }

   @Overwrite(remap = false)
   public static void _disablePolygonOffset() {
      RenderSystem.assertOnRenderThread();
      VRenderSystem.disablePolygonOffset();
   }

   @Overwrite(remap = false)
   public static void _polygonOffset(float f, float g) {
      RenderSystem.assertOnRenderThread();
      VRenderSystem.polygonOffset(f, g);
   }

   @Overwrite(remap = false)
   public static void _enableColorLogicOp() {
      RenderSystem.assertOnRenderThread();
      VRenderSystem.enableColorLogicOp();
   }

   @Overwrite(remap = false)
   public static void _disableColorLogicOp() {
      RenderSystem.assertOnRenderThread();
      VRenderSystem.disableColorLogicOp();
   }

   @Overwrite(remap = false)
   public static void _logicOp(int i) {
      RenderSystem.assertOnRenderThread();
      VRenderSystem.logicOp(i);
   }

   @Overwrite(remap = false)
   public static void _clearColor(float f, float g, float h, float i) {
      RenderSystem.assertOnRenderThreadOrInit();
      VRenderSystem.setClearColor(f, g, h, i);
   }

   @Overwrite(remap = false)
   public static void _clearDepth(double d) {
      RenderSystem.assertOnRenderThread();
      VRenderSystem.clearDepth(d);
   }

   @Overwrite(remap = false)
   public static void _clear(int mask, boolean bl) {
      RenderSystem.assertOnRenderThread();
      VRenderSystem.clear(mask);
   }

   @Overwrite(remap = false)
   public static void _disableDepthTest() {
      RenderSystem.assertOnRenderThread();
      GlStateManager.DEPTH.mode.enabled = false;
      VRenderSystem.disableDepthTest();
   }

   @Overwrite(remap = false)
   public static void _enableDepthTest() {
      RenderSystem.assertOnRenderThread();
      GlStateManager.DEPTH.mode.enabled = true;
      VRenderSystem.enableDepthTest();
   }

   @Overwrite(remap = false)
   public static void _depthFunc(int i) {
      RenderSystem.assertOnRenderThreadOrInit();
      GlStateManager.DEPTH.func = i;
      VRenderSystem.depthFunc(i);
   }

   @Overwrite(remap = false)
   public static void _depthMask(boolean bl) {
      RenderSystem.assertOnRenderThread();
      GlStateManager.DEPTH.mask = bl;
      VRenderSystem.depthMask(bl);
   }

   @Overwrite(remap = false)
   public static int glGenFramebuffers() {
      RenderSystem.assertOnRenderThread();
      return VkGlFramebuffer.genFramebufferId();
   }

   @Overwrite(remap = false)
   public static int glGenRenderbuffers() {
      RenderSystem.assertOnRenderThreadOrInit();
      return VkGlRenderbuffer.genId();
   }

   @Overwrite(remap = false)
   public static void _glBindFramebuffer(int i, int j) {
      RenderSystem.assertOnRenderThread();
      VkGlFramebuffer.bindFramebuffer(i, j);
   }

   @Overwrite(remap = false)
   public static void _glFramebufferTexture2D(int i, int j, int k, int l, int m) {
      RenderSystem.assertOnRenderThread();
      VkGlFramebuffer.framebufferTexture2D(i, j, k, l, m);
   }

   @Overwrite(remap = false)
   public static void _glBindRenderbuffer(int i, int j) {
      RenderSystem.assertOnRenderThreadOrInit();
      VkGlRenderbuffer.bindRenderbuffer(i, j);
   }

   @Overwrite(remap = false)
   public static void _glFramebufferRenderbuffer(int i, int j, int k, int l) {
      RenderSystem.assertOnRenderThreadOrInit();
      VkGlFramebuffer.framebufferRenderbuffer(i, j, k, l);
   }

   @Overwrite(remap = false)
   public static void _glRenderbufferStorage(int i, int j, int k, int l) {
      RenderSystem.assertOnRenderThreadOrInit();
      VkGlRenderbuffer.renderbufferStorage(i, j, k, l);
   }

   @Overwrite(remap = false)
   public static int glCheckFramebufferStatus(int i) {
      RenderSystem.assertOnRenderThreadOrInit();
      return VkGlFramebuffer.glCheckFramebufferStatus(i);
   }

   @Overwrite(remap = false)
   public static int _glGenBuffers() {
      RenderSystem.assertOnRenderThreadOrInit();
      return VkGlBuffer.glGenBuffers();
   }

   @Overwrite(remap = false)
   public static void _glBindBuffer(int i, int j) {
      RenderSystem.assertOnRenderThread();
      VkGlBuffer.glBindBuffer(i, j);
   }

   @Overwrite(remap = false)
   public static void _glBufferData(int i, ByteBuffer byteBuffer, int j) {
      RenderSystem.assertOnRenderThread();
      VkGlBuffer.glBufferData(i, byteBuffer, j);
   }

   @Overwrite(remap = false)
   public static void _glBufferData(int i, long l, int j) {
      RenderSystem.assertOnRenderThread();
      VkGlBuffer.glBufferData(i, l, j);
   }

   @Overwrite(remap = false)
   @Nullable
   public static ByteBuffer _glMapBuffer(int i, int j) {
      RenderSystem.assertOnRenderThreadOrInit();
      return VkGlBuffer.glMapBuffer(i, j);
   }

   @Overwrite(remap = false)
   public static void _glUnmapBuffer(int i) {
      RenderSystem.assertOnRenderThread();
      VkGlBuffer.glUnmapBuffer(i);
   }

   @Overwrite(remap = false)
   public static void _glDeleteBuffers(int i) {
      RenderSystem.assertOnRenderThread();
      VkGlBuffer.glDeleteBuffers(i);
   }

   @Overwrite(remap = false)
   public static void _disableVertexAttribArray(int i) {
      VkGlVertexArray.enable(i, false);
   }

   @Overwrite(remap = false)
   public static void _enableVertexAttribArray(int i) {
      VkGlVertexArray.enable(i, true);
   }

   @Overwrite(remap = false)
   public static void _vertexAttribPointer(int index, int size, int type, boolean normalized, int stride, long pointer) {
      VkGlVertexArray.pointer(index, size, type, normalized, stride, pointer, false);
   }

   @Overwrite(remap = false)
   public static void _vertexAttribIPointer(int index, int size, int type, int stride, long pointer) {
      VkGlVertexArray.pointer(index, size, type, false, stride, pointer, true);
   }

   @Overwrite(remap = false)
   public static void _glBindVertexArray(int array) {
      VkGlVertexArray.bind(array);
   }

   @Overwrite(remap = false)
   public static void _glDeleteVertexArrays(int array) {
      VkGlVertexArray.delete(array);
   }

   @Overwrite(remap = false)
   public static void _drawElements(int mode, int count, int type, long indices) {
      RenderSystem.assertOnRenderThread();
      VkGlVertexArray.drawElements(mode, count, type, indices);
   }

   @Overwrite(remap = false)
   public static void _glUseProgram(int i) {
      RenderSystem.assertOnRenderThread();
      VkGlProgram.glUseProgram(i);
   }

   @Overwrite(remap = false)
   public static int glCreateProgram() {
      RenderSystem.assertOnRenderThread();
      return VkGlProgram.genProgramId();
   }

   @Overwrite(remap = false)
   public static void glDeleteProgram(int i) {
      RenderSystem.assertOnRenderThread();
      VkGlProgram.glDeleteProgram(i);
   }

   @Overwrite(remap = false)
   public static int glCreateShader(int type) {
      RenderSystem.assertOnRenderThread();
      return VkGlShader.glCreateShader(type);
   }

   @Overwrite(remap = false)
   public static void glShaderSource(int shader, List<String> source) {
      RenderSystem.assertOnRenderThread();
      VkGlShader.glShaderSource(shader, String.join("", source));
   }

   @Overwrite(remap = false)
   public static void glCompileShader(int shader) {
      RenderSystem.assertOnRenderThread();
      VkGlShader.glCompileShader(shader);
   }

   @Overwrite(remap = false)
   public static int glGetShaderi(int shader, int pname) {
      RenderSystem.assertOnRenderThread();
      return VkGlShader.glGetShaderi(shader, pname);
   }

   @Overwrite(remap = false)
   public static String glGetShaderInfoLog(int shader, int maxLength) {
      RenderSystem.assertOnRenderThread();
      return VkGlShader.glGetShaderInfoLog(shader, maxLength);
   }

   @Overwrite(remap = false)
   public static void glDeleteShader(int shader) {
      RenderSystem.assertOnRenderThread();
      VkGlShader.glDeleteShader(shader);
   }

   @Overwrite(remap = false)
   public static void glAttachShader(int program, int shader) {
      RenderSystem.assertOnRenderThread();
      VkGlProgram.glAttachShader(program, shader);
   }

   @Overwrite(remap = false)
   public static void glLinkProgram(int program) {
      RenderSystem.assertOnRenderThread();
      VkGlProgram.glLinkProgram(program);
   }

   @Overwrite(remap = false)
   public static int glGetProgrami(int program, int pname) {
      RenderSystem.assertOnRenderThread();
      return VkGlProgram.glGetProgrami(program, pname);
   }

   @Overwrite(remap = false)
   public static String glGetProgramInfoLog(int program, int maxLength) {
      RenderSystem.assertOnRenderThread();
      return VkGlProgram.glGetProgramInfoLog(program, maxLength);
   }

   @Overwrite(remap = false)
   public static int _glGetUniformLocation(int program, CharSequence name) {
      RenderSystem.assertOnRenderThread();
      return VkGlProgram.glGetUniformLocation(program, name);
   }

   @Overwrite(remap = false)
   public static int _glGetAttribLocation(int program, CharSequence name) {
      RenderSystem.assertOnRenderThread();
      return VkGlProgram.glGetAttribLocation(program, name);
   }

   @Overwrite(remap = false)
   public static void _glBindAttribLocation(int program, int index, CharSequence name) {
      RenderSystem.assertOnRenderThread();
      VkGlProgram.glBindAttribLocation(program, index, name);
   }

   @Overwrite(remap = false)
   public static void _glUniform1i(int location, int value) {
      RenderSystem.assertOnRenderThread();
      GlProgramConverter converter = VkGlProgram.getBoundConverter();
      if (converter != null) {
         converter.uniformInt(location, value);
      }
   }

   @Overwrite(remap = false)
   public static void _glUniform1(int location, IntBuffer values) {
      uniformInts(location, 1, values);
   }

   @Overwrite(remap = false)
   public static void _glUniform2(int location, IntBuffer values) {
      uniformInts(location, 2, values);
   }

   @Overwrite(remap = false)
   public static void _glUniform3(int location, IntBuffer values) {
      uniformInts(location, 3, values);
   }

   @Overwrite(remap = false)
   public static void _glUniform4(int location, IntBuffer values) {
      uniformInts(location, 4, values);
   }

   @Overwrite(remap = false)
   public static void _glUniform1(int location, FloatBuffer values) {
      uniformFloats(location, 1, values);
   }

   @Overwrite(remap = false)
   public static void _glUniform2(int location, FloatBuffer values) {
      uniformFloats(location, 2, values);
   }

   @Overwrite(remap = false)
   public static void _glUniform3(int location, FloatBuffer values) {
      uniformFloats(location, 3, values);
   }

   @Overwrite(remap = false)
   public static void _glUniform4(int location, FloatBuffer values) {
      uniformFloats(location, 4, values);
   }

   @Overwrite(remap = false)
   public static void _glUniformMatrix2(int location, boolean transpose, FloatBuffer values) {
      uniformMatrix(location, 2, transpose, values);
   }

   @Overwrite(remap = false)
   public static void _glUniformMatrix3(int location, boolean transpose, FloatBuffer values) {
      uniformMatrix(location, 3, transpose, values);
   }

   @Overwrite(remap = false)
   public static void _glUniformMatrix4(int location, boolean transpose, FloatBuffer values) {
      uniformMatrix(location, 4, transpose, values);
   }

   @Unique
   private static void uniformInts(int location, int components, IntBuffer values) {
      RenderSystem.assertOnRenderThread();
      GlProgramConverter converter = VkGlProgram.getBoundConverter();
      if (converter != null) {
         converter.uniformInts(location, components, values);
      }
   }

   @Unique
   private static void uniformFloats(int location, int components, FloatBuffer values) {
      RenderSystem.assertOnRenderThread();
      GlProgramConverter converter = VkGlProgram.getBoundConverter();
      if (converter != null) {
         converter.uniformFloats(location, components, values);
      }
   }

   @Unique
   private static void uniformMatrix(int location, int size, boolean transpose, FloatBuffer values) {
      RenderSystem.assertOnRenderThread();
      GlProgramConverter converter = VkGlProgram.getBoundConverter();
      if (converter != null) {
         converter.uniformMatrix(location, size, size, transpose, values);
      }
   }

   @Overwrite(remap = false)
   public static int _glGenVertexArrays() {
      RenderSystem.assertOnRenderThreadOrInit();
      return VkGlVertexArray.gen();
   }

   @WrapOperation(method = "_getTexImage", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL11;glGetTexImage(IIIIJ)V"), remap = false)
   private static void getTexImage(int tex, int level, int format, int type, long pixels, Operation<Void> original) {
      VkGlTexture.getTexImage(tex, level, format, type, pixels);
   }

   @WrapOperation(
      method = "_upload",
      at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL11;glTexSubImage2D(IIIIIIIILjava/nio/IntBuffer;)V"),
      remap = false
   )
   private static void upload(int target, int level, int xOffset, int yOffset, int width, int height, int format, int type, IntBuffer pixels, Operation<Void> original) {
      VkGlTexture.texSubImage2D(target, level, xOffset, yOffset, width, height, format, type, MemoryUtil.memByteBuffer(pixels));
   }

   @WrapOperation(method = "glBlendFuncSeparate", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL14;glBlendFuncSeparate(IIII)V"), remap = false)
   private static void blendFuncSeparate(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha, Operation<Void> original) {
      VRenderSystem.blendFuncSeparate(srcRgb, dstRgb, srcAlpha, dstAlpha);
   }

   @WrapOperation(method = "_glBlitFrameBuffer", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL30;glBlitFramebuffer(IIIIIIIIII)V"), remap = false)
   private static void blitFramebuffer(int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter, Operation<Void> original) {
      VkGlFramebuffer.glBlitFramebuffer(srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
   }

   @WrapOperation(method = "_glDeleteFramebuffers", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL30;glDeleteFramebuffers(I)V"), remap = false)
   private static void deleteFramebuffer(int framebuffer, Operation<Void> original) {
      VkGlFramebuffer.deleteFramebuffer(framebuffer);
   }

   @WrapOperation(method = "_glDeleteRenderbuffers", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL30;glDeleteRenderbuffers(I)V"), remap = false)
   private static void deleteRenderbuffer(int renderbuffer, Operation<Void> original) {
      VkGlRenderbuffer.deleteRenderbuffer(renderbuffer);
   }
}
