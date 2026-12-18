plugins {
    java
}

base.archivesName.set("AntiXray")

// Spigot-API-Version: bei Bedarf an die Serverversion anpassen, z.B.
//   ./gradlew build -PspigotApiVersion=26.4-R0.1-SNAPSHOT
val spigotApiVersion: String = (findProperty("spigotApiVersion") as String?) ?: "26.3-R0.1-SNAPSHOT"

// Adresse des Lizenz-Servers. Normalerweise leer lassen: der Lizenz-Server baut
// beim Download aus dem Panel seine eigene Adresse und den Key in die JAR ein.
val licenseUrl: String = (findProperty("licenseUrl") as String?) ?: ""

repositories {
    mavenCentral()
    maven("https://hub.spigotmc.org/nexus/content/repositories/snapshots/")
}

dependencies {
    compileOnly("org.spigotmc:spigot-api:$spigotApiVersion")
    // Optional zur Laufzeit (softdepend). Nur zum Kompilieren nötig.
    compileOnly("net.dmulloy2:ProtocolLib:5.4.0") { isTransitive = false }
    // Nur zum Kompilieren: Spigot bringt Log4j2 zur Laufzeit selbst mit.
    compileOnly("org.apache.logging.log4j:log4j-core:2.19.0")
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
    filesMatching("plugin.yml") {
        expand("version" to project.version)
    }
    filesMatching("license.properties") {
        expand("licenseUrl" to licenseUrl)
    }
}
