import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import net.minecrell.pluginyml.GeneratePluginDescription
import net.minecrell.pluginyml.bukkit.BukkitPluginDescription
import net.minecrell.pluginyml.paper.PaperPluginDescription
import xyz.jpenilla.runpaper.task.RunServer

plugins {
    id("mailbox.java-conventions")
    alias(libs.plugins.plugin.yml.paper)
    alias(libs.plugins.run.paper)
    alias(libs.plugins.shadow)
    alias(libs.plugins.modrinth)
    alias(libs.plugins.hangar)
}

val minecraftVersion = providers.gradleProperty("minecraftVersion").get()
val pluginArtifactName = providers.gradleProperty("pluginArtifactName").get()
val supportedMcVersions = providers.gradleProperty("supportedMinecraftVersions").get()
    .split(',').map(String::trim).filter(String::isNotEmpty)
val modrinthProjectId = providers.gradleProperty("modrinthProjectId").get()
val modrinthLoaderList = providers.gradleProperty("modrinthLoaders").get()
    .split(',').map(String::trim).filter(String::isNotEmpty)
val modrinthVersionType = providers.gradleProperty("modrinthVersionType").get()
val hangarProjectId = providers.gradleProperty("hangarProjectId").get()
val hangarChannel = providers.gradleProperty("hangarChannel").get()
val releaseChangelog = providers.environmentVariable("RELEASE_CHANGELOG")
    .orElse("Automated release for ${project.version}")

dependencies {
    implementation(projects.mailboxApi)
    implementation(projects.mailboxApiPaper)
    implementation(projects.mailboxCommon)
    paperLibrary(libs.h2)
    paperLibrary(libs.mysql)
    implementation(libs.configurate.yaml)
    compileOnly(libs.vault.unlocked.api) {
        isTransitive = false
    }
    implementation(libs.hikaricp) {
        isTransitive = false
    }
    implementation(libs.commons.dbutils)
    compileOnly(libs.lombok)
    annotationProcessor(libs.lombok)
    compileOnly(libs.commons.lang3)
    implementation(libs.semver4j)
    compileOnly(libs.placeholderapi)
    compileOnly(libs.packetevents.spigot)
    compileOnly(libs.paper.api)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.mockito.core)
    testImplementation(libs.paper.api)
    testImplementation(libs.adventure.nbt)
    testImplementation(libs.packetevents.spigot)
    testImplementation(libs.placeholderapi)
    testImplementation(libs.vault.unlocked.api) {
        isTransitive = false
    }
    testImplementation(libs.h2)
    testImplementation(libs.commons.lang3)
}

paper {
    name = pluginArtifactName
    main = "net.sabafly.mailbox.paper.MailBoxPaper"
    apiVersion = "1.21.6"
    authors = listOf("ikafly144")
    website = "https://github.com/ikafly144/MailBox"
    bootstrapper = "net.sabafly.mailbox.paper.Bootstrapper"
    loader = "net.sabafly.mailbox.paper.Loader"
    generateLibrariesJson = true
    foliaSupported = true

    serverDependencies {
        register("Vault") {
            required = false
            load = PaperPluginDescription.RelativeLoadOrder.BEFORE
            joinClasspath = true
        }
        register("PlaceholderAPI") {
            required = false
            load = PaperPluginDescription.RelativeLoadOrder.BEFORE
            joinClasspath = true
        }
        register("packetevents") {
            required = false
            load = PaperPluginDescription.RelativeLoadOrder.BEFORE
            joinClasspath = true
        }
    }

    permissions {
        register("mailBox.admin") {
            description = "Allows the user to use all MailBox commands"
            default = BukkitPluginDescription.Permission.Default.OP
            childrenMap = mapOf(
                "mailbox.template" to true,
                "mailbox.template.send" to true,
                "mailbox.template.create" to true,
                "mailbox.template.delete" to true,
                "mailbox.template.edit" to true,
                "mailbox.template.announce" to true,
                "mailbox.attachment.command" to true,
                "mailbox.attachment.message" to true,
                "mailbox.inbox.other" to true,
                "mailbox.inbox.others" to true,
                "mailbox.inbox.others.manage" to true,
                "mailbox.cod.fee.bypass" to true,
                "mailbox.mailto.namespace.*" to true,
                "mailbox.module" to true
            )
        }
        register("mailBox.default") {
            description = "Allows the user to use MailBox"
            default = BukkitPluginDescription.Permission.Default.TRUE
            childrenMap = mapOf(
                "mailbox.inbox" to true,
                "mailbox.send" to true,
                "mailbox.attachment.item" to true,
                "mailbox.attachment.currency.*" to true,
                "mailbox.notification.channel.*" to true,
                "mailbox.cod.send" to true,
                "mailbox.mailto.namespace.minecraft" to true
            )
        }
        register("mailbox.attachment.currency.*") {
            description = "Allows the user to attach any currency to mail"
            default = BukkitPluginDescription.Permission.Default.TRUE
        }
        register("mailbox.notification.channel.*") {
            description = "Allows the user to receive and configure notifications on any channel"
            default = BukkitPluginDescription.Permission.Default.TRUE
        }
    }
}

