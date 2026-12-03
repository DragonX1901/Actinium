package net.actinium.dev;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import net.vulkanmod.gl.shader.GlslTranslator;
import net.vulkanmod.gl.shader.InputLayout;
import net.vulkanmod.vulkan.shader.SPIRVUtils;

public final class GlProgramConverterCheck {
   private static final Map<String, VertexFormat> FORMATS = new LinkedHashMap<>();
   private static final List<Case> CASES = new ArrayList<>();
   private static final Map<String, String> GEOMETRY = new java.util.HashMap<>();

   static {
      FORMATS.put("POSITION", DefaultVertexFormat.POSITION);
      FORMATS.put("POSITION_COLOR", DefaultVertexFormat.POSITION_COLOR);
      FORMATS.put("POSITION_TEX", DefaultVertexFormat.POSITION_TEX);
      FORMATS.put("POSITION_TEX_COLOR", DefaultVertexFormat.POSITION_TEX_COLOR);
      FORMATS.put("POSITION_COLOR_TEX_LIGHTMAP", DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP);
      FORMATS.put("NEW_ENTITY", DefaultVertexFormat.NEW_ENTITY);
      FORMATS.put("BLOCK", DefaultVertexFormat.BLOCK);

      pass("legacy-110-fixed-function", """
         #version 110
         varying vec2 uv;
         void main() {
             gl_Position = ftransform();
             gl_FrontColor = gl_Color;
             uv = gl_MultiTexCoord0.st;
             gl_TexCoord[1] = gl_TextureMatrix[0] * gl_MultiTexCoord0;
         }
         """, """
         #version 110
         uniform sampler2D texture;
         uniform float alpha;
         varying vec2 uv;
         void main() {
             vec4 c = texture2D(texture, uv) * gl_Color;
             gl_FragColor = vec4(c.rgb, c.a * alpha) + gl_TexCoord[1] * 0.0;
         }
         """);

      pass("legacy-120-matrices-fog", """
         #version 120
         attribute vec3 normal;
         varying vec3 viewNormal;
         varying float fogDepth;
         void main() {
             vec4 eye = gl_ModelViewMatrix * gl_Vertex;
             gl_Position = gl_ProjectionMatrix * eye;
             viewNormal = gl_NormalMatrix * gl_Normal + normal * 0.0;
             fogDepth = length(eye.xyz);
             gl_FogFragCoord = fogDepth;
             gl_ClipVertex = eye;
         }
         """, """
         #version 120
         varying vec3 viewNormal;
         varying float fogDepth;
         void main() {
             float fog = clamp((gl_Fog.end - gl_FogFragCoord) * gl_Fog.scale, 0.0, 1.0);
             vec3 lit = vec3(max(dot(normalize(viewNormal), vec3(0.0, 0.0, 1.0)), 0.2));
             gl_FragColor = vec4(mix(gl_Fog.color.rgb, lit, fog), 1.0);
         }
         """);

      pass("modern-330-explicit-layout", """
         #version 330 core
         layout(location = 0) in vec3 Position;
         layout(location = 1) in vec4 Color;
         uniform mat4 ModelViewMat;
         uniform mat4 ProjMat;
         out vec4 vertexColor;
         void main() {
             gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
             vertexColor = Color;
         }
         """, """
         #version 330 core
         in vec4 vertexColor;
         uniform vec4 ColorModulator;
         layout(location = 0) out vec4 fragColor;
         void main() {
             fragColor = vertexColor * ColorModulator;
         }
         """);

      pass("vanilla-names-150", """
         #version 150
         in vec3 Position;
         in vec2 UV0;
         in vec4 Color;
         in ivec2 UV2;
         uniform mat4 ModelViewMat;
         uniform mat4 ProjMat;
         out vec2 texCoord;
         out vec4 tint;
         flat out ivec2 light;
         void main() {
             gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
             texCoord = UV0;
             tint = Color;
             light = UV2;
         }
         """, """
         #version 150
         uniform sampler2D Sampler0;
         uniform sampler2D Sampler2;
         in vec2 texCoord;
         in vec4 tint;
         flat in ivec2 light;
         out vec4 fragColor;
         void main() {
             vec4 lightColor = texture(Sampler2, clamp(vec2(light) / 256.0, vec2(0.5 / 16.0), vec2(15.5 / 16.0)));
             fragColor = texture(Sampler0, texCoord) * tint * lightColor;
         }
         """);

      pass("uniform-types-and-arrays", """
         #version 150
         in vec3 Position;
         uniform mat4 mvp;
         uniform mat3 rot;
         uniform mat2 scale2;
         uniform vec3 offsets[4];
         uniform float weights[3];
         uniform ivec2 grid;
         uniform bool enabled;
         uniform vec2 screen = vec2(1920.0, 1080.0);
         uniform int mode = 2;
         void main() {
             vec3 p = rot * Position + offsets[gl_VertexID % 4] * weights[1];
             p.xy = scale2 * p.xy + vec2(grid) / screen;
             gl_Position = mvp * vec4(p, enabled ? 1.0 : float(mode));
         }
         """, """
         #version 150
         uniform vec4 colors[2];
         uniform float weights[3];
         out vec4 fragColor;
         void main() {
             fragColor = colors[0] * weights[0] + colors[1] * weights[2];
         }
         """);

      pass("preprocessor-branches", """
         #version 120
         #define USE_COLOR
         #define LIGHTS 4
         #if __VERSION__ >= 130
         #error should not be taken
         #endif
         #ifdef USE_COLOR
         varying vec4 color;
         #else
         varying vec4 notUsed;
         #endif
         uniform vec3 lightPos[LIGHTS];
         #if defined(USE_COLOR) && LIGHTS > 2
         uniform float boost;
         #elif LIGHTS == 1
         uniform float neverDeclared;
         #endif
         void main() {
             gl_Position = gl_ModelViewProjectionMatrix * gl_Vertex;
         #ifdef USE_COLOR
             color = gl_Color * boost + vec4(lightPos[LIGHTS - 1], 0.0);
         #endif
         }
         """, """
         #version 120
         #define USE_COLOR
         #ifdef USE_COLOR
         varying vec4 color;
         #endif
         void main() {
         #ifndef USE_COLOR
             gl_FragColor = vec4(1.0);
         #else
             gl_FragColor = color;
         #endif
         }
         """);

      pass("frag-data-and-mrt", """
         #version 120
         void main() {
             gl_Position = ftransform();
             gl_TexCoord[0] = gl_MultiTexCoord0;
         }
         """, """
         #version 120
         uniform sampler2D gcolor;
         void main() {
             gl_FragData[0] = texture2D(gcolor, gl_TexCoord[0].st);
             gl_FragData[1] = vec4(0.0);
         }
         """);

      pass("shadow-and-rect-samplers", """
         #version 120
         varying vec4 shadowPos;
         void main() {
             gl_Position = ftransform();
             shadowPos = gl_TextureMatrix[0] * gl_Vertex;
             gl_TexCoord[0] = gl_MultiTexCoord0;
         }
         """, """
         #version 120
         uniform sampler2DShadow shadowMap;
         uniform sampler2DRect screenTex;
         varying vec4 shadowPos;
         void main() {
             float lit = shadow2D(shadowMap, shadowPos.xyz).r;
             gl_FragColor = texture2DRect(screenTex, gl_TexCoord[0].st) * lit;
         }
         """);

      pass("user-builtin-collisions", """
         #version 120
         attribute vec4 sample;
         varying vec4 filter;
         mat3 inverse(mat3 m) { return m; }
         float round(float x) { return floor(x + 0.5); }
         void main() {
             gl_Position = gl_ModelViewProjectionMatrix * vec4(inverse(mat3(1.0)) * sample.xyz, round(1.2));
             filter = sample;
         }
         """, """
         #version 120
         varying vec4 filter;
         uniform sampler2D texture;
         void main() {
             gl_FragColor = texture2D(texture, filter.xy);
         }
         """);

      pass("sampler-array-constant-index", """
         #version 150
         in vec3 Position;
         in vec2 UV0;
         out vec2 uv;
         void main() {
             gl_Position = vec4(Position, 1.0);
             uv = UV0;
         }
         """, """
         #version 150
         #define LAYERS 3
         uniform sampler2D layers[LAYERS];
         in vec2 uv;
         out vec4 fragColor;
         void main() {
             fragColor = texture(layers[0], uv) + texture(layers[1], uv) + texture(layers[LAYERS - 1], uv);
         }
         """);

      pass("interface-blocks-and-uniform-block", """
         #version 330
         in vec3 Position;
         layout(std140) uniform Camera {
             mat4 view;
             mat4 proj;
         } camera;
         out VertexData {
             vec3 worldPos;
             flat int id;
         } vs_out;
         void main() {
             vs_out.worldPos = Position;
             vs_out.id = gl_VertexID;
             gl_Position = camera.proj * camera.view * vec4(Position, 1.0);
         }
         """, """
         #version 330
         in VertexData {
             vec3 worldPos;
             flat int id;
         } fs_in;
         out vec4 fragColor;
         void main() {
             fragColor = vec4(fract(fs_in.worldPos), float(fs_in.id & 1));
         }
         """);

      pass("int-attribute-adapter", """
         #version 150
         in vec3 Position;
         in vec2 UV2;
         in vec2 UV1;
         out vec2 light;
         void main() {
             gl_Position = vec4(Position, 1.0);
             light = UV2 / 256.0 + UV1 * 0.0;
         }
         """, """
         #version 150
         in vec2 light;
         out vec4 fragColor;
         void main() {
             fragColor = vec4(light, 0.0, 1.0);
         }
         """);

      pass("bound-attributes-and-fragment-only-varying", """
         #version 120
         attribute vec2 corner;
         attribute vec4 tint;
         varying vec4 vTint;
         void main() {
             gl_Position = vec4(corner, 0.0, 1.0);
             vTint = tint;
         }
         """, """
         #version 120
         varying vec4 vTint;
         varying vec2 neverWritten;
         void main() {
             gl_FragColor = vTint + vec4(neverWritten, 0.0, 0.0);
         }
         """);

      pass("precision-and-es-style", """
         #version 100
         precision mediump float;
         attribute highp vec3 aPos;
         varying lowp vec4 vColor;
         uniform highp mat4 uMatrix;
         void main() {
             vColor = vec4(aPos, 1.0);
             gl_Position = uMatrix * vec4(aPos, 1.0);
         }
         """, """
         #version 100
         precision mediump float;
         varying lowp vec4 vColor;
         void main() {
             gl_FragColor = vColor;
         }
         """);

      pass("line-continuation-and-comments", """
         #version 150 // trailing
         in vec3 Position; /* block */ uniform mat4 M;
         #define SCALE(x) \\
            ((x) * 2.0)
         void main() {
             // gl_Vertex in a comment must not matter
             gl_Position = M * vec4(SCALE(Position), 1.0);
         }
         """, """
         #version 150
         out vec4 fragColor;
         void main() { fragColor = vec4(1.0); }
         """);

      pass("fixed-function-lighting", """
         #version 120
         varying vec3 n;
         void main() {
             gl_Position = ftransform();
             n = gl_NormalMatrix * gl_Normal;
             vec3 l = normalize(gl_LightSource[0].position.xyz);
             float d = max(dot(normalize(n), l), 0.0);
             gl_FrontColor = gl_FrontLightModelProduct.sceneColor + gl_FrontLightProduct[0].diffuse * d + gl_LightSource[1].diffuse * 0.0;
             gl_PointSize = gl_Point.size;
         }
         """, """
         #version 120
         varying vec3 n;
         void main() {
             gl_FragColor = gl_Color * gl_FrontMaterial.diffuse + vec4(gl_LightModel.ambient.rgb * 0.0, 0.0) + vec4(gl_DepthRange.far * 0.0);
         }
         """);

      pass("emulated-sampler-kinds", """
         #version 150
         in vec3 Position;
         out vec3 dir;
         void main() { gl_Position = vec4(Position, 1.0); dir = Position; }
         """, """
         #version 150
         uniform samplerCube sky;
         uniform sampler3D volume;
         uniform sampler2DArray layers;
         uniform sampler1D ramp;
         uniform isampler2D ids;
         uniform usampler2D masks;
         uniform samplerBuffer table;
         uniform sampler2DMS msaa;
         uniform sampler2DShadow shadow;
         uniform sampler2DRect rect;
         uniform samplerCubeShadow cubeShadow;
         in vec3 dir;
         out vec4 fragColor;
         vec4 sampleSky(samplerCube s, vec3 d) { return texture(s, d); }
         void main() {
             vec4 c = sampleSky(sky, dir) + textureLod(sky, dir, 0.0) + texture(volume, dir) + texelFetch(volume, ivec3(0), 0)
                 + texture(layers, vec3(dir.xy, 1.0)) + texture(ramp, dir.x) + vec4(texelFetch(ids, ivec2(0), 0))
                 + vec4(texture(masks, dir.xy)) + texelFetch(table, 3) + texelFetch(msaa, ivec2(1), 0)
                 + vec4(texture(shadow, dir)) + texture(rect, dir.xy * 64.0) + vec4(texture(cubeShadow, vec4(dir, 0.5)));
             ivec3 size = textureSize(volume, 0);
             fragColor = c + vec4(float(size.x + textureSize(ramp, 0) + textureSize(table)), 0.0, 0.0, 0.0);
         }
         """);

      pass("legacy-emulated-calls", """
         #version 120
         void main() { gl_Position = ftransform(); gl_TexCoord[0] = gl_MultiTexCoord0; }
         """, """
         #version 120
         uniform samplerCube env;
         uniform sampler3D noise;
         uniform sampler1D grad;
         uniform sampler2DShadow sm;
         void main() {
             gl_FragColor = textureCube(env, gl_TexCoord[0].xyz) + texture3D(noise, gl_TexCoord[0].xyz) + texture1D(grad, gl_TexCoord[0].x)
                 + shadow2DProj(sm, gl_TexCoord[0]) + textureCubeLod(env, vec3(1.0), 2.0);
         }
         """);

      pass("dynamic-sampler-index", """
         #version 150
         in vec3 Position;
         void main() { gl_Position = vec4(Position, 1.0); }
         """, """
         #version 150
         uniform sampler2D tex[3];
         uniform samplerCube cubes[2];
         uniform int which;
         out vec4 fragColor;
         void main() { fragColor = texture(tex[which], vec2(0.0)) + texture(tex[which + 1], vec2(texture(tex[0], vec2(1.0)).r)) + texture(cubes[which], vec3(1.0)); }
         """);

      pass("directive-after-line-comment", """
         #version 330 core
         in vec3 Position;
         void main() { gl_Position = vec4(Position, 1.0); }
         """, """
         #version 330 core
         vec4 f(vec4 c) {
         #ifdef USE_FOG
             return c; // a
         #else
             return c;
         #endif
         }
         out vec4 o;
         void main() { o = f(vec4(1.0)); }
         """);

      pass("buffers-atomics-images", """
         #version 430
         layout(location = 0) in vec3 Position;
         layout(std140, binding = 2) uniform Camera { mat4 view; mat4 proj; vec4 tint[2]; } camera;
         layout(std430, binding = 3) readonly buffer Offsets { vec4 offsets[]; };
         void main() { gl_Position = camera.proj * camera.view * vec4(Position + offsets[gl_VertexID].xyz, 1.0); }
         """, """
         #version 430
         layout(binding = 0, offset = 0) uniform atomic_uint fragments;
         layout(binding = 0) uniform atomic_uint misses[2];
         layout(binding = 1, rgba8) uniform writeonly image2D target;
         layout(binding = 2, r32ui) uniform uimage2D heat;
         layout(r32f) uniform image3D volume;
         uniform image2D layers[2];
         uniform int which;
         layout(std140, binding = 2) uniform Camera { mat4 view; mat4 proj; vec4 tint[2]; } camera;
         layout(std430, binding = 4) buffer Results { uint count; float values[]; } results;
         out vec4 fragColor;
         void main() {
             uint n = atomicCounterIncrement(fragments);
             atomicCounterDecrement(misses[1]);
             ivec2 p = ivec2(gl_FragCoord.xy);
             imageStore(target, p, vec4(1.0));
             imageAtomicAdd(heat, p, 1u);
             float v = imageLoad(volume, ivec3(p, 0)).r + float(imageSize(volume).z) + imageLoad(layers[which], p).r;
             imageStore(layers[which], p, vec4(v));
             atomicAdd(results.count, 1u);
             results.values[n % 4u] = v;
             fragColor = camera.tint[0] * float(atomicCounter(fragments));
         }
         """);

      geometry("geometry-modern", """
         #version 330
         in vec3 Position;
         in vec4 Color;
         out vec4 vColor;
         out VS { vec2 uv; } vs_out;
         void main() { gl_Position = vec4(Position, 1.0); vColor = Color; vs_out.uv = Position.xy; }
         """, """
         #version 330
         layout(triangles) in;
         layout(triangle_strip, max_vertices = 6) out;
         in vec4 vColor[];
         in VS { vec2 uv; } gs_in[];
         uniform mat4 uMVP;
         out vec4 gColor;
         out vec2 gUv;
         void main() {
             for (int copy = 0; copy < 2; copy++) {
                 for (int i = 0; i < gl_in.length(); i++) {
                     gl_Position = uMVP * (gl_in[i].gl_Position + vec4(float(copy), 0.0, 0.0, 0.0));
                     gColor = vColor[i];
                     gUv = gs_in[i].uv;
                     EmitVertex();
                 }
                 EndPrimitive();
             }
         }
         """, """
         #version 330
         in vec4 gColor;
         in vec2 gUv;
         uniform sampler2D tex;
         out vec4 fragColor;
         void main() { fragColor = gColor * texture(tex, gUv); }
         """);

      geometry("geometry-ext-legacy", """
         #version 120
         void main() { gl_Position = ftransform(); gl_FrontColor = gl_Color; gl_TexCoord[0] = gl_MultiTexCoord0; }
         """, """
         #version 120
         #extension GL_EXT_geometry_shader4 : enable
         varying in float depth[];
         varying out float gDepth;
         void main() {
             for (int i = 0; i < gl_VerticesIn; i++) {
                 gl_Position = gl_PositionIn[i];
                 gl_FrontColor = gl_FrontColorIn[i];
                 gl_TexCoord[0] = gl_TexCoordIn[i][0];
                 gDepth = 1.0;
                 EmitVertex();
             }
             EndPrimitive();
         }
         """, """
         #version 120
         varying float gDepth;
         void main() { gl_FragColor = gl_Color * gl_TexCoord[0] * gDepth; }
         """);

      fail("syntax-error-reported", "undeclared", """
         #version 150
         in vec3 Position;
         void main() { gl_Position = vec4(Positon, 1.0); }
         """, """
         #version 150
         out vec4 fragColor;
         void main() { fragColor = vec4(1.0); }
         """);
   }

