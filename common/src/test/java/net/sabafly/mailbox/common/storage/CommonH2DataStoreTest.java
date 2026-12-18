package net.sabafly.mailbox.common.storage;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.CodStatus;
import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.UserStatus;
import net.sabafly.mailbox.api.query.UserQuery;
import net.sabafly.mailbox.api.storage.StoredMail;
import net.sabafly.mailbox.common.model.SimplePlayerMailUser;
import net.sabafly.mailbox.common.service.UserLifecycleGuard;
import net.sabafly.mailbox.common.storage.h2.H2DataStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommonH2DataStoreTest {

    private H2DataStore dataStore;

    @BeforeEach
    void setUp() {
        String jdbcUrl = "jdbc:h2:mem:common_h2_" + UUID.randomUUID() + ";mode=MySQL;DB_CLOSE_DELAY=-1";
        dataStore = new H2DataStore(jdbcUrl, Runnable::run);
        dataStore.initialize().join();
    }

    @AfterEach
    void tearDown() {
        if (dataStore != null) {
            dataStore.close();
        }
    }

    @Test
    void crudUsersAndMailWithoutBukkit() {
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        SimplePlayerMailUser alice = new SimplePlayerMailUser(aliceId, Key.key("minecraft", "alice"), UserStatus.ACTIVE, "Alice");
        SimplePlayerMailUser bob = new SimplePlayerMailUser(bobId, Key.key("minecraft", "bob"), UserStatus.ACTIVE, "Bob");

        dataStore.users().createUser(alice).join();
        dataStore.users().createUser(bob).join();

        MailUser fetched = dataStore.users().getUser(aliceId).join().orElseThrow();
        assertTrue(fetched instanceof PlayerUser);
        assertEquals("Alice", fetched.name());

        List<MailUser> search = dataStore.users().queryUsers(UserQuery.builder().searchText("ali").build()).join();
        assertEquals(1, search.size());
        assertEquals(aliceId, search.getFirst().id());

        UUID mailId = UUID.randomUUID();
        StoredMail mail = new StoredMail(
                mailId,
                alice,
                bob,
                "Hello",
                "From mailbox-common",
                List.of(),
                false,
                LocalDateTime.now(),
                0.0,
                CodStatus.NONE,
                null,
                null,
                MailMetadata.empty());
        dataStore.mails().createMail(mail).join();

        StoredMail loaded = dataStore.mails().getMail(mailId).join().orElseThrow();
        assertEquals("Hello", loaded.subject());
        assertEquals(bobId, loaded.receiver().id());
    }

    @Test
    void userLifecycleGuardBlocksNewSendsAndDrainsInFlight() {
        UserLifecycleGuard guard = new UserLifecycleGuard();
        UUID sender = UUID.randomUUID();
        UUID receiver = UUID.randomUUID();

        guard.acquireSend(sender, receiver);
        UserLifecycleGuard.UnregisterTicket ticket = guard.beginUnregister(receiver);
        assertFalse(ticket.ready().isDone());

        assertThrows(MailException.class, () -> guard.acquireSend(sender, receiver));

        guard.releaseSend(sender, receiver);
        assertTrue(ticket.ready().isDone());
        guard.endUnregister(receiver, ticket.token());

        guard.acquireSend(sender, receiver);
        guard.releaseSend(sender, receiver);
    }
}
