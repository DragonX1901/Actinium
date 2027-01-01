package net.vulkanmod.vulkan.shader;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.vulkanmod.vulkan.shader.descriptor.ImageDescriptor;
import net.vulkanmod.vulkan.texture.VTextureSelector;
import net.vulkanmod.vulkan.texture.VulkanImage;

public final class SamplerOrientation {
   static final int CONSTANT_ID = 90;
   private static final Pattern LOOKUP = Pattern.compile("\\b(texture|textureLod|textureGrad|texelFetch)\\s*\\(\\s*(\\w+)\\s*,");
   private static final Pattern DIRECTIVE = Pattern.compile("^[ \\t]*#[ \\t]*(version|extension)\\b.*$", Pattern.MULTILINE);
   private static final String HELPERS = """

      layout(constant_id = %d) const int actinium_topDown = 0;
      vec2 actinium_orient(int slot, vec2 uv) {
          return (actinium_topDown & slot) != 0 ? vec2(uv.x, 1.0 - uv.y) : uv;
      }
      ivec2 actinium_orient(int slot, ivec2 texel, int height) {
          return (actinium_topDown & slot) != 0 ? ivec2(texel.x, height - 1 - texel.y) : texel;
      }
      """.formatted(CONSTANT_ID);

   private SamplerOrientation() {
   }

   public static String patch(String source, List<ImageDescriptor> images) {
      StringBuilder out = new StringBuilder(source);
      boolean patched = false;
      int from = 0;
      for (Matcher matcher = LOOKUP.matcher(out); matcher.find(from); matcher = LOOKUP.matcher(out)) {
         int slot = slotOf(matcher.group(2), source, images);
         int start = matcher.end();
         int end = argumentEnd(out, start);
         from = start;
         if (slot == 0 || end < 0) {
            continue;
         }

         boolean fetch = matcher.group(1).equals("texelFetch");
         String level = fetch ? out.substring(end + 1, argumentEnd(out, end + 1)) : null;
         out.insert(end, fetch ? ", textureSize(" + matcher.group(2) + "," + level + ").y)" : ")");
         out.insert(start, " actinium_orient(" + slot + ",");
         patched = true;
      }

      if (!patched) {
         return source;
      }

      int head = 0;
      for (Matcher matcher = DIRECTIVE.matcher(out); matcher.find();) {
         head = matcher.end();
      }

      return out.insert(head, HELPERS).toString();
   }

   private static int slotOf(String sampler, String source, List<ImageDescriptor> images) {
      if (!Pattern.compile("\\bsampler2D\\s+" + sampler + "\\b").matcher(source).find()) {
         return 0;
      }

      for (int i = 0; i < Math.min(images.size(), 31); i++) {
         if (images.get(i).name.equals(sampler)) {
            return 1 << i;
         }
      }

      return 0;
   }

   private static int argumentEnd(CharSequence source, int start) {
      int depth = 0;
      for (int i = start; i < source.length(); i++) {
         char c = source.charAt(i);
         if (c == '(' || c == '[') {
            depth++;
         } else if ((c == ')' || c == ']') && depth-- == 0 || c == ',' && depth == 0) {
            return i;
         }
      }

      return -1;
   }

   static int current(List<ImageDescriptor> images) {
      int mask = 0;
      for (int i = 0; i < Math.min(images.size(), 31); i++) {
         VulkanImage image = VTextureSelector.getImage(images.get(i).getImageIdx());
         if (image != null && image.topDown) {
            mask |= 1 << i;
         }
      }

      return mask;
   }
}