   private GlProgramConverterCheck() {
   }

   public static void main(String[] args) throws IOException {
      int failures = 0;
      int checked = 0;
      for (Case c : CASES) {
         checked++;
         String error = run(c.name, c.vertex, c.fragment, c.bindings);
         if (c.expectedError == null && error != null) {
            failures++;
            System.out.println("FAIL " + c.name + ": " + error);
         } else if (c.expectedError != null && (error == null || !error.contains(c.expectedError))) {
            failures++;
            System.out.println("FAIL " + c.name + ": expected an error mentioning '" + c.expectedError + "', got " + error);
         } else {
            System.out.println("ok   " + c.name + (error != null ? " (rejected: " + firstLine(error) + ")" : ""));
         }
      }

      for (String arg : args) {
         Path path = Path.of(arg);
         if (Files.isDirectory(path)) {
            try (var stream = Files.list(path)) {
               List<Path> jars = stream.filter(p -> p.toString().endsWith(".jar")).sorted().toList();
               Map<String, Integer> votes = new java.util.HashMap<>();
               for (Path jar : jars) {
                  String declared = jarVersion(jar);
                  if (!declared.isEmpty()) {
                     votes.merge(declared, 1, Integer::sum);
                  }
               }
               folderVersion = votes.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse("");
               for (Path jar : jars) {
                  int[] result = scanJar(jar);
                  checked += result[0];
                  failures += result[1];
               }
            }
         } else if (Files.isRegularFile(path)) {
            int[] result = scanJar(path);
            checked += result[0];
            failures += result[1];
         }
      }

      System.out.println(checked + " program(s) checked, " + failures + " failure(s)");
      System.exit(failures == 0 ? 0 : 1);
   }

