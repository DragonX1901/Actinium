package net.vulkanmod.gl.shader;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.vulkanmod.vulkan.shader.converter.Lexer;
import net.vulkanmod.vulkan.shader.converter.Token;

final class GlslDirectives {
   private static final int MAX_EXPANSION = 32;

   private final Map<String, String> macros = new HashMap<>();
   private final Map<String, Long> constants = new HashMap<>();
   private final Deque<boolean[]> conditions = new ArrayDeque<>();

   GlslDirectives(int version, String profile) {
      this.macros.put("__VERSION__", Integer.toString(version));
      this.macros.put("__LINE__", "0");
      this.macros.put("__FILE__", "0");
      if ("compatibility".equals(profile)) {
         this.macros.put("GL_compatibility_profile", "1");
      } else if (version >= 150) {
         this.macros.put("GL_core_profile", "1");
      }
   }

   boolean active() {
      return this.conditions.isEmpty() || this.conditions.peek()[0];
   }

   boolean handle(String directive, String argument) {
      switch (directive) {
         case "ifdef" -> this.push(this.macros.containsKey(firstWord(argument)));
         case "ifndef" -> this.push(!this.macros.containsKey(firstWord(argument)));
         case "if" -> this.push(this.active() && this.evaluate(argument) != 0);
         case "elif" -> {
            boolean[] top = this.top(directive);
            boolean parent = this.parentActive();
            top[0] = parent && !top[1] && this.evaluate(argument) != 0;
            top[1] |= top[0];
         }
         case "else" -> {
            boolean[] top = this.top(directive);
            top[0] = this.parentActive() && !top[1];
            top[1] = true;
         }
         case "endif" -> {
            this.top(directive);
            this.conditions.pop();
         }
         case "define" -> {
            if (this.active()) {
               this.define(argument);
            }
            return true;
         }
         case "undef" -> {
            if (this.active()) {
               this.macros.remove(firstWord(argument));
            }
            return true;
         }
         default -> {
            return true;
         }
      }

      return false;
   }

   void requireClosed() {
      if (!this.conditions.isEmpty()) {
         throw new GlslException("unterminated #if block");
      }
   }

   String resolve(String identifier) {
      String value = identifier;
      for (int depth = 0; depth < MAX_EXPANSION; depth++) {
         String next = this.macros.get(value);
         if (next == null || next.isBlank() || next.endsWith("(")) {
            return value;
         }

         next = next.trim();
         if (!isIdentifier(next)) {
            return next;
         }

         value = next;
      }

      return value;
   }

   void constant(String name, long value) {
      this.constants.put(name, value);
   }

   long evaluateStrict(String expression) {
      return this.evaluate(expression, true);
   }

   long evaluate(String expression) {
      return this.evaluate(expression, false);
   }

   private long evaluate(String expression, boolean strict) {
      List<String> tokens = this.expand(tokenize(expression), 0, strict);
      Evaluator evaluator = new Evaluator(tokens);
      long value = evaluator.ternary();
      if (evaluator.pos != tokens.size()) {
         throw new GlslException("cannot evaluate preprocessor expression '" + expression.trim() + "'");
      }

      return value;
   }

   private void define(String argument) {
      String trimmed = argument.strip();
      int end = 0;
      while (end < trimmed.length() && (Character.isLetterOrDigit(trimmed.charAt(end)) || trimmed.charAt(end) == '_')) {
         end++;
      }

      if (end == 0) {
         return;
      }

      String name = trimmed.substring(0, end);
      if (end < trimmed.length() && trimmed.charAt(end) == '(') {
         this.macros.put(name, name + "(");
         return;
      }

      this.macros.put(name, trimmed.substring(end).strip());
   }

   private List<String> expand(List<String> tokens, int depth, boolean strict) {
      if (depth > MAX_EXPANSION) {
         throw new GlslException("macro expansion is too deep");
      }

      List<String> out = new ArrayList<>();
      for (int i = 0; i < tokens.size(); i++) {
         String token = tokens.get(i);
         if (token.equals("defined")) {
            int j = i + 1;
            boolean paren = j < tokens.size() && tokens.get(j).equals("(");
            if (paren) {
               j++;
            }

            if (j >= tokens.size()) {
               throw new GlslException("malformed defined()");
            }

            out.add(this.macros.containsKey(tokens.get(j)) ? "1" : "0");
            i = paren ? j + 1 : j;
            continue;
         }

         if (isIdentifier(token)) {
            String value = this.macros.get(token);
            Long constant = this.constants.get(token);
            if (value == null && constant != null) {
               out.add(Long.toString(constant));
            } else if (value == null || value.endsWith("(")) {
               if (strict) {
                  throw new GlslException("'" + token + "' is not a constant");
               }
               out.add("0");
            } else if (value.isBlank()) {
               continue;
            } else {
               out.addAll(this.expand(tokenize(value), depth + 1, strict));
            }
            continue;
         }

         out.add(token);
      }

      return out;
   }

