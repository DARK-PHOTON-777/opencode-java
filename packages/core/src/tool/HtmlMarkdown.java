package opencode.core.tool;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Port of tool/html-markdown.ts. The npm {@code htmlparser2} dependency is replaced by the small streaming-compatible
 * {@link Parser} below (lower-cased tag/attribute names, void elements, implied end tags, entity decoding emitted as
 * separate text callbacks, raw-text script/style/title/textarea, text split at 64 KiB input boundaries).
 */
public final class HtmlMarkdown {
    private HtmlMarkdown() {}

    private static final Set<String> omitted =
            Set.of("script", "style", "noscript", "iframe", "object", "embed", "meta", "link", "template");
    private static final Set<String> blocks = Set.of(
            "address", "article", "aside", "details", "dialog", "div", "dl", "fieldset", "figcaption", "figure",
            "footer", "form", "header", "main", "nav", "p", "section", "summary");

    public static final int MAX_MARKDOWN_BYTES = 5 * 1024 * 1024;
    private static final int CONTENT_BYTES = MAX_MARKDOWN_BYTES - 64 * 1024;

    // ------------------------------------------------------------------ frames

    static final class Link {
        final String href;
        final String title;

        Link(String href, String title) {
            this.href = href;
            this.title = title;
        }
    }

    static final class Marker {
        int index;
        int block;
        boolean leadingSpace;
        Marker previous;
    }

    static final class Code {
        boolean inline;
        StringBuilder text = new StringBuilder();
        String language;

        Code(boolean inline) {
            this.inline = inline;
        }
    }

    static final class ListState {
        boolean ordered;
        long next;
        ListState previous;
    }

    static final class Item {
        String indent;
        Item previous;
    }

    static final class Table {
        int start;
        List<List<String>> rows = new ArrayList<>();
        List<String> row;
        String caption;
        boolean fallback;
        Table previous;
    }

    static final class Cell {
        int start;
    }

    static final class Caption {
        int start;
    }

    static final class Details {
        boolean open;
        boolean summary;
        Details previous;
    }

    static final class Frame {
        boolean suppressed;
        Link link;
        Link suspendedLink;
        Marker marker;
        Code code;
        Code linkCode;
        Code resumedCode;
        ListState list;
        Item item;
        Table table;
        Cell cell;
        Caption caption;
        Details details;
    }

    /** A string chunk, or a raw chunk that skips whitespace normalization. */
    static final class Chunk {
        String value;
        final boolean raw;

        Chunk(String value, boolean raw) {
            this.value = value;
            this.raw = raw;
        }
    }

    // ------------------------------------------------------------------ string helpers

