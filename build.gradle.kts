import org.gradle.api.attributes.java.TargetJvmVersion
import org.gradle.api.file.DuplicatesStrategy

plugins {
    java
}

group = "yj.core"
version = "v1.1.13"

val usePaperApi = (findProperty("usePaperApi")?.toString()?.toBooleanStrictOrNull() ?: true)

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
    withSourcesJar()
}

afterEvaluate {
    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.release.set(8)
        options.compilerArgs.add("-Xlint:-options")
    }
}


configurations.configureEach {
    if (isCanBeResolved) {
        attributes.attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 21)
    }
}

repositories {
    maven("https://hub.spigotmc.org/nexus/content/repositories/snapshots/")
    maven("https://repo.papermc.io/repository/maven-public/")
    mavenCentral()
}

dependencies {
    implementation("org.xerial:sqlite-jdbc:3.50.3.0")
    if (usePaperApi) {
        compileOnly("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    } else {
        compileOnly("org.spigotmc:spigot-api:1.21.1-R0.1-SNAPSHOT")
    }
}

tasks.processResources {
    filteringCharset = "UTF-8"
    filesMatching("plugin.yml") {
        expand("version" to project.version)
    }
}

tasks.jar {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from({
        configurations.runtimeClasspath.get()
                .filter { it.name.endsWith(".jar") }
                .map { zipTree(it) }
    })
    manifest {
        attributes["Implementation-Title"] = "YJCore"
        attributes["Implementation-Version"] = project.version
        attributes["Built-For"] = if (usePaperApi) "Paper modern API / Java 8 bytecode target / JDK 21 toolchain" else "Spigot modern API / Java 8 bytecode target / JDK 21 toolchain"
    }
}
