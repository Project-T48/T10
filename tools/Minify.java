import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Comment minifier for Java sources. Code is never touched: every file is checked afterwards by
 * comparing its comment-free token stream before and after, and left unchanged if they differ.
 *
 * Usage, from the repository root (JDK 21, no build needed):
 *     java tools/Minify.java src/main/java src/test/java
 * Idempotent: a second run changes nothing. Commit before running, and review with git diff.
 *
 * Deliberately not run on src/main/resources/db/migration: Flyway checksums each migration, and
 * editing a comment in one already applied makes every existing database refuse to start.
 *
 * Rules:
 *  - javadoc: first sentence of the description (history sentences skipped), plus @param/@return/
 *    @throws/@exception/@deprecated each reduced to their first sentence; other tags dropped;
 *    emptied javadoc removed.
 *  - line comments: a run of consecutive own-line comments, or a trailing comment, becomes its first
 *    non-history sentence (cut at ". ", " — ", "; "); pure separators and pure history are removed.
 *  - plain block comments: removed.
 */
public class Minify {

    enum Kind { CODE, LINE, BLOCK, JAVADOC, LITERAL }

    record Seg(Kind kind, int start, int end) { }

    static final int WIDTH = 100;
    /** Sentences about the past. The version pattern targets T10's own 0.x.y numbering: widen it past 1.0. */
    static final Pattern HISTORY = Pattern.compile(
            "(?i)(used to|\\b0\\.\\d+\\.\\d+\\b|^(previously|formerly|until now|this was|it was|avant|jusqu)\\b)");

    public static void main(String[] args) throws IOException {
        int changed = 0, skipped = 0, files = 0;
        long before = 0, after = 0;
        for (String root : args) {
            List<Path> paths;
            try (Stream<Path> s = Files.walk(Path.of(root))) {
                paths = s.filter(p -> p.toString().endsWith(".java")).sorted().toList();
            }
            for (Path p : paths) {
                files++;
                String src = Files.readString(p, StandardCharsets.UTF_8);
                String out = minify(src);
                before += countCommentLines(src);
                after += countCommentLines(out);
                if (out.equals(src)) {
                    continue;
                }
                if (!codeOf(src).equals(codeOf(out))) {
                    System.out.println("SKIPPED (code would change): " + p);
                    skipped++;
                    continue;
                }
                Files.writeString(p, out, StandardCharsets.UTF_8);
                changed++;
            }
        }
        System.out.println("files=" + files + " changed=" + changed + " skipped=" + skipped
                + " commentLines " + before + " -> " + after);
    }

    // ---------------------------------------------------------------- lexer

    static List<Seg> lex(String s) {
        List<Seg> segs = new ArrayList<>();
        int i = 0, n = s.length(), codeStart = 0;
        while (i < n) {
            char c = s.charAt(i);
            int litEnd = -1;
            Kind k = null;
            int end = -1;
            if (s.startsWith("\"\"\"", i)) {
                int j = i + 3;
                while (j < n) {
                    if (s.charAt(j) == '\\') { j += 2; continue; }
                    if (s.startsWith("\"\"\"", j)) { j += 3; break; }
                    j++;
                }
                litEnd = j;
            } else if (c == '"' || c == '\'') {
                int j = i + 1;
                while (j < n && s.charAt(j) != c) {
                    if (s.charAt(j) == '\\') j++;
                    j++;
                }
                litEnd = Math.min(j + 1, n);
            } else if (s.startsWith("//", i)) {
                int j = s.indexOf('\n', i);
                end = j < 0 ? n : j;
                k = Kind.LINE;
            } else if (s.startsWith("/**", i) && !s.startsWith("/**/", i)) {
                int j = s.indexOf("*/", i + 3);
                end = j < 0 ? n : j + 2;
                k = Kind.JAVADOC;
            } else if (s.startsWith("/*", i)) {
                int j = s.indexOf("*/", i + 2);
                end = j < 0 ? n : j + 2;
                k = Kind.BLOCK;
            }
            if (litEnd >= 0) {
                if (codeStart < i) segs.add(new Seg(Kind.CODE, codeStart, i));
                segs.add(new Seg(Kind.LITERAL, i, litEnd));
                i = litEnd;
                codeStart = i;
            } else if (k != null) {
                if (codeStart < i) segs.add(new Seg(Kind.CODE, codeStart, i));
                segs.add(new Seg(k, i, end));
                i = end;
                codeStart = i;
            } else {
                i++;
            }
        }
        if (codeStart < n) segs.add(new Seg(Kind.CODE, codeStart, n));
        return segs;
    }

    /** Code with comments removed and whitespace collapsed — what must not change. */
    static String codeOf(String s) {
        StringBuilder b = new StringBuilder();
        for (Seg g : lex(s)) {
            switch (g.kind) {
                case LITERAL -> b.append(s, g.start, g.end);
                case CODE -> b.append(s.substring(g.start, g.end).replaceAll("\\s+", " "));
                default -> b.append(' ');
            }
        }
        return b.toString().replaceAll(" +", " ").trim();
    }

