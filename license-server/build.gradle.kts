plugins {
    java
}

base.archivesName.set("AntiXray-LicenseServer")

repositories {
    mavenCentral()
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(21)
}

// Die fertige Plugin-JAR wird in den Lizenz-Server eingebettet, damit das Panel
// sie pro Key mit eingebauter Adresse ausliefern kann.
evaluationDependsOn(":plugin")
val pluginJar = project(":plugin").tasks.named<Jar>("jar")

tasks.processResources {
    dependsOn(pluginJar)
    from(pluginJar.flatMap { it.archiveFile }) {
        rename { "antixray-plugin.jar" }
    }
}

tasks.jar {
    manifest {
        attributes("Main-Class" to "dev.antixray.license.LicenseServer")
    }
}
