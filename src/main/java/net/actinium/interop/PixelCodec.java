package net.actinium.interop;

import net.vulkanmod.gl.TypedImage;
import org.lwjgl.system.MemoryUtil;

import static org.lwjgl.vulkan.VK10.*;

final class PixelCodec {
    private static final int GL_BGRA = 0x80E1;
    private static final int GL_BGR = 0x80E0;

    private PixelCodec() {
    }

    static boolean supports(int vkFormat) {
        return channels(vkFormat) != 0 || integer(vkFormat);
    }

    static boolean integer(int vkFormat) {
        return TypedImage.kindOf(vkFormat) != 'f';
    }

    static boolean integerFormat(int format) {
        return format == GLPixelConverter.GL_RG_INTEGER || format >= GLPixelConverter.GL_RED_INTEGER && format <= GLPixelConverter.GL_BGRA_INTEGER;
    }

    static void loadInteger(int vkFormat, long address, long[] out) {
        out[0] = out[1] = out[2] = 0L;
        out[3] = 1L;
        if (vkFormat == VK_FORMAT_A2B10G10R10_UINT_PACK32) {
            int bits = MemoryUtil.memGetInt(address);
            out[0] = bits & 0x3FF;
            out[1] = bits >>> 10 & 0x3FF;
            out[2] = bits >>> 20 & 0x3FF;
            out[3] = bits >>> 30;
            return;
        }
        int count = TypedImage.components(vkFormat);
        int size = TypedImage.texelBytes(vkFormat) / count;
        boolean signed = TypedImage.kindOf(vkFormat) == 'i';
        for (int c = 0; c < count; c++) {
            long at = address + (long) c * size;
            long value = switch (size) {
                case 1 -> MemoryUtil.memGetByte(at);
                case 2 -> MemoryUtil.memGetShort(at);
                default -> MemoryUtil.memGetInt(at);
            };
            out[c] = signed ? value : value & 0xFFFFFFFFL >>> 32 - size * 8;
        }
    }

    static boolean storeInteger(int format, int type, long address, long[] in) {
        if (format == GLPixelConverter.GL_BGR_INTEGER || format == GLPixelConverter.GL_BGRA_INTEGER) {
            long red = in[0];
            in[0] = in[2];
            in[2] = red;
        }
        if (type == 0x8368) {
            MemoryUtil.memPutInt(address, (int) (Math.clamp(in[0], 0L, 1023L) | Math.clamp(in[1], 0L, 1023L) << 10
                    | Math.clamp(in[2], 0L, 1023L) << 20 | Math.clamp(in[3], 0L, 3L) << 30));
            return true;
        }
        int size = typeBytes(type);
        if (size == 0 || type == GLPixelConverter.GL_FLOAT || type == GLPixelConverter.GL_HALF_FLOAT) {
            return false;
        }
        boolean signed = type == GLPixelConverter.GL_BYTE || type == GLPixelConverter.GL_SHORT || type == GLPixelConverter.GL_INT;
        long max = (1L << size * 8 - (signed ? 1 : 0)) - 1L;
        long min = signed ? -max - 1L : 0L;
        int first = format == GLPixelConverter.GL_GREEN_INTEGER ? 1 : format == GLPixelConverter.GL_BLUE_INTEGER ? 2 : 0;
        for (int c = 0; c < GLPixelConverter.components(format); c++) {
            long value = Math.clamp(in[first + c], min, max);
            long at = address + (long) c * size;
            switch (size) {
                case 1 -> MemoryUtil.memPutByte(at, (byte) value);
                case 2 -> MemoryUtil.memPutShort(at, (short) value);
                default -> MemoryUtil.memPutInt(at, (int) value);
            }
        }
        return true;
    }

    static int channels(int vkFormat) {
        return switch (vkFormat) {
            case VK_FORMAT_R8_UNORM, VK_FORMAT_R8_SNORM, VK_FORMAT_R16_UNORM, VK_FORMAT_R16_SFLOAT, VK_FORMAT_R32_SFLOAT,
                 VK_FORMAT_D16_UNORM, VK_FORMAT_X8_D24_UNORM_PACK32, VK_FORMAT_D24_UNORM_S8_UINT, VK_FORMAT_D32_SFLOAT, VK_FORMAT_D32_SFLOAT_S8_UINT -> 1;
            case VK_FORMAT_R8G8_UNORM, VK_FORMAT_R8G8_SNORM, VK_FORMAT_R16G16_UNORM, VK_FORMAT_R16G16_SFLOAT,
                 VK_FORMAT_R32G32_SFLOAT -> 2;
            case VK_FORMAT_B10G11R11_UFLOAT_PACK32 -> 3;
            case VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_R8G8B8A8_SRGB, VK_FORMAT_R8G8B8A8_SNORM, VK_FORMAT_B8G8R8A8_UNORM,
                 VK_FORMAT_B8G8R8A8_SRGB, VK_FORMAT_R16G16B16A16_UNORM, VK_FORMAT_R16G16B16A16_SFLOAT,
                 VK_FORMAT_R32G32B32A32_SFLOAT, VK_FORMAT_A2B10G10R10_UNORM_PACK32 -> 4;
            default -> 0;
        };
    }

