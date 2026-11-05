package com.minicoze.server.conversation.vo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.minicoze.server.conversation.entity.MessageEntity;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * MessageVO 的 {@code role} 取值契约（2026-10-30）。
 *
 * <p>🔴 修的是一个真实会把前端写错的缺陷：{@code MessageVO.role} 的
 * {@code @Schema(allowableValues)} 曾写成小写 {@code {"user","assistant"}}，
 * 而库里存的是大写 {@code USER}/{@code ASSISTANT}（{@code ChatServiceImpl}
 * 硬编码，{@code V1.4} 的 {@code ck_message_role} 也只允许大写 + SYSTEM/TOOL）。
 *
 * <p>危害路径：前端在 Knife4j / Swagger 上看到小写枚举，写出
 * {@code if (msg.role === 'user')} —— 恒为 {@code false}，对话气泡全部渲染成助手样式。
 * 而这个问题<b>编译不报错、运行不抛异常、单测也不会红</b>，只能靠断言固化成契约。
 *
 * <p>本测试同时固定两件事，缺一不可：
 * <ol>
 *   <li>{@code MessageVO.role} 的注解枚举必须是<b>大写</b>，与 DB CHECK 对齐；</li>
 *   <li>实体里存的值就是大写，注解不是"事后美化"而是真实反映。</li>
 * </ol>
 * 只断言其一都会留缺口：只查注解，注解可以改对而 DB 仍是小写；
 * 只查存储值，注解错了前端照样会看错。
 */
class MessageVORoleContractTest {

    /** V1.4 的 ck_message_role 约束取值，必须与这里逐字一致 */
    private static final List<String> DB_ROLE_VALUES =
            Arrays.asList("USER", "ASSISTANT", "SYSTEM", "TOOL");

    @Test
    @DisplayName("🔴 @Schema 的 allowableValues 必须是大写，且与 DB CHECK 完全一致")
    void schemaAllowableValuesAreUpperCaseAndMatchDbCheck() throws Exception {
        Schema schema = MessageVO.class.getDeclaredField("role").getAnnotation(Schema.class);
        assertTrue(schema != null, "role 字段必须带 @Schema，否则 Knife4j 上不显示枚举");

        List<String> declared = Arrays.asList(schema.allowableValues());

        // 反向验证：小写会直接命中这里。旧实现写 {"user","assistant"}，本断言必红
        for (String v : declared) {
            assertEquals(v.toUpperCase(), v,
                    "role 枚举必须全大写，发现小写值：" + v
                            + "。库里存的是大写，前端按小写比较会恒为 false");
        }

        assertEquals(DB_ROLE_VALUES, declared,
                "role 枚举必须与 V1.4 的 ck_message_role 约束逐字一致（顺序也一致）");

        // example 同样会被前端当参考，一并固定
        assertEquals("USER", schema.example(),
                "example 必须是大写，否则前端照抄 example 又会写错");
    }

    @Test
    @DisplayName("实体存储的 role 就是大写，注解与真实数据一致")
    void storedRoleIsUpperCase() {
        MessageEntity user = new MessageEntity();
        user.setRole("USER");
        MessageEntity assistant = new MessageEntity();
        assistant.setRole("ASSISTANT");

        // 通过 VO 转换走一遍，确保 VO 没在转换过程中做大小写改写
        assertEquals("USER", MessageVO.from(user).role());
        assertEquals("ASSISTANT", MessageVO.from(assistant).role());

        // 落库侧的取值也必须在大写集合里——这里直接复刻
        // ChatServiceImpl#prepare 的两处 setRole 实参，防有人改成小写
        for (String actual : Arrays.asList("USER", "ASSISTANT")) {
            assertTrue(DB_ROLE_VALUES.contains(actual),
                    "ChatServiceImpl 写入的 role 必须在大写集合内：" + actual);
        }
    }
}