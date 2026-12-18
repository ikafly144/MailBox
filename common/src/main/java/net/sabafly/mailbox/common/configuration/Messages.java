package net.sabafly.mailbox.common.configuration;

import org.spongepowered.configurate.objectmapping.ConfigSerializable;
import org.spongepowered.configurate.objectmapping.meta.Comment;

/**
 * All user-facing messages for MailBox.
 * Defaults are loaded from the built-in locale files (en.yml, zh_CN.yml,
 * ja_JP.yml).
 * Users can customize messages by editing the locale file for their preferred
 * language.
 */
@ConfigSerializable
public class Messages {

        @Comment("This field cannot use minimessage")
        public String systemName = "System";

        public String emptySubject = "<gray>(No Subject)</gray>";

        public String mailMenuTitle = "<red>Mail</red><white>Box</white>";
        public String mailViewerMenuTitle = "<red>Mail</red><white>Viewer</white>";
        public String createMailMenuTitle = "<red>Create</red><white>Mail</white>";
        public String attachmentMenuTitle = "<red>Attachment</red><white>Menu</white>";
        public String mailTemplateMenuTitle = "<red>Mail</red><white>Template</white>";
        public String mailTemplateEditMenuTitle = "<red>Mail</red><white>Template</white>";
        public String mailTemplateLore = """
                        <gray>Sender: <white>{sender}</white>
                        <gray>Start: <white>{start}</white>
                        <gray>End: <white>{end}</white>
                        <gray>Interval: <white>{interval}</white>
                        <gray>Attachments: <white>{attachments}</white>
                        <gray>Auto Send: <white>{auto_send}</white>""";
        public String mailMenuMailLore = """
                        <gray>From: <white>{sender}</white>
                        <gray>Time: <white>{time}</white>
                        <gray>Attachments: <white>{attachments}</white>
                        <gray>Read: {read}</gray>""";
        public String attachmentLore = """
                        <gray>Received: <white>{received}</white>
                        <gray>Expires: <white>{expires}</white>""";
        public String read = "<green>Read</green>";
        public String unread = "<red>Unread</red>";
        public String content = "Content";
        public String contentInfo = "Content: <bold><length> letters</bold>";
        public String subjectValue = "Subject: <bold><subject></bold>";
        public String setSubject = "Set Subject";
        public String setContent = "Set Content";
        public String attachmentAppendItem = "<gray>Append Item</gray>";
        public String attachmentAppendCommand = "<gray>Append Command</gray>";
        public String attachmentAppendMessage = "<gray>Append Message</gray>";
        public String setAttachment = "Set Attachment";
        public String send = "Send";
        public String createMailSuccess = "<green>Mail created successfully</green>";
        public String emptyContentError = "<red>Content cannot be empty</red>";
        public String senderValue = "Sender: <bold><sender></bold>";
        public String setSender = "Set Sender";
        public String nextPage = "Next Page";
        public String previousPage = "Previous Page";
        public String autoSend = "Auto Send";
        public String enabled = "<green>Enabled</green>";
        public String disabled = "<red>Disabled</red>";
        public String startTime = "Start Time";
        public String setStartTime = "Set Start Time";
        public String endTime = "End Time";
        public String setEndTime = "Set End Time";
        public String interval = "Interval";
        public String setInterval = "Set Interval";
        public String permissions = "Permissions";
        public String setPermissions = "Set Permissions";
        public String delete = "Delete";
        public String attachments = "Attachments";
        public String createMailTemplate = "Create Mail Template";
        public String createMailTemplateSuccess = "<green>Mail template created successfully</green>";
        public String createMailTemplateError = "<red>Mail template creation failed</red>";
        public String newMail = "<green>You have <count> new mail</green>";
        public String unreadMail = "<green>You have <count> unread mail</green>";
        public String unreceivedAttachment = "<yellow>You have <count> unreceived attachment</yellow>";
        public String received = "<green>Received</green>";
        public String notReceived = "<red>Not Received</red>";
        public String unsupportedAttachment = "<dark_red>Unsupported (<type>)</dark_red>";
        public String expired = "<red>Expired</red>";
        public String expiresNever = "<gray>Never</gray>";

