package com.enterprise.policyqa.ingestion;

import com.enterprise.policyqa.config.PolicyQaProperties;
import com.enterprise.policyqa.domain.PolicyChunkDraft;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Component;

/**
 * Structure-aware chunker tailored for enterprise policies.
 * Preserves heading hierarchy, keeps small tables intact (repeating headers on split),
 * injects breadcrumb metadata prefixes, and computes body-only SHA-256 hashes for
 * incremental re-indexing reuse.
 */
@Component
public class ClauseAwareChunker {

    private static final Pattern MD_HEADING = Pattern.compile("^(#{1,6})\\s+(.+)$");
    private static final Pattern NUMBERED_HEADING = Pattern.compile("^(\\d+(?:\\.\\d+){0,3})\\.?\\s+([A-Z][^\\n]{2,100})$");
    private static final Pattern POLICY_REF = Pattern.compile("\\b[A-Z]{2,6}-[A-Z]{2,8}-\\d{2,4}\\b");
    private static final Pattern SECTION_REF = Pattern.compile("\\bSection\\s+\\d+(?:\\.\\d+)*\\b", Pattern.CASE_INSENSITIVE);

    private final PolicyQaProperties.Chunking config;

    public ClauseAwareChunker(PolicyQaProperties properties) {
        this.config = properties.chunking();
    }

    public List<PolicyChunkDraft> chunk(
            String policyCode,
            String policyTitle,
            int versionNumber,
            LocalDate effectiveFrom,
            List<Document> sourceDocs
    ) {
        List<RawSection> sections = extractSections(sourceDocs);
        List<PolicyChunkDraft> result = new ArrayList<>();
        int chunkIndex = 0;

        for (RawSection section : sections) {
            String normalizedBody = section.body().trim();
            if (normalizedBody.isEmpty()) {
                continue;
            }
            List<String> pieces = splitOversizedSection(normalizedBody);
            for (String piece : pieces) {
                String cleanPiece = piece.trim();
                if (cleanPiece.isEmpty()) {
                    continue;
                }
                String breadcrumb = formatBreadcrumb(
                        policyCode,
                        policyTitle,
                        versionNumber,
                        effectiveFrom,
                        section.sectionPath(),
                        section.pageStart(),
                        section.pageEnd()
                );
                String enrichedContent = breadcrumb + "\n" + cleanPiece;
                // Hash body + section path (excluding version number) so unchanged clauses
                // reuse existing embeddings during incremental re-indexing.
                String chunkHash = HashingUtils.sha256Hex(
                        section.sectionPath() + "\n" + cleanPiece.replaceAll("\\s+", " ")
                );
                Map<String, Object> metadata = buildMetadata(policyCode, section, cleanPiece);
                result.add(new PolicyChunkDraft(
                        chunkIndex++,
                        section.sectionPath(),
                        section.pageStart(),
                        section.pageEnd(),
                        enrichedContent,
                        TokenEstimator.estimateTokens(enrichedContent),
                        chunkHash,
                        metadata
                ));
            }
        }
        return result;
    }

    private List<RawSection> extractSections(List<Document> sourceDocs) {
        List<RawSection> sections = new ArrayList<>();
        List<String> headingStack = new ArrayList<>();
        StringBuilder buffer = new StringBuilder();
        Integer currentPageStart = null;
        Integer currentPageEnd = null;

        for (Document doc : sourceDocs) {
            String text = doc.getText();
            if (text == null || text.isBlank()) {
                continue;
            }
            Integer page = extractPageNumber(doc.getMetadata());
            String[] lines = text.replace("\r\n", "\n").split("\n");
            for (String rawLine : lines) {
                String line = rawLine.stripTrailing();
                Matcher md = MD_HEADING.matcher(line.trim());
                Matcher num = NUMBERED_HEADING.matcher(line.trim());

                if (md.matches()) {
                    flushSection(sections, headingStack, buffer, currentPageStart, currentPageEnd);
                    int level = md.group(1).length();
                    updateHeadingStack(headingStack, level, md.group(2).trim());
                    currentPageStart = page;
                    currentPageEnd = page;
                } else if (num.matches() && line.trim().length() <= 110) {
                    flushSection(sections, headingStack, buffer, currentPageStart, currentPageEnd);
                    int level = num.group(1).split("\\.").length + 1;
                    updateHeadingStack(headingStack, level, num.group(1) + " " + num.group(2).trim());
                    currentPageStart = page;
                    currentPageEnd = page;
                } else {
                    if (currentPageStart == null) {
                        currentPageStart = page;
                    }
                    if (page != null) {
                        currentPageEnd = page;
                    }
                    buffer.append(line).append('\n');
                }
            }
            buffer.append('\n');
        }
        flushSection(sections, headingStack, buffer, currentPageStart, currentPageEnd);
        return sections;
    }

    private void flushSection(
            List<RawSection> out,
            List<String> headingStack,
            StringBuilder buffer,
            Integer pageStart,
            Integer pageEnd
    ) {
        String body = buffer.toString().trim();
        if (!body.isEmpty()) {
            String path = headingStack.isEmpty() ? "General" : String.join(" > ", headingStack);
            out.add(new RawSection(path, body, pageStart, pageEnd));
        }
        buffer.setLength(0);
    }

