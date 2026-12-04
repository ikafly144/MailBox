tasks.register("publishPluginRelease") {
    group = "publishing"
    description = "Builds and publishes plugin artifacts to Modrinth and Hangar."
    dependsOn(
        ":mailbox-paper:build",
        ":mailbox-paper:modrinth",
        ":mailbox-paper:publishPluginPublicationToHangar",
    )
}
