package com.minicoze.server.knowledge.parser.pdf;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * PDF 解析策略配置。
 *
 * <p>缺省值刻意保守：只开 {@code fast}，其余策略需要显式打开 ——
 * 打开 OCR/VLM 意味着额外成本与部署依赖，不能因为"代码里有"就默认跑。
 *
 * <p>为什么阈值放在配置而不是常量：不同批次的 PDF（合同、扫描件、论文）分布差异很大，
 * 阈值必须能按环境调；默认值只是「先用着」的起点，切换模型/语料后要重新标定。
 */
@Component
@ConfigurationProperties(prefix = "minicoze.knowledge.pdf")
public class PdfParseProperties {

    /** 超限直接判解析失败，避免页数炸弹把索引线程拖死 */
    private int maxPages = 500;

    /** 单策略超时（毫秒）；留出余量给 30 分钟的索引超时兜底 */
    private long strategyTimeoutMs = 120_000L;

    /** 已启用的策略（小写）：fast / standard / ocr / precise。缺省 fast+standard */
    private List<String> enabledStrategies = new ArrayList<>(List.of("fast", "standard"));

    private final Detect detect = new Detect();
    private final TableService tableService = new TableService();
    private final Ocr ocr = new Ocr();
    private final Vlm vlm = new Vlm();

    public int getMaxPages() {
        return maxPages;
    }

    public void setMaxPages(int maxPages) {
        this.maxPages = maxPages;
    }

    public long getStrategyTimeoutMs() {
        return strategyTimeoutMs;
    }

    public void setStrategyTimeoutMs(long strategyTimeoutMs) {
        this.strategyTimeoutMs = strategyTimeoutMs;
    }

    public List<String> getEnabledStrategies() {
        return enabledStrategies;
    }

    public void setEnabledStrategies(List<String> enabledStrategies) {
        this.enabledStrategies = enabledStrategies == null ? new ArrayList<>() : enabledStrategies;
    }

    public Detect getDetect() {
        return detect;
    }

    public TableService getTableService() {
        return tableService;
    }

    public Ocr getOcr() {
        return ocr;
    }

    public Vlm getVlm() {
        return vlm;
    }

    /** 类型探测阈值 */
    public static class Detect {
        /** 每页文本字符数 >= 该值判为「有文本层」 */
        private double textCharsPerPage = 300D;
        /** 每页文本字符数 < 该值判为「疑似扫描件」 */
        private double scanCharsPerPage = 50D;
        /** 替换字符/不可打印字符占比上限，超过说明字体映射坏了 */
        private double garbledRatioMax = 0.02D;
        /** 含图片页占比 >= 该值判为「图片型文档」 */
        private double imageCoverageScan = 0.5D;

        public double getTextCharsPerPage() {
            return textCharsPerPage;
        }

        public void setTextCharsPerPage(double textCharsPerPage) {
            this.textCharsPerPage = textCharsPerPage;
        }

        public double getScanCharsPerPage() {
            return scanCharsPerPage;
        }

        public void setScanCharsPerPage(double scanCharsPerPage) {
            this.scanCharsPerPage = scanCharsPerPage;
        }

        public double getGarbledRatioMax() {
            return garbledRatioMax;
        }

        public void setGarbledRatioMax(double garbledRatioMax) {
            this.garbledRatioMax = garbledRatioMax;
        }

        public double getImageCoverageScan() {
            return imageCoverageScan;
        }

        public void setImageCoverageScan(double imageCoverageScan) {
            this.imageCoverageScan = imageCoverageScan;
        }
    }

    /** Python 表格识别子服务（Phase 1；Fast 档不调用） */
    public static class TableService {
        private boolean enabled = true;
        private String baseUrl = "http://localhost:8000";
        private String path = "/internal/parse/pdf-tables";
        private int connectTimeoutMs = 3_000;
        private int readTimeoutMs = 60_000;
        private int maxPagesPerCall = 30;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getPath() {
            return path;
        }

        public void setPath(String path) {
            this.path = path;
        }

        public int getConnectTimeoutMs() {
            return connectTimeoutMs;
        }

        public void setConnectTimeoutMs(int connectTimeoutMs) {
            this.connectTimeoutMs = connectTimeoutMs;
        }

        public int getReadTimeoutMs() {
            return readTimeoutMs;
        }

        public void setReadTimeoutMs(int readTimeoutMs) {
            this.readTimeoutMs = readTimeoutMs;
        }

