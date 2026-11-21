package com.minicoze.server.knowledge.parser.pdf;

import com.aliyun.ocr_api20210707.Client;
import com.aliyun.ocr_api20210707.models.RecognizeGeneralRequest;
import com.aliyun.ocr_api20210707.models.RecognizeGeneralResponse;
import com.aliyun.teaopenapi.models.Config;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 阿里云通用文字识别（RecognizeGeneral）实现。
 *
 * <p>输入是**图片**：本类自己用 PDFBox 把指定页渲染成 PNG（默认 200 DPI），
 * 再逐页调用云 OCR。只处理调用方指定的页（编排层已经按「无文本/文本过稀」筛选并限 50 页）。
 *
 * <p>成本与限流：每页一次调用、按页计费；调用之间保留最小间隔（默认 200ms），
 * 避免触发厂商 QPS 限流。单页失败只记日志跳过，不中断整篇（编排层会保留原文 + warning）。
 *
 * <p>凭据：与 OSS 可复用同一把 AccessKey，但该 RAM 身份必须有 OCR 权限。
 * Key 只用于构造 SDK 客户端，<b>不写日志、不进 warning</b>。
 */
@Component
public class AliyunOcrClient implements CloudOcrClient {

    private static final Logger log = LoggerFactory.getLogger(AliyunOcrClient.class);

    private final PdfParseProperties properties;
    private final ObjectMapper objectMapper;

    private final Object lock = new Object();
    private volatile Client client;
    private long lastCallAt = 0L;

    public AliyunOcrClient(PdfParseProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean available() {
        PdfParseProperties.Ocr ocr = properties.getOcr();
        return ocr.isEnabled()
                && ocr.getAccessKeyId() != null && !ocr.getAccessKeyId().isBlank()
                && ocr.getAccessKeySecret() != null && !ocr.getAccessKeySecret().isBlank();
    }

    @Override
    public List<OcrPage> recognize(byte[] pdfBytes, List<Integer> pages) {
        if (pages == null || pages.isEmpty()) {
            return List.of();
        }
        List<OcrPage> result = new ArrayList<>();
        Exception firstError = null;
        try (PDDocument document = Loader.loadPDF(pdfBytes)) {
            PDFRenderer renderer = new PDFRenderer(document);
            int total = document.getNumberOfPages();
            for (int page : pages) {
                if (page < 1 || page > total) {
                    continue;
                }
                byte[] png;
                try {
                    BufferedImage image = renderer.renderImageWithDPI(
                            page - 1, properties.getOcr().getDpi(), ImageType.RGB);
                    png = toPng(image);
                } catch (IOException | RuntimeException e) {
                    log.warn("[knowledge] OCR 渲染第 {} 页失败：{}", page, e.getMessage());
                    if (firstError == null) {
                        firstError = e;
                    }
                    continue;
                }
                try {
                    OcrPage recognized = recognizePage(page, png);
                    if (recognized.text() != null && !recognized.text().isBlank()) {
                        result.add(recognized);
                    } else {
                        log.info("[knowledge] OCR 第 {} 页未识别出文本", page);
                    }
                } catch (Exception e) {
                    // 单页失败不拖垮整篇：调用方会保留原文并写 warning
                    log.warn("[knowledge] OCR 第 {} 页调用失败：{}", page, e.getMessage());
                    if (firstError == null) {
                        firstError = e;
                    }
                }
            }
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "OCR 渲染 PDF 失败：" + e.getMessage());
        }
        // 一页都没成功：把首个错误抛上去，让 parse_warnings 能显示真实原因
        // （典型：服务未开通 / AK 无权限 / 欠费），而不是含混的「未识别出内容」。
        if (result.isEmpty() && firstError != null) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "OCR 调用失败：" + firstError.getMessage());
        }
        return result;
    }

    private OcrPage recognizePage(int page, byte[] png) throws Exception {
        throttle();
        RecognizeGeneralRequest request = new RecognizeGeneralRequest()
                .setBody(new ByteArrayInputStream(png));
        RecognizeGeneralResponse response = client().recognizeGeneral(request);
        String data = response == null || response.getBody() == null
                ? null : response.getBody().getData();
        if (data == null || data.isBlank()) {
            return new OcrPage(page, "", 0D);
        }
        JsonNode root = objectMapper.readTree(data);
        String content = root.path("content").asText("");
        double confidence = averageConfidence(root.path("prism_wordsInfo"));
        return new OcrPage(page, content, confidence);
    }

    /** 置信度：厂商返回 0~100 的 prob，统一归一到 0~1；没有就返回 0（未知） */
    private static double averageConfidence(JsonNode words) {
        if (words == null || !words.isArray() || words.isEmpty()) {
            return 0D;
        }
        double sum = 0D;
        int count = 0;
        for (JsonNode word : words) {
            double prob = word.path("prob").asDouble(0D);
            if (prob > 0D) {
                sum += prob > 1D ? prob / 100D : prob;
                count++;
            }
        }
        return count == 0 ? 0D : sum / count;
    }

    private static byte[] toPng(BufferedImage image) throws IOException {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        }
    }

    /** 单页调用之间的最小间隔，避免触发厂商 QPS 限流 */
    private void throttle() {
        long interval = Math.max(0L, properties.getOcr().getMinIntervalMs());
        synchronized (lock) {
            long wait = lastCallAt + interval - System.currentTimeMillis();
            if (wait > 0) {
                try {
                    Thread.sleep(wait);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "OCR 调用被中断");
                }
            }
            lastCallAt = System.currentTimeMillis();
        }
    }

    private Client client() throws Exception {
        if (client == null) {
            synchronized (lock) {
                if (client == null) {
                    PdfParseProperties.Ocr ocr = properties.getOcr();
                    Config config = new Config()
                            .setAccessKeyId(ocr.getAccessKeyId())
                            .setAccessKeySecret(ocr.getAccessKeySecret())
                            .setEndpoint(ocr.getEndpoint())
                            .setRegionId(ocr.getRegionId())
                            .setConnectTimeout(ocr.getConnectTimeoutMs())
                            .setReadTimeout(ocr.getReadTimeoutMs());
                    client = new Client(config);
                }
            }
        }
        return client;
    }
}