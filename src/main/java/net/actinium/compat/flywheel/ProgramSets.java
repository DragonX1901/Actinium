package net.actinium.compat.flywheel;

import java.util.Map;

public interface ProgramSets {
   void actinium$swapPrograms(int var1, int var2);

   record Parked(Map<Object, Object> programs, Map<Object, Object> shaders) {
   }
}
