plugins {
    id("mailbox.java-conventions")
    id("mailbox.publishing-conventions")
}

dependencies {
    compileOnly(libs.paper.api)
    api(libs.jspecify)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.paper.api)
    testImplementation(libs.mockito.core)
}
