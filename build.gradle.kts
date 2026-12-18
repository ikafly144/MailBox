plugins {
    base
    jacoco
}

jacoco {
    toolVersion = "0.8.16"
}

val jacocoModules = listOf(
    project(":mailbox-api"),
    project(":mailbox-api-paper"),
    project(":mailbox-common"),
    project(":mailbox-paper"),
)

jacocoModules.forEach { evaluationDependsOn(it.path) }

val jacocoRootReport = tasks.register<JacocoReport>("jacocoRootReport") {
    group = "verification"
    description = "Generates aggregated JaCoCo XML and HTML coverage reports across all modules."
    dependsOn(jacocoModules.map { it.tasks.named("test") })

    additionalSourceDirs.from(
        jacocoModules.map { it.extensions.getByType<SourceSetContainer>().named("main").get().allSource.srcDirs }
    )
    sourceDirectories.from(
        jacocoModules.map { it.extensions.getByType<SourceSetContainer>().named("main").get().allSource.srcDirs }
    )
    classDirectories.from(
        jacocoModules.map { it.extensions.getByType<SourceSetContainer>().named("main").get().output }
    )
    executionData.from(
        jacocoModules.map { it.layout.buildDirectory.file("jacoco/test.exec") }
    )

    reports {
        xml.required = true
        html.required = true
    }
}

val jacocoTestCoverageVerification = tasks.register<JacocoCoverageVerification>("jacocoTestCoverageVerification") {
    group = "verification"
    description = "Verifies aggregated JaCoCo line and branch coverage thresholds across all modules."
    dependsOn(jacocoModules.map { it.tasks.named("test") })

    additionalSourceDirs.from(
        jacocoModules.map { it.extensions.getByType<SourceSetContainer>().named("main").get().allSource.srcDirs }
    )
    sourceDirectories.from(
        jacocoModules.map { it.extensions.getByType<SourceSetContainer>().named("main").get().allSource.srcDirs }
    )
    classDirectories.from(
        jacocoModules.map { it.extensions.getByType<SourceSetContainer>().named("main").get().output }
    )
    executionData.from(
        jacocoModules.map { it.layout.buildDirectory.file("jacoco/test.exec") }
    )

    violationRules {
        rule {
            limit {
                counter = "LINE"
                value = "COVEREDRATIO"
                minimum = "0.50".toBigDecimal()
            }
            limit {
                counter = "BRANCH"
                value = "COVEREDRATIO"
                minimum = "0.45".toBigDecimal()
            }
        }
    }
}

tasks.named("check") {
    dependsOn(jacocoRootReport, jacocoTestCoverageVerification)
}

tasks.register("publishPluginRelease") {
    group = "publishing"
    description = "Builds and publishes plugin artifacts to Modrinth and Hangar."
    dependsOn(
        ":mailbox-paper:build",
        ":mailbox-paper:modrinth",
        ":mailbox-paper:publishPluginPublicationToHangar",
    )
}
