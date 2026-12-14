package opencode.core.tool.plugin;

import java.util.ArrayList;
import java.util.List;
import opencode.schema.FileDiff.Info;

/**
 * Port of core/src/tool/plugin/file-diff.ts (namespace {@code fileDiff}). Upstream uses the npm {@code diff} package
 * ({@code structuredPatch} + {@code formatPatch}); this is a Java re-implementation of the same output format: a line
 * diff (Myers, after trimming the common prefix and suffix), 4 lines of context as jsdiff's default, deletions before
 * insertions inside each change, and the {@code Index:}/{@code ===}/{@code ---}/{@code +++} header.
 *
 * <p>Known divergence: jsdiff's exact choice among equally short edit scripts is not reproduced, so on ambiguous
 * diffs the hunks may differ in which equal lines are shown as changed.
 */
public final class FileDiff {
    private FileDiff() {}

    private static final int CONTEXT = 4;

    /** Upstream {@code fileDiff(file, before, after)} with the default {@code "modified"} status. */
    public static Info fileDiff(String file, String before, String after) {
        return fileDiff(file, before, after, "modified");
    }

    /** Upstream {@code fileDiff(file, before, after, status)}. */
    public static Info fileDiff(String file, String before, String after, String status) {
        if (before.isEmpty() || after.isEmpty()) return whole(file, before, after, status);
        return structured(file, before, after, status);
    }

    private static Info structured(String file, String before, String after, String status) {
        String[] a = tokens(before);
        String[] b = tokens(after);
        List<Entry> entries = entries(diff(a, b), a, b);
        StringBuilder out = new StringBuilder(header(file));
        int additions = 0;
        int deletions = 0;
        for (int[] range : hunkRanges(entries)) {
            int oldBefore = 0;
            int newBefore = 0;
            for (int i = 0; i < range[0]; i++) {
                if (entries.get(i).type() != '+') oldBefore++;
                if (entries.get(i).type() != '-') newBefore++;
            }
            int oldLines = 0;
            int newLines = 0;
            for (int i = range[0]; i <= range[1]; i++) {
                Entry e = entries.get(i);
                if (e.type() != '+') oldLines++;
                if (e.type() != '-') newLines++;
                if (e.type() == '+') additions++;
                if (e.type() == '-') deletions++;
            }
            int oldStart = oldLines == 0 ? oldBefore : oldBefore + 1;
            int newStart = newLines == 0 ? newBefore : newBefore + 1;
            out.append("@@ -").append(oldStart).append(',').append(oldLines)
                    .append(" +").append(newStart).append(',').append(newLines).append(" @@\n");
            for (int i = range[0]; i <= range[1]; i++) {
                Entry e = entries.get(i);
                out.append(e.type()).append(e.text());
                if (!e.text().endsWith("\n")) out.append("\n\\ No newline at end of file\n");
            }
        }
        return new Info(file, out.toString(), additions, deletions, status, null);
    }

    private static String header(String file) {
        return "Index: " + file + "\n" + "=".repeat(67) + "\n--- " + file + "\n+++ " + file + "\n";
    }

    /**
     * A change from or to an empty file is every line added or removed: the patch {@code structuredPatch} would build,
     * without diffing.
     */
    private static Info whole(String file, String before, String after, String status) {
        String header = header(file);
        boolean added = before.isEmpty();
        String text = added ? after : before;
        if (text.isEmpty()) return new Info(file, header, 0, 0, status, null);
        String sign = added ? "+" : "-";
        boolean ended = text.endsWith("\n");
        String body = ended ? text.substring(0, text.length() - 1) : text;
        int count = 1;
        for (int i = body.indexOf('\n'); i != -1; i = body.indexOf('\n', i + 1)) count++;
        String range = added ? "@@ -0,0 +1," + count + " @@" : "@@ -1," + count + " +0,0 @@";
        String patch = header + range + "\n" + sign + body.replace("\n", "\n" + sign) + "\n"
                + (ended ? "" : "\\ No newline at end of file\n");
        return new Info(file, patch, added ? count : 0, added ? 0 : count, status, null);
    }

