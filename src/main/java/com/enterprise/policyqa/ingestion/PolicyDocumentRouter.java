package com.enterprise.policyqa.ingestion;

import java.util.List;
import java.util.Locale;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.markdown.MarkdownDocumentReader;
import org.springframework.ai.reader.markdown.config.MarkdownDocumentReaderConfig;
import org.springframework.ai.reader.pdf.PagePdfDocumentReader;
import org.springframework.ai.reader.pdf.config.PdfDocumentReaderConfig;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Component;

@Component
public class PolicyDocumentRouter {

    private static final int MIN_CHARS_PER_PDF_PAGE = 40;

    public List<Document> parse(String filename, String mimeType, byte[] bytes) {
        ByteArrayResource resource = new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return filename;
            }
        };

        String lowerName = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        String lowerMime = mimeType == null ? "" : mimeType.toLowerCase(Locale.ROOT);

        if (lowerName.endsWith(".pdf") || lowerMime.equals("application/pdf")) {
            return readPdf(resource);
        }
        if (lowerName.endsWith(".md") || lowerName.endsWith(".markdown")
                || lowerMime.equals("text/markdown")) {
            return readMarkdown(resource, filename);
        }
        if (lowerName.endsWith(".txt") || lowerMime.equals("text/plain")) {
            String text = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            return List.of(new Document(text, java.util.Map.of("source", filename, "page_number", 1)));
        }
        return new TikaDocumentReader(resource).get();
    }

    private List<Document> readPdf(ByteArrayResource resource) {
        PdfDocumentReaderConfig config = PdfDocumentReaderConfig.builder()
                .withPagesPerDocument(1)
                .withPageTopMargin(0)
                .withPageBottomMargin(0)
                .build();
        List<Document> pages = new PagePdfDocumentReader(resource, config).get();
        if (pages.isEmpty()) {
            throw new IllegalStateException("PDF contained no readable pages");
        }
        int totalChars = pages.stream()
                .mapToInt(doc -> doc.getText() == null ? 0 : doc.getText().trim().length())
                .sum();
        if (totalChars / Math.max(1, pages.size()) < MIN_CHARS_PER_PDF_PAGE) {
            // Extension point: route scanned PDFs to Gemini multimodal OCR / Document AI.
            throw new IllegalStateException(
                    "PDF appears scanned/image-only (low text density). Enable OCR ingestion before indexing.");
        }
        return pages;
    }

    private List<Document> readMarkdown(ByteArrayResource resource, String filename) {
        MarkdownDocumentReaderConfig config = MarkdownDocumentReaderConfig.builder()
                .withIncludeCodeBlock(true)
                .withIncludeBlockquote(true)
                .withHorizontalRuleCreateDocument(false)
                .withAdditionalMetadata("source", filename)
                .build();
        return new MarkdownDocumentReader(resource, config).get();
    }
}
