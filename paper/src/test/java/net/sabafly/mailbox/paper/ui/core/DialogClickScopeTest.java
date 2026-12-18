package net.sabafly.mailbox.paper.ui.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText;
import static org.junit.jupiter.api.Assertions.*;

class DialogClickScopeTest {

    @Test
    void executesOnlyFirstRegisteredClickAcrossScope() {
        List<Runnable> captured = new ArrayList<>();
        DialogClickScope scope = new DialogClickScope(runnable -> {
            captured.add(runnable);
            return ClickEvent.copyToClipboard("test");
        });

        AtomicInteger firstCalls = new AtomicInteger();
        AtomicInteger secondCalls = new AtomicInteger();
        scope.register(firstCalls::incrementAndGet);
        scope.register(secondCalls::incrementAndGet);

        assertEquals(2, captured.size());

        captured.get(0).run();
        captured.get(0).run();
        captured.get(1).run();

        assertEquals(1, firstCalls.get());
        assertEquals(0, secondCalls.get());
        assertTrue(scope.isInvalidated());
    }

    @Test
    void invalidatePreventsRegisteredCallbacksFromRunning() {
        List<Runnable> captured = new ArrayList<>();
        DialogClickScope scope = new DialogClickScope(runnable -> {
            captured.add(runnable);
            return ClickEvent.copyToClipboard("test");
        });

        AtomicInteger calls = new AtomicInteger();
        scope.register(calls::incrementAndGet);
        scope.invalidate();

        assertTrue(scope.isInvalidated());
        captured.getFirst().run();
        assertEquals(0, calls.get());
    }

    @Test
    void actionBadgeAppliesBracketsColorClickAndTooltip() {
        List<Runnable> captured = new ArrayList<>();
        DialogClickScope scope = new DialogClickScope(runnable -> {
            captured.add(runnable);
            return ClickEvent.copyToClipboard("badge");
        });

        AtomicInteger calls = new AtomicInteger();
        Component tooltip = Component.text("Click me");
        Component badge = scope.actionBadge(
                Component.text("Claim"),
                NamedTextColor.GREEN,
                tooltip,
                calls::incrementAndGet);

        assertEquals("[Claim]", plainText().serialize(badge));
        assertEquals(NamedTextColor.GREEN, badge.color());
        assertNotNull(badge.clickEvent());
        HoverEvent<?> hover = badge.hoverEvent();
        assertNotNull(hover);
        assertEquals(HoverEvent.Action.SHOW_TEXT, hover.action());

        captured.getFirst().run();
        assertEquals(1, calls.get());
    }

    @Test
    void tabBadgeHandlesActiveAndInactiveStates() {
        List<Runnable> captured = new ArrayList<>();
        DialogClickScope scope = new DialogClickScope(runnable -> {
            captured.add(runnable);
            return ClickEvent.copyToClipboard("tab");
        });

        Component tooltip = Component.text("Filter tooltip");
        Component activeTab = scope.tabBadge(Component.text("All"), true, tooltip, () -> fail("active tab should not run"));
        assertEquals("[All]", plainText().serialize(activeTab));
        assertNull(activeTab.clickEvent());
        assertNotNull(activeTab.hoverEvent());
        assertEquals(NamedTextColor.GOLD, activeTab.color());
        assertEquals(TextDecoration.State.TRUE, activeTab.children().getFirst().decoration(TextDecoration.BOLD));
        assertTrue(captured.isEmpty());

        AtomicInteger inactiveClicks = new AtomicInteger();
        Component inactiveTab = scope.tabBadge(Component.text("Unread"), false, tooltip, inactiveClicks::incrementAndGet);
        assertEquals("[Unread]", plainText().serialize(inactiveTab));
        assertEquals(NamedTextColor.GRAY, inactiveTab.color());
        assertNotNull(inactiveTab.clickEvent());
        assertEquals(1, captured.size());

        captured.getFirst().run();
        assertEquals(1, inactiveClicks.get());
    }

    @Test
    void tryConsumeSharesStateWithRegisteredInlineActions() {
        List<Runnable> captured = new ArrayList<>();
        DialogClickScope scope = new DialogClickScope(runnable -> {
            captured.add(runnable);
            return ClickEvent.copyToClipboard("claim");
        });

        AtomicInteger inlineCalls = new AtomicInteger();
        scope.actionBadge(Component.text("Claim"), NamedTextColor.GREEN, null, inlineCalls::incrementAndGet);

        // Consuming via tryConsume() (e.g. Claim All button) blocks inline badge click
        assertTrue(scope.tryConsume());
        assertFalse(scope.tryConsume());
        captured.getFirst().run();
        assertEquals(0, inlineCalls.get());
        assertTrue(scope.isInvalidated());

        // Clicking inline badge first blocks subsequent tryConsume()
        List<Runnable> captured2 = new ArrayList<>();
        DialogClickScope scope2 = new DialogClickScope(runnable -> {
            captured2.add(runnable);
            return ClickEvent.copyToClipboard("claim2");
        });
        AtomicInteger inlineCalls2 = new AtomicInteger();
        scope2.actionBadge(Component.text("Claim"), NamedTextColor.GREEN, null, inlineCalls2::incrementAndGet);

        captured2.getFirst().run();
        assertEquals(1, inlineCalls2.get());
        assertFalse(scope2.tryConsume());
    }
}