   private static List<String> tokenize(String expression) {
      List<String> out = new ArrayList<>();
      for (Token token : new Lexer(expression).tokenize()) {
         if (token.type == Token.TokenType.EOF || token.type == Token.TokenType.SPACING || token.type == Token.TokenType.COMMENT) {
            continue;
         }

         String value = token.value;
         if (!out.isEmpty()) {
            String last = out.get(out.size() - 1);
            if (value.equals("&") && last.equals("&") || value.equals("|") && last.equals("|")) {
               out.set(out.size() - 1, last + value);
               continue;
            }
         }

         out.add(value);
      }

      return out;
   }

   private void push(boolean value) {
      boolean parent = this.active();
      this.conditions.push(new boolean[]{parent && value, parent && value, parent});
   }

   private boolean parentActive() {
      return this.conditions.peek()[2];
   }

   private boolean[] top(String directive) {
      if (this.conditions.isEmpty()) {
         throw new GlslException("#" + directive + " without a matching #if");
      }

      return this.conditions.peek();
   }

   static String firstWord(String text) {
      String trimmed = text.strip();
      int end = 0;
      while (end < trimmed.length() && (Character.isLetterOrDigit(trimmed.charAt(end)) || trimmed.charAt(end) == '_')) {
         end++;
      }

      return trimmed.substring(0, end);
   }

   static boolean isIdentifier(String text) {
      if (text.isEmpty() || !(Character.isLetter(text.charAt(0)) || text.charAt(0) == '_')) {
         return false;
      }

      for (int i = 1; i < text.length(); i++) {
         char c = text.charAt(i);
         if (!Character.isLetterOrDigit(c) && c != '_') {
            return false;
         }
      }

      return true;
   }

   static long parseInteger(String literal) {
      String value = literal.toLowerCase();
      while (!value.isEmpty() && (value.endsWith("u") || value.endsWith("l") || value.endsWith("f"))) {
         value = value.substring(0, value.length() - 1);
      }

      if (value.startsWith("0x")) {
         return Long.parseLong(value.substring(2), 16);
      }

      if (value.contains(".") || value.contains("e")) {
         return (long)Double.parseDouble(value);
      }

      if (value.length() > 1 && value.startsWith("0")) {
         return Long.parseLong(value.substring(1), 8);
      }

      return Long.parseLong(value);
   }

   private static final class Evaluator {
      private final List<String> tokens;
      int pos;

      Evaluator(List<String> tokens) {
         this.tokens = tokens;
      }

      long ternary() {
         long condition = this.binary(0);
         if (this.accept("?")) {
            long a = this.ternary();
            this.expect(":");
            long b = this.ternary();
            return condition != 0 ? a : b;
         }

         return condition;
      }

      private static final String[][] LEVELS = {
         {"||"}, {"&&"}, {"|"}, {"^"}, {"&"}, {"==", "!="}, {"<", ">", "<=", ">="}, {"<<", ">>"}, {"+", "-"}, {"*", "/", "%"}
      };

      long binary(int level) {
         if (level == LEVELS.length) {
            return this.unary();
         }

         long left = this.binary(level + 1);
         while (true) {
            String op = this.peek();
            if (op == null || !contains(LEVELS[level], op)) {
               return left;
            }

            this.pos++;
            long right = this.binary(level + 1);
            left = switch (op) {
               case "||" -> left != 0 || right != 0 ? 1 : 0;
               case "&&" -> left != 0 && right != 0 ? 1 : 0;
               case "|" -> left | right;
               case "^" -> left ^ right;
               case "&" -> left & right;
               case "==" -> left == right ? 1 : 0;
               case "!=" -> left != right ? 1 : 0;
               case "<" -> left < right ? 1 : 0;
               case ">" -> left > right ? 1 : 0;
               case "<=" -> left <= right ? 1 : 0;
               case ">=" -> left >= right ? 1 : 0;
               case "<<" -> left << right;
               case ">>" -> left >> right;
               case "+" -> left + right;
               case "-" -> left - right;
               case "*" -> left * right;
               case "/" -> right == 0 ? 0 : left / right;
               default -> right == 0 ? 0 : left % right;
            };
         }
      }

      long unary() {
         String token = this.peek();
         if (token == null) {
            throw new GlslException("preprocessor expression ends early");
         }

         this.pos++;
         return switch (token) {
            case "!" -> this.unary() == 0 ? 1 : 0;
            case "-" -> -this.unary();
            case "+" -> this.unary();
            case "~" -> ~this.unary();
            case "(" -> {
               long value = this.ternary();
               this.expect(")");
               yield value;
            }
            default -> {
               if (!Character.isDigit(token.charAt(0))) {
                  throw new GlslException("unexpected '" + token + "' in preprocessor expression");
               }
               yield parseInteger(token);
            }
         };
      }

      private String peek() {
         return this.pos < this.tokens.size() ? this.tokens.get(this.pos) : null;
      }

      private boolean accept(String token) {
         if (token.equals(this.peek())) {
            this.pos++;
            return true;
         }

         return false;
      }

      private void expect(String token) {
         if (!this.accept(token)) {
            throw new GlslException("expected '" + token + "' in preprocessor expression");
         }
      }

      private static boolean contains(String[] values, String value) {
         for (String candidate : values) {
            if (candidate.equals(value)) {
               return true;
            }
         }

         return false;
      }
   }
}
