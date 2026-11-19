package com.example.pdf_server.pdf;

import com.itextpdf.io.image.ImageData;
import com.itextpdf.kernel.font.PdfFont;
import com.itextpdf.kernel.pdf.PdfPage;

import java.util.Map;

/**
 * 페이지 1장을 그리는 데 필요한 정보 + 좌표 변환.
 *
 * 캔버스 좌표(px, 좌상단 원점) -> PDF 좌표(pt, 좌하단 원점) 변환은
 * 이 클래스의 box() / fittedBox() 에서만 한다.
 *
 * - box()       : 캔버스를 용지 전체에 맞게 늘림 (배경 이미지용)
 * - fittedBox() : 위치는 비례, 크기는 균등 스케일 -> 요소가 늘어나거나 납작해지지 않음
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

    /** 가로/세로 중 작은 배율. 요소 크기를 줄일 때 비율이 깨지지 않게 이 배율 하나만 쓴다. */
    public float uniformScale() {
        return Math.min(scaleX, scaleY);
    }

    /**
     * 요소의 "중심 위치"는 가로/세로 각각 비례해서 옮기고(배경과의 정렬 유지),
     * "크기"는 uniformScale 하나로 줄인다(미리보기와 같은 가로세로 비율 유지).
     */
    public Box fittedBox(Map<String, Object> field) {
        float scale = uniformScale();

        float width = number(field, "width") * scale;
        float height = number(field, "height") * scale;

        // 캔버스 기준(위가 0) 중심점 -> 용지 크기에 맞게 비례 이동
        float centerX = (number(field, "x") + number(field, "width") / 2f) * scaleX;
        float centerY = (number(field, "y") + number(field, "height") / 2f) * scaleY;

        // 중심 기준으로 박스를 놓고, y 는 PDF 좌표계(아래가 0)로 반전
        return new Box(centerX - width / 2f, pdfHeight - centerY - height / 2f, width, height);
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