package net.sabafly.mailBox.ui.template;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.keys.ItemTypeKeys;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.sabafly.mailBox.mail.MailTemplateImpl;
import net.sabafly.mailBox.ui.compose.ComposeDialogScreen;
import net.sabafly.mailBox.ui.core.ScreenNavigator;
import net.sabafly.mailBox.ui.inventory.InventoryScreen;
import net.sabafly.mailBox.ui.inventory.SlotRegistry;
import net.sabafly.mailBox.utils.DateUtils;
import net.sabafly.mailBox.utils.EconomyUtils;
import net.sabafly.mailbox.api.model.MailTemplate;
import net.sabafly.mailbox.api.query.Page;
import net.sabafly.mailbox.api.service.TemplateService;
import net.sabafly.mailbox.api.service.UserService;
import org.apache.commons.lang3.time.DurationFormatUtils;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText;
import static net.sabafly.mailBox.MailBox.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class TemplateListScreen extends InventoryScreen {

    private static final int PAGE_SIZE = 27;

    private final TemplateService templateService;
    private final UserService userService;
    private int page = 1;
    private Page<MailTemplate> loadedPage = new Page<>(List.of(), 1, PAGE_SIZE, 0);

    public TemplateListScreen(
            Player viewer,
            ScreenNavigator navigator,
            TemplateService templateService,
            UserService userService) {
        super(viewer, navigator);
        this.templateService = Objects.requireNonNull(templateService, "templateService");
        this.userService = Objects.requireNonNull(userService, "userService");
    }

    @Override
    protected CompletableFuture<Inventory> buildInventory() {
        return templateService.list(page, PAGE_SIZE).thenCompose(result -> {
            if (page > result.totalPages()) {
                page = result.totalPages();
                return templateService.list(page, PAGE_SIZE);
            }
            return CompletableFuture.completedFuture(result);
        }).thenCompose(result -> {
            this.loadedPage = result;
            return super.buildInventory();
        });
    }

    @Override
    protected Inventory createInventory(InventoryHolder owner) {
        return createSized(owner, 45, miniMessage().deserialize(messages().mailTemplateMenuTitle + " " + page));
    }

    @Override
    protected void populate(SlotRegistry slots) {
        var msg = messages();
        if (loadedPage.hasPrevious()) {
            ItemStack prev = RegistryAccess.registryAccess().getRegistry(RegistryKey.ITEM)
                    .getOrThrow(ItemTypeKeys.ARROW).createItemStack();
            prev.editMeta(meta -> meta.itemName(plainText().deserialize(msg.previousPage)));
            slots.setItem(0, prev, (_, click) -> {
                if (click.isLeftClick() && page > 1) {
                    page--;
                    refresh();
                }
            });
        }
        if (loadedPage.hasNext()) {
            ItemStack next = RegistryAccess.registryAccess().getRegistry(RegistryKey.ITEM)
                    .getOrThrow(ItemTypeKeys.ARROW).createItemStack();
            next.editMeta(meta -> meta.itemName(plainText().deserialize(msg.nextPage)));
            slots.setItem(8, next, (_, click) -> {
                if (click.isLeftClick()) {
                    page++;
                    refresh();
                }
            });
        }

        ItemStack create = RegistryAccess.registryAccess().getRegistry(RegistryKey.ITEM).getOrThrow(ItemTypeKeys.PAPER)
                .createItemStack();
        create.editMeta(meta -> meta.itemName(plainText().deserialize(msg.createMailTemplate)));
        slots.setItem(4, create, (_, click) -> {
            if (click.isLeftClick()) {
                navigator.push(ComposeDialogScreen.forTemplate(viewer, navigator, templateService));
            }
        });

        ItemStack glass = RegistryAccess.registryAccess().getRegistry(RegistryKey.ITEM)
                .getOrThrow(ItemTypeKeys.BLACK_STAINED_GLASS_PANE).createItemStack();
        glass.editMeta(meta -> meta.setHideTooltip(true));
        for (int i = 0; i < 9; i++) {
            slots.setItem(9 + i, glass);
        }

        int slot = 18;
        for (MailTemplate template : loadedPage.items()) {
            if (slot >= 45)
                break;
            slots.setItem(slot++, createTemplateItem(template), (_, click) -> {
                if (click.isLeftClick() && template instanceof MailTemplateImpl impl) {
                    navigator.push(new TemplateEditScreen(viewer, navigator, new MailTemplateImpl(impl),
                            templateService, userService));
                }
            });
        }
    }

    private ItemStack createTemplateItem(MailTemplate mail) {
        var msg = messages();
        ItemStack item = RegistryAccess.registryAccess().getRegistry(RegistryKey.ITEM)
                .getOrThrow(ItemTypeKeys.WRITABLE_BOOK).createItemStack();
        item.editMeta(meta -> {
            meta.itemName(plainText().deserialize(mail.subject()));
            if (mail.autoSend()) {
                meta.addEnchant(Enchantment.INFINITY, 1, true);
                meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
            }
            List<Component> lore = new ArrayList<>(msg.mailTemplateLore
                    .replaceAll("\\{sender}", Matcher.quoteReplacement(mail.sender().name()))
                    .replaceAll("\\{start}",
                            Matcher.quoteReplacement(
                                    Optional.ofNullable(mail.startTime()).map(DateUtils::format).orElse(msg.noValue)))
                    .replaceAll("\\{end}",
                            Matcher.quoteReplacement(
                                    Optional.ofNullable(mail.endTime()).map(DateUtils::format).orElse(msg.noValue)))
                    .replaceAll("\\{interval}",
                            Matcher.quoteReplacement(Optional.ofNullable(mail.interval())
                                    .map(d -> DurationFormatUtils.formatDuration(d.toMillis(), "HH:mm:ss"))
                                    .orElse(msg.noValue)))
                    .replaceAll("\\{attachments}", Matcher.quoteReplacement(String.valueOf(mail.attachments().size())))
                    .replaceAll("\\{auto_send}", Matcher.quoteReplacement(mail.autoSend() ? msg.enabled : msg.disabled))
                    .transform(s -> List.of(s.split("\n")))
                    .stream().filter(s -> !s.isBlank()).map(miniMessage()::deserialize).toList());
            if (mail.codPrice() > 0.0) {
                lore.add(miniMessage().deserialize(
                        msg.templateCodLoreLine,
                        Placeholder.unparsed("price", EconomyUtils.formatSafe(mail.codPrice()))));
            }
            meta.lore(lore);
        });
        return item;
    }
}
