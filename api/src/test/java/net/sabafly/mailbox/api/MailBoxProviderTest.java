package net.sabafly.mailbox.api;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.*;

class MailBoxProviderTest {

    @AfterEach
    void tearDown() {
        MailBoxProvider.unregister();
    }

    @Test
    void registerGetAndUnregisterWorkWithoutPlatformRuntime() {
        MailBoxProvider.unregister();
        assertTrue(MailBoxProvider.getOptional().isEmpty());
        assertThrows(IllegalStateException.class, MailBoxProvider::get);

        MailBoxAPI api1 = Mockito.mock(MailBoxAPI.class);
        MailBoxAPI api2 = Mockito.mock(MailBoxAPI.class);

        MailBoxProvider.register(api1);
        assertSame(api1, MailBoxProvider.get());
        assertEquals(api1, MailBoxProvider.getOptional().orElseThrow());

        // Conditional unregister with wrong instance leaves api1 intact
        MailBoxProvider.unregister(api2);
        assertSame(api1, MailBoxProvider.get());

        // Conditional unregister with matching instance clears registration
        MailBoxProvider.unregister(api1);
        assertTrue(MailBoxProvider.getOptional().isEmpty());
    }
}
