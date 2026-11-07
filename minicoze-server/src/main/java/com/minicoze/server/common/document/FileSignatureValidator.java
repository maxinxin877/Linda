package com.minicoze.server.common.document;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;

/**
 * 文件魔数校验：确认文件真实类型与扩展名相符。
 *
 * <p>扩展名来自前端回传的 fileName，只查后缀等于没查——改个后缀就能把二进制塞进知识库，
 * 解析时被当文本解码成乱码，文档照样 READY，只是检索出来全是垃圾。
 *
 * <p>🔴 文本格式（md/txt）不能靠「能否严格解码」判断是不是二进制（实测：GB18030 能把
 * PDF 头正常解出来，zip 头又能通过严格 UTF-8 解码）。改用「魔数黑名单 + NUL 字节 +
 * 控制字符占比」三重判据。
 */
public final class FileSignatureValidator {

    /** PDF 文件头 */
    private static final byte[] PDF = {'%', 'P', 'D', 'F', '-'};
    /** ZIP 文件头：docx/xlsx/pptx/odt 都是 zip */
    private static final byte[] ZIP = {'P', 'K', 3, 4};
    /** OLE2 复合文档头：doc/xls/ppt */
    private static final byte[] OLE2 = {(byte) 0xD0, (byte) 0xCF, (byte) 0x11, (byte) 0xE0,
            (byte) 0xA1, (byte) 0xB1, (byte) 0x1A, (byte) 0xE1};

    /** PNG 完整文件头：89 50 4E 47 0D 0A 1A 0A。BINARY_HEADS 里那个 4 字节版只够判"是二进制" */
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    /** JPEG 文件头：FF D8 FF */
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    /** GIF 文件头：GIF8（87a / 89a） */
    private static final byte[] GIF = {'G', 'I', 'F', '8'};
    /** WEBP 是 RIFF 容器：前 4 字节 RIFF，第 8-11 字节是 WEBP，中间 4 字节是长度，需单独判 */
    private static final byte[] RIFF = {'R', 'I', 'F', 'F'};
    private static final byte[] WEBP_TAG = {'W', 'E', 'B', 'P'};

    /** 可执行文件头：这些永远不该被当作附件上传，命中即拒绝 */
    private static final byte[][] EXECUTABLE_HEADS = {
            // Windows PE（.exe / .dll / .sys）
            {'M', 'Z'},
            // Linux ELF
            {0x7F, 'E', 'L', 'F'},
            // macOS Mach-O（32/64 位，含小端）
            {(byte) 0xFE, (byte) 0xED, (byte) 0xFA, (byte) 0xCE},
            {(byte) 0xFE, (byte) 0xED, (byte) 0xFA, (byte) 0xCF},
            {(byte) 0xCF, (byte) 0xFA, (byte) 0xED, (byte) 0xFE},
            {(byte) 0xCE, (byte) 0xFA, (byte) 0xED, (byte) 0xFE},
            // Java class
            {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE},
    };

    /** 文本格式下命中任一前缀即判定为二进制 */
    private static final byte[][] BINARY_HEADS = {
            PDF,
            ZIP,
            OLE2,
            {'P', 'K', 5, 6},
            {(byte) 0x89, 'P', 'N', 'G'},
            {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF},
            {'G', 'I', 'F', '8'},
            {(byte) 0x1F, (byte) 0x8B},
            // 注意：不要加两字节魔数（如 BMP 的 'B','M'）。中英文文档开头撞车概率不低，
            // 而误杀存量文档比漏杀二进制更危险（存量文档会直接登记失败）。BMP 在知识库场景几乎不出现。
    };

    /** 二进制嗅探只看前这么多字节 */
    private static final int SNIFF_LENGTH = 8000;
    /** 控制字符占比超过这个值即判定为二进制 */
    private static final double MAX_CONTROL_RATIO = 0.3;

    /** DEL：文本里不该出现，计入可疑控制字节 */
    private static final int DEL = 0x7F;
    /** 首个可打印字符：大于等于它的字节都不是控制字符 */
    private static final int FIRST_PRINTABLE = 0x20;
    /** ESC：终端转义序列首字节，文本里常见，豁免 */
    private static final int ESC = 0x1B;

    private FileSignatureValidator() {
    }

