plugins { java; id("org.openjfx.javafxplugin") version "0.1.0" apply false }
allprojects { group = "etherial.injector"; version = "0.1.0" }
extra["mixinVersion"] = "0.8.7"
extra["mixinExtrasVersion"] = "0.5.0"
subprojects {
    apply(plugin = "java-library")
    extensions.configure<JavaPluginExtension> { toolchain { languageVersion.set(JavaLanguageVersion.of(21)) } }
    tasks.withType<JavaCompile>().configureEach { options.encoding = "UTF-8"; options.release.set(21) }
}
