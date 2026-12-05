package net.sabafly.mailBox.ui.template;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.sabafly.mailBox.mail.MailTemplateImpl;
import net.sabafly.mailBox.mail.SystemMailUser;
import net.sabafly.mailBox.ui.compose.AttachmentListDialogScreen;
import net.sabafly.mailBox.ui.core.ScreenNavigator;
import net.sabafly.mailBox.ui.core.UiComponents;
import net.sabafly.mailBox.ui.dialog.ConfirmDialogScreen;
import net.sabafly.mailBox.ui.dialog.TextInputDialogScreen;
import net.sabafly.mailBox.ui.inventory.InventoryScreen;
import net.sabafly.mailBox.ui.inventory.SlotRegistry;
import net.sabafly.mailBox.utils.DateUtils;
import net.sabafly.mailBox.utils.EconomyUtils;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.service.TemplateService;
import net.sabafly.mailbox.api.service.UserService;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText;
import static net.sabafly.mailBox.MailBox.messages;

@NullMarked
public class TemplateEditScreen extends InventoryScreen {

    private final MailTemplateImpl template;
    private final TemplateService templateService;
    private final UserService userService;
    private boolean deleted = false;

    public TemplateEditScreen(
            Player viewer,
            ScreenNavigator navigator,
            MailTemplateImpl template,
            TemplateService templateService,
            UserService userService) {
        super(viewer, navigator);
        this.template = Objects.requireNonNull(template, "template");
        this.templateService = Objects.requireNonNull(templateService, "templateService");
        this.userService = Objects.requireNonNull(userService, "userService");
    }

    @Override
    protected Inventory createInventory(InventoryHolder owner) {
        return createSized(owner, 18, miniMessage().deserialize(messages().mailTemplateEditMenuTitle));
    }

    @Override
    public void onClosedByPlayer(InventoryView view) {
        if (!deleted) {
            templateService.update(template);
        }
    }