    static int utf8Length(String s) {
        int bytes = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x80) bytes += 1;
            else if (c < 0x800) bytes += 2;
            else if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) {
                bytes += 4;
                i++;
            } else bytes += 3; // BMP, or a lone surrogate encoded as U+FFFD
        }
        return bytes;
    }

    /** Longest prefix that fits in {@code bytes} UTF-8 bytes, ending on a whole Unicode scalar value. */
    static String sliceBytes(String value, int bytes) {
        if (bytes <= 0) return "";
        if (utf8Length(value) <= bytes) return value;
        int used = 0;
        int i = 0;
        while (i < value.length()) {
            char c = value.charAt(i);
            int units = 1;
            int size;
            if (c < 0x80) size = 1;
            else if (c < 0x800) size = 2;
            else if (Character.isHighSurrogate(c) && i + 1 < value.length() && Character.isLowSurrogate(value.charAt(i + 1))) {
                size = 4;
                units = 2;
            } else size = 3;
            if (used + size > bytes) break;
            used += size;
            i += units;
        }
        return value.substring(0, i);
    }

    private static boolean isJsSpace(char c) {
        return c == ' ' || (c >= '\t' && c <= '\r') || c == '\u00A0' || c == '\u1680' || (c >= '\u2000' && c <= '\u200A')
                || c == '\u2028' || c == '\u2029' || c == '\u202F' || c == '\u205F' || c == '\u3000' || c == '\uFEFF';
    }

    static String jsTrim(String s) {
        int a = 0;
        int b = s.length();
        while (a < b && isJsSpace(s.charAt(a))) a++;
        while (b > a && isJsSpace(s.charAt(b - 1))) b--;
        return s.substring(a, b);
    }

    private static final Pattern WS_RUN = Pattern.compile("[\\t\\r\\n ]+");
    private static final Pattern TEXT_ESCAPE = Pattern.compile("([\\\\`*_\\[\\]<>|])");
    private static final Pattern DEST_ESCAPE = Pattern.compile("([\\\\()])");
    private static final Pattern TITLE_ESCAPE = Pattern.compile("([\\\\\"])");
    private static final Pattern ALT_ESCAPE = Pattern.compile("([\\\\\\]])");
    private static final Pattern CELL_PIPE = Pattern.compile("(?<!\\\\)\\|");
    private static final Pattern LANG = Pattern.compile("(?:language-|lang-)([^\\s]+)");
    private static final Pattern HEADING = Pattern.compile("^h[1-6]$");
    private static final Pattern QUOTE_PREFIX = Pattern.compile("^(?:> )+");

    private static String collapse(String s) {
        return jsTrim(WS_RUN.matcher(s).replaceAll(" "));
    }

    private static String repeat(String s, int n) {
        return n <= 0 ? "" : s.repeat(n);
    }

    private static Long jsParseInt(String s) {
        if (s == null) return null;
        int i = 0;
        while (i < s.length() && isJsSpace(s.charAt(i))) i++;
        int start = i;
        if (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) i++;
        int digits = i;
        while (i < s.length() && s.charAt(i) >= '0' && s.charAt(i) <= '9') i++;
        if (i == digits) return null;
        try {
            return Long.parseLong(s.substring(start, i).replaceFirst("^\\+", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ conversion

    public static String convertHTMLToMarkdown(String html) {
        return new Converter().convert(html);
    }

    private static final class Converter {
        final List<Chunk> output = new ArrayList<>();
        final List<Frame> stack = new ArrayList<>();
        boolean pendingSpace = false;
        String pendingIndent = "";
        char last = 0;
        int quoteDepth = 0;
        boolean needsQuotePrefix = false;
        int blockCount = 0;
        int depth = 0;
        boolean stopped = false;
        int outputBytes = 0;
        Code activeCode;
        Link activeLink;
        boolean linkOpen = false;
        Marker activeMarker;
        ListState activeList;
        Item activeItem;
        Table activeTable;
        Cell activeCell;
        int tableDepth = 0;
        int fallbackSuppressedDepth = 0;
        int fallbackOmittedDepth = 0;
        Details activeDetails;

        void append(String value) {
            append(value, false);
        }

        void append(String value, boolean content) {
            int limit = content ? CONTENT_BYTES : MAX_MARKDOWN_BYTES;
            if (value.isEmpty() || outputBytes >= limit) return;
            int bytes = utf8Length(value);
            int remaining = limit - outputBytes;
            if (bytes <= remaining) {
                output.add(new Chunk(value, false));
                outputBytes += bytes;
                last = value.charAt(value.length() - 1);
                return;
            }
            String next = sliceBytes(value, remaining);
            output.add(new Chunk(next, false));
            outputBytes += utf8Length(next);
            if (!next.isEmpty()) last = next.charAt(next.length() - 1);
        }

        void appendRaw(String value) {
            int before = output.size();
            append(value);
            if (output.size() > before) {
                Chunk c = output.get(output.size() - 1);
                output.set(output.size() - 1, new Chunk(c.value, true));
            }
        }

        String take(int start) {
            List<Chunk> chunks = new ArrayList<>(output.subList(start, output.size()));
            output.subList(start, output.size()).clear();
            StringBuilder sb = new StringBuilder();
            for (Chunk c : chunks) sb.append(c.value);
            String value = sb.toString();
            outputBytes -= utf8Length(value);
            return value;
        }

        String quotePrefix() {
            return repeat("> ", Math.min(8, quoteDepth));
        }

        void prefixQuote() {
            if (!needsQuotePrefix || quoteDepth == 0 || activeCell != null) return;
            append(quotePrefix());
            needsQuotePrefix = false;
        }

        void flushSpace() {
            if (!pendingSpace) return;
            Marker marker = activeMarker;
            if (marker != null && output.size() == marker.index + 1 && last != ' ' && last != '\n') {
                Chunk value = output.get(marker.index);
                if (!value.raw) value.value = " " + value.value;
                outputBytes++;
                marker.leadingSpace = true;
                pendingSpace = false;
                return;
            }
            if (last != 0 && last != '\n' && last != ' ') append(" ");
            pendingSpace = false;
        }

        void inline(String value) {
            inline(value, false, false);
        }

        void inline(String value, boolean open, boolean content) {
            if (open) flushSpace();
            prefixQuote();
            if (!pendingIndent.isEmpty()) {
                append(pendingIndent);
                pendingIndent = "";
            }
            if (activeLink != null && !linkOpen) {
                append("[");
                linkOpen = true;
            }
            append(value, content);
        }

        void block() {
            if (activeLink != null && linkOpen) {
                closeLink(activeLink);
                linkOpen = false;
            }
            pendingSpace = false;
            append("\n\n");
            blockCount++;
            needsQuotePrefix = quoteDepth > 0;
            pendingIndent = activeItem != null ? activeItem.indent : "";
        }

        void suspendLink(Frame frame) {
            if (activeLink == null) return;
            frame.suspendedLink = activeLink;
            block();
            activeLink = null;
            linkOpen = false;
        }

        void text(String value) {
            if (activeCode != null) {
                activeCode.text.append(value);
                return;
            }
            // split(/([\t\n\f\r ]+)/): alternate non-space and space runs
            int i = 0;
            int n = value.length();
            while (i < n) {
                int j = i;
                boolean ws = isHtmlSpace(value.charAt(i));
                while (j < n && isHtmlSpace(value.charAt(j)) == ws) j++;
                String part = value.substring(i, j);
                i = j;
                if (ws) {
                    pendingSpace = true;
                    continue;
                }
                String escaped = TEXT_ESCAPE.matcher(part).replaceAll("\\\\$1").replace("~", "\\~");
                if (!escaped.isEmpty() && "#+-".indexOf(escaped.charAt(0)) >= 0) escaped = "\\" + escaped;
                else {
                    Matcher m = Pattern.compile("^(\\d+)\\.").matcher(escaped);
                    if (m.find()) escaped = m.group(1) + "\\." + escaped.substring(m.end());
                }
                inline(escaped, true, true);
            }
        }

        static boolean isHtmlSpace(char c) {
            return c == '\t' || c == '\n' || c == '\f' || c == '\r' || c == ' ';
        }

        String destination(String value) {
            return WS_RUN.matcher(DEST_ESCAPE.matcher(value).replaceAll("\\\\$1")).replaceAll("%20");
        }

        String title(String value) {
            if (value == null || value.isEmpty()) return "";
            String v = jsTrim(WS_RUN.matcher(value).replaceAll(" "));
            return " \"" + TITLE_ESCAPE.matcher(v).replaceAll("\\\\$1") + "\"";
        }

        void closeLink(Link link) {
            append("](" + destination(link.href) + title(link.title) + ")");
        }

        String inlineMarker(String name) {
            if (name.equals("strong") || name.equals("b")) return "**";
            if (name.equals("em") || name.equals("i")) return "*";
            if (name.equals("s") || name.equals("strike") || name.equals("del")) return "~~";
            return null;
        }

        void finishCode(Code code) {
            String codeText = code.text.toString();
            if (code.inline && codeText.isEmpty()) return;
            int backticks = 0;
            int tildes = 0;
            int currentBackticks = 0;
            int currentTildes = 0;
            for (int i = 0; i < codeText.length(); i++) {
                char ch = codeText.charAt(i);
                currentBackticks = ch == '`' ? currentBackticks + 1 : 0;
                currentTildes = ch == '~' ? currentTildes + 1 : 0;
                backticks = Math.max(backticks, currentBackticks);
                tildes = Math.max(tildes, currentTildes);
            }
            if (code.inline) {
                String fence = repeat("`", Math.max(1, backticks + 1));
                flushSpace();
                prefixQuote();
                int available = Math.max(0, CONTENT_BYTES - outputBytes - fence.length() * 2);
                String payload = sliceBytes(codeText, available);
                while (!payload.isEmpty()) {
                    boolean edge = payload.charAt(0) == ' ' || payload.charAt(0) == '`'
                            || payload.charAt(payload.length() - 1) == ' ' || payload.charAt(payload.length() - 1) == '`';
                    boolean allSpaces = payload.chars().allMatch(c -> c == ' ');
                    String padding = edge && !allSpaces ? " " : "";
                    int bytes = utf8Length(payload);
                    if (bytes + padding.length() * 2 <= available) {
                        appendRaw(fence + padding + payload + padding + fence);
                        return;
                    }
                    // Padding costs at most two bytes, so at most two whole-code-point trims are needed.
                    payload = sliceBytes(payload, bytes - 1);
                }
                return;
            }
            if (activeCell != null) {
                text(codeText);
                return;
            }
            String marker = backticks <= tildes ? "`" : "~";
            int length = Math.max(3, (marker.equals("`") ? backticks : tildes) + 1);
            String fence = repeat(marker, length);
            block();
            String prefix = fence + (code.language != null ? code.language : "") + "\n";
            String quote = quoteDepth > 0 ? quotePrefix() : "";
            String payload = codeText;
            for (;;) {
                String candidate = prefix + payload + (payload.endsWith("\n") ? "" : "\n") + fence;
                String value = !quote.isEmpty() ? prefixLines(candidate, quote) : candidate;
                int valueBytes = utf8Length(value);
                if (outputBytes + valueBytes <= CONTENT_BYTES) {
                    appendRaw(value);
                    block();
                    return;
                }
                // No amount of trimming can make the empty fenced block fit.
                if (payload.isEmpty()) return;
                int excess = valueBytes - Math.max(0, CONTENT_BYTES - outputBytes);
                payload = sliceBytes(payload, Math.max(0, utf8Length(payload) - excess));
            }
        }

        /** {@code s.replace(/^/gm, quote)}. */
        static String prefixLines(String s, String quote) {
            StringBuilder sb = new StringBuilder(quote);
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                sb.append(c);
                if (c == '\n' || c == '\r' || c == '\u2028' || c == '\u2029') sb.append(quote);
            }
            return sb.toString();
        }

        Frame lastFrame() {
            return stack.isEmpty() ? null : stack.get(stack.size() - 1);
        }

        void onOpenTag(String name, Map<String, String> attributes) {
            depth++;
            if (depth > 10_000) {
                Frame top = lastFrame();
                if (top != null && top.suppressed) {
                    int visibleParent = -1;
                    for (int i = stack.size() - 1; i >= 0; i--) {
                        if (!stack.get(i).suppressed) {
                            visibleParent = i;
                            break;
                        }
                    }
                    fallbackSuppressedDepth = visibleParent + 2;
                }
                activeCode = null;
                stopped = true;
            }
            if (stopped) {
                if (omitted.contains(name)) fallbackOmittedDepth++;
                else pendingSpace = true;
                return;
            }
            Frame parent = lastFrame();
            boolean suppressed = (parent != null && parent.suppressed) || omitted.contains(name);
            Frame frame = new Frame();
            frame.suppressed = suppressed;
            String ariaHidden = attributes.get("aria-hidden");
            boolean hidden = attributes.containsKey("hidden")
                    || (ariaHidden != null && ariaHidden.toLowerCase(Locale.ROOT).equals("true"))
                    || name.equals("head");
            Details details = activeDetails;
            if (hidden || (details != null && !details.open && !details.summary && !name.equals("summary"))) {
                frame.suppressed = true;
            }
            stack.add(frame);
            if (frame.suppressed) return;

            if (activeCode != null && !activeCode.inline) {
                if (name.equals("br")) activeCode.text.append("\n");
                String cls = attributes.get("class");
                if (name.equals("code") && cls != null && !cls.isEmpty()) {
                    Matcher m = LANG.matcher(cls);
                    activeCode.language = m.find() ? m.group(1) : null;
                }
                return;
            }
            if (name.equals("details")) {
                Details d = new Details();
                d.open = attributes.containsKey("open");
                d.previous = activeDetails;
                frame.details = d;
                activeDetails = d;
                block();
                return;
            }
            if (name.equals("summary")) {
                if (details != null) details.summary = true;
                block();
                return;
            }
            if (name.equals("pre")) {
                suspendLink(frame);
                frame.code = new Code(false);
                activeCode = frame.code;
                return;
            }
            if (name.equals("code")) {
                if (activeCode != null && activeCode.inline) return;
                frame.code = new Code(true);
                activeCode = frame.code;
                return;
            }
            if (HEADING.matcher(name).matches()) {
                block();
                inline(repeat("#", name.charAt(1) - '0') + " ");
                return;
            }
            if (blocks.contains(name)) {
                suspendLink(frame);
                if (name.equals("p") && last == ' ') return;
                block();
                return;
            }
            if (name.equals("br")) {
                pendingSpace = false;
                inline("  \n");
                needsQuotePrefix = quoteDepth > 0;
                return;
            }
            if (name.equals("hr")) {
                block();
                inline("---");
                block();
                return;
            }
            String marker = inlineMarker(name);
            if (marker != null) {
                inline(marker, true, false);
                Marker m = new Marker();
                m.index = output.size() - 1;
                m.block = blockCount;
                m.previous = activeMarker;
                frame.marker = m;
                activeMarker = m;
                return;
            }
            if (name.equals("a")) {
                if (activeLink != null && activeCode != null && activeCode.inline) {
                    Frame parentFrame = null;
                    for (int i = stack.size() - 1; i >= 0; i--) {
                        Frame c = stack.get(i);
                        if (c.link == activeLink && c.linkCode == activeCode) {
                            parentFrame = c;
                            break;
                        }
                    }
                    if (parentFrame != null) {
                        finishCode(activeCode);
                        if (linkOpen) closeLink(activeLink);
                        activeCode = parentFrame.resumedCode;
                        parentFrame.link = null;
                        parentFrame.linkCode = null;
                        activeLink = null;
                        linkOpen = false;
                    }
                }
                if (activeCode != null && activeCode.inline) {
                    frame.resumedCode = activeCode;
                    if (activeCode.text.length() > 0) finishCode(activeCode);
                    activeCode.text.setLength(0);
                    activeCode = null;
                    frame.link = new Link(attributes.getOrDefault("href", ""), attributes.get("title"));
                    activeLink = frame.link;
                    linkOpen = true;
                    inline("[", true, false);
                    frame.linkCode = new Code(true);
                    activeCode = frame.linkCode;
                    return;
                }
                if (activeLink != null) {
                    if (linkOpen) closeLink(activeLink);
                    for (int i = stack.size() - 1; i >= 0; i--) {
                        if (stack.get(i).link == activeLink) {
                            stack.get(i).link = null;
                            break;
                        }
                    }
                    activeLink = null;
                    linkOpen = false;
                }
                frame.link = new Link(attributes.getOrDefault("href", ""), attributes.get("title"));
                activeLink = frame.link;
                linkOpen = true;
                inline("[", true, false);
                return;
            }
            if (name.equals("img")) {
                String alt = ALT_ESCAPE.matcher(attributes.getOrDefault("alt", "")).replaceAll("\\\\$1");
                String close = "](" + destination(attributes.getOrDefault("src", "")) + title(attributes.get("title")) + ")";
                String open = "![";
                int available = CONTENT_BYTES - outputBytes - utf8Length(open + close);
                inline(open + sliceBytes(alt, Math.max(0, available)) + close, true, false);
                return;
            }
            if (name.equals("blockquote")) {
                suspendLink(frame);
                block();
                quoteDepth++;
                needsQuotePrefix = true;
                return;
            }
            if (name.equals("ul") || name.equals("ol")) {
                suspendLink(frame);
                Long start = jsParseInt(attributes.getOrDefault("start", "1"));
                ListState l = new ListState();
                l.ordered = name.equals("ol");
                l.next = start == null ? 1 : start;
                l.previous = activeList;
                frame.list = l;
                activeList = l;
                block();
                return;
            }
            if (name.equals("li")) {
                block();
                Long value = jsParseInt(attributes.getOrDefault("value", ""));
                if (activeList != null && activeList.ordered && value != null) activeList.next = value;
                String m = activeList != null && activeList.ordered ? (activeList.next++) + "." : "-";
                String indent = activeItem != null ? activeItem.indent : "";
                String prefix = indent.substring(0, Math.min(24, indent.length())) + m + " ";
                Item item = new Item();
                item.indent = repeat(" ", prefix.length());
                item.previous = activeItem;
                frame.item = item;
                activeItem = item;
                pendingIndent = "";
                inline(prefix);
                return;
            }
            if (name.equals("table")) {
                suspendLink(frame);
                tableDepth++;
                if (tableDepth == 1) {
                    block();
                    Table t = new Table();
                    t.start = output.size();
                    t.previous = activeTable;
                    frame.table = t;
                    activeTable = t;
                } else pendingSpace = true;
                return;
            }
            if (name.equals("tr")) {
                if (tableDepth != 1) {
                    pendingSpace = true;
                    return;
                }
                if (activeTable != null) activeTable.row = new ArrayList<>();
                return;
            }
            if (name.equals("th") || name.equals("td")) {
                if (tableDepth != 1) {
                    pendingSpace = true;
                    return;
                }
                String colspan = attributes.get("colspan");
                String rowspan = attributes.get("rowspan");
                if ((colspan != null && !colspan.isEmpty()) || (rowspan != null && !rowspan.isEmpty())) {
                    activeTable.fallback = true;
                }
                Cell c = new Cell();
                c.start = output.size();
                frame.cell = c;
                activeCell = c;
                return;
            }
            if (name.equals("caption")) {
                Caption c = new Caption();
                c.start = output.size();
                frame.caption = c;
                return;
            }
            if (name.equals("dt")) {
                block();
                inline("**");
                return;
            }
            if (name.equals("dd")) {
                inline("\n: ");
            }
        }

        void onText(String value) {
            if (stopped) {
                if (fallbackSuppressedDepth == 0 && fallbackOmittedDepth == 0) text(value);
                return;
            }
            Frame top = lastFrame();
            if (top != null && top.suppressed) return;
            text(value);
        }

        void onCloseTag(String name) {
            depth--;
            if (stopped) {
                if (fallbackOmittedDepth > 0 && omitted.contains(name)) fallbackOmittedDepth--;
                if (fallbackSuppressedDepth > 0 && depth < fallbackSuppressedDepth) fallbackSuppressedDepth = 0;
                return;
            }
            Frame frame = stack.isEmpty() ? null : stack.remove(stack.size() - 1);
            if (frame == null || frame.suppressed) return;
            if (frame.linkCode != null) {
                if (activeLink != frame.link || !linkOpen) {
                    frame.resumedCode.text.append(frame.linkCode.text);
                    activeCode = frame.resumedCode;
                    if (activeLink == frame.link) activeLink = null;
                    linkOpen = false;
                    return;
                }
                activeCode = null;
                finishCode(frame.linkCode);
                if (frame.link != null && linkOpen) closeLink(frame.link);
                activeLink = null;
                linkOpen = false;
                activeCode = frame.resumedCode;
                return;
            }
            if (activeCode != null && !activeCode.inline && frame.code == null) return;
            if (frame.code != null) {
                activeCode = null;
                finishCode(frame.code);
                if (frame.suspendedLink != null) activeLink = frame.suspendedLink;
                return;
            }
            if (name.equals("summary")) {
                if (activeDetails != null) activeDetails.summary = false;
                block();
                return;
            }
            if (name.equals("details")) {
                activeDetails = frame.details != null ? frame.details.previous : null;
                block();
                return;
            }
            if (name.equals("dt")) {
                inline("**");
                return;
            }
            if (name.equals("dd")) {
                block();
                return;
            }
            String marker = inlineMarker(name);
            if (marker != null) {
                boolean trailingSpace = pendingSpace;
                pendingSpace = false;
                if (frame.marker != null) activeMarker = frame.marker.previous;
                if (frame.marker != null && (frame.marker.block != blockCount || output.size() == frame.marker.index + 1)) {
                    output.set(frame.marker.index, new Chunk("", false));
                    pendingSpace = trailingSpace || frame.marker.leadingSpace;
                    return;
                }
                inline(marker);
                pendingSpace = trailingSpace || (frame.marker != null && frame.marker.leadingSpace);
                return;
            }
            if (name.equals("a")) {
                if (frame.link != null && (activeLink == frame.link || activeLink == null)) {
                    activeLink = frame.link;
                    if (linkOpen || (last != 0 && last != '\n')) closeLink(frame.link);
                    linkOpen = false;
                    activeLink = null;
                }
                return;
            }
            if (HEADING.matcher(name).matches() || blocks.contains(name)) {
                block();
                if (frame.suspendedLink != null) activeLink = frame.suspendedLink;
                return;
            }
            if (name.equals("blockquote")) {
                quoteDepth--;
                block();
                if (frame.suspendedLink != null) activeLink = frame.suspendedLink;
                return;
            }
            if (name.equals("li")) {
                activeItem = frame.item != null ? frame.item.previous : null;
                block();
                return;
            }
            if (name.equals("ul") || name.equals("ol")) {
                activeList = frame.list != null ? frame.list.previous : null;
                block();
                if (frame.suspendedLink != null) activeLink = frame.suspendedLink;
                return;
            }
            if ((name.equals("th") || name.equals("td")) && tableDepth == 1) {
                activeCell = null;
                if (frame.cell != null) {
                    String value = collapse(take(frame.cell.start));
                    value = CELL_PIPE.matcher(value).replaceAll("\\\\|");
                    if (activeTable != null && activeTable.row != null) activeTable.row.add(value);
                }
                return;
            }
            if (name.equals("tr")) {
                if (tableDepth != 1) return;
                if (activeTable != null && activeTable.row != null) activeTable.rows.add(activeTable.row);
                if (activeTable != null) activeTable.row = null;
                pendingSpace = true;
                return;
            }
            if (name.equals("caption") && frame.caption != null && activeTable != null) {
                activeTable.caption = collapse(take(frame.caption.start));
                return;
            }
            if (name.equals("table")) {
                tableDepth--;
                if (tableDepth == 0) {
                    Table table = frame.table;
                    activeTable = table != null ? table.previous : null;
                    if (table != null) {
                        String loose = collapse(take(table.start));
                        int width = table.rows.isEmpty() ? 0 : table.rows.get(0).size();
                        boolean rectangular = width > 0 && table.rows.stream().allMatch(r -> r.size() == width);
                        if (!loose.isEmpty()) {
                            append(loose);
                            block();
                        }
                        if (table.caption != null && !table.caption.isEmpty()) {
                            append(table.caption);
                            block();
                        }
                        if (!table.fallback && rectangular) {
                            String prefix = (quoteDepth > 0 ? quotePrefix() : "") + pendingIndent;
                            pendingIndent = "";
                            append(prefix + "| " + String.join(" | ", table.rows.get(0)) + " |\n" + prefix + "|"
                                    + repeat(" --- |", width));
                            for (List<String> row : table.rows.subList(1, table.rows.size())) {
                                append("\n" + prefix + "| " + String.join(" | ", row) + " |");
                            }
                        } else {
                            for (int index = 0; index < table.rows.size(); index++) {
                                if (index > 0) block();
                                append(String.join(" | ", table.rows.get(index)));
                            }
                        }
                    }
                    block();
                    if (frame.suspendedLink != null) activeLink = frame.suspendedLink;
                    return;
                }
                pendingSpace = true;
            }
        }

        String convert(String html) {
            Parser parser = new Parser(html, new Parser.Handler() {
                @Override
                public void openTag(String name, Map<String, String> attributes) {
                    onOpenTag(name, attributes);
                }

                @Override
                public void text(String value) {
                    onText(value);
                }

                @Override
                public void closeTag(String name) {
                    onCloseTag(name);
                }
            });
            parser.run();

            List<String> normalized = new ArrayList<>();
            StringBuilder pendingText = new StringBuilder();
            for (Chunk chunk : output) {
                if (chunk.raw) {
                    flushText(pendingText, normalized);
                    normalized.add(chunk.value);
                    continue;
                }
                pendingText.append(chunk.value);
            }
            flushText(pendingText, normalized);
            return sliceBytes(jsTrim(String.join("", normalized)), MAX_MARKDOWN_BYTES);
        }

        static void flushText(StringBuilder pendingText, List<String> normalized) {
            if (pendingText.length() == 0) return;
            String s = pendingText.toString();
            Matcher m = Pattern.compile("[ \\t]+\\n").matcher(s);
            StringBuilder sb = new StringBuilder();
            while (m.find()) m.appendReplacement(sb, m.group().startsWith("  ") ? "  \n" : "\n");
            m.appendTail(sb);
            String[] lines = Pattern.compile("\\n{3,}").matcher(sb).replaceAll("\n\n").split("\n", -1);
            List<String> mapped = new ArrayList<>();
            for (int index = 0; index < lines.length; index++) {
                String line = lines[index];
                if (!line.isEmpty()) {
                    mapped.add(line);
                    continue;
                }
                String before = index > 0 ? prefixOf(lines[index - 1]) : null;
                String after = index + 1 < lines.length ? prefixOf(lines[index + 1]) : null;
                if (before == null || after == null || before.length() == after.length()) {
                    mapped.add(line);
                    continue;
                }
                String repeated = repeat("> ", Math.min(before.length(), after.length()) / 2);
                int end = repeated.length();
                while (end > 0 && isJsSpace(repeated.charAt(end - 1))) end--;
                mapped.add(repeated.substring(0, end));
            }
            normalized.add(String.join("\n", mapped));
            pendingText.setLength(0);
        }

        static String prefixOf(String line) {
            Matcher m = QUOTE_PREFIX.matcher(line);
            return m.find() ? m.group() : null;
        }
    }

    // ------------------------------------------------------------------ minimal htmlparser2 replacement

    static final class Parser {
        interface Handler {
            void openTag(String name, Map<String, String> attributes);

            void text(String value);

            void closeTag(String name);
        }

        private static final int CHUNK = 64 * 1024;
        private static final Set<String> VOID = Set.of(
                "area", "base", "basefont", "br", "col", "command", "embed", "frame", "hr", "img", "input", "isindex",
                "keygen", "link", "meta", "param", "source", "track", "wbr");
        private static final Set<String> RAW = Set.of("script", "style");
        private static final Set<String> RCDATA = Set.of("title", "textarea");
        private static final Map<String, Set<String>> IMPLIES_CLOSE = new HashMap<>();

        static {
            put("tr", "tr", "th", "td");
            put("th", "th");
            put("td", "thead", "th", "td");
            put("body", "head", "link", "script");
            put("li", "li");
            put("p", "p");
            for (String h : new String[] {"h1", "h2", "h3", "h4", "h5", "h6"}) put(h, "p");
            put("select", "option", "optgroup");
            put("input", "select");
            put("output", "select");
            put("button", "button");
            put("datalist", "datalist");
            put("textarea", "select");
            put("option", "option");
            put("optgroup", "optgroup", "option");
            put("dd", "dt", "dd");
            put("dt", "dt", "dd");
            for (String b : new String[] {"address", "article", "aside", "blockquote", "details", "div", "dl",
                "fieldset", "figcaption", "figure", "footer", "form", "header", "hr", "main", "nav", "ol", "pre",
                "section", "table", "ul"}) {
                put(b, "p");
            }
            put("rt", "rt", "rp");
            put("rp", "rt", "rp");
            put("tbody", "thead", "tbody");
            put("tfoot", "thead", "tbody");
        }

        private static void put(String name, String... closes) {
            IMPLIES_CLOSE.put(name, Set.of(closes));
        }

        private static final Map<String, String> ENTITIES = new HashMap<>();

        static {
            String[][] table = {
                {"amp", "&"}, {"lt", "<"}, {"gt", ">"}, {"quot", "\""}, {"apos", "'"}, {"nbsp", "\u00A0"},
                {"copy", "\u00A9"}, {"reg", "\u00AE"}, {"trade", "\u2122"}, {"hellip", "\u2026"}, {"mdash", "\u2014"},
                {"ndash", "\u2013"}, {"lsquo", "\u2018"}, {"rsquo", "\u2019"}, {"ldquo", "\u201C"}, {"rdquo", "\u201D"},
                {"bull", "\u2022"}, {"middot", "\u00B7"}, {"laquo", "\u00AB"}, {"raquo", "\u00BB"}, {"times", "\u00D7"},
                {"divide", "\u00F7"}, {"euro", "\u20AC"}, {"pound", "\u00A3"}, {"yen", "\u00A5"}, {"cent", "\u00A2"},
                {"sect", "\u00A7"}, {"deg", "\u00B0"}, {"plusmn", "\u00B1"}, {"larr", "\u2190"}, {"rarr", "\u2192"},
                {"uarr", "\u2191"}, {"darr", "\u2193"}, {"para", "\u00B6"}, {"shy", "\u00AD"}, {"ensp", "\u2002"},
                {"emsp", "\u2003"}, {"thinsp", "\u2009"}, {"zwnj", "\u200C"}, {"zwj", "\u200D"}
            };
            for (String[] e : table) ENTITIES.put(e[0], e[1]);
        }

        private static final Set<String> LEGACY = Set.of("amp", "lt", "gt", "quot", "nbsp", "copy", "reg");

        private final String html;
        private final Handler cbs;
        private final List<String> stack = new ArrayList<>();
        private int index;

        Parser(String html, Handler cbs) {
            this.html = html;
            this.cbs = cbs;
        }

        void run() {
            int n = html.length();
            index = 0;
            while (index < n) {
                char c = html.charAt(index);
                if (c == '<') {
                    if (!tag()) {
                        emitText(index, index + 1);
                        index++;
                    }
                } else if (c == '&') {
                    entityText();
                } else {
                    int end = index;
                    while (end < n && html.charAt(end) != '<' && html.charAt(end) != '&') end++;
                    emitText(index, end);
                    index = end;
                }
            }
            while (!stack.isEmpty()) cbs.closeTag(stack.remove(stack.size() - 1));
        }

        /** Emits text, split where the 64 KiB input chunks of the streaming parser would split it. */
        private void emitText(int start, int end) {
            while (start < end) {
                int boundary = (start / CHUNK + 1) * CHUNK;
                int stop = Math.min(end, boundary);
                cbs.text(html.substring(start, stop));
                start = stop;
            }
        }

        private void entityText() {
            int[] consumed = new int[1];
            String decoded = decodeEntity(index, consumed);
            if (decoded == null) {
                emitText(index, index + 1);
                index++;
            } else {
                cbs.text(decoded);
                index += consumed[0];
            }
        }

        /** Decodes the entity at {@code at}; returns null (not an entity) or the text, setting consumed[0]. */
        private String decodeEntity(int at, int[] consumed) {
            int n = html.length();
            if (at + 1 >= n) return null;
            if (html.charAt(at + 1) == '#') {
                int i = at + 2;
                boolean hex = i < n && (html.charAt(i) == 'x' || html.charAt(i) == 'X');
                if (hex) i++;
                int start = i;
                while (i < n && Character.digit(html.charAt(i), hex ? 16 : 10) >= 0) i++;
                if (i == start) return null;
                long cp;
                try {
                    cp = Long.parseLong(html.substring(start, i), hex ? 16 : 10);
                } catch (NumberFormatException e) {
                    cp = 0xFFFD;
                }
                if (i < n && html.charAt(i) == ';') i++;
                if (cp == 0 || cp > 0x10FFFF || (cp >= 0xD800 && cp <= 0xDFFF)) cp = 0xFFFD;
                consumed[0] = i - at;
                return new String(Character.toChars((int) cp));
            }
            int i = at + 1;
            while (i < n && Character.isLetterOrDigit(html.charAt(i)) && html.charAt(i) < 128) i++;
            if (i == at + 1) return null;
            String name = html.substring(at + 1, i);
            if (i < n && html.charAt(i) == ';' && ENTITIES.containsKey(name)) {
                consumed[0] = i + 1 - at;
                return ENTITIES.get(name);
            }
            if (LEGACY.contains(name)) {
                consumed[0] = i - at;
                return ENTITIES.get(name);
            }
            return null;
        }

        private String decodeAll(String s) {
            if (s.indexOf('&') < 0) return s;
            Parser p = new Parser(s, cbs);
            StringBuilder sb = new StringBuilder();
            int i = 0;
            int[] consumed = new int[1];
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == '&') {
                    String d = p.decodeEntity(i, consumed);
                    if (d != null) {
                        sb.append(d);
                        i += consumed[0];
                        continue;
                    }
                }
                sb.append(c);
                i++;
            }
            return sb.toString();
        }

        private static boolean isLetter(char c) {
            return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
        }

        private static boolean isSpace(char c) {
            return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f';
        }

        /** Handles a construct starting at '<'. Returns false when the '<' is plain text. */
        private boolean tag() {
            int n = html.length();
            if (index + 1 >= n) return false;
            char d = html.charAt(index + 1);
            if (isLetter(d)) {
                openTag();
                return true;
            }
            if (d == '/') {
                if (index + 2 < n && isLetter(html.charAt(index + 2))) {
                    closeTag();
                    return true;
                }
                if (index + 2 < n && html.charAt(index + 2) == '>') {
                    index += 3;
                    return true;
                }
                if (index + 2 < n) {
                    skipTo(">");
                    return true;
                }
                return false;
            }
            if (d == '!') {
                if (html.startsWith("<!--", index)) {
                    int end = html.indexOf("-->", index + 4);
                    index = end < 0 ? n : end + 3;
                } else {
                    skipTo(">");
                }
                return true;
            }
            if (d == '?') {
                skipTo(">");
                return true;
            }
            return false;
        }

        private void skipTo(String terminator) {
            int end = html.indexOf(terminator, index + 2);
            index = end < 0 ? html.length() : end + terminator.length();
        }

        private void openTag() {
            int n = html.length();
            int i = index + 1;
            int start = i;
            while (i < n && !isSpace(html.charAt(i)) && html.charAt(i) != '/' && html.charAt(i) != '>') i++;
            String name = html.substring(start, i).toLowerCase(Locale.ROOT);
            Map<String, String> attributes = new LinkedHashMap<>();
            boolean closed = false;
            while (i < n) {
                char c = html.charAt(i);
                if (isSpace(c) || c == '/') {
                    i++;
                    continue;
                }
                if (c == '>') {
                    closed = true;
                    i++;
                    break;
                }
                int ns = i;
                while (i < n && !isSpace(html.charAt(i)) && html.charAt(i) != '=' && html.charAt(i) != '>'
                        && html.charAt(i) != '/') {
                    i++;
                }
                if (i == ns) { // a stray '=' starts a name in browsers; consume it
                    i++;
                    continue;
                }
                String attr = html.substring(ns, i).toLowerCase(Locale.ROOT);
                int j = i;
                while (j < n && isSpace(html.charAt(j))) j++;
                String value = "";
                if (j < n && html.charAt(j) == '=') {
                    j++;
                    while (j < n && isSpace(html.charAt(j))) j++;
                    if (j < n && (html.charAt(j) == '"' || html.charAt(j) == '\'')) {
                        char q = html.charAt(j);
                        int close = html.indexOf(q, j + 1);
                        if (close < 0) {
                            index = n;
                            return;
                        }
                        value = decodeAll(html.substring(j + 1, close));
                        j = close + 1;
                    } else {
                        int vs = j;
                        while (j < n && !isSpace(html.charAt(j)) && html.charAt(j) != '>') j++;
                        value = decodeAll(html.substring(vs, j));
                    }
                    i = j;
                } else {
                    i = Math.max(i, ns);
                }
                attributes.putIfAbsent(attr, value);
            }
            if (!closed) {
                index = n;
                return;
            }
            index = i;
            openTagNow(name, attributes);
            if (RAW.contains(name) || RCDATA.contains(name)) rawText(name);
        }

        private void openTagNow(String name, Map<String, String> attributes) {
            Set<String> implied = IMPLIES_CLOSE.get(name);
            if (implied != null) {
                while (!stack.isEmpty() && implied.contains(stack.get(stack.size() - 1))) {
                    cbs.closeTag(stack.remove(stack.size() - 1));
                }
            }
            if (VOID.contains(name)) {
                cbs.openTag(name, attributes);
                cbs.closeTag(name);
                return;
            }
            stack.add(name);
            cbs.openTag(name, attributes);
        }

        private void rawText(String name) {
            String lower = html.toLowerCase(Locale.ROOT);
            int n = html.length();
            int from = index;
            int end = from;
            while (true) {
                int found = lower.indexOf("</" + name, end);
                if (found < 0) {
                    end = n;
                    break;
                }
                int after = found + 2 + name.length();
                if (after >= n || isSpace(html.charAt(after)) || html.charAt(after) == '>' || html.charAt(after) == '/') {
                    end = found;
                    break;
                }
                end = found + 2;
            }
            if (RCDATA.contains(name)) {
                String body = html.substring(from, end);
                int i = 0;
                int[] consumed = new int[1];
                int runStart = 0;
                while (i < body.length()) {
                    if (body.charAt(i) == '&') {
                        String dec = new Parser(body, cbs).decodeEntity(i, consumed);
                        if (dec != null) {
                            if (i > runStart) cbs.text(body.substring(runStart, i));
                            cbs.text(dec);
                            i += consumed[0];
                            runStart = i;
                            continue;
                        }
                    }
                    i++;
                }
                if (runStart < body.length()) cbs.text(body.substring(runStart));
            } else if (end > from) {
                emitText(from, end);
            }
            index = end;
        }

        private void closeTag() {
            int n = html.length();
            int i = index + 2;
            int start = i;
            while (i < n && !isSpace(html.charAt(i)) && html.charAt(i) != '/' && html.charAt(i) != '>') i++;
            String name = html.substring(start, i).toLowerCase(Locale.ROOT);
            int gt = html.indexOf('>', i);
            if (gt < 0) {
                index = n;
                return;
            }
            index = gt + 1;
            int found = stack.lastIndexOf(name);
            if (found >= 0) {
                while (stack.size() > found) cbs.closeTag(stack.remove(stack.size() - 1));
            } else if (name.equals("p")) {
                cbs.openTag("p", new LinkedHashMap<>());
                cbs.closeTag("p");
            } else if (name.equals("br")) {
                cbs.openTag("br", new LinkedHashMap<>());
                cbs.closeTag("br");
            }
        }
    }
}
