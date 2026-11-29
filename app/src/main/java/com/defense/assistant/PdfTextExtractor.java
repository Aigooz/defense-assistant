package com.defense.assistant;

import android.content.Context;

import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.text.PDFTextStripper;

import java.io.InputStream;

/** Extracts searchable text from a PDF while retaining page boundaries. */
public final class PdfTextExtractor {
    private PdfTextExtractor() {
    }

    public static String extract(Context context, InputStream input, int maxChars) throws Exception {
        if (maxChars <= 0) return "";
        PDFBoxResourceLoader.init(context.getApplicationContext());
        try (PDDocument document = PDDocument.load(input)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            StringBuilder result = new StringBuilder();
            for (int page = 1; page <= document.getNumberOfPages(); page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String text = stripper.getText(document).trim();
                if (text.isEmpty()) continue;
                appendBounded(result, "【第" + page + "页】\n" + text + "\n", maxChars);
                if (result.length() >= maxChars) break;
            }
            String value = result.toString().trim();
            if (value.isEmpty()) {
                throw new IllegalArgumentException("PDF 没有可读取的文字层；扫描件请先 OCR 后导入");
            }
            return value;
        }
    }

    private static void appendBounded(StringBuilder target, String value, int maxChars) {
        int remaining = maxChars - target.length();
        if (remaining <= 0) return;
        target.append(value, 0, Math.min(value.length(), remaining));
    }
}
