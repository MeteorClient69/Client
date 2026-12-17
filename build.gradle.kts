import java.security.MessageDigest
import java.security.SecureRandom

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

// URL der Key-Liste (z.B. Raw-Link eines GitHub Gists). Fest in die JAR eingebaut:
//   ./gradlew build -PlicenseUrl=https://gist.githubusercontent.com/.../raw/keys.txt
// Leer = Key-System aus, das Plugin läuft ohne Key.
val licenseUrl: String = (findProperty("licenseUrl") as String?) ?: ""

tasks.processResources {
    inputs.property("licenseUrl", licenseUrl)
    filesMatching("plugin.yml") {
        expand("version" to project.version)
    }
    filesMatching("license.properties") {
        expand("licenseUrl" to licenseUrl)
    }
}

// Erzeugt einen neuen Key und den Hash, der in die Key-Liste gehört:
//   ./gradlew genKey            (zufälliger Key)
//   ./gradlew genKey -Pkey=ABC  (Hash für einen vorhandenen Key)
tasks.register("genKey") {
    group = "antixray"
    description = "Erzeugt einen Lizenz-Key und seinen SHA-256-Hash"
    val given = findProperty("key") as String?
    doLast {
        val key = given ?: run {
            val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
            val rnd = SecureRandom()
            (0 until 4).joinToString("-") { (0 until 5).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("") }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(key.trim().toByteArray(Charsets.UTF_8))
        val hash = digest.joinToString("") { "%02x".format(it) }
        println("Key  (an den Kunden geben):    $key")
        println("Hash (in die Key-Liste):       $hash")
    }
}