   private static final java.util.regex.Pattern IMPORT = java.util.regex.Pattern.compile("(?m)^\\s*#\\s*(?:moj_import|import|include)\\s*[<\"]([^>\"]+)[>\"].*$");

   private static String resolveImports(String source, Map<String, String> assets, java.util.Set<String> seen, int depth) {
      java.util.regex.Matcher matcher = IMPORT.matcher(source);
      StringBuilder out = new StringBuilder();
      while (matcher.find()) {
         String target = matcher.group(1);
         String namespace = target.contains(":") ? target.substring(0, target.indexOf(':')) : "minecraft";
         String path = target.contains(":") ? target.substring(target.indexOf(':') + 1) : target;
         String text = null;
         for (String candidate : new String[]{"assets/" + namespace + "/shaders/include/" + path, "assets/" + namespace + "/shaders/" + path}) {
            text = assets.get(candidate);
            if (text == null) {
               text = includeAssets().get(candidate);
            }
            if (text == null) {
               try (InputStream in = GlProgramConverterCheck.class.getResourceAsStream("/" + candidate)) {
                  if (in != null) {
                     text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                  }
               } catch (IOException ignored) {
               }
            }
            if (text != null) {
               break;
            }
         }

         if (text == null) {
            throw new IllegalArgumentException("SKIP include " + target + " is not in this jar or in Minecraft 1.21.1");
         }

         String replacement = depth > 16 || !seen.add(target) ? "" : resolveImports(text, assets, seen, depth + 1);
         matcher.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(replacement.replaceAll("(?m)^\\s*#version.*$", "")));
      }

