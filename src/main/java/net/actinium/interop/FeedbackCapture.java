package net.actinium.interop;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class FeedbackCapture {
    private static final Pattern OUTPUT = Pattern.compile("\\bout\\s+(?:(?:highp|mediump|lowp)\\s+)?(\\w+)\\s+(\\w+)\\s*(?:\\[\\s*(\\d+)\\s*])?\\s*;");
    private static final Pattern BLOCK = Pattern.compile("\\bout\\s+(\\w+)\\s*\\{([^}]*)}\\s*(\\w+)?\\s*;");
    private static final Pattern MEMBER = Pattern.compile("(\\w+)\\s+(\\w+)\\s*(?:\\[\\s*(\\d+)\\s*])?\\s*;");
    private static final Pattern LOCATED = Pattern.compile("\\blocation\\s*=\\s*(\\d+)[^;{]*\\bout\\s+(\\w+)[^;\\[{]*(?:\\[\\s*(\\d+)\\s*])?");
    private static final Pattern MAIN = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void)?\\s*\\)");
    private static final Pattern VERTEX_TYPE = Pattern.compile("(?:float|int|uint)|[iu]?vec[234]|mat[234](?:x[234])?");
    private static final String INNER_CALL = "    actiniumMain();\n";
    private static final String EMIT = "{ gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5; EmitVertex(); }";

    record Captured(String source, int[] strides) {
    }

    private record Output(String expression, String type, int count) {
        int columns() {
            return type.startsWith("mat") ? type.charAt(3) - '0' : 1;
        }

        int components() {
            char last = type.charAt(type.length() - 1);
            return columns() * (Character.isDigit(last) ? last - '0' : 1);
        }

        int bytes() {
            return components() * Math.max(1, count) * Float.BYTES;
        }

        int locations() {
            return columns() * Math.max(1, count);
        }
    }

    private FeedbackCapture() {
    }

    static Captured vertex(String source, String[] varyings, boolean separate) {
        StringBuilder writes = new StringBuilder();
        List<Integer> strides = new ArrayList<>();
        String declared = declare(source, varyings, separate, writes, strides);
        int call = declared.lastIndexOf(INNER_CALL);
        if (call >= 0) {
            int after = call + INNER_CALL.length();
            declared = declared.substring(0, after) + writes + declared.substring(after);
        } else {
            declared = MAIN.matcher(declared).replaceFirst("void actiniumMain()") + "\nvoid main() {\n" + INNER_CALL + writes + "}\n";
        }
        return new Captured(declared, toArray(strides));
    }

    static Captured geometry(String source, String[] varyings, boolean separate) {
        StringBuilder writes = new StringBuilder();
        List<Integer> strides = new ArrayList<>();
        String declared = declare(source, varyings, separate, writes, strides);
        return new Captured(declared.replace(EMIT, "{\n" + writes + EMIT + "\n}"), toArray(strides));
    }

    private static int[] toArray(List<Integer> strides) {
        return strides.stream().mapToInt(Integer::intValue).toArray();
    }

    private static String declare(String source, String[] varyings, boolean separate, StringBuilder writes, List<Integer> strides) {
        List<Output> outputs = new ArrayList<>();
        List<int[]> places = new ArrayList<>();
        strides.add(0);
        for (String name : varyings) {
            int buffer = strides.size() - 1;
            if (name.equals("gl_NextBuffer")) {
                strides.add(0);
                continue;
            }
            if (name.startsWith("gl_SkipComponents")) {
                strides.set(buffer, strides.get(buffer) + (name.charAt(name.length() - 1) - '0') * Float.BYTES);
                continue;
            }
            Output output = find(source, name);
            if (separate && !outputs.isEmpty()) {
                strides.add(0);
                buffer++;
            }
            outputs.add(output);
            places.add(new int[]{buffer, strides.get(buffer)});
            strides.set(buffer, strides.get(buffer) + output.bytes());
        }
        if (strides.size() > TransformFeedback.MAX_BUFFERS) {
            throw new IllegalStateException("captures into " + strides.size() + " transform feedback buffers; " + TransformFeedback.MAX_BUFFERS + " are supported");
        }

        StringBuilder declarations = new StringBuilder();
        int location = firstFreeLocation(source);
        for (int i = 0; i < outputs.size(); i++) {
            Output output = outputs.get(i);
            int buffer = places.get(i)[0];
            String name = "actiniumCapture" + i;
            declarations.append("layout(location = ").append(location)
                    .append(", xfb_buffer = ").append(buffer)
                    .append(", xfb_offset = ").append(places.get(i)[1])
                    .append(", xfb_stride = ").append(strides.get(buffer))
                    .append(") flat out ").append(output.type()).append(' ').append(name)
                    .append(output.count() > 0 ? "[" + output.count() + "]" : "").append(";\n");
            writes.append("    ").append(name).append(" = ").append(output.expression()).append(";\n");
            location += output.locations();
        }
        Matcher main = MAIN.matcher(source);
        int at = 0;
        while (main.find()) {
            at = main.start();
        }
        return source.substring(0, at) + declarations + source.substring(at);
    }

    private static int firstFreeLocation(String source) {
        int next = 0;
        Matcher located = LOCATED.matcher(source);
        while (located.find()) {
            Output output = new Output("", located.group(2), located.group(3) == null ? 0 : Integer.parseInt(located.group(3)));
            next = Math.max(next, Integer.parseInt(located.group(1)) + output.locations());
        }
        return next;
    }

    private static Output find(String source, String name) {
        int bracket = name.indexOf('[');
        String base = bracket < 0 ? name : name.substring(0, bracket);
        switch (base) {
            case "gl_Position" -> {
                return new Output(name, "vec4", 0);
            }
            case "gl_PointSize" -> {
                return new Output(name, "float", 0);
            }
            default -> {
            }
        }
        Matcher output = OUTPUT.matcher(source);
        while (output.find()) {
            if (output.group(2).equals(base)) {
                return output(name, base, bracket >= 0, output.group(1), output.group(3));
            }
        }
        String member = base.substring(base.lastIndexOf('.') + 1);
        Matcher block = BLOCK.matcher(source);
        while (block.find()) {
            Matcher members = MEMBER.matcher(block.group(2));
            while (members.find()) {
                if (members.group(2).equals(member) && (base.equals(member) || base.startsWith(block.group(1) + "."))) {
                    String path = (block.group(3) == null ? "" : block.group(3) + ".") + member + (bracket < 0 ? "" : name.substring(bracket));
                    return output(path, name, bracket >= 0, members.group(1), members.group(3));
                }
            }
        }
        throw new IllegalStateException("captures '" + name + "', which the last vertex stage does not output");
    }

    private static Output output(String expression, String name, boolean element, String type, String length) {
        if (!VERTEX_TYPE.matcher(type).matches()) {
            throw new IllegalStateException("captures '" + name + "' of type " + type + ", which cannot be captured");
        }
        return new Output(expression, type, element || length == null ? 0 : Integer.parseInt(length));
    }
}