        public String rightClickTo = "<gray>Right Click to {action}</gray>";
        public String leftClickTo = "<gray>Left Click to {action}</gray>";
        public String shiftClickTo = "<gray>Shift Click to {action}</gray>";
        public String clickActionDelete = "<red>Delete</red>";
        public String clickActionRead = "<green>Read</green>";
        public String clickActionUnread = "<red>Unread</red>";
        public String clickActionSend = "<green>Send</green>";
        public String clickActionCreate = "<green>Create</green>";
        public String clickActionOpen = "<green>Open</green>";
        public String clickActionReceive = "<green>Receive</green>";
        public String clickActionSet = "<green>Set</green>";
        public String clickActionUnset = "<red>Unset</red>";
        public String clickActionSetExpiration = "<green>Set Expiration</green>";
        public String clickActionEdit = "<green>Edit</green>";
        public String clickActionReply = "<green>Reply</green>";
        public String shiftLeftClickTo = "<gray>Shift+Left Click to {action}</gray>";
        public String clickActionClaimAll = "<green>Claim All Attachments</green>";

        public String unreceived = "Unreceived";
        public String page = "page";
        public String mails = "mails";
        public String noValue = "<gray>No Value</gray>";
        public String mailBoxFull = "<red>Receiver's mail box is full</red>";
        public String deposit = "Deposit {value}";
        public String setName = "Set Name";
        public String nameValue = "<gray>Name: <bold><yellow><name></yellow></bold></gray>";
        public String commandValue = "<gray>Command: <bold><yellow><command></yellow></bold></gray>";
        public String setCommand = "Set Command";
        public String append = "Append";
        public String attachmentAppendVault = "Append {currency}";
        public String displayItem = "Display Item";
        public String setExpiration = "Set Expiration";
        public String expirationValue = "<gray>Expiration: <bold><yellow><expiration></yellow></bold></gray>";
        public String closeButton = "Close";
        public String attachmentCommandError = "<red>Error while setting command attachment, please check your command</red>";
        public String submitButton = "Submit";
        public String emptyInputError = "<red>Input cannot be empty</red>";
        public String cancelButton = "Cancel";
        public String refreshButton = "Refresh";
        public String sendMailRecipientInput = "Recipient";
        public String sendMailMenuTitle = "<red>Send</red><white>Mail</white>";
        public String sendMailButton = "Send Mail";
        public String invalidRecipientError = "<red>Invalid recipient name</red>";
        public String notRegisteredError = "<red>Recipient is not registered</red>";
        public String inboxButton = "Inbox";
        public String inboxTooltip = "Open your inbox to view and manage your mails.";
        public String sendMailTooltip = "Send a mail to another player.";
        public String nextButton = "Next";
        public String inboxMenuTitle = "<red>Inbox</red><white>Menu</white> page {page}/{total_pages}";
        public String reloadSuccess = "<green>Configuration reloaded successfully</green>";
        public String howToOpenMail = "<gray>Use <command> or press <yellow><key:key.quickActions></yellow> to open your mail box.</gray>";
        public String sendTemplateSuccess = "Sent <template> to <count> players.";
        public String notEnoughMoney = "<red>You don't have <missing_amount> <currency> to perform this action</red>";
        public String mailPriceInfo = "<gray>Mail Price: <yellow><price></yellow></gray>";
        public String attachmentPriceInfo = "<gray>Attachment Price: <yellow><price> × <count></yellow></gray>";
        public String totalPriceInfo = "<gray>Total Price: <yellow><price></yellow></gray>";
        public String inboxOwner = "<dark_gray>{owner}'s inbox</dark_gray>";
        public String templateAlreadyExists = "<red>A template with the name <template> already exists</red>";
        public String notEnoughAttachmentContent = "<red>You don't have some contents of attachments.</red>";
        public String templateAttachmentList = "Attachments of <template>:<br><attachments>";
        public String templateNoAttachments = "<template> has no attachments";
        public String invalidAttachmentIndex = "<red>Invalid attachment index: <index></red>";
        public String templateAttachmentAddSuccess = "Added attachment <attachment> to <template>";
        public String templateAttachmentDeleteSuccess = "Deleted attachment <attachment> from <template>";
        public String templateCreateSuccess = "Created template <template>";
        public String templateDeleteSuccess = "Deleted template <template>";
        public String templateEditSubjectSuccess = "Edited subject of template <template> to <new_subject>";
        public String templateEditContentSuccess = "Edited content of template <template>";
        public String templateEditSenderSuccess = "Edited sender of template <template> to <sender>";
        public String deleteMailConfirmTitle = "<red>Confirm</red><white> Deletion</white>";
        public String deleteMailConfirmContent = "<gray>Are you sure you want to delete mail <mail_title>?</gray>";
        public String attachmentCannotOpen = "<red>You cannot open attachment <attachment>, reason: <reason></red>";
        public String attachmentExpired = "<red>Expired</red>";
        public String attachmentAlreadyReceived = "<red>Already received</red>";
        public String sendTemplateSomeTargetsNotFound = "<yellow>Some targets were not found, but the template <template> was sent to the rest.</yellow>";
        public String sendTemplateNoTargetsFound = "<red>No targets were found, the template <template> was not sent to anyone.</red>";

