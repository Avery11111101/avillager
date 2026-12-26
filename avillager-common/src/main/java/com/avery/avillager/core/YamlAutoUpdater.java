package com.avery.avillager.core;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * YAML 設定檔與語言檔自動更新器。
 * <p>
 * 只補上預設檔中新增且使用者檔案尚未存在的鍵值（連同註解），
 * 絕對保留使用者原有的數值、註解與自訂欄位；若沒有任何缺漏則不改寫檔案。
 */
public final class YamlAutoUpdater {

    private YamlAutoUpdater() {
    }

    /**
     * 合併結果。
     */
    public record MergeResult(String mergedContent, boolean changed, List<String> addedKeys) {
    }

    /**
     * 檔案更新結果。
     */
    public record FileUpdateResult(boolean created, boolean updated, List<String> addedKeys) {
        public boolean hasChanges() {
            return created || updated;
        }
    }

    private static final class YamlEntry {
        final String fullPath;
        final String parentPath;
        final int indent;
        final boolean section;
        final List<String> lines;

        YamlEntry(String fullPath, String parentPath, int indent, boolean section, List<String> lines) {
            this.fullPath = fullPath;
            this.parentPath = parentPath;
            this.indent = indent;
            this.section = section;
            this.lines = lines;
        }
    }

    private record ScopeFrame(int indent, String fullPath) {
    }

    private static final class Span {
        int startLine;
        int endLine;

        Span(int startLine, int endLine) {
            this.startLine = startLine;
            this.endLine = endLine;
        }
    }

    /**
     * 更新磁碟上的 YAML 檔案；若檔案不存在則直接建立預設檔。
     */
    public static FileUpdateResult updateFile(Path targetFile, InputStream defaultStream) throws IOException {
        if (defaultStream == null) {
            return new FileUpdateResult(false, false, List.of());
        }
        String defaultContent = new String(defaultStream.readAllBytes(), StandardCharsets.UTF_8);
        return updateFile(targetFile, defaultContent);
    }

    /**
     * 更新磁碟上的 YAML 檔案；若檔案不存在則直接建立預設檔。
     */
    public static FileUpdateResult updateFile(Path targetFile, String defaultContent) throws IOException {
        Path parent = targetFile.getParent();
        if (parent != null && !Files.exists(parent)) {
            Files.createDirectories(parent);
        }

        if (!Files.exists(targetFile)) {
            writeAtomically(targetFile, normalizeLineEndings(defaultContent));
            return new FileUpdateResult(true, false, List.of());
        }

        String existingContent = Files.readString(targetFile, StandardCharsets.UTF_8);
        MergeResult mergeResult = merge(existingContent, defaultContent);
        if (!mergeResult.changed()) {
            return new FileUpdateResult(false, false, List.of());
        }

        writeAtomically(targetFile, mergeResult.mergedContent());
        return new FileUpdateResult(false, true, mergeResult.addedKeys());
    }

    /**
     * 將預設 YAML 中缺失的鍵值合併進現有 YAML 內容，保留現有所有數值與註解。
     */
    public static MergeResult merge(String existingContent, String defaultContent) {
        String existingNorm = normalizeLineEndings(existingContent == null ? "" : existingContent);
        String defaultNorm = normalizeLineEndings(defaultContent == null ? "" : defaultContent);

        List<String> existingLines = new ArrayList<>(splitLines(existingNorm));
        List<YamlEntry> defaultEntries = parseDefaultEntries(splitLines(defaultNorm));

        Set<String> existingPaths = collectExistingPaths(existingLines);
        Map<String, Span> sectionSpans = computeSectionSpans(existingLines);

        List<String> addedKeys = new ArrayList<>();
        // 追蹤每個區塊目前最後一次插入的位置（相對於 existingLines）
        Map<String, Integer> lastInsertIndexByParent = new LinkedHashMap<>();

        for (YamlEntry entry : defaultEntries) {
            if (existingPaths.contains(entry.fullPath)) {
                continue;
            }

            int insertAt = resolveInsertIndex(existingLines, sectionSpans, lastInsertIndexByParent, entry.parentPath);
            List<String> blockToInsert = prepareBlockLines(existingLines, insertAt, entry);

            existingLines.addAll(insertAt, blockToInsert);
            int delta = blockToInsert.size();

            // 更新所有受影響的區塊範圍
            shiftSpansAfterInsert(sectionSpans, insertAt, delta, entry.parentPath);
            shiftInsertCursors(lastInsertIndexByParent, insertAt, delta);

            // 記錄此新鍵／新區塊的插入位置，讓同層後續新鍵保持原始順序
            int blockEnd = insertAt + delta;
            if (entry.section) {
                sectionSpans.put(entry.fullPath, new Span(insertAt, blockEnd));
                lastInsertIndexByParent.put(entry.fullPath, blockEnd);
            }
            if (!entry.parentPath.isEmpty()) {
                lastInsertIndexByParent.put(entry.parentPath, blockEnd);
            } else {
                lastInsertIndexByParent.put("", blockEnd);
            }

            existingPaths.add(entry.fullPath);
            addedKeys.add(entry.fullPath);
        }

        if (addedKeys.isEmpty()) {
            return new MergeResult(existingNorm, false, List.of());
        }

        String merged = String.join("\n", existingLines);
        if (!merged.endsWith("\n")) {
            merged += "\n";
        }
        return new MergeResult(merged, true, addedKeys);
    }

