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

    /** 解析增强总预算（毫秒）：MinerU + OCR + VLM 合计超过就停手，避免撞索引 30 分钟兜底 */
    private long supplementBudgetMs = 900_000L;

    /** 已启用的策略（小写）：fast / standard / ocr / precise。缺省 fast+standard */
    private List<String> enabledStrategies = new ArrayList<>(List.of("fast", "standard"));

    private final Detect detect = new Detect();
    private final TableService tableService = new TableService();
    private final Ocr ocr = new Ocr();
    private final Vlm vlm = new Vlm();
    private final Mineru mineru = new Mineru();

    public int getMaxPages() {
        return maxPages;
    }

    public void setMaxPages(int maxPages) {
        this.maxPages = maxPages;
    }

    public long getSupplementBudgetMs() {
        return supplementBudgetMs;
    }

    public void setSupplementBudgetMs(long supplementBudgetMs) {
        this.supplementBudgetMs = supplementBudgetMs;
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

    public Mineru getMineru() {
        return mineru;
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
        /** OCR 平均置信度低于该值的页，升级给视觉模型兜底（0 = 厂商没返回置信度，不据此升级） */
        private double minConfidence = 0.6D;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public double getMinConfidence() {
            return minConfidence;
        }

        public void setMinConfidence(double minConfidence) {
            this.minConfidence = minConfidence;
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
        private int maxPagesPerDoc = 20;
        /** 图片最长边上限（像素）：超过先等比缩小，避免 base64 请求体过大被上游拒绝 */
        private int maxImageSide = 1600;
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

        public int getMaxPagesPerDoc() {
            return maxPagesPerDoc;
        }

        public void setMaxPagesPerDoc(int maxPagesPerDoc) {
            this.maxPagesPerDoc = maxPagesPerDoc;
        }

        public int getMaxImageSide() {
            return maxImageSide;
        }

        public void setMaxImageSide(int maxImageSide) {
            this.maxImageSide = maxImageSide;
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

    /**
     * MinerU 整篇兜底：Fast/Standard 抽不出内容时，交给本地 MinerU（layout + OCR + 表格 + 公式），
     * 拿回带页码的结构化块。
     *
     * <p>默认关闭：MinerU 慢且吃显存，是否部署由环境决定，打开前确认 minicoze-ai 侧
     * 已能调通 /internal/parse/pdf-mineru。
     */
    public static class Mineru {
        private boolean enabled = false;
        private String baseUrl = "http://localhost:8000";
        private String path = "/internal/parse/pdf-mineru";
        /** MinerU 档位：flash / basic / standard / advanced */
        private String tier = "standard";
        /** 文档级低质量页占比达到该值时触发整篇 MinerU（0.3 = 30%） */
        private double lowQualityRatio = 0.3D;
        private int connectTimeoutMs = 5_000;
        /** 整篇解析超时：几十页论文通常 30s~2min，600s 是保护上限 */
        private int readTimeoutMs = 600_000;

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

        public String getTier() {
            return tier;
        }

        public void setTier(String tier) {
            this.tier = tier;
        }

        public double getLowQualityRatio() {
            return lowQualityRatio;
        }

        public void setLowQualityRatio(double lowQualityRatio) {
            this.lowQualityRatio = lowQualityRatio;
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