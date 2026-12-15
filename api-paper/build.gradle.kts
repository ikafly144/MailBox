plugins {
    id("mailbox.java-conventions")
    id("mailbox.publishing-conventions")
}

dependencies {
    api(projects.mailboxApi)
    compileOnly(libs.paper.api)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.paper.api)
    testImplementation(libs.adventure.nbt)
    testImplementation(libs.mockito.core)
}