    @Override
    protected void populate(SlotRegistry slots) {
        var msg = messages();

        ItemStack autoSend = ItemStack.of(template.autoSend() ? Material.LIME_DYE : Material.GRAY_DYE);
        autoSend.editMeta(meta -> {
            meta.itemName(miniMessage().deserialize(msg.autoSend));
            meta.lore(List.of(miniMessage().deserialize(template.autoSend() ? msg.enabled : msg.disabled)));
        });
        slots.setItem(0, autoSend, (_, click) -> {
            if (click.isLeftClick()) {
                template.setAutoSend(!template.autoSend());
                refresh();
            }
        });

        slots.setItem(1, senderItem(), (_, click) -> {
            if (click.isLeftClick()) {
                navigator.push(new TextInputDialogScreen(
                        viewer,
                        navigator,
                        miniMessage().deserialize(msg.setSender),
                        value -> {
                            @SuppressWarnings("PatternValidation")
                            Key key = Key.key(value);
                            MailUser sender = userService.findByAddress(key).join()
                                    .orElseThrow(() -> new IllegalStateException("User not found!"));
                            template.setSender(sender);
                        }));
            } else if (click.isRightClick()) {
                template.setSender(SystemMailUser.SYSTEM_USER);
                refresh();
            }
        });

        slots.setItem(2, startTimeItem(), (_, click) -> {
            if (click.isLeftClick()) {
                String def = Optional.ofNullable(template.startTime())
                        .map(DateUtils::format)
                        .orElse(DateUtils
                                .format(LocalDateTime.ofEpochSecond(0, 0, ZoneOffset.UTC).withSecond(0).withNano(0)));
                navigator.push(new TextInputDialogScreen(
                        viewer,
                        navigator,
                        miniMessage().deserialize(msg.setStartTime),
                        def,
                        false,
                        30,
                        value -> template.setStartTime(DateUtils.parse(value))));
            } else if (click.isRightClick()) {
                template.setStartTime(null);
                refresh();
            }
        });

        slots.setItem(3, endTimeItem(), (_, click) -> {
            if (click.isLeftClick()) {
                String def = Optional.ofNullable(template.endTime())
                        .map(DateUtils::format)
                        .orElse(DateUtils
                                .format(LocalDateTime.ofEpochSecond(0, 0, ZoneOffset.UTC).withSecond(0).withNano(0)));
                navigator.push(new TextInputDialogScreen(
                        viewer,
                        navigator,
                        miniMessage().deserialize(msg.setEndTime),
                        def,
                        false,
                        30,
                        value -> template.setEndTime(DateUtils.parse(value))));
            } else if (click.isRightClick()) {
                template.setEndTime(null);
                refresh();
            }
        });

        slots.setItem(4, intervalItem(), (_, click) -> {
            if (click.isLeftClick()) {
                String def = Optional.ofNullable(template.interval())
                        .map(d -> net.sabafly.mailBox.configuration.type.Duration.of("%d%s".formatted(
                                d.toMinutes() == 0 ? d.toSeconds() : d.toHours() == 0 ? d.toMinutes() : d.toHours(),
                                d.toMinutes() == 0 ? "s" : d.toHours() == 0 ? "m" : "h")).value())
                        .orElse(null);
                navigator.push(new TextInputDialogScreen(
                        viewer,
                        navigator,
                        miniMessage().deserialize(msg.setInterval),
                        def,
                        false,
                        12,
                        value -> template.setInterval(Duration
                                .ofSeconds(net.sabafly.mailBox.configuration.type.Duration.of(value).seconds()))));
            } else if (click.isRightClick()) {
                template.setInterval(null);
                refresh();
            }
        });

        slots.setItem(5, permissionItem(), (_, click) -> {
            if (click.isLeftClick()) {
                navigator.push(new TextInputDialogScreen(
                        viewer,
                        navigator,
                        miniMessage().deserialize(msg.setPermissions),
                        template.permission(),
                        false,
                        80,
                        template::setPermission));
            } else if (click.isRightClick()) {
                template.setPermission(null);
                refresh();
            }
        });

        slots.setItem(6, codPriceItem(), (_, click) -> {
            if (click.isLeftClick()) {
                String def = template.codPrice() > 0.0 ? String.valueOf(template.codPrice()) : "0";
                navigator.push(new TextInputDialogScreen(
                        viewer,
                        navigator,
                        miniMessage().deserialize(msg.setTemplateCodPrice),
                        def,
                        false,
                        32,
                        value -> {
                            double parsed;
                            try {
                                parsed = Double.parseDouble(value);
                            } catch (NumberFormatException e) {
                                throw new IllegalArgumentException(
                                        plainText().serialize(miniMessage().deserialize(msg.composeInvalidCodPrice)));
                            }
                            if (!Double.isFinite(parsed) || parsed < 0.0) {
                                throw new IllegalArgumentException(
                                        plainText().serialize(miniMessage().deserialize(msg.composeInvalidCodPrice)));
                            }
                            if (parsed > 0.0 && template.attachmentsInternal().stream()
                                    .anyMatch(a -> a.getType() == AttachmentType.VAULT_VALUE)) {
                                throw new IllegalStateException(plainText()
                                        .serialize(miniMessage().deserialize(msg.templateCodVaultForbidden)));
                            }
                            template.setCodPrice(parsed);
                        }));
            } else if (click.isRightClick()) {
                template.setCodPrice(0.0);
                refresh();
            }
        });

        ItemStack delete = ItemStack.of(Material.BARRIER);
        delete.editMeta(meta -> meta.itemName(miniMessage().deserialize(msg.delete)));
        slots.setItem(8, delete, (_, click) -> {
            if (!click.isLeftClick())
                return;
            if (click.isShiftClick()) {
                deleted = true;
                templateService.delete(template.id()).thenRun(() -> navigator.pop());
                return;
            }
            navigator.push(new ConfirmDialogScreen(
                    viewer,
                    navigator,
                    miniMessage().deserialize(msg.deleteMailConfirmTitle),
                    miniMessage().deserialize(
                            msg.deleteMailConfirmContent,
                            Placeholder.component("mail_title", plainText().deserialize(template.subject()))),
                    () -> {
                        deleted = true;
                        templateService.delete(template.id()).thenRun(() -> navigator.pop(2));
                    }));
        });

        ItemStack subjectItem = ItemStack.of(Material.PAPER);
        subjectItem.editMeta(meta -> {
            meta.itemName(miniMessage().deserialize(
                    msg.subjectValue,
                    TagResolver.builder().tag("subject", Tag.inserting(plainText().deserialize(template.subject())))
                            .build()));
            meta.lore(List.of(miniMessage().deserialize(msg.leftClickTo.replace("{action}", msg.clickActionSet))));
        });
        slots.setItem(9, subjectItem, (_, click) -> {
            if (click.isLeftClick()) {
                navigator.push(new TextInputDialogScreen(
                        viewer,
                        navigator,
                        miniMessage().deserialize(msg.setSubject),
                        template.subject(),
                        false,
                        80,
                        template::setSubject));
            }
        });

        ItemStack contentItem = ItemStack.of(Material.WRITABLE_BOOK);
        contentItem.editMeta(meta -> {
            meta.itemName(miniMessage().deserialize(
                    msg.contentInfo,
                    TagResolver.builder().tag("length", Tag.inserting(Component.text(template.content().length())))
                            .build()));
            meta.lore(List.of(miniMessage().deserialize(msg.leftClickTo.replace("{action}", msg.clickActionEdit))));
        });
        slots.setItem(10, contentItem, (_, click) -> {
            if (click.isLeftClick()) {
                navigator.push(new TextInputDialogScreen(
                        viewer,
                        navigator,
                        miniMessage().deserialize(msg.setContent),
                        template.content(),
                        true,
                        2000,
                        template::setContent));
            }
        });

        ItemStack attachmentsItem = ItemStack.of(Material.CHEST);
        attachmentsItem.editMeta(meta -> {
            meta.itemName(miniMessage().deserialize(msg.attachments));
            meta.lore(List.of(
                    miniMessage().deserialize(msg.leftClickTo.replace("{action}", msg.clickActionEdit)),
                    miniMessage().deserialize("<yellow>" + template.attachmentsInternal().size())));
        });
        slots.setItem(11, attachmentsItem, (_, click) -> {
            if (click.isLeftClick()) {
                navigator.push(new AttachmentListDialogScreen(
                        viewer,
                        navigator,
                        template.attachmentsInternal(),
                        true,
                        template.codPrice() > 0.0,
                        updated -> {
                            template.setAttachments(updated);
                            templateService.update(template);
                        }));
            }
        });
    }

