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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class PdfTextRenderer {

    private static final String DEFAULT_FONT_OBJECT = "fonts/NanumGothic.ttf";
    private static final float DEFAULT_FONT_SIZE = 20f;

    private final FontMapper fontMapper;
    private final MinioStorageService minioStorageService;

    /** 폰트 바이트 캐시 유지 시간(초). 이 시간이 지나면 MinIO 에서 다시 받는다. */
    @Value("${pdf.font-cache-ttl-seconds:600}")
    private long fontCacheTtlSeconds;

    /** fontFamily -> 폰트 파일 바이트 + 적재 시각. 요청 간 공유한다. */
    private final Map<String, CachedFont> fontBytesCache = new ConcurrentHashMap<>();

    private record CachedFont(byte[] bytes, long loadedAtMillis) {
    }

    public PdfTextRenderer(FontMapper fontMapper, MinioStorageService minioStorageService) {
        this.fontMapper = fontMapper;
        this.minioStorageService = minioStorageService;
    }

    /** 폰트 파일을 교체/업로드한 직후 호출하면 즉시 반영된다. (이 서버 인스턴스 한정) */
    public void clearFontCache() {
        fontBytesCache.clear();
    }

    public void render(RenderContext ctx, Map<String, Object> field) throws Exception {
        RenderContext.Box box = ctx.fittedBox(field);

        String value = resolveText(ctx, field);
        PdfFont font = getFont(ctx, fontFamily(field));

        // 박스와 폰트를 같은 배율(uniformScale)로 줄이므로, 영역 맞춤 계산은
        // 캔버스 px 기준으로 하고 결과에만 배율을 곱한다.
        // (프론트 미리보기와 같은 규칙, 같은 값이 나온다)
        float scale = ctx.uniformScale();
        float fitSize = PdfRenderUtil.getFitFontSize(
                value, font, box.width() / scale, box.height() / scale, baseFontSize(field));

        float fontSize = fitSize * scale;
        List<String> lines = PdfRenderUtil.wrapLines(value, font, fontSize, box.width());

        Paragraph paragraph = new Paragraph();
        for (String line : lines) {
            paragraph.add(new Text(line).setFont(font).setFontSize(fontSize));
            paragraph.add("\n");
        }
        paragraph.setMargin(0)
                .setPadding(0)
                .setFixedLeading(fontSize * PdfRenderUtil.LINE_HEIGHT_RATIO);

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

        PdfFont font = PdfFontFactory.createFont(
                getFontBytes(fontFamily),
                PdfEncodings.IDENTITY_H,
                PdfFontFactory.EmbeddingStrategy.PREFER_EMBEDDED
        );
        ctx.fontCache().put(fontFamily, font);
        return font;
    }

    /** TTL 안이면 캐시된 바이트, 아니면 MinIO 에서 다시 받는다. */
    private byte[] getFontBytes(String fontFamily) {
        long now = System.currentTimeMillis();
        long ttlMillis = fontCacheTtlSeconds * 1000L;

        CachedFont cached = fontBytesCache.get(fontFamily);
        if (cached != null && now - cached.loadedAtMillis() < ttlMillis) {
            return cached.bytes();
        }

        byte[] bytes = downloadFont(fontFamily);
        fontBytesCache.put(fontFamily, new CachedFont(bytes, now));
        return bytes;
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