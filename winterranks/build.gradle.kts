plugins {
    java
}

base.archivesName.set("WinterRanks")

// Spigot-API-Version: bei Bedarf an die Serverversion anpassen.
val spigotApiVersion: String = (findProperty("spigotApiVersion") as String?) ?: "26.3-R0.1-SNAPSHOT"

// Adresse des Panels. Normalerweise leer lassen: das Panel baut beim Download
// seine eigene Adresse und den Key in die JAR ein.
val licenseUrl: String = (findProperty("licenseUrl") as String?) ?: ""

repositories {
    mavenCentral()
    maven("https://hub.spigotmc.org/nexus/content/repositories/snapshots/")
}

dependencies {
    compileOnly("org.spigotmc:spigot-api:$spigotApiVersion")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(21)
}

tasks.processResources {
    inputs.property("licenseUrl", licenseUrl)
    inputs.property("version", project.version)
    filteringCharset = "UTF-8"
    filesMatching("plugin.yml") {
        expand("project" to mapOf("version" to project.version))
    }
    filesMatching("license.properties") {
        expand("licenseUrl" to licenseUrl)
    }
}
