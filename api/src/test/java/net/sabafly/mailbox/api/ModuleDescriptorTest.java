package net.sabafly.mailbox.api;

import net.sabafly.mailbox.api.module.ModuleDescriptor;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ModuleDescriptorTest {

    @Test
    void buildsValidDescriptorAndMatchesPlatformsCaseInsensitively() {
        ModuleDescriptor descriptor = ModuleDescriptor.builder("my_module-1", "My Module", "1.0.0")
                .mainClass("com.example.MyModule")
                .description("Example module")
                .author("Alice")
                .depend("vault")
                .softDepend("placeholderapi")
                .platforms(List.of("Paper", "FABRIC"))
                .build();

        assertEquals("my_module-1", descriptor.id());
        assertEquals("My Module", descriptor.name());
        assertEquals("1.0.0", descriptor.version());
        assertEquals("com.example.MyModule", descriptor.mainClass());
        assertEquals(List.of("Alice"), descriptor.authors());
        assertEquals(List.of("vault"), descriptor.depends());
        assertEquals(List.of("placeholderapi"), descriptor.softDepends());
        assertTrue(descriptor.supportsPlatform("paper"));
        assertTrue(descriptor.supportsPlatform("fabric"));
        assertFalse(descriptor.supportsPlatform("velocity"));
    }

    @Test
    void emptyPlatformsMatchesAllPlatforms() {
        ModuleDescriptor descriptor = ModuleDescriptor.builder("universal", "Universal", "1.0.0").build();
        assertTrue(descriptor.supportsPlatform("paper"));
        assertTrue(descriptor.supportsPlatform("fabric"));
        assertTrue(descriptor.supportsPlatform("neoforge"));
    }

    @Test
    void rejectsInvalidIdsAndBlankFields() {
        assertThrows(IllegalArgumentException.class,
                () -> ModuleDescriptor.builder("BadId", "Name", "1.0.0").build());
        assertThrows(IllegalArgumentException.class,
                () -> ModuleDescriptor.builder("-leading-dash", "Name", "1.0.0").build());
        assertThrows(IllegalArgumentException.class,
                () -> ModuleDescriptor.builder("valid", "   ", "1.0.0").build());
        assertThrows(IllegalArgumentException.class,
                () -> ModuleDescriptor.builder("valid", "Name", "").build());
        assertThrows(IllegalArgumentException.class,
                () -> ModuleDescriptor.builder("valid", "Name", "1.0.0").depend("INVALID").build());
    }
}
