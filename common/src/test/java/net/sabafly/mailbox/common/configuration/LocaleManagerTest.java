package net.sabafly.mailbox.common.configuration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocaleManagerTest {

    @Test
    void fillsMissingKeysFromBundledJaJpWithoutOverwritingUserValues(@TempDir Path tempDir) throws Exception {
        Path localesDir = tempDir.resolve("locales");
        Files.createDirectories(localesDir);
        Path jaFile = localesDir.resolve("ja_JP.yml");
        Files.writeString(jaFile, """
                send: "カスタム送信"
                cancel-button: ""
                """, StandardCharsets.UTF_8);

        LocaleManager manager = new LocaleManager(tempDir);
        manager.loadLocale(Locale.JA_JP);

        assertEquals(Locale.JA_JP, manager.currentLocale());
        assertEquals("カスタム送信", manager.messages().send);
        assertEquals("", manager.messages().cancelButton);
        assertEquals("<green>メールが作成されました</green>", manager.messages().createMailSuccess);
        assertEquals("<gold>代金を支払う (<price>)</gold>", manager.messages().codPayButton);

        String savedContent = Files.readString(jaFile, StandardCharsets.UTF_8);
        assertTrue(savedContent.contains("send: カスタム送信") || savedContent.contains("send: \"カスタム送信\""));
        assertTrue(savedContent.contains("cancel-button: ''") || savedContent.contains("cancel-button: \"\""));
        assertTrue(savedContent.contains("cod-pay-button:"));
        assertTrue(savedContent.contains("create-mail-success:"));
    }

    @Test
    void fillsMissingKeysFromBundledZhCn(@TempDir Path tempDir) throws Exception {
        Path localesDir = tempDir.resolve("locales");
        Files.createDirectories(localesDir);
        Path zhFile = localesDir.resolve("zh_CN.yml");
        Files.writeString(zhFile, """
                send: "自定义发送"
                """, StandardCharsets.UTF_8);

        LocaleManager manager = new LocaleManager(tempDir);
        manager.loadLocale(Locale.ZH_CN);

        assertEquals(Locale.ZH_CN, manager.currentLocale());
        assertEquals("自定义发送", manager.messages().send);
        assertEquals("<green>邮件创建成功</green>", manager.messages().createMailSuccess);
        assertEquals("<gold>支付货款 (<price>)</gold>", manager.messages().codPayButton);
    }

    @Test
    void doesNotRewriteFreshCompleteLocaleFile(@TempDir Path tempDir) throws Exception {
        LocaleManager manager = new LocaleManager(tempDir);
        manager.loadLocale(Locale.JA_JP);
        manager.loadLocale(Locale.JA_JP);

        Path jaFile = tempDir.resolve("locales").resolve("ja_JP.yml");
        String content = Files.readString(jaFile, StandardCharsets.UTF_8);
        assertTrue(content.startsWith("# MailBox 日本語ロケール"));
    }

    @Test
    void loadsCustomLocaleWithMessagesFallback(@TempDir Path tempDir) throws Exception {
        Path localesDir = tempDir.resolve("locales");
        Files.createDirectories(localesDir);
        Path customFile = localesDir.resolve("custom.yml");
        Files.writeString(customFile, """
                send: "CustomSend"
                """, StandardCharsets.UTF_8);

        LocaleManager manager = new LocaleManager(tempDir);
        manager.loadLocale(Locale.CUSTOM);

        assertEquals(Locale.CUSTOM, manager.currentLocale());
        assertEquals("CustomSend", manager.messages().send);
        assertEquals(new Messages().createMailSuccess, manager.messages().createMailSuccess);
    }
}