        // Dialog Inbox / Search / Filter / Bulk / Detail / Compose messages
        public String inboxSummary = "<gray>Total: <white><total></white> | Unread: <yellow><unread></yellow> | Page: <white><page>/<total_pages></white></gray>";
        public String inboxEmpty = "<gray>No mails found.</gray>";
        public String inboxSearchLabel = "Search (subject, content, sender)";
        public String inboxFilterLabel = "Filter";
        public String inboxFilterAll = "All";
        public String inboxFilterUnread = "Unread only";
        public String inboxFilterRead = "Read only";
        public String inboxFilterUnclaimed = "Unclaimed attachments";
        public String inboxApplySearchButton = "Search / Apply";
        public String inboxComposeButton = "Compose Mail";
        public String inboxBulkSelectButton = "Bulk Select";
        public String inboxBackToBrowseButton = "Back to Browse";
        public String inboxSelectModeTitle = "<red>Bulk</red> <white>Select</white> (<count> selected) page {page}/{total_pages}";
        public String inboxSelectionSummary = "<gray>Selected across pages: <yellow><count></yellow></gray>";
        public String inboxSelectAllPageButton = "Select Page";
        public String inboxClearSelectionButton = "Clear Selection";
        public String inboxBulkMarkReadButton = "Mark Read";
        public String inboxBulkClaimButton = "Claim Attachments";
        public String inboxBulkDeleteButton = "Delete Selected";
        public String inboxBulkNoneSelected = "<red>Please select at least one mail first.</red>";
        public String inboxBulkMarkReadResult = "<green>Marked <count> mail(s) as read.</green>";
        public String inboxBulkClaimResult = "<green>Claimed <claimed> attachment(s) across <mails> mail(s) (skipped: <skipped>).</green>";
        public String inboxBulkDeleteConfirmTitle = "<red>Confirm Bulk Deletion</red>";
        public String inboxBulkDeleteConfirmContent = "<gray>Delete <yellow><count></yellow> selected mail(s)?<br>Mails with unclaimed, unexpired attachments will be skipped automatically.</gray>";
        public String inboxBulkDeleteResult = "<green>Deleted <deleted> mail(s) (skipped <skipped> with unclaimed attachments).</green>";
        public String backButton = "Back";
        public String backToInboxButton = "Back to Inbox";
        public String claimAllButton = "Claim All Attachments";
        public String claimAttachmentButton = "Claim: <attachment>";
        public String replyButton = "Reply";
        public String markUnreadButton = "Mark Unread";
        public String deleteHasUnclaimedWarning = "<red>Claim or expire all attachments before deleting this mail.</red>";
        public String composeManageAttachmentsButton = "Manage Attachments (<count>)";
        public String composeSubjectLabel = "Subject";
        public String composeContentLabel = "Content";
        public String composeSendSelfError = "<red>You cannot send mail to yourself.</red>";
        public String composeInvalidVaultAmount = "<red>Please enter a positive number.</red>";
        public String composeAttachmentLimitError = "<red>Attachment limit reached.</red>";
        public String composeMessageLabel = "Message";
        public String composeSetIconButton = "Pick Icon (Click Item)";
        public String composeAddAttachmentButton = "Add Attachment";
        public String composeRemoveAttachmentButton = "Remove: <name>";
        public String composeSetExpirationButton = "Expiration: <name>";
        public String composePickIconHint = "<gray>Click an item in your inventory to use it as the icon.</gray>";
        public String uiErrorGeneric = "<red>An error occurred while loading the menu. Check console for details.</red>";