        public int getMaxPagesPerCall() {
            return maxPagesPerCall;
        }

        public void setMaxPagesPerCall(int maxPagesPerCall) {
            this.maxPagesPerCall = maxPagesPerCall;
        }
    }

    /** OCR（阿里云通用文字识别；缺省关闭，需库级许可 + 全局开关同时打开） */
    public static class Ocr {
        private boolean enabled = true;
        private String engine = "aliyun";
        /** 单文档最多送去 OCR 的页数（成本上限；超出的页保留原文） */
        private int maxPagesPerDoc = 50;
        private String accessKeyId;
        private String accessKeySecret;
        private String endpoint = "ocr-api.cn-hangzhou.aliyuncs.com";
        private String regionId = "cn-hangzhou";
        /** 页面渲染 DPI：太高会显著增加识别时间与请求体大小，150~200 足够 */
        private int dpi = 200;
        private int connectTimeoutMs = 3_000;
        private int readTimeoutMs = 15_000;
        /** 单页调用之间的最小间隔（毫秒），避免触发厂商 QPS 限流 */
        private long minIntervalMs = 200L;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getEngine() {
            return engine;
        }

        public void setEngine(String engine) {
            this.engine = engine;
        }

        public int getMaxPagesPerDoc() {
            return maxPagesPerDoc;
        }

        public void setMaxPagesPerDoc(int maxPagesPerDoc) {
            this.maxPagesPerDoc = maxPagesPerDoc;
        }

        public String getAccessKeyId() {
            return accessKeyId;
        }

        public void setAccessKeyId(String accessKeyId) {
            this.accessKeyId = accessKeyId;
        }

        public String getAccessKeySecret() {
            return accessKeySecret;
        }

        public void setAccessKeySecret(String accessKeySecret) {
            this.accessKeySecret = accessKeySecret;
        }

        public String getEndpoint() {
            return endpoint;
        }

        public void setEndpoint(String endpoint) {
            this.endpoint = endpoint;
        }

        public String getRegionId() {
            return regionId;
        }

        public void setRegionId(String regionId) {
            this.regionId = regionId;
        }

        public int getDpi() {
            return dpi;
        }

        public void setDpi(int dpi) {
            this.dpi = dpi;
        }

        public int getConnectTimeoutMs() {
            return connectTimeoutMs;
        }

        public void setConnectTimeoutMs(int connectTimeoutMs) {
            this.connectTimeoutMs = connectTimeoutMs;
        }

        public int getReadTimeoutMs() {
            return readTimeoutMs;
        }

        public void setReadTimeoutMs(int readTimeoutMs) {
            this.readTimeoutMs = readTimeoutMs;
        }

        public long getMinIntervalMs() {
            return minIntervalMs;
        }

        public void setMinIntervalMs(long minIntervalMs) {
            this.minIntervalMs = minIntervalMs;
        }
    }

    /** VLM（视觉模型兜底；全局总闸，库级还需选模型） */
    public static class Vlm {
        private boolean enabled = true;
        private Long modelConfigId;
        private int maxPagesPerDoc = 20;
        /** 单页输出上限，防止模型返回超长文本把切片撑爆 */
        private int maxTokens = 2_000;
        private int dpi = 200;
        private int connectTimeoutMs = 5_000;
        private int readTimeoutMs = 60_000;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public Long getModelConfigId() {
            return modelConfigId;
        }

        public void setModelConfigId(Long modelConfigId) {
            this.modelConfigId = modelConfigId;
        }

        public int getMaxPagesPerDoc() {
            return maxPagesPerDoc;
        }

        public void setMaxPagesPerDoc(int maxPagesPerDoc) {
            this.maxPagesPerDoc = maxPagesPerDoc;
        }

        public int getMaxTokens() {
            return maxTokens;
        }

        public void setMaxTokens(int maxTokens) {
            this.maxTokens = maxTokens;
        }

        public int getDpi() {
            return dpi;
        }

        public void setDpi(int dpi) {
            this.dpi = dpi;
        }

        public int getConnectTimeoutMs() {
            return connectTimeoutMs;
        }

        public void setConnectTimeoutMs(int connectTimeoutMs) {
            this.connectTimeoutMs = connectTimeoutMs;
        }

        public int getReadTimeoutMs() {
            return readTimeoutMs;
        }

        public void setReadTimeoutMs(int readTimeoutMs) {
            this.readTimeoutMs = readTimeoutMs;
        }
    }
}