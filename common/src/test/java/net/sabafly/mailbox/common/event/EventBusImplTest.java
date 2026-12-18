package net.sabafly.mailbox.common.event;

import net.sabafly.mailbox.api.event.CancellableEvent;
import net.sabafly.mailbox.api.event.EventPriority;
import net.sabafly.mailbox.api.event.EventSubscription;
import net.sabafly.mailbox.api.event.MailBoxEvent;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EventBusImplTest {

    private static class TestEvent implements MailBoxEvent {
    }

    private static final class ChildTestEvent extends TestEvent {
    }

    private static final class TestCancellableEvent implements CancellableEvent {
        private boolean cancelled;

        @Override
        public boolean isCancelled() {
            return cancelled;
        }

        @Override
        public void setCancelled(boolean cancelled) {
            this.cancelled = cancelled;
        }
    }

    @Test
    void listenersAreInvokedInPriorityOrder() {
        EventBusImpl bus = new EventBusImpl();
        List<String> order = new ArrayList<>();

        bus.subscribe(TestEvent.class, EventPriority.MONITOR, _ -> order.add("MONITOR"));
        bus.subscribe(TestEvent.class, EventPriority.LOWEST, _ -> order.add("LOWEST"));
        bus.subscribe(TestEvent.class, EventPriority.HIGH, _ -> order.add("HIGH"));
        bus.subscribe(TestEvent.class, _ -> order.add("NORMAL"));
        bus.subscribe(TestEvent.class, EventPriority.LOW, _ -> order.add("LOW"));
        bus.subscribe(TestEvent.class, EventPriority.HIGHEST, _ -> order.add("HIGHEST"));

        bus.post(new TestEvent());

        assertEquals(List.of("LOWEST", "LOW", "NORMAL", "HIGH", "HIGHEST", "MONITOR"), order);
    }

    @Test
    void cancellationPropagatesAcrossListeners() {
        EventBusImpl bus = new EventBusImpl();
        List<Boolean> seenCancelled = new ArrayList<>();

        bus.subscribe(TestCancellableEvent.class, EventPriority.LOW, event -> {
            seenCancelled.add(event.isCancelled());
            event.setCancelled(true);
        });
        bus.subscribe(TestCancellableEvent.class, EventPriority.HIGH, event -> {
            seenCancelled.add(event.isCancelled());
        });

        TestCancellableEvent event = bus.post(new TestCancellableEvent());

        assertTrue(event.isCancelled());
        assertEquals(List.of(false, true), seenCancelled);
    }

    @Test
    void supertypeListenersReceiveSubtypeEvents() {
        EventBusImpl bus = new EventBusImpl();
        AtomicInteger baseCount = new AtomicInteger();
        AtomicInteger childCount = new AtomicInteger();

        bus.subscribe(MailBoxEvent.class, _ -> baseCount.incrementAndGet());
        bus.subscribe(TestEvent.class, _ -> baseCount.incrementAndGet());
        bus.subscribe(ChildTestEvent.class, _ -> childCount.incrementAndGet());

        bus.post(new ChildTestEvent());

        assertEquals(2, baseCount.get());
        assertEquals(1, childCount.get());
    }

    @Test
    void unsubscribeStopsReceivingEvents() {
        EventBusImpl bus = new EventBusImpl();
        AtomicInteger count = new AtomicInteger();

        EventSubscription sub = bus.subscribe(TestEvent.class, _ -> count.incrementAndGet());
        assertTrue(sub.isActive());

        bus.post(new TestEvent());
        assertEquals(1, count.get());

        sub.unsubscribe();
        assertFalse(sub.isActive());

        bus.post(new TestEvent());
        assertEquals(1, count.get());
    }

    @Test
    void throwingListenerDoesNotPreventSubsequentListeners() {
        EventBusImpl bus = new EventBusImpl();
        AtomicInteger reached = new AtomicInteger();

        bus.subscribe(TestEvent.class, EventPriority.LOW, _ -> {
            throw new RuntimeException("boom");
        });
        bus.subscribe(TestEvent.class, EventPriority.HIGH, _ -> reached.incrementAndGet());

        bus.post(new TestEvent());

        assertEquals(1, reached.get());
    }

    @Test
    void concurrentSubscribeDoesNotDropExistingListenersDuringPost() throws Exception {
        EventBusImpl bus = new EventBusImpl();
        AtomicBoolean missed = new AtomicBoolean(false);
        bus.subscribe(TestCancellableEvent.class, EventPriority.LOW, event -> event.setCancelled(true));

        int iterations = 1_000;
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<?> writer = pool.submit(() -> {
                awaitQuietly(start);
                for (int i = 0; i < iterations; i++) {
                    EventSubscription sub = bus.subscribe(TestCancellableEvent.class, _ -> {});
                    sub.unsubscribe();
                }
            });
            Future<?> poster = pool.submit(() -> {
                awaitQuietly(start);
                for (int i = 0; i < iterations; i++) {
                    TestCancellableEvent event = bus.post(new TestCancellableEvent());
                    if (!event.isCancelled()) {
                        missed.set(true);
                    }
                }
            });
            start.countDown();
            writer.get();
            poster.get();
        }
        assertFalse(missed.get(), "Existing cancellable listener must never be skipped during concurrent subscribe/unsubscribe");
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        }
    }
}
