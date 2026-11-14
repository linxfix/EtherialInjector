dependencies { implementation(project(":injector-core")); implementation(project(":mixin-bridge")); implementation("org.ow2.asm:asm:9.7.1"); runtimeOnly("org.slf4j:slf4j-simple:2.0.16"); testImplementation("org.junit.jupiter:junit-jupiter:5.11.4") }
tasks.test { useJUnitPlatform() }
tasks.jar {
 dependsOn(configurations.runtimeClasspath)
 archiveClassifier.set("agent")
 manifest { attributes("Premain-Class" to "etherial.injector.agent.AgentEntry", "Agent-Class" to "etherial.injector.agent.AgentEntryV10", "Can-Retransform-Classes" to "true", "Can-Redefine-Classes" to "false", "Main-Class" to "etherial.injector.agent.AgentEntry") }
 duplicatesStrategy = DuplicatesStrategy.EXCLUDE
 from(configurations.runtimeClasspath.get().map { if(it.isDirectory) it else zipTree(it) })
}
