package net.sabafly.mailbox.common.module;

import net.sabafly.mailbox.common.event.EventBusImpl;
import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.event.MailBoxEvent;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContainer;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModulePhase;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.module.ModuleSource;
import net.sabafly.mailbox.api.module.ModuleState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.StringReader;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import net.sabafly.mailbox.api.event.EventBus;
import net.sabafly.mailbox.api.extension.AttachmentHandler;
import net.sabafly.mailbox.api.extension.EconomyProvider;
import net.sabafly.mailbox.api.extension.NotificationChannel;
import net.sabafly.mailbox.api.extension.PlaceholderResolver;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModuleManagerImplTest {

    @TempDir
    Path tempDir;

    private record TestEvent(String value) implements MailBoxEvent {
    }

    private ModuleManagerImpl createManager(EventBusImpl eventBus) {
        MailBoxAPI mockApi = Mockito.mock(MailBoxAPI.class);
        return new ModuleManagerImpl(
                tempDir.resolve("modules"),
                tempDir.resolve("modules.yml"),
                "paper",
                () -> mockApi,
                eventBus,
                getClass().getClassLoader());
    }

    @Test
    void loadsAndEnablesInDependencyOrderAndShutsDownInReverse() {
        var eventBus = new EventBusImpl();
        var manager = createManager(eventBus);
        List<String> events = new ArrayList<>();

        manager.registerBuiltin(
                ModuleDescriptor.builder("c", "C", "1.0.0").depends(List.of("b")).build(),
                recordingModule("c", events));
        manager.registerBuiltin(
                ModuleDescriptor.builder("b", "B", "1.0.0").softDepends(List.of("a")).build(),
                recordingModule("b", events));
        manager.registerBuiltin(
                ModuleDescriptor.builder("a", "A", "1.0.0").build(),
                recordingModule("a", events));

        manager.loadAndEnableAll();

        assertEquals(
                List.of("load:a", "load:b", "load:c", "enable:a", "enable:b", "enable:c"),
                events);
        assertTrue(manager.isEnabled("a"));
        assertTrue(manager.isEnabled("b"));
        assertTrue(manager.isEnabled("c"));

        events.clear();
        manager.shutdown();
        assertEquals(List.of("disable:c", "disable:b", "disable:a"), events);
    }

    @Test
    void isolatesMissingAndCircularDependencies() {
        var eventBus = new EventBusImpl();
        var manager = createManager(eventBus);

        manager.registerBuiltin(
                ModuleDescriptor.builder("healthy", "Healthy", "1.0.0").build(),
                new MailBoxModule() {
                });
        manager.registerBuiltin(
                ModuleDescriptor.builder("missing-direct", "MissingDirect", "1.0.0")
                        .depends(List.of("nonexistent")).build(),
                new MailBoxModule() {
                });
        manager.registerBuiltin(
                ModuleDescriptor.builder("missing-transitive", "MissingTransitive", "1.0.0")
                        .depends(List.of("missing-direct")).build(),
                new MailBoxModule() {
                });
        manager.registerBuiltin(
                ModuleDescriptor.builder("cycle-a", "CycleA", "1.0.0")
                        .depends(List.of("cycle-b")).build(),
                new MailBoxModule() {
                });
        manager.registerBuiltin(
                ModuleDescriptor.builder("cycle-b", "CycleB", "1.0.0")
                        .depends(List.of("cycle-a")).build(),
                new MailBoxModule() {
                });

        manager.loadAndEnableAll();

        assertTrue(manager.isEnabled("healthy"));
        assertFailed(manager, "missing-direct");
        assertFailed(manager, "missing-transitive");
        assertFailed(manager, "cycle-a");
        assertFailed(manager, "cycle-b");
    }

    @Test
    void loadsExternalJarModulesAndSharesDependencyClasses() throws Exception {
        Path modulesDir = tempDir.resolve("modules");
        Files.createDirectories(modulesDir);

        Path libJar = buildModuleJar(
                "lib-mod",
                "example.lib.LibModule",
                """
                {
                  "id": "lib-mod",
                  "name": "Lib Module",
                  "version": "1.0.0",
                  "main": "example.lib.LibModule",
                  "platforms": ["paper"]
                }
                """,
                List.of(
                        new SourceFile("example/lib/LibHelper.java", """
                                package example.lib;
                                public final class LibHelper {
                                    public static String greeting() {
                                        return "hello-from-lib";
                                    }
                                }
                                """),
                        new SourceFile("example/lib/LibModule.java", """
                                package example.lib;
                                import net.sabafly.mailbox.api.module.MailBoxModule;
                                public final class LibModule implements MailBoxModule {
                                }
                                """)),
                List.of());

        buildModuleJar(
                "consumer-mod",
                "example.consumer.ConsumerModule",
                """
                {
                  "id": "consumer-mod",
                  "name": "Consumer Module",
                  "version": "1.0.0",
                  "main": "example.consumer.ConsumerModule",
                  "depends": ["lib-mod"],
                  "platforms": ["paper"]
                }
                """,
                List.of(
                        new SourceFile("example/consumer/ConsumerModule.java", """
                                package example.consumer;
                                import example.lib.LibHelper;
                                import net.sabafly.mailbox.api.module.MailBoxModule;
                                import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModulePhase;
                                import java.nio.charset.StandardCharsets;
                                import java.nio.file.Files;
                                public final class ConsumerModule implements MailBoxModule {
                                    @Override
                                    public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
                                        try {
                                            Files.createDirectories(context.dataDirectory());
                                            Files.writeString(
                                                    context.dataDirectory().resolve("out.txt"),
                                                    LibHelper.greeting() + ":" + context.platform(),
                                                    StandardCharsets.UTF_8);
                                        } catch (Exception e) {
                                            throw new RuntimeException(e);
                                        }
                                    }
                                }
                                """)),
                List.of(libJar));

        // Platform-incompatible JAR should be skipped cleanly
        buildModuleJar(
                "fabric-only",
                "example.fabric.FabricModule",
                """
                {
                  "id": "fabric-only",
                  "name": "Fabric Only",
                  "version": "1.0.0",
                  "main": "example.fabric.FabricModule",
                  "platforms": ["fabric"]
                }
                """,
                List.of(
                        new SourceFile("example/fabric/FabricModule.java", """
                                package example.fabric;
                                import net.sabafly.mailbox.api.module.MailBoxModule;
                                public final class FabricModule implements MailBoxModule {
                                }
                                """)),
                List.of());

        var eventBus = new EventBusImpl();
        var manager = createManager(eventBus);
        manager.loadAndEnableAll();

        try {
            assertTrue(manager.isEnabled("lib-mod"));
            assertTrue(manager.isEnabled("consumer-mod"));
            assertEquals(ModuleSource.JAR, manager.find("consumer-mod").orElseThrow().source());
            assertTrue(manager.find("fabric-only").isEmpty());

            Path marker = modulesDir.resolve("consumer-mod").resolve("out.txt");
            assertTrue(Files.exists(marker));
            assertEquals("hello-from-lib:paper", Files.readString(marker, StandardCharsets.UTF_8));
        } finally {
            manager.shutdown();
        }
    }

    @Test
    void scopedEventBusAutomaticallyUnsubscribesOnDisable() {
        var eventBus = new EventBusImpl();
        var manager = createManager(eventBus);
        AtomicInteger received = new AtomicInteger();

        manager.registerBuiltin(
                ModuleDescriptor.builder("listener-mod", "Listener", "1.0.0").build(),
                new MailBoxModule() {
                    @Override
                    public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
                        context.events().subscribe(TestEvent.class, e -> received.incrementAndGet());
                    }
                });

        manager.loadAndEnableAll();
        eventBus.post(new TestEvent("one"));
        assertEquals(1, received.get());

        assertTrue(manager.disable("listener-mod"));
        eventBus.post(new TestEvent("two"));
        assertEquals(1, received.get());

        assertTrue(manager.enable("listener-mod"));
        eventBus.post(new TestEvent("three"));
        assertEquals(2, received.get());
    }

    @Test
    void persistsDisabledStateAndEnforcesDependencyGuards() {
        var eventBus = new EventBusImpl();
        var manager = createManager(eventBus);
        ModuleDescriptor baseDesc = ModuleDescriptor.builder("base", "Base", "1.0.0").build();
        ModuleDescriptor extDesc = ModuleDescriptor.builder("ext", "Ext", "1.0.0")
                .depends(List.of("base")).build();

        manager.registerBuiltin(baseDesc, new MailBoxModule() {
        });
        manager.registerBuiltin(extDesc, new MailBoxModule() {
        });
        manager.loadAndEnableAll();

        // Cannot disable base while ext is enabled
        assertThrows(IllegalStateException.class, () -> manager.disable("base"));

        assertTrue(manager.disable("ext"));
        assertTrue(manager.disable("base"));
        assertFalse(manager.isEnabled("base"));
        assertFalse(manager.isEnabled("ext"));

        // New manager instance reads persisted modules.yml
        var reloadedManager = createManager(new EventBusImpl());
        reloadedManager.registerBuiltin(baseDesc, new MailBoxModule() {
        });
        reloadedManager.registerBuiltin(extDesc, new MailBoxModule() {
        });
        reloadedManager.loadAndEnableAll();

        assertEquals(ModuleState.DISABLED, reloadedManager.find("base").orElseThrow().state());
        assertEquals(ModuleState.DISABLED, reloadedManager.find("ext").orElseThrow().state());

        // Cannot enable ext while base is disabled
        assertThrows(IllegalStateException.class, () -> reloadedManager.enable("ext"));

        assertTrue(reloadedManager.enable("base"));
        assertTrue(reloadedManager.enable("ext"));
        assertTrue(reloadedManager.isEnabled("base"));
        assertTrue(reloadedManager.isEnabled("ext"));
    }

    @Test
    void supportsProgrammaticApiRegistrationAndReloadIsolation() {
        var eventBus = new EventBusImpl();
        var manager = createManager(eventBus);
        AtomicInteger reloadCount = new AtomicInteger();

        manager.loadAndEnableAll();

        assertThrows(IllegalArgumentException.class, () -> manager.register(
                ModuleDescriptor.builder("wrong-platform", "Wrong", "1.0.0")
                        .platforms(List.of("fabric")).build(),
                new MailBoxModule() {
                }));

        ModuleContainer failingReload = manager.register(
                ModuleDescriptor.builder("failing-reload", "FailingReload", "1.0.0").build(),
                new MailBoxModule() {
                    @Override
                    public void onReload() {
                        throw new RuntimeException("boom");
                    }
                });
        ModuleContainer okReload = manager.register(
                ModuleDescriptor.builder("ok-reload", "OkReload", "1.0.0").build(),
                new MailBoxModule() {
                    @Override
                    public void onReload() {
                        reloadCount.incrementAndGet();
                    }
                });

        assertEquals(ModuleSource.API, failingReload.source());
        assertEquals(ModuleState.ENABLED, failingReload.state());
        assertEquals(ModuleState.ENABLED, okReload.state());

        manager.reloadAll();
        assertEquals(1, reloadCount.get());

        manager.disable("ok-reload");
        manager.reloadAll();
        assertEquals(1, reloadCount.get());
    }

    @Test
    void allowsSoftDependencyCyclesAndDistinguishesHardCycleMembersFromDownstream() {
        var eventBus = new EventBusImpl();
        var manager = createManager(eventBus);
        List<String> order = new ArrayList<>();

        // Soft-only cycle: soft-a <-> soft-b should BOTH load and enable
        manager.registerBuiltin(
                ModuleDescriptor.builder("soft-a", "SoftA", "1.0.0").softDepends(List.of("soft-b")).build(),
                recordingModule("soft-a", order));
        manager.registerBuiltin(
                ModuleDescriptor.builder("soft-b", "SoftB", "1.0.0").softDepends(List.of("soft-a")).build(),
                recordingModule("soft-b", order));

        // Non-cyclic soft dependency order is still honored
        manager.registerBuiltin(
                ModuleDescriptor.builder("soft-after", "SoftAfter", "1.0.0").softDepends(List.of("soft-before")).build(),
                recordingModule("soft-after", order));
        manager.registerBuiltin(
                ModuleDescriptor.builder("soft-before", "SoftBefore", "1.0.0").build(),
                recordingModule("soft-before", order));

        // Hard cycle hard-a <-> hard-b, plus downstream hard-downstream -> hard-a
        manager.registerBuiltin(
                ModuleDescriptor.builder("hard-a", "HardA", "1.0.0").depends(List.of("hard-b")).build(),
                new MailBoxModule() {
                });
        manager.registerBuiltin(
                ModuleDescriptor.builder("hard-b", "HardB", "1.0.0").depends(List.of("hard-a")).build(),
                new MailBoxModule() {
                });
        manager.registerBuiltin(
                ModuleDescriptor.builder("hard-downstream", "HardDownstream", "1.0.0").depends(List.of("hard-a")).build(),
                new MailBoxModule() {
                });

        manager.loadAndEnableAll();

        assertTrue(manager.isEnabled("soft-a"));
        assertTrue(manager.isEnabled("soft-b"));
        assertTrue(manager.isEnabled("soft-before"));
        assertTrue(manager.isEnabled("soft-after"));
        assertTrue(order.indexOf("load:soft-before") < order.indexOf("load:soft-after"));

        assertFailed(manager, "hard-a");
        assertFailed(manager, "hard-b");
        assertFailed(manager, "hard-downstream");
        assertTrue(manager.find("hard-a").orElseThrow().failureCause().getMessage().contains("Circular dependency"));
        assertTrue(manager.find("hard-b").orElseThrow().failureCause().getMessage().contains("Circular dependency"));
        String downstreamMsg = manager.find("hard-downstream").orElseThrow().failureCause().getMessage();
        assertFalse(downstreamMsg.contains("Circular dependency"));
        assertTrue(downstreamMsg.contains("hard-a"));
    }

    @Test
    void enforcesOnLoadDependencyAndCleansUpSubscriptionsOnFailureOrSkip() {
        var eventBus = new EventBusImpl();
        var manager = createManager(eventBus);
        AtomicInteger failedLoadEvents = new AtomicInteger();
        AtomicBoolean dependentOnLoadCalled = new AtomicBoolean();
        AtomicInteger disabledLoadEvents = new AtomicInteger();

        // Pre-disable "pre-disabled" via config store
        new ModuleConfigStore(tempDir.resolve("modules.yml")).setDisabled("pre-disabled", true);
        manager = createManager(eventBus);

        manager.registerBuiltin(
                ModuleDescriptor.builder("failing-load", "FailingLoad", "1.0.0").build(),
                new MailBoxModule() {
                    @Override
                    public void onLoad(ModuleContext<ModulePhase.Runtime> context) {
                        context.events().subscribe(TestEvent.class, e -> failedLoadEvents.incrementAndGet());
                        throw new RuntimeException("load boom");
                    }
                });
        manager.registerBuiltin(
                ModuleDescriptor.builder("depends-on-failed", "DependsOnFailed", "1.0.0")
                        .depends(List.of("failing-load")).build(),
                new MailBoxModule() {
                    @Override
                    public void onLoad(ModuleContext<ModulePhase.Runtime> context) {
                        dependentOnLoadCalled.set(true);
                    }
                });
        manager.registerBuiltin(
                ModuleDescriptor.builder("pre-disabled", "PreDisabled", "1.0.0").build(),
                new MailBoxModule() {
                    @Override
                    public void onLoad(ModuleContext<ModulePhase.Runtime> context) {
                        context.events().subscribe(TestEvent.class, e -> disabledLoadEvents.incrementAndGet());
                    }
                });

        manager.loadAndEnableAll();

        assertFailed(manager, "failing-load");
        assertFailed(manager, "depends-on-failed");
        assertFalse(dependentOnLoadCalled.get());
        assertEquals(ModuleState.DISABLED, manager.find("pre-disabled").orElseThrow().state());

        // Subscriptions registered in failed or skipped onLoad must have been cleaned up
        eventBus.post(new TestEvent("ping"));
        assertEquals(0, failedLoadEvents.get());
        assertEquals(0, disabledLoadEvents.get());

        // Cannot manually enable a module whose onLoad failed
        ModuleManagerImpl finalManager = manager;
        assertThrows(IllegalStateException.class, () -> finalManager.enable("failing-load"));
    }

    @Test
    void closesOldScopedEventBusAndCreatesFreshScopeOnReEnable() {
        var eventBus = new EventBusImpl();
        var manager = createManager(eventBus);
        AtomicReference<EventBus> capturedFirstScope = new AtomicReference<>();
        AtomicInteger received = new AtomicInteger();

        manager.registerBuiltin(
                ModuleDescriptor.builder("scoped-mod", "Scoped", "1.0.0").build(),
                new MailBoxModule() {
                    @Override
                    public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
                        if (capturedFirstScope.get() == null) {
                            capturedFirstScope.set(context.events());
                        }
                        context.events().subscribe(TestEvent.class, e -> received.incrementAndGet());
                    }
                });

        manager.loadAndEnableAll();
        assertTrue(manager.disable("scoped-mod"));

        // Old scope rejects late registrations
        assertThrows(IllegalStateException.class,
                () -> capturedFirstScope.get().subscribe(TestEvent.class, e -> received.incrementAndGet()));

        // Re-enabling gets a fresh scope and receives events cleanly
        assertTrue(manager.enable("scoped-mod"));
        eventBus.post(new TestEvent("after-reenable"));
        assertEquals(1, received.get());

        // Old scope is still closed
        assertThrows(IllegalStateException.class,
                () -> capturedFirstScope.get().subscribe(TestEvent.class, e -> received.incrementAndGet()));
    }

    @Test
    void apiRegisterWaitsForMissingDependencyAndLoadsWhenDependencyArrives() {
        var eventBus = new EventBusImpl();
        var manager = createManager(eventBus);
        manager.loadAndEnableAll();

        List<String> events = new ArrayList<>();
        ModuleContainer consumer = manager.register(
                ModuleDescriptor.builder("api-consumer", "ApiConsumer", "1.0.0")
                        .depends(List.of("api-provider")).build(),
                recordingModule("api-consumer", events));

        assertEquals(ModuleState.DISCOVERED, consumer.state());
        assertTrue(events.isEmpty());

        ModuleContainer provider = manager.register(
                ModuleDescriptor.builder("api-provider", "ApiProvider", "1.0.0").build(),
                recordingModule("api-provider", events));

        assertEquals(ModuleState.ENABLED, provider.state());
        assertEquals(ModuleState.ENABLED, consumer.state());
        assertEquals(
                List.of("load:api-provider", "enable:api-provider", "load:api-consumer", "enable:api-consumer"),
                events);
    }

    @Test
    void preventsReentrantDependentEnableDuringDisableAndHandlesReloadAndShutdownSafely() {
        var eventBus = new EventBusImpl();
        var manager = createManager(eventBus);
        AtomicReference<Throwable> reentrantEnableError = new AtomicReference<>();
        AtomicInteger bReloadCount = new AtomicInteger();

        manager.registerBuiltin(
                ModuleDescriptor.builder("mod-a", "A", "1.0.0").build(),
                new MailBoxModule() {
                    private ModuleContext<ModulePhase.Runtime> ctx;

                    @Override
                    public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
                        this.ctx = context;
                    }

                    @Override
                    public void onReload() {
                        // Disable independent mod-b during reloadAll
                        ctx.modules().disable("mod-b");
                    }

                    @Override
                    public void onDisable() {
                        // Try to reentrantly enable mod-dep which depends on mod-a
                        try {
                            ctx.modules().enable("mod-dep");
                        } catch (Throwable t) {
                            reentrantEnableError.set(t);
                        }
                    }
                });
        manager.registerBuiltin(
                ModuleDescriptor.builder("mod-b", "B", "1.0.0").build(),
                new MailBoxModule() {
                    @Override
                    public void onReload() {
                        bReloadCount.incrementAndGet();
                    }
                });
        manager.registerBuiltin(
                ModuleDescriptor.builder("mod-dep", "Dep", "1.0.0").depends(List.of("mod-a")).build(),
                new MailBoxModule() {
                });

        manager.loadAndEnableAll();
        // Disable mod-dep first so mod-a can be disabled
        assertTrue(manager.disable("mod-dep"));

        // reloadAll: mod-a disables mod-b; mod-b's onReload must NOT run
        manager.reloadAll();
        assertEquals(0, bReloadCount.get());
        assertFalse(manager.isEnabled("mod-b"));

        // Re-enable mod-b and test shutdown where mod-b's disable disables mod-a (no IOOBE)
        assertTrue(manager.disable("mod-a"));
        assertNotNull(reentrantEnableError.get());
        assertFalse(manager.isEnabled("mod-dep"));
    }

    @Test
    void shutdownHandlesMutatingDisableAndRejectsNewOperations() {
        var eventBus = new EventBusImpl();
        var manager = createManager(eventBus);

        manager.registerBuiltin(
                ModuleDescriptor.builder("first", "First", "1.0.0").build(),
                new MailBoxModule() {
                });
        manager.registerBuiltin(
                ModuleDescriptor.builder("second", "Second", "1.0.0").build(),
                new MailBoxModule() {
                    private ModuleContext<ModulePhase.Runtime> ctx;

                    @Override
                    public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
                        this.ctx = context;
                    }

                    @Override
                    public void onDisable() {
                        if (ctx.modules().isEnabled("first")) {
                            ctx.modules().disable("first");
                        }
                    }
                });

        manager.loadAndEnableAll();
        manager.shutdown();

        assertFalse(manager.isEnabled("first"));
        assertFalse(manager.isEnabled("second"));
        assertThrows(IllegalStateException.class, () -> manager.enable("first"));
        assertThrows(IllegalStateException.class, () -> manager.register(
                ModuleDescriptor.builder("late", "Late", "1.0.0").build(),
                new MailBoxModule() {
                }));
    }

    @Test
    void manualEnableFailureThrowsAndPreservesDisabledConfigAndAllowsRetry() {
        var eventBus = new EventBusImpl();
        var manager = createManager(eventBus);
        AtomicBoolean shouldFail = new AtomicBoolean(true);

        manager.registerBuiltin(
                ModuleDescriptor.builder("flaky", "Flaky", "1.0.0").build(),
                new MailBoxModule() {
                    @Override
                    public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
                        if (shouldFail.get()) {
                            throw new RuntimeException("temporary failure");
                        }
                    }
                });

        manager.loadAndEnableAll();
        assertFailed(manager, "flaky");
        // Mark disabled in config first
        manager.disable("flaky");

        // Manual enable fails -> throws IllegalStateException and keeps disabled in modules.yml
        assertThrows(IllegalStateException.class, () -> manager.enable("flaky"));
        var storeCheck = new ModuleConfigStore(tempDir.resolve("modules.yml"));
        assertTrue(storeCheck.isDisabled("flaky"));

        // Retry after resolving issue succeeds (onLoad succeeded earlier)
        shouldFail.set(false);
        assertTrue(manager.enable("flaky"));
        assertTrue(manager.isEnabled("flaky"));
        assertFalse(new ModuleConfigStore(tempDir.resolve("modules.yml")).isDisabled("flaky"));
    }

    @Test
    void configStoreFailurePropagatesAndRetriesOnNextSameOperation() throws Exception {
        // Place a directory where modules.yml would be so saving fails with IOException
        Path blockingDir = tempDir.resolve("blocked-modules.yml");
        Files.createDirectories(blockingDir);

        var eventBus = new EventBusImpl();
        MailBoxAPI mockApi = Mockito.mock(MailBoxAPI.class);
        var manager = new ModuleManagerImpl(
                tempDir.resolve("modules"),
                blockingDir,
                "paper",
                () -> mockApi,
                eventBus,
                getClass().getClassLoader());

        manager.registerBuiltin(
                ModuleDescriptor.builder("persist-test", "PersistTest", "1.0.0").build(),
                new MailBoxModule() {
                });
        manager.loadAndEnableAll();

        // First disable fails to persist
        assertThrows(IllegalStateException.class, () -> manager.disable("persist-test"));

        // Recover path and retry the same disable call -> must persist now
        Files.delete(blockingDir);
        assertFalse(manager.disable("persist-test"));
        assertTrue(new ModuleConfigStore(blockingDir).isDisabled("persist-test"));
    }

    @Test
    void manifestParserRejectsBlankPlatformEntries() {
        String blankPlatform = """
                {
                  "id": "bad-plat",
                  "version": "1.0.0",
                  "main": "example.Main",
                  "platforms": [" "]
                }
                """;
        assertThrows(IllegalArgumentException.class,
                () -> ModuleManifestParser.parse(new StringReader(blankPlatform), true));

        String emptyPlatforms = """
                {
                  "id": "all-plat",
                  "version": "1.0.0",
                  "main": "example.Main",
                  "platforms": []
                }
                """;
        ModuleDescriptor desc = ModuleManifestParser.parse(new StringReader(emptyPlatforms), true);
        assertTrue(desc.supportsPlatform("paper"));
        assertTrue(desc.supportsPlatform("fabric"));
    }

    @Test
    void platformInitRunsBeforeStage1AndStage2AndExposesPlatformExtension() {
        List<String> events = new ArrayList<>();
        record FakePlatformExt(String tag) {
        }

        ModuleManagerImpl manager = createManager(new EventBusImpl());
        manager.registerPlatformExtension(FakePlatformExt.class, new FakePlatformExt("paper-bootstrap"));

        manager.registerBuiltin(
                ModuleDescriptor.builder("store-mod", "Store Mod", "1.0.0").storageProvider(true).build(),
                new MailBoxModule() {
                    @Override
                    public void onPlatformInit(ModuleContext<ModulePhase.Platform> context) {
                        String tag = context.phase().extension(FakePlatformExt.class)
                                .map(FakePlatformExt::tag).orElse("missing");
                        events.add("platform:store-mod:" + tag);
                    }

                    @Override
                    public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> context) {
                        String tag = context.phase().extension(FakePlatformExt.class)
                                .map(FakePlatformExt::tag).orElse("missing");
                        events.add("bootstrap:store-mod:" + tag);
                    }
                });

        manager.registerBuiltin(
                ModuleDescriptor.builder("rt-mod", "Runtime Mod", "1.0.0").build(),
                new MailBoxModule() {
                    @Override
                    public void onPlatformInit(ModuleContext<ModulePhase.Platform> context) {
                        String tag = context.phase().extension(FakePlatformExt.class)
                                .map(FakePlatformExt::tag).orElse("missing");
                        events.add("platform:rt-mod:" + tag);
                    }

                    @Override
                    public void onLoad(ModuleContext<ModulePhase.Runtime> context) {
                        events.add("load:rt-mod");
                    }

                    @Override
                    public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
                        String tag = context.phase().extension(FakePlatformExt.class)
                                .map(FakePlatformExt::tag).orElse("missing");
                        events.add("enable:rt-mod:" + tag);
                    }
                });

        manager.runPlatformInit();
        // Calling runPlatformInit() again must be idempotent
        manager.runPlatformInit();
        assertEquals(ModuleState.DISCOVERED, manager.find("store-mod").orElseThrow().state());
        assertEquals(ModuleState.DISCOVERED, manager.find("rt-mod").orElseThrow().state());

        manager.loadAndEnableStorageModules();
        assertEquals(ModuleState.ENABLED, manager.find("store-mod").orElseThrow().state());
        assertEquals(ModuleState.DISCOVERED, manager.find("rt-mod").orElseThrow().state());

        manager.loadAndEnableRemainingModules();
        assertEquals(ModuleState.ENABLED, manager.find("rt-mod").orElseThrow().state());

        assertEquals(List.of(
                "platform:store-mod:paper-bootstrap",
                "platform:rt-mod:paper-bootstrap",
                "bootstrap:store-mod:paper-bootstrap",
                "load:rt-mod",
                "enable:rt-mod:paper-bootstrap"), events);
    }

    @Test
    void platformInitSkipsDisabledModulesAndIsolatesFailures() throws IOException {
        new ModuleConfigStore(tempDir.resolve("modules.yml")).setDisabled("disabled-mod", true);

        List<String> events = new ArrayList<>();
        ModuleManagerImpl manager = createManager(new EventBusImpl());

        manager.registerBuiltin(
                ModuleDescriptor.builder("disabled-mod", "Disabled Mod", "1.0.0").build(),
                new MailBoxModule() {
                    @Override
                    public void onPlatformInit(ModuleContext<ModulePhase.Platform> context) {
                        events.add("platform:disabled-mod");
                    }
                });

        manager.registerBuiltin(
                ModuleDescriptor.builder("failing-mod", "Failing Mod", "1.0.0").build(),
                new MailBoxModule() {
                    @Override
                    public void onPlatformInit(ModuleContext<ModulePhase.Platform> context) {
                        throw new IllegalStateException("boom in platform init");
                    }
                });

        manager.registerBuiltin(
                ModuleDescriptor.builder("healthy-mod", "Healthy Mod", "1.0.0").build(),
                new MailBoxModule() {
                    @Override
                    public void onPlatformInit(ModuleContext<ModulePhase.Platform> context) {
                        events.add("platform:healthy-mod");
                    }

                    @Override
                    public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
                        events.add("enable:healthy-mod");
                    }
                });

        manager.runPlatformInit();
        assertFailed(manager, "failing-mod");

        manager.loadAndEnableAll();
        assertEquals(ModuleState.DISABLED, manager.find("disabled-mod").orElseThrow().state());
        assertEquals(ModuleState.FAILED, manager.find("failing-mod").orElseThrow().state());
        assertEquals(ModuleState.ENABLED, manager.find("healthy-mod").orElseThrow().state());
        assertEquals(List.of("platform:healthy-mod", "enable:healthy-mod"), events);
    }

    @Test
    void runtimeExtensionRegistrationsAreAutomaticallyCleanedUpOnDisable() {
        List<String> log = new ArrayList<>();
        ModuleManagerImpl manager = createManager(new EventBusImpl());
        manager.setRuntimeExtensionRegistrar(new RuntimeExtensionRegistrar() {
            @Override
            public AutoCloseable registerEconomyProvider(EconomyProvider provider) {
                log.add("reg:econ");
                return () -> log.add("unreg:econ");
            }

            @Override
            public AutoCloseable registerPlaceholderResolver(PlaceholderResolver resolver) {
                log.add("reg:placeholder");
                return () -> log.add("unreg:placeholder");
            }

            @Override
            public AutoCloseable registerNotificationChannel(NotificationChannel channel) {
                log.add("reg:notify");
                return () -> log.add("unreg:notify");
            }

            @Override
            public AutoCloseable registerAttachmentHandler(AttachmentHandler handler) {
                log.add("reg:attach");
                return () -> log.add("unreg:attach");
            }
        });

        EconomyProvider econ = Mockito.mock(EconomyProvider.class);
        PlaceholderResolver placeholder = Mockito.mock(PlaceholderResolver.class);
        NotificationChannel channel = Mockito.mock(NotificationChannel.class);
        AttachmentHandler attachment = Mockito.mock(AttachmentHandler.class);

        manager.registerBuiltin(
                ModuleDescriptor.builder("ext-mod", "Ext Mod", "1.0.0").build(),
                new MailBoxModule() {
                    @Override
                    public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
                        context.phase().registerEconomyProvider(econ);
                        context.phase().registerPlaceholderResolver(placeholder);
                        context.phase().registerNotificationChannel(channel);
                        context.phase().registerAttachmentHandler(attachment);
                    }
                });

        manager.loadAndEnableAll();
        assertTrue(manager.isEnabled("ext-mod"));
        assertEquals(List.of("reg:econ", "reg:placeholder", "reg:notify", "reg:attach"), log);

        assertTrue(manager.disable("ext-mod"));
        assertEquals(List.of(
                "reg:econ", "reg:placeholder", "reg:notify", "reg:attach",
                "unreg:attach", "unreg:notify", "unreg:placeholder", "unreg:econ"), log);
    }

    private static void assertFailed(ModuleManagerImpl manager, String id) {
        ModuleContainer container = manager.find(id).orElseThrow();
        assertEquals(ModuleState.FAILED, container.state());
        assertNotNull(container.failureCause());
    }

    private static MailBoxModule recordingModule(String id, List<String> events) {
        return new MailBoxModule() {
            @Override
            public void onLoad(ModuleContext<ModulePhase.Runtime> context) {
                events.add("load:" + id);
            }

            @Override
            public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
                events.add("enable:" + id);
            }

            @Override
            public void onDisable() {
                events.add("disable:" + id);
            }
        };
    }

    private record SourceFile(String relativePath, String content) {
    }

    private Path buildModuleJar(
            String jarName,
            String mainClass,
            String manifestJson,
            List<SourceFile> sources,
            List<Path> extraClasspath) throws IOException {
        Path workDir = tempDir.resolve("build-" + jarName);
        Path srcDir = workDir.resolve("src");
        Path classesDir = workDir.resolve("classes");
        Files.createDirectories(srcDir);
        Files.createDirectories(classesDir);

        List<String> sourcePaths = new ArrayList<>();
        for (SourceFile sf : sources) {
            Path file = srcDir.resolve(sf.relativePath());
            Files.createDirectories(file.getParent());
            Files.writeString(file, sf.content(), StandardCharsets.UTF_8);
            sourcePaths.add(file.toString());
        }

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler, "JDK JavaCompiler is required to run dynamic JAR tests");

        StringBuilder cp = new StringBuilder(System.getProperty("java.class.path"));
        for (Path extra : extraClasspath) {
            cp.append(java.io.File.pathSeparator).append(extra.toAbsolutePath());
        }

        List<String> args = new ArrayList<>();
        args.add("-classpath");
        args.add(cp.toString());
        args.add("-d");
        args.add(classesDir.toString());
        args.addAll(sourcePaths);

        int result = compiler.run(null, null, null, args.toArray(String[]::new));
        assertEquals(0, result, "Failed to compile test module " + mainClass);

        Path jarPath = tempDir.resolve("modules").resolve(jarName + ".jar");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(jarPath))) {
            jos.putNextEntry(new JarEntry("mailbox-module.json"));
            jos.write(manifestJson.getBytes(StandardCharsets.UTF_8));
            jos.closeEntry();

            try (var stream = Files.walk(classesDir)) {
                for (Path p : stream.filter(Files::isRegularFile).toList()) {
                    String entryName = classesDir.relativize(p).toString().replace('\\', '/');
                    jos.putNextEntry(new JarEntry(entryName));
                    jos.write(Files.readAllBytes(p));
                    jos.closeEntry();
                }
            }
        }
        return jarPath;
    }

    @Test
    void requiredModuleCannotBeDisabledAndIgnoresDisabledConfig() throws IOException {
        new ModuleConfigStore(tempDir.resolve("modules.yml")).setDisabled("core-req", true);
        ModuleManagerImpl manager = createManager(new EventBusImpl());
        AtomicBoolean platformRan = new AtomicBoolean(false);
        manager.registerBuiltin(
                ModuleDescriptor.builder("core-req", "Core Required", "1.0.0").required(true).build(),
                new MailBoxModule() {
                    @Override
                    public void onPlatformInit(ModuleContext<ModulePhase.Platform> context) {
                        platformRan.set(true);
                    }
                });

        manager.runPlatformInit();
        manager.loadAndEnableAll();

        assertTrue(platformRan.get());
        assertTrue(manager.isEnabled("core-req"));
        assertThrows(IllegalStateException.class, () -> manager.disable("core-req"));
        assertTrue(manager.isEnabled("core-req"));
    }

    @Test
    void restartRequiredModuleUpdatesConfigWithoutChangingCurrentState() throws IOException {
        ModuleManagerImpl manager = createManager(new EventBusImpl());
        manager.registerBuiltin(
                ModuleDescriptor.builder("boot-fixed", "Boot Fixed", "1.0.0").restartRequired(true).build(),
                new MailBoxModule() {});

        manager.runPlatformInit();
        manager.loadAndEnableAll();
        assertTrue(manager.isEnabled("boot-fixed"));

        // Disabling schedules next restart but keeps current ENABLED state
        assertTrue(manager.disable("boot-fixed"));
        assertTrue(manager.isEnabled("boot-fixed"));
        assertFalse(manager.disable("boot-fixed"));
        assertTrue(Files.readString(tempDir.resolve("modules.yml")).contains("boot-fixed"));

        // Re-enabling clears the scheduled disable
        assertTrue(manager.enable("boot-fixed"));
        assertTrue(manager.isEnabled("boot-fixed"));
        assertFalse(manager.enable("boot-fixed"));
    }

    @Test
    void platformInitPreservesEventSubscriptionsUntilDisableAndClosesOnFailure() {
        EventBusImpl bus = new EventBusImpl();
        ModuleManagerImpl manager = createManager(bus);
        AtomicInteger okCount = new AtomicInteger();
        AtomicInteger failCount = new AtomicInteger();

        manager.registerBuiltin(
                ModuleDescriptor.builder("plat-ok", "Plat OK", "1.0.0").build(),
                new MailBoxModule() {
                    @Override
                    public void onPlatformInit(ModuleContext<ModulePhase.Platform> context) {
                        context.events().subscribe(TestEvent.class, _ -> okCount.incrementAndGet());
                    }
                });
        manager.registerBuiltin(
                ModuleDescriptor.builder("plat-fail", "Plat Fail", "1.0.0").build(),
                new MailBoxModule() {
                    @Override
                    public void onPlatformInit(ModuleContext<ModulePhase.Platform> context) {
                        context.events().subscribe(TestEvent.class, _ -> failCount.incrementAndGet());
                        throw new RuntimeException("boom");
                    }
                });

        manager.runPlatformInit();
        manager.loadAndEnableAll();

        bus.post(new TestEvent("one"));
        assertEquals(1, okCount.get());
        assertEquals(0, failCount.get());

        manager.disable("plat-ok");
        bus.post(new TestEvent("two"));
        assertEquals(1, okCount.get());
    }

    @Test
    void platformInitFailsMissingAndCyclicHardDependenciesWithoutRunningHooks() {
        ModuleManagerImpl manager = createManager(new EventBusImpl());
        manager.reserveBuiltinIds(List.of("later-builtin"));

        AtomicBoolean missingRan = new AtomicBoolean(false);
        AtomicBoolean cycleARan = new AtomicBoolean(false);
        AtomicBoolean cycleBRan = new AtomicBoolean(false);
        AtomicBoolean reservedDepRan = new AtomicBoolean(false);
        AtomicBoolean independentRan = new AtomicBoolean(false);

        manager.registerBuiltin(
                ModuleDescriptor.builder("missing-dep", "Missing", "1.0.0").depend("nonexistent").build(),
                new MailBoxModule() {
                    @Override public void onPlatformInit(ModuleContext<ModulePhase.Platform> context) { missingRan.set(true); }
                });
        manager.registerBuiltin(
                ModuleDescriptor.builder("cyc-a", "Cycle A", "1.0.0").depend("cyc-b").build(),
                new MailBoxModule() {
                    @Override public void onPlatformInit(ModuleContext<ModulePhase.Platform> context) { cycleARan.set(true); }
                });
        manager.registerBuiltin(
                ModuleDescriptor.builder("cyc-b", "Cycle B", "1.0.0").depend("cyc-a").build(),
                new MailBoxModule() {
                    @Override public void onPlatformInit(ModuleContext<ModulePhase.Platform> context) { cycleBRan.set(true); }
                });
        manager.registerBuiltin(
                ModuleDescriptor.builder("uses-reserved", "Uses Reserved", "1.0.0").depend("later-builtin").build(),
                new MailBoxModule() {
                    @Override public void onPlatformInit(ModuleContext<ModulePhase.Platform> context) { reservedDepRan.set(true); }
                });
        manager.registerBuiltin(
                ModuleDescriptor.builder("independent", "Independent", "1.0.0").build(),
                new MailBoxModule() {
                    @Override public void onPlatformInit(ModuleContext<ModulePhase.Platform> context) { independentRan.set(true); }
                });

        manager.runPlatformInit();

        assertFalse(missingRan.get());
        assertFalse(cycleARan.get());
        assertFalse(cycleBRan.get());
        assertEquals(ModuleState.FAILED, manager.find("missing-dep").orElseThrow().state());
        assertEquals(ModuleState.FAILED, manager.find("cyc-a").orElseThrow().state());
        assertEquals(ModuleState.FAILED, manager.find("cyc-b").orElseThrow().state());
        assertTrue(reservedDepRan.get());
        assertTrue(independentRan.get());
    }

    @Test
    void platformInitPreparesClassLoaderForDisabledSoftDependency() throws IOException {
        Path modulesDir = tempDir.resolve("modules");
        Files.createDirectories(modulesDir);
        new ModuleConfigStore(tempDir.resolve("modules.yml")).setDisabled("soft-lib", true);

        Path libJar = buildModuleJar(
                "soft-lib",
                "com.example.softlib.SoftLibModule",
                """
                {
                  "id": "soft-lib",
                  "name": "Soft Lib",
                  "version": "1.0.0",
                  "main": "com.example.softlib.SoftLibModule"
                }
                """,
                List.of(
                        new SourceFile("com/example/softlib/LibHelper.java",
                                "package com.example.softlib; public class LibHelper { public static String hello() { return \"ok\"; } }"),
                        new SourceFile("com/example/softlib/SoftLibModule.java",
                                "package com.example.softlib; import net.sabafly.mailbox.api.module.*; "
                                        + "public class SoftLibModule implements MailBoxModule { "
                                        + "  @Override public void onPlatformInit(ModuleContext<ModulePhase.Platform> c) { throw new AssertionError(\"should not run\"); } "
                                        + "}")),
                List.of());

        buildModuleJar(
                "soft-consumer",
                "com.example.consumer.ConsumerModule",
                """
                {
                  "id": "soft-consumer",
                  "name": "Soft Consumer",
                  "version": "1.0.0",
                  "main": "com.example.consumer.ConsumerModule",
                  "softDepends": ["soft-lib"]
                }
                """,
                List.of(new SourceFile("com/example/consumer/ConsumerModule.java",
                        "package com.example.consumer; import com.example.softlib.LibHelper; import net.sabafly.mailbox.api.module.*; "
                                + "public class ConsumerModule implements MailBoxModule { "
                                + "  private final String greeting = LibHelper.hello(); "
                                + "  @Override public void onEnable(ModuleContext<ModulePhase.Runtime> c) { if (!\"ok\".equals(greeting)) throw new IllegalStateException(); } "
                                + "}")),
                List.of(libJar));

        ModuleManagerImpl manager = createManager(new EventBusImpl());
        manager.runPlatformInit();
        manager.loadAndEnableAll();

        assertEquals(ModuleState.DISABLED, manager.find("soft-lib").orElseThrow().state());
        assertEquals(ModuleState.ENABLED, manager.find("soft-consumer").orElseThrow().state());
    }

    @Test
    void runtimeExtensionRegistrationReChecksScopeAndBlocksReEntrantRegistrationDuringCleanup() {
        ModuleManagerImpl manager = createManager(new EventBusImpl());
        AtomicBoolean handleClosedAfterDisable = new AtomicBoolean(false);
        AtomicBoolean cleanupReEntryRejected = new AtomicBoolean(false);
        AtomicReference<ModuleContext<ModulePhase.Runtime>> capturedCtx = new AtomicReference<>();

        manager.setRuntimeExtensionRegistrar(new RuntimeExtensionRegistrar() {
            @Override
            public AutoCloseable registerPlaceholderResolver(
                    net.sabafly.mailbox.api.extension.PlaceholderResolver resolver) {
                if ("reenter-disable".equals(resolver.id())) {
                    // Disable owner while inside registrar callback
                    manager.disable("reentrant-mod");
                    return () -> handleClosedAfterDisable.set(true);
                }
                return () -> {
                    // Attempt to register another extension during cleanup of failed onLoad
                    try {
                        capturedCtx.get().phase().registerPlaceholderResolver(
                                new net.sabafly.mailbox.api.extension.PlaceholderResolver() {
                                    @Override public String id() { return "during-cleanup"; }
                                    @Override public String resolve(java.util.UUID p, String t) { return t; }
                                });
                    } catch (IllegalStateException expected) {
                        cleanupReEntryRejected.set(true);
                    }
                };
            }
        });

        manager.registerBuiltin(
                ModuleDescriptor.builder("reentrant-mod", "Reentrant", "1.0.0").build(),
                new MailBoxModule() {
                    @Override
                    public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
                        capturedCtx.set(context);
                    }
                });
        manager.registerBuiltin(
                ModuleDescriptor.builder("fail-onload", "Fail OnLoad", "1.0.0").build(),
                new MailBoxModule() {
                    @Override
                    public void onLoad(ModuleContext<ModulePhase.Runtime> context) {
                        capturedCtx.set(context);
                        context.phase().registerPlaceholderResolver(
                                new net.sabafly.mailbox.api.extension.PlaceholderResolver() {
                                    @Override public String id() { return "before-fail"; }
                                    @Override public String resolve(java.util.UUID p, String t) { return t; }
                                });
                        throw new RuntimeException("onLoad failure");
                    }
                });

        manager.loadAndEnableAll();
        assertTrue(cleanupReEntryRejected.get());
        assertEquals(ModuleState.FAILED, manager.find("fail-onload").orElseThrow().state());

        // Now trigger re-entrant disable during registration on the enabled module
        manager.registerBuiltin(
                ModuleDescriptor.builder("reenter-trigger", "Trigger", "1.0.0").build(),
                new MailBoxModule() {});
        ModuleContext<ModulePhase.Runtime> activeCtx = capturedCtx.get();
        // Re-fetch context of reentrant-mod by re-enabling a fresh module
        AtomicReference<ModuleContext<ModulePhase.Runtime>> modCtx = new AtomicReference<>();
        manager.register(
                ModuleDescriptor.builder("reentrant-mod-2", "Reentrant 2", "1.0.0").build(),
                new MailBoxModule() {
                    @Override
                    public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
                        modCtx.set(context);
                    }
                });
        manager.setRuntimeExtensionRegistrar(new RuntimeExtensionRegistrar() {
            @Override
            public AutoCloseable registerPlaceholderResolver(
                    net.sabafly.mailbox.api.extension.PlaceholderResolver resolver) {
                manager.disable("reentrant-mod-2");
                return () -> handleClosedAfterDisable.set(true);
            }
        });
        assertThrows(IllegalStateException.class, () -> modCtx.get().phase().registerPlaceholderResolver(
                new net.sabafly.mailbox.api.extension.PlaceholderResolver() {
                    @Override public String id() { return "reenter-disable"; }
                    @Override public String resolve(java.util.UUID p, String t) { return t; }
                }));
        assertTrue(handleClosedAfterDisable.get());
    }

}
