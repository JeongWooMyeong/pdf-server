package com.example.pdf_server.pdf;

import com.itextpdf.kernel.font.PdfFont;

import java.util.ArrayList;
import java.util.List;

/**
 * 텍스트 줄바꿈 / 영역 맞춤 폰트 계산.
 *
 * 프론트 미리보기(@/util/textFit.ts)와 같은 규칙이어야 한다.
 * - 줄바꿈: 공백(또는 '-') 뒤에서 끊고, 한 단어가 너무 길면 글자 단위로 끊는다. (Konva wrap="word" 와 같음)
 * - 줄 간격: 글자 크기 x 1.2
 * - 자동 축소: 글자 크기를 0.5 씩 줄이면서, 그 크기로 다시 줄바꿈해서 영역에 들어가는 첫 크기를 고른다.
 */
public final class PdfRenderUtil {

    /** 줄 간격 = 글자 크기 x LINE_HEIGHT_RATIO. 프론트 LINE_HEIGHT_RATIO 와 같아야 한다. */
    public static final float LINE_HEIGHT_RATIO = 1.2f;

    /** 자동 축소 시 최소 글자 크기. 프론트 MIN_FONT_SIZE 와 같아야 한다. */
    public static final float MIN_FONT_SIZE = 5f;

    /** 자동 축소 시 한 번에 줄이는 크기. 프론트 FONT_SIZE_STEP 과 같아야 한다. */
    private static final float FONT_SIZE_STEP = 0.5f;

    private PdfRenderUtil() {
    }

    /**
     * 영역(width, height)에 들어가는 글자 크기를 구한다.
     *
     * 글자 크기를 줄이면 한 줄에 더 많이 들어가서 줄 수도 줄어든다.
     * 그래서 크기를 바꿀 때마다 다시 줄바꿈해서 줄 수를 센다.
     */
    public static float getFitFontSize(
            String text,
            PdfFont font,
            float width,
            float height,
            float fontSize
    ) {
        float size = fontSize;

        while (size > MIN_FONT_SIZE) {
            int lineCount = wrapLines(text, font, size, width).size();

            if (lineCount * size * LINE_HEIGHT_RATIO <= height) {
                break;
            }

            size = Math.max(size - FONT_SIZE_STEP, MIN_FONT_SIZE);
        }

        return size;
    }

    /** 줄바꿈한 결과를 "\n" 으로 이어 붙인 문자열 */
    public static String wrapText(String text, PdfFont font, float fontSize, float width) {
        return String.join("\n", wrapLines(text, font, fontSize, width));
    }

    /** 줄바꿈한 결과를 줄 단위 리스트로 돌려준다. 입력의 "\n" 은 그대로 줄바꿈으로 처리한다. */
    public static List<String> wrapLines(String text, PdfFont font, float fontSize, float width) {
        List<String> lines = new ArrayList<>();

        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');

        for (String paragraph : normalized.split("\n", -1)) {
            wrapParagraph(paragraph, font, fontSize, width, lines);
        }

        return lines;
    }

    private static void wrapParagraph(
            String paragraph,
            PdfFont font,
            float fontSize,
            float width,
            List<String> lines
    ) {
        if (paragraph.isEmpty()) {
            lines.add("");
            return;
        }

        String rest = paragraph;

        while (!rest.isEmpty()) {
            // 남은 글이 한 줄에 다 들어가면 끝
            if (font.getWidth(rest, fontSize) <= width) {
                lines.add(rest);
                return;
            }

            // 폭 안에 들어가는 글자 수
            int fit = countFittingChars(rest, font, fontSize, width);
            String head = rest.substring(0, fit);

            // 그 안에서 마지막 공백(또는 '-') 뒤에서 끊는다. 없으면 글자 단위로 끊는다.
            int breakIndex = Math.max(head.lastIndexOf(' '), head.lastIndexOf('-')) + 1;
            int cut = breakIndex > 0 ? breakIndex : fit;

            lines.add(rest.substring(0, cut).stripTrailing());
            rest = rest.substring(cut).stripLeading();
        }
    }

    /** 폭 안에 들어가는 글자 수. 무한 루프를 막으려고 최소 1글자는 넣는다. */
    private static int countFittingChars(String text, PdfFont font, float fontSize, float width) {
        float used = 0;
        int i = 0;

        while (i < text.length()) {
            int codePoint = text.codePointAt(i);
            int length = Character.charCount(codePoint);

            float charWidth = font.getWidth(text.substring(i, i + length), fontSize);

            if (used + charWidth > width) {
                return Math.max(i, length);
            }

            used += charWidth;
            i += length;
        }

        return text.length();
    }
}