    private static int resolveInsertIndex(List<String> existingLines,
                                          Map<String, Span> sectionSpans,
                                          Map<String, Integer> lastInsertIndexByParent,
                                          String parentPath) {
        if (parentPath.isEmpty()) {
            Integer cursor = lastInsertIndexByParent.get("");
            if (cursor != null) {
                return Math.min(cursor, existingLines.size());
            }
            return existingLines.size();
        }

        Span parentSpan = sectionSpans.get(parentPath);
        if (parentSpan != null) {
            return Math.min(parentSpan.endLine, existingLines.size());
        }

        Integer cursor = lastInsertIndexByParent.get(parentPath);
        if (cursor != null) {
            return Math.min(cursor, existingLines.size());
        }

        return existingLines.size();
    }

    private static List<String> prepareBlockLines(List<String> existingLines, int insertAt, YamlEntry entry) {
        List<String> result = new ArrayList<>();

        // 若附加到檔案尾端且前一行非空，補一個空行保持可讀性
        if (entry.parentPath.isEmpty() && insertAt > 0) {
            String prev = existingLines.get(insertAt - 1);
            if (!prev.trim().isEmpty() && (entry.lines.isEmpty() || !entry.lines.get(0).trim().isEmpty())) {
                result.add("");
            }
        }

        // 若原本區塊末端已有空行，避免在插入前留下多餘空行
        int firstNonBlank = 0;
        if (!entry.parentPath.isEmpty() && insertAt > 0 && existingLines.get(insertAt - 1).trim().isEmpty()) {
            while (firstNonBlank < entry.lines.size() && entry.lines.get(firstNonBlank).trim().isEmpty()) {
                firstNonBlank++;
            }
        }

        for (int i = firstNonBlank; i < entry.lines.size(); i++) {
            result.add(entry.lines.get(i));
        }
        return result;
    }

    private static void shiftSpansAfterInsert(Map<String, Span> sectionSpans,
                                              int insertAt,
                                              int delta,
                                              String targetParent) {
        for (Map.Entry<String, Span> e : sectionSpans.entrySet()) {
            String path = e.getKey();
            Span span = e.getValue();
            if (isAncestorOrEqual(path, targetParent)) {
                if (span.endLine >= insertAt) {
                    span.endLine += delta;
                }
            } else {
                if (span.startLine >= insertAt) {
                    span.startLine += delta;
                    span.endLine += delta;
                } else if (span.endLine > insertAt) {
                    span.endLine += delta;
                }
            }
        }
    }

    private static void shiftInsertCursors(Map<String, Integer> cursors, int insertAt, int delta) {
        for (Map.Entry<String, Integer> e : cursors.entrySet()) {
            if (e.getValue() >= insertAt) {
                e.setValue(e.getValue() + delta);
            }
        }
    }

    private static boolean isAncestorOrEqual(String candidate, String target) {
        if (target.isEmpty()) {
            return false;
        }
        return candidate.equals(target) || target.startsWith(candidate + ".");
    }

