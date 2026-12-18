package net.sabafly.mailbox.common.module;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import org.jspecify.annotations.NullMarked;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Parses {@code mailbox-module.json} manifests from module JAR files.
 */
@NullMarked
public final class ModuleManifestParser {

    public static final String MANIFEST_FILE = "mailbox-module.json";
    private static final Gson GSON = new Gson();

    private ModuleManifestParser() {
    }

    public static ModuleDescriptor parseFromJar(Path jarPath) throws IOException {
        Objects.requireNonNull(jarPath, "jarPath");
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            JarEntry entry = jar.getJarEntry(MANIFEST_FILE);
            if (entry == null) {
                throw new IllegalArgumentException(
                        "Module JAR " + jarPath.getFileName() + " is missing " + MANIFEST_FILE);
            }
            try (Reader reader = new InputStreamReader(jar.getInputStream(entry), StandardCharsets.UTF_8)) {
                return parse(reader, true);
            }
        }
    }

    public static ModuleDescriptor parse(Reader reader, boolean requireMainClass) {
        Objects.requireNonNull(reader, "reader");
        JsonElement rootElement;
        try {
            rootElement = GSON.fromJson(reader, JsonElement.class);
        } catch (JsonParseException e) {
            throw new IllegalArgumentException("Invalid JSON in " + MANIFEST_FILE, e);
        }
        if (rootElement == null || !rootElement.isJsonObject()) {
            throw new IllegalArgumentException(MANIFEST_FILE + " must contain a JSON object");
        }
        JsonObject obj = rootElement.getAsJsonObject();

        String id = requiredString(obj, "id");
        String name = optionalString(obj, "name", id);
        String version = requiredString(obj, "version");
        String main = optionalString(obj, "main", "");
        if (requireMainClass && main.isBlank()) {
            throw new IllegalArgumentException(MANIFEST_FILE + " for module '" + id + "' must specify 'main'");
        }
        String description = optionalString(obj, "description", "");
        List<String> authors = optionalStringList(obj, "authors", false);
        List<String> depends = optionalStringList(obj, "depends", false);
        List<String> softDepends = optionalStringList(obj, "softDepends", false);
        List<String> platforms = optionalStringList(obj, "platforms", true);
        boolean storageProvider = optionalBoolean(obj, "storageProvider", false);
        boolean required = optionalBoolean(obj, "required", false);
        boolean restartRequired = optionalBoolean(obj, "restartRequired", false);

        return ModuleDescriptor.builder(id, name, version)
                .mainClass(main)
                .description(description)
                .authors(authors)
                .depends(depends)
                .softDepends(softDepends)
                .platforms(platforms)
                .storageProvider(storageProvider)
                .required(required)
                .restartRequired(restartRequired)
                .build();
    }

    private static boolean optionalBoolean(JsonObject obj, String key, boolean defaultValue) {
        JsonElement elem = obj.get(key);
        if (elem == null || elem.isJsonNull()) {
            return defaultValue;
        }
        if (!elem.isJsonPrimitive() || !elem.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException("Field '" + key + "' must be a boolean in " + MANIFEST_FILE);
        }
        return elem.getAsBoolean();
    }

    private static String requiredString(JsonObject obj, String key) {
        JsonElement elem = obj.get(key);
        if (elem == null || !elem.isJsonPrimitive() || !elem.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Missing required string field '" + key + "' in " + MANIFEST_FILE);
        }
        String val = elem.getAsString().trim();
        if (val.isEmpty()) {
            throw new IllegalArgumentException("Field '" + key + "' must not be blank in " + MANIFEST_FILE);
        }
        return val;
    }

    private static String optionalString(JsonObject obj, String key, String defaultValue) {
        JsonElement elem = obj.get(key);
        if (elem == null || elem.isJsonNull()) {
            return defaultValue;
        }
        if (!elem.isJsonPrimitive() || !elem.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Field '" + key + "' must be a string in " + MANIFEST_FILE);
        }
        String val = elem.getAsString().trim();
        return val.isEmpty() ? defaultValue : val;
    }

    private static List<String> optionalStringList(JsonObject obj, String key, boolean rejectBlankElements) {
        JsonElement elem = obj.get(key);
        if (elem == null || elem.isJsonNull()) {
            return List.of();
        }
        if (!elem.isJsonArray()) {
            throw new IllegalArgumentException("Field '" + key + "' must be a JSON array in " + MANIFEST_FILE);
        }
        JsonArray arr = elem.getAsJsonArray();
        List<String> result = new ArrayList<>(arr.size());
        for (JsonElement item : arr) {
            if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException(
                        "Elements of '" + key + "' must be strings in " + MANIFEST_FILE);
            }
            String trimmed = item.getAsString().trim();
            if (rejectBlankElements && trimmed.isEmpty()) {
                throw new IllegalArgumentException(
                        "Elements of '" + key + "' must not be blank in " + MANIFEST_FILE);
            }
            result.add(trimmed);
        }
        return result;
    }
}
