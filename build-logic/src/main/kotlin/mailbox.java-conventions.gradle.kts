plugins {
    `java-library`
    jacoco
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

jacoco {
    toolVersion = "0.8.16"
}

tasks.named<Test>("test") {
    finalizedBy(tasks.named("jacocoTestReport"))
}

tasks.named<JacocoReport>("jacocoTestReport") {
    dependsOn(tasks.named("test"))
    reports {
        xml.required = true
        html.required = true
    }
}