    /** Splits text into lines, each keeping its trailing newline (jsdiff's line tokens). */
    private static String[] tokens(String text) {
        List<String> out = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                out.add(text.substring(start, i + 1));
                start = i + 1;
            }
        }
        if (start < text.length()) out.add(text.substring(start));
        return out.toArray(new String[0]);
    }

    /** One line of the unified body: ' ' context, '-' removed, '+' added. */
    private record Entry(char type, String text) {}

    /** Edit operation: kind '=', '-' or '+' with the token index in a (old) or b (new). */
    private record Op(char kind, int index) {}

    private static List<Entry> entries(List<Op> ops, String[] a, String[] b) {
        List<Entry> out = new ArrayList<>();
        int i = 0;
        while (i < ops.size()) {
            if (ops.get(i).kind() == '=') {
                out.add(new Entry(' ', a[ops.get(i).index()]));
                i++;
                continue;
            }
            // A change block lists its removals before its insertions.
            int j = i;
            while (j < ops.size() && ops.get(j).kind() != '=') j++;
            for (int k = i; k < j; k++) if (ops.get(k).kind() == '-') out.add(new Entry('-', a[ops.get(k).index()]));
            for (int k = i; k < j; k++) if (ops.get(k).kind() == '+') out.add(new Entry('+', b[ops.get(k).index()]));
            i = j;
        }
        return out;
    }

    /** Groups changed entries into hunks, merging changes separated by at most 2 * CONTEXT unchanged lines. */
    private static List<int[]> hunkRanges(List<Entry> entries) {
        List<int[]> ranges = new ArrayList<>();
        for (int p = 0; p < entries.size(); p++) {
            if (entries.get(p).type() == ' ') continue;
            int start = Math.max(0, p - CONTEXT);
            int end = Math.min(entries.size() - 1, p + CONTEXT);
            if (!ranges.isEmpty() && start <= ranges.get(ranges.size() - 1)[1] + 1) {
                int[] last = ranges.get(ranges.size() - 1);
                last[1] = Math.max(last[1], end);
            } else {
                ranges.add(new int[] {start, end});
            }
        }
        return ranges;
    }

    /** Myers shortest edit script over the tokens, with the common prefix and suffix trimmed first. */
    private static List<Op> diff(String[] a, String[] b) {
        int n = a.length;
        int m = b.length;
        int start = 0;
        while (start < n && start < m && a[start].equals(b[start])) start++;
        int endA = n;
        int endB = m;
        while (endA > start && endB > start && a[endA - 1].equals(b[endB - 1])) {
            endA--;
            endB--;
        }
        List<Op> ops = new ArrayList<>();
        for (int i = 0; i < start; i++) ops.add(new Op('=', i));
        myers(a, start, endA, b, start, endB, ops);
        for (int k = 0; k < n - endA; k++) ops.add(new Op('=', endA + k));
        return ops;
    }

    private static void myers(String[] a, int sa, int ea, String[] b, int sb, int eb, List<Op> out) {
        int nn = ea - sa;
        int mm = eb - sb;
        int max = nn + mm;
        int off = max + 1;
        int[] v = new int[2 * max + 3];
        List<int[]> trace = new ArrayList<>();
        int found = -1;
        search:
        for (int d = 0; d <= max; d++) {
            trace.add(v.clone());
            for (int k = -d; k <= d; k += 2) {
                int x;
                if (k == -d || (k != d && v[off + k - 1] < v[off + k + 1])) x = v[off + k + 1];
                else x = v[off + k - 1] + 1;
                int y = x - k;
                while (x < nn && y < mm && a[sa + x].equals(b[sb + y])) {
                    x++;
                    y++;
                }
                v[off + k] = x;
                if (x >= nn && y >= mm) {
                    found = d;
                    break search;
                }
            }
        }
        List<Op> reversed = new ArrayList<>();
        int x = nn;
        int y = mm;
        for (int d = found; d >= 0; d--) {
            int[] vv = trace.get(d);
            int k = x - y;
            int prevK = (k == -d || (k != d && vv[off + k - 1] < vv[off + k + 1])) ? k + 1 : k - 1;
            int prevX = vv[off + prevK];
            int prevY = prevX - prevK;
            while (x > prevX && y > prevY) {
                reversed.add(new Op('=', sa + x - 1));
                x--;
                y--;
            }
            if (d > 0) {
                if (x == prevX) reversed.add(new Op('+', sb + prevY));
                else reversed.add(new Op('-', sa + prevX));
            }
            x = prevX;
            y = prevY;
        }
        for (int i = reversed.size() - 1; i >= 0; i--) out.add(reversed.get(i));
    }
}
