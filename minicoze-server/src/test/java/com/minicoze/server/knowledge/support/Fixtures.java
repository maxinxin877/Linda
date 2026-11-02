package com.minicoze.server.knowledge.support;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;

/** Deterministic document fixtures: txt content and a real one-page PDF. */
public final class Fixtures {

    public static final String KEYWORD_TEXT = "Return policy: refund is allowed within 30 days.";

    /** Matches the stub keyword bag, so retrieval hits the first chunk only. */
    public static final String QUERY = "return policy";

    /** Contains none of the stub keywords: must produce 0 hits at minScore 0.7. */
    public static final String NO_HIT_QUERY = "weather in beijing tomorrow";

    private Fixtures() {
    }

    /** 1200 chars: keyword paragraph (576) + filler (624) -> 3 chunks at 500/50. */
    public static String text1200() {
        int keywordChars = KEYWORD_TEXT.length() * 12;
        return KEYWORD_TEXT.repeat(12) + "x".repeat(1200 - keywordChars);
    }


    public static byte[] pdf(String text) {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                stream.newLineAtOffset(72, 700);
                stream.showText(text);
                stream.endText();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("failed to build PDF fixture", e);
        }
    }

    /** One page whose text carries exactly the stub keyword set. */
    public static byte[] pdfWithKeywords() {
        String text = KEYWORD_TEXT + " Return policy details are documented here.";
        return pdf(text);
    }

    /** A real .docx file (POI), used to cover the docx parser end to end. */
    public static byte[] docx(String text) {
        try (XWPFDocument document = new XWPFDocument()) {
            XWPFParagraph paragraph = document.createParagraph();
            paragraph.createRun().setText(text);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("failed to build docx fixture", e);
        }
    }
}