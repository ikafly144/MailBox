package net.sabafly.mailBox.utils;

import net.sabafly.mailBox.ui.core.UiComponents;
import net.sabafly.mailbox.api.model.Mail;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;

@NullMarked
public class MailUtils {

    private MailUtils() {
    }

    public static ItemStack mailHeadItem(Mail mail) {
        return UiComponents.senderHead(mail.sender());
    }
}