    private static int componentType(int vkFormat) {
        return switch (vkFormat) {
            case VK_FORMAT_R8_UNORM, VK_FORMAT_R8G8_UNORM, VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_R8G8B8A8_SRGB,
                 VK_FORMAT_B8G8R8A8_UNORM, VK_FORMAT_B8G8R8A8_SRGB -> GLPixelConverter.GL_UNSIGNED_BYTE;
            case VK_FORMAT_R8_SNORM, VK_FORMAT_R8G8_SNORM, VK_FORMAT_R8G8B8A8_SNORM -> GLPixelConverter.GL_BYTE;
            case VK_FORMAT_R16_UNORM, VK_FORMAT_R16G16_UNORM, VK_FORMAT_R16G16B16A16_UNORM, VK_FORMAT_D16_UNORM ->
                    GLPixelConverter.GL_UNSIGNED_SHORT;
            case VK_FORMAT_R16_SFLOAT, VK_FORMAT_R16G16_SFLOAT, VK_FORMAT_R16G16B16A16_SFLOAT -> GLPixelConverter.GL_HALF_FLOAT;
            case VK_FORMAT_R32_SFLOAT, VK_FORMAT_R32G32_SFLOAT, VK_FORMAT_R32G32B32A32_SFLOAT, VK_FORMAT_D32_SFLOAT,
                 VK_FORMAT_D32_SFLOAT_S8_UINT -> GLPixelConverter.GL_FLOAT;
            default -> 0;
        };
    }

    static boolean sameLayout(int vkFormat, int format, int type) {
        return switch (vkFormat) {
            case VK_FORMAT_B10G11R11_UFLOAT_PACK32 -> type == 0x8C3B;
            case VK_FORMAT_A2B10G10R10_UNORM_PACK32 -> type == 0x8368 && format == GLPixelConverter.GL_RGBA;
            case VK_FORMAT_B8G8R8A8_UNORM, VK_FORMAT_B8G8R8A8_SRGB -> false;
            default -> componentType(vkFormat) == type && channels(vkFormat) == GLPixelConverter.components(format)
                    && format != GL_BGRA && format != GL_BGR;
        };
    }

    static int bytes(int vkFormat) {
        return vkFormat == VK_FORMAT_D32_SFLOAT_S8_UINT ? 4 : TypedImage.texelBytes(vkFormat);
    }

    private static boolean depth24(int vkFormat) {
        return vkFormat == VK_FORMAT_X8_D24_UNORM_PACK32 || vkFormat == VK_FORMAT_D24_UNORM_S8_UINT;
    }

    static void load(int vkFormat, long address, float[] out) {
        out[0] = out[1] = out[2] = 0.0f;
        out[3] = 1.0f;
        if (depth24(vkFormat)) {
            out[0] = (float) ((MemoryUtil.memGetInt(address) & 0xFFFFFF) / 16777215.0);
            return;
        }
        if (vkFormat == VK_FORMAT_B10G11R11_UFLOAT_PACK32) {
            int bits = MemoryUtil.memGetInt(address);
            out[0] = smallFloat(bits & 0x7FF, 6);
            out[1] = smallFloat(bits >>> 11 & 0x7FF, 6);
            out[2] = smallFloat(bits >>> 22, 5);
            return;
        }
        if (vkFormat == VK_FORMAT_A2B10G10R10_UNORM_PACK32) {
            int bits = MemoryUtil.memGetInt(address);
            out[0] = (bits & 0x3FF) / 1023.0f;
            out[1] = (bits >>> 10 & 0x3FF) / 1023.0f;
            out[2] = (bits >>> 20 & 0x3FF) / 1023.0f;
            out[3] = (bits >>> 30) / 3.0f;
            return;
        }
        int type = componentType(vkFormat);
        int size = typeBytes(type);
        for (int c = 0; c < channels(vkFormat); c++) {
            out[c] = get(address + (long) c * size, type);
        }
        if (vkFormat == VK_FORMAT_B8G8R8A8_UNORM || vkFormat == VK_FORMAT_B8G8R8A8_SRGB) {
            swapRedBlue(out);
        }
    }

