dependencies { implementation(project(":injector-core")); implementation(project(":mixin-bridge")); implementation("org.ow2.asm:asm:9.7.1"); runtimeOnly("org.slf4j:slf4j-simple:2.0.16"); testImplementation("org.junit.jupiter:junit-jupiter:5.11.4") }
dependencies {
    // The game owns the Mixin service. Never bundle a second copy in the agent JAR.
    compileOnly("org.spongepowered:mixin:${rootProject.extra["mixinVersion"]}")
    compileOnly("io.github.llamalad7:mixinextras-common:${rootProject.extra["mixinExtrasVersion"]}")
    testImplementation("org.spongepowered:mixin:${rootProject.extra["mixinVersion"]}")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.11.4")
    testImplementation("io.github.llamalad7:mixinextras-common:${rootProject.extra["mixinExtrasVersion"]}")
    testImplementation("net.minecraft:launchwrapper:1.12")
    testImplementation("com.google.guava:guava:21.0")
    testImplementation("com.google.code.gson:gson:2.10.1")
    testImplementation("org.apache.logging.log4j:log4j-core:2.17.1")
}
tasks.test { useJUnitPlatform() }
tasks.jar {
 dependsOn(configurations.runtimeClasspath)
 archiveClassifier.set("agent")
 manifest { attributes("Premain-Class" to "etherial.injector.agent.AgentEntry", "Agent-Class" to "etherial.injector.agent.AgentEntryV10", "Can-Retransform-Classes" to "true", "Can-Redefine-Classes" to "false", "Main-Class" to "etherial.injector.agent.AgentEntry") }
 duplicatesStrategy = DuplicatesStrategy.EXCLUDE
 from(configurations.runtimeClasspath.get().map { if(it.isDirectory) it else zipTree(it) })
}