        // Cash on Delivery (COD) messages
        public String inboxFilterCodPending = "COD (Unpaid)";
        public String codBadgePending = "[COD: <price>]";
        public String codBadgePaid = "[COD Paid]";
        public String codBadgeRejected = "[COD Rejected]";
        public String codBadgeExpired = "[COD Expired]";
        public String codStatusPending = "<gold>Awaiting Payment</gold>";
        public String codStatusPaid = "<green>Paid</green>";
        public String codStatusRejected = "<gray>Rejected</gray>";
        public String codStatusExpired = "<red>Expired</red>";
        public String codAttachmentLocked = "<gold>Pay COD to claim</gold>";
        public String codAttachmentReturned = "<gray>Returned to sender</gray>";
        public String codTooltipLine = "<gold>COD: <white><price></white> | Status: <status> | Expires: <white><expires></white></gold>";
        public String composeCodPriceLabel = "COD Amount (0 or blank = disabled)";
        public String composeCodFeeInfo = "<gray>COD Send Fee: <yellow><fee></yellow></gray>";
        public String composeCodTaxInfo = "<gray>COD Sales Tax: <yellow><tax>%</yellow></gray>";
        public String composeInvalidCodPrice = "<red>Please enter 0 or a positive number for the COD amount.</red>";
        public String composeCodPriceRangeError = "<red>COD amount must be between <min> and <max>.</red>";
        public String composeCodPriceMinError = "<red>COD amount must be at least <min>.</red>";
        public String composeCodRequiresAttachmentError = "<red>COD mail requires at least one attachment.</red>";
        public String composeCodVaultAttachmentForbidden = "<red>COD mail cannot contain currency attachments.</red>";
        public String codDisabledError = "<red>Cash on Delivery is currently disabled.</red>";
        public String codDetailBanner = "<gold>Cash on Delivery</gold> | Amount: <yellow><price></yellow> | Status: <status> | Deadline: <white><expires></white>";
        public String codPayButton = "<gold>Pay COD (<price>)</gold>";
        public String codPayConfirmTitle = "<gold>Confirm COD Payment</gold>";
        public String codPayConfirmContent = "<gray>Pay <yellow><price></yellow> to unlock attachments in <white><mail_title></white>?</gray>";
        public String codPaySuccess = "<green>Paid <price>. Attachments are now available to claim.</green>";
        public String codRejectButton = "<red>Reject & Return</red>";
        public String codRejectConfirmTitle = "<red>Confirm COD Rejection</red>";
        public String codRejectConfirmContent = "<gray>Reject <white><mail_title></white> and return all attachments to the sender?</gray>";
        public String codRejectSuccess = "<yellow>Rejected COD mail and returned attachments to the sender.</yellow>";
        public String deleteCodPendingWarning = "<red>Pay or reject this COD mail before deleting it.</red>";
        public String pendingCodMail = "<gold>You have <count> unpaid COD mail(s) awaiting action.</gold>";
        public String codPayoutMailSubject = "[COD Payout] <subject>";
        public String codPayoutMailContent = "<gray>Player <white><buyer></white> paid COD for <white><subject></white>.<br>Price: <yellow><price></yellow> | Tax: <yellow><tax></yellow> | Payout: <green><net></green></gray>";
        public String codReturnRejectedMailSubject = "[COD Returned] <subject>";
        public String codReturnRejectedMailContent = "<gray>Player <white><receiver></white> rejected your COD mail <white><subject></white> (<yellow><price></yellow>).<br>Attached items have been returned.</gray>";
        public String codReturnExpiredMailSubject = "[COD Expired] <subject>";
        public String codReturnExpiredMailContent = "<gray>Your COD mail <white><subject></white> (<yellow><price></yellow>) to <white><receiver></white> expired.<br>Attached items have been returned.</gray>";
        public String templateCodPrice = "COD Price";
        public String setTemplateCodPrice = "Set COD Price (0 = disabled)";
        public String templateEditCodSuccess = "Edited COD price of template <template> to <price>";
        public String templateCodVaultForbidden = "<red>Cannot combine COD price with currency attachments in a template.</red>";
        public String templateCodLoreLine = "<gray>COD Price: <gold><price></gold>";

