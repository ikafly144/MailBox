package net.sabafly.mailbox.api.paper;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.attachment.AttachmentFactory;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.service.MailBoxUI;
import net.sabafly.mailbox.api.service.MailService;
import net.sabafly.mailbox.api.service.UserService;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class PaperMailBoxTest {

    @Test
    void delegatesPaperTypesToPlatformIndependentApi() {
        MailBoxAPI api = mock(MailBoxAPI.class);
        UserService users = mock(UserService.class);
        MailService mails = mock(MailService.class);
        MailBoxUI ui = mock(MailBoxUI.class);
        AttachmentFactory attachments = mock(AttachmentFactory.class);
        when(api.users()).thenReturn(users);
        when(api.mails()).thenReturn(mails);
        when(api.ui()).thenReturn(Optional.of(ui));
        when(api.attachments()).thenReturn(attachments);

        PaperMailBox paper = PaperMailBox.of(api);

        UUID playerId = UUID.randomUUID();
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(playerId);
        when(player.getName()).thenReturn("Steve");

        OfflinePlayer offline = mock(OfflinePlayer.class);
        when(offline.getUniqueId()).thenReturn(playerId);
        when(offline.getName()).thenReturn("Steve");

        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn("ShopPlugin");
        when(plugin.namespace()).thenReturn("shop");

        UUID mailId = UUID.randomUUID();
        UUID attId = UUID.randomUUID();

        paper.registerPlayer(offline);
        verify(users).registerPlayer(playerId, "Steve");

        paper.isPlayerRegistered(offline);
        verify(users).isPlayerRegistered(playerId);

        paper.syncPlayerProfile(offline);
        verify(users).syncPlayerProfile(playerId, "Steve");

        paper.registerPluginUser(plugin, "bank", "skin1");
        verify(users).registerPluginUser("shop", "bank", "skin1");

        paper.findPluginUser(plugin, "bank");
        verify(users).findPluginUser("shop", "bank");

        paper.claimAttachment(player, mailId, attId);
        verify(mails).claimAttachment(playerId, mailId, attId);

        paper.claimAllAttachments(player, List.of(mailId));
        verify(mails).claimAllAttachments(playerId, List.of(mailId));

        paper.payCod(player, mailId);
        verify(mails).payCod(playerId, mailId);

        paper.rejectCod(player, mailId);
        verify(mails).rejectCod(playerId, mailId);

        paper.openInbox(player);
        verify(ui).openInbox(playerId);

        MailItem expectedItem = MailItem.of(CompoundBinaryTag.builder()
                .putString(MailItem.KEY_ID, "minecraft:emerald")
                .putInt(MailItem.KEY_COUNT, 4)
                .build());
        ItemStack mockStack = Mockito.mock(ItemStack.class);
        when(mockStack.serializeAsBytes()).thenReturn(expectedItem.toGzipBytes());

        assertEquals(expectedItem, PaperMailItems.fromItemStack(mockStack));
        paper.itemAttachment(mockStack);
        verify(attachments).item(expectedItem);
    }
}
