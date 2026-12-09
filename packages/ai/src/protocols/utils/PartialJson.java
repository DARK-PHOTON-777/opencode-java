/*
 * Adapted from partial-json by the Promplate Dev Team:
 * https://github.com/promplate/partial-json-parser-js
 *
 * MIT License
 *
 * Copyright (c) 2023 Promplate Dev Team
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package opencode.ai.protocols.utils;

import effect4j.Schema;
import opencode.ai.utils.Json;

public final class PartialJson {
    private PartialJson() {}

    // `export * from "./partial-json-options.js"`
    public static final int STR = PartialJsonOptions.STR;
    public static final int NUM = PartialJsonOptions.NUM;
    public static final int ARR = PartialJsonOptions.ARR;
    public static final int OBJ = PartialJsonOptions.OBJ;
    public static final int NULL = PartialJsonOptions.NULL;
    public static final int BOOL = PartialJsonOptions.BOOL;
    public static final int NAN = PartialJsonOptions.NAN;
    public static final int INFINITY = PartialJsonOptions.INFINITY;
    public static final int _INFINITY = PartialJsonOptions._INFINITY;
    public static final int INF = PartialJsonOptions.INF;
    public static final int SPECIAL = PartialJsonOptions.SPECIAL;
    public static final int ATOM = PartialJsonOptions.ATOM;
    public static final int COLLECTION = PartialJsonOptions.COLLECTION;
    public static final int ALL = PartialJsonOptions.ALL;

    /** Re-export of {@code Allow} from partial-json-options. */
    public static final class Allow {
        private Allow() {}

        public static final int STR = PartialJsonOptions.STR;
        public static final int NUM = PartialJsonOptions.NUM;
        public static final int ARR = PartialJsonOptions.ARR;
        public static final int OBJ = PartialJsonOptions.OBJ;
        public static final int NULL = PartialJsonOptions.NULL;
        public static final int BOOL = PartialJsonOptions.BOOL;
        public static final int NAN = PartialJsonOptions.NAN;
        public static final int INFINITY = PartialJsonOptions.INFINITY;
        public static final int _INFINITY = PartialJsonOptions._INFINITY;
        public static final int INF = PartialJsonOptions.INF;
        public static final int SPECIAL = PartialJsonOptions.SPECIAL;
        public static final int ATOM = PartialJsonOptions.ATOM;
        public static final int COLLECTION = PartialJsonOptions.COLLECTION;
        public static final int ALL = PartialJsonOptions.ALL;
    }

    public static class PartialJSON extends RuntimeException {
        public PartialJSON(String message) {
            super(message);
        }
    }

    public static class MalformedJSON extends RuntimeException {
        public MalformedJSON(String message) {
            super(message);
        }
    }

    private static final Schema<String> decodeJsonStringSchema = Schema.fromJsonString(Schema.string());

    /**
     * Upstream {@code decodeJson}. The Java {@code Json} shim decodes an empty string to null instead of failing as
     * {@code JSON.parse("")} does, so empty/blank input is rejected here.
     */
    private static Object decodeJson(String input) {
        if (jsTrim(input).isEmpty()) throw new IllegalArgumentException("Unexpected end of JSON input");
        return Json.decodeJson(input);
    }

    private static String decodeJsonString(String input) {
        return Schema.decodeUnknownSync(decodeJsonStringSchema, input);
    }

    /** Parse complete or incomplete JSON, restricted by the supplied partial-value flags. Default {@code Allow.ALL}. */
    public static Object parseJSON(String jsonString) {
        return parseJSON(jsonString, Allow.ALL);
    }

    /** Parse complete or incomplete JSON, restricted by the supplied partial-value flags. */
    public static Object parseJSON(String jsonString, int allowPartial) {
        if (jsonString == null) throw new IllegalArgumentException("expecting str, got null");
        String input = jsTrim(jsonString);
        if (input.isEmpty()) throw new RuntimeException(jsonString + " is empty");
        try {
            return decodeJson(input);
        } catch (RuntimeException ignored) {
        }

        String repaired = repairJSON(input);
        if (!repaired.equals(input)) {
            try {
                return decodeJson(repaired);
            } catch (RuntimeException ignored) {
            }
        }

        try {
            return _parseJSON(input, allowPartial);
        } catch (RuntimeException error) {
            if (!repaired.equals(input)) return _parseJSON(repaired, allowPartial);
            throw error;
        }
    }

    /** JS {@code String.prototype.trim}. */
    private static String jsTrim(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isJsSpace(s.charAt(start))) start++;
        while (end > start && isJsSpace(s.charAt(end - 1))) end--;
        return s.substring(start, end);
    }

    private static boolean isJsSpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '﻿';
    }

    /** JS {@code String.prototype.substring}: clamps both bounds and swaps them when reversed. */
    private static String sub(String s, int from, int to) {
        int a = Math.max(0, Math.min(from, s.length()));
        int b = Math.max(0, Math.min(to, s.length()));
        return a <= b ? s.substring(a, b) : s.substring(b, a);
    }

    private static String sub(String s, int from) {
        return sub(s, from, s.length());
    }

    private static boolean isHex4(String s) {
        if (s.length() != 4) return false;
        for (int i = 0; i < 4; i++) {
            if (Character.digit(s.charAt(i), 16) < 0 || s.charAt(i) > 'f') return false;
        }
        return true;
    }

    static String repairJSON(String input) {
        StringBuilder repaired = new StringBuilder();
        boolean quoted = false;

        for (int index = 0; index < input.length(); index++) {
            char character = input.charAt(index);
            if (!quoted) {
                repaired.append(character);
                if (character == '"') quoted = true;
                continue;
            }

            if (character == '"') {
                repaired.append(character);
                quoted = false;
                continue;
            }

            if (character == '\\') {
                int next = index + 1 < input.length() ? input.charAt(index + 1) : -1;
                if (next == 'u' && isHex4(sub(input, index + 2, index + 6))) {
                    repaired.append(sub(input, index, index + 6));
                    index += 5;
                    continue;
                }
                if (next != -1 && "\"\\/bfnrtu".indexOf(next) >= 0) {
                    repaired.append('\\').append((char) next);
                    index++;
                    continue;
                }
                repaired.append("\\\\");
                continue;
            }

            if (character <= 0x1f) {
                repaired.append("\\u").append(String.format("%4s", Integer.toString(character, 16)).replace(' ', '0'));
            } else {
                repaired.append(character);
            }
        }

        return repaired.toString();
    }

    private static Object _parseJSON(String jsonString, int allow) {
        return new Parser(jsonString, allow).parseAny();
    }

    private static final class Parser {
        private final String jsonString;
        private final int allow;
        private final int length;
        private int index = 0;

        Parser(String jsonString, int allow) {
            this.jsonString = jsonString;
            this.allow = allow;
            this.length = jsonString.length();
        }

        /** {@code jsonString[i]}: the char, or -1 for undefined. */
        private int at(int i) {
            return i >= 0 && i < length ? jsonString.charAt(i) : -1;
        }

        private <T> T markPartialJSON(String message) {
            throw new PartialJSON(message + " at position " + index);
        }

        private <T> T throwMalformedError(String message) {
            throw new MalformedJSON(message + " at position " + index);
        }

        Object parseAny() {
            skipBlank();
            if (index >= length) markPartialJSON("Unexpected end of input");
            if (at(index) == '"') return parseStr();
            if (at(index) == '{') return parseObj();
            if (at(index) == '[') return parseArr();
            if (sub(jsonString, index, index + 4).equals("null")
                || ((Allow.NULL & allow) != 0 && length - index < 4 && "null".startsWith(sub(jsonString, index)))) {
                index += 4;
                return null;
            }
            if (sub(jsonString, index, index + 4).equals("true")
                || ((Allow.BOOL & allow) != 0 && length - index < 4 && "true".startsWith(sub(jsonString, index)))) {
                index += 4;
                return Boolean.TRUE;
            }
            if (sub(jsonString, index, index + 5).equals("false")
                || ((Allow.BOOL & allow) != 0 && length - index < 5 && "false".startsWith(sub(jsonString, index)))) {
                index += 5;
                return Boolean.FALSE;
            }
            if (sub(jsonString, index, index + 8).equals("Infinity")
                || ((Allow.INFINITY & allow) != 0 && length - index < 8 && "Infinity".startsWith(sub(jsonString, index)))) {
                index += 8;
                return Double.POSITIVE_INFINITY;
            }
            if (sub(jsonString, index, index + 9).equals("-Infinity")
                || ((Allow._INFINITY & allow) != 0
                    && 1 < length - index
                    && length - index < 9
                    && "-Infinity".startsWith(sub(jsonString, index)))) {
                index += 9;
                return Double.NEGATIVE_INFINITY;
            }
            if (sub(jsonString, index, index + 3).equals("NaN")
                || ((Allow.NAN & allow) != 0 && length - index < 3 && "NaN".startsWith(sub(jsonString, index)))) {
                index += 3;
                return Double.NaN;
            }
            return parseNum();
        }

        String parseStr() {
            int start = index;
            boolean escape = false;
            index++;
            while (index < length && (at(index) != '"' || (escape && at(index - 1) == '\\'))) {
                escape = at(index) == '\\' ? !escape : false;
                index++;
            }
            if (at(index) == '"') {
                try {
                    return decodeJsonString(sub(jsonString, start, ++index - (escape ? 1 : 0)));
                } catch (RuntimeException error) {
                    return throwMalformedError(String.valueOf(error));
                }
            }
            if ((Allow.STR & allow) != 0) {
                try {
                    return decodeJsonString(sub(jsonString, start, index - (escape ? 1 : 0)) + "\"");
                } catch (RuntimeException ignored) {
                    return decodeJsonString(sub(jsonString, start, jsonString.lastIndexOf("\\")) + "\"");
                }
            }
            return markPartialJSON("Unterminated string literal");
        }

        Object parseObj() {
            index++;
            skipBlank();
            java.util.Map<String, Object> object = new java.util.LinkedHashMap<>();
            try {
                while (at(index) != '}') {
                    skipBlank();
                    if (index >= length && (Allow.OBJ & allow) != 0) return object;
                    String key = parseStr();
                    skipBlank();
                    index++;
                    try {
                        object.put(key, parseAny());
                    } catch (RuntimeException error) {
                        if ((Allow.OBJ & allow) != 0) return object;
                        throw error;
                    }
                    skipBlank();
                    if (at(index) == ',') index++;
                }
            } catch (RuntimeException ignored) {
                if ((Allow.OBJ & allow) != 0) return object;
                return markPartialJSON("Expected '}' at end of object");
            }
            index++;
            return object;
        }

        Object parseArr() {
            index++;
            java.util.List<Object> array = new java.util.ArrayList<>();
            try {
                while (at(index) != ']') {
                    array.add(parseAny());
                    skipBlank();
                    if (at(index) == ',') index++;
                }
            } catch (RuntimeException ignored) {
                if ((Allow.ARR & allow) != 0) return array;
                return markPartialJSON("Expected ']' at end of array");
            }
            index++;
            return array;
        }

        Object parseNum() {
            if (index == 0) {
                if (jsonString.equals("-")) throwMalformedError("Not sure what '-' is");
                try {
                    return decodeJson(jsonString);
                } catch (RuntimeException error) {
                    if ((Allow.NUM & allow) != 0) {
                        try {
                            return decodeJson(sub(jsonString, 0, jsonString.lastIndexOf("e")));
                        } catch (RuntimeException ignored) {
                        }
                    }
                    return throwMalformedError(String.valueOf(error));
                }
            }

            int start = index;
            if (at(index) == '-') index++;
            while (at(index) != -1 && ",]}".indexOf(at(index)) < 0) index++;
            if (index == length && (Allow.NUM & allow) == 0) markPartialJSON("Unterminated number literal");

            try {
                return decodeJson(sub(jsonString, start, index));
            } catch (RuntimeException error) {
                if (sub(jsonString, start, index).equals("-")) markPartialJSON("Not sure what '-' is");
                try {
                    return decodeJson(sub(jsonString, start, jsonString.lastIndexOf("e")));
                } catch (RuntimeException ignored) {
                    return throwMalformedError(String.valueOf(error));
                }
            }
        }

        private void skipBlank() {
            while (index < length && " \n\r\t".indexOf(jsonString.charAt(index)) >= 0) index++;
        }
    }

    public static Object parse(String jsonString) {
        return parseJSON(jsonString);
    }

    public static Object parse(String jsonString, int allowPartial) {
        return parseJSON(jsonString, allowPartial);
    }
}
