package net.vulkanmod.vulkan.shader;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Map;

public final class SpirvOutputs {
   public static final int UNKNOWN = -1;
   private static final int MAGIC = 119734787;
   private static final int OP_ENTRY_POINT = 15;
   private static final int OP_CONSTANT = 43;
   private static final int OP_TYPE_ARRAY = 28;
   private static final int OP_TYPE_POINTER = 32;
   private static final int OP_VARIABLE = 59;
   private static final int OP_DECORATE = 71;
   private static final int EXECUTION_FRAGMENT = 4;
   private static final int DECORATION_LOCATION = 30;
   private static final int STORAGE_OUTPUT = 3;

   private SpirvOutputs() {
   }

   public static int scan(ByteBuffer code) {
      ByteBuffer words = code.duplicate().order(ByteOrder.nativeOrder());
      int start = words.position();
      int count = words.remaining() / 4;
      if (count >= 5 && words.getInt(start) == 119734787) {
         boolean fragment = false;
         Map<Integer, Integer> locations = new HashMap<>();
         Map<Integer, Integer> constants = new HashMap<>();
         Map<Integer, Integer> arrayLengths = new HashMap<>();
         Map<Integer, Integer> pointees = new HashMap<>();
         int mask = 0;
         int i = 5;

         while (i < count) {
            int head = words.getInt(start + i * 4);
            int length = head >>> 16;
            if (length == 0 || i + length > count) {
               return -1;
            }

            int at = start + i * 4;
            switch (head & 65535) {
               case 15:
                  fragment |= words.getInt(at + 4) == 4;
                  break;
               case 28:
                  arrayLengths.put(words.getInt(at + 4), constants.getOrDefault(words.getInt(at + 12), 1));
                  break;
               case 32:
                  pointees.put(words.getInt(at + 4), words.getInt(at + 12));
                  break;
               case 43:
                  constants.put(words.getInt(at + 8), words.getInt(at + 12));
                  break;
               case 59:
                  Integer location = locations.get(words.getInt(at + 8));
                  if (words.getInt(at + 12) == 3 && location != null) {
                     int slots = arrayLengths.getOrDefault(pointees.get(words.getInt(at + 4)), 1);

                     for (int slot = 0; slot < slots && location + slot < 31; slot++) {
                        mask |= 1 << location + slot;
                     }
                  }
                  break;
               case 71:
                  if (length >= 4 && words.getInt(at + 8) == 30) {
                     locations.put(words.getInt(at + 4), words.getInt(at + 12));
                  }
            }

            i += length;
         }

         return fragment ? mask : -1;
      } else {
         return -1;
      }
   }
}
