package net.vulkanmod.gl.shader;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class FragmentOutputs {
   private static final Pattern OUTPUT = Pattern.compile(
      "(?<before>(?:^|[;}\\n])\\s*)(?<declaration>out\\s+(?:(?:highp|mediump|lowp)\\s+)?\\w+\\s+(?<name>\\w+)\\s*(?:\\[[^\\]]*\\]\\s*)?;)");

   private FragmentOutputs() {
   }

   public static String bind(String source, Map<String, Integer> locations) {
      if (source == null || locations.isEmpty()) {
         return source;
      }

      Matcher matcher = OUTPUT.matcher(source);
      StringBuilder bound = new StringBuilder();
      while (matcher.find()) {
         Integer location = locations.get(matcher.group("name"));
         if (location != null) {
            matcher.appendReplacement(bound, Matcher.quoteReplacement(
               matcher.group("before") + "layout(location = " + location + ") " + matcher.group("declaration")));
         }
      }

      return matcher.appendTail(bound).toString();
   }
}
