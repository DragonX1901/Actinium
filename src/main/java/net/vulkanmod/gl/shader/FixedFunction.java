package net.vulkanmod.gl.shader;

import java.util.Map;

final class FixedFunction {
   static final Map<String, String> STATE = Map.ofEntries(
      Map.entry("gl_LightSource", "vk_LightSource"),
      Map.entry("gl_LightModel", "vk_LightModel"),
      Map.entry("gl_FrontMaterial", "vk_FrontMaterial"),
      Map.entry("gl_BackMaterial", "vk_BackMaterial"),
      Map.entry("gl_FrontLightModelProduct", "vk_FrontLightModelProduct"),
      Map.entry("gl_BackLightModelProduct", "vk_BackLightModelProduct"),
      Map.entry("gl_FrontLightProduct", "vk_FrontLightProduct"),
      Map.entry("gl_BackLightProduct", "vk_BackLightProduct"),
      Map.entry("gl_ClipPlane", "vk_ClipPlane"),
      Map.entry("gl_Point", "vk_Point"),
      Map.entry("gl_EyePlaneS", "vk_EyePlaneS"),
      Map.entry("gl_EyePlaneT", "vk_EyePlaneT"),
      Map.entry("gl_EyePlaneR", "vk_EyePlaneR"),
      Map.entry("gl_EyePlaneQ", "vk_EyePlaneQ"),
      Map.entry("gl_ObjectPlaneS", "vk_ObjectPlaneS"),
      Map.entry("gl_ObjectPlaneT", "vk_ObjectPlaneT"),
      Map.entry("gl_ObjectPlaneR", "vk_ObjectPlaneR"),
      Map.entry("gl_ObjectPlaneQ", "vk_ObjectPlaneQ"),
      Map.entry("gl_TextureEnvColor", "vk_TextureEnvColor"),
      Map.entry("gl_DepthRange", "vk_DepthRange"),
      Map.entry("gl_NormalScale", "vk_NormalScale")
   );
   static final Map<String, String> CONSTANTS = Map.ofEntries(
      Map.entry("gl_MaxLights", "8"),
      Map.entry("gl_MaxClipPlanes", "8"),
      Map.entry("gl_MaxTextureUnits", "8"),
      Map.entry("gl_MaxTextureCoords", "8"),
      Map.entry("gl_MaxClipDistances", "8")
   );