tasks.named<GeneratePluginDescription>("generatePaperPluginDescription") {
    useDefaultCentralProxy()
}

tasks.named<Jar>("jar") {
    enabled = false
}

val shadowJarTask = tasks.named<ShadowJar>("shadowJar") {
    archiveBaseName.set(pluginArtifactName)
    archiveClassifier.set("")
    archiveVersion.set(project.version.toString())

    exclude("plugin.yml")

    minimize {
        exclude(project(":mailbox-api"))
        exclude(project(":mailbox-api-paper"))
        exclude(project(":mailbox-common"))
    }
    relocate("org.spongepowered.configurate", "net.sabafly.libs.org.spongepowered.configurate")
    relocate("io.leangen.geantyref", "net.sabafly.libs.io.leangen.geantyref")
    relocate("com.zaxxer.hikari", "net.sabafly.libs.com.zaxxer.hikari")
    relocate("org.apache.commons.dbutils", "net.sabafly.libs.org.apache.commons.dbutils")
    relocate("com.vdurmont.semver4j", "net.sabafly.libs.com.vdurmont.semver4j")
}

tasks.named("build") {
    dependsOn(shadowJarTask)
}

modrinth {
    token.set(providers.environmentVariable("MODRINTH_TOKEN"))
    projectId.set(modrinthProjectId)
    versionNumber.set(project.version.toString())
    versionName.set("$pluginArtifactName ${project.version}")
    versionType.set(modrinthVersionType)
    uploadFile.set(shadowJarTask)
    gameVersions.addAll(supportedMcVersions)
    loaders.addAll(modrinthLoaderList)
    changelog.set(releaseChangelog)
}

tasks.named("modrinth") {
    dependsOn(shadowJarTask)
}

hangarPublish {
    publications.register("plugin") {
        version = project.version.toString()
        id = hangarProjectId
        channel = hangarChannel
        changelog = releaseChangelog
        apiKey = providers.environmentVariable("HANGAR_API_TOKEN").orElse("")

        platforms {
            paper {
                jar = shadowJarTask.flatMap { it.archiveFile }
                platformVersions = supportedMcVersions
            }
        }
    }
}

tasks.named("publishPluginPublicationToHangar") {
    dependsOn(shadowJarTask)
}

runPaper.folia.registerTask {
    downloadPlugins {
        modrinth("vaultunlocked", "2.20.3")
        modrinth("luckperms", "v5.5.71-bukkit")
        modrinth("placeholderapi", "2.12.3")
        modrinth("emeraldbank", "1.2.5")
        modrinth("packetevents", "2.14.0+spigot")
    }
    minecraftVersion(minecraftVersion)
}

tasks.named<RunServer>("runServer") {
    downloadPlugins {
        modrinth("vaultunlocked", "2.20.3")
        modrinth("luckperms", "v5.5.71-bukkit")
        modrinth("placeholderapi", "2.12.3")
        modrinth("emeraldbank", "1.2.5")
        modrinth("packetevents", "2.14.0+spigot")
    }
    minecraftVersion(minecraftVersion)
}