      matcher.appendTail(out);
      return out.toString();
   }

   private static final java.util.regex.Pattern MC_VERSION = java.util.regex.Pattern.compile("1\\.\\d+(?:\\.\\d+)?");
   private static final Map<String, Map<String, String>> INCLUDE_JARS = new java.util.HashMap<>();
   private static Map<String, String> includeAssets = Map.of();

   private static void selectIncludes(String modJar) {
      String jars = System.getProperty("actinium.includeJars");
      includeAssets = Map.of();
      if (jars == null) {
         return;
      }

      java.util.regex.Matcher version = MC_VERSION.matcher(modJar);
      java.util.Set<String> versions = new java.util.HashSet<>();
      while (version.find()) {
         versions.add(version.group());
      }

      for (String jar : jars.split(",")) {
         String trimmed = jar.trim();
         if (trimmed.isEmpty()) {
            continue;
         }

         for (String candidate : versions) {
            if (java.util.regex.Pattern.compile("(?<![\\d.])" + java.util.regex.Pattern.quote(candidate) + "(?![\\d])").matcher(trimmed).find()) {
               includeAssets = INCLUDE_JARS.computeIfAbsent(trimmed, GlProgramConverterCheck::loadIncludes);
               return;
            }
         }
      }
   }

   private static final java.util.regex.Pattern TOML_MINECRAFT = java.util.regex.Pattern.compile("modId\\s*=\\s*\"minecraft\"[^\\[]*?versionRange\\s*=\\s*\"[\\[(]?\\s*(1\\.\\d+(?:\\.\\d+)?)", java.util.regex.Pattern.DOTALL);
   private static final java.util.regex.Pattern JSON_MINECRAFT = java.util.regex.Pattern.compile("\"minecraft\"\\s*:\\s*\"[^0-9]*(1\\.\\d+(?:\\.\\d+)?)");

   private static String folderVersion = "";

   private static String jarVersion(Path jar) {
      java.util.regex.Matcher name = MC_VERSION.matcher(jar.getFileName().toString());
      while (name.find()) {
         String candidate = name.group();
         if (candidate.startsWith("1.1") || candidate.startsWith("1.2")) {
            return candidate;
         }
      }

      return declaredMinecraft(jar);
   }

   private static String declaredMinecraft(Path jar) {
      try (ZipFile zip = new ZipFile(jar.toFile())) {
         for (String name : new String[]{"META-INF/neoforge.mods.toml", "META-INF/mods.toml", "fabric.mod.json", "quilt.mod.json"}) {
            ZipEntry entry = zip.getEntry(name);
            if (entry == null) {
               continue;
            }

            try (InputStream in = zip.getInputStream(entry)) {
               String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
               java.util.regex.Matcher matcher = (name.endsWith(".toml") ? TOML_MINECRAFT : JSON_MINECRAFT).matcher(text);
               if (matcher.find()) {
                  return matcher.group(1);
               }
            }
         }
      } catch (IOException ignored) {
      }

      return "";
   }

   private static Map<String, String> includeAssets() {
      return includeAssets;
   }

   private static Map<String, String> loadIncludes(String jar) {
      Map<String, String> assets = new java.util.HashMap<>();
      {

         try (ZipFile zip = new ZipFile(jar)) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
               ZipEntry entry = entries.nextElement();
               if (!entry.isDirectory() && entry.getName().startsWith("assets/") && entry.getName().endsWith(".glsl")) {
                  try (InputStream in = zip.getInputStream(entry)) {
                     assets.put(entry.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
                  }
               }
            }
         } catch (IOException e) {
            System.out.println("could not read include jar " + jar + ": " + e.getMessage());
         }
      }

      return assets;
   }

   private static int[] scanJar(Path jar) throws IOException {
      String version = jarVersion(jar);
      selectIncludes(version.isEmpty() ? folderVersion : version);
      Map<String, String[]> pairs = new TreeMap<>();
      Map<String, String> assets = new java.util.HashMap<>();
      try (ZipFile zip = new ZipFile(jar.toFile())) {
         var entries = zip.entries();
         while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            String name = entry.getName();
            if (!entry.isDirectory() && name.startsWith("assets/") && name.contains("/shaders/") && name.endsWith(".glsl")) {
               try (InputStream in = zip.getInputStream(entry)) {
                  assets.put(name, new String(in.readAllBytes(), StandardCharsets.UTF_8));
               }
            }
            boolean vanillaPipeline = name.contains("/shaders/core/") || name.contains("/shaders/program/");
            if (entry.isDirectory() || vanillaPipeline && !Boolean.getBoolean("actinium.includeCore")) {
               continue;
            }

            int slot = name.endsWith(".vsh") || name.endsWith(".vert") ? 0 : name.endsWith(".fsh") || name.endsWith(".frag") ? 1 : -1;
            if (slot < 0) {
               continue;
            }

            String key = name.substring(0, name.lastIndexOf('.'));
            try (InputStream in = zip.getInputStream(entry)) {
               pairs.computeIfAbsent(key, k -> new String[2])[slot] = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
         }
      }

      int checked = 0;
      int failures = 0;
      for (Map.Entry<String, String[]> pair : pairs.entrySet()) {
         if (pair.getValue()[0] == null || pair.getValue()[1] == null) {
            continue;
         }

         String label = jar.getFileName() + "!" + pair.getKey();
         String vertex;
         String fragment;
         try {
            vertex = resolveImports(pair.getValue()[0], assets, new java.util.HashSet<>(), 0);
            fragment = resolveImports(pair.getValue()[1], assets, new java.util.HashSet<>(), 0);
         } catch (IllegalArgumentException e) {
            System.out.println("skip " + label + ": " + e.getMessage().substring(5));
            continue;
         }

         if (pair.getKey().startsWith("assets/sodium/")) {
            String defines = "#define USE_VERTEX_COMPRESSION\n#define VERT_POS_SCALE 1.0\n#define VERT_POS_OFFSET 0.0\n#define VERT_TEX_SCALE 1.0\n#define USE_FOG\n#define USE_FRAGMENT_DISCARD\n";
            vertex = vertex.replaceFirst("(#version[^\n]*\n)", "$1" + defines);
            fragment = fragment.replaceFirst("(#version[^\n]*\n)", "$1" + defines);
         }

         checked++;
         String error = run(label, vertex, fragment, Map.of());
         if (error != null) {
            failures++;
            System.out.println("FAIL " + label + ": " + error);
         } else {
            System.out.println("ok   " + label);
         }
      }

      return new int[]{checked, failures};
   }

   private static String run(String name, String vertex, String fragment, Map<String, Integer> bindings) {
      if (name.equals(System.getProperty("actinium.dumpCase"))) {
         System.out.println("==== input vertex ====\n" + vertex + "\n==== input fragment ====\n" + fragment);
      }

      try {
         GlslTranslator translation = GlslTranslator.translate(vertex, geometryOf(name), fragment, bindings);
         if (name.equals(System.getProperty("actinium.dumpCase"))) {
            System.out.println("---- " + name + ".vsh[BLOCK] ----\n" + translation.vertexSource(DefaultVertexFormat.BLOCK));
            if (translation.hasGeometry()) {
               System.out.println("---- " + name + ".gsh ----\n" + translation.geometrySource());
            }
            System.out.println("---- " + name + ".fsh ----\n" + translation.fragmentSource());
            System.out.println("warnings " + translation.warnings());
            for (GlslTranslator.UniformInfo uniform : translation.uniforms()) {
               System.out.println("uniform " + uniform.type + " " + uniform.name + " offset " + uniform.offset + " stride " + uniform.layout.stride());
            }
            for (GlslTranslator.SamplerInfo sampler : translation.samplers()) {
               System.out.println("sampler " + sampler.name + " binding " + sampler.binding);
            }
         }
         compile(name + ".fsh", translation.fragmentSource(), SPIRVUtils.ShaderKind.FRAGMENT_SHADER);
         if (translation.hasGeometry()) {
            compile(name + ".gsh", translation.geometrySource(), SPIRVUtils.ShaderKind.GEOMETRY_SHADER);
         }

         compile(name + ".vsh", translation.vertexSource((InputLayout)null), SPIRVUtils.ShaderKind.VERTEX_SHADER);
         compile(name + ".vsh[raw float]", translation.vertexSource(InputLayout.raw(new String[]{"f", null, "f", "f", "f", null, null, null, "f", "f", "f"})), SPIRVUtils.ShaderKind.VERTEX_SHADER);
         compile(name + ".vsh[raw int]", translation.vertexSource(InputLayout.raw(new String[]{"f", "i", "u", "f", "i"})), SPIRVUtils.ShaderKind.VERTEX_SHADER);
         GlslTranslator combined = null;
         try {
            combined = GlslTranslator.translate(vertex, geometryOf(name), fragment, bindings, new GlslTranslator.Options(true, Map.of("vk_Vertex", 0, "vk_Color", 1, "vk_Normal", 2, "vk_MultiTexCoord0", 3)));
         } catch (RuntimeException e) {
            if (e.getMessage() == null || !e.getMessage().contains("this renderer mode")) {
               throw e;
            }
         }

         if (combined != null) {
            compile(name + ".vsh[combined]", combined.vertexSource((InputLayout)null), SPIRVUtils.ShaderKind.VERTEX_SHADER);
            compile(name + ".fsh[combined]", combined.fragmentSource(), SPIRVUtils.ShaderKind.FRAGMENT_SHADER);
            if (combined.hasGeometry()) {
               compile(name + ".gsh[combined]", combined.geometrySource(), SPIRVUtils.ShaderKind.GEOMETRY_SHADER);
            }
         }

         for (Map.Entry<String, VertexFormat> format : FORMATS.entrySet()) {
            compile(name + ".vsh[" + format.getKey() + "]", translation.vertexSource(format.getValue()), SPIRVUtils.ShaderKind.VERTEX_SHADER);
         }

         return null;
      } catch (RuntimeException e) {
         return e.getMessage() == null ? e.toString() : e.getMessage();
      }
   }

   private static void compile(String label, String source, SPIRVUtils.ShaderKind kind) {
      try {
         SPIRVUtils.compileShader(label, source, kind).free();
      } catch (RuntimeException e) {
         if (System.getProperty("actinium.dumpFailures") != null) {
            System.out.println("---- " + label + " ----\n" + source + "\n----");
         }
         throw e;
      }
   }

   private static String firstLine(String text) {
      String trimmed = text.strip();
      int newline = trimmed.indexOf('\n');
      return newline < 0 ? trimmed : trimmed.substring(0, newline) + " ...";
   }


   private static String geometryOf(String name) {
      return GEOMETRY.get(name);
   }

   private static void geometry(String name, String vertex, String geometry, String fragment) {
      GEOMETRY.put(name, geometry);
      pass(name, vertex, fragment);
   }

   private static void pass(String name, String vertex, String fragment) {
      CASES.add(new Case(name, vertex, fragment, name.startsWith("bound-attributes") ? Map.of("corner", 0, "tint", 1) : Map.of(), null));
   }

   private static void fail(String name, String expected, String vertex, String fragment) {
      CASES.add(new Case(name, vertex, fragment, Map.of(), expected));
   }

   private record Case(String name, String vertex, String fragment, Map<String, Integer> bindings, String expectedError) {
   }
}
