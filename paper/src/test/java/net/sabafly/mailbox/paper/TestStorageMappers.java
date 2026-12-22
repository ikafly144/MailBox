package net.sabafly.mailbox.paper;

import net.sabafly.mailbox.common.module.builtin.attachments.CommonBuiltinAttachmentsModule;
import net.sabafly.mailbox.common.module.extension.ModuleExtensions;
import net.sabafly.mailbox.common.storage.CommonAttachmentCodec;
import net.sabafly.mailbox.common.storage.StorageMapper;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.paper.module.builtin.attachments.BuiltinAttachmentsModule;
import org.jspecify.annotations.NullMarked;

@NullMarked
public final class TestStorageMappers {

    public static final StorageMapper DEFAULT_MAPPER = mapper(ItemCodec.BUKKIT);

    private TestStorageMappers() {
    }

    public static ModuleExtensions defaultExtensions(ItemCodec itemCodec) {
        ModuleExtensions extensions = new ModuleExtensions();
        CommonBuiltinAttachmentsModule.registerDefaultHandlers(extensions);
        BuiltinAttachmentsModule.registerDefaultHandlers(extensions, itemCodec);
        return extensions;
    }

    public static CommonAttachmentCodec codec(ItemCodec itemCodec) {
        return new CommonAttachmentCodec(defaultExtensions(itemCodec), itemCodec::fallbackPreviewBytes);
    }

    public static StorageMapper mapper(ItemCodec itemCodec) {
        return new StorageMapper(codec(itemCodec));
    }
}