    static long countCommentLines(String s) {
        long count = 0;
        for (Seg g : lex(s)) {
            if (g.kind == Kind.LINE || g.kind == Kind.BLOCK || g.kind == Kind.JAVADOC) {
                count += s.substring(g.start, g.end).chars().filter(ch -> ch == '\n').count() + 1;
            }
        }
        return count;
    }

    // ---------------------------------------------------------------- rewriting

    static String minify(String s) {
        List<Seg> segs = lex(s);
        StringBuilder out = new StringBuilder();
        int pos = 0;
        for (int idx = 0; idx < segs.size(); idx++) {
            Seg g = segs.get(idx);
            if (g.kind == Kind.CODE || g.kind == Kind.LITERAL) {
                continue;
            }
            int lineStart = s.lastIndexOf('\n', g.start - 1) + 1;
            boolean ownLine = s.substring(lineStart, g.start).isBlank();
            String indent = ownLine ? s.substring(lineStart, g.start) : "";

            if (g.kind == Kind.LINE && ownLine) {
                // Gather the run of own-line comments on consecutive lines.
                List<Seg> run = new ArrayList<>(List.of(g));
                int k = idx;
                boolean title = s.substring(g.start + 2, g.end).trim().matches("^(---|===).*");
                while (!title && k + 2 < segs.size()) {
                    Seg between = segs.get(k + 1), next = segs.get(k + 2);
                    if (between.kind == Kind.CODE && next.kind == Kind.LINE
                            && s.substring(between.start, between.end).matches("[ \\t]*\\r?\\n[ \\t]*")) {
                        run.add(next);
                        k += 2;
                    } else {
                        break;
                    }
                }
                String kept;
                if (title) {
                    // A section title stays alone: the lines after it form a comment of their own.
                    kept = s.substring(g.start + 2, g.end).trim();
                } else {
                    StringBuilder text = new StringBuilder();
                    for (Seg r : run) text.append(s, r.start + 2, r.end).append(' ');
                    kept = lineSummary(text.toString());
                }
                Seg last = run.get(run.size() - 1);
                int lineEnd = s.indexOf('\n', last.end);
                lineEnd = lineEnd < 0 ? s.length() : lineEnd + 1;
                out.append(s, pos, lineStart);
                if (kept != null) {
                    StringBuilder wrapped = new StringBuilder();
                    wrap(wrapped, indent, kept, "// ");
                    out.append(wrapped);
                }
                pos = lineEnd;
                idx = k;
            } else if (g.kind == Kind.LINE) {
                String kept = lineSummary(s.substring(g.start + 2, g.end));
                String code = s.substring(pos, g.start);
                out.append(kept == null ? code.stripTrailing() : code).append(kept == null ? "" : "// " + kept);
                pos = g.end;
            } else if (g.kind == Kind.BLOCK) {
                if (ownLine) {
                    int lineEnd = s.indexOf('\n', g.end);
                    lineEnd = lineEnd < 0 ? s.length() : lineEnd + 1;
                    out.append(s, pos, lineStart);
                    pos = lineEnd;
                } else {
                    out.append(s, pos, g.start).append(' ');
                    pos = g.end;
                }
            } else {
                String doc = javadoc(s.substring(g.start, g.end), indent);
                if (ownLine) {
                    int lineEnd = s.indexOf('\n', g.end);
                    lineEnd = lineEnd < 0 ? s.length() : lineEnd + 1;
                    out.append(s, pos, lineStart);
                    if (doc != null) out.append(doc).append('\n');
                    pos = lineEnd;
                    // A declaration may follow on the same line as "*/"; keep it.
                    String rest = s.substring(g.end, lineEnd);
                    if (!rest.isBlank()) {
                        out.append(indent).append(rest.stripLeading());
                    }
                } else {
                    out.append(s, pos, g.start).append(doc == null ? " " : doc.strip());
                    pos = g.end;
                }
            }
        }
        out.append(s.substring(pos));
        return out.toString().replaceAll("\\n([ \\t]*\\n){2,}", "\n\n");
    }

    // ---------------------------------------------------------------- text

    static String lineSummary(String raw) {
        String t = raw.replaceAll("\\s+", " ").trim();
        if (t.isEmpty() || !t.matches(".*[A-Za-zÀ-ÿ].*")) return null;
        for (String sentence : sentences(t, true)) {
            if (!HISTORY.matcher(sentence).find()) return sentence;
        }
        return null;
    }