    private static List<YamlEntry> parseDefaultEntries(List<String> lines) {
        List<YamlEntry> entries = new ArrayList<>();
        Deque<ScopeFrame> stack = new ArrayDeque<>();
        List<String> pendingComments = new ArrayList<>();

        int i = 0;
        while (i < lines.size()) {
            String line = lines.get(i);
            String trimmed = line.trim();

            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                pendingComments.add(line);
                i++;
                continue;
            }

            KeyMatch keyMatch = parseKeyLine(line);
            if (keyMatch == null) {
                pendingComments.clear();
                i++;
                continue;
            }

            while (!stack.isEmpty() && stack.peek().indent() >= keyMatch.indent) {
                stack.pop();
            }

            String parentPath = stack.isEmpty() ? "" : stack.peek().fullPath();
            String fullPath = parentPath.isEmpty() ? keyMatch.key : parentPath + "." + keyMatch.key;

            boolean isSection = isSectionHeader(lines, i, keyMatch);
            List<String> entryLines = new ArrayList<>();
            // 僅保留緊接在此鍵之前的註解行（去除多餘的檔案開頭分隔空行）
            trimLeadingBlanks(pendingComments);
            entryLines.addAll(pendingComments);
            pendingComments.clear();

            entryLines.add(line);
            int nextIndex = i + 1;

            if (!isSection) {
                // 若為清單或區塊純量（| / >），一併納入此鍵的行範圍
                while (nextIndex < lines.size()) {
                    String cont = lines.get(nextIndex);
                    String contTrimmed = cont.trim();
                    if (contTrimmed.isEmpty()) {
                        // 暫時停在空行，交給下一個 entry 的 pendingComments 處理
                        break;
                    }
                    int contIndent = countLeadingSpaces(cont);
                    if (contIndent > keyMatch.indent || (contTrimmed.startsWith("-") && contIndent >= keyMatch.indent)) {
                        entryLines.add(cont);
                        nextIndex++;
                    } else {
                        break;
                    }
                }
            } else {
                stack.push(new ScopeFrame(keyMatch.indent, fullPath));
            }

            entries.add(new YamlEntry(fullPath, parentPath, keyMatch.indent, isSection, entryLines));
            i = nextIndex;
        }