   static final String DECLARATIONS = """
      struct vk_LightSourceParameters { vec4 ambient; vec4 diffuse; vec4 specular; vec4 position; vec4 halfVector; vec3 spotDirection; float spotExponent; float spotCutoff; float spotCosCutoff; float constantAttenuation; float linearAttenuation; float quadraticAttenuation; };
      struct vk_MaterialParameters { vec4 emission; vec4 ambient; vec4 diffuse; vec4 specular; float shininess; };
      struct vk_LightModelParameters { vec4 ambient; };
      struct vk_LightModelProducts { vec4 sceneColor; };
      struct vk_LightProducts { vec4 ambient; vec4 diffuse; vec4 specular; };
      struct vk_PointParameters { float size; float sizeMin; float sizeMax; float fadeThresholdSize; float distanceConstantAttenuation; float distanceLinearAttenuation; float distanceQuadraticAttenuation; };
      struct vk_DepthRangeParameters { float near; float far; float diff; };
      vk_LightSourceParameters vk_LightSource[8];
      vk_LightModelParameters vk_LightModel;
      vk_MaterialParameters vk_FrontMaterial;
      vk_MaterialParameters vk_BackMaterial;
      vk_LightModelProducts vk_FrontLightModelProduct;
      vk_LightModelProducts vk_BackLightModelProduct;
      vk_LightProducts vk_FrontLightProduct[8];
      vk_LightProducts vk_BackLightProduct[8];
      vec4 vk_ClipPlane[8];
      vk_PointParameters vk_Point;
      vec4 vk_EyePlaneS[8];
      vec4 vk_EyePlaneT[8];
      vec4 vk_EyePlaneR[8];
      vec4 vk_EyePlaneQ[8];
      vec4 vk_ObjectPlaneS[8];
      vec4 vk_ObjectPlaneT[8];
      vec4 vk_ObjectPlaneR[8];
      vec4 vk_ObjectPlaneQ[8];
      vec4 vk_TextureEnvColor[8];
      vk_DepthRangeParameters vk_DepthRange;
      float vk_NormalScale;
      void vk_initFixedFunction() {
         for (int i = 0; i < 8; i++) {
            vk_LightSource[i] = vk_LightSourceParameters(vec4(0.0, 0.0, 0.0, 1.0), vec4(0.0, 0.0, 0.0, 1.0), vec4(0.0, 0.0, 0.0, 1.0), vec4(0.0, 0.0, 1.0, 0.0), vec4(0.0, 0.0, 1.0, 0.0), vec3(0.0, 0.0, -1.0), 0.0, 180.0, -1.0, 1.0, 0.0, 0.0);
            vk_ClipPlane[i] = vec4(0.0);
            vk_EyePlaneS[i] = vec4(1.0, 0.0, 0.0, 0.0);
            vk_EyePlaneT[i] = vec4(0.0, 1.0, 0.0, 0.0);
            vk_EyePlaneR[i] = vec4(0.0);
            vk_EyePlaneQ[i] = vec4(0.0);
            vk_ObjectPlaneS[i] = vec4(1.0, 0.0, 0.0, 0.0);
            vk_ObjectPlaneT[i] = vec4(0.0, 1.0, 0.0, 0.0);
            vk_ObjectPlaneR[i] = vec4(0.0);
            vk_ObjectPlaneQ[i] = vec4(0.0);
            vk_TextureEnvColor[i] = vec4(0.0);
         }
         vk_LightSource[0].diffuse = vec4(0.6, 0.6, 0.6, 1.0);
         vk_LightSource[0].position = vec4(vk_Light0Direction, 0.0);
         vk_LightSource[0].halfVector = vec4(normalize(vk_Light0Direction + vec3(0.0, 0.0, 1.0)), 0.0);
         vk_LightSource[1].diffuse = vec4(0.6, 0.6, 0.6, 1.0);
         vk_LightSource[1].position = vec4(vk_Light1Direction, 0.0);
         vk_LightSource[1].halfVector = vec4(normalize(vk_Light1Direction + vec3(0.0, 0.0, 1.0)), 0.0);
         vk_LightModel.ambient = vec4(0.4, 0.4, 0.4, 1.0);
         vk_FrontMaterial = vk_MaterialParameters(vec4(0.0, 0.0, 0.0, 1.0), vec4(0.2, 0.2, 0.2, 1.0), vec4(0.8, 0.8, 0.8, 1.0), vec4(0.0, 0.0, 0.0, 1.0), 0.0);
         vk_BackMaterial = vk_FrontMaterial;
         vk_FrontLightModelProduct.sceneColor = vk_FrontMaterial.emission + vk_FrontMaterial.ambient * vk_LightModel.ambient;
         vk_BackLightModelProduct.sceneColor = vk_FrontLightModelProduct.sceneColor;
         for (int i = 0; i < 8; i++) {
            vk_FrontLightProduct[i] = vk_LightProducts(vk_FrontMaterial.ambient * vk_LightSource[i].ambient, vk_FrontMaterial.diffuse * vk_LightSource[i].diffuse, vk_FrontMaterial.specular * vk_LightSource[i].specular);
            vk_BackLightProduct[i] = vk_FrontLightProduct[i];
         }
         vk_Point = vk_PointParameters(1.0, 0.0, 64.0, 1.0, 1.0, 0.0, 0.0);
         vk_DepthRange = vk_DepthRangeParameters(0.0, 1.0, 1.0);
         vk_NormalScale = 1.0;
      }
      """;

   private FixedFunction() {
   }
}
