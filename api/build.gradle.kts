plugins {
    id("mailbox.java-conventions")
    id("mailbox.publishing-conventions")
}

dependencies {
    compileOnlyApi(libs.adventure.api)
    compileOnlyApi(libs.adventure.nbt)
    compileOnlyApi(libs.slf4j.api)
    api(libs.jspecify)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.adventure.api)
    testImplementation(libs.adventure.nbt)
    testImplementation(libs.slf4j.api)
    testImplementation(libs.mockito.core)
}
