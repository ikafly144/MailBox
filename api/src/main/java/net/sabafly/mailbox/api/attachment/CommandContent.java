package net.sabafly.mailbox.api.attachment;

import com.google.common.base.Preconditions;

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
        Preconditions.checkArgument(!value.isBlank(), "command must not be blank");
    }
}