        return entries;
    }

    private static Set<String> collectExistingPaths(List<String> lines) {
        Set<String> paths = new LinkedHashSet<>();
        Deque<ScopeFrame> stack = new ArrayDeque<>();

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            if (trimmed.startsWith("-")) {
                continue;
            }

            KeyMatch keyMatch = parseKeyLine(line);
            if (keyMatch == null) {
                continue;
            }

            while (!stack.isEmpty() && stack.peek().indent() >= keyMatch.indent) {
                stack.pop();
            }

            String parentPath = stack.isEmpty() ? "" : stack.peek().fullPath();
            String fullPath = parentPath.isEmpty() ? keyMatch.key : parentPath + "." + keyMatch.key;
            paths.add(fullPath);

            if (isSectionHeader(lines, i, keyMatch)) {
                stack.push(new ScopeFrame(keyMatch.indent, fullPath));
            }
        }

        return paths;
    }

    private static Map<String, Span> computeSectionSpans(List<String> lines) {
        Map<String, Span> spans = new LinkedHashMap<>();
        Deque<ScopeFrame> stack = new ArrayDeque<>();

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }

            int indent = countLeadingSpaces(line);
            if (trimmed.startsWith("-")) {
                // 清單項屬於當前父節點
                continue;
            }

            KeyMatch keyMatch = parseKeyLine(line);
            if (keyMatch == null) {
                continue;
            }

            while (!stack.isEmpty() && stack.peek().indent() >= indent) {
                ScopeFrame closed = stack.pop();
                Span span = spans.get(closed.fullPath());
                if (span != null) {
                    span.endLine = findLastContentLineBefore(lines, span.startLine, i);
                }
            }

            String parentPath = stack.isEmpty() ? "" : stack.peek().fullPath();
            String fullPath = parentPath.isEmpty() ? keyMatch.key : parentPath + "." + keyMatch.key;

            if (isSectionHeader(lines, i, keyMatch)) {
                spans.put(fullPath, new Span(i, lines.size()));
                stack.push(new ScopeFrame(keyMatch.indent, fullPath));
            }
        }

        while (!stack.isEmpty()) {
            ScopeFrame closed = stack.pop();
            Span span = spans.get(closed.fullPath());
            if (span != null) {
                span.endLine = findLastContentLineBefore(lines, span.startLine, lines.size());
            }
        }

        return spans;
    }

    private static int findLastContentLineBefore(List<String> lines, int startLine, int exclusiveEnd) {
        int end = exclusiveEnd;
        while (end > startLine + 1 && lines.get(end - 1).trim().isEmpty()) {
            end--;
        }
        return end;
    }

    private static boolean isSectionHeader(List<String> lines, int lineIndex, KeyMatch keyMatch) {
        String valuePart = stripInlineComment(keyMatch.valuePart).trim();
        if (!valuePart.isEmpty()) {
            return false;
        }
        // 向下找第一個非空、非註解行，判斷是否為更深縮排的子鍵
        for (int j = lineIndex + 1; j < lines.size(); j++) {
            String next = lines.get(j);
            String nextTrimmed = next.trim();
            if (nextTrimmed.isEmpty() || nextTrimmed.startsWith("#")) {
                continue;
            }
            int nextIndent = countLeadingSpaces(next);
            if (nextIndent > keyMatch.indent) {
                return !nextTrimmed.startsWith("-");
            }
            return false;
        }
        return false;
    }

    private record KeyMatch(int indent, String key, String valuePart) {
    }

    private static KeyMatch parseKeyLine(String line) {
        int indent = countLeadingSpaces(line);
        if (indent >= line.length()) {
            return null;
        }
        String content = line.substring(indent);
        if (content.startsWith("#") || content.startsWith("- ") || content.equals("-")) {
            return null;
        }

        // 支援引號包裹的 key 或一般 key
        char first = content.charAt(0);
        if (first == '\'' || first == '"') {
            int closeIdx = findClosingQuote(content, 0, first);
            if (closeIdx > 0 && closeIdx + 1 < content.length() && content.charAt(closeIdx + 1) == ':') {
                String afterColon = content.substring(closeIdx + 2);
                if (afterColon.isEmpty() || Character.isWhitespace(afterColon.charAt(0))) {
                    String key = content.substring(1, closeIdx);
                    return new KeyMatch(indent, key, afterColon);
                }
            }
            return null;
        }

        int colonIdx = content.indexOf(':');
        if (colonIdx <= 0) {
            return null;
        }
        String afterColon = content.substring(colonIdx + 1);
        if (!afterColon.isEmpty() && !Character.isWhitespace(afterColon.charAt(0))) {
            return null;
        }
        String rawKey = content.substring(0, colonIdx).trim();
        if (rawKey.isEmpty()) {
            return null;
        }
        return new KeyMatch(indent, rawKey, afterColon);
    }

    private static int findClosingQuote(String s, int start, char quote) {
        for (int i = start + 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote == '"' && c == '\\') {
                i++;
                continue;
            }
            if (c == quote) {
                return i;
            }
        }
        return -1;
    }

    private static String stripInlineComment(String value) {
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
            } else if (c == '"' && !inSingle) {
                if (i == 0 || value.charAt(i - 1) != '\\') {
                    inDouble = !inDouble;
                }
            } else if (c == '#' && !inSingle && !inDouble) {
                if (i == 0 || Character.isWhitespace(value.charAt(i - 1))) {
                    return value.substring(0, i);
                }
            }
        }
        return value;
    }

    private static int countLeadingSpaces(String line) {
        int count = 0;
        while (count < line.length() && line.charAt(count) == ' ') {
            count++;
        }
        return count;
    }

    private static void trimLeadingBlanks(List<String> lines) {
        while (!lines.isEmpty() && lines.get(0).trim().isEmpty()) {
            lines.remove(0);
        }
    }

    private static String normalizeLineEndings(String text) {
        String normalized = text.replace("\r\n", "\n").replace("\r", "\n");
        if (normalized.startsWith("\uFEFF")) {
            normalized = normalized.substring(1);
        }
        return normalized;
    }

    private static List<String> splitLines(String text) {
        String[] raw = text.split("\n", -1);
        List<String> list = new ArrayList<>(raw.length);
        for (int i = 0; i < raw.length; i++) {
            if (i == raw.length - 1 && raw[i].isEmpty()) {
                continue;
            }
            list.add(raw[i]);
        }
        return list;
    }

    private static void writeAtomically(Path target, String content) throws IOException {
        Path temp = target.resolveSibling(target.getFileName().toString() + ".tmp");
        Files.writeString(temp, content, StandardCharsets.UTF_8);
        try {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ignored) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
