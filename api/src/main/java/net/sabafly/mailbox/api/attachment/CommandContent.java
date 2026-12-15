package net.sabafly.mailbox.api.attachment;


import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Console command payload executed when claimed ({@code {player}} is replaced
 * with player name).
 */
public record CommandContent(String value) implements AttachmentContent<String> {

    public static final Pattern PLAYER_PLACEHOLDER_PATTERN = Pattern.compile("\\{player}");

    public CommandContent {
        Objects.requireNonNull(value, "value");
        if (value.isBlank()) {
            throw new IllegalArgumentException("command must not be blank");
        }
    }
}
