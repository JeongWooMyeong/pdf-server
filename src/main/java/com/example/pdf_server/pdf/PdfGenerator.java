package com.example.pdf_server.pdf;

import com.example.pdf_server.pdf.dto.Pppo2000DetailDto;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.itextpdf.io.image.ImageData;
import com.itextpdf.kernel.font.PdfFont;
import com.itextpdf.kernel.geom.PageSize;
import com.itextpdf.kernel.pdf.PdfDocument;
import com.itextpdf.kernel.pdf.PdfPage;
import com.itextpdf.kernel.pdf.PdfWriter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
public class PdfGenerator {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<Map<String, Object>>> FIELD_LIST_TYPE = new TypeReference<>() {};

    private static final float MM_TO_PT = 72f / 25.4f;

    /**
     * 미리보기 캔버스가 차지할 수 있는 최대 영역.
     * 프론트 TemplateEditor 의 MAX_STAGE_W / MAX_STAGE_H 와 반드시 같아야 한다.
     */
    private static final float MAX_CANVAS_WIDTH = 800f;
    private static final float MAX_CANVAS_HEIGHT = 600f;

    private static final String TYPE_IMAGE = "image";
    private static final String TYPE_TEXT = "text";
    private static final String IMAGE_TYPE_BACKGROUND = "BACKGROUND";

    /** 렌더 순서: 1. BACKGROUND -> 2. IMAGE -> 3. TEXT */
    private static final int ORDER_BACKGROUND = 0;
    private static final int ORDER_IMAGE = 1;
    private static final int ORDER_TEXT = 2;
    private static final int ORDER_UNSUPPORTED = -1;

    private final PdfImageRenderer pdfImageRenderer;
    private final PdfTextRenderer pdfTextRenderer;

    public PdfGenerator(PdfImageRenderer pdfImageRenderer, PdfTextRenderer pdfTextRenderer) {
        this.pdfImageRenderer = pdfImageRenderer;
        this.pdfTextRenderer = pdfTextRenderer;
    }

    /** detail 1건당 1페이지로 PDF 를 생성한다. */
    public byte[] generate(List<Pppo2000DetailDto> detailList) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();

        try (PdfDocument pdfDoc = new PdfDocument(new PdfWriter(baos))) {

            // 문서 1개당 캐시 1세트 (PdfFont 는 문서에 묶이므로 문서 간 공유 금지)
            Map<String, PdfFont> fontCache = new HashMap<>();
            Map<String, ImageData> imageCache = new HashMap<>();

            for (int i = 0; i < detailList.size(); i++) {
                try {
                    renderPage(pdfDoc, detailList.get(i), fontCache, imageCache);
                } catch (Exception e) {
                    throw new PdfGenerateException("PDF 페이지 생성 실패 - page index: " + i, e);
                }
            }

        } catch (PdfGenerateException e) {
            log.error("PDF 생성 실패", e);
            throw e;
        } catch (Exception e) {
            log.error("PDF 생성 실패", e);
            throw new PdfGenerateException("PDF 생성 실패", e);
        }

        // PdfDocument 가 close 된 뒤에 꺼내야 완성된 PDF 가 나온다.
        return baos.toByteArray();
    }

    private void renderPage(
            PdfDocument pdfDoc,
            Pppo2000DetailDto detail,
            Map<String, PdfFont> fontCache,
            Map<String, ImageData> imageCache
    ) throws Exception {

        Map<String, Object> data = MAPPER.readValue(detail.getData(), MAP_TYPE);
        List<Map<String, Object>> fields = MAPPER.readValue(detail.getCanvasData(), FIELD_LIST_TYPE);

        float pdfWidth = detail.getPaperwidth() * MM_TO_PT;
        float pdfHeight = detail.getPaperheight() * MM_TO_PT;

        // 캔버스는 용지와 같은 비율로, 800x600 안에 최대한 크게 만든다.
        // (프론트 calcStageSize 와 같은 공식)
        CanvasSize canvas = calcCanvasSize(detail.getPaperwidth(), detail.getPaperheight());

        PdfPage page = pdfDoc.addNewPage(new PageSize(pdfWidth, pdfHeight));

        RenderContext ctx = new RenderContext(
                page,
                data,
                pdfHeight,
                pdfWidth / canvas.width(),
                pdfHeight / canvas.height(),
                fontCache,
                imageCache
        );

        // stable sort: 같은 순위끼리는 canvasData 의 원래 순서 유지
        List<Map<String, Object>> ordered = fields.stream()
                .filter(this::isSupported)
                .sorted(Comparator.comparingInt(this::renderOrder))
                .toList();

        for (Map<String, Object> field : ordered) {
            renderField(ctx, field);
        }
    }

    private record CanvasSize(float width, float height) {
    }

    /**
     * 용지 비율(mm)로 미리보기 캔버스 크기(px)를 계산한다.
     * 예) A4 세로 210x297 -> 424x600 / A4 가로 297x210 -> 800x566
     * 프론트의 calcStageSize() 와 결과가 같아야 한다.
     */
    private CanvasSize calcCanvasSize(float paperWidth, float paperHeight) {
        float ratio = paperWidth / paperHeight;

        if (ratio >= MAX_CANVAS_WIDTH / MAX_CANVAS_HEIGHT) {
            // 가로로 긴 용지: 가로를 꽉 채운다
            return new CanvasSize(MAX_CANVAS_WIDTH, Math.round(MAX_CANVAS_WIDTH / ratio));
        }
        // 세로로 긴 용지: 세로를 꽉 채운다
        return new CanvasSize(Math.round(MAX_CANVAS_HEIGHT * ratio), MAX_CANVAS_HEIGHT);
    }

    private void renderField(RenderContext ctx, Map<String, Object> field) throws Exception {
        if (TYPE_IMAGE.equals(field.get("type"))) {
            pdfImageRenderer.render(ctx, field);
        } else {
            pdfTextRenderer.render(ctx, field);
        }
    }

    private boolean isSupported(Map<String, Object> field) {
        boolean supported = renderOrder(field) != ORDER_UNSUPPORTED;
        if (!supported) {
            log.warn("지원하지 않는 필드 타입이라 건너뜀: type={}", field.get("type"));
        }
        return supported;
    }

    private int renderOrder(Map<String, Object> field) {
        Object type = field.get("type");

        if (TYPE_IMAGE.equals(type)) {
            return IMAGE_TYPE_BACKGROUND.equals(field.get("imageType")) ? ORDER_BACKGROUND : ORDER_IMAGE;
        }
        if (TYPE_TEXT.equals(type)) {
            return ORDER_TEXT;
        }
        return ORDER_UNSUPPORTED;
    }
}