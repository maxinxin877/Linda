package com.minicoze.server.knowledge.support;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * 文本解码：剥 UTF-8 BOM → 严格 UTF-8 → 失败回退 GB18030 → 再失败宽松 UTF-8。
 *
 * <p>🔴 BOM 不剥的话，切片正文会带着 U+FEFF 参与向量化，既污染 embedding
 * 又在展示时露出一个不可见字符。GB18030 回退是为了兼容存量中文文档。
 */
public final class TextDecoder {

    /** UTF-8 BOM：EF BB BF */
    private static final byte[] UTF8_BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

    private TextDecoder() {
    }

    /** 解码为文本：严格 UTF-8 优先，失败回退 GB18030，再失败宽松 UTF-8 */
    public static String decode(byte[] bytes) {
        byte[] body = stripBom(bytes);
        try {
            return strictDecode(body, StandardCharsets.UTF_8);
        } catch (CharacterCodingException e) {
            try {
                return strictDecode(body, Charset.forName("GB18030"));
            } catch (CharacterCodingException fallback) {
                // 两种编码都不成立：按 UTF-8 宽松解码，交给上层看到乱码而不是丢内容
                return new String(body, StandardCharsets.UTF_8);
            }
        }
    }

    /** 剥掉 UTF-8 BOM，返回剩余字节（无 BOM 时原样返回） */
    public static byte[] stripBom(byte[] bytes) {
        if (bytes.length >= UTF8_BOM.length
                && bytes[0] == UTF8_BOM[0] && bytes[1] == UTF8_BOM[1] && bytes[2] == UTF8_BOM[2]) {
            byte[] body = new byte[bytes.length - UTF8_BOM.length];
            System.arraycopy(bytes, UTF8_BOM.length, body, 0, body.length);
            return body;
        }
        return bytes;
    }

    /** 严格解码：任何非法字节都抛异常，不做替换 */
    private static String strictDecode(byte[] bytes, Charset charset) throws CharacterCodingException {
        CharsetDecoder decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        return decoder.decode(ByteBuffer.wrap(bytes)).toString();
    }
}
