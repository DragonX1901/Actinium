#version 460
// VulkanMod's basic/terrain/terrain.vsh (LGPL-3.0), extended with the values Veil's buffers need.
// OUT_ALBEDO, OUT_NORMAL, OUT_LIGHT_UV and OUT_LIGHT_COLOR are defined for the buffers in use.

#include "light.glsl"
#include "fog.glsl"

layout (binding = 0) uniform UniformBufferObject {
    mat4 MVP;
    mat4 ModelViewMat;
};

layout (push_constant) uniform pushConstant {
    vec3 ModelOffset;
};

layout (binding = 3) uniform sampler2D Sampler2;

layout (location = 0) in ivec4 Position;
layout (location = 1) in uvec2 UV0;
layout (location = 2) in uint PackedColor;

layout (location = 0) out vec4 vertexColor;
layout (location = 1) out vec2 texCoord0;
layout (location = 2) out float vertexDistance;
layout (location = 3) out vec4 unlitColor;
layout (location = 4) out vec3 viewPosition;
layout (location = 5) out vec2 lightCoord;
layout (location = 6) out vec3 lightColor;

const float UV_INV = 1.0 / 32768.0;
const vec3 POSITION_INV = vec3(1.0 / 2048.0);

void main() {
    const vec3 baseOffset = bitfieldExtract(ivec3(gl_InstanceIndex) >> ivec3(0, 16, 8), 0, 8);
    const vec4 pos = vec4(fma(Position.xyz, POSITION_INV, ModelOffset + baseOffset), 1.0);
    gl_Position = MVP * pos;

    vertexDistance = fog_distance(pos.xyz, 0);
    texCoord0 = UV0 * UV_INV;

    const vec4 light = sample_lightmap2(Sampler2, Position.a);
    unlitColor = unpackUnorm4x8(PackedColor);
    vertexColor = unlitColor * light;

    viewPosition = (ModelViewMat * pos).xyz;
    lightCoord = clamp(vec2(Position.a & 0xFF, (Position.a >> 8) & 0xFF) / 256.0, vec2(0.5 / 16.0), vec2(15.5 / 16.0));
    lightColor = light.rgb;
}
