package net.sabafly.mailbox.paper.commands.arguments;

import net.sabafly.mailbox.paper.storage.PaperAttachmentCodec;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailbox.common.mail.MailTemplateImpl;
import net.sabafly.mailbox.paper.mail.PlayerMailUser;
import net.sabafly.mailbox.common.model.SystemMailUser;
import net.sabafly.mailbox.common.storage.StorageMapper;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.UserStatus;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.StoredMailTemplate;
import net.sabafly.mailbox.api.storage.TemplateStore;
import net.sabafly.mailbox.api.storage.UserStore;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DeferredArgumentTypesTest {

    private static ArgumentType<Key> stubKeyArgumentType() {
        return reader -> {
            String raw = reader.readUnquotedString();
            if (raw.contains(":")) {
                return Key.key(raw);
            }
            return Key.key("minecraft", raw);
        };
    }

    @Test
    void mailUserArgumentTypeParseDoesNotTouchDataStoreAndValidatesPermission() throws Exception {
        MailUserArgumentType noPerm = MailUserArgumentType.withNativeType(false, stubKeyArgumentType());
        MailUserRef ref = noPerm.parse(new StringReader("alice"));
        assertEquals(Key.key("minecraft", "alice"), ref.address());

        MailUserArgumentType withPerm = MailUserArgumentType.withNativeType(true, stubKeyArgumentType());
        CommandSourceStack allowedStack = mock(CommandSourceStack.class);
        CommandSender allowedSender = mock(CommandSender.class);
        when(allowedStack.getSender()).thenReturn(allowedSender);
        when(allowedSender.permissionValue("mailbox.mailto.user.alice")).thenReturn(TriState.NOT_SET);
        when(allowedSender.permissionValue("mailbox.mailto.namespace.minecraft")).thenReturn(TriState.TRUE);

        MailUserRef allowedRef = withPerm.parse(new StringReader("alice"), allowedStack);
        assertEquals(Key.key("minecraft", "alice"), allowedRef.address());

        CommandSourceStack deniedStack = mock(CommandSourceStack.class);
        CommandSender deniedSender = mock(CommandSender.class);
        when(deniedStack.getSender()).thenReturn(deniedSender);
        when(deniedSender.permissionValue("mailbox.mailto.user.alice")).thenReturn(TriState.FALSE);
        when(deniedSender.permissionValue("mailbox.mailto.namespace.minecraft")).thenReturn(TriState.TRUE);

        assertThrows(CommandSyntaxException.class, () -> withPerm.parse(new StringReader("alice"), deniedStack));
    }

    @Test
    void mailTemplateArgumentTypeParseCapturesUuidAndSubjectWithoutDataStoreAccess() throws Exception {
        MailTemplateArgumentType argType = new MailTemplateArgumentType();

        UUID id = UUID.randomUUID();
        MailTemplateRef uuidRef = argType.parse(new StringReader(id.toString()));
        assertEquals(id.toString(), uuidRef.rawInput());
        assertEquals(id, uuidRef.parsedId());

        MailTemplateRef subjectRef = argType.parse(new StringReader("\"Welcome Mail\""));
        assertEquals("Welcome Mail", subjectRef.rawInput());
        assertNull(subjectRef.parsedId());
    }

    @Test
    void mailUserRefResolvesActiveUsersAndRejectsInactiveOrMissing() {
        DataStore store = mock(DataStore.class);
        UserStore userStore = mock(UserStore.class);
        when(store.users()).thenReturn(userStore);

        Key activeKey = Key.key("minecraft", "alice");
        Key disabledKey = Key.key("minecraft", "bob");
        Key missingKey = Key.key("minecraft", "ghost");

        OfflinePlayer activePlayer = mock(OfflinePlayer.class);
        when(activePlayer.getUniqueId()).thenReturn(UUID.randomUUID());
        when(activePlayer.getName()).thenReturn("alice");
        MailUser activeUser = new PlayerMailUser(activePlayer, activeKey, UserStatus.ACTIVE);

        OfflinePlayer disabledPlayer = mock(OfflinePlayer.class);
        when(disabledPlayer.getUniqueId()).thenReturn(UUID.randomUUID());
        when(disabledPlayer.getName()).thenReturn("bob");
        MailUser disabledUser = new PlayerMailUser(disabledPlayer, disabledKey, UserStatus.DISABLED);

        when(userStore.getUserByAddress(activeKey)).thenReturn(CompletableFuture.completedFuture(Optional.of(activeUser)));
        when(userStore.getUserByAddress(disabledKey)).thenReturn(CompletableFuture.completedFuture(Optional.of(disabledUser)));
        when(userStore.getUserByAddress(missingKey)).thenReturn(CompletableFuture.completedFuture(Optional.empty()));

        assertEquals(activeUser, new MailUserRef(activeKey).resolveRequired(store).join());
        assertTrue(new MailUserRef(disabledKey).resolve(store).join().isEmpty());

        CompletionException disabledEx = assertThrows(CompletionException.class,
                () -> new MailUserRef(disabledKey).resolveRequired(store).join());
        MailException disabledMailEx = assertInstanceOf(MailException.class, disabledEx.getCause());
        assertEquals(MailException.ErrorCode.USER_NOT_FOUND, disabledMailEx.errorCode());

        CompletionException missingEx = assertThrows(CompletionException.class,
                () -> new MailUserRef(missingKey).resolveRequired(store).join());
        MailException missingMailEx = assertInstanceOf(MailException.class, missingEx.getCause());
        assertEquals(MailException.ErrorCode.USER_NOT_FOUND, missingMailEx.errorCode());
    }

    @Test
    void mailTemplateRefResolvesByUuidWithSubjectFallbackAndHandlesErrors() {
        DataStore store = mock(DataStore.class);
        TemplateStore templateStore = mock(TemplateStore.class);
        when(store.id()).thenReturn("test");
        when(store.templates()).thenReturn(Optional.of(templateStore));

        UUID templateId = UUID.randomUUID();
        StoredMailTemplate stored = new StoredMailTemplate(
                templateId,
                "Welcome",
                "Hello!",
                List.of(),
                false,
                SystemMailUser.SYSTEM_USER,
                null,
                null,
                null,
                null,
                0.0,
                MailMetadata.empty());

        when(templateStore.getTemplate(templateId))
                .thenReturn(CompletableFuture.completedFuture(Optional.of(stored)));

        MailTemplateImpl byUuid = MailTemplateRef.of(templateId.toString())
                .resolveRequired(store, PaperAttachmentCodec.DEFAULT_MAPPER).join();
        assertEquals(templateId, byUuid.id());
        verify(templateStore, never()).getTemplateBySubject(templateId.toString(), true);

        // UUID miss falls back to case-insensitive subject lookup
        UUID otherUuid = UUID.randomUUID();
        when(templateStore.getTemplate(otherUuid))
                .thenReturn(CompletableFuture.completedFuture(Optional.empty()));
        when(templateStore.getTemplateBySubject(otherUuid.toString(), true))
                .thenReturn(CompletableFuture.completedFuture(Optional.of(stored)));

        MailTemplateImpl fallback = MailTemplateRef.of(otherUuid.toString())
                .resolveRequired(store, PaperAttachmentCodec.DEFAULT_MAPPER).join();
        assertEquals(templateId, fallback.id());

        // Missing template fails with TEMPLATE_NOT_FOUND
        when(templateStore.getTemplateBySubject("missing", true))
                .thenReturn(CompletableFuture.completedFuture(Optional.empty()));
        CompletionException notFoundEx = assertThrows(CompletionException.class,
                () -> MailTemplateRef.of("missing").resolveRequired(store, PaperAttachmentCodec.DEFAULT_MAPPER).join());
        MailException notFoundMailEx = assertInstanceOf(MailException.class, notFoundEx.getCause());
        assertEquals(MailException.ErrorCode.TEMPLATE_NOT_FOUND, notFoundMailEx.errorCode());

        // Unsupported templates store fails with UNSUPPORTED_OPERATION
        DataStore noTemplateStore = mock(DataStore.class);
        when(noTemplateStore.id()).thenReturn("proxy");
        when(noTemplateStore.templates()).thenReturn(Optional.empty());
        CompletionException unsupportedEx = assertThrows(CompletionException.class,
                () -> MailTemplateRef.of("Welcome").resolveRequired(noTemplateStore, PaperAttachmentCodec.DEFAULT_MAPPER).join());
        MailException unsupportedMailEx = assertInstanceOf(MailException.class, unsupportedEx.getCause());
        assertEquals(MailException.ErrorCode.UNSUPPORTED_OPERATION, unsupportedMailEx.errorCode());
    }
}
