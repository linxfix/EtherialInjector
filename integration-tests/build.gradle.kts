dependencies { testImplementation(project(":injector-bootstrap")); testImplementation(project(":injector-agent")); testImplementation("org.junit.jupiter:junit-jupiter:5.11.4") }
tasks.test {
    useJUnitPlatform()
    dependsOn(":injector-agent:jar")
    systemProperty("etherial.agent.jar", project(":injector-agent").layout.buildDirectory
        .file("libs/injector-agent-${project.version}-agent.jar").get().asFile.absolutePath)
}
