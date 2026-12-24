package net.actinium.interop;

import net.actinium.core.GlslPatcher;
import net.actinium.core.ShaderCompiler;
import net.actinium.core.ShaderUniforms;
import net.actinium.core.SpirvCache;
import net.vulkanmod.gl.shader.GlslTranslator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

final class ConversionCache {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/ConversionCache");
    private static final int FORMAT = 1;

    private static byte[] stamp;

    record Conversion(GlslPatcher.ProgramInterface iface, String vertexKey, String fragmentKey,
                      Map<Integer, String> inputKinds, Map<Integer, String> inputSemantics) {
    }

    private ConversionCache() {
    }

    static String key(Map<ShaderCompiler.Stage, String> sources, Map<String, Integer> boundAttributes) {
        MessageDigest digest = sha256();
        digest.update(stamp());
        for (Map.Entry<ShaderCompiler.Stage, String> source : sources.entrySet()) {
            byte[] text = source.getValue().getBytes(StandardCharsets.UTF_8);
            digest.update((source.getKey().name() + ' ' + text.length + '\n').getBytes(StandardCharsets.UTF_8));
            digest.update(text);
        }
        digest.update(new TreeMap<>(boundAttributes).toString().getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest.digest());
    }

    private static synchronized byte[] stamp() {
        if (stamp == null) {
            MessageDigest digest = sha256();
            digest.update((byte) FORMAT);
            for (Class<?> type : new Class<?>[]{GlslPatcher.class, ShaderUniforms.class, GlslTranslator.class, ShaderConverter.class}) {
                try (InputStream code = type.getResourceAsStream(type.getSimpleName() + ".class")) {
                    if (code != null) {
                        digest.update(code.readAllBytes());
                    }
                } catch (IOException e) {
                    LOGGER.debug("Could not read {}", type, e);
                }
            }
            stamp = digest.digest();
        }
        return stamp;
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError("SHA-256 is mandatory on every JRE", e);
        }
    }

    static Conversion load(SpirvCache disk, String key) {
        byte[] bytes = disk.loadConversion(key);
        if (bytes == null) {
            return null;
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            String vertexKey = in.readUTF();
            String fragmentKey = in.readUTF();
            List<GlslPatcher.UniformMember> members = new ArrayList<>();
            for (int left = in.readInt(); left > 0; left--) {
                members.add(new GlslPatcher.UniformMember(in.readUTF(), in.readUTF(), in.readInt(), in.readInt(), in.readInt()));
            }
            int blockSize = in.readInt();
            List<GlslPatcher.Sampler> samplers = new ArrayList<>();
            for (int left = in.readInt(); left > 0; left--) {
                samplers.add(new GlslPatcher.Sampler(in.readUTF(), in.readUTF(), in.readInt(), in.readInt(), in.readBoolean()));
            }
            List<GlslPatcher.BufferBlock> blocks = new ArrayList<>();
            for (int left = in.readInt(); left > 0; left--) {
                blocks.add(new GlslPatcher.BufferBlock(in.readUTF(), in.readBoolean(), in.readInt(), in.readInt(), in.readInt()));
            }
            Map<String, Integer> attributes = new LinkedHashMap<>();
            for (int left = in.readInt(); left > 0; left--) {
                attributes.put(in.readUTF(), in.readInt());
            }
            Map<String, double[]> defaults = new LinkedHashMap<>();
            for (int left = in.readInt(); left > 0; left--) {
                String name = in.readUTF();
                double[] values = new double[in.readInt()];
                for (int i = 0; i < values.length; i++) {
                    values[i] = in.readDouble();
                }
                defaults.put(name, values);
            }
            return new Conversion(new GlslPatcher.ProgramInterface(members, blockSize, samplers, blocks, attributes, Map.of(), Map.of(), defaults),
                    vertexKey, fragmentKey, readSlots(in), readSlots(in));
        } catch (IOException e) {
            LOGGER.debug("Ignoring the cached conversion {}", key, e);
            return null;
        }
    }

    static void store(SpirvCache disk, String key, Conversion conversion) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(4096);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            GlslPatcher.ProgramInterface iface = conversion.iface();
            out.writeUTF(conversion.vertexKey());
            out.writeUTF(conversion.fragmentKey());
            out.writeInt(iface.uniformBlock().size());
            for (GlslPatcher.UniformMember member : iface.uniformBlock()) {
                out.writeUTF(member.type());
                out.writeUTF(member.name());
                out.writeInt(member.arraySize());
                out.writeInt(member.offsetBytes());
                out.writeInt(member.sizeBytes());
            }
            out.writeInt(iface.uniformBlockSize());
            out.writeInt(iface.samplers().size());
            for (GlslPatcher.Sampler sampler : iface.samplers()) {
                out.writeUTF(sampler.type());
                out.writeUTF(sampler.name());
                out.writeInt(sampler.binding());
                out.writeInt(sampler.count());
                out.writeBoolean(sampler.storage());
            }
            out.writeInt(iface.blocks().size());
            for (GlslPatcher.BufferBlock block : iface.blocks()) {
                out.writeUTF(block.name());
                out.writeBoolean(block.storage());
                out.writeInt(block.point());
                out.writeInt(block.size());
                out.writeInt(block.binding());
            }
            out.writeInt(iface.attributes().size());
            for (Map.Entry<String, Integer> attribute : iface.attributes().entrySet()) {
                out.writeUTF(attribute.getKey());
                out.writeInt(attribute.getValue());
            }
            out.writeInt(iface.defaults().size());
            for (Map.Entry<String, double[]> initial : iface.defaults().entrySet()) {
                out.writeUTF(initial.getKey());
                out.writeInt(initial.getValue().length);
                for (double value : initial.getValue()) {
                    out.writeDouble(value);
                }
            }
            writeSlots(out, conversion.inputKinds());
            writeSlots(out, conversion.inputSemantics());
        } catch (IOException e) {
            LOGGER.debug("Could not store the conversion {}", key, e);
            return;
        }
        disk.storeConversion(key, bytes.toByteArray());
    }

    private static Map<Integer, String> readSlots(DataInputStream in) throws IOException {
        Map<Integer, String> slots = new LinkedHashMap<>();
        for (int left = in.readInt(); left > 0; left--) {
            slots.put(in.readInt(), in.readUTF());
        }
        return slots;
    }

    private static void writeSlots(DataOutputStream out, Map<Integer, String> slots) throws IOException {
        out.writeInt(slots.size());
        for (Map.Entry<Integer, String> slot : slots.entrySet()) {
            out.writeInt(slot.getKey());
            out.writeUTF(slot.getValue());
        }
    }
}