    static String javadoc(String raw, String indent) {
        String body = raw.substring(3, raw.length() - 2);
        StringBuilder text = new StringBuilder();
        for (String line : body.split("\\r?\\n")) {
            text.append(line.replaceFirst("^\\s*\\*?", "").trim()).append('\n');
        }
        String all = text.toString();
        // Description = before the first block tag at the start of a line.
        String[] parts = all.split("\\n(?=@\\w)", -1);
        String description = parts[0];
        int stop = firstIndex(description, "<p>", "<ul>", "<ol>", "<pre>", "<table>", "\n\n");
        if (stop >= 0) description = description.substring(0, stop);
        String summary = null;
        for (String sentence : sentences(clean(description), false)) {
            if (!HISTORY.matcher(sentence).find()) { summary = sentence; break; }
        }
        List<String> tags = new ArrayList<>();
        for (int i = 1; i < parts.length; i++) {
            String tag = clean(parts[i]);
            String name = tag.split("\\s+", 2)[0];
            if (!Set.of("@param", "@return", "@throws", "@exception", "@deprecated").contains(name)) continue;
            String[] words = tag.split("\\s+", name.equals("@return") || name.equals("@deprecated") ? 2 : 3);
            String head = name.equals("@return") || name.equals("@deprecated") ? name : words[0] + " " + (words.length > 1 ? words[1] : "");
            String tail = words.length > (head.contains(" ") ? 2 : 1) ? words[words.length - 1] : "";
            List<String> firsts = sentences(tail, true);
            tags.add(firsts.isEmpty() ? head : head + " " + firsts.get(0));
        }
        if (summary == null && tags.isEmpty()) return null;
        if (tags.isEmpty() && indent.length() + summary.length() + 7 <= WIDTH) {
            return indent + "/** " + summary + " */";
        }
        StringBuilder doc = new StringBuilder(indent).append("/**\n");
        if (summary != null) wrap(doc, indent, summary);
        if (summary != null && !tags.isEmpty()) doc.append(indent).append(" *\n");
        for (String tag : tags) wrap(doc, indent, tag);
        return doc.append(indent).append(" */").toString();
    }

    static String clean(String t) {
        return t.replaceAll("</?(b|i|em|strong|br|p)\\s*/?>", "").replaceAll("\\s+", " ").trim();
    }

    static int firstIndex(String s, String... marks) {
        int best = -1;
        for (String m : marks) {
            int i = s.indexOf(m);
            if (i >= 0 && (best < 0 || i < best)) best = i;
        }
        return best;
    }

    /** Sentences, cut at ". " outside {@...}; for line comments also at " — " and "; ". */
    static List<String> sentences(String t, boolean line) {
        List<String> result = new ArrayList<>();
        int depth = 0, start = 0;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '{') depth++;
            else if (c == '}') depth = Math.max(0, depth - 1);
            if (depth > 0) continue;
            int cut = -1;
            if (c == '.' && (i + 1 == t.length() || t.charAt(i + 1) == ' ')) {
                String before = t.substring(Math.max(0, i - 4), i).toLowerCase();
                if (!before.endsWith("e.g") && !before.endsWith("i.e") && !before.endsWith("etc")) cut = i + 1;
            } else if (line && (t.startsWith(" — ", i) || (c == ';' && i + 1 < t.length() && t.charAt(i + 1) == ' '))) {
                cut = i;
            }
            // A numbered step ("7. Awaiting…", "7b. …") is not a sentence yet.
            if (cut >= 0) {
                String candidate = t.substring(start, cut).trim();
                if (!candidate.matches(".*[A-Za-zÀ-ÿ]{2,}.*") || candidate.matches("(?i)^[\\W_]*\\d+(bis|ter|[a-z])?\\.$")) cut = -1;
            }
            if (cut >= 0) {
                String sentence = t.substring(start, cut).trim();
                if (!sentence.isEmpty()) result.add(sentence);
                start = cut + (t.startsWith(" — ", i) ? 3 : 1);
                i = start - 1;
            }
        }
        String tail = t.substring(Math.min(start, t.length())).trim();
        if (!tail.isEmpty()) result.add(tail);
        return result;
    }

    /** Words, never splitting inside {@...}. */
    static List<String> words(String text) {
        List<String> words = new ArrayList<>();
        StringBuilder w = new StringBuilder();
        int depth = 0;
        for (char c : text.toCharArray()) {
            if (c == '{') depth++;
            if (c == '}') depth = Math.max(0, depth - 1);
            if (c == ' ' && depth == 0) {
                if (w.length() > 0) words.add(w.toString());
                w.setLength(0);
            } else {
                w.append(c);
            }
        }
        if (w.length() > 0) words.add(w.toString());
        return words;
    }

    static void wrap(StringBuilder doc, String indent, String text) {
        wrap(doc, indent, text, " * ");
    }

    /** Folds {@code text} at {@link #WIDTH}, each line starting with {@code indent + marker}. */
    static void wrap(StringBuilder doc, String indent, String text, String marker) {
        String prefix = indent + marker;
        StringBuilder line = new StringBuilder(prefix);
        for (String word : words(text)) {
            if (line.length() > prefix.length() && line.length() + 1 + word.length() > WIDTH) {
                doc.append(line.toString().stripTrailing()).append('\n');
                line = new StringBuilder(prefix);
            }
            if (line.length() > prefix.length()) line.append(' ');
            line.append(word);
        }
        doc.append(line.toString().stripTrailing()).append('\n');
    }
}