    private ItemStack codPriceItem() {
        var msg = messages();
        ItemStack item = ItemStack.of(Material.GOLD_INGOT);
        item.editMeta(meta -> {
            meta.itemName(miniMessage().deserialize(msg.templateCodPrice));
            String valueDisplay = template.codPrice() > 0.0
                    ? EconomyUtils.formatSafe(template.codPrice())
                    : msg.noValue;
            meta.lore(List.of(
                    miniMessage().deserialize(msg.leftClickTo.replace("{action}", msg.clickActionSet)),
                    miniMessage().deserialize(msg.rightClickTo.replace("{action}", msg.clickActionUnset)),
                    miniMessage().deserialize("<yellow>" + valueDisplay)));
        });
        return item;
    }

    private ItemStack permissionItem() {
        var msg = messages();
        ItemStack item = ItemStack.of(Material.NAME_TAG);
        item.editMeta(meta -> {
            meta.itemName(miniMessage().deserialize(msg.permissions));
            meta.lore(List.of(
                    miniMessage().deserialize(msg.leftClickTo.replace("{action}", msg.clickActionSet)),
                    miniMessage().deserialize(msg.rightClickTo.replace("{action}", msg.clickActionUnset)),
                    miniMessage()
                            .deserialize("<yellow>" + Optional.ofNullable(template.permission()).orElse(msg.noValue))));
        });
        return item;
    }

    private ItemStack intervalItem() {
        var msg = messages();
        ItemStack item = ItemStack.of(Material.NAME_TAG);
        item.editMeta(meta -> {
            meta.itemName(miniMessage().deserialize(msg.interval));
            meta.lore(List.of(
                    miniMessage().deserialize(msg.leftClickTo.replace("{action}", msg.clickActionSet)),
                    miniMessage().deserialize(msg.rightClickTo.replace("{action}", msg.clickActionUnset)),
                    miniMessage().deserialize("<yellow>" + Optional.ofNullable(template.interval())
                            .map(d -> d.toHours() + "h" + d.toMinutesPart() + "m" + d.toSecondsPart() + "s")
                            .orElse(msg.noValue))));
        });
        return item;
    }

    private ItemStack endTimeItem() {
        var msg = messages();
        ItemStack item = ItemStack.of(Material.NAME_TAG);
        item.editMeta(meta -> {
            meta.itemName(miniMessage().deserialize(msg.endTime));
            meta.lore(List.of(
                    miniMessage().deserialize(msg.leftClickTo.replace("{action}", msg.clickActionSet)),
                    miniMessage().deserialize(msg.rightClickTo.replace("{action}", msg.clickActionUnset)),
                    miniMessage().deserialize("<yellow>" + Optional.ofNullable(template.endTime())
                            .map(LocalDateTime::toString).orElse(msg.noValue))));
        });
        return item;
    }

    private ItemStack startTimeItem() {
        var msg = messages();
        ItemStack item = ItemStack.of(Material.NAME_TAG);
        item.editMeta(meta -> {
            meta.itemName(miniMessage().deserialize(msg.startTime));
            meta.lore(List.of(
                    miniMessage().deserialize(msg.leftClickTo.replace("{action}", msg.clickActionSet)),
                    miniMessage().deserialize(msg.rightClickTo.replace("{action}", msg.clickActionUnset)),
                    miniMessage().deserialize("<yellow>" + Optional.ofNullable(template.startTime())
                            .map(LocalDateTime::toString).orElse(msg.noValue))));
        });
        return item;
    }

    private ItemStack senderItem() {
        var msg = messages();
        ItemStack item = UiComponents.senderHead(template.sender());
        item.editMeta(meta -> {
            meta.customName(Component.text()
                    .style(b -> b.decoration(TextDecoration.ITALIC, false))
                    .append(miniMessage().deserialize(
                            msg.senderValue,
                            TagResolver.builder()
                                    .tag("sender", Tag.inserting(miniMessage().deserialize(template.sender().name())))
                                    .build()))
                    .build());
            meta.lore(List.of(
                    miniMessage().deserialize(msg.leftClickTo.replace("{action}", msg.clickActionSet)),
                    miniMessage().deserialize(msg.rightClickTo.replace("{action}", msg.clickActionUnset))));
        });
        return item;
    }
}