    private void updateHeadingStack(List<String> stack, int level, String title) {
        while (stack.size() >= level) {
            stack.remove(stack.size() - 1);
        }
        stack.add(title);
    }

    private List<String> splitOversizedSection(String body) {
        if (TokenEstimator.estimateTokens(body) <= config.maxTokens()) {
            return List.of(body);
        }
        if (looksLikeMarkdownTable(body)) {
            return splitMarkdownTablePreservingHeader(body);
        }

        String[] paragraphs = body.split("\\n{2,}");
        List<String> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();

        for (String paragraph : paragraphs) {
            String trimmed = paragraph.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String candidate = current.isEmpty() ? trimmed : current + "\n\n" + trimmed;
            if (!current.isEmpty() && TokenEstimator.estimateTokens(candidate) > config.targetTokens()) {
                chunks.add(current.toString());
                String overlap = extractTailOverlap(current.toString(), config.overlapTokens());
                current.setLength(0);
                if (!overlap.isEmpty()) {
                    current.append(overlap).append("\n\n");
                }
            }
            if (TokenEstimator.estimateTokens(trimmed) > config.maxTokens()) {
                chunks.addAll(splitBySentences(trimmed));
                current.setLength(0);
            } else {
                current.append(trimmed);
            }
        }
        if (!current.isEmpty()) {
            chunks.add(current.toString());
        }
        return chunks;
    }

    private List<String> splitBySentences(String longParagraph) {
        String[] sentences = longParagraph.split("(?<=[.!?])\\s+");
        List<String> pieces = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String sentence : sentences) {
            String candidate = current.isEmpty() ? sentence : current + " " + sentence;
            if (!current.isEmpty() && TokenEstimator.estimateTokens(candidate) > config.targetTokens()) {
                pieces.add(current.toString());
                current.setLength(0);
            }
            current.append(current.isEmpty() ? sentence : " " + sentence);
        }
        if (!current.isEmpty()) {
            pieces.add(current.toString());
        }
        return pieces;
    }

    private boolean looksLikeMarkdownTable(String text) {
        String[] lines = text.split("\n");
        return lines.length >= 3 && lines[0].contains("|") && lines[1].contains("---");
    }

    private List<String> splitMarkdownTablePreservingHeader(String text) {
        String[] lines = text.split("\n");
        String header = lines[0] + "\n" + lines[1];
        List<String> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder(header);
        for (int i = 2; i < lines.length; i++) {
            String candidate = current + "\n" + lines[i];
            if (TokenEstimator.estimateTokens(candidate) > config.maxTokens() && current.length() > header.length()) {
                chunks.add(current.toString());
                current = new StringBuilder(header);
            }
            current.append('\n').append(lines[i]);
        }
        chunks.add(current.toString());
        return chunks;
    }

    private String extractTailOverlap(String text, int overlapTokens) {
        if (overlapTokens <= 0) {
            return "";
        }
        int targetChars = overlapTokens * 4;
        if (text.length() <= targetChars) {
            return text;
        }
        String tail = text.substring(text.length() - targetChars);
        int sentenceBreak = tail.indexOf(". ");
        return sentenceBreak >= 0 ? tail.substring(sentenceBreak + 2).trim() : tail.trim();
    }

    private String formatBreadcrumb(
            String policyCode,
            String policyTitle,
            int versionNumber,
            LocalDate effectiveFrom,
            String sectionPath,
            Integer pageStart,
            Integer pageEnd
    ) {
        String pages = pageStart == null
                ? "n/a"
                : (pageEnd == null || pageEnd.equals(pageStart) ? String.valueOf(pageStart) : pageStart + "-" + pageEnd);
        return "[Policy: %s | Title: %s | Version: v%d | Effective: %s | Section: %s | Pages: %s]"
                .formatted(policyCode, policyTitle, versionNumber, effectiveFrom, sectionPath, pages);
    }

    private Map<String, Object> buildMetadata(String policyCode, RawSection section, String text) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("policy_code", policyCode);
        metadata.put("contains_table", text.contains("|") && text.contains("---"));
        Set<String> refs = new LinkedHashSet<>();
        Matcher policyMatcher = POLICY_REF.matcher(text);
        while (policyMatcher.find()) {
            String found = policyMatcher.group();
            if (!found.equals(policyCode)) {
                refs.add(found);
            }
        }
        Matcher sectionMatcher = SECTION_REF.matcher(text);
        while (sectionMatcher.find()) {
            refs.add(sectionMatcher.group());
        }
        if (!refs.isEmpty()) {
            metadata.put("references", List.copyOf(refs));
        }
        return metadata;
    }

    private Integer extractPageNumber(Map<String, Object> metadata) {
        Object value = metadata.get("page_number");
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String str) {
            try {
                return Integer.parseInt(str.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private record RawSection(String sectionPath, String body, Integer pageStart, Integer pageEnd) {}
}
