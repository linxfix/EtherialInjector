pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        maven("https://repo.spongepowered.org/repository/maven-public/")
    }
}
rootProject.name = "ETHERIAL-RUNTIME"
include("module-api", "bytecode-engine", "mixin-bridge", "injector-core", "injector-agent", "injector-bootstrap", "injector-gui", "test-module", "integration-tests")
