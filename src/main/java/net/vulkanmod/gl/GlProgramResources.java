package net.vulkanmod.gl;

import java.util.ArrayList;
import java.util.List;
import net.vulkanmod.gl.shader.BlockMember;
import net.vulkanmod.gl.shader.GlslTranslator;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;

public final class GlProgramResources {
   private static final int NONE = -1;

   private final GlProgramConverter converter;
   private final List<Variable> uniforms = new ArrayList<>();
   private final List<Variable> bufferVariables = new ArrayList<>();
   private final List<Variable> inputs = new ArrayList<>();

   GlProgramResources(GlProgramConverter converter) {
      this.converter = converter;
      for (int i = 0; i < converter.plainUniformCount(); i++) {
         GlProgramConverter.ActiveVariable uniform = converter.activeUniform(i);
         this.uniforms.add(new Variable(uniform.name(), uniform.glType(), uniform.size(), NONE, NONE, NONE, NONE, false, converter.uniformLocation(uniform.name())));
      }

      this.addMembers(this.uniforms, false);
      this.addMembers(this.bufferVariables, true);
      for (int i = 0; i < converter.attributeNames().size(); i++) {
         GlProgramConverter.ActiveVariable attribute = converter.activeAttribute(i);
         this.inputs.add(new Variable(attribute.name(), attribute.glType(), attribute.size(), NONE, NONE, NONE, NONE, false, converter.attributeLocation(attribute.name())));
      }
   }

   private void addMembers(List<Variable> target, boolean storage) {
      for (int block = 0; block < this.converter.blockCount(storage); block++) {
         for (BlockMember member : this.converter.block(block, storage).members) {
            target.add(new Variable(member.name(), GlProgramConverter.glType(member.type()), member.arraySize(), block, member.offset(),
               member.arrayStride(), member.matrixStride(), member.rowMajor(), NONE));
         }
      }
   }

   public record Variable(String name, int glType, int size, int block, int offset, int arrayStride, int matrixStride, boolean rowMajor, int location) {
   }

   public int uniformCount() {
      return this.uniforms.size();
   }

   public int longestUniformName() {
      return longestName(this.uniforms);
   }

   public Variable uniform(int index) {
      return index >= 0 && index < this.uniforms.size() ? this.uniforms.get(index) : null;
   }

   public int uniformIndex(String name) {
      return indexOf(this.uniforms, name);
   }

   public int count(int programInterface) {
      List<Variable> variables = this.variables(programInterface);
      if (variables != null) {
         return variables.size();
      }

      return isBlock(programInterface) ? this.converter.blockCount(isStorage(programInterface)) : 0;
   }

   public int interfaceValue(int programInterface, int pname) {
      return switch (pname) {
         case GL43.GL_ACTIVE_RESOURCES -> this.count(programInterface);
         case GL43.GL_MAX_NAME_LENGTH -> this.longestResourceName(programInterface);
         case GL43.GL_MAX_NUM_ACTIVE_VARIABLES -> this.mostMembers(programInterface);
         default -> 0;
      };
   }

   public String name(int programInterface, int index) {
      List<Variable> variables = this.variables(programInterface);
      if (variables != null) {
         return index >= 0 && index < variables.size() ? variables.get(index).name : null;
      }

      GlslTranslator.BufferBlock block = isBlock(programInterface) ? this.converter.block(index, isStorage(programInterface)) : null;
      return block != null ? block.name : null;
   }

   public int index(int programInterface, String name) {
      List<Variable> variables = this.variables(programInterface);
      if (variables != null) {
         return indexOf(variables, name);
      }

      return isBlock(programInterface) ? this.converter.blockIndex(name, isStorage(programInterface)) : NONE;
   }

   public int location(int programInterface, String name) {
      return switch (programInterface) {
         case GL43.GL_UNIFORM -> this.converter.uniformLocation(name);
         case GL43.GL_PROGRAM_INPUT -> this.converter.attributeLocation(name);
         default -> NONE;
      };
   }

   public int[] property(int programInterface, int index, int property) {
      String name = this.name(programInterface, index);
      if (name == null) {
         return new int[0];
      }

      if (property == GL43.GL_NAME_LENGTH) {
         return new int[]{name.length() + 1};
      }

      List<Variable> variables = this.variables(programInterface);
      return variables != null ? new int[]{variableProperty(variables.get(index), property)} : this.blockProperty(isStorage(programInterface), index, property);
   }

