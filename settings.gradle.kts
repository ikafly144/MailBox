pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        mavenCentral()
        maven("https://repo.papermc.io/repository/maven-public/")
        maven("https://repo.codemc.io/repository/maven-public/")
        maven("https://repo.codemc.io/repository/maven-releases/")
        maven("https://repo.codemc.io/repository/maven-snapshots/")
        maven("https://jitpack.io")
        maven("https://repo.extendedclip.com/releases/")
        maven("https://repo.lunarclient.dev")
    }
}

rootProject.name = "MailBox"

include("mailbox-api")
project(":mailbox-api").projectDir = file("api")
include("mailbox-api-paper")
project(":mailbox-api-paper").projectDir = file("api-paper")
include("mailbox-common")
project(":mailbox-common").projectDir = file("common")
include("mailbox-paper")
project(":mailbox-paper").projectDir = file("paper")