        // Admin inbox & management messages
        public String adminModeBadge = "<red>[Admin]</red>";
        public String adminSendSystemButton = "<gold>Send as System</gold>";
        public String adminSendSystemTitle = "<red>Admin</red> <white>Send to <target></white>";
        public String adminBulkMarkUnreadButton = "Mark Unread";
        public String adminBulkMarkUnreadResult = "<green>Marked <count> mail(s) as unread.</green>";
        public String adminBulkClaimButton = "<gold>Confiscate Attachments</gold>";
        public String adminBulkClaimConfirmTitle = "<gold>Confirm Attachment Confiscation</gold>";
        public String adminBulkClaimConfirmContent = "<gray>Claim all unclaimed attachments from <yellow><count></yellow> selected mail(s) into your inventory?</gray>";
        public String adminBulkForceDeleteButton = "<red>Force Delete Selected</red>";
        public String adminBulkForceDeleteConfirmTitle = "<red>Confirm Force Bulk Deletion</red>";
        public String adminBulkForceDeleteConfirmContent = "<red>WARNING:</red> <gray>Force delete <yellow><count></yellow> selected mail(s)?<br>Unclaimed attachments and pending COD mails will also be permanently deleted.</gray>";
        public String adminDetailInfoLine = "<gray>ID: <white><id></white> | Receiver: <white><receiver></white> | Status: <status></gray>";
        public String adminMarkReadButton = "Mark Read";
        public String adminEditMailButton = "Edit Subject/Content";
        public String adminEditMailTitle = "<red>Edit Mail</red> <white>(Admin)</white>";
        public String adminEditMailSuccess = "<green>Updated mail subject and content.</green>";
        public String adminManageAttachmentsButton = "Manage Attachments (<count>)";
        public String adminManageAttachmentsTitle = "<red>Manage Attachments</red> <white>(Admin)</white>";
        public String adminResetAllAttachmentsButton = "Reset All Attachments";
        public String adminResetAllAttachmentsSuccess = "<green>Reset all attachments on this mail to unclaimed.</green>";
        public String adminResetAttachmentButton = "Reset: <attachment>";
        public String adminResetAttachmentSuccess = "<green>Reset attachment <attachment> to unclaimed.</green>";
        public String adminRemoveAttachmentButton = "<red>Remove: <attachment></red>";
        public String adminRemoveAttachmentConfirmTitle = "<red>Confirm Attachment Removal</red>";
        public String adminRemoveAttachmentConfirmContent = "<gray>Permanently remove attachment <white><attachment></white> from this mail?</gray>";
        public String adminRemoveAttachmentSuccess = "<green>Removed attachment <attachment>.</green>";
        public String adminClaimAttachmentButton = "<gold>Confiscate: <attachment></gold>";
        public String adminClaimAllAttachmentsButton = "<gold>Confiscate All Attachments</gold>";
        public String adminClaimAllAttachmentsConfirmTitle = "<gold>Confirm Confiscate All</gold>";
        public String adminClaimAllAttachmentsConfirmContent = "<gray>Claim all unclaimed attachments on this mail into your inventory?</gray>";
        public String adminCodCancelReturnButton = "<gold>Cancel COD & Return</gold>";
        public String adminCodCancelReturnConfirmTitle = "<gold>Confirm COD Cancel & Return</gold>";
        public String adminCodCancelReturnConfirmContent = "<gray>Force cancel COD on <white><mail_title></white> and return attachments to the sender?</gray>";
        public String adminCodCancelReturnSuccess = "<yellow>COD cancelled and attachments returned to sender.</yellow>";
        public String adminCodCancelVoidButton = "<red>Cancel COD (Void)</red>";
        public String adminCodCancelVoidConfirmTitle = "<red>Confirm COD Cancel (Void)</red>";
        public String adminCodCancelVoidConfirmContent = "<red>WARNING:</red> <gray>Force cancel COD on <white><mail_title></white> without returning attachments?</gray>";
        public String adminCodCancelVoidSuccess = "<yellow>COD cancelled without return.</yellow>";
        public String adminForceDeleteButton = "<red>Force Delete</red>";
        public String adminForceDeleteConfirmTitle = "<red>Confirm Force Deletion</red>";
        public String adminForceDeleteConfirmContent = "<gray>Force delete mail <white><mail_title></white>?</gray>";
        public String adminForceDeleteWarningConfirmContent = "<red>WARNING:</red> <gray>Force delete <white><mail_title></white>?<br>This mail has unclaimed attachments or pending COD which will be permanently lost.</gray>";
        public String adminInspectMetadataButton = "Metadata (<count>)";
        public String adminMetadataTitle = "<red>Mail Metadata</red> <white>(Admin)</white>";
        public String adminMetadataEmpty = "<gray>No metadata entries on this mail.</gray>";
        public String adminMetadataKeyLabel = "Key (namespace:key)";
        public String adminMetadataValueLabel = "Value";
        public String adminMetadataSetButton = "Set Metadata";
        public String adminMetadataRemoveButton = "<red>Remove: <key></red>";
        public String adminMetadataInvalidKey = "<red>Invalid key format. Use namespace:key (lowercase, digits, _, -, ., /).</red>";
        public String adminMetadataReservedKey = "<red>Keys in the 'mailbox:' namespace are reserved and read-only.</red>";
        public String adminMetadataUpdated = "<green>Updated metadata <key>.</green>";
        public String adminMetadataRemoved = "<green>Removed metadata <key>.</green>";

