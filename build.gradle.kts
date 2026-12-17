plugins {
    java
}

group = "dev.antixray"
version = "1.0.0"

// Spigot-API-Version: bei Bedarf an die Serverversion anpassen, z.B.
//   ./gradlew build -PspigotApiVersion=1.21.4-R0.1-SNAPSHOT
val spigotApiVersion: String = (findProperty("spigotApiVersion") as String?) ?: "1.21.3-R0.1-SNAPSHOT"

repositories {
    mavenCentral()
    maven("https://hub.spigotmc.org/nexus/content/repositories/snapshots/")
}

dependencies {
    compileOnly("org.spigotmc:spigot-api:$spigotApiVersion")
    // Optional zur Laufzeit (softdepend). Nur zum Kompilieren nötig.
    compileOnly("net.dmulloy2:ProtocolLib:5.4.0") { isTransitive = false }
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(21)
}

tasks.processResources {
    filesMatching("plugin.yml") {
        expand("version" to project.version)
    }
}
