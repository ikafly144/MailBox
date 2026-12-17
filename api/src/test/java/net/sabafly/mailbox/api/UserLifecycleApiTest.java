package net.sabafly.mailbox.api;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.event.PlayerRegisterEvent;
import net.sabafly.mailbox.api.event.UserStatusChangeEvent;
import net.sabafly.mailbox.api.event.UserUnregisterEvent;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.UserStatus;
import net.sabafly.mailbox.api.service.PlayerRegistrationHandler;
import net.sabafly.mailbox.api.storage.DataStoreCapabilities;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class UserLifecycleApiTest {

    @Test
    void playerRegisterEventSupportsCancellationAndSources() {
        UUID id = UUID.randomUUID();
        Key address = Key.key("minecraft", "alice");
        PlayerRegisterEvent event = new PlayerRegisterEvent(id, "Alice", address, PlayerRegisterEvent.Source.AUTO_JOIN);

        assertEquals(id, event.playerId());
        assertEquals("Alice", event.name());
        assertEquals(address, event.address());
        assertEquals(PlayerRegisterEvent.Source.AUTO_JOIN, event.source());
        assertFalse(event.isCancelled());

        event.setCancelled(true);
        assertTrue(event.isCancelled());

        PlayerRegisterEvent apiEvent = new PlayerRegisterEvent(id, "Alice", address, PlayerRegisterEvent.Source.API);
        assertEquals(PlayerRegisterEvent.Source.API, apiEvent.source());
    }

    @Test
    void userStatusChangeAndUnregisterEventsSupportCancellation() {
        MailUser user = new DummyPlayerUser(UUID.randomUUID(), "Bob", UserStatus.ACTIVE);

        UserStatusChangeEvent statusEvent = new UserStatusChangeEvent(user, UserStatus.ACTIVE, UserStatus.DISABLED);
        assertEquals(user, statusEvent.user());
        assertEquals(UserStatus.ACTIVE, statusEvent.previousStatus());
        assertEquals(UserStatus.DISABLED, statusEvent.newStatus());
        assertFalse(statusEvent.isCancelled());
        statusEvent.setCancelled(true);
        assertTrue(statusEvent.isCancelled());

        UserUnregisterEvent unregisterEvent = new UserUnregisterEvent(user, true);
        assertEquals(user, unregisterEvent.user());
        assertTrue(unregisterEvent.force());
        assertFalse(unregisterEvent.isCancelled());
        unregisterEvent.setCancelled(true);
        assertTrue(unregisterEvent.isCancelled());
    }

    @Test
    void userDisabledExceptionAndDefaultUserStatus() {
        MailException ex = MailException.userDisabled("minecraft:alice");
        assertEquals(MailException.ErrorCode.USER_DISABLED, ex.errorCode());
        assertTrue(ex.getMessage().contains("minecraft:alice"));

        MailUser active = new DummyPlayerUser(UUID.randomUUID(), "Alice", UserStatus.ACTIVE);
        MailUser disabled = new DummyPlayerUser(UUID.randomUUID(), "Bob", UserStatus.DISABLED);
        assertTrue(active.isActive());
        assertFalse(disabled.isActive());
    }

    @Test
    void dataStoreCapabilitiesExposesEnumerationAndOfflineAccessFlags() {
        DataStoreCapabilities full = new DataStoreCapabilities(true, true, true, true, true, true, true);
        assertTrue(full.supportsGlobalUserEnumeration());
        assertTrue(full.supportsOfflineUserAccess());

        DataStoreCapabilities slave = new DataStoreCapabilities(false, false, false, false, true, false, false);
        assertFalse(slave.supportsGlobalUserEnumeration());
        assertFalse(slave.supportsOfflineUserAccess());
    }

    @Test
    void playerRegistrationHandlerDefaultPriorityIsZero() {
        PlayerRegistrationHandler handler = (id, name, onRegistered) -> true;
        assertEquals(0, handler.priority());
    }

    private record DummyPlayerUser(UUID id, String name, UserStatus status) implements PlayerUser {
        @Override
        public Key key() {
            return Key.key("minecraft", name.toLowerCase());
        }

        @Override
        public java.net.URI skinUrl() {
            return null;
        }
    }
}
