package org.espetro.network;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 守护 {@link NetworkManager} 的网络方向纪律：
 * 杜绝再次出现无 {@code NetworkDirection} 约束的新数据包注册，并固定双向包白名单数量。
 */
class NetworkDirectionAuditTest {

    @Test
    void allPacketRegistrationsDeclareExplicitDirectionOrAllowedBidirectional() throws Exception {
        Path source = Path.of("src/main/java/org/espetro/network/NetworkManager.java");
        String content = Files.readString(source);

        // 只允许 registerBidirectional 内部有一处 5 参 NET.registerMessage 调用
        Matcher rawRegister = Pattern.compile("NET\\.registerMessage\\(").matcher(content);
        int totalNetRegister = 0;
        while (rawRegister.find()) {
            totalNetRegister++;
        }
        assertEquals(3, totalNetRegister,
            "NET.registerMessage 只能集中封装在 registerC2S/registerS2C/registerBidirectional 三个辅助方法中");

        // 双向包仅限已知的 4 个请求/响应双态旧包（1 处方法声明 + 4 处白名单调用 = 5）
        Matcher biCalls = Pattern.compile("registerBidirectional\\(").matcher(content);
        int biCount = 0;
        while (biCalls.find()) {
            biCount++;
        }
        assertEquals(5, biCount, "禁止新增无方向约束的双向网络包，新增包必须明确使用 registerC2S 或 registerS2C");

        // 确认协议已升至 2.0
        assertTrue(content.contains("PROTOCOL_VERSION = \"2.0\""), "Rebuild 网络协议版本必须为 2.0");
    }
}
