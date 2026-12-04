plugins {
    `java-library`
    `maven-publish`
}

java {
    withSourcesJar()
    withJavadocJar()
}

tasks.withType<Javadoc>().configureEach {
    (options as StandardJavadocDocletOptions).addStringOption("Xdoclint:all,-missing", "-quiet")
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            groupId = project.group.toString()
            artifactId = project.name
            version = project.version.toString()

            from(components["java"])

            pom {
                name.set(project.name)
                description.set("Public API for the MailBox Paper/Folia plugin")
                url.set("https://github.com/ikafly144/MailBox")
            }
        }
    }
    repositories {
        val mavenUrl = providers.gradleProperty("mavenUrl").orNull
        if (mavenUrl != null) {
            maven {
                url = uri(mavenUrl)
                val mavenUsername = providers.environmentVariable("JENKINS_USERNAME").orNull
                val mavenPassword = providers.environmentVariable("JENKINS_PASSWORD").orNull
                if (mavenUsername != null && mavenPassword != null) {
                    credentials {
                        username = mavenUsername
                        password = mavenPassword
                    }
                }
            }
        }
    }
}
