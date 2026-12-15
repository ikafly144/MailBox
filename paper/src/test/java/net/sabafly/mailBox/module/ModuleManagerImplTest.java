package net.sabafly.mailBox.module;

import net.sabafly.mailBox.service.EventBusImpl;
import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.event.MailBoxEvent;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContainer;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.module.ModuleSource;
import net.sabafly.mailbox.api.module.ModuleState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.IOException;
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
                                import java.nio.charset.StandardCharsets;
                                import java.nio.file.Files;
                                public final class ConsumerModule implements MailBoxModule {
                                    @Override
                                    public void onEnable(ModuleContext context) {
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
                    public void onEnable(ModuleContext context) {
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

    private static void assertFailed(ModuleManagerImpl manager, String id) {
        ModuleContainer container = manager.find(id).orElseThrow();
        assertEquals(ModuleState.FAILED, container.state());
        assertNotNull(container.failureCause());
    }

    private static MailBoxModule recordingModule(String id, List<String> events) {
        return new MailBoxModule() {
            @Override
            public void onLoad(ModuleContext context) {
                events.add("load:" + id);
            }

            @Override
            public void onEnable(ModuleContext context) {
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
}
