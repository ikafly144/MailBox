package net.sabafly.mailbox.common.service;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.util.TriState;
import org.jspecify.annotations.NullMarked;

import java.util.Objects;
import java.util.function.Function;

/**
 * Platform-independent permission evaluation helpers for MailBox mail delivery.
 */
@NullMarked
public final class MailPermissions {

    private MailPermissions() {
    }

    public static boolean canSendTo(Function<String, TriState> permissionLookup, Key targetKey) {
        Objects.requireNonNull(permissionLookup, "permissionLookup");
        Objects.requireNonNull(targetKey, "targetKey");
        TriState userPerm = permissionLookup.apply("mailbox.mailto.user." + targetKey.asMinimalString());
        TriState namespacePerm = permissionLookup.apply("mailbox.mailto.namespace." + targetKey.namespace());
        return userPerm == TriState.TRUE || (namespacePerm == TriState.TRUE && userPerm != TriState.FALSE);
    }
}