   public int[] blockMembers(int index, boolean storage) {
      List<Variable> variables = storage ? this.bufferVariables : this.uniforms;
      List<Integer> members = new ArrayList<>();
      for (int i = 0; i < variables.size(); i++) {
         if (variables.get(i).block == index) {
            members.add(i);
         }
      }

      return members.stream().mapToInt(Integer::intValue).toArray();
   }

   public int uniformProperty(int index, int pname) {
      Variable uniform = this.uniform(index);
      if (uniform == null) {
         return 0;
      }

      return switch (pname) {
         case GL31.GL_UNIFORM_TYPE -> uniform.glType;
         case GL31.GL_UNIFORM_SIZE -> uniform.size;
         case GL31.GL_UNIFORM_NAME_LENGTH -> uniform.name.length() + 1;
         case GL31.GL_UNIFORM_BLOCK_INDEX -> uniform.block;
         case GL31.GL_UNIFORM_OFFSET -> uniform.offset;
         case GL31.GL_UNIFORM_ARRAY_STRIDE -> uniform.arrayStride;
         case GL31.GL_UNIFORM_MATRIX_STRIDE -> uniform.matrixStride;
         case GL31.GL_UNIFORM_IS_ROW_MAJOR -> uniform.rowMajor ? 1 : 0;
         default -> NONE;
      };
   }

   private static int variableProperty(Variable variable, int property) {
      return switch (property) {
         case GL43.GL_TYPE -> variable.glType;
         case GL43.GL_ARRAY_SIZE -> variable.size;
         case GL43.GL_OFFSET -> variable.offset;
         case GL43.GL_BLOCK_INDEX -> variable.block;
         case GL43.GL_ARRAY_STRIDE -> variable.arrayStride;
         case GL43.GL_MATRIX_STRIDE -> variable.matrixStride;
         case GL43.GL_IS_ROW_MAJOR -> variable.rowMajor ? 1 : 0;
         case GL43.GL_LOCATION -> variable.location;
         case GL43.GL_ATOMIC_COUNTER_BUFFER_INDEX -> NONE;
         case GL43.GL_TOP_LEVEL_ARRAY_SIZE -> 1;
         case GL43.GL_TOP_LEVEL_ARRAY_STRIDE -> 0;
         default -> 1;
      };
   }

   private int[] blockProperty(boolean storage, int index, int property) {
      return switch (property) {
         case GL43.GL_BUFFER_BINDING -> new int[]{this.converter.blockBindingPoint(index, storage)};
         case GL43.GL_BUFFER_DATA_SIZE -> new int[]{this.converter.block(index, storage).reportedSize()};
         case GL43.GL_NUM_ACTIVE_VARIABLES -> new int[]{this.blockMembers(index, storage).length};
         case GL43.GL_ACTIVE_VARIABLES -> this.blockMembers(index, storage);
         default -> new int[]{1};
      };
   }

   private int longestResourceName(int programInterface) {
      int longest = 0;
      for (int i = 0; i < this.count(programInterface); i++) {
         longest = Math.max(longest, this.name(programInterface, i).length() + 1);
      }

      return longest;
   }

   private int mostMembers(int programInterface) {
      int most = 0;
      if (isBlock(programInterface)) {
         for (int i = 0; i < this.count(programInterface); i++) {
            most = Math.max(most, this.blockMembers(i, isStorage(programInterface)).length);
         }
      }

      return most;
   }

   private List<Variable> variables(int programInterface) {
      return switch (programInterface) {
         case GL43.GL_UNIFORM -> this.uniforms;
         case GL43.GL_BUFFER_VARIABLE -> this.bufferVariables;
         case GL43.GL_PROGRAM_INPUT -> this.inputs;
         default -> null;
      };
   }

   private static boolean isBlock(int programInterface) {
      return programInterface == GL43.GL_UNIFORM_BLOCK || isStorage(programInterface);
   }

   private static boolean isStorage(int programInterface) {
      return programInterface == GL43.GL_SHADER_STORAGE_BLOCK;
   }

   private static int indexOf(List<Variable> variables, String name) {
      for (int i = 0; i < variables.size(); i++) {
         String candidate = variables.get(i).name;
         if (candidate.equals(name) || candidate.equals(name + "[0]")) {
            return i;
         }
      }

      return NONE;
   }

   private static int longestName(List<Variable> variables) {
      int longest = 0;
      for (Variable variable : variables) {
         longest = Math.max(longest, variable.name.length());
      }

      return longest;
   }
}
