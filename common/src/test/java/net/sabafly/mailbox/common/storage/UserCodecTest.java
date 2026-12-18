package net.sabafly.mailbox.common.storage;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.PluginUser;
import net.sabafly.mailbox.api.model.UserStatus;
import net.sabafly.mailbox.common.model.SimplePlayerMailUser;
import net.sabafly.mailbox.common.model.SimplePluginMailUser;
import net.sabafly.mailbox.common.model.SystemMailUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class UserCodecTest {

    private final UserCodec codec = UserCodec.platformIndependent();

    @AfterEach
    void resetSystemNameProvider() {
        SystemMailUser.setSystemNameProvider(null);
    }

    @Test
    void playerUserJsonWireFormatAndRoundTrip() {
        UUID id = UUID.fromString("11111111-2222-3333-4444-555555555555");
        SimplePlayerMailUser user = new SimplePlayerMailUser(
                id,
                Key.key("minecraft", "alice"),
                UserStatus.ACTIVE,
                "Alice");

        String json = new String(codec.toJson(user), StandardCharsets.UTF_8);
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        assertEquals("player", root.get("type").getAsString());
        JsonObject data = root.getAsJsonObject("data");
        assertEquals(id.toString(), data.get("player").getAsString());
        assertEquals("Alice", data.get("name").getAsString());

        MailUser decoded = codec.readUser(id, new StringReader(json), Key.key("minecraft", "alice"), UserStatus.DISABLED);
        PlayerUser player = assertInstanceOf(PlayerUser.class, decoded);
        assertEquals(id, player.id());
        assertEquals("Alice", player.name());
        assertEquals(Key.key("minecraft", "alice"), player.key());
        assertEquals(UserStatus.DISABLED, player.status());
    }

    @Test
    void pluginUserSupportsCamelAndLegacySnakeSkinId() {
        UUID id = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        SimplePluginMailUser user = SimplePluginMailUser.create(
                id,
                "ShopBot",
                "shopplugin",
                "deadbeef",
                UserStatus.ACTIVE);

        String json = new String(codec.toJson(user), StandardCharsets.UTF_8);
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        assertEquals("plugin", root.get("type").getAsString());
        JsonObject data = root.getAsJsonObject("data");
        assertEquals("shopplugin", data.get("namespace").getAsString());
        assertEquals("ShopBot", data.get("name").getAsString());
        assertEquals("deadbeef", data.get("skinId").getAsString());

        String legacySnakeJson = """
                {"type":"plugin","data":{"namespace":"shopplugin","name":"ShopBot","skin_id":"cafebabe"}}
                """;
        MailUser decoded = codec.readUser(
                id,
                new StringReader(legacySnakeJson),
                Key.key("shopplugin", "shopbot"),
                UserStatus.ACTIVE);
        PluginUser plugin = assertInstanceOf(PluginUser.class, decoded);
        assertEquals("shopplugin", plugin.namespace());
        assertEquals("ShopBot", plugin.name());
        assertNotNull(plugin.skinUrl());
        assertEquals("https://textures.minecraft.net/texture/cafebabe", plugin.skinUrl().toString());
    }

    @Test
    void systemUserRoundTripsAndUsesPluggableNameProvider() {
        assertEquals("System", SystemMailUser.SYSTEM_USER.name());
        SystemMailUser.setSystemNameProvider(() -> "MailBot");
        assertEquals("MailBot", SystemMailUser.SYSTEM_USER.name());
        SystemMailUser.setSystemNameProvider(null);
        assertEquals("System", SystemMailUser.SYSTEM_USER.name());

        String json = new String(codec.toJson(SystemMailUser.SYSTEM_USER), StandardCharsets.UTF_8);
        MailUser decoded = codec.readUser(
                SystemMailUser.SYSTEM_UUID,
                new StringReader(json),
                Key.key("mailbox", "system"),
                UserStatus.ACTIVE);
        assertSame(SystemMailUser.SYSTEM_USER, decoded);

        UUID customId = UUID.randomUUID();
        String legacyDummyJson = """
                {"type":"dummy","data":{"name":"EventNPC","skin_id":"1234abcd"}}
                """;
        SystemMailUser custom = codec.readUser(customId, new StringReader(legacyDummyJson), null, UserStatus.ACTIVE);
        assertNotNull(custom);
        assertEquals(customId, custom.id());
        assertEquals("EventNPC", custom.name());
        assertEquals("1234abcd", custom.skinId());
        assertNull(codec.readUser(customId, new StringReader(""), null, UserStatus.ACTIVE));
    }
}
