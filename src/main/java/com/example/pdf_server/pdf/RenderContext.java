package com.example.pdf_server.pdf;

import com.itextpdf.io.image.ImageData;
import com.itextpdf.kernel.font.PdfFont;
import com.itextpdf.kernel.pdf.PdfPage;

import java.util.Map;

/**
 * 페이지 1장을 그리는 데 필요한 정보 + 좌표 변환.
 *
 * 캔버스 좌표(px, 좌상단 원점) -> PDF 좌표(pt, 좌하단 원점) 변환은
 * 반드시 {@link #box(Map)} 한 곳에서만 한다.
 *
 * fontCache / imageCache 는 PdfDocument 1개당 1세트이며 모든 페이지가 공유한다.
 * (PdfFont 는 문서에 묶이므로 문서 간 공유 금지)
 */
public record RenderContext(
        PdfPage page,
        Map<String, Object> data,
        float pdfHeight,
        float scaleX,
        float scaleY,
        Map<String, PdfFont> fontCache,
        Map<String, ImageData> imageCache
) {

    /** PDF 좌표계로 변환된 박스. (x, y) 는 박스의 왼쪽 아래 모서리. */
    public record Box(float x, float y, float width, float height) {
    }

    public Box box(Map<String, Object> field) {
        float x = number(field, "x") * scaleX;
        float y = number(field, "y") * scaleY;
        float width = number(field, "width") * scaleX;
        float height = number(field, "height") * scaleY;

        // 캔버스: 위에서 아래로 / PDF: 아래에서 위로 -> 박스 아래쪽 모서리 기준으로 반전
        return new Box(x, pdfHeight - y - height, width, height);
    }

    private static float number(Map<String, Object> field, String key) {
        Object value = field.get(key);
        if (value instanceof Number n) {
            return n.floatValue();
        }
        throw new IllegalArgumentException(
                "필드 좌표 누락 또는 숫자 아님: key=" + key + ", fieldName=" + field.get("fieldName"));
    }
}