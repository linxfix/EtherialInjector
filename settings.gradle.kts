pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
rootProject.name = "ETHERIAL-RUNTIME"
include("module-api", "bytecode-engine", "mixin-bridge", "injector-core", "injector-agent", "injector-bootstrap", "injector-gui", "test-module", "integration-tests")
