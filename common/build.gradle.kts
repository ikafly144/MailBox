plugins {
    id("mailbox.java-conventions")
}

dependencies {
    api(projects.mailboxApi)
    compileOnly(libs.adventure.text.minimessage)
    compileOnly(libs.adventure.text.serializer.plain)
    compileOnly(libs.gson)
    compileOnly(libs.configurate.yaml)
    implementation(libs.hikaricp) {
        isTransitive = false
    }
    implementation(libs.commons.dbutils)
    compileOnly(libs.h2)
    compileOnly(libs.mysql)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.mockito.core)
    testImplementation(libs.adventure.api)
    testImplementation(libs.adventure.nbt)
    testImplementation(libs.adventure.text.minimessage)
    testImplementation(libs.adventure.text.serializer.plain)
    testImplementation(libs.slf4j.api)
    testImplementation(libs.gson)
    testImplementation(libs.configurate.yaml)
    testImplementation(libs.h2)
    testImplementation(libs.mysql)
}
