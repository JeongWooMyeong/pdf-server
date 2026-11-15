package com.example.pdf_server.pdf;

import com.itextpdf.io.image.ImageData;
import com.itextpdf.io.image.ImageDataFactory;
import com.itextpdf.kernel.pdf.canvas.PdfCanvas;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URL;
import java.util.Map;

@Slf4j
@Component
public class PdfImageRenderer {

    private static final String BACKGROUND = "BACKGROUND";
    private static final String FIXED = "FIXED";
    private static final String FIELD = "FIELD";

    @Value("${pdf.image-base-url}")
    private String imageBaseUrl;

    public void render(RenderContext ctx, Map<String, Object> field) throws Exception {
        String imageUrl = resolveImageUrl(ctx, field);
        if (imageUrl == null) {
            return;
        }

        ImageData imageData = ctx.imageCache().get(imageUrl);
        if (imageData == null) {
            imageData = loadImage(imageUrl);
            if (imageData == null) {
                return; // 로드 실패 시 해당 이미지만 생략
            }
            ctx.imageCache().put(imageUrl, imageData);
        }

        RenderContext.Box box = ctx.box(field);

        new PdfCanvas(ctx.page()).addImageWithTransformationMatrix(
                imageData,
                box.width(), 0,
                0, box.height(),
                box.x(), box.y()
        );
    }

    /**
     * BACKGROUND / FIXED : 캔버스 필드에 저장된 imageUrl
     * FIELD              : data 에서 fieldName 으로 꺼낸 값
     * 그 외 / 값 없음     : null
     */
    private String resolveImageUrl(RenderContext ctx, Map<String, Object> field) {
        String imageType = asText(field.get("imageType"));
        if (imageType == null) {
            return null;
        }

        String url = switch (imageType) {
            case BACKGROUND, FIXED -> asText(field.get("imageUrl"));
            case FIELD -> asText(ctx.data().get(asText(field.get("fieldName"))));
            default -> null;
        };

        if (url == null) {
            return null;
        }

        // 내부 경로(/upload/xxx.png)는 base url 을 붙인다.
        // 로컬: http://localhost:8081 / Kubernetes: http://myapp-service:8081
        if (url.startsWith("/")) {
            url = imageBaseUrl + url;
        }

        log.debug("PDF image url = {}", url);
        return url;
    }

    private ImageData loadImage(String imageUrl) {
        try {
            return ImageDataFactory.create(new URL(imageUrl));
        } catch (Exception e) {
            log.warn("이미지 로드 실패: {}", imageUrl, e);
            return null;
        }
    }

    /** null, "null", 공백 문자열은 모두 값 없음(null)으로 취급 */
    private static String asText(Object value) {
        if (value == null) {
            return null;
        }
        String text = value.toString();
        return (text.isBlank() || "null".equals(text)) ? null : text;
    }
}