    static void store(int vkFormat, long address, float[] in) {
        if (depth24(vkFormat)) {
            MemoryUtil.memPutInt(address, (int) Math.round(Math.clamp((double) in[0], 0.0, 1.0) * 16777215.0));
            return;
        }
        if (vkFormat == VK_FORMAT_B10G11R11_UFLOAT_PACK32) {
            MemoryUtil.memPutInt(address, packSmall(in[0], 6) | packSmall(in[1], 6) << 11 | packSmall(in[2], 5) << 22);
            return;
        }
        if (vkFormat == VK_FORMAT_A2B10G10R10_UNORM_PACK32) {
            MemoryUtil.memPutInt(address, unorm(in[0], 1023) | unorm(in[1], 1023) << 10 | unorm(in[2], 1023) << 20 | unorm(in[3], 3) << 30);
            return;
        }
        if (vkFormat == VK_FORMAT_B8G8R8A8_UNORM || vkFormat == VK_FORMAT_B8G8R8A8_SRGB) {
            swapRedBlue(in);
        }
        int type = componentType(vkFormat);
        int size = typeBytes(type);
        for (int c = 0; c < channels(vkFormat); c++) {
            put(address + (long) c * size, type, in[c]);
        }
    }

    static boolean loadGL(int format, int type, long address, float[] out) {
        int size = typeBytes(type);
        if (size == 0) {
            return loadPacked(format, type, address, out);
        }
        int count = GLPixelConverter.components(format);
        float c0 = get(address, type);
        out[0] = c0;
        out[1] = count > 1 ? get(address + size, type) : 0.0f;
        out[2] = count > 2 ? get(address + 2L * size, type) : 0.0f;
        out[3] = count > 3 ? get(address + 3L * size, type) : 1.0f;
        switch (format) {
            case GL_BGR, GL_BGRA -> swapRedBlue(out);
            case GLPixelConverter.GL_LUMINANCE -> out[1] = out[2] = c0;
            case GLPixelConverter.GL_LUMINANCE_ALPHA -> {
                out[3] = out[1];
                out[1] = out[2] = c0;
            }
            case GLPixelConverter.GL_ALPHA -> {
                out[0] = 0.0f;
                out[3] = c0;
            }
            default -> {
            }
        }
        return true;
    }

    private static boolean loadPacked(int format, int type, long address, float[] out) {
        switch (type) {
            case 0x84FA -> {
                out[0] = (MemoryUtil.memGetInt(address) >>> 8) / 16777215.0f;
                out[1] = out[2] = 0.0f;
                out[3] = 1.0f;
            }
            case 0x8C3B -> load(VK_FORMAT_B10G11R11_UFLOAT_PACK32, address, out);
            case 0x8368 -> load(VK_FORMAT_A2B10G10R10_UNORM_PACK32, address, out);
            case GLPixelConverter.GL_UNSIGNED_INT_8_8_8_8, GLPixelConverter.GL_UNSIGNED_INT_8_8_8_8_REV -> {
                int bits = MemoryUtil.memGetInt(address);
                bits = type == GLPixelConverter.GL_UNSIGNED_INT_8_8_8_8 ? Integer.reverseBytes(bits) : bits;
                for (int c = 0; c < 4; c++) {
                    out[c] = (bits >>> c * 8 & 0xFF) / 255.0f;
                }
            }
            default -> {
                return false;
            }
        }
        if (format == GL_BGRA) {
            swapRedBlue(out);
        }
        return true;
    }

    static boolean storeGL(int format, int type, long address, float[] in) {
        if (format == GL_BGR || format == GL_BGRA) {
            swapRedBlue(in);
        }
        int size = typeBytes(type);
        if (size == 0) {
            switch (type) {
                case 0x8C3B -> store(VK_FORMAT_B10G11R11_UFLOAT_PACK32, address, in);
                case 0x8368 -> store(VK_FORMAT_A2B10G10R10_UNORM_PACK32, address, in);
                case GLPixelConverter.GL_UNSIGNED_INT_8_8_8_8, GLPixelConverter.GL_UNSIGNED_INT_8_8_8_8_REV -> {
                    int bits = unorm(in[0], 255) | unorm(in[1], 255) << 8 | unorm(in[2], 255) << 16 | unorm(in[3], 255) << 24;
                    MemoryUtil.memPutInt(address, type == GLPixelConverter.GL_UNSIGNED_INT_8_8_8_8 ? Integer.reverseBytes(bits) : bits);
                }
                default -> {
                    return false;
                }
            }
            return true;
        }
        int first = switch (format) {
            case GLPixelConverter.GL_GREEN -> 1;
            case GLPixelConverter.GL_BLUE -> 2;
            case GLPixelConverter.GL_ALPHA -> 3;
            default -> 0;
        };
        for (int c = 0; c < GLPixelConverter.components(format); c++) {
            put(address + (long) c * size, type, in[Math.min(3, first + c)]);
        }
        return true;
    }

