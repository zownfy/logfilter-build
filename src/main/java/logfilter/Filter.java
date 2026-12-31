package logfilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Filter {
    private static final Pattern START = Pattern.compile("^\\[\\d\\d:\\d\\d:\\d\\d\\].*");

    // Fabric's startup line, e.g. "[00:00:01] [main/INFO] (FabricLoader): Loading 87 mods:"
    // followed by one "\t- modid version" bullet per mod, with nested jar-in-jar mods
    // indented one tab deeper under their parent.
    private static final Pattern MOD_LIST_HEADER = Pattern.compile("(?i).*\\bloading\\s+(\\d+)\\s+mods:\\s*$");
    private static final Pattern BULLET = Pattern.compile("^(\\t+)-\\s.*");

    /** Drops matching entries, including their stack trace lines, except the mod list (see filterModList). */
    public static List<String> apply(List<String> lines, List<String> words) {
        List<String> out = new ArrayList<>();
        out.add("### FILTERED COPY - hidden: " + words + " - full log is latest.log ###");
        int from = 0;
        for (int i = 1; i <= lines.size(); i++) {
            if (i < lines.size() && !START.matcher(lines.get(i)).matches()) continue;
            List<String> entry = lines.subList(from, i);
            if (entry.stream().noneMatch(line -> mentions(line, words))) {
                out.addAll(entry);
            } else {
                List<String> trimmed = filterModList(entry, words);
                if (trimmed != null) out.addAll(trimmed);
            }
            from = i;
        }
        return out;
    }

    /**
     * If this entry is Fabric's "Loading N mods:" listing, strips only the bullets that mention a
     * filtered word (and their nested children) and lowers N to match, so the header and the list
     * stay consistent instead of showing a gap. Returns null for any other kind of entry, meaning
     * the caller should drop it whole as before.
     */
    private static List<String> filterModList(List<String> entry, List<String> words) {
        Matcher header = MOD_LIST_HEADER.matcher(entry.get(0));
        if (!header.matches()) return null;

        List<String> kept = new ArrayList<>();
        kept.add(entry.get(0));
        int removed = 0;
        int i = 1;
        while (i < entry.size()) {
            Matcher bullet = BULLET.matcher(entry.get(i));
            if (!bullet.matches()) {
                kept.add(entry.get(i));
                i++;
                continue;
            }
            int depth = bullet.group(1).length();
            int j = i + 1;
            while (j < entry.size()) {
                Matcher child = BULLET.matcher(entry.get(j));
                if (child.matches() && child.group(1).length() > depth) j++;
                else break;
            }
            List<String> block = entry.subList(i, j);
            if (block.stream().anyMatch(line -> mentions(line, words))) removed += block.size();
            else kept.addAll(block);
            i = j;
        }

        int total = Integer.parseInt(header.group(1));
        StringBuilder newHeader = new StringBuilder(kept.get(0));
        newHeader.replace(header.start(1), header.end(1), String.valueOf(total - removed));
        kept.set(0, newHeader.toString());
        return kept;
    }

    /** Rewrites the log in place at the same length, so the game's open writer stays at the true end. */
    public static void clean(Path file, List<String> words) throws IOException {
        // ISO-8859-1 keeps every byte as it is
        String old = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
        List<String> kept = apply(old.lines().toList(), words);
        StringBuilder text = new StringBuilder();
        for (String line : kept.subList(1, kept.size())) text.append(line).append('\n');
        while (text.length() < old.length()) text.append('\n');
        // no truncate: anything the game appended after the read survives
        Files.write(file, text.toString().getBytes(StandardCharsets.ISO_8859_1), StandardOpenOption.WRITE);
    }

    private static boolean mentions(String line, List<String> words) {
        String lower = line.toLowerCase(Locale.ROOT);
        return words.stream().anyMatch(w -> lower.contains(w.toLowerCase(Locale.ROOT)));
    }

    public static void main(String[] args) throws IOException {
        var r = apply(List.of("[10:00:00] [x/INFO]: (Sodium) hi", "  at trace", "[10:00:01] [x/INFO]: ok"), List.of("sodium"));
        if (r.size() != 2 || !r.get(1).endsWith("ok")) throw new AssertionError(r);
        var t = apply(List.of("[10:00:00] [x/ERROR]: crash", "  at sodium.Foo", "[10:00:01] [x/INFO]: ok"), List.of("sodium"));
        if (t.size() != 2 || !t.get(1).endsWith("ok")) throw new AssertionError(t);

        // Mod list: the filtered mod's bullet disappears and the count drops with it, nothing looks missing.
        var m = apply(List.of(
                "[10:00:00] [main/INFO]: Loading 3 mods:",
                "\t- fabric-api 0.102.0",
                "\t- sodium 0.6.0",
                "\t- lithium 0.14.0",
                "[10:00:01] [x/INFO]: ok"), List.of("sodium"));
        if (!m.get(1).equals("[10:00:00] [main/INFO]: Loading 2 mods:")) throw new AssertionError(m);
        if (m.subList(1, m.size()).stream().anyMatch(l -> l.toLowerCase(Locale.ROOT).contains("sodium")))
            throw new AssertionError(m); // the log's own filtered entries, not the header announcing what's hidden
        if (m.size() != 5 || !m.get(2).equals("\t- fabric-api 0.102.0") || !m.get(3).equals("\t- lithium 0.14.0"))
            throw new AssertionError(m);

        // Nested jar-in-jar mods under a filtered parent go with it, and both count against the total.
        var n = apply(List.of(
                "[10:00:00] [main/INFO]: Loading 3 mods:",
                "\t- sodium 0.6.0",
                "\t\t- sodium-extra 0.6.0 (via sodium)",
                "\t- lithium 0.14.0",
                "[10:00:01] [x/INFO]: ok"), List.of("sodium"));
        if (!n.get(1).equals("[10:00:00] [main/INFO]: Loading 1 mods:")) throw new AssertionError(n);
        if (n.size() != 4 || !n.get(2).equals("\t- lithium 0.14.0")) throw new AssertionError(n);

        // A mod list with no filtered mod in it is left completely untouched.
        var u = apply(List.of(
                "[10:00:00] [main/INFO]: Loading 2 mods:",
                "\t- fabric-api 0.102.0",
                "\t- lithium 0.14.0",
                "[10:00:01] [x/INFO]: ok"), List.of("sodium"));
        if (!u.get(1).equals("[10:00:00] [main/INFO]: Loading 2 mods:")
                || !u.get(2).equals("\t- fabric-api 0.102.0") || !u.get(3).equals("\t- lithium 0.14.0"))
            throw new AssertionError(u);

        Path f = Files.createTempFile("log", ".log");
        try (var game = new java.io.RandomAccessFile(f.toFile(), "rw")) {
            game.writeBytes("[10:00:00] sodium\n  at trace\n[10:00:01] ok\n");
            clean(f, List.of("sodium"));
            game.writeBytes("[10:00:02] later\n");
        }
        String result = Files.readString(f);
        Files.delete(f);
        if (result.contains("sodium") || result.contains("trace") || result.contains("\0")
                || !result.startsWith("[10:00:01] ok\n") || !result.endsWith("[10:00:02] later\n")) throw new AssertionError(result);
        System.out.println("OK");
    }
}
