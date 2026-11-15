package com.example.pdf_server.pdf;

import com.example.pdf_server.pdf.dto.FontDto;
import com.example.pdf_server.pdf.service.dao.mssql.FontMapper;
import com.example.pdf_server.pdf.storage.MinioStorageService;
import com.itextpdf.io.font.PdfEncodings;
import com.itextpdf.kernel.font.PdfFont;
import com.itextpdf.kernel.font.PdfFontFactory;
import com.itextpdf.kernel.geom.Rectangle;
import com.itextpdf.kernel.pdf.canvas.PdfCanvas;
import com.itextpdf.layout.Canvas;
import com.itextpdf.layout.element.Paragraph;
import com.itextpdf.layout.element.Text;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class PdfTextRenderer {

    private static final String DEFAULT_FONT_OBJECT = "fonts/NanumGothic.ttf";
    private static final float DEFAULT_FONT_SIZE = 20f;
    private static final float LEADING_RATIO = 1.2f;

    private final FontMapper fontMapper;
    private final MinioStorageService minioStorageService;

    /**
     * fontFamily -> 폰트 파일 바이트. 요청 간 공유한다.
     * MinIO 의 폰트 파일을 교체하면 재시작하거나 TTL 을 두어야 반영된다.
     */
    private final Map<String, byte[]> fontBytesCache = new ConcurrentHashMap<>();

    public PdfTextRenderer(FontMapper fontMapper, MinioStorageService minioStorageService) {
        this.fontMapper = fontMapper;
        this.minioStorageService = minioStorageService;
    }

    public void render(RenderContext ctx, Map<String, Object> field) throws Exception {
        RenderContext.Box box = ctx.box(field);

        String value = resolveText(ctx, field);
        PdfFont font = getFont(ctx, fontFamily(field));

        // 폰트 크기: 글자가 납작해지지 않도록 scaleX 하나로만 곱한다.
        float fontSize = baseFontSize(field) * ctx.scaleX();

        // 1차 줄바꿈 -> 영역에 맞게 폰트 축소 -> 2차 줄바꿈
        String wrapped = PdfRenderUtil.wrapText(value, font, fontSize, box.width());
        fontSize = PdfRenderUtil.getFitFontSize(wrapped, font, box.width(), box.height(), fontSize);
        wrapped = PdfRenderUtil.wrapText(value, font, fontSize, box.width());

        Paragraph paragraph = new Paragraph();
        for (String line : wrapped.split("\n")) {
            paragraph.add(new Text(line).setFont(font).setFontSize(fontSize));
            paragraph.add("\n");
        }
        paragraph.setMargin(0)
                .setPadding(0)
                .setFixedLeading(fontSize * LEADING_RATIO);

        Canvas canvas = new Canvas(
                new PdfCanvas(ctx.page()),
                new Rectangle(box.x(), box.y(), box.width(), box.height())
        );
        canvas.add(paragraph);
        canvas.close();
    }

    /** data 값이 있으면 data, 없으면 캔버스 필드에 저장된 기본 text */
    private String resolveText(RenderContext ctx, Map<String, Object> field) {
        Object fieldName = field.get("fieldName");
        Object dataValue = fieldName == null ? null : ctx.data().get(String.valueOf(fieldName));

        if (dataValue != null && !dataValue.toString().isEmpty()) {
            return dataValue.toString();
        }

        Object defaultText = field.get("text");
        return defaultText == null ? "" : defaultText.toString();
    }

    private float baseFontSize(Map<String, Object> field) {
        Object fontSize = field.get("fontSize");
        return fontSize instanceof Number n ? n.floatValue() : DEFAULT_FONT_SIZE;
    }

    /** 값이 없으면 빈 문자열 -> 기본 폰트 */
    private String fontFamily(Map<String, Object> field) {
        Object family = field.get("fontFamily");
        if (family == null) {
            return "";
        }
        String text = family.toString();
        return "null".equals(text) ? "" : text;
    }

    /**
     * 문서당 폰트 1회만 생성한다.
     * PdfFont 는 PdfDocument 에 묶이므로 문서 단위 캐시(ctx.fontCache)에 둔다.
     */
    private PdfFont getFont(RenderContext ctx, String fontFamily) throws Exception {
        PdfFont cached = ctx.fontCache().get(fontFamily);
        if (cached != null) {
            return cached;
        }

        byte[] fontBytes = fontBytesCache.computeIfAbsent(fontFamily, this::downloadFont);

        PdfFont font = PdfFontFactory.createFont(
                fontBytes,
                PdfEncodings.IDENTITY_H,
                PdfFontFactory.EmbeddingStrategy.PREFER_EMBEDDED
        );
        ctx.fontCache().put(fontFamily, font);
        return font;
    }

    /** DB 에 등록된 폰트 경로를 찾아 MinIO 에서 내려받는다. 없으면 기본 폰트. */
    private byte[] downloadFont(String fontFamily) {
        try {
            FontDto font = fontFamily.isEmpty() ? null : fontMapper.selectFontByFamily(fontFamily);

            String objectName = (font != null
                    && font.getFontfilepath() != null
                    && !font.getFontfilepath().isBlank())
                    ? font.getFontfilepath()
                    : DEFAULT_FONT_OBJECT;

            // DB 경로(/upload/fonts/xxx.ttf, /fonts/xxx.ttf)를 MinIO object 이름으로 변환
            if (objectName.startsWith("/upload/")) {
                objectName = objectName.substring("/upload/".length());
            } else if (objectName.startsWith("/")) {
                objectName = objectName.substring(1);
            }

            return minioStorageService.download(objectName);

        } catch (Exception e) {
            throw new PdfGenerateException("폰트 로드 실패: fontFamily=" + fontFamily, e);
        }
    }
}