    private static int typeBytes(int type) {
        return switch (type) {
            case GLPixelConverter.GL_BYTE, GLPixelConverter.GL_UNSIGNED_BYTE -> 1;
            case GLPixelConverter.GL_SHORT, GLPixelConverter.GL_UNSIGNED_SHORT, GLPixelConverter.GL_HALF_FLOAT -> 2;
            case GLPixelConverter.GL_INT, GLPixelConverter.GL_UNSIGNED_INT, GLPixelConverter.GL_FLOAT -> 4;
            default -> 0;
        };
    }

    private static float get(long address, int type) {
        return switch (type) {
            case GLPixelConverter.GL_UNSIGNED_BYTE -> (MemoryUtil.memGetByte(address) & 0xFF) / 255.0f;
            case GLPixelConverter.GL_BYTE -> Math.max(-1.0f, MemoryUtil.memGetByte(address) / 127.0f);
            case GLPixelConverter.GL_UNSIGNED_SHORT -> (MemoryUtil.memGetShort(address) & 0xFFFF) / 65535.0f;
            case GLPixelConverter.GL_SHORT -> Math.max(-1.0f, MemoryUtil.memGetShort(address) / 32767.0f);
            case GLPixelConverter.GL_HALF_FLOAT -> Float.float16ToFloat(MemoryUtil.memGetShort(address));
            case GLPixelConverter.GL_FLOAT -> MemoryUtil.memGetFloat(address);
            case GLPixelConverter.GL_UNSIGNED_INT -> (float) ((MemoryUtil.memGetInt(address) & 0xFFFFFFFFL) / 4294967295.0);
            default -> Math.max(-1.0f, MemoryUtil.memGetInt(address) / 2147483647.0f);
        };
    }

    private static void put(long address, int type, float value) {
        switch (type) {
            case GLPixelConverter.GL_UNSIGNED_BYTE -> MemoryUtil.memPutByte(address, (byte) unorm(value, 255));
            case GLPixelConverter.GL_BYTE -> MemoryUtil.memPutByte(address, (byte) Math.round(Math.clamp(value, -1.0f, 1.0f) * 127.0f));
            case GLPixelConverter.GL_UNSIGNED_SHORT -> MemoryUtil.memPutShort(address, (short) unorm(value, 65535));
            case GLPixelConverter.GL_SHORT -> MemoryUtil.memPutShort(address, (short) Math.round(Math.clamp(value, -1.0f, 1.0f) * 32767.0f));
            case GLPixelConverter.GL_HALF_FLOAT -> MemoryUtil.memPutShort(address, Float.floatToFloat16(value));
            case GLPixelConverter.GL_FLOAT -> MemoryUtil.memPutFloat(address, value);
            case GLPixelConverter.GL_UNSIGNED_INT -> MemoryUtil.memPutInt(address, (int) (long) (Math.clamp((double) value, 0.0, 1.0) * 4294967295.0));
            default -> MemoryUtil.memPutInt(address, (int) (Math.clamp((double) value, -1.0, 1.0) * 2147483647.0));
        }
    }

    private static int unorm(float value, int max) {
        return Math.round(Math.clamp(value, 0.0f, 1.0f) * max);
    }

    private static float smallFloat(int bits, int mantissaBits) {
        int exponent = bits >>> mantissaBits;
        int mantissa = bits & (1 << mantissaBits) - 1;
        return Float.float16ToFloat((short) (exponent << 10 | mantissa << 10 - mantissaBits));
    }

    private static int packSmall(float value, int mantissaBits) {
        int half = value > 0.0f ? Float.floatToFloat16(value) & 0x7FFF : 0;
        return half >>> 10 - mantissaBits;
    }

    private static void swapRedBlue(float[] texel) {
        float red = texel[0];
        texel[0] = texel[2];
        texel[2] = red;
    }
}
