plugins {
    id("fabric-loom") version "1.14.10"
}

group = "etherial.injector"
version = "0.1.0"

repositories { maven("https://maven.fabricmc.net/") }

dependencies {
    minecraft("com.mojang:minecraft:1.21.11")
    mappings("net.fabricmc:yarn:1.21.11+build.1:v2")
    modImplementation("net.fabricmc:fabric-loader:0.20.1")
}

base { archivesName.set("etherial-hud-test") }
tasks.withType<JavaCompile>().configureEach { options.release.set(21) }
java { toolchain.languageVersion.set(JavaLanguageVersion.of(21)) }