        // Admin CLI messages
        public String adminCmdHeader = "<gold>[MailBox Admin]</gold> ";
        public String adminCmdMailNotFound = "<red>Mail not found: <id></red>";
        public String adminCmdDeleteSuccess = "<green>Force deleted mail <id>.</green>";
        public String adminCmdDeleteAllSuccess = "<green>Deleted <count> mail(s) for <target> (skipped: <skipped>).</green>";
        public String adminCmdReadSuccess = "<green>Updated read state of <id> to <read>.</green>";
        public String adminCmdEditSuccess = "<green>Updated mail <id>.</green>";
        public String adminCmdCodCancelSuccess = "<yellow>Cancelled COD for mail <id> (return=<return>).</yellow>";
        public String adminCmdAttachmentResetSuccess = "<green>Reset attachment(s) for mail <id>.</green>";
        public String adminCmdAttachmentRemoveSuccess = "<green>Removed attachment <attachment_id> from mail <id>.</green>";
        public String adminCmdAttachmentClaimSuccess = "<green>Confiscated <count> attachment(s) from mail <id>.</green>";
        public String adminCmdSendSuccess = "<green>Sent admin mail <id> from <sender> to <target>.</green>";
        public String adminCmdMetaListHeader = "<gold>Metadata for <id> (<count>):</gold>";
        public String adminCmdError = "<red>Admin command failed: <error></red>";
        public String clickToCopyId = "<gray>Click to copy ID</gray>";
        public String adminCopyIdButton = "Copy Mail ID";

        // Inline ClickEvent dialog UI messages
        public String inboxSortLabel = "Sort: <sort>";
        public String inboxSortNewest = "Newest";
        public String inboxSortOldest = "Oldest";
        public String inboxSortUnread = "Unread First";
        public String inboxSortTooltip = "<gray>Click to switch sort order</gray>";
        public String inboxFilterTooltip = "<gray>Click to filter: <white><filter></white></gray>";
        public String inboxClearFilterAction = "Clear";
        public String inboxClearFilterTooltip = "<gray>Click to clear search and filter</gray>";
        public String inboxClickToOpen = "<green>Click to open mail</green>";
        public String inboxQuickClaimAction = "Claim";
        public String inboxQuickClaimTooltip = "<gray>Click to claim all attachments in this mail</gray>";
        public String inlineClaimAction = "Claim";
        public String inlineClaimTooltip = "<gray>Click to claim <white><attachment></white></gray>";
        public String inlineRemoveAction = "Remove";
        public String inlineRemoveTooltip = "<gray>Click to remove <white><name></white></gray>";
        public String inlineExpirationAction = "Expiration";
        public String inlineExpirationTooltip = "<gray>Click to set expiration for <white><name></white></gray>";
        public String inlineReplyTooltip = "<gray>Click to reply to <white><sender></white></gray>";
        public String inlineConfiscateAction = "Confiscate";
        public String inlineResetAction = "Reset";
        public String inlineEditAction = "Edit";
        public String inlineEditMetadataTooltip = "<gray>Click to load <white><key></white> into the editor</gray>";
        public String inlineToggleReadTooltip = "<gray>Click to toggle read status</gray>";
        public String inlineCopyAction = "Copy";
        public String clickToCopyValue = "<gray>Click to copy</gray>";

