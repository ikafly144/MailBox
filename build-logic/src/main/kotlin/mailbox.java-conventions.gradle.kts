plugins {
    `java-library`
}

val projectGroup = providers.gradleProperty("projectGroup").get()
val pluginVersion = providers.gradleProperty("pluginVersion").get()
val buildNumber = providers.environmentVariable("BUILD_NUMBER").orNull
val targetJavaVersion = providers.gradleProperty("javaVersion").get().toInt()

group = projectGroup
version = if (buildNumber != null && pluginVersion.contains('-')) {
    "$pluginVersion+build.$buildNumber"
} else {
    pluginVersion
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(targetJavaVersion))
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(targetJavaVersion)
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:deprecation"))
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    jvmArgs("-Dnet.bytebuddy.experimental=true")
    testLogging {
        events("passed", "skipped", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
