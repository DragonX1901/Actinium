#version 450
// VulkanMod's terrain.fsh and terrain_early_z.fsh (LGPL-3.0) in one, extended with Veil's buffers.

#ifdef SOLID
layout (early_fragment_tests) in;
#endif

#include "light.glsl"
#include "fog.glsl"

layout (binding = 2) uniform sampler2D Sampler0;

layout (binding = 1) uniform UBO {
    vec4 FogColor;
    float FogStart;
    float FogEnd;
    float AlphaCutout;
};

layout (location = 0) in vec4 vertexColor;
layout (location = 1) in vec2 texCoord0;
layout (location = 2) in float vertexDistance;
layout (location = 3) in vec4 unlitColor;
layout (location = 4) in vec3 viewPosition;
layout (location = 5) in vec2 lightCoord;
layout (location = 6) in vec3 lightColor;

layout (location = 0) out vec4 fragColor;
#ifdef OUT_ALBEDO
layout (location = OUT_ALBEDO) out vec4 albedoOut;
#endif
#ifdef OUT_NORMAL
layout (location = OUT_NORMAL) out vec4 normalOut;
#endif
#ifdef OUT_LIGHT_UV
layout (location = OUT_LIGHT_UV) out vec4 lightUvOut;
#endif
#ifdef OUT_LIGHT_COLOR
layout (location = OUT_LIGHT_COLOR) out vec4 lightColorOut;
#endif

void main() {
    const vec4 texel = texture(Sampler0, texCoord0);
    const vec4 color = texel * vertexColor;

    // The compressed vertices carry no normal, but every quad is flat, so its slope gives it exactly.
    // Derivatives have to be taken before the discard.
    vec3 normal = normalize(cross(dFdx(viewPosition), dFdy(viewPosition)));

#ifndef SOLID
    if (color.a < AlphaCutout) {
        discard;
    }
#endif

    fragColor = linear_fog(color, vertexDistance, FogStart, FogEnd, FogColor);

#ifdef OUT_ALBEDO
    albedoOut = texel * unlitColor;
#endif
#ifdef OUT_NORMAL
    // A visible face points at the camera, which sits at the origin of view space.
    normalOut = vec4(dot(normal, viewPosition) > 0.0 ? -normal : normal, 1.0);
#endif
#ifdef OUT_LIGHT_UV
    lightUvOut = vec4(lightCoord, 0.0, 1.0);
#endif
#ifdef OUT_LIGHT_COLOR
    lightColorOut = vec4(lightColor, 1.0);
#endif
}