        // Toast notification messages
        public String toastNewMail = "<green>New Mail (<count>)</green>";
        public String toastUnreadMail = "<green>Unread Mail (<count>)</green>";
        public String toastUnreceivedAttachment = "<yellow>Unclaimed Attachments (<count>)</yellow>";
        public String toastPendingCodMail = "<gold>Unpaid COD Mail (<count>)</gold>";

        // Notification settings UI & commands
        public String notifyChannelChatName = "Chat";
        public String notifyChannelToastName = "Toast";
        public String notifySettingsButton = "Notifications";
        public String notifySettingsTitle = "Notification Settings";
        public String notifySettingsDescription = "<gray>Choose which notification channels you want to receive mail alerts on.</gray>";
        public String notifySettingsEmpty = "<gray>No notification channels are currently available.</gray>";
        public String notifyStateOn = "<green>[ON]</green>";
        public String notifyStateOff = "<red>[OFF]</red>";
        public String notifyChannelEnabled = "<green>Enabled notifications for <white><channel></white>.</green>";
        public String notifyChannelDisabled = "<yellow>Disabled notifications for <white><channel></white>.</yellow>";
        public String notifyChannelPending = "<aqua>Follow the registration steps to finish enabling <white><channel></white>.</aqua>";
        public String notifyChannelDenied = "<red>Could not enable notifications for <white><channel></white>.</red>";
        public String notifyListHeader = "<gold>Notification Channels:</gold>";
        public String notifyListEntry = "<gray>- </gray><state> <white><channel></white> <gray>(<id>)</gray>";
        public String notifyUnknownChannel = "<red>Unknown or unavailable notification channel: <channel></red>";
        // Template UI & announcement messages
        public String templateListSummary = "<gray>Templates: <white><total></white> | Auto-Send: <green><auto_send></green> | Page <white><page>/<total_pages></white></gray>";
        public String templateListEmpty = "<gray>No templates found.</gray>";
        public String templateFilterAll = "All";
        public String templateFilterAutoSendOn = "Auto-Send ON";
        public String templateFilterAutoSendOff = "Auto-Send OFF";
        public String templateSearchLabel = "Search templates";
        public String templateClickToOpen = "<green>Click to view or edit template</green>";
        public String templateAutoSendBadge = "<green>[Auto]</green>";
        public String templateCodBadge = "<gold>[COD]</gold>";
        public String templateAnnouncementHistoryButton = "Announcements";
        public String templateDetailAutoSendHeader = "<aqua>Auto-Send Schedule</aqua>";
        public String templateDetailAutoSendDisabled = "<gray>Disabled (manual / announce only)</gray>";
        public String templateDetailAutoSendSummary = "<green>Enabled</green> <gray>| Window: <white><start></white> → <white><end></white> | Interval: <white><interval></white> | Permission: <white><permission></white></gray>";
        public String templateDetailImmediate = "Immediate";
        public String templateDetailNoExpiry = "No expiry";
        public String templateDetailOnce = "Once";
        public String templateDetailEveryone = "Everyone";
        public String templateDetailActiveAnnouncements = "<gray>Active Announcements: <gold><count></gold></gray>";
        public String templateEditBasicButton = "Edit Content";
        public String templateEditAutoSendButton = "Auto-Send Settings";
        public String templateAnnounceButton = "Announce";
        public String templateBackToListButton = "Back to Templates";
        public String templateUpdatedBanner = "<green>Template saved.</green>";
        public String templateBasicEditTitle = "Edit Template Content";
        public String templateSenderInputLabel = "Sender address (blank = system)";
        public String templateSenderNotFoundError = "<red>Sender address not found: <sender></red>";
        public String templateInvalidSenderError = "<red>Invalid sender address format.</red>";
        public String templateSaveButton = "Save";
        public String templateAutoSendTitle = "Auto-Send Settings";
        public String templateAutoSendHelp = "<gray>Leave fields blank for defaults. Date format: <white><format></white> (e.g. <white><example></white>). Interval examples: <white>24h</white>, <white>7d</white> (blank = once).</gray>";
        public String templateAutoSendEnableLabel = "Enable Auto-Send";
        public String templateStartTimeInputLabel = "Start Time (blank = immediate)";
        public String templateEndTimeInputLabel = "End Time (blank = no expiry)";
        public String templateIntervalInputLabel = "Repeat Interval (blank = once)";
        public String templatePermissionInputLabel = "Required Permission (blank = everyone)";
        public String templateAutoSendClearButton = "Clear Settings";
        public String templateAutoSendInvalidStartError = "<red>Invalid start time. Expected format: <format></red>";
        public String templateAutoSendInvalidEndError = "<red>Invalid end time. Expected format: <format></red>";
        public String templateAutoSendRangeError = "<red>End time must be after start time.</red>";
        public String templateAutoSendInvalidIntervalError = "<red>Invalid interval. Use e.g. 30m, 24h, 7d.</red>";
        public String templateAutoSendSavedBanner = "<green>Auto-send settings saved.</green>";
        public String templateAnnounceTitle = "Announce Template";
        public String templateAnnounceInfo = "<gray>Broadcasts a snapshot of <white><template></white> to all <yellow><players></yellow> registered players immediately.</gray>";
        public String templateAnnounceEndAtHelp = "<gray>Optionally enter a duration (e.g. <white>7d</white>, <white>24h</white>) or date-time (<white><format></white>) to also deliver to newly joined players until that time. Leave blank for a one-time broadcast only.</gray>";
        public String templateAnnounceEndAtLabel = "New-Player Cutoff (blank = one-time only)";
        public String templateAnnounceSubmitButton = "Send Announcement";
        public String templateAnnounceInvalidEndAtError = "<red>Invalid duration or date-time. Use e.g. 7d, 24h, or <format></red>";
        public String templateAnnouncePastEndAtError = "<red>Cutoff time must be in the future.</red>";
        public String templateAnnounceConfirmTitle = "Confirm Announcement";
        public String templateAnnounceConfirmOneShot = "<yellow>Send <white><template></white> immediately to <gold><players></gold> registered players? (No delivery to future new players)</yellow>";
        public String templateAnnounceConfirmWithEndAt = "<yellow>Send <white><template></white> immediately to <gold><players></gold> registered players, and also deliver to newly joined players until <aqua><end_at></aqua>?</yellow>";
        public String templateAnnounceSuccess = "<green>Announced <white><template></white> to <gold><count></gold> players.</green>";
        public String templateAnnounceSuccessWithEndAt = "<green>Announced <white><template></white> to <gold><count></gold> players (new players until <aqua><end_at></aqua>).</green>";
        public String announcementListTitle = "Template Announcements";
        public String announcementListTemplateTitle = "Announcements: <template>";
        public String announcementListSummary = "<gray>Announcements: <white><total></white> | Page <white><page>/<total_pages></white></gray>";
        public String announcementListEmpty = "<gray>No announcements found.</gray>";
        public String announcementStatusActive = "<green>[Active]</green>";
        public String announcementStatusEnded = "<gray>[Ended]</gray>";
        public String announcementStatusCancelled = "<red>[Stopped]</red>";
        public String announcementStatusOneShot = "<aqua>[One-Shot]</aqua>";
        public String announcementStopAction = "Stop";
        public String announcementStopTooltip = "<gray>Stop delivering this announcement to newly joined players</gray>";
        public String announcementStopConfirmTitle = "Stop Announcement";
        public String announcementStopConfirmContent = "<yellow>Stop delivering <white><template></white> to newly joined players? Already delivered mails will not be removed.</yellow>";
        public String announcementStoppedBanner = "<green>Announcement stopped.</green>";
        public String announcementAlreadyStoppedBanner = "<yellow>Announcement was already ended or stopped.</yellow>";
        public String announcementDeliveredCount = "Delivered: <count>";

        public String userNotRegistered = "<red>You are not registered for MailBox yet.</red>";
        public String userDisabled = "<red>Your MailBox account is currently disabled.</red>";
        public String userAlreadyRegistered = "<yellow>You are already registered for MailBox.</yellow>";
        public String registrationWizardTitle = "MailBox Registration";
        public String registrationWizardDescription = "<gray>Register to start sending and receiving mails on this server.</gray>";
        public String registrationWizardAddress = "<gray>Your mail address: <aqua><address></aqua></gray>";
        public String registrationWizardConfirmButton = "Register";
        public String registrationWizardCancelButton = "Cancel";
        public String registrationWizardSuccess = "<green>Your MailBox account has been registered! (<aqua><address></aqua>)</green>";
        public String registrationWizardCancelled = "<red>Registration was cancelled.</red>";
        public String registrationWizardFailed = "<red>Failed to register your MailBox account. Please try again later.</red>";
}