    /** 内容与扩展名不符时抛 40000 */
    public static void validate(byte[] bytes, String fileType) {
        String type = fileType == null ? "" : fileType.toLowerCase();
        // 先判类型：类型不支持是调用方的错，优先级高于「内容为空」
        switch (type) {
            case "pdf", "docx", "doc", "xlsx", "pptx", "zip", "md", "txt", "csv",
                 "png", "jpg", "jpeg", "gif", "webp" -> { }
            default -> throw new BusinessException(ErrorCode.PARAM_INVALID, "不支持的文件类型：" + fileType);
        }
        if (bytes == null) {
            throw mismatch(type);
        }
        switch (type) {
            case "pdf" -> requireHead(bytes, PDF, type);
            case "docx", "xlsx", "pptx", "zip" -> requireHead(bytes, ZIP, type);
            case "doc" -> requireHead(bytes, OLE2, type);
            case "png" -> requireHead(bytes, PNG, type);
            case "jpg", "jpeg" -> requireHead(bytes, JPEG, type);
            case "gif" -> requireHead(bytes, GIF, type);
            case "webp" -> requireWebp(bytes);
            default -> requireText(bytes, type);
        }
    }

    /**
     * WEBP 校验：前 4 字节 RIFF，第 8-11 字节 WEBP。
     *
     * <p>为什么不能只判 RIFF：WAV / AVI 也是 RIFF 容器，只看前 4 字节等于没判。
     */
    private static void requireWebp(byte[] bytes) {
        if (bytes.length < 12 || !startsWith(bytes, RIFF)) {
            throw mismatch("webp");
        }
        for (int i = 0; i < WEBP_TAG.length; i++) {
            if (bytes[8 + i] != WEBP_TAG[i]) {
                throw mismatch("webp");
            }
        }
    }

    /**
     * 是否可执行文件头（PE / ELF / Mach-O / Java class）。
     *
     * <p>独立于 {@link #validate} 暴露：上传通道要拦的是「可执行文件」，
     * 而 {@code validate} 判的是「扩展名与内容是否相符」——两者语义不同，不要合并。
     */
    public static boolean looksExecutable(byte[] bytes) {
        if (bytes == null || bytes.length < 2) {
            return false;
        }
        for (byte[] head : EXECUTABLE_HEADS) {
            if (startsWith(bytes, head)) {
                return true;
            }
        }
        return false;
    }

    private static void requireHead(byte[] bytes, byte[] head, String type) {
        if (!startsWith(bytes, head)) {
            throw mismatch(type);
        }
    }

    private static void requireText(byte[] bytes, String type) {
        if (looksBinary(bytes)) {
            throw mismatch(type);
        }
    }

    /** 空文件 / 命中二进制文件头 / 含 NUL 字节 / 控制字符过多 → 判定为二进制 */
    static boolean looksBinary(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return true;
        }
        int limit = Math.min(bytes.length, SNIFF_LENGTH);
        if (limit == 0) {
            return true;
        }
        for (byte[] head : BINARY_HEADS) {
            if (startsWith(bytes, head)) {
                return true;
            }
        }
        int suspicious = 0;
        for (int i = 0; i < limit; i++) {
            int b = bytes[i] & 0xFF;
            if (b == 0) {
                return true;
            }
            if (isSuspiciousControl(b)) {
                suspicious++;
            }
        }
        return (double) suspicious / limit > MAX_CONTROL_RATIO;
    }

    /** 文本里不该出现的控制字节：DEL、以及除制表/换行/回车/换页/退格/ESC 外的 C0 */
    private static boolean isSuspiciousControl(int b) {
        if (b == DEL) {
            return true;
        }
        if (b >= FIRST_PRINTABLE) {
            return false;
        }
        return b != '\t' && b != '\n' && b != '\r' && b != '\f' && b != '\b' && b != ESC;
    }

    private static boolean startsWith(byte[] bytes, byte[] head) {
        if (bytes.length < head.length) {
            return false;
        }
        for (int i = 0; i < head.length; i++) {
            if (bytes[i] != head[i]) {
                return false;
            }
        }
        return true;
    }

    private static BusinessException mismatch(String type) {
        return new BusinessException(ErrorCode.PARAM_INVALID,
                "文件内容与扩展名 ." + type + " 不符（疑似二进制文件或改过后缀）");
    }
}
